(ns app.lemma-study-browser-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [config.core :as config]
            [app.lemma-service.interface :as lemmas]
            [app.user-service.interface :as users]
            [app.web-api.core :as app])
  (:import [com.microsoft.playwright Browser$NewContextOptions Playwright]
           [com.microsoft.playwright.options AriaRole ReducedMotion]
           [java.net URI URLEncoder]
           [java.net.http HttpClient HttpClient$Redirect HttpRequest HttpResponse$BodyHandlers]
           [java.nio.charset StandardCharsets]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]
           [java.util.function Consumer]))

(defn- sign-in-browser!
  "Complete self-serve Email 6-digit OTP sign-in inside the current browser tab."
  ([page origin email] (sign-in-browser! page origin email "/study"))
  ([page origin email return-to]
   (let [encoded-return (URLEncoder/encode return-to StandardCharsets/UTF_8)]
     (.navigate page (str origin "/auth/sign-in?return-to=" encoded-return))
     (.waitFor (.locator page "#auth-email-input"))
     (.fill (.locator page "#auth-email-input") email)
     (.click (.locator page "#send-otp-btn"))
     (.waitFor (.locator page "#dev-otp-code"))
     (let [code (str/trim (.textContent (.locator page "#dev-otp-code")))]
       (.fill (.locator page "#otp-code-input") code)
       (.click (.locator page "#verify-otp-btn"))))))

(defn- create-account!
  "Create a self-serve account directly in user-service for test pre-seeding."
  [ctx email]
  (users/authenticate! ctx {:email-address email :auth-method :email-otp}))

(def ^:private stub-audio-js
  "(() => {
     window.__playedClips = [];
     window.__pausedClips = 0;
     Object.defineProperty(HTMLMediaElement.prototype, 'play', {
       configurable: true,
       value: function() {
         window.__playedClips.push(this.getAttribute('src') || this.src);
         return Promise.resolve();
       }
     });
     Object.defineProperty(HTMLMediaElement.prototype, 'pause', {
       configurable: true,
       value: function() {
         window.__pausedClips += 1;
       }
     });
   })();")

(deftest catalogue-backed-polish-lemma-study-browser-journey
  (let [dir (.toFile (Files/createTempDirectory "lemma-study-browser-" (make-array FileAttribute 0)))
        settings (config/load-env
                  {:env "dev"
                   :nrepl-port nil
                   :webserver/http-host "127.0.0.1"
                   :webserver/http-port 0
                   :event-store-conn/type :sqlite
                   :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start settings)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))]
        (try
          (lemmas/load-representative-catalogue! ctx)

          (with-open [playwright (Playwright/create)
                      browser (.launch (.chromium playwright))
                      context (.newContext browser)
                      page (.newPage context)]
            (let [errors (atom [])]
              (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
              (.setDefaultTimeout page 10000)
              (.addInitScript context stub-audio-js)

              (testing "signed-out visitor sees interactive Study preview with persistent notice and navigates freely to Lemma Reference"
                (.navigate page (str origin "/study"))
                (.waitFor (.locator page "#study-preview-notice"))
                (.waitFor (.locator page "#study-card"))
                (is (str/includes? (.textContent (.locator page "#study-preview-notice")) "not signed in"))
                (is (.isVisible (.locator page "#study-sign-in-link")))
                (.click (.locator page "a[data-nav-link='reference']"))
                (.waitFor (.locator page "#lemma-results"))
                (is (str/includes? (.url page) "/reference"))
                (is (pos? (.count (.locator page "a[data-nav-link='study']"))))
                (is (= 0 (.count (.locator page "[data-lemma-study-status]"))))
                (is (= 0 (.count (.locator page "[data-toggle-known-lemma]")))))

              (testing "signed-in learner enters Study and sees rank #1 Polish Lemma with Pronunciation Clip autoplay"
                (sign-in-browser! page origin "learner@example.org" "/study")
                (.waitFor (.locator page "#study-card"))
                (is (str/ends-with? (.url page) "/study"))
                (.waitForFunction page "() => !!customElements.get('sb-modal') && !!customElements.get('sb-toggle') && window.__lemmaAudioControllerInitialized")
                (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                (is (= "Rank #1" (.textContent (.locator page "#study-card-rank"))))
                (is (= "New: 30" (.textContent (.locator page "#count-new"))))
                (.waitForFunction page "() => window.__playedClips.length === 1")
                (is (str/includes? (first (.evaluate page "() => window.__playedClips")) "/lemmas/by%C4%87/audio")))

              (testing "revealing card back does not re-autoplay, shows Core Senses, allows manual replay, and links directly to Full Profile and related Lemma Profiles"
                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (is (str/includes? (.textContent (.locator page "#study-card-back")) "to be"))
                (is (str/includes? (.textContent (.locator page "#rate-again")) "1m"))
                (is (str/includes? (.textContent (.locator page "#rate-hard")) "5m"))
                (is (str/includes? (.textContent (.locator page "#rate-good")) "10m"))
                (is (str/includes? (.textContent (.locator page "#rate-easy")) "8d"))
                (is (= 1 (.evaluate page "() => window.__playedClips.length")))

                (.click (.locator page "#study-card [data-lemma-audio-play]"))
                (.waitForFunction page "() => window.__playedClips.length === 2")

                (is (= 0 (.count (.locator page "#lemma-glance-dialog"))))
                (is (= "/lemmas/by%C4%87?return-to=%2Fstudy"
                       (.getAttribute (.locator page "#study-open-profile-link") "href")))
                (is (= "/lemmas/mie%C4%87?return-to=%2Fstudy"
                       (.getAttribute (.locator page "#study-card-connections a[data-connection-link-target='mieć']") "href")))
                (is (.isVisible (.locator page "#study-card-back")))
                (is (= "być" (.textContent (.locator page "#study-card-headword")))))

              (testing "rating Good advances to rank #2 with front autoplay, and keyboard shortcuts reveal and rate Easy"
                (.click (.locator page "#rate-good"))
                (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w'")
                (is (= "New: 29" (.textContent (.locator page "#count-new"))))
                (is (.isVisible (.locator page "#reveal-answer-btn")))
                (.waitForFunction page "() => window.__playedClips.length === 3")

                (.press (.keyboard page) "Space")
                (.waitFor (.locator page "#study-card-back"))
                (.press (.keyboard page) "4")
                (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie'")
                (is (= "New: 28" (.textContent (.locator page "#count-new")))))

              (testing "Known Lemma marking excludes Lemma from queue and Known Lemmas modal restores it"
                (.click (.locator page "#mark-known-btn"))
                (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'mieć'")
                (is (= "Known: 1" (.textContent (.locator page "#count-known"))))
                (is (= "Known lemmas (1)" (.textContent (.locator page "#open-known-lemmas-btn"))))

                (.click (.locator page "#open-known-lemmas-btn"))
                (.waitFor (.locator page "#known-lemmas-modal dialog:modal"))
                (is (str/includes? (.textContent (.locator page "#known-lemmas-list-panel")) "nie"))
                (.click (.locator page "button[data-restore-known-lemma='nie']"))
                (.waitForFunction page "() => document.querySelector('#count-known')?.textContent === 'Known: 0'")
                (.click (.locator page "#known-lemmas-modal button[data-sb-close='close']"))
                (.waitForFunction page "() => !document.querySelector('#known-lemmas-modal dialog:modal')")
                (is (= "nie" (.textContent (.locator page "#study-card-headword")))))

              (testing "Learner settings modal updates per-account retention and max interval inside collapsed Advanced section"
                (.click (.locator page "#open-settings-btn"))
                (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                (is (= "Learner settings" (.textContent (.locator page "#open-settings-btn"))))
                (is (false? (.evaluate page "() => Boolean(document.querySelector('#settings-advanced-details')?.open)")))
                (.click (.locator page "#settings-advanced-details summary"))
                (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.open === true")
                (.click (.getByRole (.locator page "#fsrs-settings-modal") AriaRole/BUTTON
                                    (.setName (com.microsoft.playwright.Locator$GetByRoleOptions.) "Relaxed (85%)")))
                (.fill (.locator page "#settings-max-interval") "180")
                (.click (.locator page "#save-settings-btn"))
                (.waitForFunction page "() => document.getElementById('fsrs-settings-modal')?.isOpen === false")
                (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.dataset.advancedCustomized === 'true'"))

              (testing "autoplay preference toggle on Study Card persists across Lemma Reference"
                (.click (.locator page "#study-card [data-lemma-autoplay-toggle]"))
                (.waitForFunction page "() => window.localStorage.getItem('lemma.pronunciation.autoplay') === 'false'")
                (.click (.locator page "a[data-nav-link='reference']"))
                (.waitFor (.locator page "#lemma-results"))
                (.click (.locator page "#lemma-results [data-lemma-slug='być'] a.lemma-link"))
                (.waitFor (.locator page "#lemma-profile[data-lemma-slug='być']"))
                (.waitForFunction page "() => !!customElements.get('sb-toggle') && !!window.__lemmaAudioControllerInitialized")
                (is (false? (.evaluate page "() => Boolean(document.querySelector('#lemma-profile [data-lemma-autoplay-toggle]')?.checked)")))
                (.click (.locator page "a[data-nav-link='study']"))
                (.waitFor (.locator page "#study-card")))

              (testing "operator retirement removes the current Lemma from the live Study Queue immediately"
                (lemmas/retire-profile! ctx "nie")
                (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'mieć'"))

              (testing "switching to EN -> PL production renders leak-free front with zero front audio, autoplays on reveal, and supports private Personal Notes"
                (.click (.locator page "#open-settings-btn"))
                (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                (.selectOption (.locator page "#settings-recall-direction") "en-to-pl")
                (.click (.locator page "#save-settings-btn"))
                (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl'")
                (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'być'")
                (is (= "Mode: EN → PL" (.textContent (.locator page "#study-direction-badge"))))
                (is (= "EN → PL" (.textContent (.locator page "#study-card-direction"))))
                (is (= "Imperfective verb" (.textContent (.locator page "#study-card-aspect"))))
                (is (not (.isVisible (.locator page "#study-card-headword"))))
                (is (not (.isVisible (.locator page "#study-card [data-lemma-audio-play]"))))
                (let [front-text (.textContent (.locator page "#study-card-production-prompt"))]
                  (is (str/includes? front-text "to be"))
                  (is (not (str/includes? front-text "być")))
                  (is (not (str/includes? front-text "to jest"))))
                (.evaluate page "() => { window.__playedClips = []; }")
                (.waitForTimeout page 150)
                (is (= 0 (.evaluate page "() => window.__playedClips.length")))

                (.click (.locator page "#study-card [data-lemma-autoplay-toggle]"))
                (.waitForFunction page "() => window.localStorage.getItem('lemma.pronunciation.autoplay') === 'true'")
                (is (= 0 (.evaluate page "() => window.__playedClips.length")))

                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (is (.isVisible (.locator page "#study-card-headword")))
                (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                (is (.isVisible (.locator page "#study-card [data-lemma-audio-play]")))
                (.waitForFunction page "() => window.__playedClips.length === 1")
                (is (str/includes? (first (.evaluate page "() => window.__playedClips")) "/lemmas/by%C4%87/audio"))

                (.click (.locator page "#add-personal-note-btn"))
                (.waitFor (.locator page "#personal-note-form"))
                (is (str/includes? (.textContent (.locator page "#personal-note-visibility-notice"))
                                   "only on the back of Study Cards"))
                (.fill (.locator page "#personal-note-input") "Mnemonic: 'be' = być\nLine 2 with 1 and r")
                (.click (.locator page "#save-personal-note-btn"))
                (.waitFor (.locator page "#study-personal-note-text"))
                (is (= "Mnemonic: 'be' = być\nLine 2 with 1 and r"
                       (.textContent (.locator page "#study-personal-note-text"))))
                (is (.isVisible (.locator page "#study-card-back")))
                (is (= 1 (.evaluate page "() => window.__playedClips.length")))

                (.click (.locator page "#rate-easy"))
                (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'w'")
                (is (not (.isVisible (.locator page "#study-card-back"))))
                (is (= 1 (.evaluate page "() => window.__playedClips.length"))))

              (testing "Both mode shares Personal Notes across directions, edits/clears notes, and buries sibling direction until tomorrow"
                (.click (.locator page "#open-settings-btn"))
                (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                (.selectOption (.locator page "#settings-recall-direction") "both")
                (.click (.locator page "#save-settings-btn"))
                (.waitForFunction page "() => document.querySelector('#study-direction-badge')?.textContent === 'Mode: Both (PL ↔ EN)'")
                (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'mieć' && document.querySelector('#study-card')?.dataset.studyDirection === 'pl-to-en'")
                (is (= "Buried today: 2" (.textContent (.locator page "#count-buried"))))
                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (.click (.locator page "#add-personal-note-btn"))
                (.waitFor (.locator page "#personal-note-form"))
                (.fill (.locator page "#personal-note-input") "Shared across directions")
                (.click (.locator page "#save-personal-note-btn"))
                (.waitFor (.locator page "#study-personal-note-text"))
                (is (= "Shared across directions" (.textContent (.locator page "#study-personal-note-text"))))
                (.click (.locator page "#rate-easy"))
                (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'na'")
                (is (= "Buried today: 3" (.textContent (.locator page "#count-buried"))))

                (.click (.locator page "#open-settings-btn"))
                (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                (.selectOption (.locator page "#settings-recall-direction") "en-to-pl")
                (.click (.locator page "#save-settings-btn"))
                (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl' && document.querySelector('#study-card')?.dataset.lemmaSlug === 'w'")
                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (.click (.locator page "#rate-easy"))
                (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'mieć'")
                (is (not (.isVisible (.locator page "#study-card-back"))))
                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (is (= "Shared across directions" (.textContent (.locator page "#study-personal-note-text"))))
                (.click (.locator page "#clear-personal-note-btn"))
                (.waitFor (.locator page "#add-personal-note-btn")))

              (testing "daily new-card limit, All caught up for today, Review ahead, Study extra new cards, and forecast UI"
                (.click (.locator page "#open-settings-btn"))
                (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                (.selectOption (.locator page "#settings-recall-direction") "pl-to-en")
                (.fill (.locator page "#settings-daily-new-limit") "5")
                (.click (.locator page "#save-settings-btn"))
                (.waitForFunction page "() => document.querySelector('#study-empty')?.dataset.caughtUp === 'true'")
                (is (str/includes? (.textContent (.locator page "#study-empty")) "All caught up for today"))
                (is (.isVisible (.locator page "#study-extra-new-btn")))
                (is (.isVisible (.locator page "#review-ahead-btn")))
                (is (= "daily-limit" (.getAttribute (.locator page "#study-forecast-pace") "data-pace-source")))
                (is (str/includes? (.textContent (.locator page "#study-forecast-pace")) "estimated from your daily limit"))
                (is (= 4 (.count (.locator page "#study-forecast-milestones tbody tr"))))

                (.click (.locator page "#review-ahead-btn"))
                (.waitFor (.locator page "#study-card"))
                (is (= "true" (.getAttribute (.locator page "#study-card") "data-review-ahead")))
                (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (.click (.locator page "#rate-easy"))
                (.waitFor (.locator page "#study-empty"))

                (.click (.locator page "#study-extra-new-btn"))
                (.waitFor (.locator page "#study-card"))
                (is (str/includes? (.textContent (.locator page "#count-new-today")) "+5 extra"))
                (is (= "na" (.textContent (.locator page "#study-card-headword")))))

              (testing "Bidirectional Reference shows conservative status badges, inline Known toggles, per-direction detail, and Personal Note editing"
                (.click (.locator page "#open-settings-btn"))
                (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                (.selectOption (.locator page "#settings-recall-direction") "both")
                (.click (.locator page "#save-settings-btn"))
                (.waitForFunction page "() => document.querySelector('#study-direction-badge')?.textContent === 'Mode: Both (PL ↔ EN)'")

                (.click (.locator page "a[data-nav-link='reference']"))
                (.waitFor (.locator page "#lemma-results"))
                (is (= "Review" (.textContent (.locator page "li[data-lemma-slug='być'] [data-lemma-study-status]"))))
                (is (= "Learning" (.textContent (.locator page "li[data-lemma-slug='mieć'] [data-lemma-study-status]"))))
                (is (= "New" (.textContent (.locator page "li[data-lemma-slug='na'] [data-lemma-study-status]"))))

                (.click (.locator page "button[data-toggle-known-lemma='na']"))
                (.waitForFunction page "() => document.querySelector(\"li[data-lemma-slug='na'] [data-lemma-study-status]\")?.textContent === 'Already known'")
                (is (= "Restore" (.textContent (.locator page "button[data-toggle-known-lemma='na']"))))

                (.click (.locator page "li[data-lemma-slug='mieć'] a.lemma-link"))
                (.waitFor (.locator page "#profile-study-bar"))
                (is (= "Learning" (.textContent (.locator page "#profile-study-status"))))
                (is (str/includes? (.textContent (.locator page "#profile-direction-details")) "PL → EN: Review"))
                (is (str/includes? (.textContent (.locator page "#profile-direction-details")) "EN → PL: New"))

                (.click (.locator page "#profile-add-personal-note-btn"))
                (.waitFor (.locator page "#profile-personal-note-form"))
                (is (str/includes? (.textContent (.locator page "#profile-personal-note-visibility-notice"))
                                   "only on the back of Study Cards"))
                (.fill (.locator page "#profile-personal-note-input") "Edited directly on Lemma Profile")
                (.click (.locator page "#profile-save-personal-note-btn"))
                (.waitFor (.locator page "#profile-personal-note-text"))
                (is (= "Edited directly on Lemma Profile"
                       (.textContent (.locator page "#profile-personal-note-text"))))

                (.click (.locator page "#profile-known-toggle-btn"))
                (.waitForFunction page "() => document.querySelector('#profile-study-status')?.textContent === 'Already known'")
                (.click (.locator page "#profile-known-toggle-btn"))
                (.waitForFunction page "() => document.querySelector('#profile-study-status')?.textContent === 'Learning'"))

              (is (empty? @errors))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest signed-out-study-preview-and-conservative-migration-browser-journey
  (let [dir (.toFile (Files/createTempDirectory "lemma-preview-migration-" (make-array FileAttribute 0)))
        settings (config/load-env
                  {:env "dev"
                   :nrepl-port nil
                   :webserver/http-host "127.0.0.1"
                   :webserver/http-port 0
                   :event-store-conn/type :sqlite
                   :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start settings)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))]
        (try
          (lemmas/load-representative-catalogue! ctx)
          (let [returning-res (create-account! ctx "returning@example.org")
                returning-id (-> returning-res :command/result :user-id)
                returning-ctx (assoc ctx
                                     :auth-claims {:user-id returning-id :email "returning@example.org"}
                                     :lemma/now-ms (- (System/currentTimeMillis) 60000))]
            (is (nil? (:cognitect.anomalies/category returning-res)))
            (is (some? returning-id))
            (lemmas/update-study-settings! returning-ctx {:request-retention 0.85
                                                        :maximum-interval 180
                                                        :recall-direction :pl-to-en
                                                        :daily-new-limit 10})
            (lemmas/review-study-card! returning-ctx "być" :easy :pl-to-en)
            (lemmas/set-known-lemma! returning-ctx "mieć" true)

            (let [byc-schedule-before (lemmas/study-schedule returning-ctx returning-id "być" :pl-to-en)]
              (with-open [playwright (Playwright/create)
                          browser (.launch (.chromium playwright))]

                (testing "signed-out learner interactively previews Study and migrates cleanly into a brand-new Account"
                  (with-open [context (.newContext browser)
                              page (.newPage context)]
                    (let [errors (atom [])]
                      (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                      (.setDefaultTimeout page 10000)
                      (.addInitScript context stub-audio-js)

                      (.navigate page (str origin "/study"))
                      (.waitFor (.locator page "#study-preview-notice"))
                      (.waitFor (.locator page "#study-card"))
                      (.waitForFunction page "() => !!window.__lemmaStudyPreview && !!window.__lemmaAudioControllerInitialized && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")
                      (is (str/includes? (.textContent (.locator page "#study-preview-notice")) "not signed in"))
                      (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                      (.waitForFunction page "() => window.__playedClips.length === 1")

                      (.click (.locator page "#reveal-answer-btn"))
                      (.waitFor (.locator page "#study-card-back"))
                      (is (.isVisible (.locator page "#preview-personal-note-sign-in-link")))
                      (is (= 0 (.count (.locator page "#personal-note-input"))))

                      (is (= 0 (.count (.locator page "#lemma-glance-dialog"))))
                      (is (= "/lemmas/by%C4%87?return-to=%2Fstudy"
                             (.getAttribute (.locator page "#study-open-profile-link") "href")))
                      (is (= "/lemmas/mie%C4%87?return-to=%2Fstudy"
                             (.getAttribute (.locator page "#study-card-connections a[data-connection-link-target='mieć']") "href")))
                      (is (.isVisible (.locator page "#study-card-back")))

                      (.click (.locator page "#open-settings-btn"))
                      (.waitFor (.locator page "#preview-settings-modal dialog:modal"))
                      (is (.isVisible (.locator page "#preview-settings-sign-in-link")))
                      (.click (.locator page "#preview-settings-modal button[data-sb-close='close']"))
                      (.waitForFunction page "() => !document.querySelector('#preview-settings-modal dialog:modal')")

                      (.click (.locator page "#rate-good"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w'")
                      (is (.isVisible (.locator page "#study-preview-notice")))

                      (.click (.locator page "#mark-known-btn"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie'")
                      (is (= "Known: 1" (.textContent (.locator page "#count-known"))))

                      (.click (.locator page "#open-known-lemmas-btn"))
                      (.waitFor (.locator page "#known-lemmas-modal dialog:modal"))
                      (.click (.locator page "button[data-restore-known-lemma='w']"))
                      (.waitForFunction page "() => document.querySelector('#count-known')?.textContent === 'Known: 0'")
                      (.click (.locator page "#known-lemmas-modal button[data-sb-close='close']"))
                      (.waitForFunction page "() => !document.querySelector('#known-lemmas-modal dialog:modal')")
                      (is (= "w" (.textContent (.locator page "#study-card-headword"))))

                      (.click (.locator page "#reveal-answer-btn"))
                      (.waitFor (.locator page "#study-card-back"))
                      (.click (.locator page "#rate-easy"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie'")
                      (.click (.locator page "#mark-known-btn"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'mieć'")

                      (.selectOption (.locator page "#preview-recall-direction") "en-to-pl")
                      (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl'")
                      (is (= "Mode: EN → PL" (.textContent (.locator page "#study-direction-badge"))))
                      (is (not (.isVisible (.locator page "#study-card-headword"))))
                      (is (str/includes? (.textContent (.locator page "#study-card-production-prompt")) "to be"))

                      (.click (.locator page "a[data-nav-link='reference']"))
                      (.waitFor (.locator page "#lemma-results"))
                      (.click (.locator page "a[data-nav-link='study']"))
                      (.waitForFunction page "() => document.querySelector('#study-direction-badge')?.textContent === 'Mode: EN → PL' && document.querySelector('#count-known')?.textContent === 'Known: 1'")

                      (sign-in-browser! page origin "brandnew@example.org" "/study")
                      (.waitFor (.locator page "#study-migration-summary"))
                      (let [summary-text (.textContent (.locator page "#study-migration-summary-text"))]
                        (is (str/includes? summary-text "2 preview reviews"))
                        (is (str/includes? summary-text "1 known lemma"))
                        (is (str/includes? summary-text "EN → PL")))
                      (.waitForFunction page "() => window.localStorage.getItem('lemma.study.preview.v1') === null")
                      (.waitForFunction page "() => document.querySelector('#study-direction-badge')?.textContent === 'Mode: EN → PL' && document.querySelector('#count-known')?.textContent === 'Known: 1'")
                      (is (= 0 (.count (.locator page "#study-preview-notice"))))
                      (.click (.locator page "#dismiss-migration-summary-btn"))
                      (.waitForFunction page "() => !document.querySelector('#study-migration-summary')?.offsetParent")
                      (is (empty? @errors)))))

                (testing "returning Account merges only New Lemmas and preserves existing schedules, Known Lemmas, and saved direction"
                  (with-open [context (.newContext browser)
                              page (.newPage context)]
                    (let [errors (atom [])]
                      (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                      (.setDefaultTimeout page 10000)
                      (.addInitScript context stub-audio-js)

                      (.navigate page (str origin "/study"))
                      (.waitFor (.locator page "#study-card"))
                      (.waitForFunction page "() => !!window.__lemmaStudyPreview && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")

                      (.click (.locator page "#reveal-answer-btn"))
                      (.waitFor (.locator page "#study-card-back"))
                      (.click (.locator page "#rate-again"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w'")

                      (.click (.locator page "#reveal-answer-btn"))
                      (.waitFor (.locator page "#study-card-back"))
                      (.click (.locator page "#rate-easy"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie'")

                      (.click (.locator page "#mark-known-btn"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'mieć'")

                      (.click (.locator page "#mark-known-btn"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'na'")

                      (.selectOption (.locator page "#preview-recall-direction") "both")
                      (.waitForFunction page "() => document.querySelector('#study-direction-badge')?.textContent === 'Mode: Both (PL ↔ EN)'")

                      (sign-in-browser! page origin "returning@example.org" "/study")
                      (.waitFor (.locator page "#study-migration-summary"))
                      (let [summary-text (.textContent (.locator page "#study-migration-summary-text"))]
                        (is (str/includes? summary-text "1 preview review"))
                        (is (str/includes? summary-text "1 known lemma"))
                        (is (str/includes? summary-text "preserved existing account progress for 2 lemmas"))
                        (is (str/includes? summary-text "kept your saved recall direction")))
                      (.waitForFunction page "() => window.localStorage.getItem('lemma.study.preview.v1') === null")
                      (.waitForFunction page "() => document.querySelector('#study-direction-badge')?.textContent === 'Mode: PL → EN' && document.querySelector('#count-known')?.textContent === 'Known: 2'")

                      (is (= byc-schedule-before
                             (lemmas/study-schedule returning-ctx returning-id "być" :pl-to-en)))
                      (is (= :review
                             (:state (lemmas/study-schedule returning-ctx returning-id "w" :pl-to-en))))
                      (is (true? (lemmas/known-lemma? returning-ctx returning-id "nie")))
                      (is (true? (lemmas/known-lemma? returning-ctx returning-id "mieć")))
                      (is (= :pl-to-en (:recall-direction (lemmas/learner-study-settings returning-ctx returning-id))))
                      (is (= 0.85 (:request-retention (lemmas/learner-study-settings returning-ctx returning-id))))
                      (is (empty? @errors))))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest signed-in-reference-infinite-scroll-preserves-rows-and-scroll-on-live-updates
  (let [dir (.toFile (Files/createTempDirectory "lemma-signed-in-scroll-" (make-array FileAttribute 0)))
        settings (config/load-env
                  {:env "dev"
                   :nrepl-port nil
                   :webserver/http-host "127.0.0.1"
                   :webserver/http-port 0
                   :event-store-conn/type :sqlite
                   :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start settings)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))
            subset (vec (take 70 (edn/read-string (slurp (io/resource "lemma-service/top_1000_catalogue.edn")))))
            target-entry (nth subset 59)
            target-slug (:slug target-entry)]
        (try
          (is (= 70 (:published (lemmas/import-catalogue! ctx subset))))

          (with-open [playwright (Playwright/create)
                      browser (.launch (.chromium playwright))
                      context (.newContext browser)
                      page (.newPage context)]
            (let [errors (atom [])]
              (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
              (.setDefaultTimeout page 15000)
              (.addInitScript context stub-audio-js)

              (sign-in-browser! page origin "scroll-learner@example.org" "/reference")
              (.waitFor (.locator page "#lemma-results"))
              (.waitForFunction page "() => !!window.__lemmaReferenceScrollInitialized && document.querySelectorAll('#lemma-results > li').length === 50")

              (.evaluate page "() => window.scrollTo(0, document.documentElement.scrollHeight)")
              (.waitForFunction page "() => document.querySelectorAll('#lemma-results > li').length === 70")
              (.waitFor (.locator page "#lemma-infinite-end"))

              (.scrollIntoViewIfNeeded (.locator page (str "#lemma-results [data-lemma-slug='" target-slug "']")))
              (let [scroll-before (.evaluate page "() => window.scrollY")]
                (is (> scroll-before 500))
                (is (= "New" (str/trim (.textContent (.locator page (str "#lemma-results [data-lemma-slug='" target-slug "'] [data-lemma-study-status]"))))))

                (.click (.locator page (str "[data-toggle-known-lemma='" target-slug "']")))
                (.waitForFunction page
                                  (str "() => document.querySelector(\"#lemma-results [data-lemma-slug='" target-slug "'] [data-lemma-study-status='known']\") !== null"))
                (is (= 70 (.count (.locator page "#lemma-results > li"))))
                (is (< (Math/abs (- (double (.evaluate page "() => window.scrollY")) (double scroll-before))) 40.0))

                (.click (.locator page (str "[data-toggle-known-lemma='" target-slug "']")))
                (.waitForFunction page
                                  (str "() => document.querySelector(\"#lemma-results [data-lemma-slug='" target-slug "'] [data-lemma-study-status='new']\") !== null"))
                (is (= 70 (.count (.locator page "#lemma-results > li"))))
                (is (< (Math/abs (- (double (.evaluate page "() => window.scrollY")) (double scroll-before))) 40.0))

                (let [original (lemmas/profile ctx target-slug)
                      marker "live-scroll-update"]
                  (lemmas/publish-profile!
                   ctx
                   (assoc (select-keys original [:slug :lemma :rank :senses :extended-senses :grammar :pitfall :surface-forms :connections])
                          :summary (str (:summary original) " [" marker "]")))
                  (.waitForFunction page
                                    (str "() => (document.querySelector(\"#lemma-results [data-lemma-slug='" target-slug "'] .lemma-summary\")?.textContent || '').includes('" marker "')"))
                  (is (= 70 (.count (.locator page "#lemma-results > li"))))
                  (is (< (Math/abs (- (double (.evaluate page "() => window.scrollY")) (double scroll-before))) 40.0))))

              (is (empty? @errors))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest scrollable-study-stream-transitions-history-and-jump-popover-browser-journey
  (let [dir (.toFile (Files/createTempDirectory "lemma-study-stream-" (make-array FileAttribute 0)))
        settings (config/load-env
                  {:env "dev"
                   :nrepl-port nil
                   :webserver/http-host "127.0.0.1"
                   :webserver/http-port 0
                   :event-store-conn/type :sqlite
                   :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start settings)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))]
        (try
          (lemmas/load-representative-catalogue! ctx)
          (let [prov (create-account! ctx "stream-learner@example.org")
                learner-id (-> prov :command/result :user-id)]
            (is (nil? (:cognitect.anomalies/category prov)))
            (is (some? learner-id))

            (with-open [playwright (Playwright/create)
                        browser (.launch (.chromium playwright))]

              (testing "signed-in Study Stream advances with varied transitions, locked scroll-back aids, synced Personal Notes, jump popover, and mid-session continuity"
                (with-open [context (.newContext browser)
                            page (.newPage context)]
                  (let [errors (atom [])]
                    (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                    (.setDefaultTimeout page 15000)
                    (.addInitScript context stub-audio-js)

                    (sign-in-browser! page origin "stream-learner@example.org" "/study")
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => !!window.__lemmaStudyStream && !!window.__lemmaAudioControllerInitialized")

                    (is (= 0 (.count (.locator page "#study-stream-history [data-study-history-card]"))))
                    (is (not (.isVisible (.locator page "#study-jump-popover"))))
                    (is (true? (.evaluate page "() => { const f = document.querySelector('#study-progress-forecast'); const s = document.querySelector('#study-stream'); return Boolean(f && s && (f.compareDocumentPosition(s) & Node.DOCUMENT_POSITION_FOLLOWING)); }")))
                    (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                    (.waitForFunction page "() => window.__playedClips.length === 1")

                    (let [pauses-before (.evaluate page "() => window.__pausedClips")]
                      (.click (.locator page "#reveal-answer-btn"))
                      (.waitFor (.locator page "#study-card-back"))
                      (.click (.locator page "#rate-again"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")
                      (is (> (.evaluate page "() => window.__pausedClips") pauses-before))
                      (.waitForFunction page "() => window.__playedClips.length === 2"))

                    (let [t1 (.getAttribute (.locator page "#study-card") "data-stream-transition")]
                      (is (contains? #{"rise-pop" "tilt-left" "scale-snap" "tilt-right" "glide-up"} t1))
                      (is (= "again" (.getAttribute (.locator page "#study-stream-history [data-history-index='1']") "data-completed-action")))
                      (is (= "true" (.getAttribute (.locator page "#study-stream-history [data-history-index='1'] button[data-completion-action='again']") "data-chosen-action")))
                      (is (true? (.evaluate page "() => Array.from(document.querySelectorAll('#study-stream-history [data-history-index=\"1\"] button[data-completion-action]')).every(b => b.disabled)")))

                      (.click (.locator page "#mark-known-btn"))
                      (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 2")
                      (.waitForFunction page "() => window.__playedClips.length === 3")

                      (let [t2 (.getAttribute (.locator page "#study-card") "data-stream-transition")]
                        (is (contains? #{"rise-pop" "tilt-left" "scale-snap" "tilt-right" "glide-up"} t2))
                        (is (not= t1 t2))
                        (is (= "known" (.getAttribute (.locator page "#study-stream-history [data-history-index='2']") "data-completed-action")))
                        (is (.isVisible (.locator page "#study-stream-history [data-history-index='2'] [data-history-card-back='true']")))
                        (is (= "true" (.getAttribute (.locator page "#study-stream-history [data-history-index='2'] button[data-completion-action='known']") "data-chosen-action")))
                        (is (true? (.evaluate page "() => Array.from(document.querySelectorAll('#study-stream-history [data-history-index=\"2\"] button[data-completion-action]')).every(b => b.disabled)")))

                        (.click (.locator page "#reveal-answer-btn"))
                        (.waitFor (.locator page "#study-card-back"))
                        (.click (.locator page "#rate-good"))
                        (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'mieć' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 3")
                        (.waitForFunction page "() => window.__playedClips.length === 4")

                        (let [t3 (.getAttribute (.locator page "#study-card") "data-stream-transition")]
                          (is (contains? #{"rise-pop" "tilt-left" "scale-snap" "tilt-right" "glide-up"} t3))
                          (is (not= t2 t3)))))

                    (let [clips-before-scroll (.evaluate page "() => window.__playedClips.length")]
                      (.evaluate page "() => window.scrollTo(0, 0)")
                      (.waitFor (.locator page "#study-jump-popover"))
                      (is (= "card" (.getAttribute (.locator page "#study-jump-popover") "data-target-kind")))
                      (let [jump-label (.textContent (.locator page "#study-jump-label"))]
                        (is (str/includes? jump-label "current card"))
                        (is (not (str/includes? jump-label "mieć")))
                        (is (not (str/includes? jump-label "have"))))
                      (is (true? (.evaluate page "() => { const r = document.querySelector('#study-sticky-chrome').getBoundingClientRect(); return r.top >= -1 && r.top <= 10; }")))
                      (.waitForTimeout page 150)
                      (is (= clips-before-scroll (.evaluate page "() => window.__playedClips.length")))

                      (.click (.locator page "#study-stream-history [data-history-index='1'] [data-lemma-audio-play]"))
                      (.waitForFunction page (str "() => window.__playedClips.length === " (inc clips-before-scroll)))
                      (is (str/includes? (last (.evaluate page "() => window.__playedClips")) "/lemmas/by%C4%87/audio"))

                      (is (= 0 (.count (.locator page "#lemma-glance-dialog"))))
                      (is (= "/lemmas/by%C4%87?return-to=%2Fstudy"
                             (.getAttribute (.locator page "#study-stream-history [data-history-index='1'] [data-history-open-profile='true']") "href")))
                      (is (= "/lemmas/mie%C4%87?return-to=%2Fstudy"
                             (.getAttribute (.locator page "#study-stream-history [data-history-index='1'] [data-history-connections='true'] a[data-connection-link-target='mieć']") "href")))

                      (.click (.locator page "#study-stream-history [data-history-index='1'] [data-history-note-action='edit']"))
                      (.waitFor (.locator page "#study-stream-history [data-history-index='1'] [data-history-note-input='true']"))
                      (is (str/includes? (.textContent (.locator page "#study-stream-history [data-history-index='1'] [data-history-note-visibility-notice='true']"))
                                         "only on the back of Study Cards"))
                      (.fill (.locator page "#study-stream-history [data-history-index='1'] [data-history-note-input='true']") "Stream note for być")
                      (.click (.locator page "#study-stream-history [data-history-index='1'] [data-history-note-save='true']"))
                      (.waitFor (.locator page "#study-stream-history [data-history-index='1'] [data-history-note-text='true']"))
                      (is (= "Stream note for być" (.textContent (.locator page "#study-stream-history [data-history-index='1'] [data-history-note-text='true']"))))
                      (.waitForFunction page "() => true"))

                    (.click (.locator page "#study-jump-current-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-jump-popover')?.hidden === true")
                    (is (> (.evaluate page "() => window.scrollY") 200))
                    (is (true? (.evaluate page "() => { const r = document.querySelector('#study-sticky-chrome').getBoundingClientRect(); return r.top >= -1 && r.top <= 4; }")))
                    (is (= "study-card" (.evaluate page "() => document.activeElement?.id")))
                    (is (= "Stream note for być" (lemmas/personal-note ctx learner-id "być")))

                    (.click (.locator page "#open-known-lemmas-btn"))
                    (.waitFor (.locator page "#known-lemmas-modal dialog:modal"))
                    (.click (.locator page "button[data-restore-known-lemma='w']"))
                    (.waitForFunction page "() => document.querySelector('#count-known')?.textContent === 'Known: 0'")
                    (.click (.locator page "#known-lemmas-modal button[data-sb-close='close']"))
                    (.waitForFunction page "() => !document.querySelector('#known-lemmas-modal dialog:modal')")
                    (is (= "w" (.textContent (.locator page "#study-card-headword"))))
                    (is (= 3 (.count (.locator page "#study-stream-history [data-study-history-card]"))))

                    (.click (.locator page "#open-settings-btn"))
                    (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                    (.selectOption (.locator page "#settings-recall-direction") "en-to-pl")
                    (.click (.locator page "#save-settings-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl' && document.querySelector('#study-card')?.dataset.lemmaSlug === 'być'")
                    (is (= 3 (.count (.locator page "#study-stream-history [data-study-history-card]"))))

                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (= "Stream note for być" (.textContent (.locator page "#study-personal-note-text"))))
                    (.click (.locator page "#edit-personal-note-btn"))
                    (.waitFor (.locator page "#personal-note-input"))
                    (.fill (.locator page "#personal-note-input") "Synced across stream")
                    (.click (.locator page "#save-personal-note-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-personal-note-text')?.textContent === 'Synced across stream'")
                    (.waitForFunction page "() => document.querySelector('#study-stream-history [data-history-index=\"1\"] [data-history-note-text=\"true\"]')?.textContent === 'Synced across stream'")

                    (.click (.locator page "#rate-easy"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'w' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 4")
                    (is (= ["być" "w" "nie" "być"]
                           (vec (.evaluate page "() => Array.from(document.querySelectorAll('#study-stream-history [data-study-history-card]')).map(el => el.dataset.lemmaSlug)"))))

                    (.click (.locator page "#open-settings-btn"))
                    (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                    (.fill (.locator page "#settings-daily-new-limit") "1")
                    (.click (.locator page "#save-settings-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-empty')?.dataset.caughtUp === 'true'")
                    (is (= 4 (.count (.locator page "#study-stream-history [data-study-history-card]"))))

                    (.evaluate page "() => window.scrollTo(0, 0)")
                    (.waitFor (.locator page "#study-jump-popover"))
                    (is (= "caught-up" (.getAttribute (.locator page "#study-jump-popover") "data-target-kind")))
                    (is (str/includes? (.textContent (.locator page "#study-jump-label")) "caught-up"))
                    (.click (.locator page "#study-jump-current-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-jump-popover')?.hidden === true")

                    (.click (.locator page "#study-extra-new-btn"))
                    (.waitFor (.locator page "#study-card"))
                    (is (= 4 (.count (.locator page "#study-stream-history [data-study-history-card]"))))
                    (is (contains? #{"rise-pop" "tilt-left" "scale-snap" "tilt-right" "glide-up"}
                                   (.getAttribute (.locator page "#study-card") "data-stream-transition")))

                    (.click (.locator page "#study-stream-history [data-history-index='1'] sb-details[data-study-extra-details] summary"))
                    (.waitForFunction page "() => document.querySelector('#study-stream-history [data-history-index=\"1\"] sb-details[data-study-extra-details]')?.open === true")
                    (.click (.locator page "#study-stream-history [data-history-index='1'] [data-history-connections='true'] a[data-connection-link-target='mieć']"))
                    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='mieć']"))
                    (is (= "/study" (.getAttribute (.locator page "#lemma-return-link") "href")))
                    (.click (.locator page "#lemma-return-link"))
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => !!window.__lemmaStudyStream")
                    (is (= 4 (.count (.locator page "#study-stream-history [data-study-history-card]"))))
                    (is (= 1 (.count (.locator page "#study-stream-history [data-caught-up-archived='true']"))))
                    (is (= 1 (.count (.locator page "#study-stream-history [data-stream-section='extra-new']"))))
                    (is (empty? @errors)))))

              (testing "signed-out Study Preview shares Study Stream parity and honors prefers-reduced-motion fade fallback"
                (with-open [context (.newContext browser (.setReducedMotion (Browser$NewContextOptions.) ReducedMotion/REDUCE))
                            page (.newPage context)]
                  (let [errors (atom [])]
                    (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                    (.setDefaultTimeout page 15000)
                    (.addInitScript context stub-audio-js)

                    (.navigate page (str origin "/study"))
                    (.waitFor (.locator page "#study-preview-notice"))
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => !!window.__lemmaStudyPreview && !!window.__lemmaStudyStream && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")

                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (.click (.locator page "#rate-good"))
                    (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")
                    (is (= "reduced-fade" (.getAttribute (.locator page "#study-card") "data-stream-transition")))

                    (.click (.locator page "#mark-known-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 2")
                    (is (= "reduced-fade" (.getAttribute (.locator page "#study-card") "data-stream-transition")))
                    (is (.isVisible (.locator page "#study-stream-history [data-history-index='2'] [data-history-card-back='true']")))
                    (is (= "true" (.getAttribute (.locator page "#study-stream-history [data-history-index='2'] button[data-completion-action='known']") "data-chosen-action")))
                    (is (= 0 (.count (.locator page "#study-stream-history [data-history-note-input]"))))

                    (.evaluate page "() => window.scrollTo(0, 0)")
                    (.waitFor (.locator page "#study-jump-popover"))
                    (is (.isVisible (.locator page "#study-preview-notice")))
                    (is (true? (.evaluate page "() => { const r = document.querySelector('#study-preview-notice').getBoundingClientRect(); return r.top >= 0 && r.bottom <= window.innerHeight; }")))

                    (.selectOption (.locator page "#preview-recall-direction") "en-to-pl")
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl'")
                    (is (= 2 (.count (.locator page "#study-stream-history [data-study-history-card]"))))

                    (.click (.locator page "#study-jump-current-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-jump-popover')?.hidden === true")
                    (is (empty? @errors)))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest study-cards-inflection-display-and-context-preserving-overlay
  (let [dir (.toFile (Files/createTempDirectory "lemma-study-inflection-test-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start opts)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            origin (str "http://127.0.0.1:" port)]
        (try
          (lemmas/load-representative-catalogue! ctx)

          (with-open [playwright (Playwright/create)
                      browser (.launch (.chromium playwright))]
            (testing "signed-out Study Preview surfaces inflection on PL->EN fronts, hides it on EN->PL fronts, and preserves active & Study Stream state across overlay lookups"
              (with-open [context (.newContext browser)
                          page (.newPage context)]
                (let [errors (atom [])]
                  (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout page 15000)
                  (.addInitScript context stub-audio-js)

                  (.navigate page (str origin "/study"))
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!customElements.get('sb-modal') && !!customElements.get('sb-tabs') && !!window.__lemmaInflectionGuide && !!window.__lemmaStudyStream")

                  (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                  (is (.isVisible (.locator page "#study-card [data-morphology-role='study-front'] a[data-inflection-class='verb-irregular-byc']")))
                  (is (str/includes? (.textContent (.locator page "#study-card [data-principal-parts='true']"))
                                     "jestem, jesteś"))
                  (is (str/includes? (.textContent (.locator page "#study-card [data-inflection-note='true']"))
                                     "będę, będziesz"))
                  (is (not (.isVisible (.locator page "#study-card-back"))))

                  (.click (.locator page "#study-card [data-morphology-role='study-front'] a[data-inflection-class='verb-irregular-byc']"))
                  (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === true")
                  (is (= "verbs" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-tab")))
                  (is (= "verb-irregular-byc" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-highlight")))
                  (is (= "/inflections?tab=verbs&class=verb-irregular-byc"
                         (.getAttribute (.locator page "#inflection-overlay-expand-link") "href")))

                  (.click (.locator page "#inflection-guide-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === false")
                  (is (not (.isVisible (.locator page "#study-card-back"))))

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (is (not (str/includes? (.textContent (.locator page "#study-card-grammar")) "będę, będziesz")))

                  (.click (.locator page "#rate-good"))
                  (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")
                  (is (= 0 (.count (.locator page "#study-card [data-lemma-morphology='true']"))))

                  (.click (.locator page "#study-stream-history [data-history-index='1'] a[data-inflection-class='verb-irregular-byc']"))
                  (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === true")
                  (is (= "verb-irregular-byc" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-highlight")))
                  (.click (.locator page "#inflection-guide-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === false")
                  (is (= "w" (.textContent (.locator page "#study-card-headword"))))
                  (is (= 1 (.count (.locator page "#study-stream-history [data-study-history-card]"))))

                  (.selectOption (.locator page "#preview-recall-direction") "en-to-pl")
                  (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl' && document.querySelector('#study-card')?.dataset.lemmaSlug === 'być'")
                  (is (= 0 (.count (.locator page "#study-card [data-morphology-role='study-front']"))))
                  (is (not (.isVisible (.locator page "#study-card-back"))))
                  (is (not (str/includes? (.textContent (.locator page "#study-card-production-prompt")) "jestem")))

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (is (.isVisible (.locator page "#study-card-back [data-morphology-role='study-back'] a[data-inflection-class='verb-irregular-byc']")))
                  (is (str/includes? (.textContent (.locator page "#study-card-back [data-principal-parts='true']"))
                                     "jestem, jesteś"))
                  (is (not (str/includes? (.textContent (.locator page "#study-card-grammar")) "będę, będziesz")))
                  (is (empty? @errors)))))

            (testing "signed-in Study preserves unsaved Personal Note drafts when opening and closing the Inflection Guide overlay"
              (with-open [context (.newContext browser)
                          page (.newPage context)]
                (let [errors (atom [])]
                  (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout page 15000)
                  (.addInitScript context stub-audio-js)

                  (sign-in-browser! page origin "inflect-study@example.org" "/study")
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!customElements.get('sb-modal') && !!customElements.get('sb-tabs') && !!window.__lemmaInflectionGuide")

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (.click (.locator page "#add-personal-note-btn"))
                  (.waitFor (.locator page "#personal-note-input"))
                  (.fill (.locator page "#personal-note-input") "Unsaved draft note about być")

                  (.click (.locator page "#study-card a[data-inflection-class='verb-irregular-byc']"))
                  (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === true")
                  (.click (.locator page "#inflection-guide-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === false")

                  (is (.isVisible (.locator page "#personal-note-form")))
                  (is (= "Unsaved draft note about być" (.inputValue (.locator page "#personal-note-input"))))
                  (is (empty? @errors))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest study-card-focus-prompts-and-collapsible-card-back-details-browser-journey
  (let [dir (.toFile (Files/createTempDirectory "lemma-study-focus-details-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start opts)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            origin (str "http://127.0.0.1:" port)]
        (try
          (lemmas/load-representative-catalogue! ctx)
          (is (nil? (:cognitect.anomalies/category
                     (lemmas/publish-profile!
                      ctx
                      {:slug "kino"
                       :lemma "kino"
                       :rank 1
                       :summary "Cinema or movie theater."
                       :senses [{:pos :noun
                                 :gloss "cinema; movie theater"
                                 :when-to-use "Going out to watch a film."
                                 :patterns [{:polish "Idę do **kina**." :english "I am going to the cinema."}]}]
                       :extended-senses []
                       :grammar {:inflection-classes [{:class :noun-neut-o-e}]
                                 :inflection-note "Regular neuter -o noun."}
                       :pitfall nil
                       :surface-forms [{:form "kina" :frequency 50 :label "genitive sg"}]
                       :connections []}))))
          (let [signed-in-prov (create-account! ctx "focus-signed-in@example.org")
                signed-in-id (-> signed-in-prov :command/result :user-id)
                brand-new-prov (create-account! ctx "focus-brand-new@example.org")
                brand-new-id (-> brand-new-prov :command/result :user-id)
                returning-prov (create-account! ctx "focus-returning@example.org")
                returning-id (-> returning-prov :command/result :user-id)]
            (is (some? signed-in-id))
            (is (some? brand-new-id))
            (is (some? returning-id))

            (is (nil? (:cognitect.anomalies/category
                       (lemmas/set-card-back-details-preference!
                        (assoc ctx :auth-claims {:user-id returning-id :email "focus-returning@example.org"})
                        false))))

            (with-open [playwright (Playwright/create)
                        browser (.launch (.chromium playwright))]

              (testing "signed-in Learner sees adaptive focus prompts, omission when no extra details, default-collapsed sync across Study Stream with scroll/focus preservation, and cross-session Account persistence"
                (let [session-cookies (atom nil)]
                  (with-open [context (.newContext browser)
                              page (.newPage context)]
                    (let [errors (atom [])]
                      (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                      (.setDefaultTimeout page 15000)
                      (.addInitScript context stub-audio-js)

                      (sign-in-browser! page origin "focus-signed-in@example.org" "/study")
                      (.waitFor (.locator page "#study-card"))
                      (reset! session-cookies (.cookies context))
                      (.waitForFunction page "() => !!customElements.get('sb-details') && !!window.__lemmaStudyStream")

                    (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                    (is (= "What are the meanings of this lemma? Focus first on primary meaning (numbered 1)."
                           (.textContent (.locator page "#study-card-focus-prompt"))))
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (false? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))
                    (is (.isVisible (.locator page "#study-personal-note-section")))
                    (is (.isVisible (.locator page "#study-open-profile-link")))
                    (.click (.locator page "#rate-good"))

                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'kino' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")
                    (is (= "What is the meaning of this lemma?"
                           (.textContent (.locator page "#study-card-focus-prompt"))))
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (= 0 (.count (.locator page "#study-card-extra-details"))))
                    (is (.isVisible (.locator page "#study-personal-note-section")))
                    (is (.isVisible (.locator page "#study-open-profile-link")))
                    (.click (.locator page "#rate-good"))

                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'w' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 2")
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (false? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))
                    (is (false? (.evaluate page "() => document.querySelector('#study-stream-history [data-history-index=\"1\"] sb-details[data-study-extra-details]')?.open")))

                    (.scrollIntoViewIfNeeded (.locator page "#study-card-extra-details summary"))
                    (let [top-before (.evaluate page "() => document.querySelector('#study-card-extra-details').getBoundingClientRect().top")]
                      (.click (.locator page "#study-card-extra-details summary"))
                      (.waitForFunction page "() => document.querySelector('#study-card-extra-details')?.open === true && document.querySelector('#study-stream-history [data-history-index=\"1\"] sb-details[data-study-extra-details]')?.open === true")
                      (.waitForFunction page "() => document.querySelector('main#app')?.dataset.expandCardBackDetails === 'true'")
                      (let [top-after (.evaluate page "() => document.querySelector('#study-card-extra-details').getBoundingClientRect().top")]
                        (is (< (Math/abs (- (double top-after) (double top-before))) 15.0)
                            "Expanding extra details must anchor scroll to the clicked card so sibling history cards above do not jump it out of view"))
                      (is (= "study-card-extra-details" (.evaluate page "() => document.activeElement?.id")))
                      (is (= "Hide extra details" (.getAttribute (.locator page "#study-card-extra-details") "summary")))
                      (is (true? (:expand-card-back-details (lemmas/learner-study-settings ctx signed-in-id)))))

                    (.click (.locator page "#rate-good"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'nie' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 3")
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (true? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))

                    (.click (.locator page "#open-settings-btn"))
                    (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                    (.selectOption (.locator page "#settings-recall-direction") "en-to-pl")
                    (.click (.locator page "#save-settings-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl' && document.querySelector('#study-card')?.dataset.lemmaSlug === 'być'")
                    (is (= "What lemma has these meanings?"
                           (.textContent (.locator page "#study-card-focus-prompt"))))
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (true? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))
                    (is (.isVisible (.locator page "#study-card-answer")))

                    (.click (.locator page "#study-stream-history [data-history-index='1'] sb-details[data-study-extra-details] summary"))
                    (.waitForFunction page "() => document.querySelector('#study-card-extra-details')?.open === false && document.querySelector('#study-stream-history [data-history-index=\"1\"] sb-details[data-study-extra-details]')?.open === false")
                    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.expandCardBackDetails === 'false'")
                    (is (.isVisible (.locator page "#study-card-answer")))
                    (is (.isVisible (.locator page "#study-card-answer [data-morphology-role='study-back']")))
                    (is (.isVisible (.locator page "#study-personal-note-section")))
                    (is (.isVisible (.locator page "#study-open-profile-link")))
                    (is (false? (:expand-card-back-details (lemmas/learner-study-settings ctx signed-in-id))))

                    (.click (.locator page "#rate-good"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'kino' && document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl'")
                    (is (= "What lemma has this meaning?"
                           (.textContent (.locator page "#study-card-focus-prompt"))))

                    (is (nil? (:cognitect.anomalies/category
                               (lemmas/set-card-back-details-preference!
                                (assoc ctx :auth-claims {:user-id signed-in-id :email "focus-signed-in@example.org"})
                                true))))
                    (is (empty? @errors))))

                  (with-open [other-device (.newContext browser)
                              page2 (.newPage other-device)]
                    (let [errors (atom [])]
                      (.onPageError page2 (reify Consumer (accept [_ err] (swap! errors conj err))))
                      (.setDefaultTimeout page2 15000)
                      (.addInitScript other-device stub-audio-js)
                      (.addCookies other-device @session-cookies)

                      (.navigate page2 (str origin "/study"))
                      (.waitFor (.locator page2 "#study-card"))
                      (.waitForFunction page2 "() => !!customElements.get('sb-details') && !!window.__lemmaStudyStream")

                      (.click (.locator page2 "#reveal-answer-btn"))
                      (.waitFor (.locator page2 "#study-card-back"))
                      (.click (.locator page2 "#rate-good"))
                      (.waitForFunction page2 "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'w'")
                      (.click (.locator page2 "#reveal-answer-btn"))
                      (.waitFor (.locator page2 "#study-card-back"))
                      (is (true? (.evaluate page2 "() => document.querySelector('#study-card-extra-details')?.open")))
                      (is (empty? @errors))))))

              (testing "signed-out Study Preview persists card-back preference locally across reloads and migrates into a brand-new Account"
                (with-open [context (.newContext browser)
                            page (.newPage context)]
                  (let [errors (atom [])]
                    (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                    (.setDefaultTimeout page 15000)
                    (.addInitScript context stub-audio-js)

                    (.navigate page (str origin "/study"))
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => !!customElements.get('sb-details') && !!window.__lemmaStudyPreview && !!window.__lemmaStudyStream && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")

                    (is (= "What are the meanings of this lemma? Focus first on primary meaning (numbered 1)."
                           (.textContent (.locator page "#study-card-focus-prompt"))))
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (false? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))
                    (.click (.locator page "#study-card-extra-details summary"))
                    (.waitForFunction page "() => document.querySelector('#study-card-extra-details')?.open === true")
                    (is (true? (.evaluate page "() => window.__lemmaStudyPreview.getExpandCardBackDetails()")))

                    (.reload page)
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.previewSynced === 'true' && document.querySelector('main#app')?.dataset.expandCardBackDetails === 'true'")
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (true? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))

                    (sign-in-browser! page origin "focus-brand-new@example.org" "/study")
                    (.waitFor (.locator page "#study-migration-summary"))
                    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.expandCardBackDetails === 'true'")
                    (.waitForFunction page "() => window.localStorage.getItem('lemma.study.preview.v1') === null")
                    (is (str/includes? (.textContent (.locator page "#study-migration-summary-text"))
                                       "expanded card-back details preference"))
                    (is (true? (:expand-card-back-details (lemmas/learner-study-settings ctx brand-new-id))))
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (true? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))
                    (is (empty? @errors)))))

              (testing "returning Account preserves its existing saved card-back preference during Study Preview sign-in migration"
                (with-open [context (.newContext browser)
                            page (.newPage context)]
                  (let [errors (atom [])]
                    (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                    (.setDefaultTimeout page 15000)
                    (.addInitScript context stub-audio-js)

                    (.navigate page (str origin "/study"))
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => !!customElements.get('sb-details') && !!window.__lemmaStudyPreview && !!window.__lemmaStudyStream && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")

                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (.click (.locator page "#study-card-extra-details summary"))
                    (.waitForFunction page "() => document.querySelector('#study-card-extra-details')?.open === true")

                    (sign-in-browser! page origin "focus-returning@example.org" "/study")
                    (.waitFor (.locator page "#study-migration-summary"))
                    (.waitForFunction page "() => window.localStorage.getItem('lemma.study.preview.v1') === null")
                    (is (str/includes? (.textContent (.locator page "#study-migration-summary-text"))
                                       "card-back details preference"))
                    (is (false? (:expand-card-back-details (lemmas/learner-study-settings ctx returning-id))))
                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (false? (.evaluate page "() => document.querySelector('#study-card-extra-details')?.open")))
                    (is (empty? @errors)))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest contextual-example-sentences-browser-test
  (let [dir (.toFile (Files/createTempDirectory "grain-lemma-examples-browser-test"
                                                (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start opts)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            origin (str "http://127.0.0.1:" port)]
        (try
          (lemmas/load-representative-catalogue! ctx)
          (is (nil? (:cognitect.anomalies/category
                     (lemmas/publish-profile!
                      ctx
                      {:slug "podobac"
                       :lemma "podobać się"
                       :rank 1
                       :summary "to appeal to, to like (podobać się) — obligatory reflexive verb with dative experiencer"
                       :senses [{:pos :verb
                                 :gloss "to appeal to, to like"
                                 :when-to-use "Used with a dative person to say that something pleases or appeals to someone."
                                 :patterns [{:polish "Bardzo **podoba** mi **się** to miasto." :english "I really like this city."}
                                            {:polish "Ten film **podoba się** wszystkim." :english "Everyone likes this movie."}]}
                                {:pos :verb
                                 :gloss "to please, to suit"
                                 :when-to-use "Informal way to say someone can do as they wish."
                                 :patterns [{:polish "Zrób to tak, jak ci **się podoba**." :english "Do it however you please."}]
                                 :register "colloquial"}]
                       :extended-senses []
                       :grammar {:verb-aspect :imperfective
                                 :reflexive-note "Obligatory reflexive verb taking 'się'."
                                 :inflection-classes [{:class :verb-conj-3-am}]
                                 :principal-parts {:non-past-1sg "podobam się" :non-past-2sg "podobasz się"}
                                 :inflection-note "Regular -am/-asz conjugation with obligatory się."}
                       :pitfall "The thing liked is the grammatical subject, and the person liking it goes in the dative."
                       :surface-forms [{:form "podoba" :frequency 12000 :label "it appeals to (present 3rd sg, with 'się')"}]
                       :connections []}))))
          (let [prov (create-account! ctx "examples-browser@example.org")
                user-id (-> prov :command/result :user-id)]
            (is (some? user-id))
            (with-open [playwright (Playwright/create)
                        browser (.launch (.chromium playwright))]

              (testing "signed-in Learner sees numbered bolded Polish-only Example Sentences on PL -> EN front, uniform blanks without się leaks on EN -> PL front, and bolded examples on backs and completed Study Stream cards"
                (with-open [context (.newContext browser)
                            page (.newPage context)]
                  (let [errors (atom [])]
                    (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                    (.setDefaultTimeout page 15000)
                    (.addInitScript context stub-audio-js)

                    (sign-in-browser! page origin "examples-browser@example.org" "/study")
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => !!window.__lemmaStudyStream")

                    (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                    (let [rec-text (.textContent (.locator page "#study-card-recognition-examples"))
                          bold-targets (.allTextContents (.locator page "#study-card-recognition-examples [data-lemma-target='true']"))]
                      (is (= 3 (.count (.locator page "#study-card-recognition-examples > ol > li"))))
                      (is (str/includes? rec-text "Verb"))
                      (is (str/includes? rec-text "Jestem w domu."))
                      (is (str/includes? rec-text "Jutro będzie spotkanie."))
                      (is (not (str/includes? rec-text "I am at home.")))
                      (is (not (str/includes? rec-text "to be")))
                      (is (not (str/includes? rec-text "po obiedzie")))
                      (is (not (str/includes? rec-text "**")))
                      (is (some #{"Jestem"} bold-targets))
                      (is (some #{"jest"} bold-targets))
                      (is (some #{"będzie"} bold-targets)))

                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (let [back-text (.textContent (.locator page "#study-card-back"))
                          back-bolds (.allTextContents (.locator page "#study-card-back [data-lemma-target='true']"))]
                      (is (str/includes? back-text "Jestem w domu."))
                      (is (str/includes? back-text "I am at home."))
                      (is (not (str/includes? back-text "po obiedzie")))
                      (is (not (str/includes? back-text "**")))
                      (is (some #{"Jestem"} back-bolds)))

                    (.click (.locator page "#rate-good"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.lemmaSlug === 'podobac' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")
                    (is (= 1 (.count (.locator page "#study-stream-history [data-history-recognition-examples='true']"))))
                    (is (= 1 (.count (.locator page "#study-card-recognition-examples"))))
                    (is (pos? (.count (.locator page "#study-stream-history [data-history-card-back='true'] [data-lemma-target='true']"))))

                    (let [rec-text (.textContent (.locator page "#study-card-recognition-examples"))
                          bold-targets (.allTextContents (.locator page "#study-card-recognition-examples [data-lemma-target='true']"))]
                      (is (str/includes? rec-text "colloquial"))
                      (is (str/includes? rec-text "Bardzo podoba mi się to miasto."))
                      (is (not (str/includes? rec-text "I really like this city.")))
                      (is (some #{"podoba"} bold-targets))
                      (is (some #{"się"} bold-targets))
                      (is (some #{"podoba się"} bold-targets)))

                    (.click (.locator page "#open-settings-btn"))
                    (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                    (.selectOption (.locator page "#settings-recall-direction") "en-to-pl")
                    (.click (.locator page "#save-settings-btn"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl' && document.querySelector('#study-card')?.dataset.lemmaSlug === 'być'")

                    (let [prod-text (.textContent (.locator page "#study-card-production-prompt"))
                          blanks (.allTextContents (.locator page "#study-card-production-prompt [data-example-blank='true']"))]
                      (is (str/includes? prod-text "___ w domu."))
                      (is (str/includes? prod-text "I am at home."))
                      (is (not (str/includes? prod-text "Jestem")))
                      (is (not (str/includes? prod-text "to jest")))
                      (is (not (str/includes? prod-text "**")))
                      (is (every? #(= "___" %) blanks))
                      (is (= 0 (.count (.locator page "#study-card-production-prompt .study-example-en strong"))))
                      (is (not (.isVisible (.locator page "#study-card-headword")))))

                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (.click (.locator page "#rate-good"))
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl' && document.querySelector('#study-card')?.dataset.lemmaSlug === 'podobac'")

                    (let [prod-text (.textContent (.locator page "#study-card-production-prompt"))]
                      (is (str/includes? prod-text "Bardzo ___ mi to miasto."))
                      (is (str/includes? prod-text "I really like this city."))
                      (is (str/includes? prod-text "Ten film ___ wszystkim."))
                      (is (str/includes? prod-text "Zrób to tak, jak ci ___."))
                      (is (not (str/includes? prod-text "się")))
                      (is (not (str/includes? prod-text "podoba")))
                      (is (not (.isVisible (.locator page "#study-card-headword"))))
                      (is (= 0 (.count (.locator page "#study-card [data-morphology-role='study-front']")))))

                    (.click (.locator page "#reveal-answer-btn"))
                    (.waitFor (.locator page "#study-card-back"))
                    (is (.isVisible (.locator page "#study-card-headword")))
                    (is (= "podobać się" (.textContent (.locator page "#study-card-headword"))))
                    (is (str/includes? (.textContent (.locator page "#study-card-back")) "Bardzo podoba mi się to miasto."))
                    (is (pos? (.count (.locator page "#study-card-back [data-lemma-target='true']"))))
                    (is (empty? @errors)))))

              (testing "signed-out Study Preview and full Lemma Profile render contextual Example Sentences and bolded targets consistently across Core and Extended Senses"
                (with-open [context (.newContext browser)
                            page (.newPage context)]
                  (let [errors (atom [])]
                    (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                    (.setDefaultTimeout page 15000)
                    (.addInitScript context stub-audio-js)

                    (.navigate page (str origin "/study"))
                    (.waitFor (.locator page "#study-card"))
                    (.waitForFunction page "() => !!window.__lemmaStudyPreview && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")
                    (is (str/includes? (.textContent (.locator page "#study-card-recognition-examples")) "Jestem w domu."))
                    (is (not (str/includes? (.textContent (.locator page "#study-card-recognition-examples")) "I am at home.")))

                    (.selectOption (.locator page "#preview-recall-direction") "en-to-pl")
                    (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl'")
                    (is (str/includes? (.textContent (.locator page "#study-card-production-prompt")) "___ w domu."))
                    (is (str/includes? (.textContent (.locator page "#study-card-production-prompt")) "I am at home."))

                    (.navigate page (str origin "/lemmas/by%C4%87"))
                    (.waitFor (.locator page "#lemma-profile"))
                    (is (pos? (.count (.locator page "#lemma-senses [data-lemma-target='true']"))))
                    (is (not (str/includes? (.textContent (.locator page "#lemma-senses")) "**")))
                    (.click (.locator page "#lemma-extended-senses sb-details summary"))
                    (is (pos? (.count (.locator page "#lemma-extended-senses [data-lemma-target='true']"))))
                    (is (not (str/includes? (.textContent (.locator page "#lemma-extended-senses")) "**")))
                    (is (empty? @errors)))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest learner-glossary-study-spoiler-safety-context-preservation-and-handoff
  (let [dir (.toFile (Files/createTempDirectory "lemma-study-glossary-test-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start opts)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            origin (str "http://127.0.0.1:" port)]
        (try
          (lemmas/load-representative-catalogue! ctx)

          (with-open [playwright (Playwright/create)
                      browser (.launch (.chromium playwright))]
            (testing "signed-out Study Preview supports spoiler-safe lookup on unrevealed fronts, completed Study Stream cards, and Glossary <-> Inflection Guide overlay handoff"
              (with-open [context (.newContext browser)
                          page (.newPage context)]
                (let [errors (atom [])]
                  (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout page 15000)
                  (.addInitScript context stub-audio-js)

                  (.navigate page (str origin "/study"))
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!customElements.get('sb-modal') && !!window.__lemmaGlossary && !!window.__lemmaInflectionGuide && !!window.__lemmaStudyStream && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")

                  (is (= 0 (.count (.locator page "a[data-nav-link='reference'] [data-glossary-term]"))))
                  (is (= 0 (.count (.locator page "#open-known-lemmas-btn [data-glossary-term]"))))
                  (is (= 0 (.count (.locator page "#mark-known-btn [data-glossary-term]"))))
                  (is (= 0 (.count (.locator page "#study-open-profile-link [data-glossary-term]"))))

                  (is (= "lemma" (.textContent (.locator page "#study-card-focus-prompt button[data-glossary-term='lemma']"))))
                  (.click (.locator page "#study-card-focus-prompt button[data-glossary-term='lemma']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "lemma" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (is (str/includes? (.textContent (.locator page "#glossary-overlay-polish-name")) "lemat / forma podstawowa"))
                  (is (str/includes? (.textContent (.locator page "#glossary-overlay-lead")) "goes, went, and gone"))
                  (is (str/includes? (.textContent (.locator page "#glossary-overlay-lead")) "bać się"))
                  (is (str/includes? (.textContent (.locator page "#glossary-overlay-examples")) "być"))
                  (is (str/includes? (.textContent (.locator page "#glossary-overlay-examples")) "dom"))
                  (is (= 0 (.count (.locator page "#glossary-overlay-examples a"))))
                  (is (= 0 (.count (.locator page "#glossary-overlay-entry [data-glossary-term]"))))
                  (is (= 1 (.count (.locator page "#glossary-overlay-related button[data-glossary-overlay-jump='surface-form']"))))
                  (is (= 1 (.count (.locator page "#glossary-overlay-related button[data-glossary-overlay-jump='frequency-rank']"))))
                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
                  (is (not (.isVisible (.locator page "#study-card-back"))))

                  (.click (.locator page "#study-card [data-principal-parts='true'] button[data-glossary-term='principal-parts']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "principal-parts" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (is (= 0 (.count (.locator page "#glossary-overlay-examples a"))))
                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
                  (is (not (.isVisible (.locator page "#study-card-back"))))

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (.click (.locator page "#rate-good"))
                  (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")

                  (.click (.first (.locator page "#study-stream-history [data-history-index='1'] button[data-glossary-term]")))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
                  (is (= "w" (.textContent (.locator page "#study-card-headword"))))
                  (is (= 1 (.count (.locator page "#study-stream-history [data-study-history-card]"))))

                  (.selectOption (.locator page "#preview-recall-direction") "en-to-pl")
                  (.waitForFunction page "() => document.querySelector('#study-card')?.dataset.studyDirection === 'en-to-pl' && document.querySelector('#study-card')?.dataset.lemmaSlug === 'być'")
                  (is (not (.isVisible (.locator page "#study-card-headword"))))
                  (is (= "Imperfective verb" (.textContent (.locator page "#study-card-aspect"))))
                  (is (= 0 (.count (.locator page "#study-card-production-prompt .study-example-item [data-glossary-term]"))))

                  (is (= "lemma" (.textContent (.locator page "#study-card-focus-prompt button[data-glossary-term='lemma']"))))
                  (.click (.locator page "#study-card-focus-prompt button[data-glossary-term='lemma']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "lemma" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (is (not (.isVisible (.locator page "#study-card-headword"))))
                  (is (not (.isVisible (.locator page "#study-card-back"))))
                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
                  (is (not (.isVisible (.locator page "#study-card-headword"))))
                  (is (not (.isVisible (.locator page "#study-card-back"))))

                  (.click (.locator page "#study-card-aspect"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "imperfective" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (is (= 0 (.count (.locator page "#glossary-overlay-examples a"))))
                  (is (not (.isVisible (.locator page "#study-card-headword"))))

                  (.click (.first (.locator page "#glossary-overlay-inflections a[data-glossary-inflection-link='true']")))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false && document.getElementById('inflection-guide-modal')?.isOpen === true")
                  (is (= "verbs" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-tab")))
                  (is (.isVisible (.locator page "#inflection-overlay-back-glossary-btn")))

                  (.click (.locator page "#inflection-overlay-back-glossary-btn"))
                  (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === false && document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "imperfective" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))

                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
                  (is (not (.isVisible (.locator page "#study-card-back"))))
                  (is (not (.isVisible (.locator page "#study-card-headword"))))
                  (is (empty? @errors)))))

            (testing "signed-in Study preserves unsaved Personal Note drafts and unsaved FSRS-6 Settings edits across Glossary lookups"
              (with-open [context (.newContext browser)
                          page (.newPage context)]
                (let [errors (atom [])]
                  (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout page 15000)
                  (.addInitScript context stub-audio-js)

                  (sign-in-browser! page origin "glossary-study@example.org" "/study")
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!customElements.get('sb-modal') && !!window.__lemmaGlossary")

                  (is (= "lemma" (.textContent (.locator page "#study-card-focus-prompt button[data-glossary-term='lemma']"))))
                  (.click (.locator page "#study-card-focus-prompt button[data-glossary-term='lemma']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "lemma" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
                  (is (not (.isVisible (.locator page "#study-card-back"))))

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (.click (.locator page "#add-personal-note-btn"))
                  (.waitFor (.locator page "#personal-note-input"))
                  (.fill (.locator page "#personal-note-input") "Unsaved mnemonic preserved across glossary lookup")

                  (.click (.locator page "#study-card-back button[data-glossary-term='personal-note']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "personal-note" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
                  (is (.isVisible (.locator page "#personal-note-form")))
                  (is (= "Unsaved mnemonic preserved across glossary lookup"
                         (.inputValue (.locator page "#personal-note-input"))))

                  (.click (.locator page "#open-settings-btn"))
                  (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                  (.click (.locator page "#settings-advanced-details summary"))
                  (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.open === true")
                  (.fill (.locator page "#settings-max-interval") "240")
                  (.click (.locator page "#fsrs-settings-modal .study-field-label button[data-glossary-term='desired-retention']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "desired-retention" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false && document.getElementById('fsrs-settings-modal')?.isOpen === true")
                  (is (= "240" (.inputValue (.locator page "#settings-max-interval"))))
                  (is (empty? @errors))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest stytch-self-serve-signin-preview-migration-and-account-deletion-browser-journey
  (let [dir (.toFile (Files/createTempDirectory "stytch-browser-journey-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start opts)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))]
        (try
          (lemmas/load-representative-catalogue! ctx)
          (with-open [playwright (Playwright/create)
                      browser (.launch (.chromium playwright))
                      context (.newContext browser)
                      page (.newPage context)]
            (let [errors (atom [])
                  email "selfserve-delete@example.org"]
              (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
              (.setDefaultTimeout page 15000)
              (.addInitScript context stub-audio-js)

              (testing "signed-out preview -> in-tab 6-digit OTP sign-in -> automatic return to Study & immediate migration"
                (.navigate page (str origin "/study"))
                (.waitFor (.locator page "#study-card"))
                (.waitForFunction page "() => !!window.__lemmaStudyPreview && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")
                (is (= "być" (.textContent (.locator page "#study-card-headword"))))

                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (.click (.locator page "#rate-good"))
                (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w'")
                (.click (.locator page "#mark-known-btn"))
                (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie'")

                (.click (.locator page "#study-sign-in-link"))
                (.waitFor (.locator page "#auth-sign-in-page"))
                (.fill (.locator page "#auth-email-input") email)
                (.click (.locator page "#send-otp-btn"))
                (.waitFor (.locator page "#dev-otp-code"))
                (let [code (str/trim (.textContent (.locator page "#dev-otp-code")))]
                  (.fill (.locator page "#otp-code-input") code)
                  (.click (.locator page "#verify-otp-btn")))

                (.waitFor (.locator page "#study-migration-summary"))
                (is (str/includes? (.url page) "/study"))
                (let [summary (.textContent (.locator page "#study-migration-summary-text"))]
                  (is (str/includes? summary "1 preview review"))
                  (is (str/includes? summary "1 known lemma")))
                (.waitForFunction page "() => window.localStorage.getItem('lemma.study.preview.v1') === null")
                (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie' && document.querySelector('#count-known')?.textContent === 'Known: 1'")
                (is (= "nie" (.textContent (.locator page "#study-card-headword"))))

                (.click (.locator page "#reveal-answer-btn"))
                (.waitFor (.locator page "#study-card-back"))
                (.click (.locator page "#add-personal-note-btn"))
                (.waitFor (.locator page "#personal-note-input"))
                (.fill (.locator page "#personal-note-input") "Note before account deletion")
                (.click (.locator page "#save-personal-note-btn"))
                (.waitFor (.locator page "#study-personal-note-text")))

              (testing "Account page confirmed deletion signs out, erases study data, and Google OAuth re-signup starts clean"
                (.click (.locator page "a[data-nav-link='account']"))
                (.waitFor (.locator page "#account-page"))
                (is (= email (.textContent (.locator page "#account-email"))))
                (.waitForFunction page "() => !!customElements.get('sb-modal')")

                (.click (.locator page "#open-delete-account-modal-btn"))
                (.waitFor (.locator page "#delete-account-modal dialog:modal"))
                (.click (.locator page "#confirm-delete-account-btn"))
                (.waitFor (.locator page "#account-deleted-page"))
                (is (str/includes? (.textContent (.locator page "#account-deleted-page"))
                                   "Your account has been deleted"))

                (.click (.locator page "#deleted-sign-in-link"))
                (.waitFor (.locator page "#google-sign-in-btn"))
                (.click (.locator page "#google-sign-in-btn"))
                (.waitFor (.locator page "#local-google-oauth-page"))
                (.fill (.locator page "#local-google-email-input") email)
                (.click (.locator page "#local-google-continue-btn"))

                (.waitFor (.locator page "#study-card"))
                (is (str/includes? (.url page) "/study"))
                (is (= "być" (.textContent (.locator page "#study-card-headword"))))
                (is (= "Known: 0" (.textContent (.locator page "#count-known"))))
                (is (= "New: 30" (.textContent (.locator page "#count-new")))))

              (is (empty? @errors))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(deftest calendar-day-study-stream-milestones-and-learner-settings-browser-journey
  (let [dir (.toFile (Files/createTempDirectory "lemma-calendar-stream-" (make-array FileAttribute 0)))
        settings (config/load-env
                  {:env "dev"
                   :nrepl-port nil
                   :webserver/http-host "127.0.0.1"
                   :webserver/http-port 0
                   :event-store-conn/type :sqlite
                   :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start settings)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))]
        (try
          (lemmas/load-representative-catalogue! ctx)

          (with-open [playwright (Playwright/create)
                      browser (.launch (.chromium playwright))]

            (testing "signed-in Learner gets calendar-day Study Stream across reload and second device, persistent caught-up milestones with section titles, daily pacing guidance, and Learner settings with collapsed Advanced FSRS-6 section"
              (with-open [context (.newContext browser)
                          page (.newPage context)]
                (let [errors (atom [])]
                  (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout page 15000)
                  (.addInitScript context stub-audio-js)

                  (sign-in-browser! page origin "calendar@example.org" "/study")
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!window.__lemmaStudyStream && !!customElements.get('sb-details')")

                  (is (= "Learner settings" (.textContent (.locator page "#open-settings-btn"))))
                  (is (= 0 (.count (.locator page "#study-stream-history [data-caught-up-milestone]"))))

                  (.click (.locator page "#open-settings-btn"))
                  (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                  (is (= "Learner settings" (.getAttribute (.locator page "#fsrs-settings-modal") "heading")))
                  (is (.isVisible (.locator page "#settings-daily-new-limit")))
                  (is (.isVisible (.locator page "#settings-timezone")))
                  (is (.isVisible (.locator page "#settings-recall-direction")))
                  (is (false? (.evaluate page "() => Boolean(document.querySelector('#settings-advanced-details')?.open)")))
                  (is (= 0 (.count (.locator page "#settings-advanced-customized-badge"))))

                  (.click (.locator page "#settings-advanced-details summary"))
                  (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.open === true")
                  (is (str/includes? (.textContent (.locator page "#settings-advanced-warning")) "FSRS-6"))
                  (.fill (.locator page "#settings-retention") "0.5")
                  (.click (.locator page "#settings-advanced-details summary"))
                  (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.open === false")
                  (.click (.locator page "#save-settings-btn"))
                  (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.open === true && !document.querySelector('#settings-advanced-error')?.hidden")
                  (is (true? (.evaluate page "() => document.getElementById('fsrs-settings-modal')?.isOpen === true")))

                  (.fill (.locator page "#settings-retention") "0.9")
                  (.fill (.locator page "#settings-weights") (str/join ", " (repeat 21 "-1")))
                  (.click (.locator page "#save-settings-btn"))
                  (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.open === true && !document.querySelector('#settings-advanced-error')?.hidden")
                  (is (true? (.evaluate page "() => document.getElementById('fsrs-settings-modal')?.isOpen === true")))

                  (.fill (.locator page "#settings-weights") "")
                  (.fill (.locator page "#settings-daily-new-limit") "2")
                  (.fill (.locator page "#settings-retention") "0.85")
                  (.click (.locator page "#save-settings-btn"))
                  (.waitForFunction page "() => document.getElementById('fsrs-settings-modal')?.isOpen === false")
                  (.waitForFunction page "() => document.querySelector('#settings-advanced-details')?.dataset.advancedCustomized === 'true'")

                  (.click (.locator page "#open-settings-btn"))
                  (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                  (is (false? (.evaluate page "() => Boolean(document.querySelector('#settings-advanced-details')?.open)")))
                  (is (= 1 (.count (.locator page "#settings-advanced-customized-badge"))))
                  (is (= "Customized" (.textContent (.locator page "#settings-advanced-customized-badge"))))
                  (.click (.locator page "#fsrs-settings-modal button[data-sb-close='cancel']"))
                  (.waitForFunction page "() => document.getElementById('fsrs-settings-modal')?.isOpen === false")

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (.click (.locator page "#rate-good"))
                  (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w'")
                  (.click (.locator page "#mark-known-btn"))
                  (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie'")

                  (.click (.locator page "a[data-nav-link='reference']"))
                  (.waitFor (.locator page "#lemma-results"))
                  (.click (.locator page "li[data-lemma-slug='okno'] button[data-toggle-known-lemma='okno']"))
                  (.waitForFunction page "() => document.querySelector('li[data-lemma-slug=\"okno\"] [data-lemma-study-status]')?.textContent === 'Already known'")
                  (.click (.locator page "a[data-nav-link='study']"))
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!window.__lemmaStudyStream && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 2")

                  (is (= ["być" "w"]
                         (vec (.evaluate page "() => Array.from(document.querySelectorAll('#study-stream-history [data-study-history-card]')).map(el => el.dataset.lemmaSlug)"))))
                  (.waitForFunction page "() => window.scrollY > 100 && document.querySelector('#study-jump-popover')?.hidden === true")

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (.click (.locator page "#rate-good"))
                  (.waitForFunction page "() => document.querySelector('#study-empty')?.dataset.caughtUp === 'true'")
                  (is (str/includes? (.textContent (.locator page "#study-caught-up-guidance")) "daily new-card limit"))
                  (.click (.locator page "#study-caught-up-settings-btn"))
                  (.waitFor (.locator page "#fsrs-settings-modal dialog:modal"))
                  (is (false? (.evaluate page "() => Boolean(document.querySelector('#settings-advanced-details')?.open)")))
                  (.click (.locator page "#fsrs-settings-modal button[data-sb-close='cancel']"))
                  (.waitForFunction page "() => document.getElementById('fsrs-settings-modal')?.isOpen === false")

                  (.click (.locator page "#study-extra-new-btn"))
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => document.querySelectorAll('#study-stream-history [data-caught-up-archived=\"true\"]').length === 1")
                  (is (= 1 (.count (.locator page "#study-stream-history [data-stream-section='extra-new']"))))
                  (is (str/includes? (.textContent (.locator page "#study-stream-history [data-stream-section-header='extra-new']")) "Extra new cards"))
                  (is (true? (.evaluate page "() => Array.from(document.querySelectorAll('#study-stream-history [data-caught-up-archived=\"true\"] button')).every(b => b.disabled)")))

                  (.reload page)
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!window.__lemmaStudyStream && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 3")
                  (is (= 1 (.count (.locator page "#study-stream-history [data-caught-up-archived='true']"))))
                  (is (= 1 (.count (.locator page "#study-stream-history [data-stream-section='extra-new']"))))
                  (.waitForFunction page "() => window.scrollY > 100 && document.querySelector('#study-jump-popover')?.hidden === true")

                  (with-open [device2-ctx (.newContext browser)
                              device2-page (.newPage device2-ctx)]
                    (.setDefaultTimeout device2-page 15000)
                    (.addInitScript device2-ctx stub-audio-js)
                    (.addCookies device2-ctx (.cookies context))
                    (.navigate device2-page (str origin "/study"))
                    (.waitFor (.locator device2-page "#study-card"))
                    (.waitForFunction device2-page "() => document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 3")
                    (is (= 1 (.count (.locator device2-page "#study-stream-history [data-caught-up-archived='true']"))))
                    (is (= 1 (.count (.locator device2-page "#study-stream-history [data-stream-section='extra-new']"))))
                    (.waitForFunction device2-page "() => window.scrollY > 100"))
                  (is (empty? @errors)))))

            (testing "signed-out Study Preview persists calendar-day Study Stream across reload, shows Learner settings sign-in prompt, and migrates today's reviews into signed-in Study Stream"
              (with-open [context (.newContext browser)
                          page (.newPage context)]
                (let [errors (atom [])]
                  (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout page 15000)
                  (.addInitScript context stub-audio-js)

                  (.navigate page (str origin "/study"))
                  (.waitFor (.locator page "#study-preview-notice"))
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!window.__lemmaStudyPreview && !!window.__lemmaStudyStream && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")

                  (is (= "Learner settings" (.textContent (.locator page "#open-settings-btn"))))
                  (.click (.locator page "#open-settings-btn"))
                  (.waitFor (.locator page "#preview-settings-modal dialog:modal"))
                  (is (= "Learner settings" (.getAttribute (.locator page "#preview-settings-modal") "heading")))
                  (is (.isVisible (.locator page "#preview-settings-sign-in-link")))
                  (.click (.locator page "#preview-settings-modal button[data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('preview-settings-modal')?.isOpen === false")

                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (.click (.locator page "#rate-good"))
                  (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'w' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")
                  (.click (.locator page "#mark-known-btn"))
                  (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 2")

                  (.reload page)
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => document.querySelector('#study-card-headword')?.textContent === 'nie' && document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 2")
                  (.waitForFunction page "() => window.scrollY > 100 && document.querySelector('#study-jump-popover')?.hidden === true")

                  (sign-in-browser! page origin "preview-cal@example.org" "/study")
                  (.waitFor (.locator page "#study-migration-summary"))
                  (.waitForFunction page "() => document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 2")
                  (is (= ["być" "w"]
                         (vec (.evaluate page "() => Array.from(document.querySelectorAll('#study-stream-history [data-study-history-card]')).map(el => el.dataset.lemmaSlug)"))))
                  (is (empty? @errors))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

;; --- Public Landing Page Browser & Signed-In Routing ---

(defn- http-get-no-redirect [url]
  (let [client (-> (HttpClient/newBuilder)
                   (.followRedirects HttpClient$Redirect/NEVER)
                   (.connectTimeout (Duration/ofSeconds 5))
                   .build)
        request (-> (HttpRequest/newBuilder (URI/create url))
                    (.timeout (Duration/ofSeconds 5))
                    (.GET)
                    .build)
        response (.send client request (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response)
     :location (.orElse (.firstValue (.headers response) "location") "")
     :body (.body response)}))

(deftest public-landing-page-and-signed-in-routing-browser-journey
  (let [dir (.toFile (Files/createTempDirectory "lemma-landing-browser-" (make-array FileAttribute 0)))
        settings (config/load-env
                  {:env "dev"
                   :nrepl-port nil
                   :webserver/http-host "127.0.0.1"
                   :webserver/http-port 0
                   :event-store-conn/type :sqlite
                   :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start settings)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))]
        (try
          (lemmas/load-representative-catalogue! ctx)

          (testing "signed-out GET / serves public landing page and landing-charts.js asset"
            (let [home (http-get-no-redirect (str origin "/"))
                  asset (http-get-no-redirect (str origin "/assets/landing-charts.js"))]
              (is (= 200 (:status home)))
              (is (= "" (:location home)))
              (is (= 200 (:status asset)))
              (is (str/includes? (:body asset) "__lemmaLandingChartsInitialized"))))

          (with-open [playwright (Playwright/create)
                      browser (.launch (.chromium playwright))]
            (testing "signed-out visitor explores KWJP100 graph, conceptual forgetting curve, glossary overlays, CTAs, and migrates preview on sign-in"
              (with-open [context (.newContext browser)
                          page (.newPage context)]
                (let [errors (atom [])]
                  (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout page 15000)
                  (.addInitScript context stub-audio-js)

                  (.navigate page (str origin "/"))
                  (.waitFor (.locator page "#landing-hero"))
                  (.waitFor (.locator page "#kwjp100-coverage-svg"))
                  (.waitForFunction page "() => !!window.__lemmaLandingChartsInitialized && !!window.__lemmaGlossary && !!customElements.get('sb-modal')")

                  (is (str/ends-with? (.url page) "/"))
                  (is (= "Lexibench — Faster language learning, built on a modern foundation." (.title page)))
                  (is (.isVisible (.locator page "a[data-nav-link='brand']")))
                  (is (str/includes? (.textContent (.locator page "a[data-nav-link='brand']")) "Lexibench"))
                  (is (str/includes? (.textContent (.locator page "#landing-hero-heading"))
                                     "Faster language learning, built on a modern foundation."))
                  (is (.isVisible (.locator page "#landing-hero-start-cta")))
                  (is (= "/study" (.getAttribute (.locator page "#landing-hero-start-cta") "href")))
                  (is (= "/auth/sign-in" (.getAttribute (.locator page "#landing-hero-sign-in-cta") "href")))
                  (is (= "/study" (.getAttribute (.locator page "#landing-bottom-start-cta") "href")))
                  (is (= "/reference" (.getAttribute (.locator page "a[data-landing-ref='reference']") "href")))
                  (is (= "/inflections" (.getAttribute (.locator page "a[data-landing-ref='inflections']") "href")))
                  (is (= "/glossary" (.getAttribute (.locator page "a[data-landing-ref='glossary']") "href")))

                  (is (= "42.4%" (.getAttribute (.locator page "button[data-milestone-rank='100']") "data-milestone-coverage")))
                  (is (= "58.4%" (.getAttribute (.locator page "button[data-milestone-rank='500']") "data-milestone-coverage")))
                  (is (= "66.3%" (.getAttribute (.locator page "button[data-milestone-rank='1000']") "data-milestone-coverage")))
                  (is (str/includes? (.textContent (.locator page "#landing-kwjp100-attribution")) "KWJP100"))
                  (is (str/includes? (.textContent (.locator page "#landing-kwjp100-attribution")) "CC-BY 4.0"))

                  (.click (.locator page "button[data-milestone-rank='500']"))
                  (.waitForFunction page "() => document.getElementById('kwjp100-chart-readout')?.textContent.includes('58.4%')")
                  (.evaluate page "() => { const el = document.getElementById('kwjp100-rank-slider'); el.value = '1000'; el.dispatchEvent(new Event('input', { bubbles: true })); }")
                  (.waitForFunction page "() => document.getElementById('kwjp100-chart-readout')?.textContent.includes('66.3%')")

                  (is (.isVisible (.locator page "#forgetting-curve-diagram")))
                  (is (str/includes? (.textContent (.locator page "#forgetting-curve-diagram")) "Conceptual illustration"))
                  (is (str/includes? (.textContent (.locator page "#landing-method-section")) "forgetting curve"))
                  (is (str/includes? (.textContent (.locator page "#landing-real-world-section")) "face-to-face or group"))

                  (.click (.first (.locator page "#landing-coverage-section button[data-glossary-term='corpus-coverage']")))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "corpus-coverage" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (is (str/ends-with? (.url page) "/"))
                  (.click (.locator page "#learner-glossary-modal button[data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")

                  (.click (.first (.locator page "#landing-method-section button[data-glossary-term='fsrs-6']")))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
                  (is (= "fsrs-6" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
                  (.click (.locator page "#learner-glossary-modal button[data-sb-close='close']"))
                  (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")

                  (.click (.locator page "#landing-hero-start-cta"))
                  (.waitFor (.locator page "#study-preview-notice"))
                  (.waitFor (.locator page "#study-card"))
                  (.waitForFunction page "() => !!window.__lemmaStudyPreview && !document.querySelector('#study-card')?.hasAttribute('data-preview-pending')")
                  (.click (.locator page "#reveal-answer-btn"))
                  (.waitFor (.locator page "#study-card-back"))
                  (.click (.locator page "#rate-good"))
                  (.waitForFunction page "() => document.querySelectorAll('#study-stream-history [data-study-history-card]').length === 1")

                  (sign-in-browser! page origin "landing-learner@example.org" "/study")
                  (.waitFor (.locator page "#study-migration-summary"))
                  (is (str/ends-with? (.url page) "/study"))

                  (testing "visiting / while signed in routes directly to /study without showing the landing page"
                    (.navigate page (str origin "/"))
                    (.waitFor (.locator page "#study-card"))
                    (is (str/ends-with? (.url page) "/study"))
                    (is (= 0 (.count (.locator page "#landing-hero")))))

                  (is (empty? @errors)))))

            (testing "landing page renders cleanly on small mobile viewport with reduced motion"
              (with-open [mobile-ctx (.newContext browser (-> (Browser$NewContextOptions.)
                                                              (.setViewportSize 390 844)
                                                              (.setReducedMotion ReducedMotion/REDUCE)))
                          mobile-page (.newPage mobile-ctx)]
                (let [errors (atom [])]
                  (.onPageError mobile-page (reify Consumer (accept [_ err] (swap! errors conj err))))
                  (.setDefaultTimeout mobile-page 15000)
                  (.navigate mobile-page (str origin "/"))
                  (.waitFor (.locator mobile-page "#landing-hero"))
                  (.waitFor (.locator mobile-page "#kwjp100-coverage-svg"))
                  (.waitFor (.locator mobile-page "#forgetting-curve-diagram"))
                  (is (<= (.evaluate mobile-page "() => document.documentElement.scrollWidth")
                          (+ 2 (.evaluate mobile-page "() => window.innerWidth"))))
                  (is (empty? @errors))))))
          (finally (app/stop system))))
      (finally
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

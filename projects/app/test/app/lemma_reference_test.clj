(ns app.lemma-reference-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.transit :as transit]
            [config.core :as config]
            [app.lemma-service.interface :as lemmas]
            [app.web-api.core :as app])
  (:import [com.microsoft.playwright Playwright Route Route$FulfillOptions]
           [java.io ByteArrayInputStream ByteArrayOutputStream]
           [java.net URI URLEncoder]
           [java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers]
           [java.nio.charset StandardCharsets]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]
           [java.util.function Consumer]))

(defn- with-running-app [f]
  (let [dir (.toFile (Files/createTempDirectory "lemma-app-test-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})
        system (app/start opts)]
    (try
      (let [ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            base-url (str "http://127.0.0.1:" port)]
        (lemmas/load-representative-catalogue! ctx)
        (f {:ctx ctx :base-url base-url}))
      (finally
        (app/stop system)
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(defn- transit-bytes [value]
  (let [out (ByteArrayOutputStream.)]
    (transit/write (transit/writer out :json) value)
    (.toByteArray out)))

(defn- post-transit [url payload]
  (let [request (-> (HttpRequest/newBuilder (URI/create url))
                    (.timeout (Duration/ofSeconds 5))
                    (.header "Content-Type" "application/transit+json")
                    (.POST (HttpRequest$BodyPublishers/ofByteArray (transit-bytes payload)))
                    .build)
        response (.send (HttpClient/newHttpClient) request (HttpResponse$BodyHandlers/ofByteArray))]
    [(.statusCode response)
     (transit/read (transit/reader (ByteArrayInputStream. (.body response)) :json))]))

(defn- http-get [url]
  (let [request (-> (HttpRequest/newBuilder (URI/create url))
                    (.timeout (Duration/ofSeconds 5))
                    (.GET)
                    .build)
        response (.send (HttpClient/newHttpClient) request (HttpResponse$BodyHandlers/ofString))]
    [(.statusCode response) (.body response)]))

(defn- http-request-bytes
  ([method url] (http-request-bytes method url {}))
  ([method url headers]
   (let [builder (-> (HttpRequest/newBuilder (URI/create url))
                     (.timeout (Duration/ofSeconds 5)))
         builder (reduce (fn [b [k v]] (.header b k v)) builder headers)
         builder (case method
                   :head (.method builder "HEAD" (HttpRequest$BodyPublishers/noBody))
                   (.GET builder))
         response (.send (HttpClient/newHttpClient) (.build builder) (HttpResponse$BodyHandlers/ofByteArray))]
     {:status (.statusCode response)
      :headers (into {} (map (fn [[k vs]] [(str/lower-case k) (first vs)])) (.map (.headers response)))
      :body (.body response)})))

(defn- encode-segment [s]
  (URLEncoder/encode s StandardCharsets/UTF_8))

;; --- Public Unauthenticated HTTP Query and Route Acceptance ---

(deftest public-http-queries-and-routes
  (with-running-app
    (fn [{:keys [base-url]}]
      (testing "public /reference, /lemmas/:slug, static assets and /lemmas/:slug/audio work without authentication"
        (let [[list-status list-body] (http-get (str base-url "/reference"))
              [prof-status prof-body] (http-get (str base-url "/lemmas/" (encode-segment "wziąć")))
              [asset-status asset-body] (http-get (str base-url "/assets/starbase-details-944a4431231b.js"))
              [toggle-status toggle-body] (http-get (str base-url "/assets/starbase-toggle-3ac44fbb4e28.js"))
              [tabs-status tabs-body] (http-get (str base-url "/assets/starbase-tabs-5732213a5751.js"))
              [inflect-js-status inflect-js-body] (http-get (str base-url "/assets/inflection-guide.js"))
              [inflect-page-status inflect-page-body] (http-get (str base-url "/inflections"))
              [inflect-deep-status inflect-deep-body] (http-get (str base-url "/inflections?tab=verbs&class=verb-conj-1"))
              [inflect-bad-status inflect-bad-body] (http-get (str base-url "/inflections?tab=bogus&class=missing"))
              [audio-js-status audio-js-body] (http-get (str base-url "/assets/lemma-audio.js"))
              [scroll-js-status scroll-js-body] (http-get (str base-url "/assets/reference-scroll.js"))
              [legacy-page-status legacy-page-body] (http-get (str base-url "/reference?page=3"))
              [legacy-search-status legacy-search-body] (http-get (str base-url "/reference?q=ma&page=2"))
              [no-ext-status _] (http-get (str base-url "/lemmas/" (encode-segment "stół")))
              wav-full (http-request-bytes :get (str base-url "/lemmas/" (encode-segment "wziąć") "/audio"))
              wav-head (http-request-bytes :head (str base-url "/lemmas/" (encode-segment "wziąć") "/audio"))
              wav-range (http-request-bytes :get (str base-url "/lemmas/" (encode-segment "wziąć") "/audio")
                                            {"Range" "bytes=0-63"})
              wav-missing-clip (http-request-bytes :get (str base-url "/lemmas/" (encode-segment "żółty") "/audio"))
              wav-unknown (http-request-bytes :get (str base-url "/lemmas/no-such-lemma/audio"))]
          (is (= 200 list-status))
          (is (str/includes? list-body "Polish Lemma Reference"))
          (is (= 200 prof-status))
          (is (str/includes? prof-body "Lemma Profile"))
          (is (str/includes? prof-body "starbase-details-944a4431231b.js"))
          (is (str/includes? prof-body "starbase-toggle-3ac44fbb4e28.js"))
          (is (= 200 asset-status))
          (is (str/includes? asset-body "sb-details"))
          (is (= 200 toggle-status))
          (is (str/includes? toggle-body "sb-toggle"))
          (is (= 200 tabs-status))
          (is (str/includes? tabs-body "sb-tabs"))
          (is (= 200 inflect-js-status))
          (is (str/includes? inflect-js-body "starbase-tabs-5732213a5751.js"))
          (is (= 200 inflect-page-status))
          (is (str/includes? inflect-page-body "Polish Inflection Guide"))
          (is (= 200 inflect-deep-status))
          (is (str/includes? inflect-deep-body "/inflections/__stream"))
          (is (= 200 inflect-bad-status))
          (is (str/includes? inflect-bad-body "Polish Inflection Guide"))
          (is (= 200 audio-js-status))
          (is (str/includes? audio-js-body "lemma.pronunciation.autoplay"))
          (is (= 200 scroll-js-status))
          (is (str/includes? scroll-js-body "lemma.reference.scrollRestore.v1"))
          (is (= 200 legacy-page-status))
          (is (str/includes? legacy-page-body "Polish Lemma Reference"))
          (is (not (str/includes? legacy-page-body "lemma-pagination")))
          (is (= 200 legacy-search-status))
          (is (str/includes? legacy-search-body "/reference/__stream?q=ma"))
          (is (= 200 no-ext-status))
          (is (= 200 (:status wav-full)))
          (is (= "audio/wav" (get-in wav-full [:headers "content-type"])))
          (is (= "bytes" (get-in wav-full [:headers "accept-ranges"])))
          (is (= "RIFF" (String. ^bytes (:body wav-full) 0 4 "US-ASCII")))
          (is (= 200 (:status wav-head)))
          (is (= "audio/wav" (get-in wav-head [:headers "content-type"])))
          (is (= 0 (alength ^bytes (:body wav-head))))
          (is (= 206 (:status wav-range)))
          (is (= 64 (alength ^bytes (:body wav-range))))
          (is (str/starts-with? (get-in wav-range [:headers "content-range"]) "bytes 0-63/"))
          (is (= 404 (:status wav-missing-clip)))
          (is (= 404 (:status wav-unknown)))))

      (testing "public HTTP /query serves ranked browse, multi-match search, and direct profile"
        (let [[browse-status browse-body] (post-transit (str base-url "/query")
                                                        {:query {:query/name :lemma/browse :page 1 :limit 5}})
              [ma-status ma-body] (post-transit (str base-url "/query")
                                                {:query {:query/name :lemma/search :q "ma"}})
              [zolty-status zolty-body] (post-transit (str base-url "/query")
                                                      {:query {:query/name :lemma/search :q "zolty"}})
              [lord-status lord-body] (post-transit (str base-url "/query")
                                                    {:query {:query/name :lemma/search :q "lord"}})
              [prof-status prof-body] (post-transit (str base-url "/query")
                                                    {:query {:query/name :lemma/profile :slug "wziąć"}})
              [stol-status stol-body] (post-transit (str base-url "/query")
                                                    {:query {:query/name :lemma/profile :slug "stół"}})
              [missing-status _] (post-transit (str base-url "/query")
                                               {:query {:query/name :lemma/profile :slug "no-such-lemma"}})]
          (is (= 200 browse-status))
          (is (= ["być" "w" "nie" "mieć" "na"] (mapv :lemma (:entries browse-body))))
          (is (= 200 ma-status))
          (is (= ["mieć" "mój"] (mapv :lemma (:entries ma-body))))
          (is (= 200 zolty-status))
          (is (= ["żółty"] (mapv :lemma (:entries zolty-body))))
          (is (= 200 lord-status))
          (is (= ["pan"] (mapv :lemma (:entries lord-body))))
          (is (= :extended-english-gloss (-> lord-body :entries first :match-reason)))
          (is (= 200 prof-status))
          (is (= :perfective (get-in prof-body [:grammar :verb-aspect])))
          (is (= 2 (count (:extended-senses prof-body))))
          (is (= 200 stol-status))
          (is (= [] (:extended-senses stol-body)))
          (is (= 404 missing-status))))

      (testing "operator catalogue mutation command is rejected over public HTTP /command"
        (let [[status _] (post-transit (str base-url "/command")
                                       {:command {:command/name :lemma/retire-profile :slug "być"}})]
          (is (= 403 status)))))))

(deftest live-top-1000-catalogue-http-lookup-and-reflexive-search
  (let [dir (.toFile (Files/createTempDirectory "lemma-1000-app-test-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})
        system (app/start opts)]
    (try
      (let [ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            base-url (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))
            loaded (lemmas/ensure-seed-catalogue! ctx)]
        (is (= 1000 (:published loaded)))
        (let [[p1-status p1-body] (post-transit (str base-url "/query")
                                                {:query {:query/name :lemma/browse :page 1 :limit 50}})
              [p20-status p20-body] (post-transit (str base-url "/query")
                                                  {:query {:query/name :lemma/browse :page 20 :limit 50}})
              [ref-status ref-body] (post-transit (str base-url "/query")
                                                  {:query {:query/name :lemma/search :q "bać się"}})
              [stem-status stem-body] (post-transit (str base-url "/query")
                                                    {:query {:query/name :lemma/search :q "bać"}})
              [form-status form-body] (post-transit (str base-url "/query")
                                                    {:query {:query/name :lemma/search :q "boję się"}})
              [bac-html-status bac-html] (http-get (str base-url "/lemmas/" (encode-segment "bać")))
              [spot-html-status spot-html] (http-get (str base-url "/lemmas/" (encode-segment "spotykać")))
              bac-audio-before (http-request-bytes :get (str base-url "/lemmas/" (encode-segment "bać") "/audio"))]
          (is (= 200 p1-status))
          (is (= 1000 (:total p1-body)))
          (is (= "być" (-> p1-body :entries first :lemma)))
          (is (= 200 p20-status))
          (is (= "spotykać" (-> p20-body :entries last :lemma)))
          (is (= 200 ref-status))
          (is (= "bać się" (-> ref-body :entries first :lemma)))
          (is (= "bać" (-> ref-body :entries first :slug)))
          (is (= 200 stem-status))
          (is (= "bać się" (-> stem-body :entries first :lemma)))
          (is (= "bać" (-> stem-body :entries first :slug)))
          (is (= 200 form-status))
          (is (= "bać się" (-> form-body :entries first :lemma)))
          (is (= 200 bac-html-status))
          (is (str/includes? bac-html "/lemmas/bać/__stream"))
          (is (= 200 spot-html-status))
          (is (str/includes? spot-html "/lemmas/spotykać/__stream"))
          (is (= 200 (:status bac-audio-before)))
          (lemmas/retire-profile! ctx "bać")
          (let [bac-audio-after (http-request-bytes :get (str base-url "/lemmas/" (encode-segment "bać") "/audio"))]
            (is (= 404 (:status bac-audio-after))))))
      (finally
        (app/stop system)
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

;; --- Cross-Browser Playwright Acceptance ---

(defn- exercise-learner-journey [page base-url]
  (let [errors (atom [])]
    (.onPageError page (reify Consumer (accept [_ msg] (swap! errors conj msg))))
    (.setDefaultTimeout page 10000)
    (.navigate page (str base-url "/reference"))
    (.waitFor (.locator page "#lemma-search"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!customElements.get('sb-details')")
    (is (str/includes? (.textContent (.locator page "#lemma-results")) "być"))

    (.fill (.locator page "#lemma-search") "ma")
    (.waitForFunction page
                      "() => {
                         const text = document.querySelector('#lemma-result-summary')?.textContent || '';
                         return text.includes('2 matching lemmas for \"ma\"');
                       }")
    (let [results-text (.textContent (.locator page "#lemma-results"))]
      (is (str/includes? results-text "mieć"))
      (is (str/includes? results-text "mój")))

    (.fill (.locator page "#lemma-search") "zolty")
    (.waitForFunction page
                      "() => (document.querySelector('#lemma-results')?.textContent || '').includes('żółty')")

    (.fill (.locator page "#lemma-search") "supposed")
    (.waitForFunction page
                      "() => (document.querySelector('#lemma-results')?.textContent || '').includes('mieć')")

    (.fill (.locator page "#lemma-search") "lord")
    (.waitForFunction page
                      "() => (document.querySelector('#lemma-results')?.textContent || '').includes('pan')")
    (is (str/includes? (.textContent (.locator page "#lemma-results")) "Extended sense"))

    (.fill (.locator page "#lemma-search") "xyzzypl")
    (.waitFor (.locator page "#lemma-empty"))
    (is (str/includes? (.textContent (.locator page "#lemma-empty")) "No matching lemmas found"))

    (.fill (.locator page "#lemma-search") "weź")
    (.waitForFunction page
                      "() => (document.querySelector('#lemma-results')?.textContent || '').includes('wziąć')")
    (is (= 0 (.count (.locator page "[data-lemma-glance-trigger]"))))
    (is (= 0 (.count (.locator page "#lemma-glance-dialog"))))

    (.click (.locator page "#lemma-results a.lemma-link"))
    (.waitFor (.locator page "#lemma-profile"))
    (.waitForFunction page "() => !!customElements.get('sb-details') && !!document.querySelector('#lemma-extended-senses sb-details')")
    (is (= "wziąć" (.textContent (.locator page "#lemma-profile h1"))))
    (is (false? (.evaluate page "document.querySelector('#lemma-extended-senses sb-details').open")))
    (is (= "false" (.evaluate page "document.querySelector('#lemma-extended-senses sb-details').shadowRoot.querySelector('summary').getAttribute('aria-expanded')")))
    (.click (.locator page "#lemma-extended-senses sb-details summary"))
    (.waitForFunction page "() => document.querySelector('#lemma-extended-senses sb-details')?.open === true")
    (is (= "true" (.evaluate page "document.querySelector('#lemma-extended-senses sb-details').shadowRoot.querySelector('summary').getAttribute('aria-expanded')")))
    (let [ext-text (.textContent (.locator page "#lemma-extended-senses"))]
      (is (str/includes? ext-text "to marry, to take as a spouse"))
      (is (str/includes? ext-text "come on, go ahead"))
      (is (str/includes? ext-text "Particle"))
      (is (str/includes? ext-text "formal"))
      (is (str/includes? ext-text "colloquial")))
    (is (str/includes? (.textContent (.locator page "#lemma-surface-forms")) "weź"))
    (is (str/includes? (.textContent (.locator page "#lemma-pitfall")) "wziąść"))
    (is (= "brać" (.getAttribute (.locator page "[data-target-lemma='brać']") "data-target-lemma")))
    (is (= "true" (.getAttribute (.locator page "[data-target-lemma='brać']") "data-in-catalogue")))
    (is (= 0 (.count (.locator page "[data-connection-link-target='wziąć']"))))
    (is (= "false" (.getAttribute (.locator page "[data-target-lemma='udział']") "data-in-catalogue")))
    (is (= 0 (.count (.locator page "[data-target-lemma='udział'] a"))))

    (.click (.locator page "[data-target-lemma='brać'] a.lemma-connection-link"))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='brać']"))
    (is (= "brać" (.textContent (.locator page "#lemma-profile h1"))))
    (is (= 0 (.count (.locator page "[data-connection-link-target='brać']"))))
    (is (= "false" (.getAttribute (.locator page "[data-target-lemma='udział']") "data-in-catalogue")))
    (is (= 0 (.count (.locator page "[data-target-lemma='udział'] a"))))

    (.navigate page (str base-url "/lemmas/" (encode-segment "być")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='być']"))
    (is (= 0 (.count (.locator page "[data-connection-link-target='być']"))))
    (is (= "false" (.getAttribute (.locator page "[data-target-lemma='może']") "data-in-catalogue")))
    (is (= 0 (.count (.locator page "[data-target-lemma='może'] a"))))

    (.navigate page (str base-url "/lemmas/" (encode-segment "wiedzieć")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='wiedzieć']"))
    (is (= "false" (.getAttribute (.locator page "[data-target-lemma='umieć']") "data-in-catalogue")))
    (is (= 0 (.count (.locator page "[data-target-lemma='umieć'] a"))))
    (.click (.locator page "[data-target-lemma='znać'] a.lemma-connection-link"))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='znać']"))
    (is (= "znać" (.textContent (.locator page "#lemma-profile h1"))))
    (.goBack page)
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='wiedzieć']"))
    (is (= "wiedzieć" (.textContent (.locator page "#lemma-profile h1"))))

    (.navigate page (str base-url "/lemmas/" (encode-segment "nie")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='nie']"))
    (.click (.locator page "[data-connection-kind='fixed-expression'][data-target-lemma='mieć'] a.lemma-connection-link"))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='mieć']"))
    (is (= "mieć" (.textContent (.locator page "#lemma-profile h1"))))

    (.navigate page (str base-url "/lemmas/" (encode-segment "zrobić")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='zrobić']"))
    (is (= "zrobić" (.textContent (.locator page "#lemma-profile h1"))))
    (is (= 0 (.count (.locator page "#lemma-extended-senses"))))
    (is (= 0 (.count (.locator page "sb-details"))))
    (is (= "false" (.getAttribute (.locator page "[data-target-lemma='robić']") "data-in-catalogue")))
    (is (= 0 (.count (.locator page "[data-target-lemma='robić'] a"))))

    (.navigate page (str base-url "/lemmas/" (encode-segment "stół")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='stół']"))
    (is (= "stół" (.textContent (.locator page "#lemma-profile h1"))))
    (is (= 0 (.count (.locator page "#lemma-extended-senses"))))
    (is (= 0 (.count (.locator page "sb-details"))))

    (.navigate page (str base-url "/lemmas/no-such-lemma"))
    (.waitFor (.locator page "#lemma-not-found"))
    (is (str/includes? (.textContent (.locator page "#lemma-not-found")) "Lemma profile not found"))
    @errors))

(deftest learner-browser-lookup-and-profile-journey
  (with-running-app
    (fn [{:keys [base-url]}]
      (with-open [playwright (Playwright/create)]
        (doseq [engine [(.chromium playwright) (.firefox playwright) (.webkit playwright)]]
          (testing (.name engine)
            (with-open [browser (.launch engine)
                        page (.newPage browser)]
              (is (empty? (exercise-learner-journey page base-url))))))))))

(defn- exercise-live-refresh-disclosure-state [page base-url ctx marker]
  (let [errors (atom [])
        original (lemmas/profile ctx "wziąć")]
    (.onPageError page (reify Consumer (accept [_ msg] (swap! errors conj msg))))
    (.setDefaultTimeout page 10000)
    (.navigate page (str base-url "/lemmas/" (encode-segment "wziąć")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='wziąć']"))
    (.waitForFunction page "() => !!customElements.get('sb-details') && !!document.querySelector('#lemma-extended-senses sb-details')")
    (is (false? (.evaluate page "document.querySelector('#lemma-extended-senses sb-details').open")))

    (.click (.locator page "#lemma-extended-senses sb-details summary"))
    (.waitForFunction page "() => document.querySelector('#lemma-extended-senses sb-details')?.open === true")

    (lemmas/publish-profile!
     ctx
     (assoc (select-keys original [:slug :lemma :rank :senses :extended-senses :grammar :pitfall :surface-forms :connections])
            :summary (str (:summary original) " [" marker "]")))

    (.waitForFunction page
                      (str "() => (document.querySelector('#lemma-glanceable-summary')?.textContent || '').includes('" marker "')"))
    (is (true? (.evaluate page "document.querySelector('#lemma-extended-senses sb-details').open")))
    (is (= "true" (.evaluate page "document.querySelector('#lemma-extended-senses sb-details').shadowRoot.querySelector('summary').getAttribute('aria-expanded')")))

    (.click (.locator page "#lemma-extended-senses sb-details summary"))
    (.waitForFunction page "() => document.querySelector('#lemma-extended-senses sb-details')?.open === false")

    (lemmas/publish-profile!
     ctx
     (select-keys original [:slug :lemma :rank :summary :senses :extended-senses :grammar :pitfall :surface-forms :connections]))

    (.waitForFunction page
                      (str "() => !(document.querySelector('#lemma-glanceable-summary')?.textContent || '').includes('" marker "')"))
    (is (false? (.evaluate page "document.querySelector('#lemma-extended-senses sb-details').open")))
    @errors))

(deftest extended-senses-disclosure-preserves-state-across-live-refreshes
  (with-running-app
    (fn [{:keys [ctx base-url]}]
      (with-open [playwright (Playwright/create)]
        (doseq [engine [(.chromium playwright) (.firefox playwright) (.webkit playwright)]]
          (testing (.name engine)
            (with-open [browser (.launch engine)
                        page (.newPage browser)]
              (is (empty? (exercise-live-refresh-disclosure-state page base-url ctx (str "live-" (.name engine))))))))))))

(def ^:private audio-probe-init-script
  "(() => {
     const log = { plays: [], pauses: 0, blockedNext: false };
     window.__audioProbe = log;
     const origPause = HTMLMediaElement.prototype.pause;
     HTMLMediaElement.prototype.play = function () {
       const src = this.getAttribute('src') || this.currentSrc || this.src || '';
       if (log.blockedNext) {
         log.blockedNext = false;
         log.plays.push({ src, blocked: true });
         return Promise.reject(new DOMException('Autoplay blocked', 'NotAllowedError'));
       }
       log.plays.push({ src, blocked: false });
       return Promise.resolve();
     };
     HTMLMediaElement.prototype.pause = function () {
       log.pauses += 1;
       try { return origPause.call(this); } catch { return undefined; }
     };
   })();")

(defn- exercise-pronunciation-playback-and-autoplay [page base-url ctx]
  (let [errors (atom [])]
    (.onPageError page (reify Consumer (accept [_ msg] (swap! errors conj msg))))
    (.setDefaultTimeout page 10000)
    (.addInitScript page audio-probe-init-script)

    (.navigate page (str base-url "/reference"))
    (.waitFor (.locator page "#lemma-search"))
    (.waitForFunction page "() => !!window.__lemmaAudioControllerInitialized")

    (is (= 0 (.count (.locator page "#lemma-results sb-toggle"))))
    (is (= 0 (.count (.locator page "#lemma-glance-dialog"))))
    (is (= 0 (.count (.locator page "[data-lemma-glance-trigger]"))))
    (is (= 1 (.count (.locator page "[data-lemma-audio-play='być']"))))
    (is (= "" (str/trim (.textContent (.locator page "[data-lemma-audio-play='być']")))))
    (is (= 0 (.count (.locator page "[data-lemma-audio-play='żółty']"))))
    (is (= "bać się" (str/trim (.textContent (.locator page "[data-lemma-slug='bać'] a.lemma-link")))))
    (is (= 1 (.count (.locator page "[data-lemma-audio-play='bać']"))))
    (is (= 0 (.evaluate page "window.__audioProbe.plays.length")))

    (.click (.locator page "[data-lemma-audio-play='być']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 1")
    (is (str/ends-with? (.url page) "/reference"))
    (is (str/includes? (.evaluate page "window.__audioProbe.plays[0].src") (str "/lemmas/" (encode-segment "być") "/audio")))
    (is (= "playing" (.getAttribute (.locator page "[data-lemma-audio-play='być']") "data-audio-state")))

    (let [pauses-before (.evaluate page "window.__audioProbe.pauses")]
      (.click (.locator page "[data-lemma-audio-play='wziąć']"))
      (.waitForFunction page "() => window.__audioProbe.plays.length === 2")
      (is (> (.evaluate page "window.__audioProbe.pauses") pauses-before))
      (is (= "idle" (.getAttribute (.locator page "[data-lemma-audio-play='być']") "data-audio-state")))
      (is (= "playing" (.getAttribute (.locator page "[data-lemma-audio-play='wziąć']") "data-audio-state"))))

    (.navigate page (str base-url "/lemmas/" (encode-segment "bać")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='bać']"))
    (.waitForFunction page "() => !!customElements.get('sb-toggle') && !!window.__lemmaAudioControllerInitialized && window.__audioProbe.plays.length === 1")
    (is (= "bać się" (str/trim (.textContent (.locator page "#lemma-profile h1")))))
    (is (str/includes? (.evaluate page "window.__audioProbe.plays[0].src") (str "/lemmas/" (encode-segment "bać") "/audio")))

    (.navigate page (str base-url "/lemmas/" (encode-segment "wziąć")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='wziąć']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 1")
    (let [original (lemmas/profile ctx "wziąć")
          marker (str "audio-live-" (System/nanoTime))]
      (lemmas/publish-profile!
       ctx
       (assoc (select-keys original [:slug :lemma :rank :senses :extended-senses :grammar :pitfall :surface-forms :connections])
              :summary (str (:summary original) " [" marker "]")))
      (.waitForFunction page
                        (str "() => (document.querySelector('#lemma-glanceable-summary')?.textContent || '').includes('" marker "')"))
      (.waitForTimeout page 150)
      (is (= 1 (.evaluate page "window.__audioProbe.plays.length")))
      (lemmas/publish-profile!
       ctx
       (select-keys original [:slug :lemma :rank :summary :senses :extended-senses :grammar :pitfall :surface-forms :connections])))

    (.navigate page (str base-url "/lemmas/" (encode-segment "żółty")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='żółty']"))
    (.waitForFunction page "() => !!customElements.get('sb-toggle') && !!window.__lemmaAudioControllerInitialized")
    (.waitForTimeout page 150)
    (is (= 0 (.count (.locator page "#lemma-profile [data-lemma-audio-play]"))))
    (is (= 0 (.evaluate page "window.__audioProbe.plays.length")))

    (.navigate page (str base-url "/lemmas/" (encode-segment "wziąć")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='wziąć']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 1 && !!customElements.get('sb-toggle')")
    (.click (.locator page "#lemma-profile sb-toggle button"))
    (.waitForFunction page "() => window.localStorage.getItem('lemma.pronunciation.autoplay') === 'false'")
    (is (false? (.evaluate page "document.querySelector('#lemma-profile sb-toggle').checked")))

    (.navigate page (str base-url "/lemmas/" (encode-segment "brać")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='brać']"))
    (.waitForFunction page "() => !!customElements.get('sb-toggle') && !!window.__lemmaAudioControllerInitialized")
    (.waitForTimeout page 150)
    (is (false? (.evaluate page "document.querySelector('#lemma-profile sb-toggle').checked")))
    (is (= 0 (.evaluate page "window.__audioProbe.plays.length")))
    (.click (.locator page "#lemma-profile [data-lemma-audio-play='brać']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 1")

    (.click (.locator page "#lemma-profile sb-toggle button"))
    (.waitForFunction page "() => window.localStorage.getItem('lemma.pronunciation.autoplay') === 'true'")

    (.addInitScript page "window.__audioProbe.blockedNext = true;")
    (.navigate page (str base-url "/lemmas/" (encode-segment "być")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='być']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 1 && window.__audioProbe.plays[0].blocked === true")
    (.waitForFunction page "() => document.querySelector('#lemma-profile [data-lemma-audio-play=\"być\"]')?.getAttribute('data-audio-state') === 'idle'")
    (.click (.locator page "#lemma-profile [data-lemma-audio-play='być']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 2 && window.__audioProbe.plays[1].blocked === false")

    @errors))

(deftest pronunciation-clip-playback-autoplay-and-reflexive-headwords
  (with-running-app
    (fn [{:keys [ctx base-url]}]
      (with-open [playwright (Playwright/create)]
        (doseq [engine [(.chromium playwright) (.firefox playwright) (.webkit playwright)]]
          (testing (.name engine)
            (with-open [browser (.launch engine)
                        page (.newPage browser)]
              (is (empty? (exercise-pronunciation-playback-and-autoplay page base-url ctx))))))))))

(defn- with-scroll-catalogue-app [f]
  (let [dir (.toFile (Files/createTempDirectory "lemma-scroll-app-test-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})
        system (app/start opts)]
    (try
      (let [ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            base-url (str "http://127.0.0.1:" port)
            subset (vec (take 130 (edn/read-string (slurp (io/resource "lemma-service/top_1000_catalogue.edn")))))]
        (is (= 130 (:published (lemmas/import-catalogue! ctx subset))))
        (f {:ctx ctx :base-url base-url :entries subset}))
      (finally
        (app/stop system)
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(defn- exercise-infinite-scroll-journey [page base-url entries]
  (let [errors (atom [])
        batch2-entry (nth entries 51)
        batch2-slug (:slug batch2-entry)
        batch2-lemma (:lemma batch2-entry)
        fail-next-post (atom true)
        delay-next-post (atom false)]
    (.onPageError page (reify Consumer (accept [_ msg] (swap! errors conj msg))))
    (.setDefaultTimeout page 15000)
    (.addInitScript page audio-probe-init-script)

    (.route page "**/reference/__stream*"
            (reify Consumer
              (accept [_ route]
                (let [req (.request ^Route route)]
                  (cond
                    (and (= "POST" (.method req))
                         (compare-and-set! fail-next-post true false))
                    (.fulfill ^Route route
                              (-> (Route$FulfillOptions.)
                                  (.setStatus 500)
                                  (.setContentType "text/plain")
                                  (.setBody "Simulated batch load failure")))

                    (and (= "POST" (.method req))
                         (compare-and-set! delay-next-post true false))
                    (do
                      (Thread/sleep 250)
                      (.resume ^Route route))

                    :else
                    (.resume ^Route route))))))

    (.navigate page (str base-url "/reference?page=3"))
    (.waitFor (.locator page "#lemma-results"))
    (.waitForFunction page "() => !!window.__lemmaReferenceScrollInitialized && !!window.__lemmaAudioControllerInitialized")
    (.waitForFunction page "() => !window.location.search.includes('page=')")
    (is (str/ends-with? (.url page) "/reference"))
    (is (= 0 (.count (.locator page ".lemma-pagination"))))
    (is (= 50 (.count (.locator page "#lemma-results > li"))))
    (is (= 1 (.count (.locator page "#lemma-infinite-sentinel"))))
    (is (= 0 (.count (.locator page "#lemma-infinite-end"))))

    (.evaluate page "() => window.scrollTo(0, document.documentElement.scrollHeight)")
    (.waitForFunction page "() => { const el = document.querySelector('#lemma-infinite-error'); return el && !el.hidden; }")
    (is (= 50 (.count (.locator page "#lemma-results > li"))))
    (is (> (.evaluate page "() => window.scrollY") 500))

    (reset! delay-next-post true)
    (.click (.locator page "#lemma-infinite-retry-btn"))
    (.waitForFunction page "() => { const el = document.querySelector('#lemma-infinite-loading'); return el && !el.hidden; }")
    (.waitForFunction page "() => document.querySelectorAll('#lemma-results > li').length === 100")
    (.waitForFunction page "() => { const l = document.querySelector('#lemma-infinite-loading'); const e = document.querySelector('#lemma-infinite-error'); return l && l.hidden && e && e.hidden; }")
    (is (= 1 (.count (.locator page (str "#lemma-results [data-lemma-slug='" batch2-slug "']")))))

    (.scrollIntoViewIfNeeded (.locator page (str "#lemma-results [data-lemma-slug='" batch2-slug "']")))
    (.click (.locator page (str "[data-lemma-audio-play='" batch2-slug "']")))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 1")
    (is (= 100 (.count (.locator page "#lemma-results > li"))))
    (is (= 0 (.count (.locator page "[data-lemma-glance-trigger]"))))
    (is (= 0 (.count (.locator page "#lemma-glance-dialog"))))

    (.evaluate page "() => window.scrollTo(0, document.documentElement.scrollHeight)")
    (.waitForFunction page "() => document.querySelectorAll('#lemma-results > li').length === 130")
    (.waitFor (.locator page "#lemma-infinite-end"))
    (is (str/includes? (.textContent (.locator page "#lemma-infinite-end")) "all 130 ranked Polish lemmas shown."))
    (is (= 0 (.count (.locator page "#lemma-infinite-sentinel"))))

    (.scrollIntoViewIfNeeded (.locator page (str "#lemma-results [data-lemma-slug='" batch2-slug "']")))
    (let [scroll-before-profile (.evaluate page "() => window.scrollY")]
      (is (> scroll-before-profile 500))
      (.click (.locator page (str "#lemma-results [data-lemma-slug='" batch2-slug "'] a.lemma-link")))
      (.waitFor (.locator page (str "#lemma-profile[data-lemma-slug='" batch2-slug "']")))
      (is (= batch2-lemma (str/trim (.textContent (.locator page "#lemma-profile h1")))))

      (.goBack page)
      (.waitFor (.locator page "#lemma-results"))
      (.waitForFunction page "() => document.querySelectorAll('#lemma-results > li').length === 130")
      (.waitForFunction page (str "() => Math.abs(window.scrollY - " scroll-before-profile ") < 250"))

      (.scrollIntoViewIfNeeded (.locator page (str "#lemma-results [data-lemma-slug='" batch2-slug "']")))
      (let [scroll-before-return (.evaluate page "() => window.scrollY")]
        (.click (.locator page (str "#lemma-results [data-lemma-slug='" batch2-slug "'] a.lemma-link")))
        (.waitFor (.locator page (str "#lemma-profile[data-lemma-slug='" batch2-slug "']")))
        (.click (.locator page "#lemma-return-link"))
        (.waitFor (.locator page "#lemma-results"))
        (.waitForFunction page "() => document.querySelectorAll('#lemma-results > li').length === 130")
        (.waitForFunction page (str "() => Math.abs(window.scrollY - " scroll-before-return ") < 250"))))

    (.navigate page (str base-url "/reference"))
    (.waitFor (.locator page "#lemma-results"))
    (.waitForFunction page "() => document.querySelectorAll('#lemma-results > li').length === 50 && window.scrollY === 0")

    (.fill (.locator page "#lemma-search") "to")
    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.referenceQuery === 'to'")
    (.waitForFunction page "() => window.location.search === '?q=to'")
    (let [search-total (Long/parseLong (.getAttribute (.locator page "main#app") "data-reference-total"))]
      (is (> search-total 50))
      (is (= 50 (.count (.locator page "#lemma-results > li"))))
      (.evaluate page "() => window.scrollTo(0, document.documentElement.scrollHeight)")
      (.waitForFunction page (str "() => document.querySelectorAll('#lemma-results > li').length === " search-total))
      (.waitFor (.locator page "#lemma-infinite-end"))
      (is (str/includes? (.textContent (.locator page "#lemma-infinite-end"))
                         (str "all " search-total " matching lemmas shown.")))

      (let [last-slug (.getAttribute (.locator page "#lemma-results > li:last-child") "data-lemma-slug")]
        (.scrollIntoViewIfNeeded (.locator page (str "#lemma-results [data-lemma-slug='" last-slug "'] a.lemma-link")))
        (let [search-scroll-y (.evaluate page "() => window.scrollY")]
          (is (> search-scroll-y 500))
          (.click (.locator page (str "#lemma-results [data-lemma-slug='" last-slug "'] a.lemma-link")))
          (.waitFor (.locator page (str "#lemma-profile[data-lemma-slug='" last-slug "']")))
          (is (= "/reference?q=to" (.getAttribute (.locator page "#lemma-return-link") "href")))
          (.goBack page)
          (.waitFor (.locator page "#lemma-results"))
          (.waitForFunction page (str "() => document.querySelector('main#app')?.dataset.referenceQuery === 'to' && document.querySelectorAll('#lemma-results > li').length === " search-total))
          (.waitForFunction page (str "() => Math.abs(window.scrollY - " search-scroll-y ") < 250")))))

    (.navigate page (str base-url "/reference?q=ma&page=2"))
    (.waitFor (.locator page "#lemma-results"))
    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.referenceQuery === 'ma' && window.location.search === '?q=ma'")
    (.waitFor (.locator page "#lemma-infinite-end"))

    (.fill (.locator page "#lemma-search") "to")
    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.referenceQuery === 'to'")
    (.evaluate page "() => window.scrollTo(0, 1000)")
    (.waitForFunction page "() => window.scrollY > 500")
    (.fill (.locator page "#lemma-search") "ma")
    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.referenceQuery === 'ma'")
    (.waitForFunction page "() => window.location.search === '?q=ma' && window.scrollY === 0")
    (.waitFor (.locator page "#lemma-infinite-end"))

    (.click (.locator page "#lemma-search-clear"))
    (.waitForFunction page "() => document.querySelector('main#app')?.dataset.referenceQuery === ''")
    (.waitForFunction page "() => window.location.search === '' && window.scrollY === 0 && document.querySelectorAll('#lemma-results > li').length === 50")
    @errors))

(deftest infinite-scroll-reference-and-search-journey
  (with-scroll-catalogue-app
    (fn [{:keys [base-url entries]}]
      (with-open [playwright (Playwright/create)]
        (doseq [engine [(.chromium playwright) (.firefox playwright) (.webkit playwright)]]
          (testing (.name engine)
            (with-open [browser (.launch engine)
                        page (.newPage browser)]
              (is (empty? (exercise-infinite-scroll-journey page base-url entries))))))))))

;; --- Polish Inflection Guide and Overlay Browser Journey ---

(defn- exercise-inflection-guide-and-reference-journey [page base-url]
  (let [errors (atom [])]
    (.onPageError page (reify Consumer (accept [_ err] (swap! errors conj err))))
    (.setDefaultTimeout page 15000)

    (.navigate page (str base-url "/reference"))
    (.waitFor (.locator page "#lemma-results"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!customElements.get('sb-tabs') && !!window.__lemmaInflectionGuide")

    (is (= "/inflections" (.getAttribute (.locator page "a[data-nav-link='inflections']") "href")))
    (is (= 1 (.count (.locator page "[data-lemma-slug='być'] a[data-inflection-class-link='true'][data-inflection-class='verb-irregular-byc']"))))
    (is (= 2 (.count (.locator page "[data-lemma-slug='jeden'] a[data-inflection-class-link='true']"))))
    (is (= 2 (.count (.locator page "[data-lemma-slug='polski'] a[data-inflection-class-link='true'][data-inflection-class='adj-velar']"))))
    (is (= 1 (.count (.locator page "[data-lemma-slug='kakao'] [data-inflection-invariable='true'][data-glossary-term='invariable']"))))
    (is (= 0 (.count (.locator page "[data-lemma-slug='kakao'] a[data-inflection-class-link='true']"))))
    (is (= 0 (.count (.locator page "[data-lemma-slug='w'] [data-inflection-class-link], [data-lemma-slug='w'] [data-inflection-invariable]"))))
    (is (= 0 (.count (.locator page "[data-lemma-slug='jak'] [data-inflection-class-link], [data-lemma-slug='jak'] [data-inflection-invariable]"))))

    (.scrollIntoViewIfNeeded (.locator page "[data-lemma-slug='pies']"))
    (let [scroll-before (.evaluate page "() => window.scrollY")]
      (.click (.locator page "[data-lemma-slug='pies'] a[data-inflection-class-link='true']"))
      (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === true")
      (is (= "nouns" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-tab")))
      (is (= "noun-masc-animate" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-highlight")))
      (is (= "true" (.getAttribute (.locator page "#inflection-guide-modal [data-inflection-section='noun-masc-animate']") "data-inflection-highlighted")))
      (.waitForFunction
       page
       "() => { const m = document.getElementById('inflection-guide-modal'); const banner = m?.querySelector('[data-inflection-highlight-banner]'); const card = m?.querySelector(\"[data-inflection-section='noun-masc-animate']\"); const other = m?.querySelector(\"[data-inflection-section='noun-masc-inanimate']\"); return banner && card && other && getComputedStyle(card).backgroundColor === getComputedStyle(banner).backgroundColor && getComputedStyle(card).backgroundColor === 'rgb(253, 242, 242)' && getComputedStyle(other).backgroundColor === 'rgb(255, 255, 255)'; }")
      (is (= "/inflections?tab=nouns&class=noun-masc-animate"
             (.getAttribute (.locator page "#inflection-overlay-expand-link") "href")))

      (.click (.locator page "#inflection-guide-modal [data-inflection-clear-highlight]"))
      (.waitForFunction page "() => !document.getElementById('inflection-guide-modal')?.hasAttribute('data-active-highlight')")
      (.waitForFunction
       page
       "() => { const card = document.querySelector(\"#inflection-guide-modal [data-inflection-section='noun-masc-animate']\"); return card && getComputedStyle(card).backgroundColor === 'rgb(255, 255, 255)'; }")
      (is (= "/inflections?tab=nouns"
             (.getAttribute (.locator page "#inflection-overlay-expand-link") "href")))

      (.click (.locator page "#inflection-guide-modal [data-sb-close='close']"))
      (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === false")
      (is (< (Math/abs (- (double (.evaluate page "() => window.scrollY")) (double scroll-before))) 40)))

    (.navigate page (str base-url "/lemmas/" (encode-segment "bać")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='bać']"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!customElements.get('sb-tabs') && !!window.__lemmaInflectionGuide")
    (is (str/includes? (.textContent (.locator page "[data-lemma-morphology='true'] [data-principal-parts='true']"))
                       "boję się, boisz się"))
    (is (str/includes? (.textContent (.locator page "[data-lemma-morphology='true'] [data-principal-parts='true']"))
                       "imp. bój się"))
    (is (str/includes? (.textContent (.locator page "[data-lemma-morphology='true'] [data-inflection-note='true']"))
                       "boj-/bo-"))
    (is (not (str/includes? (.textContent (.locator page "#lemma-grammar")) "boj-/bo-")))

    (.click (.locator page "[data-lemma-morphology='true'] a[data-inflection-class-link='true']"))
    (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === true")
    (is (= "verbs" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-tab")))
    (is (= "verb-conj-2" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-highlight")))
    (.click (.locator page "#inflection-overlay-expand-link"))
    (.waitFor (.locator page "#inflection-guide-standalone"))
    (.waitForFunction page "() => document.getElementById('inflection-guide-standalone')?.dataset.activeHighlight === 'verb-conj-2'")
    (is (str/includes? (.url page) "/inflections?tab=verbs&class=verb-conj-2"))
    (is (= "true" (.getAttribute (.locator page "#inflection-guide-standalone [data-inflection-section='verb-conj-2']") "data-inflection-highlighted")))
    (is (false? (.evaluate page "() => (document.querySelector('main#app style')?.textContent || '').includes('&apos;')")))
    (.waitForFunction
     page
     "() => { const r = document.getElementById('inflection-guide-standalone'); const banner = r?.querySelector('[data-inflection-highlight-banner]'); const card = r?.querySelector(\"[data-inflection-section='verb-conj-2']\"); return banner && card && getComputedStyle(card).backgroundColor === getComputedStyle(banner).backgroundColor && getComputedStyle(card).backgroundColor === 'rgb(253, 242, 242)'; }")

    (.click (.locator page "#inflection-guide-standalone [data-inflection-clear-highlight]"))
    (.waitForFunction page "() => !document.getElementById('inflection-guide-standalone')?.hasAttribute('data-active-highlight')")
    (.waitForFunction
     page
     "() => { const card = document.querySelector(\"#inflection-guide-standalone [data-inflection-section='verb-conj-2']\"); return card && getComputedStyle(card).backgroundColor === 'rgb(255, 255, 255)'; }")
    (is (str/ends-with? (.url page) "/inflections?tab=verbs"))

    (.navigate page (str base-url "/inflections?tab=pronouns&class=pron-personal-on-ona-ono"))
    (.waitFor (.locator page "#inflection-guide-standalone"))
    (.waitForFunction page "() => document.getElementById('inflection-guide-standalone')?.dataset.activeHighlight === 'pron-personal-on-ona-ono'")
    (.waitForFunction
     page
     "() => { const cell = document.querySelector(\"#inflection-guide-standalone tbody[data-inflection-section='pron-personal-on-ona-ono'] td\"); return cell && getComputedStyle(cell).backgroundColor === 'rgb(253, 242, 242)'; }")

    (.navigate page (str base-url "/inflections?tab=adjectives&class=adj-velar"))
    (.waitFor (.locator page "#inflection-guide-standalone"))
    (.waitForFunction page "() => document.getElementById('inflection-guide-standalone')?.dataset.activeHighlight === 'adj-velar'")
    (.waitForFunction
     page
     "() => { const chip = document.querySelector(\"#inflection-guide-standalone .inflect-stem-chip[data-adj-stem='velar']\"); return chip && getComputedStyle(chip).backgroundColor === 'rgb(253, 242, 242)'; }")

    (.evaluate page "() => { const t = document.getElementById('inflection-guide-tabs'); t.shadowRoot.getElementById('tab-0').click(); }")
    (.waitForFunction page "() => window.location.search === '?tab=nouns'")
    (is (.isVisible (.locator page "[data-inflection-tab-panel='nouns']")))

    (.navigate page (str base-url "/inflections?tab=unknown&class=not-a-class"))
    (.waitFor (.locator page "#inflection-guide-standalone"))
    (.waitFor (.locator page "#inflection-guide-notice"))
    (is (str/includes? (.textContent (.locator page "#inflection-guide-notice")) "not-a-class"))
    (is (= "nouns" (.getAttribute (.locator page "#inflection-guide-standalone") "data-inflection-active-tab")))
    @errors))

(deftest inflection-guide-and-reference-overlay-journey
  (with-running-app
    (fn [{:keys [base-url]}]
      (with-open [playwright (Playwright/create)]
        (doseq [engine [(.chromium playwright) (.firefox playwright) (.webkit playwright)]]
          (testing (.name engine)
            (with-open [browser (.launch engine)
                        page (.newPage browser)]
              (is (empty? (exercise-inflection-guide-and-reference-journey page base-url))))))))))

(defn- exercise-learner-glossary-reference-journey [page base-url]
  (let [errors (atom [])]
    (.onPageError page (reify Consumer (accept [_ msg] (swap! errors conj msg))))
    (.setDefaultTimeout page 15000)

    (.navigate page (str base-url "/reference"))
    (.waitFor (.locator page "#lemma-results"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!window.__lemmaGlossary && !!window.__lemmaInflectionGuide")
    (is (.isVisible (.locator page "a[data-nav-link='glossary']")))

    (.click (.locator page "a[data-nav-link='glossary']"))
    (.waitFor (.locator page "#learner-glossary-standalone"))
    (.waitForFunction page "() => !!window.__lemmaGlossary")
    (is (str/includes? (.url page) "/glossary"))
    (is (= 4 (.count (.locator page "[data-glossary-category-section]"))))

    (.click (.locator page "[data-glossary-category-btn='study-and-spaced-repetition']"))
    (.waitForFunction page "() => document.getElementById('learner-glossary-standalone')?.dataset.glossaryActiveCategory === 'study-and-spaced-repetition'")
    (is (.isVisible (.locator page "[data-glossary-entry-card='desired-retention']")))
    (is (.isVisible (.locator page "[data-glossary-entry-card='frequency-rank']")))
    (is (.isVisible (.locator page "[data-glossary-entry-card='corpus-coverage']")))
    (is (not (.isVisible (.locator page "[data-glossary-entry-card='genitive']"))))
    (is (not (.isVisible (.locator page "[data-glossary-entry-card='lemma']"))))

    (.click (.locator page "[data-glossary-category-btn='all']"))
    (.fill (.locator page "#glossary-search") "citation form")
    (.waitForFunction page "() => !document.querySelector('[data-glossary-entry-card=\"lemma\"]')?.hidden")
    (is (.isVisible (.locator page "[data-glossary-entry-card='lemma']")))
    (is (= 0 (.count (.locator page "[data-glossary-entry-card='lemma'] [data-glossary-term]"))))

    (.fill (.locator page "#glossary-search") "corpus coverage")
    (.waitForFunction page "() => !document.querySelector('[data-glossary-entry-card=\"corpus-coverage\"]')?.hidden")
    (is (.isVisible (.locator page "[data-glossary-entry-card='corpus-coverage']")))

    (.fill (.locator page "#glossary-search") "dopelniacz")
    (.waitForFunction page "() => !document.querySelector('[data-glossary-entry-card=\"genitive\"]')?.hidden")
    (is (.isVisible (.locator page "[data-glossary-entry-card='genitive']")))
    (is (not (.isVisible (.locator page "[data-glossary-entry-card='sibling-burying']"))))

    (.fill (.locator page "#glossary-search") "FSRS")
    (.waitForFunction page "() => !document.querySelector('[data-glossary-entry-card=\"fsrs-6\"]')?.hidden")
    (is (.isVisible (.locator page "[data-glossary-entry-card='fsrs-6']")))

    (.click (.locator page "#glossary-search-clear"))
    (.waitForFunction page "() => document.querySelector('#glossary-search')?.value === ''")

    (.navigate page (str base-url "/glossary?entry=imperfective"))
    (.waitFor (.locator page "#learner-glossary-standalone"))
    (is (= "true" (.getAttribute (.locator page "[data-glossary-entry-card='imperfective']") "data-glossary-focused")))
    (is (.isVisible (.locator page "#glossary-focused-banner")))

    (.navigate page (str base-url "/glossary?entry=no-such-term"))
    (.waitFor (.locator page "#glossary-notice"))
    (is (str/includes? (.textContent (.locator page "#glossary-notice")) "no-such-term"))
    (is (.isVisible (.locator page "[data-glossary-entry-card='genitive']")))

    (.navigate page (str base-url "/reference"))
    (.waitFor (.locator page "#lemma-results"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!window.__lemmaGlossary && !!window.__lemmaInflectionGuide")
    (is (= 0 (.count (.locator page "a[data-nav-link='reference'] [data-glossary-term]"))))
    (is (pos? (.count (.locator page ".lemma-subtitle button[data-glossary-term='lemma']"))))
    (is (pos? (.count (.locator page "#lemma-results .lemma-forms-inline button[data-glossary-term='surface-form']"))))
    (let [scroll-before (.evaluate page "() => { window.scrollTo(0, 220); return window.scrollY; }")]
      (.click (.first (.locator page "#lemma-results button[data-glossary-term='verb']")))
      (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
      (is (= "verb" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
      (is (= 0 (.count (.locator page "#glossary-overlay-examples a"))))
      (is (= "/glossary?entry=verb" (.getAttribute (.locator page "#glossary-overlay-expand-link") "href")))

      (.click (.locator page "#glossary-overlay-related button[data-glossary-overlay-jump='verb-aspect']"))
      (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.dataset.activeGlossarySlug === 'verb-aspect'")
      (is (.isVisible (.locator page "#glossary-overlay-back-btn")))

      (.fill (.locator page "#glossary-overlay-search") "fleeting e")
      (.waitFor (.locator page "#glossary-overlay-search-results button[data-glossary-overlay-jump='fleeting-vowel']"))
      (.click (.locator page "#glossary-overlay-search-results button[data-glossary-overlay-jump='fleeting-vowel']"))
      (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.dataset.activeGlossarySlug === 'fleeting-vowel'")

      (.click (.locator page "#glossary-overlay-back-btn"))
      (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.dataset.activeGlossarySlug === 'verb-aspect'")
      (.click (.locator page "#glossary-overlay-back-btn"))
      (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.dataset.activeGlossarySlug === 'verb'")

      (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
      (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
      (is (< (Math/abs (- (double (.evaluate page "() => window.scrollY")) (double scroll-before))) 40)))

    (.navigate page (str base-url "/lemmas/" (encode-segment "bać")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='bać']"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!customElements.get('sb-tabs') && !!window.__lemmaGlossary && !!window.__lemmaInflectionGuide")
    (is (= 0 (.count (.locator page "#lemma-senses .lemma-pattern-pl [data-glossary-term]"))))
    (is (= 1 (.count (.locator page "#lemma-senses h2 button[data-glossary-term='core-sense']"))))
    (is (= 1 (.count (.locator page "#lemma-surface-forms h2 button[data-glossary-term='surface-form']"))))

    (.click (.locator page "[data-lemma-morphology='true'] a[data-inflection-class-link='true']"))
    (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === true")
    (is (= "verbs" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-tab")))
    (is (= "verb-conj-2" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-highlight")))

    (.click (.first (.locator page "#inflection-guide-modal [data-inflection-tab-panel='verbs'] button[data-glossary-term='inflection-class']")))
    (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
    (is (= "inflection-class" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))

    (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
    (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false && document.getElementById('inflection-guide-modal')?.isOpen === true")
    (is (= "verbs" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-tab")))
    (is (= "verb-conj-2" (.getAttribute (.locator page "#inflection-guide-modal") "data-active-highlight")))
    (.click (.locator page "#inflection-guide-modal [data-sb-close='close']"))
    (.waitForFunction page "() => document.getElementById('inflection-guide-modal')?.isOpen === false")

    (.navigate page (str base-url "/lemmas/" (encode-segment "być")))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='być']"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!window.__lemmaGlossary")
    (is (= 1 (.count (.locator page "#lemma-connections h2 button[data-glossary-term='lemma']"))))
    (.click (.locator page "#lemma-connections h2 button[data-glossary-term='lemma']"))
    (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
    (is (= "lemma" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
    (.click (.locator page "#learner-glossary-modal [data-sb-close='close']"))
    (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")

    (.navigate page (str base-url "/inflections?tab=nouns"))
    (.waitFor (.locator page "#inflection-guide-standalone"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!window.__lemmaGlossary && !!window.__lemmaInflectionGuide")
    (is (pos? (.count (.locator page "#inflection-guide-standalone .lemma-subtitle button[data-glossary-term='lemma']"))))
    (is (pos? (.count (.locator page "#inflection-guide-standalone .lemma-subtitle button[data-glossary-term='surface-form']"))))
    (.click (.first (.locator page "#inflection-guide-standalone [data-inflection-tab-panel='nouns'] button[data-glossary-term='fleeting-vowel']")))
    (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === true")
    (is (= "fleeting-vowel" (.getAttribute (.locator page "#learner-glossary-modal") "data-active-glossary-slug")))
    (.click (.first (.locator page "#glossary-overlay-inflections a[data-glossary-inflection-link='true']")))
    (.waitForFunction page "() => document.getElementById('learner-glossary-modal')?.isOpen === false")
    (is (= "noun-masc-animate" (.getAttribute (.locator page "#inflection-guide-standalone") "data-active-highlight")))
    @errors))

(deftest learner-glossary-standalone-and-reference-overlay-journey
  (with-running-app
    (fn [{:keys [base-url]}]
      (with-open [playwright (Playwright/create)]
        (doseq [engine [(.chromium playwright) (.firefox playwright) (.webkit playwright)]]
          (testing (.name engine)
            (with-open [browser (.launch engine)
                        page (.newPage browser)]
              (is (empty? (exercise-learner-glossary-reference-journey page base-url))))))))))

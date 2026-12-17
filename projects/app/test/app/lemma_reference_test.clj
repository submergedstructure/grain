(ns app.lemma-reference-test
  (:require [ai.obney.grain.datastar.ui :as ui]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.schema-util.interface :refer [defschemas]]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.transit :as transit]
            [config.core :as config]
            [integrant.core :as ig]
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

(defschemas test-schemas
  {::study-card [:map [:card {:optional true} :string]]})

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

(defn- study-card-handler [{:keys [query-registry]}]
  {:datastar/hiccup
   (ui/hiccup
    (ui/with-signals [answer {:init ""}]
      [:main#app
       [:h1 "Study Card Host"]
       [:label {:for "study-answer"} "Your translation"]
       [:input#study-answer {:type "text" :bind/value answer}]
       [:output#study-preview {:bind/text answer}]
       [:div.study-words
        (lemmas/contextual-glance-trigger
         {:id "study-glance-wziac"
          :slug "wziąć"
          :label "wziąć"
          :return-to "/test/study-card"})
        (lemmas/contextual-glance-trigger
         {:id "study-glance-missing"
          :slug "robić"
          :label "robić"
          :return-to "/test/study-card"})]
       (lemmas/contextual-glance-dialog)])
    {:query-registry query-registry})})

(defn- with-study-host-app [f]
  (with-running-app
    (fn [{:keys [ctx]}]
      (let [registry (assoc @qp/query-registry*
                            ::study-card {:datastar/path "/test/study-card"
                                          :datastar/title "Study Card Host"
                                          :authorized? (constantly true)
                                          :handler-fn study-card-handler})
            host-ctx (assoc ctx :query-registry registry)
            server (ig/init-key ::app/http {:context host-ctx
                                            :host "127.0.0.1"
                                            :port 0
                                            :ui-asset-root (:ui/asset-root (config/load-env {}))})]
        (try
          (let [jetty (get-in server [:ai.obney.grain.webserver.core/server :io.pedestal.http/server])
                base-url (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))]
            (f {:ctx host-ctx :base-url base-url}))
          (finally
            (ig/halt-key! ::app/http server)))))))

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

      (testing "public HTTP /query serves ranked browse, multi-match search, direct profile and contextual glance"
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
              [glance-status glance-body] (post-transit (str base-url "/query")
                                                        {:query {:query/name :lemma/glance :slug "wziąć"}})
              [missing-status _] (post-transit (str base-url "/query")
                                               {:query {:query/name :lemma/profile :slug "no-such-lemma"}})
              [missing-glance-status _] (post-transit (str base-url "/query")
                                                      {:query {:query/name :lemma/glance :slug "no-such-lemma"}})]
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
          (is (= 200 glance-status))
          (is (= "wziąć" (:lemma glance-body)))
          (is (= [:verb] (:pos-list glance-body)))
          (is (not (contains? glance-body :extended-senses)))
          (is (str/includes? (:grammar-cue glance-body) "Perfective verb"))
          (is (= 404 missing-status))
          (is (= 404 missing-glance-status))))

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

    (.click (.locator page "[data-lemma-glance-trigger='wziąć']"))
    (.waitFor (.locator page "sb-modal dialog:modal"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='glance'][data-lemma-slug='wziąć']"))
    (is (str/includes? (.textContent (.locator page "#lemma-glance-summary")) "perfective partner of brać"))
    (is (= 0 (.count (.locator page "#lemma-glance-panel sb-details"))))
    (.click (.locator page "#lemma-glance-expand"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='full'][data-lemma-slug='wziąć']"))
    (is (str/includes? (.textContent (.locator page "#lemma-glance-pitfall")) "wziąść"))
    (is (false? (.evaluate page "document.querySelector('#lemma-glance-extended-senses sb-details').open")))
    (.click (.locator page "#lemma-glance-extended-senses sb-details summary"))
    (.waitForFunction page "() => document.querySelector('#lemma-glance-extended-senses sb-details')?.open === true")
    (is (str/includes? (.textContent (.locator page "#lemma-glance-extended-senses")) "to marry, to take as a spouse"))
    (.press (.locator page "#lemma-glance-collapse") "Escape")
    (.waitForFunction page "() => !document.querySelector('#lemma-glance-dialog')?.isOpen")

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

(defn- exercise-contextual-study-glance [page base-url]
  (let [errors (atom [])]
    (.onPageError page (reify Consumer (accept [_ msg] (swap! errors conj msg))))
    (.setDefaultTimeout page 10000)
    (.navigate page (str base-url "/test/study-card"))
    (.waitForFunction page "() => !!customElements.get('sb-modal') && !!document.querySelector('#study-answer')")

    (.fill (.locator page "#study-answer") "Weź parasol")
    (.waitForFunction page "() => document.querySelector('#study-preview')?.textContent === 'Weź parasol'")

    (.click (.locator page "#study-glance-wziac"))
    (.waitFor (.locator page "sb-modal dialog:modal"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='glance'][data-lemma-slug='wziąć']"))
    (is (str/includes? (.textContent (.locator page "#lemma-glance-summary")) "perfective partner of brać"))

    (.click (.locator page "#lemma-glance-expand"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='full'][data-lemma-slug='wziąć']"))
    (is (str/includes? (.textContent (.locator page "#lemma-glance-senses")) "Take an umbrella."))
    (is (false? (.evaluate page "document.querySelector('#lemma-glance-extended-senses sb-details').open")))
    (.click (.locator page "#lemma-glance-extended-senses sb-details summary"))
    (.waitForFunction page "() => document.querySelector('#lemma-glance-extended-senses sb-details')?.open === true")

    (.click (.locator page "#lemma-glance-connections [data-target-lemma='brać'] a.lemma-connection-link"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='full'][data-lemma-slug='brać']"))
    (is (= 0 (.count (.locator page "#lemma-glance-extended-senses"))))
    (is (str/includes? (.textContent (.locator page "#lemma-glance-back")) "wziąć"))
    (.click (.locator page "#lemma-glance-back"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='full'][data-lemma-slug='wziąć']"))
    (is (false? (.evaluate page "document.querySelector('#lemma-glance-extended-senses sb-details').open")))

    (.press (.locator page "#lemma-glance-collapse") "Escape")
    (.waitForFunction page
                      "() => !document.querySelector('#lemma-glance-dialog')?.isOpen && !document.querySelector('#lemma-glance-dialog')?.shadowRoot?.querySelector('dialog:modal')")
    (is (= "Weź parasol" (.inputValue (.locator page "#study-answer"))))
    (is (= "study-glance-wziac" (.evaluate page "document.activeElement.id")))

    (.click (.locator page "#study-glance-missing"))
    (.waitFor (.locator page "sb-modal dialog:modal"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='unavailable'][data-lemma-slug='robić']"))
    (is (str/includes? (.textContent (.locator page "#lemma-glance-panel")) "Lemma profile unavailable"))
    (.click (.locator page "sb-modal [data-sb-close='close']"))
    (.waitForFunction page "() => !document.querySelector('#lemma-glance-dialog')?.isOpen")
    (is (= "Weź parasol" (.inputValue (.locator page "#study-answer"))))

    (.click (.locator page "#study-glance-wziac"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='glance'][data-lemma-slug='wziąć']"))
    (.click (.locator page "#lemma-glance-full-link"))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='wziąć']"))
    (is (= "/test/study-card" (.getAttribute (.locator page "#lemma-return-link") "href")))
    (.click (.locator page "#lemma-return-link"))
    (.waitFor (.locator page "#study-answer"))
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

(deftest contextual-study-glance-journey
  (with-study-host-app
    (fn [{:keys [base-url]}]
      (with-open [playwright (Playwright/create)]
        (doseq [engine [(.chromium playwright) (.firefox playwright) (.webkit playwright)]]
          (testing (.name engine)
            (with-open [browser (.launch engine)
                        page (.newPage browser)]
              (is (empty? (exercise-contextual-study-glance page base-url))))))))))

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
    (.waitForFunction page "() => !!customElements.get('sb-toggle') && !!window.__lemmaAudioControllerInitialized")

    (is (= 0 (.count (.locator page "#lemma-results sb-toggle"))))
    (is (= 1 (.count (.locator page "[data-lemma-audio-play='być']"))))
    (is (= "" (str/trim (.textContent (.locator page "[data-lemma-audio-play='być']")))))
    (is (= 0 (.count (.locator page "[data-lemma-audio-play='żółty']"))))
    (is (= "bać się" (str/trim (.textContent (.locator page "[data-lemma-slug='bać'] a.lemma-link")))))
    (is (= 1 (.count (.locator page "[data-lemma-audio-play='bać']"))))
    (is (= 0 (.evaluate page "window.__audioProbe.plays.length")))

    (.click (.locator page "[data-lemma-audio-play='być']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 1")
    (is (str/ends-with? (.url page) "/reference"))
    (is (false? (.evaluate page "!!document.querySelector('#lemma-glance-dialog')?.isOpen")))
    (is (str/includes? (.evaluate page "window.__audioProbe.plays[0].src") (str "/lemmas/" (encode-segment "być") "/audio")))
    (is (= "playing" (.getAttribute (.locator page "[data-lemma-audio-play='być']") "data-audio-state")))

    (let [pauses-before (.evaluate page "window.__audioProbe.pauses")]
      (.click (.locator page "[data-lemma-audio-play='wziąć']"))
      (.waitForFunction page "() => window.__audioProbe.plays.length === 2")
      (is (> (.evaluate page "window.__audioProbe.pauses") pauses-before))
      (is (= "idle" (.getAttribute (.locator page "[data-lemma-audio-play='być']") "data-audio-state")))
      (is (= "playing" (.getAttribute (.locator page "[data-lemma-audio-play='wziąć']") "data-audio-state"))))

    (.click (.locator page "[data-lemma-glance-trigger='wziąć']"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='glance'][data-lemma-slug='wziąć']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 3")
    (is (str/includes? (.evaluate page "window.__audioProbe.plays[2].src") (str "/lemmas/" (encode-segment "wziąć") "/audio")))
    (is (true? (.evaluate page "document.querySelector('#lemma-glance-panel sb-toggle')?.checked === true")))

    (.click (.locator page "#lemma-glance-expand"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='full'][data-lemma-slug='wziąć']"))
    (.waitForTimeout page 150)
    (is (= 3 (.evaluate page "window.__audioProbe.plays.length")))

    (.click (.locator page "#lemma-glance-connections [data-target-lemma='brać'] a.lemma-connection-link"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='full'][data-lemma-slug='brać']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 4")
    (is (str/includes? (.evaluate page "window.__audioProbe.plays[3].src") (str "/lemmas/" (encode-segment "brać") "/audio")))

    (let [pauses-before-close (.evaluate page "window.__audioProbe.pauses")]
      (.press (.locator page "#lemma-glance-collapse") "Escape")
      (.waitForFunction page "() => !document.querySelector('#lemma-glance-dialog')?.isOpen")
      (is (> (.evaluate page "window.__audioProbe.pauses") pauses-before-close)))

    (.click (.locator page "[data-lemma-glance-trigger='bać']"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='glance'][data-lemma-slug='bać']"))
    (.waitForFunction page "() => window.__audioProbe.plays.length === 5")
    (is (= "bać się" (str/trim (.textContent (.locator page "#lemma-glance-panel .lemma-glance-title")))))
    (.click (.locator page "#lemma-glance-full-link"))
    (.waitFor (.locator page "#lemma-profile[data-lemma-slug='bać']"))
    (.waitForFunction page "() => !!customElements.get('sb-toggle') && !!window.__lemmaAudioControllerInitialized")
    (is (= "bać się" (str/trim (.textContent (.locator page "#lemma-profile h1")))))
    (.waitForTimeout page 150)
    (is (= 0 (.evaluate page "window.__audioProbe.plays.length")))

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

    (.navigate page (str base-url "/reference"))
    (.waitFor (.locator page "#lemma-search"))
    (.waitForFunction page "() => !!customElements.get('sb-toggle') && !!window.__lemmaAudioControllerInitialized")
    (.click (.locator page "[data-lemma-glance-trigger='wziąć']"))
    (.waitFor (.locator page "#lemma-glance-panel[data-glance-mode='glance'][data-lemma-slug='wziąć']"))
    (.waitForTimeout page 150)
    (is (false? (.evaluate page "document.querySelector('#lemma-glance-panel sb-toggle').checked")))
    (is (= 0 (.evaluate page "window.__audioProbe.plays.length")))
    (.click (.locator page "#lemma-glance-panel sb-toggle button"))
    (.waitForFunction page "() => window.localStorage.getItem('lemma.pronunciation.autoplay') === 'true'")
    (.press (.locator page "#lemma-glance-expand") "Escape")
    (.waitForFunction page "() => !document.querySelector('#lemma-glance-dialog')?.isOpen")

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
    (.waitForFunction page "() => !!window.__lemmaReferenceScrollInitialized && !!window.__lemmaAudioControllerInitialized && !!customElements.get('sb-modal')")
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

    (.click (.locator page (str "[data-lemma-glance-trigger='" batch2-slug "']")))
    (.waitFor (.locator page (str "#lemma-glance-panel[data-glance-mode='glance'][data-lemma-slug='" batch2-slug "']")))
    (.press (.locator page "#lemma-glance-expand") "Escape")
    (.waitForFunction page "() => !document.querySelector('#lemma-glance-dialog')?.isOpen")
    (is (= 100 (.count (.locator page "#lemma-results > li"))))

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

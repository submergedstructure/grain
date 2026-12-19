(ns app.web-api.core-test
  (:require [ai.obney.grain.code-agent-tools.interface :as tools]
            [ai.obney.grain.control-plane.interface :as control]
            [ai.obney.grain.event-store-v3.interface :as events]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [config.core :as config]
            [cognitect.transit :as transit]
            [app.jwt.interface :as jwt]
            [app.lemma-service.interface :as lemmas]
            [app.user-service.interface :as users]
            [app.web-api.core :as app])
  (:import [java.io ByteArrayInputStream ByteArrayOutputStream]
           [java.net URI]
           [java.net.http HttpClient HttpClient$Redirect HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]))

(defn- delete-tree! [dir]
  (doseq [file (reverse (file-seq dir))]
    (io/delete-file file)))

(defn- transit-body [value]
  (let [out (ByteArrayOutputStream.)]
    (transit/write (transit/writer out :json) value)
    (.toByteArray out)))

(defn- post-query [port]
  (let [request (-> (HttpRequest/newBuilder (URI/create (str "http://127.0.0.1:" port "/query")))
                    (.timeout (Duration/ofSeconds 5))
                    (.header "Content-Type" "application/transit+json")
                    (.POST (HttpRequest$BodyPublishers/ofByteArray
                            (transit-body {:query {:query/name :status/ping}})))
                    .build)
        response (.send (HttpClient/newHttpClient) request (HttpResponse$BodyHandlers/ofByteArray))]
    [(.statusCode response)
     (transit/read (transit/reader (ByteArrayInputStream. (.body response)) :json))]))

(defn- http-get [port path headers]
  (let [client (-> (HttpClient/newBuilder)
                   (.followRedirects HttpClient$Redirect/NEVER)
                   .build)
        builder (-> (HttpRequest/newBuilder (URI/create (str "http://127.0.0.1:" port path)))
                    (.timeout (Duration/ofSeconds 5))
                    .GET)
        _ (doseq [[k v] headers]
            (.header builder k v))
        response (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response)
     :headers (into {} (map (fn [[k vs]] [(str/lower-case k) (vec vs)])) (.map (.headers response)))
     :body (.body response)}))

(defn- http-head [port path headers]
  (let [client (-> (HttpClient/newBuilder)
                   (.followRedirects HttpClient$Redirect/NEVER)
                   .build)
        builder (-> (HttpRequest/newBuilder (URI/create (str "http://127.0.0.1:" port path)))
                    (.timeout (Duration/ofSeconds 5))
                    (.method "HEAD" (HttpRequest$BodyPublishers/noBody)))
        _ (doseq [[k v] headers]
            (.header builder k v))
        response (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response)
     :headers (into {} (map (fn [[k vs]] [(str/lower-case k) (vec vs)])) (.map (.headers response)))
     :body (.body response)}))

(defn- http-get-stream-headers [port path headers]
  (let [client (-> (HttpClient/newBuilder)
                   (.followRedirects HttpClient$Redirect/NEVER)
                   .build)
        builder (-> (HttpRequest/newBuilder (URI/create (str "http://127.0.0.1:" port path)))
                    (.timeout (Duration/ofSeconds 5))
                    (.header "Accept" "text/event-stream")
                    .GET)
        _ (doseq [[k v] headers]
            (.header builder k v))
        response (.send client (.build builder) (HttpResponse$BodyHandlers/ofInputStream))]
    (with-open [in (.body response)]
      (.read in)
      {:status (.statusCode response)
       :headers (into {} (map (fn [[k vs]] [(str/lower-case k) (vec vs)])) (.map (.headers response)))})))

(defn- first-header [response header-name]
  (first (get-in response [:headers (str/lower-case header-name)])))

(deftest application-lifecycle
  (let [dir (.toFile (Files/createTempDirectory "app-test-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0 :webserver/http-host "127.0.0.1"
                               :env "dev" :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [system (app/start opts)
            context (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            cache-dir (io/file (get-in context [:cache :config :storage-dir]))
            heartbeat (try
                        (is (= [200 :pong] (post-query (.getLocalPort (first (.getConnectors jetty))))))
                        (is (= {:query/result :pong} (tools/invoke-query {:query/name :status/ping})))
                        (->> (events/read (:event-store context) {:tenant-id control/control-plane-tenant-id})
                             (into [] (take 1)) first :event/id)
                        (finally (app/stop system)))]
        (is (.isStopped jetty))
        (is (false? (.exists cache-dir)))
        (is (some? heartbeat))
        (let [restarted (app/start opts)]
          (try
            (is (= heartbeat
                   (->> (events/read (get-in restarted [::app/context :event-store])
                                     {:tenant-id control/control-plane-tenant-id})
                        (into [] (take 1)) first :event/id)))
            (finally (app/stop restarted)))))
      (finally (delete-tree! dir)))))

(deftest edge-caching-sse-headers-and-no-cookie-leak
  (let [dir (.toFile (Files/createTempDirectory "app-edge-test-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0 :webserver/http-host "127.0.0.1"
                               :env "dev" :nrepl-port nil
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file dir "events.sqlite"))})
        system (app/start opts)]
    (try
      (let [ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            _ (lemmas/ensure-seed-catalogue! ctx lemmas/representative-catalogue-resource)
            otp (users/start-email-otp! ctx "edge-cache@example.org" nil "/study")
            verified (users/verify-email-otp! ctx (:challenge-token otp) (:dev-code otp))
            claims (users/session ctx (:session-token verified))
            now-sec (long (/ (System/currentTimeMillis) 1000))
            refresh-due-token (jwt/sign (:auth/secret ctx) "session"
                                        {:tenant-id (str (:tenant-id ctx))
                                         :user-id (str (:user-id claims))
                                         :email (:email claims)
                                         :version 0
                                         :iat (- now-sec (* 2 86400))}
                                        (+ now-sec (* 28 86400)))
            cookie-headers {"Cookie" (str "auth-token=" refresh-due-token)}]

        (testing "versioned and content-hashed static UI assets emit immutable public cache headers without Set-Cookie"
          (doseq [path ["/assets/datastar-rocket-1.0.5.js"
                        "/assets/starbase-modal-95880e351cf3.js"
                        "/assets/ui-sdk-0.1.0-beta.23.js"]]
            (let [resp (http-get port path cookie-headers)]
              (is (= 200 (:status resp)) path)
              (is (= "public, max-age=31536000, immutable" (first-header resp "cache-control")) path)
              (is (nil? (first-header resp "set-cookie")) path))))

        (testing "unversioned static UI assets emit short browser + edge cache headers without Set-Cookie"
          (let [resp (http-get port "/assets/lemma-audio.js" cookie-headers)]
            (is (= 200 (:status resp)))
            (is (= "public, max-age=300, s-maxage=86400, stale-while-revalidate=86400"
                   (first-header resp "cache-control")))
            (is (nil? (first-header resp "set-cookie")))))

        (testing "active Pronunciation Clips are edge-cacheable and never emit Set-Cookie even when session refresh is due"
          (let [study-resp (http-get port "/study" cookie-headers)
                audio-resp (http-get port "/lemmas/by%C4%87/audio" cookie-headers)
                missing-resp (http-get port "/lemmas/does-not-exist/audio" cookie-headers)]
            (is (= 200 (:status study-resp)))
            (is (= "no-store" (first-header study-resp "cache-control")))
            (is (some? (first-header study-resp "set-cookie")) "Control check confirms rolling session cookie refreshes on session routes")
            (is (= 200 (:status audio-resp)))
            (is (= "audio/wav" (first-header audio-resp "content-type")))
            (is (= "bytes" (first-header audio-resp "accept-ranges")))
            (is (some? (first-header audio-resp "etag")))
            (is (= "public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400"
                   (first-header audio-resp "cache-control")))
            (is (nil? (first-header audio-resp "set-cookie")))
            (is (= 404 (:status missing-resp)))
            (is (= "no-store" (first-header missing-resp "cache-control")))
            (is (nil? (first-header missing-resp "set-cookie")))))

        (testing "healthcheck returns 200 OK for GET and HEAD with no-store and no Set-Cookie"
          (let [resp (http-get port "/healthcheck" cookie-headers)
                head-resp (http-head port "/healthcheck" cookie-headers)]
            (is (= 200 (:status resp)))
            (is (= "OK" (:body resp)))
            (is (= "no-store" (first-header resp "cache-control")))
            (is (nil? (first-header resp "set-cookie")))
            (is (= 200 (:status head-resp)))
            (is (= "no-store" (first-header head-resp "cache-control")))
            (is (nil? (first-header head-resp "set-cookie")))))

        (testing "landing page and signed-in root redirect disable edge caching"
          (let [signed-out-home (http-get port "/" {})
                signed-in-home (http-get port "/" cookie-headers)]
            (is (= 200 (:status signed-out-home)))
            (is (= "no-store" (first-header signed-out-home "cache-control")))
            (is (= 302 (:status signed-in-home)))
            (is (= "/study" (first-header signed-in-home "location")))
            (is (= "no-store" (first-header signed-in-home "cache-control")))))

        (testing "live Datastar SSE stream disables proxy buffering and CDN transformation"
          (let [study-page (http-get port "/study" {})
                stream-path (second (re-find #"(\/study\?[^'\"\s]+|\/[^'\"\s]*stream[^'\"\s]*)" (:body study-page)))]
            (is (some? stream-path) "Study page exposes a Datastar SSE stream path")
            (when stream-path
              (let [sse-resp (http-get-stream-headers port stream-path {})]
                (is (= 200 (:status sse-resp)))
                (is (str/starts-with? (str/lower-case (or (first-header sse-resp "content-type") ""))
                                      "text/event-stream"))
                (is (= "no-cache, no-store, no-transform" (first-header sse-resp "cache-control")))
                (is (= "no" (first-header sse-resp "x-accel-buffering"))))))))
      (finally
        (app/stop system)
        (delete-tree! dir)))))

(deftest auto-seed-catalogue-idempotence
  (let [dir (.toFile (Files/createTempDirectory "app-autoseed-test-" (make-array FileAttribute 0)))
        db-file (str (io/file dir "events.sqlite"))
        opts (config/load-env {:webserver/http-port 0 :webserver/http-host "127.0.0.1"
                               :env "dev" :nrepl-port nil
                               :catalogue/auto-seed true
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file db-file})]
    (try
      (let [first-run (app/start opts)
            first-events (try
                           (let [ctx (::app/context first-run)]
                             (is (= 1000 (count (lemmas/active-slugs ctx))))
                             (count (into [] (events/read (:event-store ctx)
                                                          {:tenant-id (:tenant-id ctx)
                                                           :types #{:lemma/profile-published}}))))
                           (finally (app/stop first-run)))
            second-run (app/start opts)]
        (try
          (let [ctx (::app/context second-run)
                second-events (count (into [] (events/read (:event-store ctx)
                                                           {:tenant-id (:tenant-id ctx)
                                                            :types #{:lemma/profile-published}})))]
            (is (= 1000 (count (lemmas/active-slugs ctx))))
            (is (= first-events second-events) "Restarting with auto-seed enabled does not duplicate catalogue publish events"))
          (finally (app/stop second-run))))
      (finally (delete-tree! dir)))))

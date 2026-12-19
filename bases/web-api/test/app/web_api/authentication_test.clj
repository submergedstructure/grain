(ns app.web-api.authentication-test
  (:require [clojure.data.json :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [config.core :as config]
            [app.auth-provider.interface :as auth-provider]
            [app.auth-provider-local.interface :as local-auth]
            [app.auth-provider-stytch.interface :as stytch-auth]
            [app.lemma-service.interface :as lemmas]
            [app.user-service.interface :as users]
            [app.web-api.auth-config :as auth-config]
            [app.web-api.core :as app])
  (:import [com.sun.net.httpserver HttpHandler HttpServer]
           [java.net InetSocketAddress URI URLEncoder]
           [java.net.http HttpClient HttpClient$Redirect HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers]
           [java.nio.charset StandardCharsets]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]))

(defn- url-encode [value]
  (URLEncoder/encode (str value) StandardCharsets/UTF_8))

(defn- form-body [params]
  (str/join "&" (map (fn [[k v]] (str (url-encode (name k)) "=" (url-encode v))) params)))

(defn- parse-set-cookies [response]
  (let [raw (vec (.allValues (.headers response) "set-cookie"))]
    {:raw raw
     :map (into {}
                (keep (fn [header]
                        (let [[pair] (str/split header #";" 2)
                              [k v] (str/split pair #"=" 2)]
                          (when (seq k)
                            [(str/trim k) (or v "")]))))
                raw)}))

(defn- merge-cookies [jar set-cookie-map]
  (reduce-kv (fn [acc k v]
               (if (str/blank? v)
                 (dissoc acc k)
                 (assoc acc k v)))
             jar
             set-cookie-map))

(defn- cookie-header [jar]
  (when (seq jar)
    (str/join "; " (map (fn [[k v]] (str k "=" v)) jar))))

(defn- http-req [client origin method path form jar]
  (let [builder (-> (HttpRequest/newBuilder (URI/create (str origin path)))
                    (.timeout (Duration/ofSeconds 10)))]
    (when-let [hdr (cookie-header jar)]
      (.header builder "Cookie" hdr))
    (if (= :post method)
      (do
        (.header builder "Content-Type" "application/x-www-form-urlencoded")
        (.POST builder (HttpRequest$BodyPublishers/ofString (or form ""))))
      (.GET builder))
    (let [response (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))
          cookies (parse-set-cookies response)]
      {:status (.statusCode response)
       :body (.body response)
       :location (.orElse (.firstValue (.headers response) "location") nil)
       :set-cookies (:raw cookies)
       :cookies (merge-cookies jar (:map cookies))})))

(defn- wait-until
  ([pred] (wait-until pred 5000))
  ([pred timeout-ms]
   (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
     (loop []
       (if (pred)
         true
         (if (< (System/currentTimeMillis) deadline)
           (do (Thread/sleep 50) (recur))
           false))))))

(deftest self-serve-otp-google-unification-rolling-sessions-deactivation-and-deletion
  (let [dir (.toFile (Files/createTempDirectory "app-stytch-auth-" (make-array FileAttribute 0)))
        clock-sec (atom 1800000000)
        local-provider (local-auth/provider {:clock #(deref clock-sec)})
        cfg (config/load-env {:webserver/http-port 0
                              :webserver/http-host "127.0.0.1"
                              :env "dev"
                              :nrepl-port nil
                              :auth/public-origin "http://127.0.0.1:8080"
                              :auth/signing-secret (str (random-uuid))
                              :auth/provider local-provider
                              :event-store-conn/type :sqlite
                              :event-store-conn/database-file (str (io/file dir "events.sqlite"))})
        client (-> (HttpClient/newBuilder)
                   (.followRedirects HttpClient$Redirect/NEVER)
                   .build)]
    (try
      (let [system (app/start cfg)
            ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))
            req (fn [method path form jar] (http-req client origin method path form jar))]
        (try
          (lemmas/load-representative-catalogue! ctx)

          (testing "legacy magic-link routes are retired and root serves public landing page while signed out"
            (let [signed-out-home (req :get "/" nil {})]
              (is (= 200 (:status signed-out-home)))
              (is (nil? (:location signed-out-home))))
            (is (= 404 (:status (req :get "/auth/magic-link" nil {}))))
            (is (= 404 (:status (req :get "/auth/verify?jwt=invalid" nil {}))))
            (is (= 404 (:status (req :post "/auth/password" "" {})))))

          (testing "self-serve Email 6-digit OTP creates account, enforces invalid/throttle rules, sets 30-day cookie, and returns to originating page"
            (let [sign-in (req :get "/auth/sign-in?return-to=%2Freference%3Fq%3Dby%25C4%2587" nil {})]
              (is (= 200 (:status sign-in)))
              (is (str/includes? (:body sign-in) "Continue with Google"))
              (is (str/includes? (:body sign-in) "Send 6-digit code")))

            (let [send-res (req :post "/auth/otp/send"
                                (form-body {:email-address "  Learner@Example.org "
                                            :return-to "/reference?q=by%C4%87"})
                                {})
                  jar (:cookies send-res)
                  code (:code (local-auth/latest-otp-for-email local-provider "learner@example.org"))]
              (is (= 200 (:status send-res)))
              (is (re-matches #"\d{6}" code))
              (is (str/includes? (:body send-res) code) "Dev mode shows code in UI")

              (let [throttled (req :post "/auth/otp/send"
                                   (form-body {:email-address "learner@example.org"
                                               :return-to "/study"})
                                   jar)]
                (is (= 429 (:status throttled))))

              (let [bad-code (req :post "/auth/otp/verify" (form-body {:code "000000"}) jar)]
                (is (= 400 (:status bad-code)))
                (is (str/includes? (:body bad-code) "invalid or expired")))

              (let [ok (req :post "/auth/otp/verify" (form-body {:code code}) jar)
                    session-cookie (first (filter #(str/starts-with? % "auth-token=") (:set-cookies ok)))
                    auth-jar (:cookies ok)]
                (is (= 303 (:status ok)))
                (is (= "/reference?q=by%C4%87" (:location ok)))
                (is (some? session-cookie))
                (is (str/includes? (str/lower-case session-cookie) "httponly"))
                (is (str/includes? session-cookie "Max-Age=2592000"))

                (let [signed-in-home (req :get "/" nil auth-jar)]
                  (is (= 302 (:status signed-in-home)))
                  (is (= "/study" (:location signed-in-home))))

                (let [acct-page (req :get "/auth/account" nil auth-jar)]
                  (is (= 200 (:status acct-page)))
                  (is (str/includes? (:body acct-page) "learner@example.org"))
                  (is (str/includes? (:body acct-page) "Delete Account")))

                (let [first-user-id (:user-id (users/account ctx "learner@example.org"))]
                  (is (uuid? first-user-id))

                  (testing "Google OAuth with the same verified email unifies into the exact same Account and enforces PKCE/state"
                    (is (= 400 (:status (req :get "/auth/oauth/google/callback?token=fake" nil {}))))
                    (let [start-res (req :post "/auth/oauth/google/start"
                                         (form-body {:return-to "https://evil.example/phish"})
                                         {})
                          oauth-jar (:cookies start-res)
                          local-url (:location start-res)
                          local-page (req :get local-url nil oauth-jar)
                          challenge (second (re-find #"code_challenge=([^&]+)" local-url))]
                      (is (= 303 (:status start-res)))
                      (is (str/starts-with? local-url "/auth/oauth/google/local?"))
                      (is (= 200 (:status local-page)))
                      (let [submit (req :post "/auth/oauth/google/local"
                                        (form-body {:email-address "LEARNER@example.org"
                                                    :code-challenge challenge})
                                        oauth-jar)
                            cb (req :get (:location submit) nil oauth-jar)]
                        (is (= 303 (:status cb)))
                        (is (= "/study" (:location cb)) "Unsafe external return-to falls back to /study")
                        (is (= first-user-id (:user-id (users/account ctx "learner@example.org"))))

                        (testing "rolling 30-day session refreshes on authenticated activity after 24 hours"
                          (let [token (get (:cookies cb) "auth-token")
                                claims-now (users/session ctx token)
                                claims-later (users/session (assoc ctx :auth/now-sec (+ (long (/ (System/currentTimeMillis) 1000)) (* 2 86400))) token)]
                            (is (some? claims-now))
                            (is (nil? (:refresh-token claims-now)))
                            (is (some? (:refresh-token claims-later)))))

                        (testing "explicit sign-out revokes all earlier sessions immediately"
                          (let [logout-res (req :post "/auth/logout" "" (:cookies cb))]
                            (is (= 303 (:status logout-res)))
                            (is (= 303 (:status (req :get "/auth/account" nil (:cookies cb)))))
                            (is (= 303 (:status (req :get "/auth/account" nil auth-jar))))
                            (let [after-logout-home (req :get "/" nil (:cookies cb))]
                              (is (= 200 (:status after-logout-home)))
                              (is (nil? (:location after-logout-home)))))))))))))

          (testing "self-serve Account deletion fails safely when provider is down, then removes provider user, revokes sessions, erases all 5 lemma projections, and allows clean brand-new re-signup"
            (let [send-res (req :post "/auth/otp/send"
                                (form-body {:email-address "delete-me@example.org" :return-to "/study"})
                                {})
                  code (:code (local-auth/latest-otp-for-email local-provider "delete-me@example.org"))
                  login-res (req :post "/auth/otp/verify" (form-body {:code code}) (:cookies send-res))
                  jar (:cookies login-res)
                  acct (users/account ctx "delete-me@example.org")
                  old-uid (:user-id acct)
                  old-provider-uid (:provider-user-id acct)
                  learner-ctx (assoc ctx :auth-claims {:user-id old-uid :email "delete-me@example.org"})]
              (is (uuid? old-uid))
              (is (string? old-provider-uid))

              (lemmas/review-study-card! learner-ctx "być" :good :pl-to-en)
              (lemmas/set-known-lemma! learner-ctx "mieć" true)
              (lemmas/set-personal-note! learner-ctx "być" "Private mnemonic to erase")
              (lemmas/update-study-settings! learner-ctx {:request-retention 0.85 :maximum-interval 180 :daily-new-limit 15})
              (lemmas/request-extra-new-cards! learner-ctx {:batch-size 5 :timezone "UTC"})
              (is (some? (lemmas/study-schedule ctx old-uid "być" :pl-to-en)))
              (is (true? (lemmas/known-lemma? ctx old-uid "mieć")))
              (is (= "Private mnemonic to erase" (lemmas/personal-note ctx old-uid "być")))
              (is (some? (lemmas/learner-study-settings ctx old-uid)))
              (is (some? (lemmas/study-pacing ctx old-uid)))

              (is (= 400 (:status (req :post "/auth/account/delete" (form-body {:confirm-delete "NO"}) jar)))
                  "Deletion requires explicit confirmation")

              (local-auth/set-fail-delete! local-provider true)
              (let [failed (req :post "/auth/account/delete" (form-body {:confirm-delete "DELETE"}) jar)]
                (is (= 503 (:status failed)))
                (is (= 200 (:status (req :get "/auth/account" nil jar)))
                    "Account remains intact when provider deletion fails"))
              (local-auth/set-fail-delete! local-provider false)

              (let [deleted (req :post "/auth/account/delete" (form-body {:confirm-delete "DELETE"}) jar)]
                (is (= 303 (:status deleted)))
                (is (= "/auth/account-deleted" (:location deleted)))
                (is (= 200 (:status (req :get "/auth/account-deleted" nil {}))))
                (is (= 303 (:status (req :get "/auth/account" nil jar))) "Old cookie stops authenticating immediately")
                (is (some #{old-provider-uid} (local-auth/deleted-user-ids local-provider)))

                (is (wait-until
                     #(and (nil? (lemmas/study-schedule ctx old-uid "być" :pl-to-en))
                           (false? (lemmas/known-lemma? ctx old-uid "mieć"))
                           (nil? (lemmas/personal-note ctx old-uid "być"))
                           (nil? (lemmas/learner-study-settings ctx old-uid))
                           (nil? (lemmas/study-pacing ctx old-uid))))
                    "Deleted account's live lemma projections are erased")

                (let [re-send (req :post "/auth/otp/send"
                                   (form-body {:email-address "delete-me@example.org" :return-to "/study"})
                                   {})
                      re-code (:code (local-auth/latest-otp-for-email local-provider "delete-me@example.org"))
                      re-login (req :post "/auth/otp/verify" (form-body {:code re-code}) (:cookies re-send))
                      new-acct (users/account ctx "delete-me@example.org")]
                  (is (= 303 (:status re-login)))
                  (is (true? (:active new-acct)))
                  (is (false? (:deleted new-acct)))
                  (is (not= old-uid (:user-id new-acct)) "Re-signup creates a brand-new Account identity")
                  (is (nil? (lemmas/study-schedule ctx (:user-id new-acct) "być" :pl-to-en)))
                  (is (nil? (lemmas/personal-note ctx (:user-id new-acct) "być")))))))

          (testing "operator deactivation immediately invalidates active sessions and blocks future OTP and OAuth sign-in"
            (let [send-res (req :post "/auth/otp/send"
                                (form-body {:email-address "blocked@example.org" :return-to "/study"})
                                {})
                  code (:code (local-auth/latest-otp-for-email local-provider "blocked@example.org"))
                  login-res (req :post "/auth/otp/verify" (form-body {:code code}) (:cookies send-res))
                  jar (:cookies login-res)]
              (is (= 200 (:status (req :get "/auth/account" nil jar))))
              (users/deactivate! ctx "blocked@example.org")
              (is (= 303 (:status (req :get "/auth/account" nil jar)))
                  "Deactivated account's active session stops authenticating immediately")
              (is (= 403 (:status (req :post "/auth/otp/send"
                                       (form-body {:email-address "blocked@example.org" :return-to "/study"})
                                       {}))))
              (let [start-res (req :post "/auth/oauth/google/start" (form-body {:return-to "/study"}) {})
                    oauth-jar (:cookies start-res)
                    challenge (second (re-find #"code_challenge=([^&]+)" (:location start-res)))
                    submit (req :post "/auth/oauth/google/local"
                                (form-body {:email-address "blocked@example.org" :code-challenge challenge})
                                oauth-jar)
                    cb (req :get (:location submit) nil oauth-jar)]
                (is (= 403 (:status cb))))))

          (finally (app/stop system))))
      (finally (doseq [file (reverse (file-seq dir))] (io/delete-file file))))))

(deftest stytch-provider-substitution-through-http-consumer
  (let [dir (.toFile (Files/createTempDirectory "app-stytch-sub-" (make-array FileAttribute 0)))
        stub-server (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)
        deleted-ids (atom [])
        write-json (fn [exchange status payload]
                     (let [bytes (.getBytes (json/write-str payload) StandardCharsets/UTF_8)]
                       (.add (.getResponseHeaders exchange) "Content-Type" "application/json")
                       (.sendResponseHeaders exchange status (alength bytes))
                       (with-open [out (.getResponseBody exchange)]
                         (.write out bytes))))]
    (.createContext
     stub-server "/"
     (reify HttpHandler
       (handle [_ exchange]
         (with-open [exchange exchange]
           (let [path (.getPath (.getRequestURI exchange))
                 raw (slurp (.getRequestBody exchange))
                 body (when (seq raw) (json/read-str raw :key-fn keyword))]
             (cond
               (= path "/v1/otps/email/login_or_create")
               (write-json exchange 200 {:email_id "stytch-email-1" :user_id "stytch-user-1"})

               (= path "/v1/otps/authenticate")
               (if (= "654321" (:code body))
                 (write-json exchange 200
                             {:user_id "stytch-user-1"
                              :user {:user_id "stytch-user-1"
                                     :emails [{:email_id "stytch-email-1"
                                               :email "stytch-learner@example.org"
                                               :verified true}]}})
                 (write-json exchange 401 {:error_message "invalid"}))

               (str/starts-with? path "/v1/users/")
               (do
                 (swap! deleted-ids conj (subs path (count "/v1/users/")))
                 (write-json exchange 200 {:user_id "stytch-user-1"}))

               :else
               (write-json exchange 404 {})))))))
    (.start stub-server)
    (try
      (let [stytch-base (str "http://127.0.0.1:" (.getPort (.getAddress stub-server)))
            cfg (config/load-env {:webserver/http-port 0
                                  :webserver/http-host "127.0.0.1"
                                  :env "dev"
                                  :nrepl-port nil
                                  :auth/public-origin "http://127.0.0.1:8080"
                                  :auth/signing-secret (str (random-uuid))
                                  :auth/provider :stytch
                                  :stytch/project-id "project-test-1"
                                  :stytch/secret "secret-test-1"
                                  :stytch/public-token "public-token-test-1"
                                  :stytch/base-url stytch-base
                                  :event-store-conn/type :sqlite
                                  :event-store-conn/database-file (str (io/file dir "events.sqlite"))})
            system (app/start cfg)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))
            client (-> (HttpClient/newBuilder) (.followRedirects HttpClient$Redirect/NEVER) .build)
            req (fn [method path form jar] (http-req client origin method path form jar))]
        (try
          (is (= 404 (:status (req :get "/auth/oauth/google/local" nil {})))
              "Local OAuth simulator route is absent when Stytch provider is configured")
          (let [send-res (req :post "/auth/otp/send"
                              (form-body {:email-address "stytch-learner@example.org" :return-to "/study"})
                              {})
                verify-res (req :post "/auth/otp/verify"
                                (form-body {:code "654321"})
                                (:cookies send-res))
                del-res (req :post "/auth/account/delete"
                             (form-body {:confirm-delete "DELETE"})
                             (:cookies verify-res))]
            (is (= 200 (:status send-res)))
            (is (not (str/includes? (:body send-res) "Local development mode code")))
            (is (= 303 (:status verify-res)))
            (is (= "/study" (:location verify-res)))
            (is (= 303 (:status del-res)))
            (is (= ["stytch-user-1"] @deleted-ids)))
          (finally (app/stop system))))
      (finally
        (.stop stub-server 0)
        (doseq [file (reverse (file-seq dir))] (io/delete-file file))))))

(deftest development-and-production-auth-configuration
  (let [dev (config/load-env {:env "dev" :auth/provider nil})]
    (is (auth-provider/provider? (:auth/provider (auth-config/settings dev))))
    (is (= :local (auth-provider/provider-kind (:auth/provider (auth-config/settings dev)))))
    (is (= :local (auth-provider/provider-kind (:auth/provider (auth-config/settings (assoc dev :auth/provider "local")))))))

  (let [prod-base {:env "production"
                   :auth/public-origin "https://app.example.org"
                   :auth/signing-secret (str (random-uuid))
                   :stytch/project-id "project-live-123"
                   :stytch/secret "secret-live-123"
                   :stytch/public-token "public-token-live-123"
                   :stytch/base-url "https://api.stytch.com"}]
    (let [resolved (auth-config/settings prod-base)]
      (is (true? (:auth/secure-cookie? resolved)))
      (is (false? (:auth/dev? resolved)))
      (is (= :stytch (auth-provider/provider-kind (:auth/provider resolved)))))

    (let [custom-stytch (stytch-auth/provider {:project-id "p" :secret "s" :public-token "t"
                                               :base-url "https://api.stytch.com"})]
      (is (identical? custom-stytch
                      (:auth/provider (auth-config/settings (assoc prod-base :auth/provider custom-stytch))))))

    (doseq [invalid [(dissoc prod-base :auth/signing-secret)
                     (dissoc prod-base :stytch/project-id)
                     (dissoc prod-base :stytch/secret)
                     (dissoc prod-base :stytch/public-token)
                     (assoc prod-base :auth/provider :local)
                     (assoc prod-base :auth/provider "local")
                     (assoc prod-base :auth/provider (local-auth/provider))
                     (assoc prod-base :auth/provider "typo")
                     (assoc prod-base :auth/provider identity)
                     (assoc prod-base :auth/public-origin "http://app.example.org")
                     (assoc prod-base :stytch/base-url "http://127.0.0.1:8080")]]
      (is (thrown? clojure.lang.ExceptionInfo (auth-config/settings invalid))
          (pr-str invalid)))))

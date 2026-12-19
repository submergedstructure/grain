(ns app.web-api.authentication-test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [config.core :as config]
            [app.email.interface :as email]
            [app.email.interface.protocol :as protocol]
            [app.user-service.interface :as users]
            [app.web-api.auth-config :as auth-config]
            [app.web-api.core :as app])
  (:import [java.net URI]
           [java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]
           [java.util.concurrent LinkedBlockingQueue TimeUnit]))

(defn- http [client origin path form cookie]
  (let [builder (HttpRequest/newBuilder (URI/create (str origin path)))]
    (.timeout builder (Duration/ofSeconds 10))
    (when cookie (.header builder "Cookie" cookie))
    (when form
      (.header builder "Content-Type" "application/x-www-form-urlencoded")
      (.POST builder (HttpRequest$BodyPublishers/ofString form)))
    (let [response (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))]
      {:status (.statusCode response)
       :body (.body response)
       :location (.orElse (.firstValue (.headers response) "location") "")
       :cookie (.orElse (.firstValue (.headers response) "set-cookie") "")})))

(deftest magic-link-only-sign-in
  (let [dir (.toFile (Files/createTempDirectory "app-signin-" (make-array FileAttribute 0)))
        mail (LinkedBlockingQueue.)
        config (config/load-env {:webserver/http-port 0 :webserver/http-host "127.0.0.1"
                                 :env "dev" :nrepl-port nil
                                 :auth/public-origin "http://localhost:8080"
                                 :auth/signing-secret (str (random-uuid))
                                 :email/sender (reify protocol/Email
                                                 (send! [_ message] (.add mail message)))
                                 :event-store-conn/type :sqlite
                                 :event-store-conn/database-file (str (io/file dir "events.sqlite"))})]
    (try
      (let [app (app/start config)
            ctx (::app/context app)
            jetty (get-in app [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            origin (str "http://127.0.0.1:" (.getLocalPort (first (.getConnectors jetty))))
            request (partial http (HttpClient/newHttpClient) origin)]
        (try
          (is (empty? (.toArray mail)))
          (is (nil? (:cognitect.anomalies/category (users/provision! ctx "User@example.org"))))
          (is (= 200 (:status (request "/auth/sign-in" nil nil))))
          (let [unknown (request "/auth/magic-link" "email-address=unknown%40example.org" nil)
                known (request "/auth/magic-link" "email-address=USER%40example.org" nil)]
            (is (= 200 (:status known)))
            (is (= unknown known)))
          (let [message (.poll mail 40 TimeUnit/SECONDS)]
            (is (= "user@example.org" (:to message)) "Delivery through the tenant processor")
            (when message
              (let [path (re-find #"/auth/verify\?jwt=\S+" (:text message))
                    attempts (mapv deref (vec (repeatedly 2 #(future (request path nil nil)))))
                    success (first (filter #(= 303 (:status %)) attempts))
                    cookie (first (str/split (:cookie success "") #";"))]
                (is (= [303 400] (sort (map :status attempts))))
                (is (str/includes? (str/lower-case (:cookie success "")) "httponly"))
                (let [signed-in-home (request "/" nil cookie)]
                  (is (= 302 (:status signed-in-home)))
                  (is (= "/study" (:location signed-in-home))))
                (is (= 303 (:status (request "/auth/logout" "" cookie))))
                (let [signed-out-home (request "/" nil cookie)]
                  (is (= 200 (:status signed-out-home)))
                  (is (= "" (:location signed-out-home)))))))
          (users/provision! ctx "inactive@example.org")
          (request "/auth/magic-link" "email-address=inactive%40example.org" nil)
          (let [message (.poll mail 25 TimeUnit/SECONDS)]
            (is (= "inactive@example.org" (:to message)))
            (users/deactivate! ctx "inactive@example.org")
            (when message
              (let [path (re-find #"/auth/verify\?jwt=\S+" (:text message))]
                (is (= 400 (:status (request path nil nil)))))))
          (is (= 400 (:status (request "/auth/verify?jwt=invalid" nil nil))))
          (is (= 404 (:status (request "/auth/callback" nil nil))))
          (is (= 404 (:status (request "/auth/password" "" nil))))
          (finally (app/stop app))))
      (finally (doseq [file (reverse (file-seq dir))] (io/delete-file file))))))

(deftest development-delivery
  (let [dev (config/load-env {:env "dev" :email/provider nil :email/from nil})]
    (is (email/sender? (:email/sender (auth-config/settings dev))))
    (is (email/sender? (:email/sender (auth-config/settings (assoc dev :email/provider "mailpit")))))))

(deftest delivery-configuration
  (let [base {:env "production" :auth/public-origin "https://app.example.org"
              :auth/signing-secret (str (random-uuid)) :email/from "sign-in@example.org"}]
    (is (true? (:auth/secure-cookie? (auth-config/settings base))))
    (is (email/sender? (:email/sender (auth-config/settings base))))
    (let [other (reify protocol/Email (send! [_ _]))]
      (is (identical? other (:email/sender (auth-config/settings (assoc base :email/sender other))))))
    (doseq [invalid [(dissoc base :auth/signing-secret) (dissoc base :email/from)
                     (assoc base :email/provider "mailpit") (assoc base :email/provider "typo")
                     (assoc base :email/sender identity) (assoc base :email/send! identity)
                     (assoc base :auth/public-origin "http://app.example.org")]]
      (is (thrown? clojure.lang.ExceptionInfo (auth-config/settings invalid))))))

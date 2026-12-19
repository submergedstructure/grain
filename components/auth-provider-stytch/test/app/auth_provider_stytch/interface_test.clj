(ns app.auth-provider-stytch.interface-test
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [app.auth-provider.interface :as auth-provider]
            [app.auth-provider-stytch.interface :as stytch])
  (:import [com.sun.net.httpserver HttpHandler HttpServer]
           [java.net InetSocketAddress]
           [java.nio.charset StandardCharsets]
           [java.util Base64]))

(defn- write-json [exchange status payload]
  (let [bytes (.getBytes (json/write-str payload) StandardCharsets/UTF_8)]
    (.add (.getResponseHeaders exchange) "Content-Type" "application/json")
    (.sendResponseHeaders exchange status (alength bytes))
    (with-open [out (.getResponseBody exchange)]
      (.write out bytes))))

(deftest stytch-rest-endpoints-and-error-handling
  (let [server (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)
        requests (atom [])
        state (atom {:otp-send-status 200
                     :otp-auth-status 200
                     :otp-verified true
                     :oauth-auth-status 200
                     :oauth-verified true
                     :delete-status 200})
        base-url (str "http://127.0.0.1:" (.getPort (.getAddress server)))
        expected-auth (str "Basic " (.encodeToString (Base64/getEncoder)
                                                     (.getBytes "proj-1:sec-1" StandardCharsets/UTF_8)))]
    (.createContext
     server "/"
     (reify HttpHandler
       (handle [_ exchange]
         (with-open [exchange exchange]
           (let [method (.getRequestMethod exchange)
                 path (.getPath (.getRequestURI exchange))
                 auth (.getFirst (.getRequestHeaders exchange) "Authorization")
                 raw (slurp (.getRequestBody exchange))
                 body (when (seq raw) (json/read-str raw :key-fn keyword))]
             (swap! requests conj {:method method :path path :auth auth :body body})
             (cond
               (= path "/v1/otps/email/login_or_create")
               (let [status (:otp-send-status @state)]
                 (write-json exchange status
                             (if (= 200 status)
                               {:email_id "email-test-1" :user_id "user-test-1"}
                               {:error_message "rate limit"})))

               (= path "/v1/otps/authenticate")
               (let [status (:otp-auth-status @state)]
                 (write-json exchange status
                             (if (= 200 status)
                               {:user_id "user-test-1"
                                :user {:user_id "user-test-1"
                                       :emails [{:email_id "email-test-1"
                                                 :email "learner@example.org"
                                                 :verified (:otp-verified @state)}]}}
                               {:error_message "invalid code"})))

               (= path "/v1/oauth/authenticate")
               (let [status (:oauth-auth-status @state)]
                 (write-json exchange status
                             (if (= 200 status)
                               {:user_id "user-test-1"
                                :user {:user_id "user-test-1"
                                       :emails [{:email_id "email-test-1"
                                                 :email "learner@example.org"
                                                 :verified (:oauth-verified @state)}]}}
                               {:error_message "bad token"})))

               (str/starts-with? path "/v1/users/")
               (write-json exchange (:delete-status @state) {:user_id "user-test-1"})

               :else
               (write-json exchange 404 {:error_message "not found"})))))))
    (.start server)
    (try
      (let [p (stytch/provider {:project-id "proj-1"
                                :secret "sec-1"
                                :public-token "pub-token-1"
                                :base-url base-url})]
        (is (auth-provider/provider? p))
        (is (= :stytch (auth-provider/provider-kind p)))

        (testing "google OAuth start URL encodes public_token, redirect URLs, and PKCE challenge"
          (let [url (auth-provider/google-oauth-start-url
                     p {:callback-url "https://app.example.org/auth/oauth/google/callback"
                        :code-challenge "abc123challenge"})]
            (is (str/starts-with? url (str base-url "/v1/public/oauth/google/start?")))
            (is (str/includes? url "public_token=pub-token-1"))
            (is (str/includes? url "login_redirect_url=https%3A%2F%2Fapp.example.org%2Fauth%2Foauth%2Fgoogle%2Fcallback"))
            (is (str/includes? url "signup_redirect_url=https%3A%2F%2Fapp.example.org%2Fauth%2Foauth%2Fgoogle%2Fcallback"))
            (is (str/includes? url "pkce_code_challenge=abc123challenge"))))

        (testing "email OTP send and verify use Basic Auth and require verified email"
          (is (= {:method-id "email-test-1" :provider-user-id "user-test-1"}
                 (auth-provider/send-email-otp! p {:email "learner@example.org" :expiration-minutes 10})))
          (is (= expected-auth (:auth (last @requests))))
          (is (= {:email "learner@example.org" :email-verified? true :provider-user-id "user-test-1"}
                 (auth-provider/authenticate-email-otp! p {:method-id "email-test-1" :code "123456"})))
          (swap! state assoc :otp-auth-status 401)
          (is (nil? (auth-provider/authenticate-email-otp! p {:method-id "email-test-1" :code "000000"})))
          (swap! state assoc :otp-auth-status 200 :otp-verified false)
          (is (nil? (auth-provider/authenticate-email-otp! p {:method-id "email-test-1" :code "123456"})))
          (swap! state assoc :otp-send-status 429)
          (is (= :rate-limited
                 (try
                   (auth-provider/send-email-otp! p {:email "learner@example.org"})
                   nil
                   (catch clojure.lang.ExceptionInfo ex
                     (:auth-provider/category (ex-data ex)))))))

        (testing "google OAuth token exchange forwards code_verifier and rejects unverified emails"
          (is (= {:email "learner@example.org" :email-verified? true :provider-user-id "user-test-1"}
                 (auth-provider/authenticate-oauth! p {:token "oauth-tok" :code-verifier "verifier-1"})))
          (is (= {:token "oauth-tok" :code_verifier "verifier-1"} (:body (last @requests))))
          (swap! state assoc :oauth-verified false)
          (is (nil? (auth-provider/authenticate-oauth! p {:token "oauth-tok" :code-verifier "verifier-1"})))
          (swap! state assoc :oauth-verified true :oauth-auth-status 400)
          (is (nil? (auth-provider/authenticate-oauth! p {:token "bad-tok" :code-verifier "verifier-1"}))))

        (testing "user deletion treats 200 and 404 as deleted and throws unavailable on 503"
          (is (= {:deleted true} (auth-provider/delete-user! p "user-test-1")))
          (is (= "DELETE" (:method (last @requests))))
          (is (= "/v1/users/user-test-1" (:path (last @requests))))
          (swap! state assoc :delete-status 404)
          (is (= {:deleted true} (auth-provider/delete-user! p "user-test-1")))
          (swap! state assoc :delete-status 503)
          (is (= :unavailable
                 (try
                   (auth-provider/delete-user! p "user-test-1")
                   nil
                   (catch clojure.lang.ExceptionInfo ex
                     (:auth-provider/category (ex-data ex))))))))
      (finally (.stop server 0)))))

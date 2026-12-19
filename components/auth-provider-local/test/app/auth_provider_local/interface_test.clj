(ns app.auth-provider-local.interface-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [app.auth-provider.interface :as auth-provider]
            [app.auth-provider-local.interface :as local])
  (:import [java.nio.charset StandardCharsets]
           [java.security MessageDigest]
           [java.util Base64]))

(defn- challenge [verifier]
  (.encodeToString (.withoutPadding (Base64/getUrlEncoder))
                   (.digest (MessageDigest/getInstance "SHA-256")
                            (.getBytes ^String verifier StandardCharsets/UTF_8))))

(deftest local-otp-oauth-pkce-and-delete-lifecycle
  (let [clock-sec (atom 1700000000)
        p (local/provider {:clock #(deref clock-sec)})]
    (is (auth-provider/provider? p))
    (is (= :local (auth-provider/provider-kind p)))

    (testing "email OTP generates 6-digit single-use expiring code"
      (let [{:keys [method-id provider-user-id dev-code]}
            (auth-provider/send-email-otp! p {:email "  Learner@Example.org " :expiration-minutes 10})]
        (is (string? method-id))
        (is (string? provider-user-id))
        (is (re-matches #"\d{6}" dev-code))
        (is (= dev-code (:code (local/latest-otp-for-email p "learner@example.org"))))
        (is (nil? (auth-provider/authenticate-email-otp! p {:method-id method-id :code "999999"})))
        (is (= {:email "learner@example.org"
                :email-verified? true
                :provider-user-id provider-user-id}
               (auth-provider/authenticate-email-otp! p {:method-id method-id :code dev-code})))
        (is (nil? (auth-provider/authenticate-email-otp! p {:method-id method-id :code dev-code})))))

    (testing "expired OTP code is rejected"
      (let [{:keys [method-id dev-code]}
            (auth-provider/send-email-otp! p {:email "expire@example.org" :expiration-minutes 2})]
        (swap! clock-sec + 121)
        (is (nil? (auth-provider/authenticate-email-otp! p {:method-id method-id :code dev-code})))))

    (testing "local Google OAuth enforces PKCE and shares provider-user-id with same email"
      (let [verifier "pkce-secret-verifier-value-12345"
            ch (challenge verifier)
            start-url (auth-provider/google-oauth-start-url p {:code-challenge ch :state "st-1"})
            token (local/issue-local-oauth-token! p {:email "learner@example.org" :code-challenge ch})]
        (is (str/starts-with? start-url "/auth/oauth/google/local?"))
        (is (nil? (auth-provider/authenticate-oauth! p {:token token :code-verifier "wrong-verifier"})))
        (let [res (auth-provider/authenticate-oauth! p {:token token :code-verifier verifier})]
          (is (= "learner@example.org" (:email res)))
          (is (true? (:email-verified? res)))
          (is (= (:provider-user-id (local/latest-otp-for-email p "learner@example.org"))
                 (:provider-user-id res))))
        (is (nil? (auth-provider/authenticate-oauth! p {:token token :code-verifier verifier})))))

    (testing "delete removes local provider user and supports simulated outage"
      (let [uid (:provider-user-id (local/latest-otp-for-email p "learner@example.org"))]
        (local/set-fail-delete! p true)
        (is (thrown? clojure.lang.ExceptionInfo (auth-provider/delete-user! p uid)))
        (local/set-fail-delete! p false)
        (is (= {:deleted true} (auth-provider/delete-user! p uid)))
        (is (= [uid] (local/deleted-user-ids p)))
        (let [{:keys [provider-user-id]} (auth-provider/send-email-otp! p {:email "learner@example.org"})]
          (is (not= uid provider-user-id)))))))

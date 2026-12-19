(ns app.user-service.email-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [app.auth-provider.interface.protocol :as auth-protocol]
            [app.user-service.core.logic :as logic]
            [app.user-service.interface :as users]
            [app.user-service.interface.schemas :as schemas]))

(deftest account-address-syntax
  (let [label (apply str (repeat 63 "a"))
        domain (str label "." label "." label)
        at-limit (str (apply str (repeat 62 "a")) "@" domain)]
    (testing "Email addresses are trimmed, lowercased, and limited to 254 characters"
      (doseq [[input canonical] [["  O'Neil+Tag@Sub-Domain.Example " "o'neil+tag@sub-domain.example"]
                                 ["user@localhost" "user@localhost"]
                                 [(str "x@" label) (str "x@" label)]
                                 [at-limit at-limit]]]
        (is (m/validate :user/email-address input) input)
        (is (= canonical (logic/normalize input)) input)))
    (testing "invalid syntax, oversize inputs and non-ASCII input before case folding"
      (doseq [input [nil "" "a@@example.org" "a b@example.org" "a@b..org" "a@example.org."
                     "a@bad_host" "a@-example.org" "a@example-.org" "a@b,c@d" "K@example.org"
                     "a\u0000@example.org" (str "a@" label "b") (str "x" at-limit)]]
        (is (false? (m/validate :user/email-address input)) (pr-str input))
        (is (nil? (logic/normalize input)) (pr-str input))))))

(deftest safe-return-to-validation
  (testing "same-origin relative paths and /auth/account are preserved"
    (doseq [path ["/study" "/reference" "/reference?q=by%C4%87" "/lemmas/by%C4%87?return-to=%2Fstudy"
                  "/inflections?tab=verbs" "/glossary?entry=lemma" "/auth/account"]]
      (is (= path (users/safe-return-to path)) path)))
  (testing "external URLs, protocol-relative paths, control characters, and auth loops fall back to /study"
    (doseq [bad [nil "" "  " "https://evil.example/steal" "http://127.0.0.1:8080/study"
                 "//evil.example/steal" "/\\evil.example" "study" "/auth" "/auth/sign-in"
                 "/auth/logout" "/auth/account/delete" "/study\r\nSet-Cookie: a=1"
                 "/study\u0000x"]]
      (is (= "/study" (users/safe-return-to bad)) (pr-str bad)))))

(deftest registered-command-schemas
  (testing ":user/authenticate and :user/deactivate validate email syntax"
    (is (m/validate :user/authenticate {:email-address " User+Tag@Example.org "
                                        :provider-user-id "user-test-1"
                                        :auth-method :email-otp}))
    (is (m/validate :user/authenticate {:email-address "user@example.org"
                                        :auth-method :google-oauth}))
    (is (false? (m/validate :user/authenticate {:email-address "user@bad_domain.example"
                                                :auth-method :email-otp})))
    (is (false? (m/validate :user/authenticate {:email-address "user@example.org"
                                                :auth-method :password})))
    (is (m/validate :user/deactivate {:email-address " User+Tag@Example.org "}))
    (is (false? (m/validate :user/deactivate {:email-address "user@bad_domain.example"}))))
  (testing ":user/logout and :user/delete-account are closed maps"
    (is (m/validate :user/logout {}))
    (is (m/validate :user/delete-account {}))
    (is (false? (m/validate :user/delete-account {:unexpected true})))))

(deftest account-reducer-lifecycle-and-clean-resignup
  (let [uid1 (random-uuid)
        uid2 (random-uuid)
        s1 (logic/account-state nil {:event/type :user/authenticated
                                     :event/id (random-uuid)
                                     :user-id uid1
                                     :email-address "learner@example.org"
                                     :provider-user-id "stytch-1"
                                     :auth-method :email-otp
                                     :created true})
        s2 (logic/account-state s1 {:event/type :user/authenticated
                                    :event/id (random-uuid)
                                    :user-id uid1
                                    :email-address "learner@example.org"
                                    :provider-user-id "stytch-1"
                                    :auth-method :google-oauth
                                    :created false})
        s3 (logic/account-state s2 {:event/type :user/logged-out
                                    :event/id (random-uuid)
                                    :user-id uid1
                                    :email-address "learner@example.org"})
        s4 (logic/account-state s3 {:event/type :user/deleted
                                    :event/id (random-uuid)
                                    :user-id uid1
                                    :email-address "learner@example.org"
                                    :provider-user-id "stytch-1"})
        s5 (logic/account-state s4 {:event/type :user/authenticated
                                    :event/id (random-uuid)
                                    :user-id uid2
                                    :email-address "learner@example.org"
                                    :provider-user-id "stytch-2"
                                    :auth-method :google-oauth
                                    :created true})]
    (doseq [s [s1 s2 s3 s4 s5]]
      (is (m/validate schemas/account s)))
    (is (= uid1 (:user-id s1) (:user-id s2)))
    (is (= 1 (:version s3)))
    (is (false? (:active s4)))
    (is (true? (:deleted s4)))
    (is (= 2 (:version s4)))
    (is (nil? (:provider-user-id s4)))
    (is (= uid2 (:user-id s5)))
    (is (true? (:active s5)))
    (is (false? (:deleted s5)))
    (is (= 0 (:version s5)))))

(deftest rolling-session-refresh-and-resend-cooldown
  (let [now 1700000000]
    (is (false? (logic/session-needs-refresh? {:exp (+ now logic/session-ttl-seconds)} now)))
    (is (false? (logic/session-needs-refresh? {:exp (+ now (- logic/session-ttl-seconds 3600))} now)))
    (is (true? (logic/session-needs-refresh? {:exp (+ now (- logic/session-ttl-seconds 86400))} now)))
    (is (= 60 (logic/resend-cooldown-remaining now now)))
    (is (= 15 (logic/resend-cooldown-remaining (- now 45) now)))
    (is (= 0 (logic/resend-cooldown-remaining (- now 60) now)))))

(deftest provider-neutral-oauth-start-and-invalid-email-rejection
  (let [captured (atom nil)
        stub (reify auth-protocol/AuthProvider
               (provider-kind [_] :stub)
               (send-email-otp! [_ _] (throw (ex-info "should not be called" {})))
               (authenticate-email-otp! [_ _] nil)
               (google-oauth-start-url [_ opts]
                 (reset! captured opts)
                 (str "https://stub.example/oauth?challenge=" (:code-challenge opts)))
               (authenticate-oauth! [_ _] nil)
               (delete-user! [_ _] {:deleted true}))
        ctx {:auth/secret "0123456789abcdef0123456789abcdef"
             :auth/origin "https://app.example.org"
             :auth/provider stub
             :tenant-id (random-uuid)}
        oauth (users/start-google-oauth ctx "/reference?q=by%C4%87")]
    (is (= "https://app.example.org/auth/oauth/google/callback" (:callback-url @captured)))
    (is (seq (:code-challenge @captured)))
    (let [decoded (users/verify-oauth-state-token ctx (:state-token oauth))]
      (is (= "/reference?q=by%C4%87" (:return-to decoded)))
      (is (= (:code-challenge @captured) (logic/pkce-challenge (:code-verifier decoded)))))
    (is (= :invalid-email (:error (users/start-email-otp! ctx "user@bad_domain.example" nil "/study"))))))

(deftest lexibench-auth-page-branding-and-metadata
  (let [pages [["sign-in" (users/sign-in-page {:return-to "/study"}) "Sign in — Lexibench"]
               ["verify-otp" (users/verify-otp-page {:email "learner@example.org" :return-to "/study"}) "Enter 6-digit code — Lexibench"]
               ["local-oauth" (users/local-google-oauth-page {:code-challenge "abc" :state "xyz"}) "Local Google Sign-In (Development Only) — Lexibench"]
               ["account" (users/account-page {:email "learner@example.org"}) "Account — Lexibench"]
               ["account-deleted" (users/account-deleted-page) "Account deleted — Lexibench"]]]
    (doseq [[label html expected-title] pages]
      (testing (str label " renders Lexibench wordmark, title, favicon, and Open Graph metadata")
        (is (str/includes? html (str "<title>" expected-title "</title>")) label)
        (is (not (str/includes? html "— Polish Study")) label)
        (is (str/includes? html "data-nav-link=\"brand\"") label)
        (is (str/includes? html ">Lexibench</span>") label)
        (is (str/includes? html "href=\"/assets/favicon.svg\"") label)
        (is (str/includes? html "href=\"/favicon.ico\"") label)
        (is (str/includes? html "property=\"og:site_name\" content=\"Lexibench\"") label)
        (is (str/includes? html "https://lexibench.com/assets/lexibench-og.png") label)))))

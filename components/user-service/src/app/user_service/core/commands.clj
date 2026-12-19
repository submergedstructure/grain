(ns app.user-service.core.commands
  (:require [ai.obney.grain.command-processor-v2.interface :as cp :refer [defcommand]]
            [ai.obney.grain.time.interface :as time]
            [clojure.string :as str]
            [app.auth-provider.interface :as auth-provider]
            [app.user-service.core.logic :as logic]
            [app.user-service.core.read-models :as reads]))

(defcommand :user authenticate
  {:authorized? (constantly false)
   :grain.event-model/reads #{:user/accounts}
   :grain.event-model/produces #{:user/authenticated}}
  "Authenticate a learner by verified email address, unifying active accounts or creating a fresh account."
  [{:keys [command] :as ctx}]
  (if-let [address (logic/normalize (:email-address command))]
    (let [existing (reads/account ctx address)
          provider-user-id (:provider-user-id command)
          auth-method (:auth-method command)]
      (cond
        (logic/deactivated-account? existing)
        {:cognitect.anomalies/category :cognitect.anomalies/forbidden
         :cognitect.anomalies/message "This account has been deactivated."}

        (logic/active-account? existing)
        (let [updated (cond-> existing
                        provider-user-id (assoc :provider-user-id provider-user-id))]
          (assoc (logic/transition existing :user/authenticated
                                   (cond-> {:user-id (:user-id existing)
                                            :email-address address
                                            :auth-method auth-method
                                            :created false}
                                     provider-user-id (assoc :provider-user-id provider-user-id)))
                 :command/result updated))

        :else
        (let [new-id (random-uuid)
              created-account (cond-> {:user-id new-id
                                       :email-address address
                                       :active true
                                       :deleted false
                                       :version 0}
                                provider-user-id (assoc :provider-user-id provider-user-id))]
          (assoc (logic/transition existing :user/authenticated
                                   (cond-> {:user-id new-id
                                            :email-address address
                                            :auth-method auth-method
                                            :created true}
                                     provider-user-id (assoc :provider-user-id provider-user-id)))
                 :command/result created-account))))
    {:cognitect.anomalies/category :cognitect.anomalies/incorrect
     :cognitect.anomalies/message "Enter a valid email address."}))

(defcommand :user deactivate
  {:authorized? (constantly false)
   :grain.event-model/reads #{:user/accounts}
   :grain.event-model/produces #{:user/deactivated}}
  "Disable an active account and revoke all active sessions."
  [{:keys [command] :as ctx}]
  (let [user (reads/account ctx (:email-address command))]
    (if (logic/active-account? user)
      (logic/transition user :user/deactivated (select-keys user [:user-id :email-address]))
      {})))

(defcommand :user logout
  {:authorized? (constantly false)
   :grain.event-model/reads #{:user/accounts}
   :grain.event-model/produces #{:user/logged-out}}
  "Invalidate all current sessions for the authenticated account."
  [{:keys [auth-claims] :as ctx}]
  (let [user (reads/account ctx (:email auth-claims))]
    (if (and (logic/active-account? user)
             (= (:user-id auth-claims) (:user-id user))
             (= (:token-version auth-claims) (:version user)))
      (logic/transition user :user/logged-out (select-keys user [:user-id :email-address]))
      {})))

(defcommand :user delete-account
  {:authorized? (constantly false)
   :grain.event-model/reads #{:user/accounts}
   :grain.event-model/produces #{:user/deleted}}
  "Permanently delete the authenticated learner's account and revoke all sessions."
  [{:keys [auth-claims] :as ctx}]
  (let [user (reads/account ctx (:email auth-claims))]
    (if (and (logic/active-account? user)
             (= (:user-id auth-claims) (:user-id user))
             (= (:token-version auth-claims) (:version user)))
      (assoc (logic/transition user :user/deleted
                               (cond-> (select-keys user [:user-id :email-address])
                                 (:provider-user-id user)
                                 (assoc :provider-user-id (:provider-user-id user))))
             :command/result {:deleted true :user-id (:user-id user)})
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Sign in to delete your account."})))

(defn invoke
  "Process a user-service command with generated command metadata."
  [ctx op payload]
  (cp/process-command
   (assoc ctx :command (assoc payload
                              :command/name op
                              :command/id (random-uuid)
                              :command/timestamp (time/now)))))

(defn authenticate!
  "Record a verified sign-in for email and return the command result."
  [ctx {:keys [email-address provider-user-id auth-method]}]
  (invoke ctx :user/authenticate
          (cond-> {:email-address email-address
                   :auth-method auth-method}
            provider-user-id (assoc :provider-user-id provider-user-id))))

(defn deactivate!
  "Operator action to deactivate an account by email address."
  [ctx email]
  (invoke ctx :user/deactivate {:email-address email}))

(defn logout!
  "Revoke all active sessions for the authenticated account in ctx."
  [ctx]
  (invoke ctx :user/logout {}))

(defn start-email-otp!
  "Validate email, enforce deactivation and resend throttling, send a 6-digit OTP via AuthProvider,
   and return a signed challenge cookie token."
  [ctx email existing-challenge-token return-to]
  (let [safe-target (logic/safe-return-to return-to)]
    (if-let [address (logic/normalize email)]
      (let [existing (reads/account ctx address)
            now-sec (logic/now ctx)
            prior (when (seq existing-challenge-token)
                    (logic/verify-otp-challenge-token ctx existing-challenge-token))
            remaining (when (and prior (= address (:email prior)))
                        (logic/resend-cooldown-remaining (:sent-at prior) now-sec))]
        (cond
          (logic/deactivated-account? existing)
          {:error :deactivated
           :email address
           :return-to safe-target
           :message "This account has been deactivated and cannot sign in."}

          (and remaining (pos? remaining))
          {:error :rate-limited
           :email address
           :return-to safe-target
           :retry-after remaining
           :message (str "Please wait " remaining " seconds before requesting another code.")}

          :else
          (try
            (let [{:keys [method-id dev-code]}
                  (auth-provider/send-email-otp!
                   (:auth/provider ctx)
                   {:email address
                    :expiration-minutes logic/otp-expiration-minutes})
                  challenge-token (logic/signed-otp-challenge-token
                                   ctx
                                   {:email address
                                    :method-id method-id
                                    :sent-at now-sec
                                    :return-to safe-target})]
              (cond-> {:ok true
                       :email address
                       :return-to safe-target
                       :challenge-token challenge-token}
                dev-code (assoc :dev-code dev-code)))
            (catch clojure.lang.ExceptionInfo ex
              (let [cat (:auth-provider/category (ex-data ex))]
                {:error (or cat :unavailable)
                 :email address
                 :return-to safe-target
                 :message (case cat
                            :rate-limited "Please wait before requesting another code."
                            :invalid "Enter a valid email address."
                            "Sign-in is temporarily unavailable. Please try again.")})))))
      {:error :invalid-email
       :return-to safe-target
       :message "Enter a valid email address."})))

(defn verify-email-otp!
  "Verify a 6-digit email OTP code against the signed challenge cookie and issue a 30-day session."
  [ctx challenge-token code]
  (if-let [challenge (logic/verify-otp-challenge-token ctx challenge-token)]
    (let [safe-target (logic/safe-return-to (:return-to challenge))
          email (:email challenge)]
      (if-not (logic/valid-otp-code? code)
        {:error :invalid-code
         :email email
         :return-to safe-target
         :message "Enter the 6-digit code from your email."}
        (try
          (if-let [verified (auth-provider/authenticate-email-otp!
                             (:auth/provider ctx)
                             {:method-id (:method-id challenge)
                              :code (str/trim code)})]
            (if-not (:email-verified? verified)
              {:error :invalid-code
               :email email
               :return-to safe-target
               :message "That code is invalid or expired. Check the 6-digit code or request a new one."}
              (let [res (authenticate! ctx {:email-address (:email verified)
                                            :provider-user-id (:provider-user-id verified)
                                            :auth-method :email-otp})]
                (cond
                  (= :cognitect.anomalies/forbidden (:cognitect.anomalies/category res))
                  {:error :deactivated
                   :email email
                   :return-to safe-target
                   :message "This account has been deactivated and cannot sign in."}

                  (:cognitect.anomalies/category res)
                  {:error :unavailable
                   :email email
                   :return-to safe-target
                   :message "Sign-in is temporarily unavailable. Please try again."}

                  :else
                  (let [account (:command/result res)]
                    {:ok true
                     :account account
                     :session-token (logic/signed-session-token ctx account)
                     :return-to safe-target}))))
            {:error :invalid-code
             :email email
             :return-to safe-target
             :message "That code is invalid or expired. Check the 6-digit code or request a new one."})
          (catch clojure.lang.ExceptionInfo ex
            (let [cat (:auth-provider/category (ex-data ex))]
              {:error (or cat :unavailable)
               :email email
               :return-to safe-target
               :message (if (= :rate-limited cat)
                          "Too many verification attempts. Request a new 6-digit code."
                          "Sign-in is temporarily unavailable. Please try again.")})))))
    {:error :expired
     :return-to logic/default-return-to
     :message "Your verification code has expired. Request a new code to sign in."}))

(defn complete-google-oauth!
  "Verify the Google OAuth callback token against the signed PKCE state cookie and issue a 30-day session."
  [ctx state-token callback-token]
  (if-let [oauth-state (when (and (seq state-token) (seq callback-token))
                         (logic/verify-oauth-state-token ctx state-token))]
    (let [safe-target (logic/safe-return-to (:return-to oauth-state))]
      (try
        (if-let [verified (auth-provider/authenticate-oauth!
                           (:auth/provider ctx)
                           {:token callback-token
                            :code-verifier (:code-verifier oauth-state)})]
          (if-not (:email-verified? verified)
            {:error :invalid-oauth
             :return-to safe-target
             :message "Google sign-in requires a verified email address."}
            (let [res (authenticate! ctx {:email-address (:email verified)
                                          :provider-user-id (:provider-user-id verified)
                                          :auth-method :google-oauth})]
              (cond
                (= :cognitect.anomalies/forbidden (:cognitect.anomalies/category res))
                {:error :deactivated
                 :return-to safe-target
                 :message "This account has been deactivated and cannot sign in."}

                (:cognitect.anomalies/category res)
                {:error :unavailable
                 :return-to safe-target
                 :message "Sign-in is temporarily unavailable. Please try again."}

                :else
                (let [account (:command/result res)]
                  {:ok true
                   :account account
                   :session-token (logic/signed-session-token ctx account)
                   :return-to safe-target}))))
          {:error :invalid-oauth
           :return-to safe-target
           :message "Google sign-in could not be verified. Please try again."})
        (catch clojure.lang.ExceptionInfo _
          {:error :unavailable
           :return-to safe-target
           :message "Sign-in is temporarily unavailable. Please try again."})))
    {:error :invalid-oauth
     :return-to logic/default-return-to
     :message "Google sign-in could not be verified. Please try again."}))

(defn delete-account!
  "Synchronously delete the external provider identity first, then permanently delete the account."
  [ctx]
  (let [claims (:auth-claims ctx)
        user (when claims (reads/active-account ctx (:email claims)))]
    (if (and user
             (= (:user-id claims) (:user-id user))
             (= (:token-version claims) (:version user)))
      (let [provider-outcome
            (try
              (auth-provider/delete-user! (:auth/provider ctx) (:provider-user-id user))
              {:ok true}
              (catch clojure.lang.ExceptionInfo _
                {:error :unavailable
                 :message "Could not remove your sign-in identity right now. Your account was not deleted; please try again shortly."}))]
        (if (:error provider-outcome)
          provider-outcome
          (let [res (invoke ctx :user/delete-account {})]
            (if (:cognitect.anomalies/category res)
              {:error :unavailable
               :message "Could not complete account deletion right now. Please try again."}
              {:ok true :user-id (:user-id user)}))))
      {:error :forbidden
       :message "Sign in to delete your account."})))

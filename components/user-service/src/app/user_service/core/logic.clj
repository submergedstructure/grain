(ns app.user-service.core.logic
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [clojure.string :as str]
            [malli.core :as m]
            [app.auth-provider.interface :as auth-provider]
            [app.jwt.interface :as jwt]
            [app.user-service.core.events :as events]
            [app.user-service.interface.schemas])
  (:import java.nio.charset.StandardCharsets
           java.security.MessageDigest
           java.security.SecureRandom
           java.time.Instant
           java.util.Base64
           java.util.Locale
           java.util.UUID))

(def session-ttl-seconds (* 30 86400))
(def session-refresh-interval-seconds 86400)
(def otp-expiration-minutes 10)
(def otp-resend-cooldown-seconds 60)
(def oauth-state-ttl-seconds 600)
(def otp-challenge-ttl-seconds 600)
(def default-return-to "/study")

(defn now
  "Return the current Unix timestamp in seconds, honoring an optional :auth/now-sec override in ctx."
  ([] (.getEpochSecond (Instant/now)))
  ([ctx]
   (if-let [override (:auth/now-sec ctx)]
     (long override)
     (now))))

(defn normalize
  "Validate and canonicalize an email address to lowercase after stripping whitespace."
  [address]
  (when (m/validate :user/email-address address)
    (.toLowerCase (.strip ^String address) Locale/ROOT)))

(defn valid-otp-code?
  "Return true when code is a 6-digit numeric OTP string."
  [code]
  (boolean (and (string? code)
                (re-matches #"\d{6}" (str/trim code)))))

(defn safe-return-to
  "Validate a same-origin relative return path, rejecting external hosts, protocol-relative URLs,
   control characters, and /auth/ endpoints. Defaults to /study."
  [raw]
  (let [trimmed (when (string? raw) (str/trim raw))]
    (if (and (seq trimmed)
             (<= (count trimmed) 512)
             (str/starts-with? trimmed "/")
             (not (str/starts-with? trimmed "//"))
             (not (str/starts-with? trimmed "/\\"))
             (not (re-find #"[\r\n\u0000\\]" trimmed))
             (or (= trimmed "/auth/account")
                 (and (not= trimmed "/auth")
                      (not (str/starts-with? trimmed "/auth/"))
                      (not (str/starts-with? trimmed "/auth?")))))
      trimmed
      default-return-to)))

(defn random-urlsafe-token
  "Generate a cryptographically random base64url token of n-bytes entropy."
  [n-bytes]
  (let [buf (byte-array n-bytes)]
    (.nextBytes (SecureRandom.) buf)
    (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) buf)))

(defn pkce-challenge
  "Compute the RFC 7636 S256 PKCE code challenge for verifier."
  [verifier]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes ^String verifier StandardCharsets/UTF_8))]
    (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) digest)))

(defn account-state
  "Fold a user event into the keyed :user/accounts projection state."
  [state event]
  (assoc
   (case (:event/type event)
     :user/authenticated
     (if (or (:created event) (nil? state) (:deleted state))
       (cond-> {:user-id (:user-id event)
                :email-address (:email-address event)
                :active true
                :deleted false
                :version 0}
         (:provider-user-id event) (assoc :provider-user-id (:provider-user-id event)))
       (cond-> (assoc state :active true :deleted false)
         (:provider-user-id event) (assoc :provider-user-id (:provider-user-id event))))

     :user/deactivated
     (-> state
         (assoc :active false)
         (update :version (fnil inc 0)))

     :user/logged-out
     (-> state
         (update :version (fnil inc 0)))

     :user/deleted
     (-> state
         (assoc :active false :deleted true)
         (update :version (fnil inc 0))
         (dissoc :provider-user-id)))
   :revision (:event/id event)))

(defn transition
  "Build a CAS-guarded event append map keyed by canonical email address."
  [state type body]
  (let [{:keys [user-id email-address]} body
        address-tag [:email (UUID/nameUUIDFromBytes (.getBytes ^String email-address StandardCharsets/UTF_8))]]
    {:command-result/events [(es/->event {:type type :tags #{[:user user-id] address-tag} :body body})]
     :command-result/cas {:types events/types :tags #{address-tag} :reverse? true :limit 1
                          :predicate-fn (fn [history]
                                          (= (:revision state)
                                             (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}}))

(defn signed-session-token
  "Sign a 30-day rolling session JWT bound to tenant, account, and current session version."
  [ctx account]
  (let [issued-at (now ctx)
        expiry (+ issued-at session-ttl-seconds)]
    (jwt/sign (:auth/secret ctx) "session"
              {:tenant-id (str (:tenant-id ctx))
               :user-id (str (:user-id account))
               :email (:email-address account)
               :version (:version account)
               :iat issued-at}
              expiry)))

(defn session-needs-refresh?
  "Return true when a valid session JWT is older than the rolling refresh interval."
  [claims now-sec]
  (boolean
   (when-let [exp (:exp claims)]
     (<= (- exp now-sec) (- session-ttl-seconds session-refresh-interval-seconds)))))

(defn signed-oauth-state-token
  "Sign a short-lived HttpOnly cookie token binding PKCE code-verifier, state, and return-to."
  [ctx {:keys [code-verifier state return-to]}]
  (let [issued-at (now ctx)]
    (jwt/sign (:auth/secret ctx) "oauth-state"
              {:tenant-id (str (:tenant-id ctx))
               :code-verifier code-verifier
               :state state
               :return-to (safe-return-to return-to)}
              (+ issued-at oauth-state-ttl-seconds))))

(defn verify-oauth-state-token
  "Verify and decode a signed OAuth state cookie token."
  [ctx token]
  (jwt/claims (:auth/secret ctx) "oauth-state" (:tenant-id ctx) token))

(defn signed-otp-challenge-token
  "Sign a short-lived HttpOnly cookie token binding the active email OTP method-id, email, resend clock, and return-to."
  [ctx {:keys [email method-id sent-at return-to]}]
  (let [issued-at (or sent-at (now ctx))]
    (jwt/sign (:auth/secret ctx) "otp-challenge"
              {:tenant-id (str (:tenant-id ctx))
               :email email
               :method-id method-id
               :sent-at issued-at
               :return-to (safe-return-to return-to)}
              (+ issued-at otp-challenge-ttl-seconds))))

(defn verify-otp-challenge-token
  "Verify and decode a signed email OTP challenge cookie token."
  [ctx token]
  (jwt/claims (:auth/secret ctx) "otp-challenge" (:tenant-id ctx) token))

(defn resend-cooldown-remaining
  "Return the number of seconds remaining before another OTP may be sent for the same email."
  [sent-at now-sec]
  (max 0 (- otp-resend-cooldown-seconds (- now-sec (or sent-at 0)))))

(defn start-google-oauth
  "Generate PKCE/state material and build the Google OAuth start redirect URL and signed state cookie."
  [ctx return-to]
  (let [verifier (random-urlsafe-token 32)
        challenge (pkce-challenge verifier)
        state (random-urlsafe-token 16)
        callback-url (str (:auth/origin ctx) "/auth/oauth/google/callback")
        redirect-url (auth-provider/google-oauth-start-url
                      (:auth/provider ctx)
                      {:callback-url callback-url
                       :code-challenge challenge
                       :state state})
        state-token (signed-oauth-state-token
                     ctx
                     {:code-verifier verifier
                      :state state
                      :return-to (safe-return-to return-to)})]
    {:redirect-url redirect-url
     :state-token state-token
     :code-challenge challenge
     :state state}))

(defn deactivated-account?
  "Return true when an account record represents an operator-deactivated (non-deleted) account."
  [account]
  (boolean (and account (not (:deleted account)) (not (:active account)))))

(defn active-account?
  "Return true when an account record is active and not deleted."
  [account]
  (boolean (and account (:active account) (not (:deleted account)))))

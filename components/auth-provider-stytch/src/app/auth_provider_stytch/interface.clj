(ns app.auth-provider-stytch.interface
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [app.auth-provider.interface.protocol :as protocol])
  (:import [java.net URI URLEncoder]
           [java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers]
           [java.nio.charset StandardCharsets]
           [java.time Duration]
           [java.util Base64]))

(defn- url-encode [value]
  (URLEncoder/encode (str value) StandardCharsets/UTF_8))

(defn- basic-auth-header [project-id secret]
  (let [raw (str project-id ":" secret)
        encoded (.encodeToString (Base64/getEncoder) (.getBytes raw StandardCharsets/UTF_8))]
    (str "Basic " encoded)))

(defn- parse-json-body [body]
  (when (and (string? body) (not (str/blank? body)))
    (try
      (json/read-str body :key-fn keyword)
      (catch Exception _ nil))))

(defn- request-json! [client base-url auth-header method path payload]
  (try
    (let [endpoint (URI/create (str base-url path))
          builder (-> (HttpRequest/newBuilder endpoint)
                      (.timeout (Duration/ofSeconds 10))
                      (.header "Authorization" auth-header)
                      (.header "Accept" "application/json"))]
      (case method
        :post (-> builder
                  (.header "Content-Type" "application/json")
                  (.POST (HttpRequest$BodyPublishers/ofString (json/write-str payload))))
        :delete (.DELETE builder))
      (let [response (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))
            status (.statusCode response)
            body (parse-json-body (.body response))]
        {:status status :body body}))
    (catch Exception cause
      (throw (ex-info "Stytch authentication request failed"
                      {:auth-provider/category :unavailable}
                      cause)))))

(defn- verified-email-from-user [user preferred-method-id]
  (let [emails (or (:emails user) [])
        preferred (when (seq preferred-method-id)
                    (some (fn [entry]
                            (when (and (= preferred-method-id (:email_id entry))
                                       (true? (:verified entry))
                                       (string? (:email entry))
                                       (not (str/blank? (:email entry))))
                              (:email entry)))
                          emails))
        any-verified (some (fn [entry]
                             (when (and (true? (:verified entry))
                                        (string? (:email entry))
                                        (not (str/blank? (:email entry))))
                               (:email entry)))
                           emails)]
    (or preferred any-verified)))

(defn- auth-result-from-body [body preferred-method-id]
  (let [provider-user-id (or (:user_id body) (get-in body [:user :user_id]))
        email (verified-email-from-user (:user body) preferred-method-id)]
    (when (and (string? provider-user-id) (not (str/blank? provider-user-id))
               (string? email) (not (str/blank? email)))
      {:email email
       :email-verified? true
       :provider-user-id provider-user-id})))

(defn provider
  "Build a Stytch Consumer Auth provider supporting Google OAuth, Email 6-digit OTP, and user deletion."
  [{:keys [project-id secret public-token base-url]}]
  (let [clean-base (str/replace (or base-url "https://api.stytch.com") #"/$" "")
        _ (when-not (and (string? project-id) (not (str/blank? project-id))
                         (string? secret) (not (str/blank? secret))
                         (string? public-token) (not (str/blank? public-token))
                         (string? clean-base) (not (str/blank? clean-base)))
            (throw (ex-info "Configure Stytch project-id, secret, public-token, and base-url" {})))
        auth-header (basic-auth-header project-id secret)
        client (-> (HttpClient/newBuilder)
                   (.connectTimeout (Duration/ofSeconds 5))
                   .build)]
    (reify protocol/AuthProvider
      (provider-kind [_] :stytch)

      (send-email-otp! [_ {:keys [email expiration-minutes]}]
        (let [exp (max 1 (min 10 (int (or expiration-minutes 10))))
              {:keys [status body]} (request-json! client clean-base auth-header
                                                   :post "/v1/otps/email/login_or_create"
                                                   {:email email :expiration_minutes exp})]
          (cond
            (<= 200 status 299)
            (let [method-id (:email_id body)
                  provider-user-id (:user_id body)]
              (when-not (and (string? method-id) (not (str/blank? method-id)))
                (throw (ex-info "Stytch OTP response did not include an email_id"
                                {:auth-provider/category :unavailable})))
              (cond-> {:method-id method-id}
                (and (string? provider-user-id) (not (str/blank? provider-user-id)))
                (assoc :provider-user-id provider-user-id)))

            (= 429 status)
            (throw (ex-info "Please wait before requesting another code."
                            {:auth-provider/category :rate-limited :status status}))

            (<= 400 status 499)
            (throw (ex-info (or (:error_message body) "Could not send a verification code to that address.")
                            {:auth-provider/category :invalid :status status}))

            :else
            (throw (ex-info "Stytch OTP delivery is temporarily unavailable."
                            {:auth-provider/category :unavailable :status status})))))

      (authenticate-email-otp! [_ {:keys [method-id code]}]
        (let [{:keys [status body]} (request-json! client clean-base auth-header
                                                   :post "/v1/otps/authenticate"
                                                   {:method_id method-id :code code})]
          (cond
            (<= 200 status 299)
            (auth-result-from-body body method-id)

            (contains? #{400 401 404} status)
            nil

            (= 429 status)
            (throw (ex-info "Too many verification attempts. Please request a new code."
                            {:auth-provider/category :rate-limited :status status}))

            :else
            (throw (ex-info "Stytch OTP verification is temporarily unavailable."
                            {:auth-provider/category :unavailable :status status})))))

      (google-oauth-start-url [_ {:keys [callback-url code-challenge]}]
        (str clean-base "/v1/public/oauth/google/start"
             "?public_token=" (url-encode public-token)
             "&login_redirect_url=" (url-encode callback-url)
             "&signup_redirect_url=" (url-encode callback-url)
             (when (seq code-challenge)
               (str "&pkce_code_challenge=" (url-encode code-challenge)))))

      (authenticate-oauth! [_ {:keys [token code-verifier]}]
        (let [payload (cond-> {:token token}
                        (seq code-verifier) (assoc :code_verifier code-verifier))
              {:keys [status body]} (request-json! client clean-base auth-header
                                                   :post "/v1/oauth/authenticate"
                                                   payload)]
          (cond
            (<= 200 status 299)
            (auth-result-from-body body nil)

            (contains? #{400 401 404} status)
            nil

            :else
            (throw (ex-info "Stytch Google OAuth authentication is temporarily unavailable."
                            {:auth-provider/category :unavailable :status status})))))

      (delete-user! [_ provider-user-id]
        (if (or (nil? provider-user-id) (str/blank? (str provider-user-id)))
          {:deleted true}
          (let [{:keys [status]} (request-json! client clean-base auth-header
                                                :delete (str "/v1/users/" (url-encode provider-user-id))
                                                nil)]
            (cond
              (or (<= 200 status 299) (= 404 status))
              {:deleted true}

              :else
              (throw (ex-info "Stytch user deletion is temporarily unavailable."
                              {:auth-provider/category :unavailable :status status})))))))))

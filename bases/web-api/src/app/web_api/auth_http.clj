(ns app.web-api.auth-http
  (:require [clojure.string :as str]
            [io.pedestal.http.body-params :as body]
            [io.pedestal.http.ring-middlewares :as middleware]
            [app.auth-provider.interface :as auth-provider]
            [app.auth-provider-local.interface :as local-auth]
            [app.user-service.interface :as users])
  (:import [java.net URLEncoder]
           [java.nio.charset StandardCharsets]))

(def ^:private session-cookie-name "auth-token")
(def ^:private otp-cookie-name "auth-otp")
(def ^:private oauth-cookie-name "auth-oauth")

(defn- url-encode [value]
  (URLEncoder/encode (str value) StandardCharsets/UTF_8))

(defn- page [status html]
  {:status status
   :headers {"Content-Type" "text/html; charset=utf-8"
             "Cache-Control" "no-store"
             "Referrer-Policy" "no-referrer"}
   :body html})

(defn- redirect [location]
  {:status 303
   :headers {"Location" location
             "Cache-Control" "no-store"
             "Referrer-Policy" "no-referrer"}
   :body ""})

(defn- cookie [ctx value ttl]
  {:value value
   :path "/"
   :same-site :lax
   :http-only true
   :secure (:auth/secure-cookie? ctx)
   :max-age ttl})

(defn- form-value [form-params key-name]
  (or (get form-params (keyword key-name))
      (get form-params key-name)
      ""))

(defn- query-value [query-params key-name]
  (or (get query-params (keyword key-name))
      (get query-params key-name)))

(defn- cookie-value [request cookie-name]
  (get-in request [:cookies cookie-name :value]))

(defn- local-dev-provider? [ctx]
  (and (:auth/dev? ctx)
       (= :local (auth-provider/provider-kind (:auth/provider ctx)))))

(defn- local-oauth-routes [ctx]
  (if (local-dev-provider? ctx)
    #{["/auth/oauth/google/local" :get
       (fn [request]
         (let [oauth-state (users/verify-oauth-state-token ctx (cookie-value request oauth-cookie-name))]
           (if oauth-state
             (page 200 (users/local-google-oauth-page
                        {:code-challenge (query-value (:query-params request) "code_challenge")
                         :state (query-value (:query-params request) "state")}))
             (page 400 (users/sign-in-page
                        {:return-to "/study"
                         :error "Google sign-in session expired. Please try again."})))))
       :route-name ::local-google-oauth-page]
      ["/auth/oauth/google/local" :post
       [(body/body-params)
        (fn [{:keys [form-params] :as request}]
          (let [oauth-state (users/verify-oauth-state-token ctx (cookie-value request oauth-cookie-name))
                email (str/trim (str (form-value form-params "email-address")))
                code-challenge (form-value form-params "code-challenge")
                state (form-value form-params "state")]
            (cond
              (nil? oauth-state)
              (page 400 (users/sign-in-page
                         {:return-to "/study"
                          :error "Google sign-in session expired. Please try again."}))

              (or (str/blank? email) (not (str/includes? email "@")))
              (page 400 (users/local-google-oauth-page
                         {:code-challenge code-challenge
                          :state state
                          :error "Enter a valid email address."}))

              :else
              (let [token (local-auth/issue-local-oauth-token!
                           (:auth/provider ctx)
                           {:email email :code-challenge code-challenge})]
                (redirect (str "/auth/oauth/google/callback?token=" (url-encode token)
                               "&stytch_token_type=oauth"))))))]
       :route-name ::local-google-oauth-submit]}
    #{}))

(defn routes
  "Return Pedestal routes for Google OAuth, Email 6-digit OTP, account management, account deletion, and sign-out."
  [ctx]
  (into
   #{["/" :get (fn [_] (redirect "/study")) :route-name ::home]

     ["/auth/sign-in" :get
      (fn [request]
        (let [return-to (users/safe-return-to (query-value (:query-params request) "return-to"))]
          (if (:auth-claims request)
            (redirect return-to)
            (page 200 (users/sign-in-page {:return-to return-to})))))
      :route-name ::sign-in]

     ["/auth/otp/send" :post
      [(body/body-params)
       (fn [{:keys [form-params] :as request}]
         (let [email (form-value form-params "email-address")
               return-to (form-value form-params "return-to")
               existing-challenge (cookie-value request otp-cookie-name)
               result (users/start-email-otp! ctx email existing-challenge return-to)]
           (if (:ok result)
             (-> (page 200 (users/verify-otp-page
                            {:email (:email result)
                             :return-to (:return-to result)
                             :dev-code (:dev-code result)}))
                 (assoc-in [:cookies otp-cookie-name]
                           (cookie ctx (:challenge-token result) users/otp-challenge-ttl-seconds)))
             (case (:error result)
               :rate-limited
               (page 429 (users/verify-otp-page
                          {:email (:email result)
                           :return-to (:return-to result)
                           :error (:message result)}))

               :deactivated
               (page 403 (users/sign-in-page
                          {:email (:email result)
                           :return-to (:return-to result)
                           :error (:message result)}))

               :invalid-email
               (page 400 (users/sign-in-page
                          {:email email
                           :return-to (:return-to result)
                           :error (:message result)}))

               :invalid
               (page 400 (users/sign-in-page
                          {:email (:email result)
                           :return-to (:return-to result)
                           :error (:message result)}))

               (page 503 (users/sign-in-page
                          {:email (:email result)
                           :return-to (:return-to result)
                           :error (:message result)}))))))]
      :route-name ::otp-send]

     ["/auth/otp/verify" :get
      (fn [request]
        (if-let [challenge (users/verify-otp-challenge-token ctx (cookie-value request otp-cookie-name))]
          (page 200 (users/verify-otp-page
                     {:email (:email challenge)
                      :return-to (users/safe-return-to (:return-to challenge))}))
          (redirect "/auth/sign-in")))
      :route-name ::otp-verify-page]

     ["/auth/otp/verify" :post
      [(body/body-params)
       (fn [{:keys [form-params] :as request}]
         (let [code (form-value form-params "code")
               challenge-token (cookie-value request otp-cookie-name)
               result (users/verify-email-otp! ctx challenge-token code)]
           (if (:ok result)
             (-> (redirect (:return-to result))
                 (assoc-in [:cookies session-cookie-name]
                           (cookie ctx (:session-token result) users/session-ttl-seconds))
                 (assoc-in [:cookies otp-cookie-name] (cookie ctx "" 0)))
             (case (:error result)
               :invalid-code
               (page 400 (users/verify-otp-page
                          {:email (:email result)
                           :return-to (:return-to result)
                           :error (:message result)}))

               :rate-limited
               (page 429 (users/verify-otp-page
                          {:email (:email result)
                           :return-to (:return-to result)
                           :error (:message result)}))

               :deactivated
               (-> (page 403 (users/sign-in-page
                              {:email (:email result)
                               :return-to (:return-to result)
                               :error (:message result)}))
                   (assoc-in [:cookies otp-cookie-name] (cookie ctx "" 0)))

               :unavailable
               (page 503 (users/verify-otp-page
                          {:email (:email result)
                           :return-to (:return-to result)
                           :error (:message result)}))

               (-> (page 400 (users/sign-in-page
                              {:return-to (:return-to result)
                               :error (:message result)}))
                   (assoc-in [:cookies otp-cookie-name] (cookie ctx "" 0)))))))]
      :route-name ::otp-verify]

     ["/auth/oauth/google/start" :post
      [(body/body-params)
       (fn [{:keys [form-params]}]
         (let [return-to (form-value form-params "return-to")
               {:keys [redirect-url state-token]} (users/start-google-oauth ctx return-to)]
           (-> (redirect redirect-url)
               (assoc-in [:cookies oauth-cookie-name]
                         (cookie ctx state-token users/oauth-state-ttl-seconds)))))]
      :route-name ::google-oauth-start]

     ["/auth/oauth/google/callback" :get
      (fn [request]
        (let [state-token (cookie-value request oauth-cookie-name)
              callback-token (query-value (:query-params request) "token")
              result (users/complete-google-oauth! ctx state-token callback-token)]
          (if (:ok result)
            (-> (redirect (:return-to result))
                (assoc-in [:cookies session-cookie-name]
                          (cookie ctx (:session-token result) users/session-ttl-seconds))
                (assoc-in [:cookies oauth-cookie-name] (cookie ctx "" 0)))
            (let [status (case (:error result)
                           :deactivated 403
                           :unavailable 503
                           400)]
              (-> (page status (users/sign-in-page
                                {:return-to (:return-to result)
                                 :error (:message result)}))
                  (assoc-in [:cookies oauth-cookie-name] (cookie ctx "" 0)))))))
      :route-name ::google-oauth-callback]

     ["/auth/account" :get
      (fn [{:keys [auth-claims]}]
        (if auth-claims
          (page 200 (users/account-page {:email (:email auth-claims)
                                         :ui-asset-root (:ui/asset-root ctx)}))
          (redirect "/auth/sign-in?return-to=%2Fauth%2Faccount")))
      :route-name ::account]

     ["/auth/account/delete" :post
      [(body/body-params)
       (fn [{:keys [auth-claims form-params]}]
         (cond
           (nil? auth-claims)
           (redirect "/auth/sign-in")

           (not= "DELETE" (form-value form-params "confirm-delete"))
           (page 400 (users/account-page
                      {:email (:email auth-claims)
                       :ui-asset-root (:ui/asset-root ctx)
                       :error "Please confirm account deletion inside the confirmation dialog."}))

           :else
           (let [result (users/delete-account! (assoc ctx :auth-claims auth-claims))]
             (if (:ok result)
               (-> (redirect "/auth/account-deleted")
                   (assoc-in [:cookies session-cookie-name] (cookie ctx "" 0))
                   (assoc-in [:cookies otp-cookie-name] (cookie ctx "" 0))
                   (assoc-in [:cookies oauth-cookie-name] (cookie ctx "" 0)))
               (let [status (if (= :forbidden (:error result)) 403 503)]
                 (page status (users/account-page
                               {:email (:email auth-claims)
                                :ui-asset-root (:ui/asset-root ctx)
                                :error (:message result)})))))))]
      :route-name ::account-delete]

     ["/auth/account-deleted" :get
      (fn [_] (page 200 (users/account-deleted-page)))
      :route-name ::account-deleted]

     ["/auth/logout" :post
      (fn [{:keys [auth-claims]}]
        (let [result (when auth-claims (users/logout! (assoc ctx :auth-claims auth-claims)))]
          (if (:cognitect.anomalies/category result)
            (page 503 "Sign-out could not be completed. Please try again.")
            (assoc-in (redirect "/auth/sign-in")
                      [:cookies session-cookie-name]
                      (cookie ctx "" 0)))))
      :route-name ::logout]}
   (local-oauth-routes ctx)))

(defn with-session
  "Attach authenticated learner claims to every route and refresh rolling 30-day session cookies on activity."
  [ctx routes]
  (let [session {:name ::session
                 :enter (fn [request-context]
                          (if-let [claims (users/session ctx (get-in request-context [:request :cookies session-cookie-name :value]))]
                            (let [refresh-token (:refresh-token claims)
                                  clean-claims (dissoc claims :refresh-token)]
                              (cond-> (-> request-context
                                          (assoc-in [:request :auth-claims] clean-claims)
                                          (assoc-in [:grain/additional-context :auth-claims] clean-claims))
                                refresh-token (assoc ::refresh-token refresh-token)))
                            request-context))
                 :leave (fn [request-context]
                          (if-let [refresh-token (::refresh-token request-context)]
                            (if (contains? (get-in request-context [:response :cookies]) session-cookie-name)
                              request-context
                              (assoc-in request-context
                                        [:response :cookies session-cookie-name]
                                        (cookie ctx refresh-token users/session-ttl-seconds)))
                            request-context))}]
    (into #{} (map (fn [route]
                     (update route 2
                             (fn [handlers]
                               (into [middleware/cookies session]
                                     (if (vector? handlers) handlers [handlers]))))))
          routes)))

(ns app.web-api.auth-http
  (:require [io.pedestal.http.body-params :as body]
            [io.pedestal.http.ring-middlewares :as middleware]
            [app.user-service.interface :as users]))

(defn- page [status html]
  {:status status :headers {"Content-Type" "text/html; charset=utf-8"
                            "Cache-Control" "no-store" "Referrer-Policy" "no-referrer"}
   :body html})

(defn- redirect [location]
  {:status 303 :headers {"Location" location "Cache-Control" "no-store"
                         "Referrer-Policy" "no-referrer"} :body ""})

(defn- cookie [ctx value ttl]
  {:value value :path "/" :same-site :lax :http-only true
   :secure (:auth/secure-cookie? ctx) :max-age ttl})

(defn routes [ctx]
  (let [sign-in (fn [_] (page 200 users/sign-in-page))]
    #{["/auth/sign-in" :get sign-in :route-name ::sign-in]
      ["/auth/magic-link" :get sign-in :route-name ::request-page]
      ["/auth/magic-link" :post
       [(body/body-params)
        (fn [{:keys [form-params]}]
          (if (:email/sender ctx)
            (let [email (or (:email-address form-params) (get form-params "email-address") "")
                  result (users/request-link! ctx email)]
              (if (contains? #{:cognitect.anomalies/fault :cognitect.anomalies/unavailable}
                             (:cognitect.anomalies/category result))
                (page 503 "Sign-in is temporarily unavailable.")
                (page 200 users/check-email-page)))
            (page 503 "Email delivery is unavailable.")))] :route-name ::request-link]
      ["/auth/verify" :get
       (fn [request]
         (if-let [session (users/redeem! ctx (get-in request [:query-params :jwt]))]
           (assoc-in (redirect "/") [:cookies "auth-token"] (cookie ctx session 86400))
           (page 400 users/invalid-link-page))) :route-name ::verify]
      ["/auth/logout" :post
       (fn [{:keys [auth-claims]}]
         (let [result (when auth-claims (users/logout! (assoc ctx :auth-claims auth-claims)))]
           (if (:cognitect.anomalies/category result)
             (page 503 "Sign-out could not be completed. Please try again.")
             (assoc-in (redirect "/auth/sign-in") [:cookies "auth-token"] (cookie ctx "" 0)))))
       :route-name ::logout]}))

(defn with-session [ctx routes]
  (let [session {:name ::session
                 :enter (fn [request-context]
                          (if-let [claims (users/session ctx (get-in request-context [:request :cookies "auth-token" :value]))]
                            (-> request-context
                                (assoc-in [:request :auth-claims] claims)
                                (assoc-in [:grain/additional-context :auth-claims] claims))
                            request-context))}]
    (into #{} (map (fn [route]
                     (update route 2
                             (fn [handlers]
                               (into [middleware/cookies session]
                                     (if (vector? handlers) handlers [handlers]))))))
          routes)))

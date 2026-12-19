(ns app.web-api.auth-config
  (:require [clojure.string :as str]
            [app.auth-provider.interface :as auth-provider]
            [app.auth-provider-local.interface :as local-auth]
            [app.auth-provider-stytch.interface :as stytch-auth])
  (:import [java.net URI]
           [java.security SecureRandom]
           [java.util Base64]))

(defn- dev-secret []
  (let [key (byte-array 32)]
    (.nextBytes (SecureRandom.) key)
    (.encodeToString (Base64/getEncoder) key)))

(defn- valid-origin? [^URI origin dev?]
  (and (.getHost origin)
       (nil? (.getUserInfo origin))
       (nil? (.getQuery origin))
       (nil? (.getFragment origin))
       (contains? #{"" "/"} (.getPath origin))
       (or (= "https" (.getScheme origin))
           (and dev?
                (= "http" (.getScheme origin))
                (contains? #{"127.0.0.1" "localhost" "[::1]"} (.getHost origin))))))

(defn- configured-provider [config dev?]
  (let [raw (:auth/provider config)]
    (cond
      (auth-provider/provider? raw)
      (do
        (when (and (not dev?) (= :local (auth-provider/provider-kind raw)))
          (throw (ex-info "Local authentication provider is forbidden outside the dev environment" {})))
        raw)

      (or (nil? raw) (keyword? raw) (string? raw))
      (let [provider-key (keyword (or raw (if dev? :local :stytch)))]
        (case provider-key
          :local
          (if dev?
            (local-auth/provider)
            (throw (ex-info "Local authentication provider is forbidden outside the dev environment" {})))

          :stytch
          (let [base-url (or (:stytch/base-url config) "https://api.stytch.com")
                base-uri (URI. base-url)]
            (when-not (valid-origin? base-uri dev?)
              (throw (ex-info "Configure stytch/base-url as a valid HTTPS origin (HTTP loopback is supported in dev)" {})))
            (stytch-auth/provider {:project-id (:stytch/project-id config)
                                   :secret (:stytch/secret config)
                                   :public-token (:stytch/public-token config)
                                   :base-url (str/replace (str base-uri) #"/$" "")}))

          (throw (ex-info "Unknown authentication provider" {:provider provider-key}))))

      :else
      (throw (ex-info "Configured auth/provider must implement AuthProvider or name :stytch or :local" {})))))

(defn settings
  "Validate authentication configuration and assemble the selected AuthProvider adapter."
  [config]
  (let [dev? (= "dev" (name (:env config)))
        origin (URI. (str (:auth/public-origin config)))
        secret (or (:auth/signing-secret config) (when dev? (dev-secret)))
        provider (configured-provider config dev?)]
    (when-not (valid-origin? origin dev?)
      (throw (ex-info "Configure auth/public-origin as the application's HTTPS origin (HTTP loopback is supported in dev)" {})))
    (when-not (and (string? secret) (>= (count secret) 32))
      (throw (ex-info "Configure auth/signing-secret with at least 32 random characters" {})))
    {:auth/secret secret
     :auth/origin (str/replace (str origin) #"/$" "")
     :auth/secure-cookie? (= "https" (.getScheme origin))
     :auth/dev? dev?
     :auth/provider provider
     :ui/asset-root (or (:ui/asset-root config) "/assets")}))

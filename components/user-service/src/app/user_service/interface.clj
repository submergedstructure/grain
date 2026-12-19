(ns app.user-service.interface
  (:require [app.user-service.core.commands :as commands]
            [app.user-service.core.event-model]
            [app.user-service.core.logic :as logic]
            [app.user-service.core.read-models :as reads]
            [app.user-service.views :as views]))

(def session-ttl-seconds logic/session-ttl-seconds)
(def oauth-state-ttl-seconds logic/oauth-state-ttl-seconds)
(def otp-challenge-ttl-seconds logic/otp-challenge-ttl-seconds)
(def safe-return-to logic/safe-return-to)
(def start-google-oauth logic/start-google-oauth)
(def verify-oauth-state-token logic/verify-oauth-state-token)
(def verify-otp-challenge-token logic/verify-otp-challenge-token)

(def authenticate! commands/authenticate!)
(def deactivate! commands/deactivate!)
(def logout! commands/logout!)
(def start-email-otp! commands/start-email-otp!)
(def verify-email-otp! commands/verify-email-otp!)
(def complete-google-oauth! commands/complete-google-oauth!)
(def delete-account! commands/delete-account!)

(defn account [ctx email] (reads/account ctx email))
(defn session [ctx token] (reads/session ctx token))

(def sign-in-page views/sign-in-page)
(def verify-otp-page views/verify-otp-page)
(def local-google-oauth-page views/local-google-oauth-page)
(def account-page views/account-page)
(def account-deleted-page views/account-deleted-page)

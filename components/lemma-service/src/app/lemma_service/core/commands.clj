(ns app.lemma-service.core.commands
  (:require [ai.obney.grain.command-processor-v2.interface :as cp :refer [defcommand]]
            [ai.obney.grain.time.interface :as time]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [app.lemma-service.core.logic :as logic]
            [app.lemma-service.core.read-models :as reads]))

(defcommand :lemma publish-profile
  {:authorized? (constantly false)
   :grain.event-model/reads #{:lemma/profiles}
   :grain.event-model/produces #{:lemma/profile-published}}
  "Publish or refresh a validated Polish Lemma Profile in the learner catalogue."
  [{:keys [command] :as ctx}]
  (let [payload (logic/clean-profile-payload command)
        self-links (logic/self-referential-connections payload)]
    (if (seq self-links)
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message "Cross-Lemma connections cannot reference the Lemma Profile itself."
       :lemma/self-connections self-links}
      (let [existing (reads/profile-record ctx (:slug payload))]
        (assoc (logic/transition existing :lemma/profile-published payload)
               :command/result {:slug (:slug payload) :lemma (:lemma payload)})))))

(defcommand :lemma retire-profile
  {:authorized? (constantly false)
   :grain.event-model/reads #{:lemma/profiles}
   :grain.event-model/produces #{:lemma/profile-retired}}
  "Retire an active Lemma Profile from the learner catalogue while preserving history."
  [{:keys [command] :as ctx}]
  (let [existing (reads/profile-record ctx (:slug command))]
    (if (:active existing)
      (assoc (logic/transition existing :lemma/profile-retired {:slug (:slug command)})
             :command/result {:slug (:slug command) :retired true})
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "Active Lemma Profile not found."})))

(defn invoke
  "Dispatch a lemma command directly through Grain's command processor."
  [ctx op payload]
  (cp/process-command
   (assoc ctx :command (assoc payload
                              :command/name op
                              :command/id (random-uuid)
                              :command/timestamp (time/now)))))

(defn publish-profile!
  "Operator API: publish or refresh a single Lemma Profile."
  [ctx profile]
  (invoke ctx :lemma/publish-profile profile))

(defn retire-profile!
  "Operator API: retire an active Lemma Profile by slug."
  [ctx slug]
  (invoke ctx :lemma/retire-profile {:slug slug}))

(defn import-catalogue!
  "Operator API: validate and load a complete batch of Lemma Profiles, retiring removed slugs."
  [ctx entries]
  (let [linked (logic/link-catalogue-connections (logic/disambiguate-slugs entries))
        verdict (logic/validate-catalogue-entries linked)]
    (if-not (:valid? verdict)
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message "Catalogue validation failed."
       :lemma/validation-errors (:errors verdict)}
      (let [{:keys [publish retire]} (logic/catalogue-diff (reads/active-slugs ctx) linked)]
        (doseq [profile publish]
          (let [result (publish-profile! ctx profile)]
            (when (:cognitect.anomalies/category result)
              (throw (ex-info "Failed to publish Lemma Profile"
                              {:slug (:slug profile) :result result})))))
        (doseq [slug retire]
          (let [result (retire-profile! ctx slug)]
            (when (:cognitect.anomalies/category result)
              (throw (ex-info "Failed to retire Lemma Profile"
                              {:slug slug :result result})))))
        {:published (count publish)
         :retired (count retire)
         :total (count publish)}))))

(defn load-edn-catalogue!
  "Operator API: read an EDN catalogue from a file path or classpath resource and import it."
  [ctx path-or-resource]
  (let [source (or (when (.exists (io/file path-or-resource)) (io/file path-or-resource))
                   (io/resource path-or-resource))]
    (if source
      (import-catalogue! ctx (edn/read-string (slurp source)))
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message (str "Catalogue EDN not found: " path-or-resource)})))

(def live-catalogue-resource
  "Classpath resource for the verified top-1,000 Polish Lemma catalogue."
  "lemma-service/top_1000_catalogue.edn")

(def representative-catalogue-resource
  "Classpath resource for the compact 26-lemma test fixture catalogue."
  "lemma-service/representative_catalogue.edn")

(defn load-live-catalogue!
  "Operator API: load or refresh the full verified top-1,000 Polish Lemma catalogue."
  [ctx]
  (load-edn-catalogue! ctx live-catalogue-resource))

(defn load-representative-catalogue!
  "Operator API: load the compact 26-lemma representative fixture catalogue."
  [ctx]
  (load-edn-catalogue! ctx representative-catalogue-resource))

(defn ensure-seed-catalogue!
  "Populate the live top-1,000 Polish Lemma catalogue when the tenant has no active Lemma Profiles."
  ([ctx]
   (ensure-seed-catalogue! ctx live-catalogue-resource))
  ([ctx path-or-resource]
   (if (empty? (reads/active-slugs ctx))
     (load-edn-catalogue! ctx path-or-resource)
     {:published 0 :retired 0 :total (count (reads/active-slugs ctx))})))

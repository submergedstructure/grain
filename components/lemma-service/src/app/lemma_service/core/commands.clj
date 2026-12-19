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
        self-links (logic/self-referential-connections payload)
        inflection-errors (logic/inflection-validation-errors payload)
        example-errors (logic/example-sentence-validation-errors payload)]
    (cond
      (seq self-links)
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message "Cross-Lemma connections cannot reference the Lemma Profile itself."
       :lemma/self-connections self-links}

      (seq inflection-errors)
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message "Lemma Profile inflection metadata is invalid."
       :lemma/inflection-errors inflection-errors}

      (seq example-errors)
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message "Lemma Profile Example Sentences are invalid."
       :lemma/example-errors example-errors}

      :else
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

(defcommand :lemma review-study-card
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing}
   :grain.event-model/produces #{:lemma/study-card-reviewed :lemma/study-caught-up-reached}}
  "Record a four-grade FSRS-6 review for a catalogue-backed Polish Lemma Study Card."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])
        slug (:slug command)
        rating (:rating command)
        direction (or (:direction command) logic/default-study-direction)]
    (cond
      (nil? user-id)
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to review Study Cards."}

      (not (reads/profile-active? ctx slug))
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "Active Lemma Profile not found."}

      (reads/known-lemma? ctx user-id slug)
      {:cognitect.anomalies/category :cognitect.anomalies/conflict
       :cognitect.anomalies/message "Cannot review a Known Lemma; restore it to the Study Queue first."}

      :else
      (let [now (logic/now-ms ctx)
            snap (reads/study-command-snapshot ctx user-id now false)
            existing (get (:schedules-by-key snap) [slug direction])
            review-ahead? (boolean (and existing
                                        (not= :new (:state existing))
                                        (> (:due-ms existing) now)))
            params (logic/effective-study-params (:settings snap))]
        (try
          (let [scheduled (logic/schedule-review existing rating now params)
                body (assoc scheduled
                            :user-id user-id
                            :slug slug
                            :direction direction
                            :rating rating
                            :reviewed-at-ms now
                            :review-ahead review-ahead?)
                updated-sched (assoc body
                                     :first-reviewed-ms (or (:first-reviewed-ms existing) now))
                updated-pacing (logic/study-pacing-state (:pacing snap)
                                                         (assoc body :event/type :lemma/study-card-reviewed :event/id (random-uuid)))
                post-snap (assoc snap
                                 :schedules-by-key (assoc (:schedules-by-key snap) [slug direction] updated-sched)
                                 :pacing updated-pacing)
                caught-up-ev (logic/maybe-caught-up-event user-id post-snap now nil)]
            (logic/study-schedule-transition
             existing
             body
             (when caught-up-ev [caught-up-ev])))
          (catch clojure.lang.ExceptionInfo ex
            {:cognitect.anomalies/category :cognitect.anomalies/incorrect
             :cognitect.anomalies/message (ex-message ex)}))))))

(defcommand :lemma set-known-lemma
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing}
   :grain.event-model/produces #{:lemma/known-lemma-updated :lemma/study-caught-up-reached}}
  "Mark or restore a Polish Lemma as a Known Lemma for the signed-in account."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])
        slug (:slug command)
        known (boolean (:known command))
        source (:source command)
        direction (:direction command)]
    (cond
      (nil? user-id)
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to update Known Lemmas."}

      (not (reads/profile-active? ctx slug))
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "Active Lemma Profile not found."}

      :else
      (let [now (logic/now-ms ctx)
            existing (reads/known-lemma-record ctx user-id slug)
            body (cond-> {:user-id user-id
                          :slug slug
                          :known known
                          :updated-at-ms now}
                   source (assoc :source source)
                   direction (assoc :direction direction))
            caught-up-ev (when (and known (= :study source))
                           (let [snap (reads/study-command-snapshot ctx user-id now false)
                                 post-snap (update snap :known-slugs conj slug)]
                             (logic/maybe-caught-up-event user-id post-snap now nil)))]
        (logic/known-lemma-transition
         existing
         body
         (when caught-up-ev [caught-up-ev]))))))

(defcommand :lemma set-personal-note
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/personal-notes}
   :grain.event-model/produces #{:lemma/personal-note-updated}}
  "Create, edit, or clear a private per-Lemma Personal Note for the signed-in account."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])
        slug (:slug command)
        normalized (logic/normalize-personal-note (:note command))]
    (cond
      (nil? user-id)
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to update Personal Notes."}

      (not (reads/profile-active? ctx slug))
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "Active Lemma Profile not found."}

      (:error normalized)
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message (:error normalized)}

      :else
      (let [existing (reads/personal-note-record ctx user-id slug)]
        (logic/personal-note-transition
         existing
         {:user-id user-id
          :slug slug
          :note (:note normalized)
          :updated-at-ms (logic/now-ms ctx)})))))

(defcommand :lemma update-study-settings
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
   :grain.event-model/produces #{:lemma/study-settings-updated :lemma/study-caught-up-reached}}
  "Update per-account learner settings and FSRS-6 scheduler parameters, recall direction, timezone, and daily new-card limit."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])]
    (if-not user-id
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to update Learner settings."}
      (let [now (logic/now-ms ctx)
            snap (reads/study-command-snapshot ctx user-id now true)
            existing (:settings snap)
            weights (logic/resolve-settings-weights command existing)
            recall-direction (logic/resolve-settings-recall-direction command existing)
            daily-new-limit (logic/resolve-settings-daily-new-limit command existing)
            expand-details? (logic/resolve-settings-expand-card-back-details command existing)
            tz-result (logic/resolve-settings-timezone command existing)
            validated (logic/validate-study-params
                       {:weights weights
                        :request-retention (:request-retention command)
                        :maximum-interval (:maximum-interval command)})]
        (cond
          (:error tz-result)
          {:cognitect.anomalies/category :cognitect.anomalies/incorrect
           :cognitect.anomalies/message (:error tz-result)}

          (:error validated)
          {:cognitect.anomalies/category :cognitect.anomalies/incorrect
           :cognitect.anomalies/message (:error validated)}

          :else
          (let [body (assoc (:params validated)
                            :user-id user-id
                            :recall-direction recall-direction
                            :timezone (:timezone tz-result)
                            :daily-new-limit daily-new-limit
                            :expand-card-back-details expand-details?
                            :updated-at-ms now)
                new-zone (logic/resolve-zone-id (:timezone tz-result))
                today-entries (logic/today-raw-stream-entries (:stream-entries snap) now new-zone)
                studied-today? (boolean (some #(contains? #{:review :known} (:kind %)) today-entries))
                already-caught-up? (= :caught-up (:kind (peek today-entries)))
                caught-up-ev (when (and studied-today? (not already-caught-up?))
                               (logic/maybe-caught-up-event user-id (assoc snap :settings body) now nil))]
            (logic/study-settings-transition
             existing
             body
             (when caught-up-ev [caught-up-ev])
             {:error ""
              :settingsSaveSeq (str (random-uuid))})))))))

(defcommand :lemma set-card-back-details-preference
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/study-settings}
   :grain.event-model/produces #{:lemma/study-settings-updated}}
  "Persist the signed-in learner's sticky inline card-back extra-details expanded/collapsed preference."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])]
    (if-not user-id
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to update card-back details preference."}
      (let [existing (reads/learner-study-settings ctx user-id)
            effective (logic/effective-study-settings existing)]
        (logic/study-settings-transition
         existing
         {:user-id user-id
          :request-retention (:request-retention effective)
          :maximum-interval (:maximum-interval effective)
          :weights (:weights effective)
          :recall-direction (:recall-direction effective)
          :timezone (:timezone effective)
          :daily-new-limit (:daily-new-limit effective)
          :expand-card-back-details (boolean (:expand-card-back-details command))
          :updated-at-ms (logic/now-ms ctx)})))))

(defcommand :lemma request-extra-new-cards
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
   :grain.event-model/produces #{:lemma/extra-new-cards-requested :lemma/study-caught-up-reached}}
  "Grant an explicit same-day batch of extra new Study Cards for the signed-in account."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])]
    (if-not user-id
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to study extra new cards."}
      (let [now (logic/now-ms ctx)
            snap (reads/study-command-snapshot ctx user-id now true)
            settings (:settings snap)
            tz-result (logic/resolve-settings-timezone command settings)]
        (if (:error tz-result)
          {:cognitect.anomalies/category :cognitect.anomalies/incorrect
           :cognitect.anomalies/message (:error tz-result)}
          (let [zone (logic/resolve-zone-id (:timezone tz-result))
                local-day (logic/local-day-key now zone)
                batch-size (long (or (:batch-size command) logic/extra-new-cards-batch-size))
                existing (reads/study-pacing-record ctx user-id)
                today-entries (logic/today-raw-stream-entries (:stream-entries snap) now zone)
                already-caught-up? (= :caught-up (:kind (peek today-entries)))
                leading-cu (when-not already-caught-up?
                             (logic/maybe-caught-up-event user-id snap now (:timezone tz-result)))]
            (logic/study-pacing-transition
             existing
             :lemma/extra-new-cards-requested
             {:user-id user-id
              :local-day local-day
              :batch-size batch-size
              :requested-at-ms now}
             (when leading-cu [leading-cu]))))))))

(defcommand :lemma request-review-ahead
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
   :grain.event-model/produces #{:lemma/review-ahead-requested :lemma/study-caught-up-reached}}
  "Unlock an optional same-day review-ahead batch of Study Cards due soon for the signed-in account."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])]
    (if-not user-id
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to review ahead."}
      (let [now (logic/now-ms ctx)
            snap (reads/study-command-snapshot ctx user-id now true)
            settings (:settings snap)
            tz-result (logic/resolve-settings-timezone command settings)]
        (if (:error tz-result)
          {:cognitect.anomalies/category :cognitect.anomalies/incorrect
           :cognitect.anomalies/message (:error tz-result)}
          (let [zone (logic/resolve-zone-id (:timezone tz-result))
                local-day (logic/local-day-key now zone)
                window-hours (long (or (:window-hours command) logic/review-ahead-window-hours))
                batch-size (long (or (:batch-size command) logic/review-ahead-batch-size))
                until-ms (+ now (* window-hours logic/ms-per-hour))
                existing (reads/study-pacing-record ctx user-id)
                today-entries (logic/today-raw-stream-entries (:stream-entries snap) now zone)
                already-caught-up? (= :caught-up (:kind (peek today-entries)))
                leading-cu (when-not already-caught-up?
                             (logic/maybe-caught-up-event user-id snap now (:timezone tz-result)))]
            (logic/study-pacing-transition
             existing
             :lemma/review-ahead-requested
             {:user-id user-id
              :local-day local-day
              :started-at-ms now
              :until-ms until-ms
              :batch-size batch-size}
             (when leading-cu [leading-cu]))))))))

(defcommand :lemma migrate-study-preview
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing}
   :grain.event-model/produces #{:lemma/study-card-reviewed :lemma/known-lemma-updated :lemma/study-settings-updated :lemma/study-caught-up-reached}}
  "Conservatively migrate signed-out Study preview activity into the signed-in account without overwriting existing progress."
  [{:keys [command] :as ctx}]
  (let [user-id (get-in ctx [:auth-claims :user-id])]
    (if-not user-id
      {:cognitect.anomalies/category :cognitect.anomalies/forbidden
       :cognitect.anomalies/message "Authentication required to migrate Study preview progress."}
      (let [{:keys [profiles active-profiles-by-slug schedules-by-key known-slugs settings pacing]}
            (reads/study-migration-snapshot ctx user-id)
            now (logic/now-ms ctx)
            plan (logic/plan-study-preview-migration
                  user-id
                  active-profiles-by-slug
                  schedules-by-key
                  known-slugs
                  settings
                  command
                  now)
            effective-settings (or (:new-settings plan) settings)
            zone (logic/resolve-zone-id (:timezone (logic/effective-study-settings effective-settings)))
            has-today-migrated? (boolean
                                 (some (fn [ev]
                                         (let [t (:event/type ev)
                                               ts (or (:reviewed-at-ms ev) (:updated-at-ms ev))]
                                           (and (contains? #{:lemma/study-card-reviewed :lemma/known-lemma-updated} t)
                                                (integer? ts)
                                                (logic/same-local-day? ts now zone))))
                                       (:events plan)))
            caught-up-ev (when has-today-migrated?
                           (logic/maybe-caught-up-event
                            user-id
                            {:profiles profiles
                             :active-profiles-by-slug active-profiles-by-slug
                             :schedules-by-key (merge schedules-by-key (:imported-schedules plan))
                             :known-slugs (into known-slugs (:imported-known-slugs plan))
                             :settings effective-settings
                             :pacing pacing}
                            now
                            nil))
            plan' (if caught-up-ev
                    (update plan :events conj caught-up-ev)
                    plan)]
        (logic/study-preview-migration-transition user-id plan')))))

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

(defn review-study-card!
  "Review a catalogue-backed Polish Lemma Study Card for the signed-in account."
  ([ctx slug rating]
   (review-study-card! ctx slug rating logic/default-study-direction))
  ([ctx slug rating direction]
   (invoke ctx :lemma/review-study-card {:slug slug :rating rating :direction direction})))

(defn set-known-lemma!
  "Mark or restore a Polish Lemma as a Known Lemma for the signed-in account."
  ([ctx slug known]
   (invoke ctx :lemma/set-known-lemma {:slug slug :known known}))
  ([ctx slug known opts]
   (invoke ctx :lemma/set-known-lemma
           (cond-> {:slug slug :known known}
             (:source opts) (assoc :source (:source opts))
             (:direction opts) (assoc :direction (:direction opts))))))

(defn set-personal-note!
  "Create, edit, or clear a private per-Lemma Personal Note for the signed-in account."
  [ctx slug note]
  (invoke ctx :lemma/set-personal-note {:slug slug :note note}))

(defn update-study-settings!
  "Update per-account FSRS-6 scheduler parameters, recall direction, timezone, and daily new-card limit for the signed-in account."
  [ctx payload]
  (invoke ctx :lemma/update-study-settings payload))

(defn set-card-back-details-preference!
  "Persist the signed-in learner's sticky inline card-back extra-details expanded/collapsed preference."
  [ctx expand-card-back-details]
  (invoke ctx :lemma/set-card-back-details-preference
          {:expand-card-back-details (boolean expand-card-back-details)}))

(defn request-extra-new-cards!
  "Grant an explicit same-day batch of extra new Study Cards for the signed-in account."
  ([ctx] (request-extra-new-cards! ctx {}))
  ([ctx payload]
   (invoke ctx :lemma/request-extra-new-cards payload)))

(defn request-review-ahead!
  "Unlock an optional same-day review-ahead batch of Study Cards due soon for the signed-in account."
  ([ctx] (request-review-ahead! ctx {}))
  ([ctx payload]
   (invoke ctx :lemma/request-review-ahead payload)))

(defcommand :lemma erase-account-data
  {:authorized? (constantly false)
   :grain.event-model/reads #{:lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
   :grain.event-model/produces #{:lemma/account-data-erased}}
  "Erase all live study projections belonging to a permanently deleted learner account."
  [{:keys [command] :as ctx}]
  (let [user-id (:user-id command)
        snapshot (reads/account-erasure-keys ctx user-id)]
    (if (or (seq (:schedule-keys snapshot))
            (seq (:known-slugs snapshot))
            (seq (:note-slugs snapshot))
            (seq (:stream-days snapshot))
            (:has-settings snapshot)
            (:has-pacing snapshot))
      {:command-result/events [(logic/account-data-erased-event user-id snapshot (logic/now-ms ctx))]
       :command/result {:erased true :user-id user-id}}
      {:command/result {:erased false :user-id user-id}})))

(defn migrate-study-preview!
  "Conservatively migrate signed-out Study preview activity into the signed-in account."
  [ctx payload]
  (invoke ctx :lemma/migrate-study-preview payload))

(defn erase-account-data!
  "Erase all live study projections for a permanently deleted learner account."
  [ctx user-id]
  (invoke ctx :lemma/erase-account-data {:user-id user-id}))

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

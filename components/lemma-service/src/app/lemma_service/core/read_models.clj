(ns app.lemma-service.core.read-models
  (:require [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [app.lemma-service.core.events :as events]
            [app.lemma-service.core.logic :as logic]
            [app.lemma-service.interface.schemas :as s]))

(rmp/defreadmodel :lemma profiles
  {:events events/types
   :version 1
   :key :slug
   :state-schema s/profile-state
   :include? :active
   :indexes {:rank (rmp/order-key [:rank :slug])
             :folded-lemma :folded-lemma}
   :searches {:search-text :search-text}}
  "Active Polish Lemma Profiles indexed by everyday frequency rank and folded search text."
  [state event]
  (logic/profile-state state event))

(rmp/defreadmodel :lemma study-schedules
  {:events events/schedule-types
   :version 1
   :route (fn [event]
            (if (= :lemma/account-data-erased (:event/type event))
              (mapv (fn [[slug direction]]
                      [[(:user-id event) slug direction] event])
                    (:schedule-keys event))
              [[[(:user-id event) (:slug event) (:direction event)] event]]))
   :state-schema s/study-schedule-state
   :include? (fn [state] (not (:erased state)))
   :indexes {:by-user :user-id
             :by-user-slug (fn [{:keys [user-id slug]}] [user-id slug])}}
  "Per-account FSRS-6 scheduling state for directional Polish Lemma Study Cards."
  [state event]
  (logic/study-schedule-state state event))

(rmp/defreadmodel :lemma known-lemmas
  {:events events/known-lemma-types
   :version 1
   :route (fn [event]
            (if (= :lemma/account-data-erased (:event/type event))
              (mapv (fn [slug]
                      [[(:user-id event) slug] event])
                    (:known-slugs event))
              [[[(:user-id event) (:slug event)] event]]))
   :state-schema s/known-lemma-state
   :include? :known
   :indexes {:by-user :user-id}}
  "Per-account Known Lemmas excluded from the Study Queue."
  [state event]
  (logic/known-lemma-state state event))

(rmp/defreadmodel :lemma personal-notes
  {:events events/personal-note-types
   :version 1
   :route (fn [event]
            (if (= :lemma/account-data-erased (:event/type event))
              (mapv (fn [slug]
                      [[(:user-id event) slug] event])
                    (:note-slugs event))
              [[[(:user-id event) (:slug event)] event]]))
   :state-schema s/personal-note-state
   :include? (fn [state] (some? (:note state)))
   :indexes {:by-user :user-id}}
  "Per-account private Personal Notes attached to Lemmas."
  [state event]
  (logic/personal-note-state state event))

(rmp/defreadmodel :lemma study-settings
  {:events events/study-settings-types
   :version 1
   :route (fn [event]
            (if (= :lemma/account-data-erased (:event/type event))
              (if (:has-settings event)
                [[(:user-id event) event]]
                [])
              [[(:user-id event) event]]))
   :state-schema s/study-settings-state
   :include? (fn [state] (not (:erased state)))}
  "Per-account FSRS-6 scheduler parameters, recall direction, timezone, and daily new-card limit."
  [state event]
  (logic/study-settings-state state event))

(rmp/defreadmodel :lemma study-pacing
  {:events events/study-pacing-types
   :version 1
   :route (fn [event]
            (if (= :lemma/account-data-erased (:event/type event))
              (if (:has-pacing event)
                [[(:user-id event) event]]
                [])
              [[(:user-id event) event]]))
   :state-schema s/study-pacing-state
   :include? (fn [state] (some? (:local-day state)))}
  "Per-account same-day extra-new and review-ahead study pacing allowances."
  [state event]
  (logic/study-pacing-state state event))

(rmp/defreadmodel :lemma study-stream
  {:events events/study-stream-types
   :version 1
   :route logic/study-stream-route
   :indexes {:by-user :user-id}
   :include? (fn [state] (boolean (seq (:entries state))))
   :state-schema s/study-stream-state}
  "Per-account UTC-day chronological Study Stream entries including completed cards, caught-up milestones, and continuation requests."
  [state routed]
  (logic/study-stream-state state routed))

(defn public-profile
  "Look up an active Lemma Profile by slug with live-resolved cross-Lemma connections without learner state."
  [ctx slug]
  (when (and (string? slug) (seq slug))
    (rmp/read-session ctx [:lemma/profiles]
      (fn [session]
        (when-let [p (rmp/value session :lemma/profiles slug)]
          (logic/attach-pronunciation-clip
           (assoc p :connections
                  (logic/resolve-connections
                   (:connections p)
                   #(rmp/value session :lemma/profiles %)
                   (:slug p)))))))))

(defn profile
  "Look up an active Lemma Profile by slug, attaching signed-in study status and Personal Note when authenticated."
  [ctx slug]
  (when (and (string? slug) (seq slug))
    (if-let [user-id (get-in ctx [:auth-claims :user-id])]
      (rmp/read-session
       ctx
       [:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings]
       (fn [session]
         (when-let [p (rmp/value session :lemma/profiles slug)]
           (let [resolved (logic/attach-pronunciation-clip
                           (assoc p :connections
                                  (logic/resolve-connections
                                   (:connections p)
                                   #(rmp/value session :lemma/profiles %)
                                   (:slug p))))
                 known? (boolean (rmp/value session :lemma/known-lemmas [user-id slug]))
                 note (:note (rmp/value session :lemma/personal-notes [user-id slug]))
                 pl-sched (rmp/value session :lemma/study-schedules [user-id slug :pl-to-en])
                 en-sched (rmp/value session :lemma/study-schedules [user-id slug :en-to-pl])
                 schedules-by-key (cond-> {}
                                    pl-sched (assoc [slug :pl-to-en] pl-sched)
                                    en-sched (assoc [slug :en-to-pl] en-sched))
                 settings (rmp/value session :lemma/study-settings user-id)
                 recall-direction (:recall-direction (logic/effective-study-settings settings))]
             (assoc resolved
                    :learner-study
                    (logic/lemma-study-summary slug known? schedules-by-key recall-direction note))))))
      (public-profile ctx slug))))

(defn profile-active?
  "Return true when an active Lemma Profile currently exists for slug."
  [ctx slug]
  (boolean
   (and (string? slug)
        (seq slug)
        (rmp/value ctx :lemma/profiles slug))))

(defn pronunciation-clip-response
  "Serve a Lemma Profile's Pronunciation Clip over HTTP when the profile is active and a clip exists."
  [ctx request]
  (let [slug (logic/decode-slug-param (get-in request [:path-params :slug]))
        clip-bytes (when (and slug (profile-active? ctx slug))
                     (logic/read-resource-bytes (logic/pronunciation-clip-resource slug)))]
    (logic/audio-clip-response request clip-bytes)))

(defn audio-routes
  "Return Pedestal routes serving Pronunciation Clips for active Lemma Profiles."
  [ctx]
  (let [handler (fn [request] (pronunciation-clip-response ctx request))]
    #{["/lemmas/:slug/audio" :get handler :route-name :app.lemma-service/audio-get]
      ["/lemmas/:slug/audio" :head handler :route-name :app.lemma-service/audio-head]}))

(defn profile-record
  "Look up the raw reducer state for a Lemma Profile including retired entries."
  [ctx slug]
  (when (and (string? slug) (seq slug))
    (rmp/state ctx :lemma/profiles slug)))

(defn active-slugs
  "Return all active Lemma Profile slugs ordered by rank."
  [ctx]
  (into [] (map :key) (rmp/values ctx :lemma/profiles {:index :rank})))

(defn landing-coverage-snapshot
  "Build the 1..1,000 KWJP100 cumulative corpus coverage dataset for the public landing page from active Lemma Profiles."
  ([ctx] (landing-coverage-snapshot ctx {}))
  ([ctx params]
   (rmp/read-session
    ctx
    [:lemma/profiles]
    (fn [session]
      (let [profiles (into [] (map :value)
                           (rmp/values session :lemma/profiles {:index :rank}))]
        (logic/build-landing-coverage-data profiles params))))))

(defn- enrich-reference-page
  "Attach signed-in learner study status badges to a page of Reference entries within an active read session."
  [session user-id page-result]
  (let [entries (:entries page-result)
        settings (rmp/value session :lemma/study-settings user-id)
        recall-direction (:recall-direction (logic/effective-study-settings settings))
        known-slugs (into #{}
                          (keep (fn [{:keys [slug]}]
                                  (when (rmp/value session :lemma/known-lemmas [user-id slug])
                                    slug)))
                          entries)
        schedules-by-key (reduce (fn [acc {:keys [slug]}]
                                   (let [pl (rmp/value session :lemma/study-schedules [user-id slug :pl-to-en])
                                         en (rmp/value session :lemma/study-schedules [user-id slug :en-to-pl])]
                                     (cond-> acc
                                       pl (assoc [slug :pl-to-en] pl)
                                       en (assoc [slug :en-to-pl] en))))
                                 {}
                                 entries)]
    (logic/attach-reference-study-status page-result known-slugs schedules-by-key recall-direction)))

(defn browse
  "Return one page of active Lemma Profiles ordered by ascending everyday frequency rank."
  [ctx {:keys [page limit]}]
  (let [safe-page (max 1 (or page 1))
        safe-limit (max 1 (min 100 (or limit logic/default-page-size)))]
    (if-let [user-id (get-in ctx [:auth-claims :user-id])]
      (rmp/read-session
       ctx
       [:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings]
       (fn [session]
         (let [base (logic/browse-page-result
                     (rmp/page session :lemma/profiles {:index :rank :page safe-page :limit safe-limit}))]
           (enrich-reference-page session user-id base))))
      (logic/browse-page-result
       (rmp/page ctx :lemma/profiles {:index :rank :page safe-page :limit safe-limit})))))

(defn- search-candidates
  "Collect candidate active Lemma Profiles for a folded lookup query within an active read session."
  [session folded reflexive-stem]
  (let [lookup-keys (fn [term]
                      (rmp/search-keys session :lemma/profiles
                                       {:index :search-text
                                        :query term
                                        :mode :contains}))]
    (cond
      (and reflexive-stem (< (count reflexive-stem) 3))
      (into [] (map :value) (rmp/values session :lemma/profiles {:index :rank}))

      reflexive-stem
      (let [matched-keys (into (set (lookup-keys folded))
                               (lookup-keys reflexive-stem))]
        (into [] (keep #(rmp/value session :lemma/profiles %)) matched-keys))

      (>= (count folded) 3)
      (let [matched-keys (lookup-keys folded)]
        (into [] (keep #(rmp/value session :lemma/profiles %)) matched-keys))

      :else
      (into [] (map :value) (rmp/values session :lemma/profiles {:index :rank})))))

(defn search
  "Look up active Lemma Profiles matching a headword, Surface Form or English gloss."
  [ctx {:keys [q page limit]}]
  (let [folded (logic/fold-polish (or q ""))
        reflexive-stem (logic/reflexive-query-stem folded)
        safe-page (max 1 (or page 1))
        safe-limit (max 1 (min 100 (or limit logic/default-page-size)))
        user-id (get-in ctx [:auth-claims :user-id])]
    (if (empty? folded)
      (browse ctx {:page safe-page :limit safe-limit})
      (rmp/read-session
       ctx
       (if user-id
         [:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings]
         [:lemma/profiles])
       (fn [session]
         (let [candidates (search-candidates session folded reflexive-stem)
               base (logic/rank-search-matches q candidates safe-page safe-limit)]
           (if user-id
             (enrich-reference-page session user-id base)
             base)))))))

(defn catalogue-window
  "Return a cumulative continuous-scroll window of active Lemma Profiles for ranked browse or search."
  [ctx {:keys [q loaded batch-size]}]
  (let [folded (logic/fold-polish (or q ""))
        reflexive-stem (logic/reflexive-query-stem folded)
        safe-batch (max 1 (min 100 (or batch-size logic/default-batch-size)))
        safe-loaded (max safe-batch (min logic/max-catalogue-window (or loaded safe-batch)))
        user-id (get-in ctx [:auth-claims :user-id])
        models (if user-id
                 [:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings]
                 [:lemma/profiles])]
    (rmp/read-session
     ctx
     models
     (fn [session]
       (let [base (if (empty? folded)
                    (logic/browse-window-result
                     (rmp/page session :lemma/profiles {:index :rank :page 1 :limit safe-loaded})
                     safe-batch)
                    (logic/rank-search-window
                     q
                     (search-candidates session folded reflexive-stem)
                     safe-loaded
                     safe-batch))]
         (if user-id
           (enrich-reference-page session user-id base)
           base))))))

;; --- Spaced Repetition Study Reads ---

(defn study-schedule
  "Look up a learner's FSRS-6 schedule for a specific Lemma slug and direction."
  ([ctx user-id slug]
   (study-schedule ctx user-id slug logic/default-study-direction))
  ([ctx user-id slug direction]
   (rmp/value ctx :lemma/study-schedules [user-id slug direction])))

(defn known-lemma?
  "Return true when the learner has currently marked slug as a Known Lemma."
  [ctx user-id slug]
  (boolean (rmp/value ctx :lemma/known-lemmas [user-id slug])))

(defn known-lemma-record
  "Look up the raw reducer state for a learner's Known Lemma mark including restored entries."
  [ctx user-id slug]
  (rmp/state ctx :lemma/known-lemmas [user-id slug]))

(defn personal-note
  "Look up a learner's current non-empty private Personal Note text for slug, or nil."
  [ctx user-id slug]
  (:note (rmp/value ctx :lemma/personal-notes [user-id slug])))

(defn personal-note-record
  "Look up the raw reducer state for a learner's Personal Note including cleared entries."
  [ctx user-id slug]
  (rmp/state ctx :lemma/personal-notes [user-id slug]))

(defn learner-study-settings
  "Look up a learner's FSRS-6 parameter settings."
  [ctx user-id]
  (rmp/value ctx :lemma/study-settings user-id))

(defn study-pacing
  "Look up a learner's current same-day extra-new and review-ahead pacing state."
  [ctx user-id]
  (rmp/value ctx :lemma/study-pacing user-id))

(defn study-pacing-record
  "Look up the raw reducer state for a learner's same-day study pacing including uninitialized entries."
  [ctx user-id]
  (rmp/state ctx :lemma/study-pacing user-id))

(defn- session-study-stream-entries
  "Collect raw Study Stream entries across surrounding UTC-day buckets for user-id around at-ms."
  [session user-id at-ms]
  (into []
        (mapcat (fn [utc-day]
                  (:entries (rmp/value session :lemma/study-stream [user-id utc-day]))))
        (logic/surrounding-utc-day-keys at-ms)))

(defn study-command-snapshot
  "Read the signed-in account's active profiles, schedules, Known Lemmas, settings, pacing, and optionally Study Stream entries in one consistent read session."
  ([ctx user-id at-ms]
   (study-command-snapshot ctx user-id at-ms false))
  ([ctx user-id at-ms include-stream?]
   (let [models (cond-> [:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing]
                  include-stream? (conj :lemma/study-stream))]
     (rmp/read-session
      ctx
      models
      (fn [session]
        (let [profiles (into [] (map :value)
                             (rmp/values session :lemma/profiles {:index :rank}))
              profiles-by-slug (into {} (map (fn [p] [(:slug p) p])) profiles)
              schedules-by-key (into {}
                                     (map (fn [{:keys [value]}]
                                            [[(:slug value) (:direction value)] value]))
                                     (rmp/values session :lemma/study-schedules
                                                 {:index :by-user :equals user-id}))
              known-slugs (into #{}
                                (map (comp :slug :value))
                                (rmp/values session :lemma/known-lemmas
                                            {:index :by-user :equals user-id}))
              settings (rmp/value session :lemma/study-settings user-id)
              pacing (rmp/value session :lemma/study-pacing user-id)]
          (cond-> {:profiles profiles
                   :active-profiles-by-slug profiles-by-slug
                   :schedules-by-key schedules-by-key
                   :known-slugs known-slugs
                   :settings settings
                   :pacing pacing}
            include-stream?
            (assoc :stream-entries (session-study-stream-entries session user-id at-ms)))))))))

(defn study-queue-snapshot
  "Build the signed-in learner's prioritized Study Queue and calendar-day Study Stream in one consistent read session."
  ([ctx user-id at-ms]
   (study-queue-snapshot ctx user-id at-ms nil))
  ([ctx user-id at-ms query-timezone]
   (rmp/read-session
    ctx
    [:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream]
    (fn [session]
      (let [profiles (into [] (map :value)
                           (rmp/values session :lemma/profiles {:index :rank}))
            schedules-by-key (into {}
                                   (map (fn [{:keys [value]}]
                                          [[(:slug value) (:direction value)] value]))
                                   (rmp/values session :lemma/study-schedules
                                               {:index :by-user :equals user-id}))
            known-slugs (into #{}
                              (map (comp :slug :value))
                              (rmp/values session :lemma/known-lemmas
                                          {:index :by-user :equals user-id}))
            notes-by-slug (into {}
                                (map (fn [{:keys [value]}]
                                       [(:slug value) (:note value)]))
                                (rmp/values session :lemma/personal-notes
                                            {:index :by-user :equals user-id}))
            settings (rmp/value session :lemma/study-settings user-id)
            pacing (rmp/value session :lemma/study-pacing user-id)
            stream-entries (session-study-stream-entries session user-id at-ms)]
        (logic/build-study-queue
         profiles
         schedules-by-key
         known-slugs
         notes-by-slug
         settings
         pacing
         at-ms
         query-timezone
         #(rmp/value session :lemma/profiles %)
         stream-entries))))))

(defn study-preview-snapshot
  "Build a signed-out visitor's interactive Study Preview queue in one consistent read session."
  [ctx preview-params at-ms]
  (rmp/read-session
   ctx
   [:lemma/profiles]
   (fn [session]
     (let [profiles (into [] (map :value)
                          (rmp/values session :lemma/profiles {:index :rank}))]
       (logic/build-study-preview-queue
        profiles
        preview-params
        at-ms
        #(rmp/value session :lemma/profiles %))))))

(defn study-migration-snapshot
  "Read the signed-in account's active profiles, schedules, Known Lemmas, settings, and pacing for conservative preview migration."
  [ctx user-id]
  (rmp/read-session
   ctx
   [:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing]
   (fn [session]
     (let [profiles (into [] (map :value)
                          (rmp/values session :lemma/profiles {:index :rank}))]
       {:profiles profiles
        :active-profiles-by-slug (into {} (map (fn [p] [(:slug p) p])) profiles)
        :schedules-by-key (into {}
                                (map (fn [{:keys [value]}]
                                       [[(:slug value) (:direction value)] value]))
                                (rmp/values session :lemma/study-schedules
                                            {:index :by-user :equals user-id}))
        :known-slugs (into #{}
                           (map (comp :slug :value))
                           (rmp/values session :lemma/known-lemmas
                                       {:index :by-user :equals user-id}))
        :settings (rmp/value session :lemma/study-settings user-id)
        :pacing (rmp/value session :lemma/study-pacing user-id)}))))

(defn account-erasure-keys
  "Collect all live study projection keys owned by user-id so deletion erases them in one event."
  [ctx user-id]
  (rmp/read-session
   ctx
   [:lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream]
   (fn [session]
     {:schedule-keys (into []
                           (map (fn [{:keys [value]}] [(:slug value) (:direction value)]))
                           (rmp/values session :lemma/study-schedules
                                       {:index :by-user :equals user-id}))
      :known-slugs (into []
                         (map (comp :slug :value))
                         (rmp/values session :lemma/known-lemmas
                                     {:index :by-user :equals user-id}))
      :note-slugs (into []
                        (map (comp :slug :value))
                        (rmp/values session :lemma/personal-notes
                                    {:index :by-user :equals user-id}))
      :stream-days (into []
                         (map (comp :utc-day :value))
                         (rmp/values session :lemma/study-stream
                                     {:index :by-user :equals user-id}))
      :has-settings (some? (rmp/value session :lemma/study-settings user-id))
      :has-pacing (some? (rmp/value session :lemma/study-pacing user-id))})))

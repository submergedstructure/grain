(ns app.lemma-service.core.queries
  (:require [ai.obney.grain.datastar.ui :as ui]
            [ai.obney.grain.query-processor.interface :as qp :refer [defquery]]
            [ai.obney.grain.time.interface :as time]
            [app.lemma-service.core.logic :as logic]
            [app.lemma-service.core.read-models :as reads]
            [app.lemma-service.views :as views]))

(defquery :lemma browse
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings}}
  "Browse active Polish Lemma Profiles ordered by everyday frequency rank."
  [{:keys [query] :as ctx}]
  {:query/result (reads/browse ctx query)})

(defquery :lemma search
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings}}
  "Look up active Polish Lemma Profiles by headword, Surface Form or English gloss."
  [{:keys [query] :as ctx}]
  {:query/result (reads/search ctx query)})

(defquery :lemma profile
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings}}
  "Fetch a full active Polish Lemma Profile by stable slug."
  [{:keys [query] :as ctx}]
  (if-let [profile (reads/profile ctx (:slug query))]
    {:query/result profile}
    {:cognitect.anomalies/category :cognitect.anomalies/not-found
     :cognitect.anomalies/message "Lemma Profile not found."}))

(defquery :lemma catalogue-page
  {:authorized? (constantly true)
   :datastar/path "/reference"
   :datastar/title "Polish Lemma Reference — Lexibench"
   :grain/read-models {:lemma/profiles 1 :lemma/study-schedules 1 :lemma/known-lemmas 1 :lemma/study-settings 1}
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings}}
  "Render the continuous-scroll Polish Lemma browse and lookup page with signed-in study status badges and inline Known Lemma toggles."
  [{:keys [query query-registry auth-claims] :as ctx}]
  (let [result (reads/catalogue-window ctx {:q (:q query)
                                            :loaded (:loaded query)
                                            :batch-size (:batch-size query)})
        view-data (assoc result :auth-claims auth-claims)
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result result
     :datastar/hiccup (ui/hiccup (views/catalogue-page view-data) opts)}))

(defquery :lemma profile-page
  {:authorized? (constantly true)
   :datastar/path "/lemmas/:slug"
   :datastar/title "Polish Lemma Profile — Lexibench"
   :grain/read-models {:lemma/profiles 1 :lemma/study-schedules 1 :lemma/known-lemmas 1 :lemma/personal-notes 1 :lemma/study-settings 1}
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings}}
  "Render the full Lemma Profile page for a direct stable URL with signed-in study status and Personal Note controls."
  [{:keys [query query-registry auth-claims] :as ctx}]
  (let [slug (:slug query)
        return-to (logic/safe-return-path (:return-to query))
        profile (reads/profile ctx slug)
        data {:slug slug :return-to return-to :profile profile}
        view-data (assoc data :auth-claims auth-claims)
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result data
     :datastar/hiccup (ui/hiccup (views/profile-page view-data) opts)}))

(defquery :lemma inflection-guide
  {:authorized? (constantly true)
   :grain.event-model/reads #{}}
  "Return the structured five-tab Polish Inflection Guide catalog and resolved tab/highlight selection."
  [{:keys [query]}]
  {:query/result (logic/resolve-inflection-guide-request query)})

(defquery :lemma inflection-guide-page
  {:authorized? (constantly true)
   :datastar/path "/inflections"
   :datastar/title "Polish Inflection Guide — Lexibench"
   :grain.event-model/reads #{}}
  "Render the public five-tab Polish Inflection Guide page with shareable tab and Inflection Class deep links."
  [{:keys [query query-registry auth-claims]}]
  (let [resolved (logic/resolve-inflection-guide-request query)
        view-data (assoc resolved :auth-claims auth-claims)
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result resolved
     :datastar/hiccup (ui/hiccup (views/inflection-guide-page view-data) opts)}))

(defquery :lemma glossary
  {:authorized? (constantly true)
   :grain.event-model/reads #{}}
  "Return the curated four-category Learner Glossary catalog, filtered matches, and resolved entry focus."
  [{:keys [query]}]
  {:query/result (logic/resolve-glossary-request query)})

(defquery :lemma glossary-page
  {:authorized? (constantly true)
   :datastar/path "/glossary"
   :datastar/title "Polish Learner Glossary — Lexibench"
   :grain.event-model/reads #{}}
  "Render the public four-category Learner Glossary page with instant search, category filtering, and direct entry URLs."
  [{:keys [query query-registry auth-claims]}]
  (let [resolved (logic/resolve-glossary-request query)
        view-data (assoc resolved :auth-claims auth-claims)
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result resolved
     :datastar/hiccup (ui/hiccup (views/glossary-page view-data) opts)}))

(defquery :lemma landing
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles}}
  "Return the 1..1,000 KWJP100 cumulative corpus coverage curve and rank milestone highlights for the public landing page."
  [{:keys [query] :as ctx}]
  {:query/result (reads/landing-coverage-snapshot ctx query)})

(defquery :lemma landing-page
  {:authorized? (constantly true)
   :datastar/path "/"
   :datastar/title "Lexibench — Faster language learning, built on a modern foundation."
   :datastar/gate {:check (complement logic/authenticated?)
                   :redirect "/study"}
   :grain/read-models {:lemma/profiles 1}
   :grain.event-model/reads #{:lemma/profiles}}
  "Render the public landing page at / for signed-out visitors while routing signed-in learners straight to /study."
  [{:keys [query query-registry auth-claims] :as ctx}]
  (let [coverage (reads/landing-coverage-snapshot ctx query)
        view-data {:coverage coverage :auth-claims auth-claims}
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result coverage
     :datastar/hiccup (ui/hiccup (views/landing-page view-data) opts)}))

;; --- Spaced Repetition Study Queries ---

(defn- load-study-data
  "Build the Study Queue projection for the signed-in account."
  [{:keys [query auth-claims] :as ctx}]
  (let [user-id (:user-id auth-claims)
        at-ms (or (:now-ms query) (logic/now-ms ctx))]
    (assoc (reads/study-queue-snapshot ctx user-id at-ms (:timezone query))
           :authenticated? true
           :email (:email auth-claims))))

(defquery :lemma study-queue
  {:authorized? logic/authenticated?
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream}}
  "Return the signed-in account's prioritized FSRS-6 Study Queue, calendar-day Study Stream, daily pacing, progress breakdown, rolling forecast, Known Lemmas, Personal Notes, and settings."
  [ctx]
  (if-not (logic/authenticated? ctx)
    {:cognitect.anomalies/category :cognitect.anomalies/forbidden
     :cognitect.anomalies/message "Authentication required to read the Study Queue."}
    {:query/result (load-study-data ctx)}))

(defquery :lemma study-page
  {:authorized? (constantly true)
   :datastar/path "/study"
   :datastar/title "Study Polish — Lexibench"
   :grain/read-models {:lemma/profiles 1 :lemma/study-schedules 1 :lemma/known-lemmas 1 :lemma/personal-notes 1 :lemma/study-settings 1 :lemma/study-pacing 1 :lemma/study-stream 1}
   :grain.event-model/reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream}}
  "Render the live Datastar Polish Lemma FSRS-6 Study page for signed-in learners or interactive local preview when signed out."
  [{:keys [query query-registry] :as ctx}]
  (let [opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    (if (logic/authenticated? ctx)
      (let [data (load-study-data ctx)]
        {:query/result data
         :datastar/hiccup (ui/hiccup (views/study-page data) opts)})
      (let [at-ms (or (:now-ms query) (logic/now-ms ctx))
            data (reads/study-preview-snapshot ctx query at-ms)]
        {:query/result data
         :datastar/hiccup (ui/hiccup (views/study-page data) opts)}))))

(defn study-queue
  "Execute the :lemma/study-queue query through the Grain query processor."
  ([ctx] (study-queue ctx {}))
  ([ctx params]
   (qp/process-query
    (assoc ctx :query (assoc params
                             :query/name :lemma/study-queue
                             :query/id (random-uuid)
                             :query/timestamp (time/now))))))

(defn inflection-guide
  "Execute the :lemma/inflection-guide query through the Grain query processor."
  ([ctx] (inflection-guide ctx {}))
  ([ctx params]
   (qp/process-query
    (assoc ctx :query (assoc params
                             :query/name :lemma/inflection-guide
                             :query/id (random-uuid)
                             :query/timestamp (time/now))))))

(defn glossary
  "Execute the :lemma/glossary query through the Grain query processor."
  ([ctx] (glossary ctx {}))
  ([ctx params]
   (qp/process-query
    (assoc ctx :query (assoc params
                             :query/name :lemma/glossary
                             :query/id (random-uuid)
                             :query/timestamp (time/now))))))

(defn landing
  "Execute the :lemma/landing query through the Grain query processor."
  ([ctx] (landing ctx {}))
  ([ctx params]
   (qp/process-query
    (assoc ctx :query (assoc params
                             :query/name :lemma/landing
                             :query/id (random-uuid)
                             :query/timestamp (time/now))))))

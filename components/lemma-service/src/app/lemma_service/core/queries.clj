(ns app.lemma-service.core.queries
  (:require [ai.obney.grain.datastar.ui :as ui]
            [ai.obney.grain.query-processor.interface :refer [defquery]]
            [app.lemma-service.core.logic :as logic]
            [app.lemma-service.core.read-models :as reads]
            [app.lemma-service.views :as views]))

(defquery :lemma browse
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles}}
  "Browse active Polish Lemma Profiles ordered by everyday frequency rank."
  [{:keys [query] :as ctx}]
  {:query/result (reads/browse ctx query)})

(defquery :lemma search
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles}}
  "Look up active Polish Lemma Profiles by headword, Surface Form or English gloss."
  [{:keys [query] :as ctx}]
  {:query/result (reads/search ctx query)})

(defquery :lemma profile
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles}}
  "Fetch a full active Polish Lemma Profile by stable slug."
  [{:keys [query] :as ctx}]
  (if-let [profile (reads/profile ctx (:slug query))]
    {:query/result profile}
    {:cognitect.anomalies/category :cognitect.anomalies/not-found
     :cognitect.anomalies/message "Lemma Profile not found."}))

(defquery :lemma glance
  {:authorized? (constantly true)
   :grain.event-model/reads #{:lemma/profiles}}
  "Fetch a compact contextual glanceable summary for an active Polish Lemma Profile by slug."
  [{:keys [query] :as ctx}]
  (if-let [summary (reads/glance ctx (:slug query))]
    {:query/result summary}
    {:cognitect.anomalies/category :cognitect.anomalies/not-found
     :cognitect.anomalies/message "Lemma Profile not found."}))

(defquery :lemma catalogue-page
  {:authorized? (constantly true)
   :datastar/path "/reference"
   :datastar/title "Polish Lemma Reference"
   :grain/read-models {:lemma/profiles 1}
   :grain.event-model/reads #{:lemma/profiles}}
  "Render the public Polish Lemma browse and lookup page."
  [{:keys [query query-registry] :as ctx}]
  (let [result (reads/search ctx {:q (:q query) :page (:page query)})
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result result
     :datastar/hiccup (ui/hiccup (views/catalogue-page result) opts)}))

(defquery :lemma profile-page
  {:authorized? (constantly true)
   :datastar/path "/lemmas/:slug"
   :datastar/title "Polish Lemma Profile"
   :grain/read-models {:lemma/profiles 1}
   :grain.event-model/reads #{:lemma/profiles}}
  "Render the public full Lemma Profile page for a direct stable URL."
  [{:keys [query query-registry] :as ctx}]
  (let [slug (:slug query)
        return-to (logic/safe-return-path (:return-to query))
        profile (reads/profile ctx slug)
        data {:slug slug :return-to return-to :profile profile}
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result data
     :datastar/hiccup (ui/hiccup (views/profile-page data) opts)}))

(defquery :lemma glance-panel
  {:authorized? (constantly true)
   :datastar/path "/reference/glance"
   :datastar/title "Polish Lemma Glance"
   :grain.event-model/reads #{:lemma/profiles}}
  "Render the contextual glanceable Lemma summary fragment or its expanded full profile."
  [{:keys [query query-registry] :as ctx}]
  (let [slug (:slug query)
        expanded? (boolean (:expanded query))
        return-to (logic/safe-return-path (:return-to query))
        back-slug (when (and (string? (:back-slug query)) (seq (:back-slug query)))
                    (:back-slug query))
        profile (reads/profile ctx slug)
        glance (when profile (logic/contextual-glance profile))
        data {:slug slug
              :expanded? expanded?
              :return-to return-to
              :back-slug back-slug
              :glance glance
              :profile profile}
        opts (cond-> {} query-registry (assoc :query-registry query-registry))]
    {:query/result data
     :datastar/hiccup (ui/hiccup (views/glance-panel data) opts)}))

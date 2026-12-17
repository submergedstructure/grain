(ns app.lemma-service.core.event-model
  (:require [ai.obney.grain.event-model.interface :refer [defeventmodel]]
            [app.lemma-service.core.events :as events]
            [app.lemma-service.interface.schemas :as s]))

(defeventmodel :lemma
  {:description "Public Polish Lemma Reference and Lookup for A1-B2 learners."
   :commands
   {:lemma/publish-profile
    {:description "Publish or refresh a validated Polish Lemma Profile."
     :schema s/profile-payload
     :reads #{:lemma/profiles}
     :produces #{:lemma/profile-published}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "PublishLemmaProfile"}]}

    :lemma/retire-profile
    {:description "Retire a Lemma Profile from the learner catalogue."
     :schema s/retire-payload
     :reads #{:lemma/profiles}
     :produces #{:lemma/profile-retired}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "RetireLemmaProfile"}]}}

   :events
   {:lemma/profile-published
    {:description "An operator published or refreshed a Lemma Profile."
     :schema s/profile-payload}

    :lemma/profile-retired
    {:description "An operator retired a Lemma Profile."
     :schema s/retire-payload}}

   :read-models
   {:lemma/profiles
    {:description "Active Polish Lemma Profiles indexed by rank and search text."
     :consumes events/types
     :version 1
     :schema s/profile-state}}

   :queries
   {:lemma/browse
    {:description "Browse active Lemma Profiles ordered by everyday frequency rank."
     :schema s/browse-query
     :reads #{:lemma/profiles}}

    :lemma/search
    {:description "Search active Lemma Profiles by headword, Surface Form or Core/Extended English gloss."
     :schema s/search-query
     :reads #{:lemma/profiles}}

    :lemma/profile
    {:description "Fetch a full active Lemma Profile by stable slug."
     :schema s/profile-query
     :reads #{:lemma/profiles}}

    :lemma/glance
    {:description "Fetch a compact contextual glanceable summary for an active Lemma Profile by slug."
     :schema s/glance-query
     :reads #{:lemma/profiles}}

    :lemma/catalogue-page
    {:description "Render the public Datastar Polish Lemma browse and lookup page."
     :schema s/catalogue-page-query
     :reads #{:lemma/profiles}}

    :lemma/profile-page
    {:description "Render the public Datastar full Lemma Profile page."
     :schema s/profile-page-query
     :reads #{:lemma/profiles}}

    :lemma/glance-panel
    {:description "Render the Datastar contextual glanceable summary overlay fragment with optional full expansion."
     :schema s/glance-panel-query
     :reads #{:lemma/profiles}}}

   :screens
   {:lemma/catalogue-screen
    {:description "Public ranked Polish Lemma browse and multi-match lookup screen with inline Pronunciation Clip playback."
     :queries #{:lemma/catalogue-page}
     :commands #{}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerLemmaReference"}]}

    :lemma/profile-screen
    {:description "Public full Polish Lemma Profile reference screen with Pronunciation Clip playback and autoplay control."
     :queries #{:lemma/profile-page}
     :commands #{}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerLemmaReference"}]}

    :lemma/contextual-glance-screen
    {:description "Contextual Lemma Glimpse overlay with Pronunciation Clip playback, autoplay control and one-click expansion to the full Lemma Profile."
     :queries #{:lemma/glance-panel}
     :commands #{}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "ContextualLemmaLookup"}]}}

   :flows
   {:lemma/catalogue-lifecycle
    {:description "Operator publishes or retires Lemma Profiles, projecting into public Learner lookup, profile and contextual glance screens."
     :steps [{:from nil :to [:command :lemma/publish-profile]}
             {:from [:command :lemma/publish-profile] :to [:event :lemma/profile-published]}
             {:from [:event :lemma/profile-published] :to [:read-model :lemma/profiles]}
             {:from nil :to [:command :lemma/retire-profile]}
             {:from [:command :lemma/retire-profile] :to [:event :lemma/profile-retired]}
             {:from [:event :lemma/profile-retired] :to [:read-model :lemma/profiles]}
             {:from [:read-model :lemma/profiles] :to [:query :lemma/catalogue-page]}
             {:from [:query :lemma/catalogue-page] :to [:screen :lemma/catalogue-screen]}
             {:from [:read-model :lemma/profiles] :to [:query :lemma/profile-page]}
             {:from [:query :lemma/profile-page] :to [:screen :lemma/profile-screen]}
             {:from [:read-model :lemma/profiles] :to [:query :lemma/glance-panel]}
             {:from [:query :lemma/glance-panel] :to [:screen :lemma/contextual-glance-screen]}]}}})

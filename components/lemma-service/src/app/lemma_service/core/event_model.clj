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
                     :name "RetireLemmaProfile"}]}

    :lemma/review-study-card
    {:description "Record a four-grade FSRS-6 review for a catalogue-backed Polish Lemma Study Card."
     :schema s/review-study-card-command
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings}
     :produces #{:lemma/study-card-reviewed}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "ReviewStudyCard"}]}

    :lemma/set-known-lemma
    {:description "Mark or restore a Polish Lemma as a Known Lemma for the signed-in account."
     :schema s/set-known-lemma-command
     :reads #{:lemma/profiles :lemma/known-lemmas}
     :produces #{:lemma/known-lemma-updated}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "SetKnownLemma"}]}

    :lemma/set-personal-note
    {:description "Create, edit, or clear a private per-Lemma Personal Note for the signed-in account."
     :schema s/set-personal-note-command
     :reads #{:lemma/profiles :lemma/personal-notes}
     :produces #{:lemma/personal-note-updated}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "SetPersonalNote"}]}

    :lemma/update-study-settings
    {:description "Update per-account FSRS-6 scheduler parameters, recall direction, and timezone."
     :schema s/update-study-settings-command
     :reads #{:lemma/study-settings}
     :produces #{:lemma/study-settings-updated}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "UpdateStudySettings"}]}}

   :events
   {:lemma/profile-published
    {:description "An operator published or refreshed a Lemma Profile."
     :schema s/profile-payload}

    :lemma/profile-retired
    {:description "An operator retired a Lemma Profile."
     :schema s/retire-payload}

    :lemma/study-card-reviewed
    {:description "A signed-in learner reviewed a Polish Lemma Study Card and updated its FSRS-6 schedule."
     :schema s/study-card-reviewed-event}

    :lemma/known-lemma-updated
    {:description "A signed-in learner marked or restored a Known Lemma."
     :schema s/known-lemma-updated-event}

    :lemma/personal-note-updated
    {:description "A signed-in learner created, edited, or cleared a private Personal Note for a Lemma."
     :schema s/personal-note-updated-event}

    :lemma/study-settings-updated
    {:description "A signed-in learner updated their personal FSRS-6 scheduler parameters, recall direction, or timezone."
     :schema s/study-settings-updated-event}}

   :read-models
   {:lemma/profiles
    {:description "Active Polish Lemma Profiles indexed by rank and search text."
     :consumes events/types
     :version 1
     :schema s/profile-state}

    :lemma/study-schedules
    {:description "Per-account FSRS-6 scheduling state for directional Polish Lemma Study Cards."
     :consumes events/schedule-types
     :version 1
     :schema s/study-schedule-state}

    :lemma/known-lemmas
    {:description "Per-account Known Lemmas excluded from the Study Queue."
     :consumes events/known-lemma-types
     :version 1
     :schema s/known-lemma-state}

    :lemma/personal-notes
    {:description "Per-account private Personal Notes attached to Lemmas."
     :consumes events/personal-note-types
     :version 1
     :schema s/personal-note-state}

    :lemma/study-settings
    {:description "Per-account FSRS-6 scheduler parameters, recall direction, and timezone."
     :consumes events/study-settings-types
     :version 1
     :schema s/study-settings-state}}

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
     :reads #{:lemma/profiles}}

    :lemma/study-queue
    {:description "Prioritized FSRS-6 Study Queue, interval previews, counts, Known Lemmas, Personal Notes, and settings for the signed-in account."
     :schema s/study-queue-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings}}

    :lemma/study-page
    {:description "Live Datastar Polish Lemma FSRS-6 Study page with recognition and production cards, Personal Notes, contextual Lemma Glimpse, and signed-out prompt."
     :schema s/study-page-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings}}}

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
                     :name "ContextualLemmaLookup"}]}

    :lemma/study-screen
    {:description "Catalogue-backed Polish Lemma FSRS-6 Study screen with configurable recall directions, Pronunciation Clips, Known Lemma controls, private Personal Notes, and contextual Lemma Glimpse."
     :queries #{:lemma/study-page}
     :commands #{:lemma/review-study-card
                 :lemma/set-known-lemma
                 :lemma/set-personal-note
                 :lemma/update-study-settings}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerLemmaStudy"}]}}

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
             {:from [:query :lemma/glance-panel] :to [:screen :lemma/contextual-glance-screen]}]}

    :lemma/study-lifecycle
    {:description "Signed-in learners review directional Study Cards, mark or restore Known Lemmas, edit private Personal Notes, and update FSRS-6 and recall direction settings, projecting into the live Study screen."
     :steps [{:from nil :to [:command :lemma/review-study-card]}
             {:from [:command :lemma/review-study-card] :to [:event :lemma/study-card-reviewed]}
             {:from [:event :lemma/study-card-reviewed] :to [:read-model :lemma/study-schedules]}
             {:from nil :to [:command :lemma/set-known-lemma]}
             {:from [:command :lemma/set-known-lemma] :to [:event :lemma/known-lemma-updated]}
             {:from [:event :lemma/known-lemma-updated] :to [:read-model :lemma/known-lemmas]}
             {:from nil :to [:command :lemma/set-personal-note]}
             {:from [:command :lemma/set-personal-note] :to [:event :lemma/personal-note-updated]}
             {:from [:event :lemma/personal-note-updated] :to [:read-model :lemma/personal-notes]}
             {:from nil :to [:command :lemma/update-study-settings]}
             {:from [:command :lemma/update-study-settings] :to [:event :lemma/study-settings-updated]}
             {:from [:event :lemma/study-settings-updated] :to [:read-model :lemma/study-settings]}
             {:from [:read-model :lemma/profiles] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/study-schedules] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/known-lemmas] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/personal-notes] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/study-settings] :to [:query :lemma/study-page]}
             {:from [:query :lemma/study-page] :to [:screen :lemma/study-screen]}]}}})

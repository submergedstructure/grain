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
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing}
     :produces #{:lemma/study-card-reviewed :lemma/study-caught-up-reached}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "ReviewStudyCard"}]}

    :lemma/set-known-lemma
    {:description "Mark or restore a Polish Lemma as a Known Lemma for the signed-in account."
     :schema s/set-known-lemma-command
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing}
     :produces #{:lemma/known-lemma-updated :lemma/study-caught-up-reached}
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
    {:description "Update per-account learner preferences and FSRS-6 scheduler parameters, recall direction, timezone, and daily new-card limit."
     :schema s/update-study-settings-command
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
     :produces #{:lemma/study-settings-updated :lemma/study-caught-up-reached}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "UpdateStudySettings"}]}

    :lemma/set-card-back-details-preference
    {:description "Persist the signed-in learner's sticky inline card-back extra-details expanded/collapsed preference."
     :schema s/set-card-back-details-preference-command
     :reads #{:lemma/study-settings}
     :produces #{:lemma/study-settings-updated}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "SetCardBackDetailsPreference"}]}

    :lemma/request-extra-new-cards
    {:description "Grant an explicit same-day batch of extra new Study Cards beyond the daily new-card limit."
     :schema s/request-extra-new-cards-command
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
     :produces #{:lemma/extra-new-cards-requested :lemma/study-caught-up-reached}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "RequestExtraNewCards"}]}

    :lemma/request-review-ahead
    {:description "Unlock an optional same-day review-ahead batch of Study Cards due within the lookahead window."
     :schema s/request-review-ahead-command
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
     :produces #{:lemma/review-ahead-requested :lemma/study-caught-up-reached}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "RequestReviewAhead"}]}

    :lemma/migrate-study-preview
    {:description "Conservatively migrate signed-out Study preview reviews, Known Lemma marks, and recall direction into the signed-in account without overwriting existing progress."
     :schema s/migrate-study-preview-command
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings :lemma/study-pacing}
     :produces #{:lemma/study-card-reviewed :lemma/known-lemma-updated :lemma/study-settings-updated :lemma/study-caught-up-reached}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "MigrateStudyPreview"}]}

    :lemma/erase-account-data
    {:description "Erase live study projections for a permanently deleted learner account."
     :schema s/erase-account-data-command
     :reads #{:lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream}
     :produces #{:lemma/account-data-erased}
     :grain/allium [{:spec "app.allium"
                     :kind :rule
                     :name "EraseDeletedAccountStudyData"}]}}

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
    {:description "A signed-in learner updated their personal FSRS-6 scheduler parameters, recall direction, timezone, or daily new-card limit."
     :schema s/study-settings-updated-event}

    :lemma/extra-new-cards-requested
    {:description "A signed-in learner requested an explicit same-day batch of extra new Study Cards."
     :schema s/extra-new-cards-requested-event}

    :lemma/review-ahead-requested
    {:description "A signed-in learner unlocked an optional same-day review-ahead batch of Study Cards due soon."
     :schema s/review-ahead-requested-event}

    :lemma/study-caught-up-reached
    {:description "A signed-in learner reached an 'All caught up for today' milestone in their Study Stream."
     :schema s/study-caught-up-reached-event}

    :lemma/account-data-erased
    {:description "Live study projections were erased for a permanently deleted learner account."
     :schema s/account-data-erased-event}}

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
    {:description "Per-account FSRS-6 scheduler parameters, recall direction, timezone, and daily new-card limit."
     :consumes events/study-settings-types
     :version 1
     :schema s/study-settings-state}

    :lemma/study-pacing
    {:description "Per-account same-day extra-new and review-ahead study pacing allowances."
     :consumes events/study-pacing-types
     :version 1
     :schema s/study-pacing-state}

    :lemma/study-stream
    {:description "Per-account UTC-day chronological Study Stream entries including completed cards, caught-up milestones, and continuation requests."
     :consumes events/study-stream-types
     :version 1
     :schema s/study-stream-state}}

   :todo-processors
   {:lemma/erase-deleted-account-data
    {:description "Erase live study projections when a learner permanently deletes their account."
     :subscribes #{:user/deleted}
     :reads #{}
     :produces #{:lemma/erase-account-data}}}

   :queries
   {:lemma/browse
    {:description "Browse active Lemma Profiles ordered by everyday frequency rank, with live study status for signed-in learners."
     :schema s/browse-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings}}

    :lemma/search
    {:description "Search active Lemma Profiles by headword, Surface Form or Core/Extended English gloss, with live study status for signed-in learners."
     :schema s/search-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings}}

    :lemma/profile
    {:description "Fetch a full active Lemma Profile by stable slug, with live study status and private Personal Note for signed-in learners."
     :schema s/profile-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings}}

    :lemma/catalogue-page
    {:description "Render the continuous-scroll Polish Lemma browse and lookup page with signed-in study status badges and inline Known Lemma toggles."
     :schema s/catalogue-page-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/study-settings}}

    :lemma/profile-page
    {:description "Render the full Lemma Profile page with signed-in study status detail, Known Lemma toggle, and private Personal Note editor."
     :schema s/profile-page-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings}}

    :lemma/inflection-guide
    {:description "Return structured Polish Inflection Guide tabs, class targets, and resolved tab/highlight selection."
     :schema s/inflection-guide-query
     :reads #{}}

    :lemma/inflection-guide-page
    {:description "Render the public five-tab Polish Inflection Guide page with shareable tab and highlighted Inflection Class deep links."
     :schema s/inflection-guide-query
     :reads #{}}

    :lemma/glossary
    {:description "Return curated four-category Learner Glossary entries, filtered matches, and resolved direct-entry focus."
     :schema s/glossary-query
     :reads #{}}

    :lemma/glossary-page
    {:description "Render the public four-category Learner Glossary page with instant search, category filtering, and direct shareable entry URLs."
     :schema s/glossary-query
     :reads #{}}

    :lemma/landing
    {:description "Return the 1..1,000 KWJP100 cumulative corpus coverage curve and milestone highlights for the public landing page."
     :schema s/landing-page-query
     :reads #{:lemma/profiles}}

    :lemma/landing-page
    {:description "Render the public landing page at / for signed-out visitors (with the 1..1,000 KWJP100 coverage graph, learning method, conceptual forgetting curve, and in-context glossary triggers) while gating signed-in learners straight to /study."
     :schema s/landing-page-query
     :reads #{:lemma/profiles}}

    :lemma/study-queue
    {:description "Prioritized FSRS-6 Study Queue, calendar-day Study Stream, caught-up milestones, daily pacing, study-ahead status, progress breakdown, rolling milestone forecast, Known Lemmas, Personal Notes, and Learner settings for the signed-in account."
     :schema s/study-queue-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream}}

    :lemma/study-page
    {:description "Live Datastar Polish Lemma FSRS-6 calendar-day Study Stream page with persistent caught-up milestones, continuation and return section titles, varied card transitions, locked scroll-back history, jump-to-current popover, daily pacing, study-ahead controls, rolling milestone forecast, Learner settings, recognition and production cards, Personal Notes, direct Lemma Profile links, interactive signed-out preview, and conservative sign-in migration."
     :schema s/study-page-query
     :reads #{:lemma/profiles :lemma/study-schedules :lemma/known-lemmas :lemma/personal-notes :lemma/study-settings :lemma/study-pacing :lemma/study-stream}}}

   :screens
   {:lemma/catalogue-screen
    {:description "Continuous-scroll ranked Polish Lemma browse and multi-match lookup screen with inline Pronunciation Clip playback and signed-in study status badges and Known Lemma toggles."
     :queries #{:lemma/catalogue-page}
     :commands #{:lemma/set-known-lemma}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerLemmaReference"}]}

    :lemma/profile-screen
    {:description "Full Polish Lemma Profile reference screen with Pronunciation Clip playback, autoplay control, linked Inflection Class overlay lookup, and signed-in per-direction study status, Known Lemma toggle, and private Personal Note editor."
     :queries #{:lemma/profile-page}
     :commands #{:lemma/set-known-lemma
                 :lemma/set-personal-note}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerLemmaReference"}]}

    :lemma/inflection-guide-screen
    {:description "Public five-tab Polish Inflection Guide screen covering Nouns, Adjectives, Pronouns, Numerals, and Verbs with shareable tab and Inflection Class deep links."
     :queries #{:lemma/inflection-guide-page}
     :commands #{}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerInflectionGuide"}]}

    :lemma/glossary-screen
    {:description "Public four-category Polish Learner Glossary screen with instant search across titles, aliases, Polish grammatical names, and explanations, plus direct shareable per-entry URLs."
     :queries #{:lemma/glossary-page}
     :commands #{}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerGlossary"}]}

    :lemma/landing-screen
    {:description "Public landing page at / featuring the 1..1,000 KWJP100 cumulative corpus coverage graph, daily-practice spaced-repetition method with conceptual forgetting-curve diagram, complementary real-world Polish guidance, in-context Learner Glossary lookup, and zero-friction redirect to Study for signed-in learners."
     :queries #{:lemma/landing-page}
     :commands #{}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerLandingPage"}]}

    :lemma/study-screen
    {:description "Catalogue-backed Polish Lemma FSRS-6 scrollable Study Stream screen with varied card entrance transitions, chronological locked scroll-back history, non-spoiling jump-to-current popover, reachable top controls, interactive signed-out preview, conservative sign-in migration, daily pacing, explicit study-ahead batches, above-stream rolling milestone forecast, configurable recall directions, Pronunciation Clips, Known Lemma controls, private Personal Notes, and direct Lemma Profile links."
     :queries #{:lemma/study-page}
     :commands #{:lemma/review-study-card
                 :lemma/set-known-lemma
                 :lemma/set-personal-note
                 :lemma/update-study-settings
                 :lemma/set-card-back-details-preference
                 :lemma/request-extra-new-cards
                 :lemma/request-review-ahead
                 :lemma/migrate-study-preview}
     :grain/allium [{:spec "app.allium"
                     :kind :surface
                     :name "LearnerLemmaStudy"}]}}

   :flows
   {:lemma/catalogue-lifecycle
    {:description "Operator publishes or retires Lemma Profiles, projecting into Learner lookup and profile screens."
     :steps [{:from nil :to [:command :lemma/publish-profile]}
             {:from [:command :lemma/publish-profile] :to [:event :lemma/profile-published]}
             {:from [:event :lemma/profile-published] :to [:read-model :lemma/profiles]}
             {:from nil :to [:command :lemma/retire-profile]}
             {:from [:command :lemma/retire-profile] :to [:event :lemma/profile-retired]}
             {:from [:event :lemma/profile-retired] :to [:read-model :lemma/profiles]}
             {:from [:read-model :lemma/profiles] :to [:query :lemma/catalogue-page]}
             {:from [:read-model :lemma/study-schedules] :to [:query :lemma/catalogue-page]}
             {:from [:read-model :lemma/known-lemmas] :to [:query :lemma/catalogue-page]}
             {:from [:read-model :lemma/study-settings] :to [:query :lemma/catalogue-page]}
             {:from [:query :lemma/catalogue-page] :to [:screen :lemma/catalogue-screen]}
             {:from [:read-model :lemma/profiles] :to [:query :lemma/profile-page]}
             {:from [:read-model :lemma/study-schedules] :to [:query :lemma/profile-page]}
             {:from [:read-model :lemma/known-lemmas] :to [:query :lemma/profile-page]}
             {:from [:read-model :lemma/personal-notes] :to [:query :lemma/profile-page]}
             {:from [:read-model :lemma/study-settings] :to [:query :lemma/profile-page]}
             {:from [:query :lemma/profile-page] :to [:screen :lemma/profile-screen]}]}

    :lemma/inflection-guide-reference
    {:description "Learners browse the public five-tab Polish Inflection Guide directly or through shareable tab and Inflection Class links."
     :steps [{:from nil :to [:query :lemma/inflection-guide-page]}
             {:from [:query :lemma/inflection-guide-page] :to [:screen :lemma/inflection-guide-screen]}]}

    :lemma/glossary-reference
    {:description "Learners browse and search the public four-category Learner Glossary directly or via shareable per-entry links."
     :steps [{:from nil :to [:query :lemma/glossary-page]}
             {:from [:query :lemma/glossary-page] :to [:screen :lemma/glossary-screen]}]}

    :lemma/landing-entry
    {:description "Signed-out visitors explore the 1..1,000 KWJP100 cumulative corpus coverage graph and learning method at / before jumping into Study Preview or Sign In, while signed-in learners route automatically to Study."
     :steps [{:from [:read-model :lemma/profiles] :to [:query :lemma/landing-page]}
             {:from [:query :lemma/landing-page] :to [:screen :lemma/landing-screen]}]}

    :lemma/study-lifecycle
    {:description "Learners preview Study locally when signed out, conservatively migrate preview progress on sign-in, and review directional Study Cards, pace daily new cards and study-ahead batches, mark or restore Known Lemmas, edit private Personal Notes, and update FSRS-6 and recall direction settings, projecting into the live Study and Reference screens."
     :steps [{:from nil :to [:command :lemma/review-study-card]}
             {:from [:command :lemma/review-study-card] :to [:event :lemma/study-card-reviewed]}
             {:from [:command :lemma/review-study-card] :to [:event :lemma/study-caught-up-reached]}
             {:from [:event :lemma/study-card-reviewed] :to [:read-model :lemma/study-schedules]}
             {:from [:event :lemma/study-card-reviewed] :to [:read-model :lemma/study-pacing]}
             {:from [:event :lemma/study-card-reviewed] :to [:read-model :lemma/study-stream]}
             {:from nil :to [:command :lemma/set-known-lemma]}
             {:from [:command :lemma/set-known-lemma] :to [:event :lemma/known-lemma-updated]}
             {:from [:command :lemma/set-known-lemma] :to [:event :lemma/study-caught-up-reached]}
             {:from [:event :lemma/known-lemma-updated] :to [:read-model :lemma/known-lemmas]}
             {:from [:event :lemma/known-lemma-updated] :to [:read-model :lemma/study-stream]}
             {:from nil :to [:command :lemma/set-personal-note]}
             {:from [:command :lemma/set-personal-note] :to [:event :lemma/personal-note-updated]}
             {:from [:event :lemma/personal-note-updated] :to [:read-model :lemma/personal-notes]}
             {:from nil :to [:command :lemma/update-study-settings]}
             {:from [:command :lemma/update-study-settings] :to [:event :lemma/study-settings-updated]}
             {:from [:command :lemma/update-study-settings] :to [:event :lemma/study-caught-up-reached]}
             {:from nil :to [:command :lemma/set-card-back-details-preference]}
             {:from [:command :lemma/set-card-back-details-preference] :to [:event :lemma/study-settings-updated]}
             {:from [:event :lemma/study-settings-updated] :to [:read-model :lemma/study-settings]}
             {:from nil :to [:command :lemma/request-extra-new-cards]}
             {:from [:command :lemma/request-extra-new-cards] :to [:event :lemma/extra-new-cards-requested]}
             {:from [:command :lemma/request-extra-new-cards] :to [:event :lemma/study-caught-up-reached]}
             {:from [:event :lemma/extra-new-cards-requested] :to [:read-model :lemma/study-pacing]}
             {:from [:event :lemma/extra-new-cards-requested] :to [:read-model :lemma/study-stream]}
             {:from nil :to [:command :lemma/request-review-ahead]}
             {:from [:command :lemma/request-review-ahead] :to [:event :lemma/review-ahead-requested]}
             {:from [:command :lemma/request-review-ahead] :to [:event :lemma/study-caught-up-reached]}
             {:from [:event :lemma/review-ahead-requested] :to [:read-model :lemma/study-pacing]}
             {:from [:event :lemma/review-ahead-requested] :to [:read-model :lemma/study-stream]}
             {:from [:event :lemma/study-caught-up-reached] :to [:read-model :lemma/study-stream]}
             {:from nil :to [:command :lemma/migrate-study-preview]}
             {:from [:command :lemma/migrate-study-preview] :to [:event :lemma/study-card-reviewed]}
             {:from [:command :lemma/migrate-study-preview] :to [:event :lemma/known-lemma-updated]}
             {:from [:command :lemma/migrate-study-preview] :to [:event :lemma/study-settings-updated]}
             {:from [:command :lemma/migrate-study-preview] :to [:event :lemma/study-caught-up-reached]}
             {:from [:read-model :lemma/profiles] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/study-schedules] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/known-lemmas] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/personal-notes] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/study-settings] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/study-pacing] :to [:query :lemma/study-page]}
             {:from [:read-model :lemma/study-stream] :to [:query :lemma/study-page]}
             {:from [:query :lemma/study-page] :to [:screen :lemma/study-screen]}]}

    :lemma/account-erasure-lifecycle
    {:description "Deleting a learner account triggers erasure of their live study projections across all per-account read models."
     :steps [{:from nil :to [:command :lemma/erase-account-data]}
             {:from [:command :lemma/erase-account-data] :to [:event :lemma/account-data-erased]}
             {:from [:event :lemma/account-data-erased] :to [:read-model :lemma/study-schedules]}
             {:from [:event :lemma/account-data-erased] :to [:read-model :lemma/known-lemmas]}
             {:from [:event :lemma/account-data-erased] :to [:read-model :lemma/personal-notes]}
             {:from [:event :lemma/account-data-erased] :to [:read-model :lemma/study-settings]}
             {:from [:event :lemma/account-data-erased] :to [:read-model :lemma/study-pacing]}
             {:from [:event :lemma/account-data-erased] :to [:read-model :lemma/study-stream]}]}}})

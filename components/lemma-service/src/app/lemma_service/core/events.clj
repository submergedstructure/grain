(ns app.lemma-service.core.events
  (:require [ai.obney.grain.event-store-v3.interface :refer [defevent]]
            [app.lemma-service.interface.schemas :as s]))

(defevent :lemma/profile-published
  "An operator published or refreshed a Lemma Profile in the learner catalogue."
  {:schema s/profile-payload})

(defevent :lemma/profile-retired
  "An operator retired a Lemma Profile from the learner catalogue."
  {:schema s/retire-payload})

(defevent :lemma/study-card-reviewed
  "A signed-in learner reviewed a Polish Lemma Study Card and updated its FSRS-6 schedule."
  {:schema s/study-card-reviewed-event})

(defevent :lemma/known-lemma-updated
  "A signed-in learner marked or restored a Known Lemma."
  {:schema s/known-lemma-updated-event})

(defevent :lemma/personal-note-updated
  "A signed-in learner created, edited, or cleared a private Personal Note for a Lemma."
  {:schema s/personal-note-updated-event})

(defevent :lemma/study-settings-updated
  "A signed-in learner updated their personal FSRS-6 scheduler parameters, recall direction, timezone, or daily new-card limit."
  {:schema s/study-settings-updated-event})

(defevent :lemma/extra-new-cards-requested
  "A signed-in learner requested an explicit same-day batch of extra new Study Cards."
  {:schema s/extra-new-cards-requested-event})

(defevent :lemma/review-ahead-requested
  "A signed-in learner unlocked an optional same-day review-ahead batch of Study Cards due soon."
  {:schema s/review-ahead-requested-event})

(defevent :lemma/study-caught-up-reached
  "A signed-in learner reached an 'All caught up for today' milestone in their Study Stream."
  {:schema s/study-caught-up-reached-event})

(defevent :lemma/account-data-erased
  "Live study projections were erased for a permanently deleted learner account."
  {:schema s/account-data-erased-event})

(def types
  "Event types consumed by the active Lemma Profiles read model."
  #{:lemma/profile-published :lemma/profile-retired})

(def schedule-types
  "Event types consumed by the per-account FSRS-6 Study Card schedules read model."
  #{:lemma/study-card-reviewed :lemma/account-data-erased})

(def known-lemma-types
  "Event types consumed by the per-account Known Lemmas read model."
  #{:lemma/known-lemma-updated :lemma/account-data-erased})

(def personal-note-types
  "Event types consumed by the per-account Personal Notes read model."
  #{:lemma/personal-note-updated :lemma/account-data-erased})

(def study-settings-types
  "Event types consumed by the per-account FSRS-6 study settings read model."
  #{:lemma/study-settings-updated :lemma/account-data-erased})

(def study-pacing-request-types
  "Event types emitted by study-ahead pacing commands for CAS checks."
  #{:lemma/extra-new-cards-requested :lemma/review-ahead-requested})

(def study-pacing-types
  "Event types consumed by the per-account same-day study pacing read model."
  #{:lemma/extra-new-cards-requested :lemma/review-ahead-requested :lemma/study-card-reviewed :lemma/account-data-erased})

(def study-stream-types
  "Event types consumed by the per-account calendar-day Study Stream read model."
  #{:lemma/study-card-reviewed
    :lemma/known-lemma-updated
    :lemma/study-caught-up-reached
    :lemma/extra-new-cards-requested
    :lemma/review-ahead-requested
    :lemma/account-data-erased})

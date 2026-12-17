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
  "A signed-in learner updated their personal FSRS-6 scheduler parameters, recall direction, or timezone."
  {:schema s/study-settings-updated-event})

(def types
  "Event types consumed by the active Lemma Profiles read model."
  #{:lemma/profile-published :lemma/profile-retired})

(def schedule-types
  "Event types consumed by the per-account FSRS-6 Study Card schedules read model."
  #{:lemma/study-card-reviewed})

(def known-lemma-types
  "Event types consumed by the per-account Known Lemmas read model."
  #{:lemma/known-lemma-updated})

(def personal-note-types
  "Event types consumed by the per-account Personal Notes read model."
  #{:lemma/personal-note-updated})

(def study-settings-types
  "Event types consumed by the per-account FSRS-6 study settings read model."
  #{:lemma/study-settings-updated})

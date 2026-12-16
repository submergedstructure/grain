(ns app.lemma-service.core.events
  (:require [ai.obney.grain.event-store-v3.interface :refer [defevent]]
            [app.lemma-service.interface.schemas :as s]))

(defevent :lemma/profile-published
  "An operator published or refreshed a Lemma Profile in the learner catalogue."
  {:schema s/profile-payload})

(defevent :lemma/profile-retired
  "An operator retired a Lemma Profile from the learner catalogue."
  {:schema s/retire-payload})

(def types
  "All event types owned by the lemma service."
  #{:lemma/profile-published :lemma/profile-retired})

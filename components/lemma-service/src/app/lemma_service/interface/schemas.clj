(ns app.lemma-service.interface.schemas
  (:require [ai.obney.grain.schema-util.interface :refer [defschemas]]))

(def non-empty-string
  "Non-blank text."
  [:and :string
   [:re {:error/message "Value must contain at least one non-whitespace character."}
    #"\S"]])

(def slug
  "Stable URL identifier for a Lemma Profile."
  [:and :string
   [:re {:error/message "Use 1 to 120 non-whitespace characters without slashes."}
    #"\A[^\s/]{1,120}\z"]])

(def learner-pos
  "Meaningful learner-facing part of speech."
  [:enum
   :verb :noun :adjective :adverb :preposition :pronoun
   :conjunction :particle :numeral :interjection :expression])

(def verb-aspect
  "Grammatical aspect for Polish verbs."
  [:enum :imperfective :perfective :biaspectual])

(def noun-gender
  "Grammatical gender for Polish nouns."
  [:enum :masculine-personal :masculine-animate :masculine-inanimate :feminine :neuter])

(def connection-kind
  "Type of structured cross-Lemma connection."
  [:enum :aspect-partner :confusable-contrast :fixed-expression])

(def usage-pattern
  "Short everyday Polish usage pattern or collocation paired with an English gloss."
  [:map
   [:polish :lemma/non-empty-string]
   [:english :lemma/non-empty-string]])

(def sense
  "One distinct meaning and grammatical role of a Lemma (Core Sense or Extended Sense)."
  [:map
   [:pos :lemma/learner-pos]
   [:gloss :lemma/non-empty-string]
   [:when-to-use :lemma/non-empty-string]
   [:patterns [:vector {:min 1 :max 2} :lemma/usage-pattern]]
   [:register {:optional true} [:maybe :lemma/non-empty-string]]])

(def grammar-essentials
  "POS-tailored Polish grammar essentials for A1-B2 learners."
  [:map
   [:verb-aspect {:optional true} [:maybe :lemma/verb-aspect]]
   [:aspect-partner {:optional true} [:maybe :lemma/non-empty-string]]
   [:reflexive-note {:optional true} [:maybe :lemma/non-empty-string]]
   [:government {:optional true} [:maybe :lemma/non-empty-string]]
   [:noun-gender {:optional true} [:maybe :lemma/noun-gender]]
   [:number-note {:optional true} [:maybe :lemma/non-empty-string]]
   [:structural-note {:optional true} [:maybe :lemma/non-empty-string]]])

(def surface-form
  "Frequent inflected or variant Surface Form paired with corpus frequency and plain-English label."
  [:map
   [:form :lemma/non-empty-string]
   [:frequency [:int {:min 0}]]
   [:label :lemma/non-empty-string]])

(def lemma-connection
  "Structured cross-Lemma reference for aspect partners, confusable contrasts and fixed expressions."
  [:map
   [:kind :lemma/connection-kind]
   [:display :lemma/non-empty-string]
   [:target-lemma :lemma/non-empty-string]
   [:in-catalogue :boolean]
   [:target-slug {:optional true} [:maybe :lemma/slug]]
   [:note {:optional true} [:maybe :lemma/non-empty-string]]])

(def profile-payload
  "Validated Lemma Profile payload for operator publishing and stored publication events."
  [:map
   [:slug :lemma/slug]
   [:lemma :lemma/non-empty-string]
   [:rank [:int {:min 1}]]
   [:summary :lemma/non-empty-string]
   [:senses [:vector {:min 1} :lemma/sense]]
   [:extended-senses {:optional true} [:vector :lemma/sense]]
   [:grammar :lemma/grammar-essentials]
   [:pitfall {:optional true} [:maybe :lemma/non-empty-string]]
   [:surface-forms [:vector {:min 1 :max 6} :lemma/surface-form]]
   [:connections {:optional true} [:vector :lemma/connection]]])

(def retire-payload
  "Payload identifying a Lemma Profile to retire from the learner catalogue."
  [:map [:slug :lemma/slug]])

(def profile-state
  "Projected state per Lemma Profile in the keyed read model."
  [:map
   [:slug :lemma/slug]
   [:lemma :lemma/non-empty-string]
   [:rank [:int {:min 1}]]
   [:summary :lemma/non-empty-string]
   [:senses [:vector {:min 1} :lemma/sense]]
   [:extended-senses [:vector :lemma/sense]]
   [:grammar :lemma/grammar-essentials]
   [:pitfall {:optional true} [:maybe :lemma/non-empty-string]]
   [:surface-forms [:vector {:min 1 :max 6} :lemma/surface-form]]
   [:connections [:vector :lemma/connection]]
   [:active :boolean]
   [:folded-lemma :lemma/non-empty-string]
   [:search-text :lemma/non-empty-string]
   [:revision :uuid]])

(def browse-query
  "Inputs for ranked browsing of active Lemma Profiles."
  [:map
   [:page {:optional true} [:int {:min 1}]]
   [:limit {:optional true} [:int {:min 1 :max 100}]]])

(def search-query
  "Inputs for looking up Lemmas by headword, Surface Form or English gloss."
  [:map
   [:q {:optional true} :string]
   [:page {:optional true} [:int {:min 1}]]
   [:limit {:optional true} [:int {:min 1 :max 100}]]])

(def profile-query
  "Inputs for reading a single Lemma Profile by slug."
  [:map [:slug :lemma/non-empty-string]])

(def catalogue-page-query
  "Inputs for the Datastar ranked browse and lookup page."
  [:map
   [:q {:optional true} :string]
   [:page {:optional true} [:int {:min 1}]]])

(def profile-page-query
  "Inputs for the Datastar Lemma Profile page."
  [:map
   [:slug :lemma/non-empty-string]
   [:return-to {:optional true} [:maybe :string]]])

(def glance-query
  "Inputs for reading a compact contextual glanceable summary for an active Lemma Profile."
  [:map [:slug :lemma/non-empty-string]])

(def glance-panel-query
  "Inputs for the Datastar contextual glanceable summary fragment with optional full expansion."
  [:map
   [:slug :lemma/non-empty-string]
   [:expanded {:optional true} [:maybe :boolean]]
   [:return-to {:optional true} [:maybe :string]]
   [:back-slug {:optional true} [:maybe :string]]])

(defschemas schemas
  {:lemma/non-empty-string non-empty-string
   :lemma/slug slug
   :lemma/learner-pos learner-pos
   :lemma/verb-aspect verb-aspect
   :lemma/noun-gender noun-gender
   :lemma/connection-kind connection-kind
   :lemma/usage-pattern usage-pattern
   :lemma/sense sense
   :lemma/grammar-essentials grammar-essentials
   :lemma/surface-form surface-form
   :lemma/connection lemma-connection
   :lemma/profile-payload profile-payload
   :lemma/publish-profile profile-payload
   :lemma/retire-profile retire-payload
   :lemma/browse browse-query
   :lemma/search search-query
   :lemma/profile profile-query
   :lemma/glance glance-query
   :lemma/catalogue-page catalogue-page-query
   :lemma/profile-page profile-page-query
   :lemma/glance-panel glance-panel-query})

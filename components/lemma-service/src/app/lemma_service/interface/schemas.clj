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

(def example-sentence
  "Self-contained Polish Example Sentence with marked target Lemma span(s) paired with its full English translation."
  [:map
   [:polish :lemma/non-empty-string]
   [:english :lemma/non-empty-string]])

(def sense
  "One distinct meaning and grammatical role of a Lemma (Core Sense or Extended Sense)."
  [:map
   [:pos :lemma/learner-pos]
   [:gloss :lemma/non-empty-string]
   [:when-to-use :lemma/non-empty-string]
   [:patterns [:vector {:min 1 :max 2} :lemma/example-sentence]]
   [:register {:optional true} [:maybe :lemma/non-empty-string]]])

(def inflection-tab
  "Canonical tab identifier in the five-tab Polish Inflection Guide."
  [:enum :nouns :adjectives :pronouns :numerals :verbs])

(def inflection-class-id
  "Canonical Polish Inflection Class target identifier or unlinked :invariable marker."
  [:enum
   :noun-masc-personal
   :noun-masc-personal-a
   :noun-masc-animate
   :noun-masc-inanimate
   :noun-fem-a
   :noun-fem-i
   :noun-fem-consonant
   :noun-neut-o-e
   :noun-neut-e-nasal
   :noun-neut-um
   :noun-plural-only
   :adj-hard
   :adj-velar
   :adj-soft
   :pron-personal
   :pron-personal-ja-ty
   :pron-personal-on-ona-ono
   :pron-personal-pl
   :pron-reflexive
   :pron-possessive
   :pron-demonstrative
   :pron-interrogative-relative
   :pron-indefinite-negative
   :num-jeden
   :num-dwa
   :num-trzy-cztery
   :num-piec-plus
   :num-sto-plus
   :verb-conj-1
   :verb-conj-2
   :verb-conj-3-am
   :verb-conj-3-em
   :verb-irregular-byc
   :verb-irregular-jesc
   :verb-irregular-wiedziec
   :verb-irregular-dac
   :verb-irregular-isc
   :invariable])

(def inflection-class-entry
  "One Inflection Class assignment for an inflecting Lemma (optionally scoped to a Core Sense POS)."
  [:map
   [:class :lemma/inflection-class-id]
   [:pos {:optional true} [:maybe :lemma/learner-pos]]])

(def verb-principal-parts
  "Diagnostic conjugated forms shown for a Polish verb Lemma."
  [:map
   [:non-past-1sg :lemma/non-empty-string]
   [:non-past-2sg :lemma/non-empty-string]
   [:past-3sg-masc {:optional true} [:maybe :lemma/non-empty-string]]
   [:imperative-2sg {:optional true} [:maybe :lemma/non-empty-string]]])

(def grammar-essentials
  "POS-tailored Polish grammar essentials for A1-B2 learners."
  [:map
   [:verb-aspect {:optional true} [:maybe :lemma/verb-aspect]]
   [:aspect-partner {:optional true} [:maybe :lemma/non-empty-string]]
   [:reflexive-note {:optional true} [:maybe :lemma/non-empty-string]]
   [:government {:optional true} [:maybe :lemma/non-empty-string]]
   [:noun-gender {:optional true} [:maybe :lemma/noun-gender]]
   [:number-note {:optional true} [:maybe :lemma/non-empty-string]]
   [:structural-note {:optional true} [:maybe :lemma/non-empty-string]]
   [:inflection-classes {:optional true} [:maybe [:vector :lemma/inflection-class-entry]]]
   [:principal-parts {:optional true} [:maybe :lemma/verb-principal-parts]]
   [:inflection-note {:optional true} [:maybe :lemma/non-empty-string]]])

(def surface-form
  "Everyday inflected or variant Surface Form paired with a plain-English label and optional legacy frequency count."
  [:map
   [:form :lemma/non-empty-string]
   [:frequency {:optional true} [:maybe [:int {:min 0}]]]
   [:label :lemma/non-empty-string]])

(def cumulative-coverage
  "Optional cumulative corpus coverage percentage (0 to 100) for ranks 1..n in the KWJP100 distribution."
  [:and [:or :double :int] [:>= 0] [:<= 100]])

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
   [:cumulative-coverage {:optional true} [:maybe :lemma/cumulative-coverage]]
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
   [:cumulative-coverage {:optional true} [:maybe :lemma/cumulative-coverage]]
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
  "Inputs for the Datastar continuous-scroll ranked browse and lookup page."
  [:map
   [:q {:optional true} :string]
   [:loaded {:optional true} [:int {:min 1 :max 10000}]]
   [:batch-size {:optional true} [:int {:min 1 :max 100}]]])

(def profile-page-query
  "Inputs for the Datastar Lemma Profile page."
  [:map
   [:slug :lemma/non-empty-string]
   [:return-to {:optional true} [:maybe :string]]])

(def inflection-guide-query
  "Inputs for the public five-tab Polish Inflection Guide data query and Datastar page."
  [:map
   [:tab {:optional true} [:maybe :string]]
   [:class {:optional true} [:maybe :string]]])

(def glossary-category
  "Canonical category identifier in the four-category Polish Learner Glossary."
  [:enum
   :parts-of-speech-and-meaning
   :cases-and-gender
   :verbs-and-inflection
   :study-and-spaced-repetition])

(def glossary-query
  "Inputs for the public four-category Learner Glossary data query and Datastar page."
  [:map
   [:entry {:optional true} [:maybe :string]]
   [:category {:optional true} [:maybe :string]]
   [:q {:optional true} [:maybe :string]]])

(def landing-page-query
  "Inputs for the public landing page and 1..1,000 KWJP100 cumulative corpus coverage curve query."
  [:map
   [:max-rank {:optional true} [:int {:min 1 :max 1000}]]])

;; --- Polish Lemma Spaced Repetition Schemas ---

(def study-direction
  "Directional recall mode for a catalogue-backed Study Card."
  [:enum :pl-to-en :en-to-pl])

(def recall-direction-mode
  "Per-account recall direction preference for the Study Queue."
  [:enum :pl-to-en :en-to-pl :both])

(def timezone-id
  "IANA timezone identifier used for local calendar day boundaries."
  [:and [:string {:min 1 :max 80}]
   [:re {:error/message "Timezone must be a non-empty IANA timezone identifier."}
    #"\A[A-Za-z0-9_./+-]{1,80}\z"]])

(def local-day
  "ISO-8601 local calendar date string (YYYY-MM-DD)."
  [:and :string
   [:re {:error/message "Local day must use YYYY-MM-DD format."}
    #"\A\d{4}-\d{2}-\d{2}\z"]])

(def personal-note-text
  "Non-blank plain-text private Personal Note attached to a Lemma (up to 1,000 characters)."
  [:and [:string {:min 1 :max 1000}]
   [:re {:error/message "Personal note must contain non-whitespace text."}
    #"\S"]])

(def study-rating
  "FSRS-6 four-grade recall rating."
  [:enum :again :hard :good :easy])

(def fsrs-state
  "FSRS-6 card scheduling state."
  [:enum :new :learning :review :relearning])

(def fsrs-weights
  "Official FSRS-6 21-weight parameter vector."
  [:vector {:min 21 :max 21} [:or :double :int]])

(def review-study-card-command
  "Input schema for recording an FSRS-6 review on a catalogue-backed Study Card."
  [:map
   [:slug :lemma/slug]
   [:rating :lemma/study-rating]
   [:direction {:optional true} :lemma/study-direction]])

(def known-lemma-source
  "UI or command origin for marking or restoring a Known Lemma."
  [:enum :study :reference :profile :known-lemmas-modal])

(def set-known-lemma-command
  "Input schema for marking or restoring a Known Lemma for the signed-in account."
  [:map
   [:slug :lemma/slug]
   [:known :boolean]
   [:source {:optional true} :lemma/known-lemma-source]
   [:direction {:optional true} :lemma/study-direction]])

(def set-personal-note-command
  "Input schema for creating, editing, or clearing a private Personal Note for a Lemma."
  [:map
   [:slug :lemma/slug]
   [:note [:maybe :string]]])

(def update-study-settings-command
  "Input schema for updating per-account FSRS-6 scheduler parameters, recall direction, timezone, and daily new-card limit."
  [:map
   [:request-retention [:and [:or :double :int] [:> 0] [:< 1]]]
   [:maximum-interval [:and :int [:> 0]]]
   [:weights {:optional true} [:maybe :lemma/fsrs-weights]]
   [:reset-weights {:optional true} :boolean]
   [:recall-direction {:optional true} :lemma/recall-direction-mode]
   [:timezone {:optional true} [:maybe :lemma/timezone-id]]
   [:daily-new-limit {:optional true} [:int {:min 0}]]])

(def set-card-back-details-preference-command
  "Input schema for persisting a signed-in learner's sticky inline card-back extra-details preference."
  [:map
   [:expand-card-back-details :boolean]])

(def request-extra-new-cards-command
  "Input schema for granting an explicit same-day batch of extra new Study Cards."
  [:map
   [:batch-size {:optional true} [:int {:min 1 :max 100}]]
   [:timezone {:optional true} [:maybe :lemma/timezone-id]]])

(def request-review-ahead-command
  "Input schema for unlocking an optional same-day review-ahead batch of Study Cards due soon."
  [:map
   [:window-hours {:optional true} [:int {:min 1 :max 168}]]
   [:batch-size {:optional true} [:int {:min 1 :max 100}]]
   [:timezone {:optional true} [:maybe :lemma/timezone-id]]])

(def preview-review
  "One locally recorded Study Card review from a signed-out Study preview."
  [:map
   [:slug :lemma/slug]
   [:direction :lemma/study-direction]
   [:rating :lemma/study-rating]
   [:reviewed-at-ms :int]])

(def preview-known-event
  "One locally recorded Study-view Already know action from a signed-out Study preview."
  [:map
   [:slug :lemma/slug]
   [:direction :lemma/study-direction]
   [:at-ms :int]])

(def preview-extra-new-request
  "One locally recorded Study extra new cards request from a signed-out Study preview."
  [:map
   [:at-ms :int]
   [:batch-size [:int {:min 1 :max 100}]]])

(def migrate-study-preview-command
  "Input schema for conservatively migrating signed-out Study preview activity into the signed-in account."
  [:map
   [:reviews {:optional true} [:vector {:max 200} :lemma/preview-review]]
   [:known-slugs {:optional true} [:vector {:max 200} :lemma/slug]]
   [:known-events {:optional true} [:vector {:max 200} :lemma/preview-known-event]]
   [:recall-direction {:optional true} :lemma/recall-direction-mode]
   [:recall-direction-chosen {:optional true} :boolean]
   [:expand-card-back-details {:optional true} :boolean]
   [:expand-card-back-details-chosen {:optional true} :boolean]
   [:timezone {:optional true} [:maybe :lemma/timezone-id]]])

(def study-queue-query
  "Input schema for the signed-in account's prioritized FSRS-6 Study Queue data query."
  [:map
   [:now-ms {:optional true} :int]
   [:timezone {:optional true} [:maybe :lemma/timezone-id]]])

(def study-page-query
  "Input schema for the Datastar Polish Lemma Study page, including optional local preview state when signed out."
  [:map
   [:now-ms {:optional true} :int]
   [:timezone {:optional true} [:maybe :lemma/timezone-id]]
   [:preview-reviews {:optional true} [:vector {:max 200} :lemma/preview-review]]
   [:preview-known-slugs {:optional true} [:vector {:max 200} :lemma/slug]]
   [:preview-known-events {:optional true} [:vector {:max 200} :lemma/preview-known-event]]
   [:preview-extra-new-requests {:optional true} [:vector {:max 50} :lemma/preview-extra-new-request]]
   [:preview-recall-direction {:optional true} :lemma/recall-direction-mode]
   [:preview-expand-card-back-details {:optional true} :boolean]
   [:preview-extra-new {:optional true} [:int {:min 0 :max 200}]]
   [:preview-synced {:optional true} :boolean]])

(def study-card-reviewed-event
  "Stored event payload after advancing a learner's FSRS-6 schedule for a Study Card."
  [:map
   [:user-id :uuid]
   [:slug :lemma/slug]
   [:direction :lemma/study-direction]
   [:rating :lemma/study-rating]
   [:fsrs-version [:= 6]]
   [:state :lemma/fsrs-state]
   [:step [:maybe :int]]
   [:stability [:or :double :int]]
   [:difficulty [:or :double :int]]
   [:elapsed-days :int]
   [:scheduled-days :int]
   [:reps :int]
   [:lapses :int]
   [:due-ms :int]
   [:last-repeat-ms :int]
   [:reviewed-at-ms :int]
   [:review-ahead {:optional true} :boolean]])

(def known-lemma-updated-event
  "Stored event payload when a learner marks or restores a Known Lemma."
  [:map
   [:user-id :uuid]
   [:slug :lemma/slug]
   [:known :boolean]
   [:source {:optional true} :lemma/known-lemma-source]
   [:direction {:optional true} :lemma/study-direction]
   [:updated-at-ms :int]])

(def personal-note-updated-event
  "Stored event payload when a learner creates, edits, or clears a private Personal Note for a Lemma."
  [:map
   [:user-id :uuid]
   [:slug :lemma/slug]
   [:note [:maybe :lemma/personal-note-text]]
   [:updated-at-ms :int]])

(def study-settings-updated-event
  "Stored event payload when a learner updates FSRS-6 scheduler parameters, recall direction, timezone, daily new-card limit, or card-back extra-details preference."
  [:map
   [:user-id :uuid]
   [:request-retention [:or :double :int]]
   [:maximum-interval :int]
   [:weights :lemma/fsrs-weights]
   [:recall-direction {:optional true} :lemma/recall-direction-mode]
   [:timezone {:optional true} [:maybe :lemma/timezone-id]]
   [:daily-new-limit {:optional true} [:int {:min 0}]]
   [:expand-card-back-details {:optional true} :boolean]
   [:updated-at-ms :int]])

(def extra-new-cards-requested-event
  "Stored event payload when a learner requests an explicit same-day batch of extra new Study Cards."
  [:map
   [:user-id :uuid]
   [:local-day :lemma/local-day]
   [:batch-size [:int {:min 1 :max 100}]]
   [:requested-at-ms :int]])

(def review-ahead-requested-event
  "Stored event payload when a learner unlocks an optional same-day review-ahead batch."
  [:map
   [:user-id :uuid]
   [:local-day :lemma/local-day]
   [:started-at-ms :int]
   [:until-ms :int]
   [:batch-size [:int {:min 1 :max 100}]]])

(def study-caught-up-reached-event
  "Stored event payload when a learner reaches an 'All caught up for today' milestone."
  [:map
   [:user-id :uuid]
   [:local-day :lemma/local-day]
   [:reached-at-ms :int]
   [:effective-daily-new-limit [:int {:min 0}]]
   [:new-introduced-today [:int {:min 0}]]
   [:buried-count [:int {:min 0}]]
   [:next-due-ms [:maybe :int]]
   [:can-study-extra-new :boolean]
   [:review-ahead-available [:int {:min 0}]]
   [:extra-new-batch-size [:int {:min 1}]]
   [:review-ahead-batch-size [:int {:min 1}]]
   [:review-ahead-window-hours [:int {:min 1}]]
   [:summary :lemma/non-empty-string]])

(def erase-account-data-command
  "Input schema for erasing live study projections belonging to a deleted learner account."
  [:map
   [:user-id :uuid]])

(def account-data-erased-event
  "Stored event payload when live study projections are erased for a permanently deleted account."
  [:map
   [:user-id :uuid]
   [:schedule-keys [:vector [:tuple :lemma/slug :lemma/study-direction]]]
   [:known-slugs [:vector :lemma/slug]]
   [:note-slugs [:vector :lemma/slug]]
   [:stream-days {:optional true} [:vector :lemma/local-day]]
   [:has-settings :boolean]
   [:has-pacing :boolean]
   [:erased-at-ms :int]])

(def study-schedule-state
  "Projected per-account FSRS-6 scheduling state for one directional Study Card."
  [:map
   [:user-id :uuid]
   [:slug :lemma/slug]
   [:direction :lemma/study-direction]
   [:fsrs-version :int]
   [:state :lemma/fsrs-state]
   [:step [:maybe :int]]
   [:stability [:or :double :int]]
   [:difficulty [:or :double :int]]
   [:elapsed-days :int]
   [:scheduled-days :int]
   [:reps :int]
   [:lapses :int]
   [:due-ms :int]
   [:last-repeat-ms :int]
   [:first-reviewed-ms :int]
   [:erased {:optional true} :boolean]
   [:revision :uuid]])

(def known-lemma-state
  "Projected per-account Known Lemma state for one Lemma."
  [:map
   [:user-id :uuid]
   [:slug :lemma/slug]
   [:known :boolean]
   [:updated-at-ms :int]
   [:revision :uuid]])

(def personal-note-state
  "Projected per-account private Personal Note state for one Lemma."
  [:map
   [:user-id :uuid]
   [:slug :lemma/slug]
   [:note [:maybe :lemma/personal-note-text]]
   [:updated-at-ms :int]
   [:revision :uuid]])

(def study-settings-state
  "Projected per-account FSRS-6 scheduler parameters, recall direction, timezone, daily new-card limit, and card-back extra-details preference."
  [:map
   [:user-id :uuid]
   [:request-retention [:or :double :int]]
   [:maximum-interval :int]
   [:weights :lemma/fsrs-weights]
   [:recall-direction :lemma/recall-direction-mode]
   [:timezone :lemma/timezone-id]
   [:daily-new-limit [:int {:min 0}]]
   [:expand-card-back-details :boolean]
   [:erased {:optional true} :boolean]
   [:updated-at-ms :int]
   [:revision :uuid]])

(def study-pacing-state
  "Projected per-account same-day extra-new and review-ahead pacing allowances."
  [:map
   [:user-id :uuid]
   [:local-day [:maybe :lemma/local-day]]
   [:extra-new-allowance [:int {:min 0}]]
   [:review-ahead-started-ms [:maybe :int]]
   [:review-ahead-until-ms [:maybe :int]]
   [:review-ahead-remaining [:int {:min 0}]]
   [:review-ahead-completed [:set [:tuple :lemma/slug :lemma/study-direction]]]
   [:request-revision [:maybe :uuid]]
   [:revision :uuid]])

(def study-stream-entry-kind
  "Chronological entry kind stored inside a learner's UTC-day Study Stream bucket."
  [:enum :review :known :caught-up :extra-new :review-ahead])

(def study-stream-entry
  "One chronological Study Stream event entry stored per account and UTC day."
  [:map
   [:id :uuid]
   [:kind :lemma/study-stream-entry-kind]
   [:at-ms :int]
   [:slug {:optional true} :lemma/slug]
   [:direction {:optional true} :lemma/study-direction]
   [:rating {:optional true} :lemma/study-rating]
   [:review-ahead {:optional true} :boolean]
   [:batch-size {:optional true} [:int {:min 1}]]
   [:window-hours {:optional true} [:int {:min 1}]]
   [:effective-daily-new-limit {:optional true} [:int {:min 0}]]
   [:new-introduced-today {:optional true} [:int {:min 0}]]
   [:buried-count {:optional true} [:int {:min 0}]]
   [:next-due-ms {:optional true} [:maybe :int]]
   [:can-study-extra-new {:optional true} :boolean]
   [:review-ahead-available {:optional true} [:int {:min 0}]]
   [:extra-new-batch-size {:optional true} [:int {:min 1}]]
   [:review-ahead-batch-size {:optional true} [:int {:min 1}]]
   [:review-ahead-window-hours {:optional true} [:int {:min 1}]]
   [:summary {:optional true} :lemma/non-empty-string]])

(def study-stream-state
  "Projected chronological Study Stream entries for one account and UTC day."
  [:map
   [:user-id :uuid]
   [:utc-day :lemma/local-day]
   [:entries [:vector :lemma/study-stream-entry]]
   [:revision :uuid]])

(defschemas schemas
  {:lemma/non-empty-string non-empty-string
   :lemma/slug slug
   :lemma/learner-pos learner-pos
   :lemma/verb-aspect verb-aspect
   :lemma/noun-gender noun-gender
   :lemma/connection-kind connection-kind
   :lemma/example-sentence example-sentence
   :lemma/sense sense
   :lemma/inflection-tab inflection-tab
   :lemma/inflection-class-id inflection-class-id
   :lemma/inflection-class-entry inflection-class-entry
   :lemma/verb-principal-parts verb-principal-parts
   :lemma/grammar-essentials grammar-essentials
   :lemma/surface-form surface-form
   :lemma/cumulative-coverage cumulative-coverage
   :lemma/connection lemma-connection
   :lemma/profile-payload profile-payload
   :lemma/publish-profile profile-payload
   :lemma/retire-profile retire-payload
   :lemma/browse browse-query
   :lemma/search search-query
   :lemma/profile profile-query
   :lemma/catalogue-page catalogue-page-query
   :lemma/profile-page profile-page-query
   :lemma/inflection-guide inflection-guide-query
   :lemma/inflection-guide-page inflection-guide-query
   :lemma/glossary-category glossary-category
   :lemma/glossary glossary-query
   :lemma/glossary-page glossary-query
   :lemma/landing landing-page-query
   :lemma/landing-page landing-page-query
   :lemma/study-direction study-direction
   :lemma/recall-direction-mode recall-direction-mode
   :lemma/timezone-id timezone-id
   :lemma/local-day local-day
   :lemma/personal-note-text personal-note-text
   :lemma/study-rating study-rating
   :lemma/fsrs-state fsrs-state
   :lemma/fsrs-weights fsrs-weights
   :lemma/known-lemma-source known-lemma-source
   :lemma/study-stream-entry-kind study-stream-entry-kind
   :lemma/study-stream-entry study-stream-entry
   :lemma/review-study-card review-study-card-command
   :lemma/set-known-lemma set-known-lemma-command
   :lemma/set-personal-note set-personal-note-command
   :lemma/update-study-settings update-study-settings-command
   :lemma/set-card-back-details-preference set-card-back-details-preference-command
   :lemma/request-extra-new-cards request-extra-new-cards-command
   :lemma/request-review-ahead request-review-ahead-command
   :lemma/preview-review preview-review
   :lemma/preview-known-event preview-known-event
   :lemma/preview-extra-new-request preview-extra-new-request
   :lemma/migrate-study-preview migrate-study-preview-command
   :lemma/erase-account-data erase-account-data-command
   :lemma/study-queue study-queue-query
   :lemma/study-page study-page-query})

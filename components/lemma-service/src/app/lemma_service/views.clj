(ns app.lemma-service.views
  (:require [ai.obney.grain.datastar.ui :as ui]
            [clojure.string :as str]
            [app.lemma-service.core.logic :as logic])
  (:import [java.time Instant]
           [java.util Locale]))

;; --- Brand & Document Head Metadata ---

(def brand-name
  "Public product brand name."
  "Lexibench")

(def brand-tagline
  "Public Lexibench tagline displayed on the landing page and link previews."
  "Faster language learning, built on a modern foundation.")

(def canonical-origin
  "Canonical production origin used for Open Graph and canonical document metadata."
  "https://lexibench.com")

(def ^:private default-description
  (str brand-tagline
       " Build lasting Polish vocabulary with high-frequency lemmas, native pronunciation audio, grammar references, and FSRS-6 spaced repetition."))

(def ^:private route-head-metadata
  {:lemma/landing-page
   {:title (str brand-name " — " brand-tagline)
    :description default-description
    :path "/"}

   :lemma/study-page
   {:title (str "Study Polish — " brand-name)
    :description "Practice high-frequency Polish lemmas with FSRS-6 spaced repetition, native pronunciation clips, and contextual example sentences on Lexibench."
    :path "/study"}

   :lemma/catalogue-page
   {:title (str "Polish Lemma Reference — " brand-name)
    :description "Browse and search the top 1,000 everyday Polish lemmas with plain-English senses, grammar essentials, surface forms, and pronunciation audio on Lexibench."
    :path "/reference"}

   :lemma/profile-page
   {:title (str "Polish Lemma Profile — " brand-name)
    :description "Plain-English Polish lemma profile with everyday senses, example sentences, grammar essentials, inflection classes, and pronunciation audio on Lexibench."
    :path nil}

   :lemma/inflection-guide-page
   {:title (str "Polish Inflection Guide — " brand-name)
    :description "Compact five-tab Polish inflection guide for nouns, adjectives, pronouns, numerals, and verbs with bolded endings and stem-alternation notes on Lexibench."
    :path "/inflections"}

   :lemma/glossary-page
   {:title (str "Polish Learner Glossary — " brand-name)
    :description "Plain-English Polish grammar and spaced-repetition glossary for English-speaking learners on Lexibench."
    :path "/glossary"}})

(defn page-head-metadata
  "Build Lexibench favicon, description, canonical, Open Graph, and Twitter Card Hiccup elements for a page head."
  [ui-asset-root {:keys [title description path]}]
  (let [asset-root (or ui-asset-root "/assets")
        og-image-url (str canonical-origin asset-root "/lexibench-og.png")
        og-url (when (seq path) (str canonical-origin path))]
    (remove nil?
            (list
             [:link {:rel "icon" :type "image/svg+xml" :href (str asset-root "/favicon.svg")}]
             [:link {:rel "icon" :href "/favicon.ico" :sizes "any"}]
             [:meta {:name "theme-color" :content "#9b2226"}]
             [:meta {:name "description" :content description}]
             (when og-url [:link {:rel "canonical" :href og-url}])
             [:meta {:property "og:site_name" :content brand-name}]
             [:meta {:property "og:type" :content "website"}]
             [:meta {:property "og:title" :content title}]
             [:meta {:property "og:description" :content description}]
             (when og-url [:meta {:property "og:url" :content og-url}])
             [:meta {:property "og:image" :content og-image-url}]
             [:meta {:property "og:image:width" :content "1200"}]
             [:meta {:property "og:image:height" :content "630"}]
             [:meta {:property "og:image:alt" :content (str brand-name " — " brand-tagline)}]
             [:meta {:name "twitter:card" :content "summary_large_image"}]
             [:meta {:name "twitter:title" :content title}]
             [:meta {:name "twitter:description" :content description}]
             [:meta {:name "twitter:image" :content og-image-url}]))))

(defn default-page-head
  "Return default Lexibench head metadata Hiccup elements for Datastar pages."
  [ui-asset-root]
  (page-head-metadata ui-asset-root (get route-head-metadata :lemma/landing-page)))

(defn datastar-route-overrides
  "Build per-route Datastar shim-opt overrides combining route-specific Lexibench head metadata with shared base head scripts."
  [ui-asset-root base-head]
  (into {}
        (map (fn [[query-name meta-spec]]
               [query-name {:datastar/shim-opts
                            {:head (concat (page-head-metadata ui-asset-root meta-spec)
                                           base-head)}}]))
        route-head-metadata))

;; --- Labels & Shared Styling ---

(def ^:private pos-labels
  {:verb "Verb"
   :noun "Noun"
   :adjective "Adjective"
   :adverb "Adverb"
   :preposition "Preposition"
   :pronoun "Pronoun"
   :conjunction "Conjunction"
   :particle "Particle"
   :numeral "Numeral"
   :interjection "Interjection"
   :expression "Expression"})

(def ^:private aspect-labels
  {:imperfective "Imperfective (ongoing / repeated)"
   :perfective "Perfective (completed single result)"
   :biaspectual "Biaspectual (both ongoing and completed)"})

(def ^:private gender-labels
  {:masculine-personal "Masculine personal (męskoosobowy)"
   :masculine-animate "Masculine animate (męskożywotny)"
   :masculine-inanimate "Masculine inanimate (męskorzeczowy)"
   :feminine "Feminine (żeński)"
   :neuter "Neuter (nijaki)"})

(def ^:private connection-kind-labels
  {:aspect-partner "Aspect partner"
   :confusable-contrast "Commonly confused with"
   :fixed-expression "Fixed expressions & idioms"})

(def ^:private match-reason-labels
  {:exact-lemma "Exact lemma match"
   :exact-surface-form "Matched surface form"
   :lemma-prefix "Lemma prefix"
   :surface-form-prefix "Surface form prefix"
   :english-gloss "English meaning"
   :extended-english-gloss "Extended sense"
   :substring "Partial match"})

(def ^:private reference-study-status-labels
  {:known "Already known"
   :new "New"
   :learning "Learning"
   :review "Review"})

(def ^:private study-direction-labels
  {:pl-to-en "PL → EN"
   :en-to-pl "EN → PL"})

(def ^:private shared-css
  (str
   "sb-modal.study-modal { "
   "--sb-surface-raised: #ffffff; --sb-border: #e4e1d8; --sb-text-1: #1d1f23; "
   "--sb-text-2: #5a606c; --sb-surface-overlay: rgb(29 31 35 / 0.45); "
   "--sb-brand: #9b2226; --sb-radius: 0.75rem; }"
   "sb-modal.study-modal::part(panel) { inline-size: min(44rem, 100vw - 2rem); max-block-size: 86vh; }"
   "sb-modal.study-modal::part(body) { max-block-size: 68vh; overflow-y: auto; color: #1d1f23; }"
   ".study-connection-link { padding: 0.28rem 0.65rem; font-size: 0.84rem; border-radius: 0.45rem; "
   "border: 1px solid #d7d2c5; background: #faf9f6; color: #9b2226; font-weight: 600; text-decoration: none; display: inline-block; }"
   ".study-connection-link:hover { background: #fdf2f2; border-color: #9b2226; }"
   ".lemma-btn { padding: 0.55rem 0.95rem; font-size: 0.92rem; border-radius: 0.5rem; "
   "border: 1px solid #e4e1d8; background: #ffffff; color: #1d1f23; cursor: pointer; text-decoration: none; display: inline-block; }"
   ".lemma-btn-sm { padding: 0.28rem 0.65rem; font-size: 0.82rem; }"
   ".lemma-btn-primary { background: #9b2226; border-color: #9b2226; color: #ffffff; }"
   ".lemma-pill { display: inline-block; padding: 0.12rem 0.55rem; border-radius: 999px; font-size: 0.78rem; background: #f1efe8; color: #1d1f23; font-weight: 500; }"
   ".lemma-pill-muted { background: #f3f2ee; color: #5a606c; }"
   ".lemma-pill-link { background: #fdf2f2; color: #9b2226; }"
   ".lemma-rank { font-size: 0.8rem; font-weight: 600; color: #5a606c; font-variant-numeric: tabular-nums; }"
   ".lemma-coverage-badge { font-size: 0.8rem; color: #5a606c; font-variant-numeric: tabular-nums; }"
   ".lemma-summary { margin: 0.25rem 0 0.45rem; font-size: 0.98rem; color: #1d1f23; }"
   ".lemma-cue { margin: 0.2rem 0 0.35rem; color: #5a606c; font-size: 0.92rem; }"
   ".lemma-forms-inline { margin: 0.35rem 0 0; color: #5a606c; font-size: 0.86rem; }"
   ".lemma-section { background: #ffffff; border: 1px solid #e4e1d8; border-radius: 0.65rem; padding: 1.05rem 1.15rem; margin-top: 0.9rem; }"
   ".lemma-section h2 { margin: 0 0 0.7rem; font-size: 1.08rem; color: #1d1f23; }"
   ".lemma-pos-group { margin-top: 0.8rem; }"
   ".lemma-pos-group:first-of-type { margin-top: 0; }"
   ".lemma-pos-heading { margin: 0 0 0.45rem; font-size: 0.88rem; text-transform: uppercase; letter-spacing: 0.04em; color: #5a606c; }"
   ".lemma-sense-list { margin: 0; padding-left: 1.25rem; display: grid; gap: 0.8rem; }"
   ".lemma-gloss { font-weight: 700; color: #1d1f23; }"
   ".lemma-patterns { list-style: none; padding: 0; margin: 0.35rem 0 0; display: grid; gap: 0.25rem; }"
   ".lemma-pattern-pl { font-weight: 400; color: #1d1f23; }"
   ".lemma-target-highlight { font-weight: 700; color: #1d1f23; }"
   ".lemma-pattern-en { color: #5a606c; }"
   ".lemma-dl { display: grid; grid-template-columns: minmax(9rem, 13rem) 1fr; gap: 0.45rem 1rem; margin: 0; }"
   ".lemma-dl dt { font-weight: 600; color: #5a606c; }"
   ".lemma-dl dd { margin: 0; color: #1d1f23; }"
   ".lemma-pitfall { background: #fff8eb; border: 1px solid #e6b85c; border-radius: 0.65rem; padding: 0.95rem 1.1rem; margin-top: 0.9rem; }"
   ".lemma-pitfall h2 { margin: 0 0 0.35rem; font-size: 1rem; color: #1d1f23; }"
   ".lemma-forms-table { width: 100%; border-collapse: collapse; }"
   ".lemma-forms-table th, .lemma-forms-table td { text-align: left; padding: 0.45rem 0.5rem; border-bottom: 1px solid #e4e1d8; }"
   ".lemma-forms-table th { font-size: 0.84rem; color: #5a606c; font-weight: 600; }"
   ".lemma-connections { list-style: none; padding: 0; margin: 0.35rem 0 0; display: grid; gap: 0.5rem; }"
   ".lemma-connection-item { padding: 0.55rem 0.75rem; border-radius: 0.5rem; background: #faf9f6; border: 1px solid #e4e1d8; }"
   ".lemma-connection-head { display: flex; align-items: baseline; gap: 0.45rem; flex-wrap: wrap; }"
   ".lemma-connection-link { color: #9b2226; font-weight: 600; text-decoration: none; }"
   ".lemma-connection-link:hover { text-decoration: underline; }"
   ".lemma-connection-plain { color: #1d1f23; }"
   ".lemma-extended-section { margin-top: 0.9rem; }"
   "sb-details.lemma-extended-details { "
   "--sb-surface-card: #faf9f6; --sb-surface-hover: #f3f1ea; --sb-border: #e4e1d8; "
   "--sb-text-1: #1d1f23; --sb-text-2: #5a606c; --sb-text-muted: #5a606c; "
   "--sb-brand-light: #9b2226; --sb-radius: 0.65rem; --sb-notch: 0; }"
   "sb-details.lemma-extended-details::part(summary) { font-size: 0.98rem; padding: 0.9rem 1.15rem; }"
   "sb-details.lemma-extended-details::part(content) { padding: 0.95rem 1.15rem 1.05rem; background: #ffffff; color: #1d1f23; }"
   ".lemma-extended-intro { margin: 0 0 0.75rem; color: #5a606c; font-size: 0.9rem; }"
   ".lemma-headword-row { display: flex; align-items: center; gap: 0.65rem; flex-wrap: wrap; margin: 0 0 0.35rem; }"
   ".lemma-headword-row h1 { margin: 0; }"
   ".lemma-audio-controls { display: inline-flex; align-items: center; gap: 0.65rem; flex-wrap: wrap; }"
   ".lemma-audio-btn { display: inline-flex; align-items: center; justify-content: center; "
   "inline-size: 2rem; block-size: 2rem; padding: 0; border-radius: 999px; "
   "border: 1px solid #d7d2c5; background: #faf9f6; color: #9b2226; cursor: pointer; flex: none; "
   "transition: background-color 140ms ease, border-color 140ms ease, color 140ms ease; }"
   ".lemma-audio-btn:hover { background: #fdf2f2; border-color: #9b2226; }"
   ".lemma-audio-btn:focus-visible { outline: 2px solid #9b2226; outline-offset: 2px; }"
   ".lemma-audio-btn[data-audio-state=playing] { background: #9b2226; border-color: #9b2226; color: #ffffff; }"
   ".lemma-audio-btn-sm { inline-size: 1.75rem; block-size: 1.75rem; }"
   ".lemma-audio-icon { display: block; inline-size: 1rem; block-size: 1rem; }"
   ".lemma-audio-btn[data-audio-state=playing] .lemma-audio-wave-1 { opacity: 0.95; }"
   ".lemma-audio-btn[data-audio-state=playing] .lemma-audio-wave-2 { opacity: 1; }"
   "sb-toggle.lemma-autoplay-toggle { "
   "--sb-brand: #9b2226; --sb-brand-light: #9b2226; --sb-border-strong: #c8c3b6; "
   "--sb-toggle-knob: #ffffff; --sb-notch: 0; font-size: 0.84rem; color: #5a606c; }"
   "sb-toggle.lemma-autoplay-toggle::part(label) { font-weight: 500; color: #5a606c; }"
   "sb-modal.inflection-modal { "
   "--sb-surface-raised: #ffffff; --sb-border: #e4e1d8; --sb-text-1: #1d1f23; "
   "--sb-text-2: #5a606c; --sb-surface-overlay: rgb(29 31 35 / 0.45); "
   "--sb-brand: #9b2226; --sb-radius: 0.75rem; }"
   "sb-modal.inflection-modal::part(panel) { inline-size: min(58rem, 100vw - 2rem); max-block-size: 88vh; }"
   "sb-modal.inflection-modal::part(body) { max-block-size: 72vh; overflow-y: auto; color: #1d1f23; }"
   "sb-tabs.inflection-tabs { "
   "--sb-surface-inset: #f1efe8; --sb-border: #e4e1d8; --sb-text-1: #1d1f23; "
   "--sb-text-2: #5a606c; --sb-brand-light: #9b2226; --sb-bg: #ffffff; "
   "--sb-control-radius: 0.45rem; --sb-focus-ring: 0 0 0 2px #faf9f6, 0 0 0 4px #9b2226; }"
   ".inflection-class-badge { display: inline-flex; align-items: center; gap: 0.25rem; padding: 0.14rem 0.6rem; "
   "border-radius: 999px; font-size: 0.79rem; font-weight: 600; text-decoration: none; "
   "background: #fdf2f2; color: #9b2226; border: 1px solid #ecc6c7; transition: background-color 120ms ease, border-color 120ms ease; }"
   ".inflection-class-badge:hover { background: #fbe3e4; border-color: #9b2226; }"
   ".inflection-class-badge:focus-visible { outline: 2px solid #9b2226; outline-offset: 2px; }"
   ".inflection-class-badge-compact { font-size: 0.76rem; padding: 0.1rem 0.52rem; }"
   ".inflection-invariable-badge { border: 1px solid #dfd9cc; }"
   ".lemma-morphology-strip { margin-top: 0.5rem; padding: 0.6rem 0.8rem; border-radius: 0.55rem; "
   "background: #faf9f6; border: 1px solid #e4e1d8; display: flex; flex-direction: column; gap: 0.35rem; }"
   ".inflection-meta-row { display: flex; align-items: center; gap: 0.45rem; flex-wrap: wrap; }"
   ".inflection-principal-parts { font-size: 0.92rem; color: #1d1f23; font-weight: 600; }"
   ".inflection-principal-label { font-size: 0.78rem; text-transform: uppercase; letter-spacing: 0.03em; color: #5a606c; font-weight: 600; margin-right: 0.3rem; }"
   ".inflection-note { margin: 0; font-size: 0.88rem; color: #5a606c; line-height: 1.45; }"
   ".inflect-highlight-banner { display: flex; align-items: center; justify-content: space-between; gap: 0.75rem; flex-wrap: wrap; "
   "margin: 0 0 0.85rem; padding: 0.6rem 0.85rem; border-radius: 0.55rem; background: #fdf2f2; border: 1px solid #e6b3b5; }"
   ".inflect-highlight-banner[hidden] { display: none; }"
   ".inflect-highlight-banner-copy { margin: 0; font-size: 0.9rem; color: #6e1518; font-weight: 600; }"
   ".inflect-notice { margin: 0 0 0.9rem; padding: 0.65rem 0.85rem; border-radius: 0.55rem; "
   "background: #fff8eb; border: 1px solid #e6b85c; color: #1d1f23; font-size: 0.9rem; }"
   ".inflect-notice[hidden] { display: none; }"
   ".inflect-tab-intro { margin: 0 0 0.75rem; color: #5a606c; font-size: 0.92rem; }"
   ".inflect-helper-box { margin: 0 0 0.9rem; padding: 0.7rem 0.9rem; border-radius: 0.55rem; "
   "background: #faf9f6; border: 1px solid #e4e1d8; font-size: 0.88rem; color: #1d1f23; }"
   ".inflect-helper-box strong { color: #1d1f23; }"
   ".inflect-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(19rem, 1fr)); gap: 0.85rem; }"
   ".inflect-stack { display: flex; flex-direction: column; gap: 0.85rem; }"
   ".inflect-card { background: #ffffff; border: 1px solid #e4e1d8; border-radius: 0.65rem; padding: 0.85rem 0.95rem; "
   "transition: border-color 150ms ease, box-shadow 150ms ease, background-color 150ms ease; }"
   ".inflect-card-head { display: flex; align-items: baseline; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.45rem; }"
   ".inflect-card h3 { margin: 0; font-size: 0.98rem; color: #1d1f23; }"
   ".inflect-exemplar { font-size: 0.82rem; color: #5a606c; font-weight: 500; }"
   ".inflect-card[data-inflection-highlighted=true], tr[data-inflection-highlighted=true], tbody[data-inflection-highlighted=true] { "
   "background: #fdf2f2; }"
   ".inflect-card[data-inflection-highlighted=true] { border: 2px solid #d98d91; box-shadow: 0 0 0 3px rgb(230 179 181 / 0.35); }"
   ".inflect-card[data-inflection-highlighted=true] h3 { color: #6e1518; }"
   ".inflect-card[data-inflection-highlighted=true] .inflect-table th, "
   ".inflect-card[data-inflection-highlighted=true] .inflect-table td { border-bottom-color: #e6b3b5; }"
   "tr[data-inflection-highlighted=true] td, tr[data-inflection-highlighted=true] th, "
   "tbody[data-inflection-highlighted=true] td, tbody[data-inflection-highlighted=true] th { "
   "background: #fdf2f2; border-color: #e6b3b5; }"
   "tr[data-inflection-highlighted=true] th:first-child, tbody[data-inflection-highlighted=true] th:first-child { "
   "color: #6e1518; box-shadow: inset 3px 0 0 #d98d91; }"
   ".inflect-stem-chip[data-adj-stem-highlighted=true] { background: #fdf2f2; color: #6e1518; border: 1px solid #e6b3b5; "
   "border-radius: 0.25rem; padding: 0.05rem 0.28rem; font-weight: 700; display: inline-block; }"
   ".inflect-table-wrap { overflow-x: auto; }"
   ".inflect-table { width: 100%; border-collapse: collapse; font-size: 0.86rem; }"
   ".inflect-table th, .inflect-table td { text-align: left; padding: 0.32rem 0.45rem; border-bottom: 1px solid #edeae2; vertical-align: top; }"
   ".inflect-table th { font-size: 0.78rem; text-transform: uppercase; letter-spacing: 0.03em; color: #5a606c; font-weight: 600; }"
   ".inflect-table tr:last-child td, .inflect-table tr:last-child th { border-bottom: none; }"
   ".inflect-case { font-weight: 600; color: #5a606c; white-space: nowrap; }"
   ".inflect-end { font-weight: 700; color: #9b2226; }"
   ".inflect-card-note { margin: 0.45rem 0 0; font-size: 0.82rem; color: #5a606c; line-height: 1.42; }"
   ".inflect-sub-card { margin-top: 0.65rem; padding: 0.65rem 0.75rem; border-radius: 0.55rem; background: #faf9f6; border: 1px solid #e4e1d8; }"
   ".inflect-sub-card[data-inflection-highlighted=true] { border: 2px solid #d98d91; background: #fdf2f2; box-shadow: 0 0 0 3px rgb(230 179 181 / 0.35); }"
   ".inflect-sub-card[data-inflection-highlighted=true] h3 { color: #6e1518; }"
   ".inflect-sub-card[data-inflection-highlighted=true] .inflect-table th, "
   ".inflect-sub-card[data-inflection-highlighted=true] .inflect-table td { border-bottom-color: #e6b3b5; }"
   ".inflect-overlay-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 0.6rem; flex-wrap: wrap; margin-bottom: 0.75rem; }"
   ".inflect-overlay-actions { display: inline-flex; align-items: center; gap: 0.45rem; flex-wrap: wrap; }"
   ".glossary-trigger { appearance: none; background: transparent; border: 0; padding: 0; margin: 0; "
   "font: inherit; color: inherit; letter-spacing: inherit; text-transform: inherit; text-align: inherit; "
   "line-height: inherit; cursor: pointer; display: inline; "
   "text-decoration-line: underline; text-decoration-style: dotted; "
   "text-decoration-color: rgb(155 34 38 / 0.52); text-underline-offset: 0.18em; text-decoration-thickness: 1.5px; "
   "border-radius: 0.2rem; transition: color 120ms ease, text-decoration-color 120ms ease, background-color 120ms ease; }"
   ".glossary-trigger:hover { color: #9b2226; text-decoration-style: solid; text-decoration-color: #9b2226; }"
   ".glossary-trigger:focus-visible { outline: 2px solid #9b2226; outline-offset: 2px; color: #9b2226; }"
   "button.lemma-pill.glossary-trigger-pill { border: 1px solid transparent; cursor: pointer; font-family: inherit; line-height: 1.4; "
   "text-decoration-line: underline; text-decoration-style: dotted; text-decoration-color: rgb(90 96 108 / 0.55); "
   "text-underline-offset: 0.16em; text-decoration-thickness: 1px; transition: border-color 120ms ease, color 120ms ease, background-color 120ms ease; }"
   "button.lemma-pill.glossary-trigger-pill:hover { border-color: rgb(155 34 38 / 0.45); text-decoration-style: solid; }"
   "button.lemma-pill.glossary-trigger-pill:focus-visible { outline: 2px solid #9b2226; outline-offset: 2px; }"
   "sb-modal.glossary-modal { "
   "--sb-surface-raised: #ffffff; --sb-border: #e4e1d8; --sb-text-1: #1d1f23; "
   "--sb-text-2: #5a606c; --sb-surface-overlay: rgb(29 31 35 / 0.45); "
   "--sb-brand: #9b2226; --sb-radius: 0.75rem; }"
   "sb-modal.glossary-modal::part(panel) { inline-size: min(44rem, 100vw - 2rem); max-block-size: 86vh; }"
   "sb-modal.glossary-modal::part(body) { max-block-size: 70vh; overflow-y: auto; color: #1d1f23; }"
   ".glossary-overlay-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.75rem; }"
   ".glossary-overlay-nav { display: inline-flex; align-items: center; gap: 0.45rem; flex-wrap: wrap; }"
   ".glossary-overlay-search-wrap { position: relative; margin-bottom: 0.85rem; }"
   ".glossary-overlay-search { width: 100%; box-sizing: border-box; padding: 0.52rem 0.75rem; font-size: 0.92rem; "
   "border: 1px solid #e4e1d8; border-radius: 0.5rem; background: #faf9f6; color: #1d1f23; }"
   ".glossary-overlay-search:focus { outline: 2px solid #9b2226; outline-offset: 1px; background: #ffffff; }"
   ".glossary-overlay-results { list-style: none; padding: 0.3rem; margin: 0.35rem 0 0; border: 1px solid #e4e1d8; "
   "border-radius: 0.55rem; background: #ffffff; max-height: 14rem; overflow-y: auto; display: grid; gap: 0.2rem; }"
   ".glossary-overlay-results[hidden] { display: none; }"
   ".glossary-overlay-result-btn { width: 100%; text-align: left; padding: 0.45rem 0.6rem; border: 0; border-radius: 0.4rem; "
   "background: transparent; cursor: pointer; display: flex; flex-direction: column; gap: 0.1rem; color: #1d1f23; font: inherit; }"
   ".glossary-overlay-result-btn:hover, .glossary-overlay-result-btn:focus-visible { background: #fdf2f2; outline: none; }"
   ".glossary-overlay-result-head { display: flex; align-items: baseline; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; }"
   ".glossary-overlay-result-title { font-weight: 600; font-size: 0.92rem; color: #1d1f23; }"
   ".glossary-overlay-result-cat { font-size: 0.76rem; color: #5a606c; }"
   ".glossary-overlay-result-meta { font-size: 0.8rem; color: #5a606c; }"
   ".glossary-entry-header { display: flex; align-items: baseline; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.35rem; }"
   ".glossary-entry-title { margin: 0; font-size: 1.18rem; color: #1d1f23; }"
   ".glossary-polish-name { margin: 0 0 0.55rem; font-size: 0.88rem; color: #5a606c; font-style: italic; }"
   ".glossary-lead { margin: 0 0 0.75rem; font-size: 0.96rem; color: #1d1f23; line-height: 1.55; }"
   ".glossary-subhead { margin: 0.8rem 0 0.35rem; font-size: 0.78rem; text-transform: uppercase; letter-spacing: 0.04em; color: #5a606c; font-weight: 700; }"
   ".glossary-examples { margin: 0; padding-left: 1.15rem; display: grid; gap: 0.32rem; font-size: 0.9rem; color: #1d1f23; }"
   ".glossary-aliases { margin: 0.65rem 0 0; font-size: 0.82rem; color: #5a606c; }"
   ".glossary-links-row { display: flex; flex-wrap: wrap; gap: 0.4rem; margin-top: 0.3rem; }"
   ".glossary-related-btn { padding: 0.25rem 0.62rem; font-size: 0.82rem; border-radius: 0.45rem; "
   "border: 1px solid #d7d2c5; background: #faf9f6; color: #1d1f23; font-weight: 600; cursor: pointer; text-decoration: none; display: inline-block; }"
   ".glossary-related-btn:hover { background: #fdf2f2; border-color: #9b2226; color: #9b2226; }"
   ".glossary-category-bar { display: flex; gap: 0.45rem; flex-wrap: wrap; margin: 0 0 1rem; }"
   ".glossary-cat-btn { padding: 0.38rem 0.78rem; font-size: 0.86rem; font-weight: 600; border-radius: 999px; "
   "border: 1px solid #e4e1d8; background: #ffffff; color: #5a606c; cursor: pointer; text-decoration: none; display: inline-block; }"
   ".glossary-cat-btn:hover { color: #1d1f23; background: #f1efe8; }"
   ".glossary-cat-btn[aria-pressed=true] { color: #9b2226; background: #fdf2f2; border-color: #e6b3b5; }"
   ".glossary-category-section { margin-top: 1.35rem; }"
   ".glossary-category-section:first-of-type { margin-top: 0.4rem; }"
   ".glossary-category-section[hidden] { display: none; }"
   ".glossary-category-head { margin-bottom: 0.7rem; }"
   ".glossary-category-head h2 { margin: 0 0 0.2rem; font-size: 1.15rem; color: #1d1f23; }"
   ".glossary-category-head p { margin: 0; font-size: 0.88rem; color: #5a606c; }"
   ".glossary-card-grid { display: grid; gap: 0.75rem; }"
   ".glossary-card { background: #ffffff; border: 1px solid #e4e1d8; border-radius: 0.65rem; padding: 0.95rem 1.1rem; "
   "transition: border-color 150ms ease, box-shadow 150ms ease, background-color 150ms ease; }"
   ".glossary-card[hidden] { display: none; }"
   ".glossary-card[data-glossary-focused=true] { border: 2px solid #d98d91; background: #fdf2f2; box-shadow: 0 0 0 3px rgb(230 179 181 / 0.35); }"
   ".glossary-card-title-row { display: flex; align-items: baseline; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.25rem; }"
   ".glossary-card-title-row h3 { margin: 0; font-size: 1.02rem; color: #1d1f23; }"
   ".glossary-card-share { font-size: 0.8rem; color: #9b2226; text-decoration: none; font-weight: 600; }"
   ".glossary-card-share:hover { text-decoration: underline; }"
   ".study-field { display: flex; flex-direction: column; gap: 0.3rem; }"
   ".study-field-label { font-size: 0.9rem; font-weight: 600; color: #1d1f23; }"
   ".study-field-label label { display: inline; font: inherit; color: inherit; cursor: pointer; }"))

(def ^:private page-css
  (str
   ":root { --bg: #faf9f6; --surface: #ffffff; --border: #e4e1d8; --ink: #1d1f23; "
   "--muted: #5a606c; --accent: #9b2226; --accent-soft: #fdf2f2; --pill: #f1efe8; --warn-bg: #fff8eb; --warn-border: #e6b85c; }"
   "body { margin: 0; font-family: system-ui, -apple-system, BlinkMacSystemFont, Segoe UI, sans-serif; "
   "background: var(--bg); color: var(--ink); line-height: 1.55; }"
   ".lemma-shell { max-width: 54rem; margin: 0 auto; padding: 2rem 1.25rem 3.5rem; }"
   ".lemma-header { margin-bottom: 1.5rem; }"
   ".lemma-header h1 { margin: 0 0 0.35rem; font-size: 2rem; letter-spacing: -0.02em; }"
   ".lemma-subtitle { margin: 0; color: var(--muted); font-size: 0.98rem; }"
   ".lemma-nav-row { display: flex; gap: 0.5rem; flex-wrap: wrap; align-items: center; margin: 0 0 1rem; }"
   ".lemma-search-bar { display: flex; gap: 0.5rem; flex-wrap: wrap; margin: 1.25rem 0 1rem; }"
   ".lemma-search-input { flex: 1 1 18rem; padding: 0.7rem 0.9rem; font-size: 1rem; "
   "border: 1px solid var(--border); border-radius: 0.5rem; background: var(--surface); color: var(--ink); }"
   ".lemma-meta-row { display: flex; justify-content: space-between; align-items: baseline; flex-wrap: wrap; gap: 0.5rem; color: var(--muted); font-size: 0.9rem; margin-bottom: 0.85rem; }"
   ".lemma-list { list-style: none; padding: 0; margin: 0; display: grid; gap: 0.75rem; }"
   ".lemma-card { background: var(--surface); border: 1px solid var(--border); border-radius: 0.65rem; padding: 1rem 1.15rem; }"
   ".lemma-card-head { display: flex; align-items: baseline; gap: 0.6rem; flex-wrap: wrap; margin-bottom: 0.3rem; }"
   ".lemma-card-actions { margin-left: auto; display: inline-flex; align-items: center; gap: 0.45rem; flex-wrap: wrap; }"
   ".lemma-pill-status-known { background: #e8eef5; color: #2b4c7e; }"
   ".lemma-pill-status-new { background: #f1efe8; color: #5a606c; }"
   ".lemma-pill-status-learning { background: #fff4dd; color: #8a5300; }"
   ".lemma-pill-status-review { background: #e7f5ec; color: #1f6b3d; }"
   ".profile-study-bar { display: flex; align-items: center; justify-content: space-between; gap: 0.65rem; flex-wrap: wrap; "
   "margin-top: 0.75rem; padding: 0.65rem 0.85rem; border-radius: 0.55rem; background: #faf9f6; border: 1px solid var(--border); }"
   ".profile-study-meta { display: flex; align-items: center; gap: 0.45rem; flex-wrap: wrap; }"
   ".profile-direction-list { display: inline-flex; align-items: center; gap: 0.4rem; flex-wrap: wrap; }"
   ".study-ahead-actions { display: flex; justify-content: center; gap: 0.6rem; flex-wrap: wrap; margin-top: 1rem; }"
   ".study-progress-panel { background: var(--surface); border: 1px solid var(--border); border-radius: 0.75rem; "
   "padding: 0.9rem 1.05rem; margin-top: 0.85rem; }"
   ".study-progress-header { display: flex; justify-content: space-between; align-items: baseline; gap: 0.65rem; flex-wrap: wrap; margin-bottom: 0.55rem; }"
   ".study-progress-header h2 { margin: 0; font-size: 1rem; color: var(--ink); }"
   ".study-breakdown-grid { display: flex; gap: 0.45rem; flex-wrap: wrap; margin-bottom: 0.55rem; }"
   ".study-breakdown-bar { display: flex; height: 0.45rem; border-radius: 999px; overflow: hidden; background: #f1efe8; margin-bottom: 0.7rem; }"
   ".study-bar-review { background: #2d8a52; }"
   ".study-bar-learning { background: #d9822b; }"
   ".study-bar-known { background: #4a78a8; }"
   ".study-bar-new { background: #d7d2c5; }"
   ".study-forecast-pace { margin: 0 0 0.2rem; font-size: 0.88rem; font-weight: 600; color: var(--ink); }"
   ".study-forecast-note { margin: 0 0 0.55rem; font-size: 0.8rem; color: var(--muted); }"
   ".study-milestone-table { width: 100%; border-collapse: collapse; font-size: 0.84rem; }"
   ".study-milestone-table th, .study-milestone-table td { text-align: left; padding: 0.34rem 0.45rem; border-bottom: 1px solid var(--border); font-variant-numeric: tabular-nums; }"
   ".study-milestone-table th { font-size: 0.8rem; text-transform: uppercase; letter-spacing: 0.03em; color: var(--muted); font-weight: 600; }"
   ".study-milestone-table tr:last-child td { border-bottom: none; }"
   ".study-review-ahead-pill { background: #eef4fb; color: #1d4f8c; }"
   ".lemma-link { font-size: 1.25rem; font-weight: 700; color: var(--accent); text-decoration: none; }"
   ".lemma-link:hover { text-decoration: underline; }"
   ".lemma-pill-match { background: var(--accent-soft); color: var(--accent); }"
   ".lemma-empty { background: var(--surface); border: 1px dashed var(--border); border-radius: 0.65rem; padding: 1.5rem; text-align: center; }"
   ".lemma-infinite-footer { margin-top: 1.25rem; display: flex; flex-direction: column; align-items: center; gap: 0.65rem; min-height: 2.5rem; }"
   ".lemma-infinite-sentinel { width: 100%; height: 1px; }"
   ".lemma-infinite-status { display: inline-flex; align-items: center; justify-content: center; gap: 0.65rem; flex-wrap: wrap; "
   "padding: 0.7rem 1.05rem; border-radius: 0.6rem; font-size: 0.9rem; }"
   ".lemma-infinite-loading { color: var(--muted); background: var(--surface); border: 1px solid var(--border); }"
   ".lemma-infinite-error { color: #8c1d18; background: #fef3f2; border: 1px solid #f0c9ca; }"
   ".lemma-infinite-end { margin: 0; padding: 0.65rem 1rem; color: var(--muted); font-size: 0.88rem; text-align: center; }"
   ".lemma-spinner { display: inline-block; width: 0.95rem; height: 0.95rem; border-radius: 999px; "
   "border: 2px solid #d7d2c5; border-top-color: var(--accent); animation: lemma-spin 700ms linear infinite; }"
   "@keyframes lemma-spin { to { transform: rotate(360deg); } }"
   ".lemma-infinite-status[hidden] { display: none; }"
   ".lemma-footer { margin-top: 2rem; padding-top: 1rem; border-top: 1px solid var(--border); color: var(--muted); font-size: 0.84rem; }"
   ".lemma-footer a { color: var(--muted); text-decoration: underline; text-underline-offset: 2px; }"
   ".lemma-footer a:hover { color: var(--accent); }"
   ".app-topbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 0.5rem 0.75rem; "
   "padding-bottom: 0.85rem; margin-bottom: 1.35rem; border-bottom: 1px solid var(--border); }"
   ".app-nav-group { display: flex; align-items: center; gap: 0.6rem; flex-wrap: wrap; }"
   ".app-brand { display: inline-flex; align-items: center; gap: 0.42rem; text-decoration: none; color: var(--ink); "
   "font-weight: 800; font-size: 1rem; letter-spacing: -0.025em; padding: 0.15rem 0.2rem 0.15rem 0; border-radius: 0.45rem; white-space: nowrap; }"
   ".app-brand:hover { color: var(--accent); }"
   ".app-brand-mark { width: 1.35rem; height: 1.35rem; flex: 0 0 auto; display: block; }"
   ".app-nav-links { display: flex; align-items: center; gap: 0.2rem; flex-wrap: wrap; }"
   ".app-nav-link { padding: 0.34rem 0.55rem; border-radius: 0.45rem; font-weight: 600; font-size: 0.89rem; "
   "color: var(--muted); text-decoration: none; border: 1px solid transparent; white-space: nowrap; }"
   ".app-nav-link:hover { color: var(--ink); background: #f1efe8; }"
   ".app-nav-link[aria-current=page] { color: var(--accent); background: var(--accent-soft); border-color: #f0c9ca; }"
   ".app-auth-controls { display: flex; align-items: center; gap: 0.4rem; flex-wrap: wrap; font-size: 0.84rem; color: var(--muted); }"
   ".app-auth-controls .app-nav-link { max-width: 13rem; overflow: hidden; text-overflow: ellipsis; }"
   ".app-auth-form { margin: 0; }"
   ".study-header { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 0.75rem; margin-bottom: 0.75rem; }"
   ".study-header h1 { margin: 0 0 0.2rem; font-size: 1.7rem; letter-spacing: -0.02em; }"
   ".study-toolbar { display: flex; align-items: center; gap: 0.5rem; flex-wrap: wrap; }"
   "main#app[data-study-mode] { padding-top: 0; }"
   ".study-sticky-chrome { position: sticky; top: 0; z-index: 20; background: rgb(250 249 246 / 0.96); "
   "backdrop-filter: blur(8px); padding: 0.75rem 0 0.65rem; margin: 0 0 1rem; border-bottom: 1px solid var(--border); }"
   ".study-sticky-chrome .app-topbar { padding-bottom: 0.5rem; margin-bottom: 0.5rem; }"
   ".study-sticky-controls { display: flex; align-items: center; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; }"
   ".study-sticky-chrome .study-preview-notice { margin: 0.55rem 0 0; padding: 0.5rem 0.75rem; gap: 0.65rem; border-radius: 0.55rem; }"
   ".study-sticky-chrome .study-preview-notice-copy { font-size: 0.84rem; line-height: 1.4; }"
   ".study-overview { margin-bottom: 1.15rem; }"
   ".study-stats { display: flex; gap: 0.45rem; flex-wrap: wrap; margin-bottom: 0.75rem; }"
   ".study-stat { background: var(--surface); border: 1px solid var(--border); border-radius: 0.5rem; "
   "padding: 0.34rem 0.68rem; font-size: 0.84rem; color: var(--ink); font-variant-numeric: tabular-nums; }"
   ".study-stream { display: flex; flex-direction: column; gap: 1rem; }"
   ".study-stream-history { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 1rem; }"
   ".study-stream-history[hidden] { display: none; }"
   ".study-stream-item { margin: 0; padding: 0; }"
   ".study-stream-active { scroll-margin-top: calc(var(--study-sticky-height, 9rem) + 1rem); }"
   ".study-stream-active #study-card, .study-stream-active #study-empty { scroll-margin-top: calc(var(--study-sticky-height, 9rem) + 1rem); }"
   ".study-stream-active #study-card:focus, .study-stream-active #study-empty:focus { outline: none; }"
   ".study-stream-active #study-card:focus-visible, .study-stream-active #study-empty:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }"
   "main#app[data-stream-has-history=true] .study-stream-active { min-height: calc(100vh - var(--study-sticky-height, 9rem) - 6.5rem); }"
   ".study-history-card { background: #fcfbf8; border-color: #dedad0; box-shadow: none; }"
   ".study-completed-badge { font-weight: 600; }"
   ".study-completed-badge-again { background: #fef3f2; color: #8c1d18; }"
   ".study-completed-badge-hard { background: #fff4dd; color: #7c4900; }"
   ".study-completed-badge-good { background: #e7f5ec; color: #164b2c; }"
   ".study-completed-badge-easy { background: #eef4fb; color: #163d6b; }"
   ".study-completed-badge-known { background: #e8eef5; color: #1f3b64; }"
   ".study-history-card button[data-completion-action]:disabled { opacity: 0.48; cursor: default; pointer-events: none; }"
   ".study-history-card button[data-chosen-action=true]:disabled { opacity: 1; border-width: 2px; font-weight: 700; box-shadow: 0 0 0 1px currentColor inset; }"
   ".study-history-card button[data-chosen-action=true][data-completion-action=again]:disabled { border-color: #b42318; background: #fef3f2; color: #8c1d18; }"
   ".study-history-card button[data-chosen-action=true][data-completion-action=hard]:disabled { border-color: #b26a00; background: #fff4dd; color: #7c4900; }"
   ".study-history-card button[data-chosen-action=true][data-completion-action=good]:disabled { border-color: #1f6b3d; background: #e7f5ec; color: #164b2c; }"
   ".study-history-card button[data-chosen-action=true][data-completion-action=easy]:disabled { border-color: #1d4f8c; background: #eef4fb; color: #163d6b; }"
   ".study-history-card button[data-chosen-action=true][data-completion-action=known]:disabled { border-color: #2b4c7e; background: #e8eef5; color: #1f3b64; }"
   ".study-chosen-mark { margin-right: 0.25rem; }"
   ".study-caught-up-archived { background: #f8f7f3; border-color: #d8d4ca; opacity: 0.94; }"
   ".study-caught-up-archived .study-ahead-actions button:disabled { opacity: 0.55; cursor: default; pointer-events: none; }"
   ".study-milestone-badge { margin-bottom: 0.5rem; display: inline-flex; }"
   ".study-caught-up-guidance { margin: 0.75rem auto 0; max-width: 38rem; font-size: 0.9rem; color: var(--muted); line-height: 1.5; }"
   ".lemma-link-btn { background: none; border: none; padding: 0; font: inherit; font-weight: 600; color: var(--accent); "
   "text-decoration: underline; text-underline-offset: 2px; cursor: pointer; }"
   ".lemma-link-btn:hover { color: #7f1b1e; }"
   ".lemma-link-btn:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; border-radius: 0.2rem; }"
   ".study-stream-section-divider { display: flex; flex-direction: column; align-items: center; text-align: center; gap: 0.2rem; "
   "padding: 0.65rem 1rem; border-radius: 0.65rem; background: #f3f1ea; border: 1px solid var(--border); }"
   ".study-stream-section-title { font-size: 0.92rem; font-weight: 700; color: var(--ink); letter-spacing: 0.01em; }"
   ".study-stream-section-subtitle { font-size: 0.84rem; color: var(--muted); }"
   "sb-details.study-settings-advanced { "
   "--sb-surface-card: #faf9f6; --sb-surface-hover: #f3f1ea; --sb-border: #e4e1d8; "
   "--sb-text-1: #1d1f23; --sb-text-2: #5a606c; --sb-text-muted: #5a606c; "
   "--sb-brand-light: #9b2226; --sb-radius: 0.55rem; --sb-notch: 0; }"
   "sb-details.study-settings-advanced::part(summary) { font-size: 0.92rem; padding: 0.7rem 0.9rem; }"
   "sb-details.study-settings-advanced::part(content) { padding: 0.85rem 0.95rem; background: #ffffff; color: #1d1f23; }"
   ".settings-advanced-summary { display: inline-flex; align-items: center; gap: 0.5rem; }"
   ".study-advanced-body { display: flex; flex-direction: column; gap: 0.85rem; }"
   ".study-advanced-warning { margin: 0; padding: 0.65rem 0.8rem; border-radius: 0.45rem; "
   "background: #fff8eb; border: 1px solid #e6b85c; color: #1d1f23; font-size: 0.86rem; line-height: 1.45; }"
   ".study-settings-error { margin: 0; padding: 0.6rem 0.8rem; border-radius: 0.45rem; "
   "background: #fef3f2; border: 1px solid #f0b4b0; color: #8c1d18; font-size: 0.86rem; font-weight: 500; }"
   ".study-settings-error[hidden] { display: none; }"
   ".study-stream-enter { will-change: transform, opacity; }"
   ".study-enter-rise-pop { animation: study-enter-rise-pop 340ms cubic-bezier(0.22, 1, 0.36, 1) both; }"
   ".study-enter-tilt-left { animation: study-enter-tilt-left 360ms cubic-bezier(0.22, 1, 0.36, 1) both; }"
   ".study-enter-tilt-right { animation: study-enter-tilt-right 360ms cubic-bezier(0.22, 1, 0.36, 1) both; }"
   ".study-enter-scale-snap { animation: study-enter-scale-snap 320ms cubic-bezier(0.22, 1, 0.36, 1) both; }"
   ".study-enter-glide-up { animation: study-enter-glide-up 340ms cubic-bezier(0.22, 1, 0.36, 1) both; }"
   ".study-enter-reduced-fade { animation: study-enter-fade 180ms ease-out both; }"
   "@keyframes study-enter-rise-pop { 0% { opacity: 0; transform: translateY(22px) scale(0.965); } 65% { opacity: 1; transform: translateY(-3px) scale(1.008); } 100% { opacity: 1; transform: none; } }"
   "@keyframes study-enter-tilt-left { 0% { opacity: 0; transform: translate(-14px, 18px) rotate(-1.6deg) scale(0.97); } 68% { opacity: 1; transform: translate(2px, -2px) rotate(0.3deg) scale(1.004); } 100% { opacity: 1; transform: none; } }"
   "@keyframes study-enter-tilt-right { 0% { opacity: 0; transform: translate(14px, 18px) rotate(1.6deg) scale(0.97); } 68% { opacity: 1; transform: translate(-2px, -2px) rotate(-0.3deg) scale(1.004); } 100% { opacity: 1; transform: none; } }"
   "@keyframes study-enter-scale-snap { 0% { opacity: 0; transform: translateY(10px) scale(0.93); } 65% { opacity: 1; transform: translateY(-2px) scale(1.014); } 100% { opacity: 1; transform: none; } }"
   "@keyframes study-enter-glide-up { 0% { opacity: 0; transform: translateY(28px) scale(0.985); } 70% { opacity: 1; transform: translateY(-2px) scale(1.003); } 100% { opacity: 1; transform: none; } }"
   "@keyframes study-enter-fade { from { opacity: 0; } to { opacity: 1; } }"
   "@media (prefers-reduced-motion: reduce) { "
   ".study-stream-enter { animation-name: study-enter-fade !important; animation-duration: 180ms !important; animation-timing-function: ease-out !important; } }"
   ".study-jump-popover { position: fixed; bottom: 1.25rem; left: 50%; transform: translateX(-50%); z-index: 30; pointer-events: none; }"
   ".study-jump-popover[hidden] { display: none; }"
   ".study-jump-btn { pointer-events: auto; display: inline-flex; align-items: center; gap: 0.45rem; "
   "padding: 0.62rem 1.1rem; border-radius: 999px; border: 1px solid #7f1b1e; background: #9b2226; color: #ffffff; "
   "font-weight: 600; font-size: 0.92rem; cursor: pointer; box-shadow: 0 8px 24px rgb(29 31 35 / 0.22); }"
   ".study-jump-btn:hover { background: #811c1f; }"
   ".study-jump-btn:focus-visible { outline: 2px solid #1d1f23; outline-offset: 2px; }"
   ".sr-only { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; clip: rect(0, 0, 0, 0); white-space: nowrap; border: 0; }"
   ".study-card { background: var(--surface); border: 1px solid var(--border); border-radius: 0.85rem; "
   "padding: 1.5rem 1.5rem 1.4rem; box-shadow: 0 1px 2px rgb(29 31 35 / 0.04); }"
   ".study-card-meta { display: flex; align-items: center; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.65rem; }"
   ".study-focus-prompt { margin: 0 0 0.7rem; font-size: 0.96rem; font-weight: 600; color: var(--muted); line-height: 1.4; }"
   ".study-card-headword { margin: 0; font-size: clamp(1.9rem, 4vw, 2.6rem); letter-spacing: -0.02em; color: var(--ink); }"
   ".study-card-front-actions { display: flex; gap: 0.65rem; flex-wrap: wrap; align-items: center; margin-top: 1.35rem; }"
   ".study-card-back { margin-top: 1.25rem; padding-top: 1.15rem; border-top: 1px solid var(--border); }"
   ".study-back-block { margin-top: 1rem; }"
   ".study-back-block:first-child { margin-top: 0; }"
   ".study-back-heading { margin: 0 0 0.5rem; font-size: 0.86rem; text-transform: uppercase; letter-spacing: 0.04em; color: var(--muted); }"
   ".study-extra-details-section { margin-top: 1rem; }"
   "sb-details.study-extra-details { "
   "--sb-surface-card: #faf9f6; --sb-surface-hover: #f3f1ea; --sb-border: #e4e1d8; "
   "--sb-text-1: #1d1f23; --sb-text-2: #5a606c; --sb-text-muted: #5a606c; "
   "--sb-brand-light: #9b2226; --sb-radius: 0.6rem; --sb-notch: 0; }"
   "sb-details.study-extra-details::part(summary) { font-size: 0.92rem; padding: 0.72rem 0.95rem; }"
   "sb-details.study-extra-details::part(content) { padding: 0.9rem 1rem; background: #ffffff; color: #1d1f23; }"
   ".study-extra-details-body .study-back-block:first-child, .study-extra-details-body .lemma-pitfall:first-child { margin-top: 0; }"
   ".study-lookup-strip { margin-top: 1.15rem; padding: 0.85rem 1rem; border-radius: 0.6rem; background: #faf9f6; "
   "border: 1px solid var(--border); display: flex; flex-direction: column; gap: 0.6rem; }"
   ".study-lookup-row { display: flex; align-items: center; gap: 0.5rem; flex-wrap: wrap; }"
   ".study-rating-panel { margin-top: 1.3rem; padding-top: 1.1rem; border-top: 1px solid var(--border); }"
   ".study-rating-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 0.55rem; }"
   ".study-rating-btn { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 0.15rem; "
   "padding: 0.72rem 0.6rem; border-radius: 0.6rem; border: 1px solid var(--border); background: #faf9f6; "
   "color: var(--ink); cursor: pointer; font-weight: 600; font-size: 0.95rem; }"
   ".study-rating-btn:hover { border-color: var(--accent); background: var(--accent-soft); }"
   ".study-rating-again:hover { border-color: #b42318; background: #fef3f2; }"
   ".study-rating-good { border-color: #d7c7c8; background: #fffafa; }"
   ".study-rating-interval { font-size: 0.82rem; font-weight: 500; color: var(--muted); font-variant-numeric: tabular-nums; }"
   ".study-rating-key { font-size: 0.72rem; color: var(--muted); font-weight: 500; }"
   ".study-back-footer { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 0.6rem; margin-top: 0.9rem; }"
   ".study-shortcut-hint { font-size: 0.8rem; color: var(--muted); }"
   ".study-preview-notice { background: #fff8eb; border: 1px solid #e6b85c; border-radius: 0.7rem; padding: 0.85rem 1.05rem; "
   "margin-bottom: 1.15rem; display: flex; justify-content: space-between; align-items: center; gap: 0.85rem; flex-wrap: wrap; }"
   ".study-preview-notice-copy { margin: 0; font-size: 0.92rem; color: var(--ink); flex: 1 1 20rem; }"
   ".study-migration-banner { background: #e7f5ec; border: 1px solid #9bd1b0; border-radius: 0.7rem; padding: 0.85rem 1.05rem; "
   "margin-bottom: 1.15rem; display: flex; justify-content: space-between; align-items: center; gap: 0.85rem; flex-wrap: wrap; }"
   ".study-migration-banner p { margin: 0; font-size: 0.92rem; color: #164b2c; font-weight: 500; flex: 1 1 20rem; }"
   ".study-preview-dir-picker { display: inline-flex; align-items: center; gap: 0.35rem; font-size: 0.82rem; font-weight: 600; color: var(--muted); }"
   ".study-preview-dir-picker select { padding: 0.28rem 0.55rem; border: 1px solid var(--border); border-radius: 0.45rem; "
   "background: var(--surface); color: var(--ink); font: inherit; font-weight: 500; }"
   ".study-modal-form { display: flex; flex-direction: column; gap: 0.85rem; }"
   ".study-modal-form label { display: flex; flex-direction: column; gap: 0.3rem; font-size: 0.9rem; font-weight: 600; color: var(--ink); }"
   ".study-modal-form input, .study-modal-form textarea, .study-modal-form select { padding: 0.55rem 0.65rem; border: 1px solid var(--border); "
   "border-radius: 0.45rem; font: inherit; font-weight: 400; color: var(--ink); background: var(--surface); }"
   ".study-production-prompt { margin-top: 0.35rem; }"
   ".study-recognition-examples { margin-top: 0.9rem; }"
   ".study-example-sense-meta { display: flex; align-items: center; gap: 0.4rem; flex-wrap: wrap; margin-bottom: 0.2rem; }"
   ".study-example-list { list-style: none; padding: 0; margin: 0.35rem 0 0; display: grid; gap: 0.3rem; }"
   ".study-example-item { font-size: 0.96rem; color: var(--ink); line-height: 1.48; }"
   ".study-example-blank { font-weight: 700; color: var(--accent); letter-spacing: 0.04em; padding: 0 0.08rem; }"
   ".study-example-en { color: var(--muted); }"
   ".study-prompt-sense-list { margin: 0; padding-left: 1.25rem; display: grid; gap: 0.65rem; }"
   ".study-prompt-gloss { font-size: 1.15rem; font-weight: 700; color: var(--ink); }"
   ".study-aspect-pill { background: #eef4fb; color: #1d4f8c; }"
   ".study-card-header-row { display: flex; justify-content: space-between; align-items: center; gap: 0.6rem; flex-wrap: wrap; margin-bottom: 0.65rem; }"
   ".study-card-header-row .study-card-meta { margin-bottom: 0; }"
   ".study-answer-reveal { margin-bottom: 1rem; padding-bottom: 0.85rem; border-bottom: 1px solid var(--border); }"
   ".study-personal-note-box { margin-top: 1.1rem; padding: 0.9rem 1rem; border-radius: 0.6rem; background: #faf9f6; border: 1px solid var(--border); }"
   ".study-personal-note-text { margin: 0.35rem 0 0.65rem; white-space: pre-wrap; color: var(--ink); font-size: 0.94rem; }"
   ".study-note-notice { margin: 0 0 0.6rem; padding: 0.55rem 0.7rem; border-radius: 0.45rem; "
   "background: #fff8eb; border: 1px solid #e6b85c; color: #1d1f23; font-size: 0.84rem; }"
   ".study-note-form { display: flex; flex-direction: column; gap: 0.55rem; }"
   ".study-note-form textarea { padding: 0.55rem 0.65rem; border: 1px solid var(--border); border-radius: 0.45rem; "
   "font: inherit; color: var(--ink); background: var(--surface); resize: vertical; }"
   ".study-note-actions { display: flex; gap: 0.45rem; flex-wrap: wrap; align-items: center; }"
   ".study-tz-row { display: flex; gap: 0.45rem; flex-wrap: wrap; align-items: center; }"
   ".study-tz-row input { flex: 1 1 12rem; }"
   ".study-preset-row { display: flex; gap: 0.45rem; flex-wrap: wrap; }"
   ".study-field-help { margin: 0; font-size: 0.82rem; font-weight: 400; color: var(--muted); }"
   ".known-lemma-list { list-style: none; padding: 0; margin: 0; display: grid; gap: 0.65rem; }"
   ".known-lemma-item { display: flex; justify-content: space-between; align-items: flex-start; gap: 0.75rem; "
   "padding: 0.75rem 0.85rem; border: 1px solid var(--border); border-radius: 0.55rem; background: #faf9f6; }"
   ".known-lemma-meta { display: flex; align-items: baseline; gap: 0.45rem; flex-wrap: wrap; }"
   ".known-lemma-actions { display: flex; gap: 0.45rem; flex-wrap: wrap; flex-shrink: 0; }"
   ".landing-shell { max-width: 56rem; }"
   ".landing-hero { background: var(--surface); border: 1px solid var(--border); border-radius: 0.85rem; "
   "padding: 2rem 1.85rem 1.75rem; margin-bottom: 1.35rem; }"
   ".landing-eyebrow { margin: 0 0 0.55rem; font-size: 0.82rem; font-weight: 700; text-transform: uppercase; "
   "letter-spacing: 0.06em; color: var(--accent); }"
   ".landing-hero h1 { margin: 0 0 0.75rem; font-size: clamp(1.75rem, 3.6vw, 2.35rem); line-height: 1.18; "
   "letter-spacing: -0.025em; color: var(--ink); max-width: 34ch; }"
   ".landing-hero-lead { margin: 0 0 1.25rem; font-size: 1.05rem; line-height: 1.62; color: #363b44; max-width: 58ch; }"
   ".landing-cta-row { display: flex; align-items: center; gap: 0.65rem; flex-wrap: wrap; }"
   ".landing-cta-primary { padding: 0.72rem 1.25rem; font-size: 1rem; font-weight: 600; border-radius: 0.55rem; "
   "background: var(--accent); border: 1px solid var(--accent); color: #ffffff; text-decoration: none; "
   "display: inline-flex; align-items: center; gap: 0.35rem; }"
   ".landing-cta-primary:hover { background: #7f1b1f; border-color: #7f1b1f; }"
   ".landing-cta-primary:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }"
   ".landing-cta-secondary { padding: 0.72rem 1.15rem; font-size: 0.98rem; font-weight: 600; border-radius: 0.55rem; "
   "background: #faf9f6; border: 1px solid #d7d2c5; color: var(--ink); text-decoration: none; display: inline-flex; align-items: center; }"
   ".landing-cta-secondary:hover { background: #f1efe8; border-color: #bfb8a8; }"
   ".landing-cta-secondary:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }"
   ".landing-cta-note { margin: 0.7rem 0 0; font-size: 0.86rem; color: var(--muted); }"
   ".landing-ref-strip { display: flex; align-items: center; gap: 0.5rem 0.95rem; flex-wrap: wrap; "
   "margin-top: 1.25rem; padding-top: 1rem; border-top: 1px solid var(--border); font-size: 0.88rem; color: var(--muted); }"
   ".landing-ref-link { color: var(--accent); font-weight: 600; text-decoration: none; }"
   ".landing-ref-link:hover { text-decoration: underline; }"
   ".landing-section { background: var(--surface); border: 1px solid var(--border); border-radius: 0.85rem; "
   "padding: 1.65rem 1.75rem; margin-top: 1.25rem; }"
   ".landing-section-kicker { margin: 0 0 0.35rem; font-size: 0.78rem; font-weight: 700; text-transform: uppercase; "
   "letter-spacing: 0.06em; color: var(--muted); }"
   ".landing-section h2 { margin: 0 0 0.65rem; font-size: clamp(1.28rem, 2.4vw, 1.55rem); line-height: 1.25; "
   "letter-spacing: -0.015em; color: var(--ink); }"
   ".landing-prose { margin: 0 0 0.85rem; font-size: 0.98rem; line-height: 1.62; color: #363b44; max-width: 64ch; }"
   ".landing-prose:last-child { margin-bottom: 0; }"
   ".landing-chart-card { margin-top: 1.15rem; padding: 1.1rem 1.15rem 1rem; border-radius: 0.7rem; "
   "background: #faf9f6; border: 1px solid var(--border); }"
   ".landing-chart-head { display: flex; justify-content: space-between; align-items: baseline; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.65rem; }"
   ".landing-chart-title { margin: 0; font-size: 0.96rem; font-weight: 700; color: var(--ink); }"
   ".landing-chart-sub { margin: 0; font-size: 0.82rem; color: var(--muted); }"
   ".landing-chart-svg { display: block; width: 100%; height: auto; touch-action: pan-y; cursor: crosshair; }"
   ".landing-chart-controls { display: flex; flex-direction: column; gap: 0.55rem; margin-top: 0.8rem; "
   "padding-top: 0.75rem; border-top: 1px solid var(--border); }"
   ".landing-chart-slider-row { display: flex; align-items: center; gap: 0.75rem; flex-wrap: wrap; }"
   ".landing-chart-slider-label { font-size: 0.84rem; font-weight: 600; color: var(--muted); white-space: nowrap; }"
   ".landing-chart-slider { flex: 1 1 14rem; accent-color: var(--accent); cursor: pointer; }"
   ".landing-chart-readout { margin: 0; font-size: 0.9rem; font-weight: 500; color: var(--ink); font-variant-numeric: tabular-nums; }"
   ".landing-milestone-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 0.75rem; margin-top: 0.95rem; }"
   ".landing-milestone-card { text-align: left; width: 100%; background: var(--surface); border: 1px solid var(--border); "
   "border-radius: 0.6rem; padding: 0.78rem 0.9rem; cursor: pointer; font: inherit; color: inherit; "
   "transition: border-color 140ms ease, background-color 140ms ease; }"
   ".landing-milestone-card:hover { border-color: #d98d91; background: #fffdfd; }"
   ".landing-milestone-card[aria-pressed=true] { border-color: var(--accent); background: var(--accent-soft); }"
   ".landing-milestone-card:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }"
   ".landing-milestone-label { display: block; font-size: 0.8rem; font-weight: 700; text-transform: uppercase; "
   "letter-spacing: 0.04em; color: var(--muted); }"
   ".landing-milestone-value { display: block; font-size: 1.48rem; font-weight: 700; color: var(--accent); "
   "font-variant-numeric: tabular-nums; line-height: 1.25; margin: 0.15rem 0; }"
   ".landing-milestone-desc { display: block; font-size: 0.82rem; color: var(--muted); line-height: 1.38; }"
   ".landing-attribution { margin: 0.85rem 0 0; font-size: 0.8rem; color: var(--muted); line-height: 1.5; }"
   ".landing-attribution a { color: var(--muted); text-decoration: underline; text-underline-offset: 0.16em; }"
   ".landing-attribution a:hover { color: var(--accent); }"
   ".landing-method-layout { display: grid; grid-template-columns: minmax(0, 1.15fr) minmax(0, 0.95fr); gap: 1.25rem; align-items: start; margin-top: 0.35rem; }"
   ".landing-concept-figure { margin: 0; padding: 0.85rem 0.95rem 0.75rem; border-radius: 0.65rem; "
   "background: #faf9f6; border: 1px dashed #d7d2c5; }"
   ".landing-concept-head { display: flex; align-items: center; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.45rem; }"
   ".landing-concept-badge { display: inline-block; padding: 0.1rem 0.5rem; border-radius: 999px; font-size: 0.72rem; "
   "font-weight: 700; text-transform: uppercase; letter-spacing: 0.05em; background: #edeae2; color: var(--muted); }"
   ".landing-concept-caption { margin: 0.45rem 0 0; font-size: 0.8rem; color: var(--muted); line-height: 1.45; }"
   ".landing-concept-svg { display: block; width: 100%; height: auto; }"
   ".landing-pillars-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0.9rem; margin-top: 1rem; }"
   ".landing-pillar-card { padding: 1rem 1.1rem; border-radius: 0.65rem; background: #faf9f6; border: 1px solid var(--border); }"
   ".landing-pillar-card h3 { margin: 0 0 0.45rem; font-size: 1rem; color: var(--ink); }"
   ".landing-pillar-card p { margin: 0; font-size: 0.92rem; line-height: 1.58; color: #363b44; }"
   ".landing-bottom-cta { background: var(--surface); border: 1px solid var(--border); border-radius: 0.85rem; "
   "padding: 1.55rem 1.75rem; margin-top: 1.25rem; display: flex; flex-direction: column; gap: 0.85rem; }"
   ".landing-bottom-cta h2 { margin: 0; font-size: 1.28rem; color: var(--ink); }"
   ".landing-bottom-cta p { margin: 0; font-size: 0.95rem; color: var(--muted); max-width: 58ch; }"
   "@media (max-width: 760px) { "
   ".landing-hero, .landing-section, .landing-bottom-cta { padding: 1.25rem 1.1rem; } "
   ".landing-milestone-grid { grid-template-columns: 1fr; } "
   ".landing-method-layout { grid-template-columns: 1fr; } "
   ".landing-pillars-grid { grid-template-columns: 1fr; } }"
   "@media (prefers-reduced-motion: reduce) { "
   ".landing-milestone-card { transition: none; } }"
   "@media (max-width: 600px) { "
   ".study-card { padding: 1.15rem 1rem; } "
   ".study-rating-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } "
   ".known-lemma-item { flex-direction: column; } }"
   shared-css))

(defn- pos-label [pos]
  (get pos-labels pos (name pos)))

(defn- sign-in-href [return-to]
  (if (and (string? return-to) (seq return-to))
    (str "/auth/sign-in?return-to="
         (java.net.URLEncoder/encode return-to java.nio.charset.StandardCharsets/UTF_8))
    "/auth/sign-in"))

(defn- brand-mark-svg []
  [:svg.app-brand-mark {:viewBox "0 0 32 32" :width "24" :height "24" :aria-hidden "true" :focusable "false"}
   [:rect {:width "32" :height "32" :rx "7" :fill "#9b2226"}]
   [:path {:d "M10 8.5h4.2v11.3h8.3V23.5H10V8.5z" :fill "#faf9f6"}]
   [:rect {:x "17.5" :y "8.5" :width "5" :height "3.2" :rx "1" :fill "#f3d5b5"}]])

(defn- top-nav-bar [{:keys [active auth-claims return-to]}]
  [:nav.app-topbar {:aria-label "Primary navigation"}
   [:div.app-nav-group
    [:a.app-brand
     (cond-> {:href (ui/href :lemma/landing-page {})
              :data-nav-link "brand"
              :aria-label brand-name}
       (= :landing active) (assoc :aria-current "page"))
     (brand-mark-svg)
     [:span.app-brand-name brand-name]]
    [:div.app-nav-links
     [:a.app-nav-link
      (cond-> {:href (ui/href :lemma/study-page {})
               :data-nav-link "study"}
        (= :study active) (assoc :aria-current "page"))
      "Study"]
     [:a.app-nav-link
      (cond-> {:href (ui/href :lemma/catalogue-page {})
               :data-nav-link "reference"}
        (= :reference active) (assoc :aria-current "page"))
      "Lemma Reference"]
     [:a.app-nav-link
      (cond-> {:href (ui/href :lemma/inflection-guide-page {})
               :data-nav-link "inflections"}
        (= :inflections active) (assoc :aria-current "page"))
      "Inflection Guide"]
     [:a.app-nav-link
      (cond-> {:href (ui/href :lemma/glossary-page {})
               :data-nav-link "glossary"}
        (= :glossary active) (assoc :aria-current "page"))
      "Glossary"]]]
   [:div.app-auth-controls
    (if-let [email (:email auth-claims)]
      (list
       [:a.app-nav-link {:href "/auth/account"
                         :data-nav-link "account"
                         :data-signed-in-email email
                         :title "Account settings"}
        email]
       [:form.app-auth-form {:method "post" :action "/auth/logout"}
        [:button.lemma-btn.lemma-btn-sm {:type "submit"} "Sign out"]])
      [:a.lemma-btn.lemma-btn-sm {:href (sign-in-href return-to)} "Sign in"])]])

(defn- profile-href [slug return-to]
  (ui/href :lemma/profile-page
           (cond-> {:path-params {:slug slug}}
             return-to (assoc :query-params {:return-to return-to}))))

(defn- audio-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaAudioControllerInitialized || import('/assets/lemma-audio.js')"}])

(defn- reference-scroll-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaReferenceScrollInitialized || import('/assets/reference-scroll.js')"}])

(defn- inflection-guide-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaInflectionGuideInitialized || import('/assets/inflection-guide.js').catch(() => {})"}])

(defn- glossary-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaGlossaryInitialized || import('/assets/learner-glossary.js').catch(() => {})"}])

(defn- landing-charts-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaLandingChartsInitialized || import('/assets/landing-charts.js').catch(() => {})"}])

(defn- glossary-data-node []
  [:div#learner-glossary-data
   {:hidden true
    :aria-hidden "true"
    :data-ignore-morph "true"
    :data-glossary-json (logic/glossary-client-json)}])

;; --- Curated Learner Glossary Triggers & Standalone Page ---

(defn- merge-class [base extra]
  (if (seq extra) (str base " " extra) base))

(defn- glossary-term
  ([slug label] (glossary-term slug label nil))
  ([slug label attrs]
   (if-let [entry (logic/glossary-entry slug)]
     [:button
      (-> (dissoc (or attrs {}) :class)
          (assoc :type "button"
                 :class (merge-class "glossary-trigger" (:class attrs))
                 :data-glossary-term (:slug entry)
                 :title (str "Look up \"" (:title entry) "\" in Learner Glossary")))
      label]
     label)))

(defn- glossary-pill
  ([slug label] (glossary-pill slug label nil))
  ([slug label attrs]
   (if-let [entry (logic/glossary-entry slug)]
     [:button
      (-> (dissoc (or attrs {}) :class)
          (assoc :type "button"
                 :class (merge-class "lemma-pill glossary-trigger-pill" (:class attrs))
                 :data-glossary-term (:slug entry)
                 :title (str "Look up \"" (:title entry) "\" in Learner Glossary")))
      label]
     [:span (assoc (or attrs {}) :class (merge-class "lemma-pill" (:class attrs))) label])))

(defn- pos-pill
  ([pos] (pos-pill pos nil))
  ([pos attrs]
   (glossary-pill (get logic/pos->glossary-slug pos) (pos-label pos) attrs)))

(defn- register-pill
  ([register] (register-pill register nil))
  ([register attrs]
   (glossary-pill "register" register attrs)))

(defn- glossary-prose [text]
  (when (seq text)
    (for [{:keys [text glossary-slug]} (logic/link-glossary-prose text)]
      (if glossary-slug
        (glossary-term glossary-slug text)
        text))))

(defn- page-footer []
  [:footer.lemma-footer
   [:p {:id "lemma-brand-footer"}
    [:strong brand-name] " — " brand-tagline]
   [:p {:id "lemma-corpus-attribution"}
    "Original plain-English A1–B2 Polish learner explanations. "
    (glossary-term "frequency-rank" "Frequency rankings")
    " and "
    (glossary-term "corpus-coverage" "corpus coverage")
    " are derived from the "
    [:a {:href "https://kwjp.pl" :target "_blank" :rel "noopener noreferrer"} "KWJP100"]
    " balanced Corpus of Contemporary Polish (2011–2020, IPI PAN), licensed under "
    [:a {:href "https://creativecommons.org/licenses/by/4.0/" :target "_blank" :rel "noopener noreferrer"} "CC-BY 4.0"]
    "; everyday "
    (glossary-term "surface-form" "surface forms")
    " are editorially curated for learners."]])

(defn- learner-glossary-modal []
  [:sb-modal#learner-glossary-modal.glossary-modal
   {:heading "Learner Glossary"
    :close-label "Close Learner Glossary"
    :data-ignore-morph "true"}
   [:div.glossary-overlay-toolbar
    [:div.glossary-overlay-nav
     [:button#glossary-overlay-back-btn.lemma-btn.lemma-btn-sm
      {:type "button"
       :hidden true
       :data-glossary-overlay-back "true"}
      "← Back"]]
    [:a#glossary-overlay-expand-link.lemma-btn.lemma-btn-sm
     {:href (logic/glossary-href)
      :data-glossary-expand-link "true"}
     "Open full glossary ↗"]]
   [:div.glossary-overlay-search-wrap
    [:input#glossary-overlay-search.glossary-overlay-search
     {:type "search"
      :placeholder "Search another term (e.g. gen., impf., fleeting e, FSRS, dopełniacz)..."
      :aria-label "Search Learner Glossary inside overlay"
      :autocomplete "off"}]
    [:ul#glossary-overlay-search-results.glossary-overlay-results
     {:hidden true
      :aria-label "Matching glossary entries"}]]
   [:article#glossary-overlay-entry {:data-glossary-overlay-entry "true"}
    [:div.glossary-entry-header
     [:h3#glossary-overlay-title.glossary-entry-title {:tabindex "-1"} ""]
     [:span#glossary-overlay-category.lemma-pill.lemma-pill-muted ""]]
    [:p#glossary-overlay-polish-name.glossary-polish-name {:hidden true} ""]
    [:p#glossary-overlay-lead.glossary-lead ""]
    [:div#glossary-overlay-examples-wrap {:hidden true}
     [:h4.glossary-subhead "Examples"]
     [:ul#glossary-overlay-examples.glossary-examples]]
    [:p#glossary-overlay-aliases.glossary-aliases {:hidden true} ""]
    [:div#glossary-overlay-related-wrap {:hidden true}
     [:h4.glossary-subhead "Related glossary entries"]
     [:div#glossary-overlay-related.glossary-links-row]]
    [:div#glossary-overlay-inflections-wrap {:hidden true}
     [:h4.glossary-subhead "Inflection Guide sections"]
     [:div#glossary-overlay-inflections.glossary-links-row]]]
   [:button.lemma-btn {:type "button" :slot "footer" :data-sb-close "close"} "Close"]])

(defn- glossary-entry-card [{:keys [slug title category-slug category-label polish-name aliases
                                    lead examples related-glossary inflection-links href]}
                            focused-slug]
  (let [focused? (= slug focused-slug)]
    [:article.glossary-card
     (cond-> {:id (str "glossary-entry-" slug)
              :data-glossary-entry-card slug
              :data-glossary-category category-slug}
       focused? (assoc :data-glossary-focused "true"))
     [:div.glossary-card-title-row
      [:h3 title]
      [:div {:style "display: inline-flex; align-items: center; gap: 0.5rem; flex-wrap: wrap;"}
       [:span.lemma-pill.lemma-pill-muted category-label]
       [:a.glossary-card-share
        {:href href
         :data-glossary-focus-link slug
         :title (str "Direct link to " title)}
        "Link"]]]
     (when (seq polish-name)
       [:p.glossary-polish-name (str "Polish: " polish-name)])
     [:p.glossary-lead lead]
     (when (seq examples)
       [:div
        [:h4.glossary-subhead "Examples"]
        [:ul.glossary-examples
         (for [ex examples]
           [:li ex])]])
     (when (seq aliases)
       [:p.glossary-aliases
        (str "Also searched as: " (str/join ", " aliases))])
     (when (seq related-glossary)
       [:div
        [:h4.glossary-subhead "Related glossary entries"]
        [:div.glossary-links-row
         (for [r-slug related-glossary
               :let [target (logic/glossary-entry r-slug)]
               :when target]
           [:a.glossary-related-btn
            {:href (:href target)
             :data-glossary-focus-link (:slug target)}
            (:title target)])]])
     (when (seq inflection-links)
       [:div
        [:h4.glossary-subhead "Inflection Guide"]
        [:div.glossary-links-row
         (for [{:keys [tab-slug tab-index class-key label href]} inflection-links]
           [:a.inflection-class-badge
            (cond-> {:href href
                     :data-inflection-class-link "true"
                     :data-inflection-tab tab-slug
                     :data-inflection-tab-index (str tab-index)
                     :data-inflection-label label}
              (seq class-key) (assoc :data-inflection-class class-key))
            label])]])]))

;; --- Polish Inflection Badges & Five-Tab Guide ---

(defn- inflection-class-badge
  ([entry] (inflection-class-badge entry {}))
  ([{:keys [class-key pos show-pos? label short-label tab-key tab-index linkable? href]}
    {:keys [compact?]}]
   (let [base-text (if compact? short-label label)
         display-text (if (and show-pos? pos)
                        (str (pos-label pos) ": " base-text)
                        base-text)]
     (if linkable?
       [:a
        {:href href
         :class (if compact?
                  "inflection-class-badge inflection-class-badge-compact"
                  "inflection-class-badge")
         :data-inflection-class-link "true"
         :data-inflection-class class-key
         :data-inflection-tab tab-key
         :data-inflection-tab-index (str tab-index)
         :data-inflection-label label
         :title (str "Open Inflection Guide: " label)}
        display-text]
       (glossary-pill
        "invariable"
        display-text
        {:class (if compact?
                  "lemma-pill-muted inflection-invariable-badge inflection-class-badge-compact"
                  "lemma-pill-muted inflection-invariable-badge")
         :data-inflection-invariable "true"
         :data-inflection-class class-key})))))

(defn- row-inflection-badges [inflection-classes]
  (when (seq inflection-classes)
    (for [entry inflection-classes]
      (inflection-class-badge entry {:compact? true}))))

(defn- lemma-morphology-strip [profile {:keys [surface-role]}]
  (let [{:keys [classes principal-parts inflection-note has-inflection?]}
        (logic/resolve-profile-inflections profile)]
    (when has-inflection?
      [:div.lemma-morphology-strip
       {:data-lemma-morphology "true"
        :data-morphology-role (name (or surface-role :profile))}
       (when (or (seq classes) principal-parts)
         [:div.inflection-meta-row
          (for [entry classes]
            (inflection-class-badge entry {}))
          (when principal-parts
            [:span.inflection-principal-parts {:data-principal-parts "true"}
             [:span.inflection-principal-label
              (glossary-term "principal-parts" "Principal parts:")]
             (:text principal-parts)])])
       (when inflection-note
         [:p.inflection-note {:data-inflection-note "true"}
          (glossary-prose inflection-note)])])))

(def ^:private adj-stem-by-class
  {"adj-hard" "hard"
   "adj-velar" "velar"
   "adj-soft" "soft"})

(defn- inflection-section-attrs [section-key label highlight-class-key]
  (cond-> {:data-inflection-section section-key
           :data-inflection-label label}
    (= section-key highlight-class-key)
    (assoc :data-inflection-highlighted "true")))

(defn- adj-stem-attrs [stem active-adj-stem]
  (cond-> {:data-adj-stem stem}
    (= stem active-adj-stem)
    (assoc :data-adj-stem-highlighted "true")))

(defn- inflect-form [stem ending]
  [:span stem (when (seq ending) [:strong.inflect-end ending])])

(def ^:private inflection-case-label-specs
  {"Nom" [["nominative" "Nom"]]
   "Gen" [["genitive" "Gen"]]
   "Dat" [["dative" "Dat"]]
   "Acc" [["accusative" "Acc"]]
   "Instr" [["instrumental" "Instr"]]
   "Loc" [["locative" "Loc"]]
   "Voc" [["vocative" "Voc"]]
   "Nom/Acc" [["nominative" "Nom"] [nil "/"] ["accusative" "Acc"]]
   "Nom / Acc" [["nominative" "Nom"] [nil " / "] ["accusative" "Acc"]]
   "Gen / Acc" [["genitive" "Gen"] [nil " / "] ["accusative" "Acc"]]
   "Gen / Loc" [["genitive" "Gen"] [nil " / "] ["locative" "Loc"]]
   "Gen / Dat / Loc" [["genitive" "Gen"] [nil " / "] ["dative" "Dat"] [nil " / "] ["locative" "Loc"]]
   "Instr / Loc" [["instrumental" "Instr"] [nil " / "] ["locative" "Loc"]]
   "Nom sg" [["nominative" "Nom"] [nil " "] ["singular-plural" "sg"]]
   "Nom pl" [["nominative" "Nom"] [nil " "] ["singular-plural" "pl"]]
   "Gen sg" [["genitive" "Gen"] [nil " "] ["singular-plural" "sg"]]
   "Acc sg (f)" [["accusative" "Acc"] [nil " "] ["singular-plural" "sg"] [nil " ("] ["feminine" "f"] [nil ")"]]
   "Instr/Loc sg" [["instrumental" "Instr"] [nil "/"] ["locative" "Loc"] [nil " "] ["singular-plural" "sg"]]
   "Gen/Loc pl" [["genitive" "Gen"] [nil "/"] ["locative" "Loc"] [nil " "] ["singular-plural" "pl"]]
   "Present" [["non-past" "Present"]]
   "Future" [["non-past" "Future"]]
   "Past / Imp" [["past-tense" "Past"] [nil " / "] ["imperative" "Imp"]]
   "Future (impf.)" [["compound-future" "Future (impf.)"]]
   "Conditional" [["conditional" "Conditional"]]
   "Conj. I / II" [["inflection-class" "Conj. I / II"]]
   "Conj. III" [["inflection-class" "Conj. III"]]
   "Plural" [["singular-plural" "Plural"]]})

(defn- inflection-case-label [label]
  (if-let [parts (get inflection-case-label-specs label)]
    (for [[slug text] parts]
      (if slug
        (glossary-term slug text)
        text))
    label))

(defn- noun-subtype-card [{:keys [class-key title title-glossary-slug exemplar note rows highlight-class-key]}]
  [:article.inflect-card
   (inflection-section-attrs class-key title highlight-class-key)
   [:div.inflect-card-head
    [:h3 (if title-glossary-slug
           (glossary-term title-glossary-slug title)
           title)]
    [:span.inflect-exemplar (str "e.g. " exemplar)]]
   [:div.inflect-table-wrap
    [:table.inflect-table
     [:thead
      [:tr
       [:th (glossary-term "grammatical-case" "Case")]
       [:th (glossary-term "singular-plural" "Singular")]
       [:th (glossary-term "singular-plural" "Plural")]]]
     [:tbody
      (for [[case-label sg pl] rows]
        [:tr
         [:th.inflect-case {:scope "row"} (inflection-case-label case-label)]
         [:td sg]
         [:td pl]])]]]
   (when (seq note)
     [:p.inflect-card-note (glossary-prose note)])])

(defn- nouns-tab-panel [highlight-class-key]
  (let [card (fn [m] (noun-subtype-card (assoc m :highlight-class-key highlight-class-key)))]
    [:div {:slot "nouns" :data-inflection-tab-panel "nouns"}
     [:p.inflect-tab-intro
      (glossary-prose "Polish nouns decline across 7 cases according to grammatical gender and stem ending. Bolded endings sit on familiar everyday exemplars.")]
     [:div.inflect-helper-box
      [:strong (glossary-term "stem-alternation" "Common stem alternations") ": "]
      (glossary-prose "ó ↔ o (stół → stołu), ą ↔ ę (mąż → męża), fleeting e (pies → psa, okno → okien), and palatalizations before -e/-i (k→c, g→dz, ch→sz, t→ci, d→dzi, ł→l, r→rz).")]
     [:div.inflect-grid
      (card
       {:class-key "noun-masc-personal"
        :title "Masc. personal (standard)"
        :title-glossary-slug "masculine-personal"
        :exemplar "student, pan, brat"
        :note "Acc sg = Gen sg (-a); Acc pl = Gen pl (-ów/-i/-y). Nom pl softens hard stems (-i/-y) or takes -owie (panowie)."
        :rows [["Nom" (inflect-form "student" "") (inflect-form "studen" "ci")]
               ["Gen" (inflect-form "student" "a") (inflect-form "student" "ów")]
               ["Dat" (inflect-form "student" "owi") (inflect-form "student" "om")]
               ["Acc" (inflect-form "student" "a") (inflect-form "student" "ów")]
               ["Instr" (inflect-form "student" "em") (inflect-form "student" "ami")]
               ["Loc" (inflect-form "studen" "cie") (inflect-form "student" "ach")]
               ["Voc" (inflect-form "studen" "cie") (inflect-form "studen" "ci")]]})
      (card
       {:class-key "noun-masc-personal-a"
        :title "Masc. personal (-a)"
        :title-glossary-slug "masculine-personal"
        :exemplar "kolega, mężczyzna, dentysta"
        :note "Singular follows feminine -a endings while adjectives remain masculine; plural switches to masculine personal (koledzy, mężczyźni)."
        :rows [["Nom" (inflect-form "koleg" "a") (inflect-form "koledz" "y")]
               ["Gen" (inflect-form "koleg" "i") (inflect-form "koleg" "ów")]
               ["Dat" (inflect-form "koledz" "e") (inflect-form "koleg" "om")]
               ["Acc" (inflect-form "koleg" "ę") (inflect-form "koleg" "ów")]
               ["Instr" (inflect-form "koleg" "ą") (inflect-form "koleg" "ami")]
               ["Loc" (inflect-form "koledz" "e") (inflect-form "koleg" "ach")]
               ["Voc" (inflect-form "koleg" "o") (inflect-form "koledz" "y")]]})
      (card
       {:class-key "noun-masc-animate"
        :title "Masc. animate"
        :title-glossary-slug "masculine-animate"
        :exemplar "kot, pies"
        :note "Acc sg = Gen sg (-a), while plural is non-masculine-personal so Acc pl = Nom pl (-y/-i/-e). Fleeting e drops in oblique forms (pies → psa)."
        :rows [["Nom" (inflect-form "kot" "") (inflect-form "kot" "y")]
               ["Gen" (inflect-form "kot" "a") (inflect-form "kot" "ów")]
               ["Dat" (inflect-form "kot" "u") (inflect-form "kot" "om")]
               ["Acc" (inflect-form "kot" "a") (inflect-form "kot" "y")]
               ["Instr" (inflect-form "kot" "em") (inflect-form "kot" "ami")]
               ["Loc" (inflect-form "ko" "cie") (inflect-form "kot" "ach")]
               ["Voc" (inflect-form "ko" "cie") (inflect-form "kot" "y")]]})
      (card
       {:class-key "noun-masc-inanimate"
        :title "Masc. inanimate"
        :title-glossary-slug "masculine-inanimate"
        :exemplar "dom, stół, czas"
        :note "Acc = Nom in both sg and pl. Gen sg takes -u (abstracts, substances, many places) or -a (tools, fruits, body parts); Loc sg takes -e (softening stem: na stole) or -u (velars/soft stems: w domu)."
        :rows [["Nom" (inflect-form "dom" "") (inflect-form "dom" "y")]
               ["Gen" (inflect-form "dom" "u") (inflect-form "dom" "ów")]
               ["Dat" (inflect-form "dom" "owi") (inflect-form "dom" "om")]
               ["Acc" (inflect-form "dom" "") (inflect-form "dom" "y")]
               ["Instr" (inflect-form "dom" "em") (inflect-form "dom" "ami")]
               ["Loc" (inflect-form "dom" "u") (inflect-form "dom" "ach")]
               ["Voc" (inflect-form "dom" "u") (inflect-form "dom" "y")]]})
      (card
       {:class-key "noun-fem-a"
        :title "Fem. (-a)"
        :title-glossary-slug "feminine"
        :exemplar "kobieta, muzyka, książka"
        :note "Velar stems k/g take -i in Gen sg (muzyki) and soften k→c, g→dz in Dat/Loc sg (muzyce). Gen pl is usually zero-ending (kobiet, książek)."
        :rows [["Nom" (inflect-form "kobiet" "a") (inflect-form "kobiet" "y")]
               ["Gen" (inflect-form "kobiet" "y") (inflect-form "kobiet" "")]
               ["Dat" (inflect-form "kobie" "cie") (inflect-form "kobiet" "om")]
               ["Acc" (inflect-form "kobiet" "ę") (inflect-form "kobiet" "y")]
               ["Instr" (inflect-form "kobiet" "ą") (inflect-form "kobiet" "ami")]
               ["Loc" (inflect-form "kobie" "cie") (inflect-form "kobiet" "ach")]
               ["Voc" (inflect-form "kobiet" "o") (inflect-form "kobiet" "y")]]})
      (card
       {:class-key "noun-fem-i"
        :title "Fem. (-i)"
        :title-glossary-slug "feminine"
        :exemplar "pani, gospodyni"
        :note "Unique feminine pattern where Acc sg ends in -ą (panią) while Nom, Gen, Dat, Loc, and Voc sg share -i."
        :rows [["Nom" (inflect-form "pan" "i") (inflect-form "pani" "e")]
               ["Gen" (inflect-form "pan" "i") (inflect-form "pań" "")]
               ["Dat" (inflect-form "pan" "i") (inflect-form "pani" "om")]
               ["Acc" (inflect-form "pani" "ą") (inflect-form "pani" "e")]
               ["Instr" (inflect-form "pani" "ą") (inflect-form "pani" "ami")]
               ["Loc" (inflect-form "pan" "i") (inflect-form "pani" "ach")]
               ["Voc" (inflect-form "pan" "i") (inflect-form "pani" "e")]]})
      (card
       {:class-key "noun-fem-consonant"
        :title "Fem. (consonant)"
        :title-glossary-slug "feminine"
        :exemplar "noc, rzecz, miłość"
        :note "Ends in a soft or historically soft consonant; Acc sg = Nom sg, and Gen/Dat/Loc/Voc sg share -y or -i."
        :rows [["Nom" (inflect-form "noc" "") (inflect-form "noc" "e")]
               ["Gen" (inflect-form "noc" "y") (inflect-form "noc" "y")]
               ["Dat" (inflect-form "noc" "y") (inflect-form "noc" "om")]
               ["Acc" (inflect-form "noc" "") (inflect-form "noc" "e")]
               ["Instr" (inflect-form "noc" "ą") (inflect-form "noc" "ami")]
               ["Loc" (inflect-form "noc" "y") (inflect-form "noc" "ach")]
               ["Voc" (inflect-form "noc" "y") (inflect-form "noc" "e")]]})
      (card
       {:class-key "noun-neut-o-e"
        :title "Neut. (-o / -e)"
        :title-glossary-slug "neuter"
        :exemplar "okno, morze, mieszkanie"
        :note "Acc = Nom in both sg and pl; Nom/Acc pl ends in -a. Gen pl is usually zero-ending, inserting fleeting e to break clusters (okno → okien)."
        :rows [["Nom/Acc" (inflect-form "okn" "o") (inflect-form "okn" "a")]
               ["Gen" (inflect-form "okn" "a") (inflect-form "okien" "")]
               ["Dat" (inflect-form "okn" "u") (inflect-form "okn" "om")]
               ["Instr" (inflect-form "okn" "em") (inflect-form "okn" "ami")]
               ["Loc" (inflect-form "okni" "e") (inflect-form "okn" "ach")]
               ["Voc" (inflect-form "okn" "o") (inflect-form "okn" "a")]]})
      (card
       {:class-key "noun-neut-e-nasal"
        :title "Neut. (-ę)"
        :title-glossary-slug "neuter"
        :exemplar "imię, zwierzę"
        :note "Expands the stem with -en- (imię → imienia / imiona) or -ęt- (zwierzę → zwierzęcia / zwierzęta, gen pl zwierząt)."
        :rows [["Nom/Acc" (inflect-form "imi" "ę") (inflect-form "imion" "a")]
               ["Gen" (inflect-form "imieni" "a") (inflect-form "imion" "")]
               ["Dat" (inflect-form "imieni" "u") (inflect-form "imion" "om")]
               ["Instr" (inflect-form "imieni" "em") (inflect-form "imion" "ami")]
               ["Loc" (inflect-form "imieni" "u") (inflect-form "imion" "ach")]
               ["Voc" (inflect-form "imi" "ę") (inflect-form "imion" "a")]]})
      (card
       {:class-key "noun-neut-um"
        :title "Neut. (-um)"
        :title-glossary-slug "neuter"
        :exemplar "muzeum, centrum"
        :note "Invariable across all singular cases while modifying adjectives still decline (w nowym centrum); plural declines regularly (centra, centrów)."
        :rows [["Nom/Acc" (inflect-form "muze" "um") (inflect-form "muze" "a")]
               ["Gen" (inflect-form "muze" "um") (inflect-form "muze" "ów")]
               ["Dat" (inflect-form "muze" "um") (inflect-form "muze" "om")]
               ["Instr" (inflect-form "muze" "um") (inflect-form "muze" "ami")]
               ["Loc" (inflect-form "muze" "um") (inflect-form "muze" "ach")]
               ["Voc" (inflect-form "muze" "um") (inflect-form "muze" "a")]]})
      (card
       {:class-key "noun-plural-only"
        :title "Plural-only (plurale tantum)"
        :title-glossary-slug "plural-only"
        :exemplar "drzwi, okulary, spodnie"
        :note "No singular form; always pairs with plural verbs (drzwi są) and non-masculine-personal plural adjectives (otwarte drzwi). Count with collective numerals (dwoje drzwi)."
        :rows [["Nom/Acc" "—" (inflect-form "drzw" "i")]
               ["Gen" "—" (inflect-form "drzw" "i")]
               ["Dat" "—" (inflect-form "drzwi" "om")]
               ["Instr" "—" (inflect-form "drzwi" "ami")]
               ["Loc" "—" (inflect-form "drzwi" "ach")]
               ["Voc" "—" (inflect-form "drzw" "i")]]})]
     [:div.inflect-helper-box {:style "margin-top: 0.9rem; margin-bottom: 0;"}
      [:strong (glossary-term "adjective" "Adjectival nouns") " "]
      "(such as " [:em "polski"] " 'Polish language', " [:em "znajomy"] " 'acquaintance', " [:em "złoty"] " 'zloty') decline identically to adjectives. "
      [:a.lemma-connection-link
       {:href (logic/inflection-guide-href :adjectives)
        :data-inflection-switch-tab "adjectives"}
       "Jump to Adjectives tab →"]]]))

(defn- adj-cell [active-adj-stem hard velar soft]
  [:span
   [:span.inflect-stem-chip (adj-stem-attrs "hard" active-adj-stem) hard]
   " · "
   [:span.inflect-stem-chip (adj-stem-attrs "velar" active-adj-stem) velar]
   " · "
   [:span.inflect-stem-chip (adj-stem-attrs "soft" active-adj-stem) soft]])

(defn- adjectives-tab-panel [highlight-class-key]
  (let [active-adj-stem (get adj-stem-by-class highlight-class-key)
        cell (fn [hard velar soft] (adj-cell active-adj-stem hard velar soft))]
    [:div {:slot "adjectives" :data-inflection-tab-panel "adjectives"}
     [:p.inflect-tab-intro
      (glossary-prose "One unified 7-case paradigm governs Polish adjectives, ordinal numerals (pierwszy, drugi, trzeci), and adjectival nouns (polski, znajomy). Stems differ only in -y vs -i spelling and masculine personal plural softening.")]
     [:div.inflect-grid {:style "margin-bottom: 0.9rem;"}
      [:article.inflect-card (inflection-section-attrs "adj-hard" "Adj. hard stem (-y)" highlight-class-key)
       [:div.inflect-card-head
        [:h3 (glossary-term "palatalization" "Hard stem (-y)")]
        [:span.inflect-exemplar "e.g. nowy, żółty, pierwszy"]]
       [:p.inflect-card-note (glossary-prose "Takes -y/-ym/-ych; softens stem in masc personal plural (t→ci, d→dzi, ł→li, r→rzy, s→si, n→ni: żółty → żółci, nowy → nowi).")]]
      [:article.inflect-card (inflection-section-attrs "adj-velar" "Adj. velar stem (-ki / -gi)" highlight-class-key)
       [:div.inflect-card-head
        [:h3 (glossary-term "palatalization" "Velar stem (-ki / -gi)")]
        [:span.inflect-exemplar "e.g. polski, długi, drugi"]]
       [:p.inflect-card-note (glossary-prose "Spells -i/-im/-ich/-ie after k/g (polski, polskie, polskiego); shifts k→c, g→dz in masc personal plural (polscy, drodzy).")]]
      [:article.inflect-card (inflection-section-attrs "adj-soft" "Adj. soft stem (-i)" highlight-class-key)
       [:div.inflect-card-head
        [:h3 (glossary-term "palatalization" "Soft stem (-i)")]
        [:span.inflect-exemplar "e.g. tani, ostatni, trzeci"]]
       [:p.inflect-card-note (glossary-prose "Keeps soft i before every ending (tani, tania, tanie, taniego, tanim); masc personal plural stays -i (tani, ostatni).")]]]
     [:article.inflect-card
      [:div.inflect-card-head
       [:h3 (glossary-term "grammatical-case" "Unified 7-case adjective declension")]
       [:span.inflect-exemplar "Hard (nowy) · Velar (polski) · Soft (tani)"]]
      [:div.inflect-table-wrap
       [:table.inflect-table
        [:thead
         [:tr
          [:th (glossary-term "grammatical-case" "Case")]
          [:th (glossary-term "grammatical-gender" "Masc sg")]
          [:th (glossary-term "feminine" "Fem sg")]
          [:th (glossary-term "neuter" "Neut sg")]
          [:th (glossary-term "masculine-personal" "Masc pers pl")]
          [:th (glossary-term "singular-plural" "Other pl")]]]
        [:tbody
         [:tr
          [:th.inflect-case {:scope "row"} (inflection-case-label "Nom")]
          [:td (cell (inflect-form "now" "y") (inflect-form "polsk" "i") (inflect-form "tan" "i"))]
          [:td (cell (inflect-form "now" "a") (inflect-form "polsk" "a") (inflect-form "tani" "a"))]
          [:td (cell (inflect-form "now" "e") (inflect-form "polski" "e") (inflect-form "tani" "e"))]
          [:td (cell (inflect-form "now" "i") (inflect-form "polsc" "y") (inflect-form "tan" "i"))]
          [:td (cell (inflect-form "now" "e") (inflect-form "polski" "e") (inflect-form "tani" "e"))]]
         [:tr
          [:th.inflect-case {:scope "row"} (inflection-case-label "Gen")]
          [:td (cell (inflect-form "now" "ego") (inflect-form "polski" "ego") (inflect-form "tani" "ego"))]
          [:td (cell (inflect-form "now" "ej") (inflect-form "polski" "ej") (inflect-form "tani" "ej"))]
          [:td (cell (inflect-form "now" "ego") (inflect-form "polski" "ego") (inflect-form "tani" "ego"))]
          [:td (cell (inflect-form "now" "ych") (inflect-form "polsk" "ich") (inflect-form "tan" "ich"))]
          [:td (cell (inflect-form "now" "ych") (inflect-form "polsk" "ich") (inflect-form "tan" "ich"))]]
         [:tr
          [:th.inflect-case {:scope "row"} (inflection-case-label "Dat")]
          [:td (cell (inflect-form "now" "emu") (inflect-form "polski" "emu") (inflect-form "tani" "emu"))]
          [:td (cell (inflect-form "now" "ej") (inflect-form "polski" "ej") (inflect-form "tani" "ej"))]
          [:td (cell (inflect-form "now" "emu") (inflect-form "polski" "emu") (inflect-form "tani" "emu"))]
          [:td (cell (inflect-form "now" "ym") (inflect-form "polsk" "im") (inflect-form "tan" "im"))]
          [:td (cell (inflect-form "now" "ym") (inflect-form "polsk" "im") (inflect-form "tan" "im"))]]
         [:tr
          [:th.inflect-case {:scope "row"} (inflection-case-label "Acc")]
          [:td "Anim = Gen · Inan = Nom"]
          [:td (cell (inflect-form "now" "ą") (inflect-form "polsk" "ą") (inflect-form "tani" "ą"))]
          [:td "= Nom"]
          [:td "= Gen"]
          [:td "= Nom"]]
         [:tr
          [:th.inflect-case {:scope "row"} (inflection-case-label "Instr")]
          [:td (cell (inflect-form "now" "ym") (inflect-form "polsk" "im") (inflect-form "tan" "im"))]
          [:td (cell (inflect-form "now" "ą") (inflect-form "polsk" "ą") (inflect-form "tani" "ą"))]
          [:td (cell (inflect-form "now" "ym") (inflect-form "polsk" "im") (inflect-form "tan" "im"))]
          [:td (cell (inflect-form "now" "ymi") (inflect-form "polsk" "imi") (inflect-form "tan" "imi"))]
          [:td (cell (inflect-form "now" "ymi") (inflect-form "polsk" "imi") (inflect-form "tan" "imi"))]]
         [:tr
          [:th.inflect-case {:scope "row"} (inflection-case-label "Loc")]
          [:td (cell (inflect-form "now" "ym") (inflect-form "polsk" "im") (inflect-form "tan" "im"))]
          [:td (cell (inflect-form "now" "ej") (inflect-form "polski" "ej") (inflect-form "tani" "ej"))]
          [:td (cell (inflect-form "now" "ym") (inflect-form "polsk" "im") (inflect-form "tan" "im"))]
          [:td (cell (inflect-form "now" "ych") (inflect-form "polsk" "ich") (inflect-form "tan" "ich"))]
          [:td (cell (inflect-form "now" "ych") (inflect-form "polsk" "ich") (inflect-form "tan" "ich"))]]
         [:tr
          [:th.inflect-case {:scope "row"} (inflection-case-label "Voc")]
          [:td "= Nom"]
          [:td "= Nom"]
          [:td "= Nom"]
          [:td "= Nom"]
          [:td "= Nom"]]]]]]]))

(defn- pronouns-tab-panel [highlight-class-key]
  [:div {:slot "pronouns" :data-inflection-tab-panel "pronouns"}
   [:p.inflect-tab-intro
    (glossary-prose "Polish pronouns split into six practical families. Watch for short mid-sentence enclitic forms (go, mu, ci, cię) and n- forms after prepositions (bez niego, z nią).")]
   [:div.inflect-stack
    [:article.inflect-card (inflection-section-attrs "pron-personal" "Pronoun: personal" highlight-class-key)
     [:div.inflect-card-head
      [:h3 (glossary-term "pronoun" "Personal pronouns")]
      [:span.inflect-exemplar "ja, ty, on/ona/ono, my, wy, oni/one"]]
     [:div.inflect-table-wrap
      [:table.inflect-table
       [:thead
        [:tr
         [:th (inflection-case-label "Nom")]
         [:th (inflection-case-label "Gen")]
         [:th (inflection-case-label "Dat")]
         [:th (inflection-case-label "Acc")]
         [:th (inflection-case-label "Instr")]
         [:th (inflection-case-label "Loc")]]]
       [:tbody (inflection-section-attrs "pron-personal-ja-ty" "Pronoun: personal (ja / ty)" highlight-class-key)
        [:tr
         [:th.inflect-case {:scope "row"} "ja"]
         [:td "mnie"]
         [:td "mnie / " [:strong.inflect-end "mi"]]
         [:td "mnie"]
         [:td "mn" [:strong.inflect-end "ą"]]
         [:td "mnie"]]
        [:tr
         [:th.inflect-case {:scope "row"} "ty"]
         [:td "ciebie / " [:strong.inflect-end "cię"]]
         [:td "tobie / " [:strong.inflect-end "ci"]]
         [:td "ciebie / " [:strong.inflect-end "cię"]]
         [:td "tob" [:strong.inflect-end "ą"]]
         [:td "tobie"]]]
       [:tbody (inflection-section-attrs "pron-personal-on-ona-ono" "Pronoun: personal (on / ona / ono)" highlight-class-key)
        [:tr
         [:th.inflect-case {:scope "row"} "on"]
         [:td "jego / " [:strong.inflect-end "go"] " / " [:strong.inflect-end "niego"]]
         [:td "jemu / " [:strong.inflect-end "mu"] " / " [:strong.inflect-end "niemu"]]
         [:td "jego / " [:strong.inflect-end "go"] " / " [:strong.inflect-end "niego"]]
         [:td [:strong.inflect-end "nim"]]
         [:td [:strong.inflect-end "nim"]]]
        [:tr
         [:th.inflect-case {:scope "row"} "ona"]
         [:td "jej / " [:strong.inflect-end "niej"]]
         [:td "jej / " [:strong.inflect-end "niej"]]
         [:td "ją / " [:strong.inflect-end "nią"]]
         [:td [:strong.inflect-end "nią"]]
         [:td [:strong.inflect-end "niej"]]]
        [:tr
         [:th.inflect-case {:scope "row"} "ono"]
         [:td "jego / " [:strong.inflect-end "go"] " / " [:strong.inflect-end "niego"]]
         [:td "jemu / " [:strong.inflect-end "mu"] " / " [:strong.inflect-end "niemu"]]
         [:td "je / " [:strong.inflect-end "nie"]]
         [:td [:strong.inflect-end "nim"]]
         [:td [:strong.inflect-end "nim"]]]]
       [:tbody (inflection-section-attrs "pron-personal-pl" "Pronoun: personal (my / wy / oni / one)" highlight-class-key)
        [:tr
         [:th.inflect-case {:scope "row"} "my"]
         [:td "nas"]
         [:td "nam"]
         [:td "nas"]
         [:td "nami"]
         [:td "nas"]]
        [:tr
         [:th.inflect-case {:scope "row"} "wy"]
         [:td "was"]
         [:td "wam"]
         [:td "was"]
         [:td "wami"]
         [:td "was"]]
        [:tr
         [:th.inflect-case {:scope "row"} "oni / one"]
         [:td "ich / " [:strong.inflect-end "nich"]]
         [:td "im / " [:strong.inflect-end "nim"]]
         [:td "ich (m.p.) · je / " [:strong.inflect-end "nich / nie"]]
         [:td [:strong.inflect-end "nimi"]]
         [:td [:strong.inflect-end "nich"]]]]]]
     [:p.inflect-card-note
      (glossary-prose "Short forms (mi, ci, cię, go, mu) appear unstressed mid-sentence; long forms begin sentences or add contrast; n- forms follow prepositions (dla niego, o niej, z nimi).")]]

    [:div.inflect-grid
     [:article.inflect-card (inflection-section-attrs "pron-reflexive" "Pronoun: reflexive (się / siebie)" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "reflexive" "Reflexive (się / siebie)")]
       [:span.inflect-exemplar "all persons & numbers"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom")] [:td "— (never subject)"]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen / Acc")] [:td "siebie / " [:strong.inflect-end "się"]]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Dat")] [:td "sobi" [:strong.inflect-end "e"]]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Instr")] [:td "sob" [:strong.inflect-end "ą"]]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Loc")] [:td "sobi" [:strong.inflect-end "e"]]]]]
      [:p.inflect-card-note (glossary-prose "Use siebie after prepositions or for emphasis (dla siebie); się never starts a sentence.")]]

     [:article.inflect-card (inflection-section-attrs "pron-possessive" "Pronoun: possessive" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "pronoun" "Possessive pronouns")]
       [:span.inflect-exemplar "mój, twój, swój, nasz, wasz"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom sg")] [:td (inflect-form "mój" "") " · " (inflect-form "moj" "a") " · " (inflect-form "moj" "e")]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom pl")] [:td (inflect-form "mo" "i") " (m.p.) · " (inflect-form "moj" "e")]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen sg")] [:td (inflect-form "moj" "ego") " (m/n) · " (inflect-form "moj" "ej") " (f)"]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Instr/Loc sg")] [:td (inflect-form "mo" "im") " (m/n) · " (inflect-form "moj" "ą / ej") " (f)"]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen/Loc pl")] [:td (inflect-form "mo" "ich") " · Dat " (inflect-form "mo" "im")]]]]
      [:p.inflect-card-note (glossary-prose "mój/twój/swój shift ó → o in inflected forms; jego, jej, ich are invariable. Use swój when the owner is the sentence subject.")]]

     [:article.inflect-card (inflection-section-attrs "pron-demonstrative" "Pronoun: demonstrative" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "pronoun" "Demonstrative pronouns")]
       [:span.inflect-exemplar "ten, tamten, taki"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom sg")] [:td (inflect-form "t" "en") " · " (inflect-form "t" "a") " · " (inflect-form "t" "o")]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom pl")] [:td [:strong.inflect-end "ci"] " (m.p.) · " (inflect-form "t" "e")]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen sg")] [:td (inflect-form "t" "ego") " (m/n) · " (inflect-form "t" "ej") " (f)"]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Acc sg (f)")] [:td (inflect-form "t" "ę") " (formal) · Instr " (inflect-form "t" "ą")]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Instr/Loc sg")] [:td (inflect-form "t" "ym") " (m/n) · Pl Gen/Loc " (inflect-form "t" "ych")]]]]
      [:p.inflect-card-note (glossary-prose "Follows adjective endings except masc nom ten, neut to, fem acc tę, and masc personal pl ci.")]]

     [:article.inflect-card (inflection-section-attrs "pron-interrogative-relative" "Pronoun: interrogative / relative" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "pronoun" "Interrogative & relative")]
       [:span.inflect-exemplar "kto, co, który, jaki, czyj"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} "kto"] [:td "kto · " (inflect-form "k" "ogo") " · " (inflect-form "k" "omu") " · " (inflect-form "k" "im")]]
        [:tr [:th.inflect-case {:scope "row"} "co"] [:td "co · " (inflect-form "cz" "ego") " · " (inflect-form "cz" "emu") " · " (inflect-form "cz" "ym")]]
        [:tr [:th.inflect-case {:scope "row"} "który / jaki"] [:td "Decline like Adjectives (hard / velar)"]]]]
      [:p.inflect-card-note (glossary-prose "kto takes masculine singular verbs (Kto przyszedł?); co takes neuter singular (Co się stało?).")]]

     [:article.inflect-card (inflection-section-attrs "pron-indefinite-negative" "Pronoun: indefinite / negative" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "pronoun" "Indefinite & negative")]
       [:span.inflect-exemplar "ktoś, coś, nikt, nic, wszystko, żaden"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} "ktoś / coś"] [:td (inflect-form "kogo" "ś") ", " (inflect-form "komu" "ś") " · " (inflect-form "czego" "ś") ", " (inflect-form "czym" "ś")]]
        [:tr [:th.inflect-case {:scope "row"} "nikt / nic"] [:td "ni" (inflect-form "k" "ogo") ", ni" (inflect-form "k" "im") " · ni" (inflect-form "cz" "ego") ", ni" (inflect-form "cz" "ym")]]
        [:tr [:th.inflect-case {:scope "row"} "wszystko / żaden"] [:td "wszystk" [:strong.inflect-end "o"] " / wszysc" [:strong.inflect-end "y"] " · żad" [:strong.inflect-end "en/na/ne"]]]]]
      [:p.inflect-card-note (glossary-prose "Negative pronouns require double negation with nie before the verb (Nikogo nie widzę, Nic nie wiem).")]]]]])

(defn- numerals-tab-panel [highlight-class-key]
  [:div {:slot "numerals" :data-inflection-tab-panel "numerals"}
   [:p.inflect-tab-intro
    (glossary-prose "Polish cardinal numerals govern different noun cases by number group: 1 agrees as singular, 2–4 take nominative plural, and 5+ govern genitive plural with a 3rd-person singular neuter verb.")]
   [:div.inflect-grid
    [:article.inflect-card (inflection-section-attrs "num-jeden" "Numeral: jeden (1)" highlight-class-key)
     [:div.inflect-card-head
      [:h3 "jeden (1)"]
      [:span.inflect-exemplar "jeden bilet, jedna kawa, jedno okno"]]
     [:table.inflect-table
      [:tbody
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom")] [:td "jeden (m) · jedn" [:strong.inflect-end "a"] " (f) · jedn" [:strong.inflect-end "o"] " (n)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen")] [:td "jedn" [:strong.inflect-end "ego"] " (m/n) · jedn" [:strong.inflect-end "ej"] " (f)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Dat")] [:td "jedn" [:strong.inflect-end "emu"] " (m/n) · jedn" [:strong.inflect-end "ej"] " (f)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Acc")] [:td "jeden / jednego · jedn" [:strong.inflect-end "ą"] " (f) · jedn" [:strong.inflect-end "o"]]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Instr / Loc")] [:td "jedn" [:strong.inflect-end "ym"] " (m/n) · jedn" [:strong.inflect-end "ą / ej"] " (f)"]]]]
     [:p.inflect-card-note (glossary-prose "Fleeting e drops in all oblique forms; plural jedni / jedne is used with plural-only nouns (jedne drzwi).")]]

    [:article.inflect-card (inflection-section-attrs "num-dwa" "Numeral: dwa / oba (2)" highlight-class-key)
     [:div.inflect-card-head
      [:h3 "dwa / oba (2)"]
      [:span.inflect-exemplar "dwa domy, dwie kawy, dwaj/dwóch braci"]]
     [:table.inflect-table
      [:tbody
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom")] [:td "dw" [:strong.inflect-end "a"] " (m/n) · dwi" [:strong.inflect-end "e"] " (f) · dw" [:strong.inflect-end "aj / óch"] " (m.p.)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen / Loc")] [:td "dw" [:strong.inflect-end "óch"] " (dwu)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Dat")] [:td "dw" [:strong.inflect-end "óm"] " (dwu)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Acc")] [:td "dw" [:strong.inflect-end "a"] " / dwi" [:strong.inflect-end "e"] " · dw" [:strong.inflect-end "óch"] " (m.p.)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Instr")] [:td "dw" [:strong.inflect-end "oma"] " · dwi" [:strong.inflect-end "ema"] " (f)"]]]]
     [:p.inflect-card-note (glossary-prose "Pairs with nominative plural nouns (dwa domy, dwie książki); dwaj + Nom pl + plural verb, or dwóch + Gen pl + 3rd sg neuter verb.")]]

    [:article.inflect-card (inflection-section-attrs "num-trzy-cztery" "Numeral: trzy / cztery (3–4)" highlight-class-key)
     [:div.inflect-card-head
      [:h3 "trzy / cztery (3–4)"]
      [:span.inflect-exemplar "trzy dni, cztery osoby"]]
     [:table.inflect-table
      [:tbody
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom")] [:td "trzy / cztery · trz" [:strong.inflect-end "ej / ech"] " (m.p.)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen / Loc")] [:td "trz" [:strong.inflect-end "ech"] " · czter" [:strong.inflect-end "ech"]]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Dat")] [:td "trz" [:strong.inflect-end "em"] " · czter" [:strong.inflect-end "em"]]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Acc")] [:td "trzy / cztery · trz" [:strong.inflect-end "ech"] " / czter" [:strong.inflect-end "ech"] " (m.p.)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Instr")] [:td "trz" [:strong.inflect-end "ema"] " · czter" [:strong.inflect-end "ema"]]]]]
     [:p.inflect-card-note (glossary-prose "Same agreement rule as dwa: nominative plural for non-masc-personal; trzej/czterej or trzech/czterech for masc personal.")]]

    [:article.inflect-card (inflection-section-attrs "num-piec-plus" "Numeral: pięć+ (5+)" highlight-class-key)
     [:div.inflect-card-head
      [:h3 "pięć+ (5 and up)"]
      [:span.inflect-exemplar "pięć, sześć, dziesięć, dwadzieścia"]]
     [:table.inflect-table
      [:tbody
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Nom / Acc")] [:td "pięć · pięci" [:strong.inflect-end "u"] " (m.p.)"]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Gen / Dat / Loc")] [:td "pięci" [:strong.inflect-end "u"]]]
       [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Instr")] [:td "pięci" [:strong.inflect-end "oma"] " / pięci" [:strong.inflect-end "u"]]]]]
     [:p.inflect-card-note (glossary-prose "Numbers 5–21 and compounds ending in 5–9/0 ALWAYS take genitive plural nouns and 3rd sg neuter verbs (Pięć osób przyszło).")]]

    [:article.inflect-card (inflection-section-attrs "num-sto-plus" "Numeral: sto / hundreds & thousands" highlight-class-key)
     [:div.inflect-card-head
      [:h3 "sto / hundreds & thousands"]
      [:span.inflect-exemplar "sto, dwieście, pięćset, tysiąc"]]
     [:table.inflect-table
      [:tbody
       [:tr [:th.inflect-case {:scope "row"} "100"] [:td "st" [:strong.inflect-end "o"] " · st" [:strong.inflect-end "u"] " (obl.) · st" [:strong.inflect-end "oma"] " (instr)"]]
       [:tr [:th.inflect-case {:scope "row"} "200–900"] [:td "dwieście (dwust" [:strong.inflect-end "u"] "), trzysta (trzyst" [:strong.inflect-end "u"] "), pięćset (pięciuset)"]]
       [:tr [:th.inflect-case {:scope "row"} "1,000"] [:td "tysiąc · tysiąc" [:strong.inflect-end "a"] " · tysiąc" [:strong.inflect-end "e"] " · tysięc" [:strong.inflect-end "y"]]]]]
     [:p.inflect-card-note (glossary-prose "sto and hundreds take genitive plural nouns; tysiąc and milion decline like regular masculine inanimate nouns.")]]]
   [:div.inflect-helper-box {:style "margin-top: 0.9rem; margin-bottom: 0;"}
    [:strong (glossary-term "numeral" "Ordinal numerals") " "]
    "(" [:em "pierwszy, drugi, trzeci, czwarty…"] ") decline like standard adjectives. "
    [:a.lemma-connection-link
     {:href (logic/inflection-guide-href :adjectives)
      :data-inflection-switch-tab "adjectives"}
     "Jump to Adjectives tab →"]]])

(defn- verbs-tab-panel [highlight-class-key]
  [:div {:slot "verbs" :data-inflection-tab-panel "verbs"}
   [:p.inflect-tab-intro
    (glossary-prose "Polish verbs follow three classical Non-past conjugations (Present tense for imperfective verbs, Simple Future for perfective verbs), plus shared Past, Imperative, Compound Future, and Conditional rules.")]
   [:div.inflect-stack
    [:div.inflect-grid
     [:article.inflect-card (inflection-section-attrs "verb-conj-1" "Verb Conj. I (-ę / -esz)" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "inflection-class" "Conjugation I (-ę / -esz)")]
       [:span.inflect-exemplar "e.g. pisać, brać, pracować"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} "ja"] [:td (inflect-form "pisz" "ę") " · " (inflect-form "bior" "ę")]]
        [:tr [:th.inflect-case {:scope "row"} "ty"] [:td (inflect-form "pisz" "esz") " · " (inflect-form "bierz" "esz")]]
        [:tr [:th.inflect-case {:scope "row"} "on/ona/ono"] [:td (inflect-form "pisz" "e") " · " (inflect-form "bierz" "e")]]
        [:tr [:th.inflect-case {:scope "row"} "my"] [:td (inflect-form "pisz" "emy") " · " (inflect-form "bierz" "emy")]]
        [:tr [:th.inflect-case {:scope "row"} "wy"] [:td (inflect-form "pisz" "ecie") " · " (inflect-form "bierz" "ecie")]]
        [:tr [:th.inflect-case {:scope "row"} "oni/one"] [:td (inflect-form "pisz" "ą") " · " (inflect-form "bior" "ą")]]]]
      [:p.inflect-card-note (glossary-prose "Includes -ować → -uję verbs (pracować → pracuję). 1st sg & 3rd pl share the hard stem (biorę/biorą), while 2nd/3rd sg & 1st/2nd pl soften (bierzesz).")]]

     [:article.inflect-card (inflection-section-attrs "verb-conj-2" "Verb Conj. II (-ę / -isz, -ysz)" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "inflection-class" "Conjugation II (-ę / -isz, -ysz)")]
       [:span.inflect-exemplar "e.g. mówić, robić, uczyć"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} "ja"] [:td (inflect-form "mówi" "ę") " · " (inflect-form "ucz" "ę")]]
        [:tr [:th.inflect-case {:scope "row"} "ty"] [:td (inflect-form "mów" "isz") " · " (inflect-form "ucz" "ysz")]]
        [:tr [:th.inflect-case {:scope "row"} "on/ona/ono"] [:td (inflect-form "mów" "i") " · " (inflect-form "ucz" "y")]]
        [:tr [:th.inflect-case {:scope "row"} "my"] [:td (inflect-form "mów" "imy") " · " (inflect-form "ucz" "ymy")]]
        [:tr [:th.inflect-case {:scope "row"} "wy"] [:td (inflect-form "mów" "icie") " · " (inflect-form "ucz" "ycie")]]
        [:tr [:th.inflect-case {:scope "row"} "oni/one"] [:td (inflect-form "mówi" "ą") " · " (inflect-form "ucz" "ą")]]]]
      [:p.inflect-card-note (glossary-prose "Use -i- after soft consonants and -y- after cz, sz, ż, rz, dż. Consonant shifts can appear in 1st sg & 3rd pl (prosić → proszę / prosisz; widzieć → widzę / widzisz).")]]

     [:article.inflect-card (inflection-section-attrs "verb-conj-3-am" "Verb Conj. III (-am / -asz)" highlight-class-key)
      [:div.inflect-card-head
       [:h3 (glossary-term "inflection-class" "Conjugation III (-am / -asz)")]
       [:span.inflect-exemplar "e.g. czytać, mieć, znać"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} "ja"] [:td (inflect-form "czyt" "am")]]
        [:tr [:th.inflect-case {:scope "row"} "ty"] [:td (inflect-form "czyt" "asz")]]
        [:tr [:th.inflect-case {:scope "row"} "on/ona/ono"] [:td (inflect-form "czyt" "a")]]
        [:tr [:th.inflect-case {:scope "row"} "my"] [:td (inflect-form "czyt" "amy")]]
        [:tr [:th.inflect-case {:scope "row"} "wy"] [:td (inflect-form "czyt" "acie")]]
        [:tr [:th.inflect-case {:scope "row"} "oni/one"] [:td (inflect-form "czyt" "ają")]]]]
      [:p.inflect-card-note (glossary-prose "Most regular Polish conjugation — no stem alternations across non-past forms.")]
      [:div.inflect-sub-card (inflection-section-attrs "verb-conj-3-em" "Verb Conj. III (-em / -esz)" highlight-class-key)
       [:div.inflect-card-head
        [:h3 (glossary-term "inflection-class" "Subtype inside III: -em / -esz")]
        [:span.inflect-exemplar "e.g. rozumieć, umieć"]]
       [:table.inflect-table
        [:tbody
         [:tr [:th.inflect-case {:scope "row"} (glossary-term "singular-plural" "sg")] [:td (inflect-form "rozumi" "em") " · " (inflect-form "rozumi" "esz") " · " (inflect-form "rozumi" "e")]]
         [:tr [:th.inflect-case {:scope "row"} (glossary-term "singular-plural" "pl")] [:td (inflect-form "rozumi" "emy") " · " (inflect-form "rozumi" "ecie") " · " (inflect-form "rozumi" "eją")]]]]
       [:p.inflect-card-note (glossary-prose "3rd pl ends in -eją (rozumieją, umieją), distinguishing regular Conj. III -em verbs from irregular wiedzieć (wiedzą) and jeść (jedzą).")]]]]

    [:div.inflect-grid
     [:article.inflect-card
      [:div.inflect-card-head
       [:h3 (glossary-term "past-tense" "Shared Past tense")]
       [:span.inflect-exemplar "all conjugations"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} "ja"] [:td (inflect-form "czyta" "łem") " (m) · " (inflect-form "czyta" "łam") " (f)"]]
        [:tr [:th.inflect-case {:scope "row"} "ty"] [:td (inflect-form "czyta" "łeś") " (m) · " (inflect-form "czyta" "łaś") " (f)"]]
        [:tr [:th.inflect-case {:scope "row"} "on/ona/ono"] [:td (inflect-form "czyta" "ł") " · " (inflect-form "czyta" "ła") " · " (inflect-form "czyta" "ło")]]
        [:tr [:th.inflect-case {:scope "row"} "my"] [:td (inflect-form "czyta" "liśmy") " (m.p.) · " (inflect-form "czyta" "łyśmy")]]
        [:tr [:th.inflect-case {:scope "row"} "wy"] [:td (inflect-form "czyta" "liście") " (m.p.) · " (inflect-form "czyta" "łyście")]]
        [:tr [:th.inflect-case {:scope "row"} "oni/one"] [:td (inflect-form "czyta" "li") " (m.p.) · " (inflect-form "czyta" "ły")]]]]
      [:p.inflect-card-note (glossary-prose "Drop -ć from the infinitive and add -ł-/-l-. Watch e → a before ł (miał / mieli) and ó → o (mógł / mogła).")]]

     [:article.inflect-card
      [:div.inflect-card-head
       [:h3 (glossary-term "imperative" "Shared Imperative")]
       [:span.inflect-exemplar "2nd sg · 1st pl · 2nd pl"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Conj. I / II")] [:td "3rd pl stem: " (inflect-form "pisz" "") ", " (inflect-form "mów" "") ", " (inflect-form "rób" "") " (o → ó)"]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Conj. III")] [:td "Stem + -j: " (inflect-form "czyt" "aj") ", " (inflect-form "zn" "aj")]]
        [:tr [:th.inflect-case {:scope "row"} "Clusters"] [:td "Stem + -ij/-yj: " (inflect-form "zamkn" "ij") ", " (inflect-form "zaczn" "ij")]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Plural")] [:td "Add " [:strong.inflect-end "-my"] " (let's) or " [:strong.inflect-end "-cie"] " (you pl): czytajmy, czytajcie"]]]]
      [:p.inflect-card-note (glossary-prose "For polite 3rd-person commands, use niech + non-past (Niech pan usiądzie).")]]

     [:article.inflect-card
      [:div.inflect-card-head
       [:h3 (glossary-term "compound-future" "Compound Future") " & " (glossary-term "conditional" "Conditional")]
       [:span.inflect-exemplar "imperfective future · movable by"]]
      [:table.inflect-table
       [:tbody
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Future (impf.)")] [:td "będę / będziesz / będzie / będziemy / będziecie / będą + infinitive or past -ł form (" [:em "będę czytać / będę czytał(a)"] ")"]]
        [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Conditional")] [:td "Past stem + " [:strong.inflect-end "-bym / -byś / -by / -byśmy / -byście / -by"] " (" [:em "chciałbym, chciałabym, chcielibyśmy"] ")"]]]]
      [:p.inflect-card-note (glossary-prose "Perfective verbs form Simple Future directly via Non-past endings (zrobię = I will do). Conditional particles can move before the verb (Gdybym wiedział…).")]]]

    [:div
     [:h3 {:style "margin: 0.25rem 0 0.55rem; font-size: 1rem; color: #1d1f23;"} "Core Irregular Verbs"]
     [:div.inflect-grid
      [:article.inflect-card (inflection-section-attrs "verb-irregular-byc" "Verb irregular: być" highlight-class-key)
       [:div.inflect-card-head [:h3 "być"] [:span.inflect-exemplar "to be"]]
       [:table.inflect-table
        [:tbody
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Present")] [:td "jest" [:strong.inflect-end "em"] ", jest" [:strong.inflect-end "eś"] ", jest · jest" [:strong.inflect-end "eśmy"] ", jest" [:strong.inflect-end "eście"] ", " [:strong.inflect-end "są"]]]
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Future")] [:td "będ" [:strong.inflect-end "ę"] ", będzi" [:strong.inflect-end "esz"] ", będzi" [:strong.inflect-end "e"] " · będ" [:strong.inflect-end "ą"]]]
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Past / Imp")] [:td "był, była, byli · Imp " [:strong.inflect-end "bądź"]]]]]]

      [:article.inflect-card (inflection-section-attrs "verb-irregular-jesc" "Verb irregular: jeść" highlight-class-key)
       [:div.inflect-card-head [:h3 "jeść"] [:span.inflect-exemplar "to eat"]]
       [:table.inflect-table
        [:tbody
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Present")] [:td "j" [:strong.inflect-end "em"] ", j" [:strong.inflect-end "esz"] ", j" [:strong.inflect-end "e"] " · j" [:strong.inflect-end "emy"] ", j" [:strong.inflect-end "ecie"] ", je" [:strong.inflect-end "dzą"]]]
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Past / Imp")] [:td "jadł, jadła, jedli · Imp " [:strong.inflect-end "jedz"]]]]]]

      [:article.inflect-card (inflection-section-attrs "verb-irregular-wiedziec" "Verb irregular: wiedzieć" highlight-class-key)
       [:div.inflect-card-head [:h3 "wiedzieć"] [:span.inflect-exemplar "to know (a fact)"]]
       [:table.inflect-table
        [:tbody
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Present")] [:td "wi" [:strong.inflect-end "em"] ", wi" [:strong.inflect-end "esz"] ", wi" [:strong.inflect-end "e"] " · wi" [:strong.inflect-end "emy"] ", wi" [:strong.inflect-end "ecie"] ", wie" [:strong.inflect-end "dzą"]]]
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Past / Imp")] [:td "wiedział, wiedziała, wiedzieli · Imp " [:strong.inflect-end "wiedz"]]]]]]

      [:article.inflect-card (inflection-section-attrs "verb-irregular-dac" "Verb irregular: dać" highlight-class-key)
       [:div.inflect-card-head [:h3 "dać"] [:span.inflect-exemplar "to give (pf.)"]]
       [:table.inflect-table
        [:tbody
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Future")] [:td "d" [:strong.inflect-end "am"] ", d" [:strong.inflect-end "asz"] ", d" [:strong.inflect-end "a"] " · d" [:strong.inflect-end "amy"] ", d" [:strong.inflect-end "acie"] ", da" [:strong.inflect-end "dzą"]]]
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Past / Imp")] [:td "dał, dała, dali · Imp " [:strong.inflect-end "daj"]]]]]]

      [:article.inflect-card (inflection-section-attrs "verb-irregular-isc" "Verb irregular: iść" highlight-class-key)
       [:div.inflect-card-head [:h3 "iść"] [:span.inflect-exemplar "to go (on foot)"]]
       [:table.inflect-table
        [:tbody
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Present")] [:td "id" [:strong.inflect-end "ę"] ", idzi" [:strong.inflect-end "esz"] ", idzi" [:strong.inflect-end "e"] " · idzi" [:strong.inflect-end "emy"] ", idzi" [:strong.inflect-end "ecie"] ", id" [:strong.inflect-end "ą"]]]
         [:tr [:th.inflect-case {:scope "row"} (inflection-case-label "Past / Imp")] [:td "szedł, szła, szło, szli, szły · Imp " [:strong.inflect-end "idź"]]]]]]]]]])

(defn- inflection-guide-tabs [{:keys [mode active-tab-index highlight-class-key highlight-meta]}]
  (let [tabs-id (if (= :overlay mode) "inflection-overlay-tabs" "inflection-guide-tabs")
        has-highlight? (some? highlight-meta)]
    [:div
     [:div.inflect-highlight-banner
      {:data-inflection-highlight-banner "true"
       :hidden (not has-highlight?)}
      [:p.inflect-highlight-banner-copy
       "Highlighted pattern: "
       [:span {:data-inflection-highlight-label "true"}
        (or (:label highlight-meta) "")]]
      [:button.lemma-btn.lemma-btn-sm
       {:type "button"
        :data-inflection-clear-highlight "true"}
       "Clear highlight"]]
     [:sb-tabs.inflection-tabs
      {:id tabs-id
       :labels "[\"Nouns\",\"Adjectives\",\"Pronouns\",\"Numerals\",\"Verbs\"]"
       :selected (str (or active-tab-index 0))
       :aria-label "Polish Inflection Guide tabs"
       :data-inflection-tabs (name mode)
       :data-preserve-attr "selected"}
      (nouns-tab-panel highlight-class-key)
      (adjectives-tab-panel highlight-class-key)
      (pronouns-tab-panel highlight-class-key)
      (numerals-tab-panel highlight-class-key)
      (verbs-tab-panel highlight-class-key)]]))

(defn- inflection-guide-modal []
  [:sb-modal#inflection-guide-modal.inflection-modal
   {:heading "Polish Inflection Guide"
    :close-label "Close Inflection Guide"
    :data-ignore-morph "true"
    :data-active-tab "nouns"}
   [:div.inflect-overlay-toolbar
    [:div.inflect-overlay-actions
     [:button#inflection-overlay-back-glossary-btn.lemma-btn.lemma-btn-sm
      {:type "button"
       :hidden true
       :data-inflection-back-glossary "true"}
      "← Back to Glossary"]
     [:span.lemma-cue {:style "margin: 0;"}
      "Switch tabs or close to return exactly where you left off."]]
    [:a#inflection-overlay-expand-link.lemma-btn.lemma-btn-sm
     {:href (logic/inflection-guide-href)
      :data-inflection-expand-link "true"}
     "Open full guide ↗"]]
   (inflection-guide-tabs {:mode :overlay :active-tab-index 0 :highlight-class-key nil :highlight-meta nil})
   [:button.lemma-btn {:type "button" :slot "footer" :data-sb-close "close"} "Close"]])

(defn inflection-guide-page
  "Render the public five-tab Polish Inflection Guide page with shareable tab and class deep links."
  [{:keys [active-tab-slug active-tab-index highlight-class-key highlight-meta notice auth-claims]}]
  [:main#app.lemma-shell
   [:style page-css]
   (inflection-guide-loader)
   (glossary-loader)
   (glossary-data-node)
   (top-nav-bar {:active :inflections
                 :auth-claims auth-claims
                 :return-to (logic/inflection-guide-href active-tab-slug highlight-class-key)})
   [:div#inflection-guide-standalone
    (cond-> {:data-inflection-active-tab (or active-tab-slug "nouns")}
      (seq highlight-class-key)
      (assoc :data-inflection-highlight-class highlight-class-key
             :data-inflection-highlight-label (:label highlight-meta)))
    [:header.lemma-header
     [:h1 "Polish Inflection Guide"]
     [:p.lemma-subtitle
      (glossary-prose "Shared Polish declension and verb conjugation tables showing how a lemma changes into everyday surface forms, with bolded endings on everyday exemplars and concise stem-alternation notes.")]]
    (when (seq notice)
      [:aside#inflection-guide-notice.inflect-notice {:role "status"} notice])
    (inflection-guide-tabs {:mode :standalone
                            :active-tab-index (or active-tab-index 0)
                            :highlight-class-key highlight-class-key
                            :highlight-meta highlight-meta})]
   (learner-glossary-modal)
   (page-footer)])

(defn glossary-page
  "Render the public four-category Learner Glossary page with instant search, category filtering, and direct entry URLs."
  [{:keys [categories category-counts active-category active-category-slug query
           focused-slug focused-entry entries total-entries matching-count notice auth-claims]}]
  (let [search-text (or query "")
        visible-slugs (set (map :slug entries))
        active-cat (or active-category :all)]
    [:main#app.lemma-shell
     [:style page-css]
     (inflection-guide-loader)
     (glossary-loader)
     (glossary-data-node)
     (top-nav-bar {:active :glossary
                   :auth-claims auth-claims
                   :return-to (logic/glossary-href focused-slug)})
     [:div#learner-glossary-standalone
      (cond-> {:data-glossary-active-category (or active-category-slug "all")
               :data-glossary-query search-text}
        (seq focused-slug) (assoc :data-glossary-focused-slug focused-slug
                                  :data-glossary-focused-title (:title focused-entry)))
      [:header.lemma-header
       [:h1 "Polish Learner Glossary"]
       [:p.lemma-subtitle
        "Plain-English explanations for every Polish linguistic term and spaced-repetition study concept used across Study, Lemma Reference, and the Inflection Guide."]]
      (when (seq notice)
        [:aside#glossary-notice.inflect-notice {:role "status"} notice])
      [:div#glossary-focused-banner.inflect-highlight-banner
       {:data-glossary-focused-banner "true"
        :hidden (nil? focused-entry)}
       [:p.inflect-highlight-banner-copy
        "Selected glossary entry: "
        [:span {:data-glossary-focused-label "true"}
         (or (:title focused-entry) "")]]
       [:button.lemma-btn.lemma-btn-sm
        {:type "button"
         :data-glossary-clear-focus "true"}
        "Clear selection"]]
      [:form.lemma-search-bar
       {:method "get"
        :action "/glossary"
        :data-glossary-search-form "true"}
       (when (not= :all active-cat)
         [:input {:type "hidden" :name "category" :value active-category-slug}])
       [:input#glossary-search.lemma-search-input
        {:type "search"
         :name "q"
         :value search-text
         :placeholder "Search by term, abbreviation (gen., impf., 1st sg, FSRS, się), Polish name (dopełniacz), or explanation..."
         :aria-label "Search Learner Glossary entries"
         :autocomplete "off"}]
       [:button.lemma-btn.lemma-btn-primary {:type "submit"} "Search"]
       [:button#glossary-search-clear.lemma-btn
        {:type "button"
         :hidden (str/blank? search-text)
         :data-glossary-clear-search "true"}
        "Clear"]]
      [:div.glossary-category-bar {:role "group" :aria-label "Filter glossary by category"}
       [:button.glossary-cat-btn
        {:type "button"
         :data-glossary-category-btn "all"
         :aria-pressed (if (= :all active-cat) "true" "false")}
        (str "All (" total-entries ")")]
       (for [{:keys [id slug label]} categories]
         [:button.glossary-cat-btn
          {:type "button"
           :data-glossary-category-btn slug
           :aria-pressed (if (= id active-cat) "true" "false")}
          (str label " (" (get category-counts id 0) ")")])]
      [:div.lemma-meta-row
       [:span#glossary-result-summary
        (if (seq search-text)
          (str "Showing " matching-count " of " total-entries " glossary "
               (if (= 1 matching-count) "entry" "entries")
               " for \"" search-text "\"")
          (if (= :all active-cat)
            (str "Showing all " total-entries " curated glossary entries across 4 categories")
            (str "Showing " matching-count " glossary "
                 (if (= 1 matching-count) "entry" "entries") " in this category")))]]
      [:section#glossary-empty.lemma-empty {:hidden (boolean (seq entries))}
       [:h2 "No matching glossary entries"]
       [:p "Try another term, abbreviation (like gen., impf., FSRS, or się), or Polish grammatical name, or browse all four categories."]
       [:button.lemma-btn.lemma-btn-sm
        {:type "button"
         :data-glossary-reset-filters "true"}
        "Show all entries"]]
      [:div#glossary-categories-container
       (for [{:keys [id slug label summary]} categories
             :let [cat-entries (filterv #(= id (:category %)) logic/glossary-entries)
                   visible-in-cat (filterv #(contains? visible-slugs (:slug %)) cat-entries)]]
         [:section.glossary-category-section
          {:id (str "glossary-cat-" slug)
           :data-glossary-category-section slug
           :hidden (empty? visible-in-cat)}
          [:div.glossary-category-head
           [:h2 label]
           [:p summary]]
          [:div.glossary-card-grid
           (for [entry cat-entries
                 :let [card (glossary-entry-card entry focused-slug)]]
             (if (contains? visible-slugs (:slug entry))
               card
               (assoc-in card [1 :hidden] true)))]])]]
     (inflection-guide-modal)
     (learner-glossary-modal)
     (page-footer)]))

(defn- play-clip-button
  ([entry] (play-clip-button entry {}))
  ([{:keys [slug lemma has-pronunciation-clip pronunciation-clip-url]} {:keys [compact?]}]
   (when (and has-pronunciation-clip (seq pronunciation-clip-url))
     [:button
      {:type "button"
       :class (if compact? "lemma-audio-btn lemma-audio-btn-sm" "lemma-audio-btn")
       :data-lemma-audio-play slug
       :data-lemma-audio-src pronunciation-clip-url
       :data-audio-state "idle"
       :aria-pressed "false"
       :aria-label (str "Play pronunciation for " lemma)
       :title (str "Play pronunciation for " lemma)}
      [:svg.lemma-audio-icon
       {:viewBox "0 0 24 24"
        :width "18"
        :height "18"
        :fill "none"
        :stroke "currentColor"
        :stroke-width "2"
        :stroke-linecap "round"
        :stroke-linejoin "round"
        :aria-hidden "true"}
       [:polygon {:points "11 5 6 9 2 9 2 15 6 15 11 19 11 5"
                  :fill "currentColor"
                  :stroke "none"}]
       [:path.lemma-audio-wave-1 {:d "M15.54 8.46a5 5 0 0 1 0 7.07"}]
       [:path.lemma-audio-wave-2 {:d "M19.07 4.93a10 10 0 0 1 0 14.14"}]]])))

(defn- autoplay-toggle []
  [:sb-toggle.lemma-autoplay-toggle
   {:size "sm"
    :label "Autoplay"
    :checked true
    :data-lemma-autoplay-toggle "true"
    :data-preserve-attr "checked"}])

;; --- Shared Profile & Cross-Lemma Connection Presentation ---

(defn- connection-anchor-attrs [target-slug {:keys [return-to]}]
  {:href (profile-href target-slug return-to)
   :data-connection-link-target target-slug})

(defn- grammar-rows [{:keys [verb-aspect aspect-partner reflexive-note government
                             noun-gender number-note structural-note]}
                     connections
                     {:keys [current-slug] :as nav-opts}]
  (let [linked-partner (first (filter #(and (= :aspect-partner (:kind %))
                                            (:in-catalogue %)
                                            (seq (:target-slug %))
                                            (not= current-slug (:target-slug %))
                                            (not (logic/self-connection? {:slug current-slug} %)))
                                      connections))]
    (keep identity
          [(when verb-aspect
             [(glossary-term "verb-aspect" "Verb aspect")
              (glossary-term (get logic/aspect->glossary-slug verb-aspect)
                             (get aspect-labels verb-aspect (name verb-aspect)))])
           (when aspect-partner
             [(glossary-term "aspect-partner" "Aspect partner")
              (if linked-partner
                [:a.lemma-connection-link
                 (connection-anchor-attrs (:target-slug linked-partner) nav-opts)
                 aspect-partner]
                aspect-partner)])
           (when reflexive-note
             [(glossary-term "reflexive" "Reflexive się")
              (glossary-prose reflexive-note)])
           (when government
             [(glossary-term "case-government" "Case / preposition government")
              (glossary-prose government)])
           (when noun-gender
             [(glossary-term "grammatical-gender" "Grammatical gender")
              (glossary-term (get logic/gender->glossary-slug noun-gender)
                             (get gender-labels noun-gender (name noun-gender)))])
           (when number-note
             [(glossary-term "singular-plural" "Number quirks")
              (glossary-prose number-note)])
           (when structural-note
             [(glossary-term "grammatical-case" "Grammar & structure")
              (glossary-prose structural-note)])])))

(defn- render-bolded-segments [segments]
  (for [{:keys [text target?]} segments]
    (if target?
      [:strong.lemma-target-highlight {:data-lemma-target "true"} text]
      text)))

(defn- render-bolded-polish [polish]
  (let [parsed (logic/parse-example-sentence polish)]
    (if (or (:error parsed) (empty? (:segments parsed)))
      (logic/strip-example-markers polish)
      (render-bolded-segments (:segments parsed)))))

(defn- render-blanked-segments [segments]
  (for [{:keys [text blank?]} segments]
    (if blank?
      [:span.study-example-blank {:data-example-blank "true"} text]
      text)))

(defn- sense-item [{:keys [gloss when-to-use patterns register]}]
  [:li
   [:div
    [:span.lemma-gloss gloss]
    (when (seq register)
      (list " " (register-pill register)))]
   [:p.lemma-cue when-to-use]
   [:ul.lemma-patterns
    (for [{:keys [polish english]} patterns]
      [:li
       [:span.lemma-pattern-pl (render-bolded-polish polish)]
       " — "
       [:span.lemma-pattern-en english]])]])

(defn- connection-item [{:keys [kind display target-lemma in-catalogue target-slug note] :as conn}
                        {:keys [current-slug] :as nav-opts}]
  (let [self-link? (and (seq current-slug)
                        (logic/self-connection? {:slug current-slug} conn))
        clickable? (and in-catalogue (seq target-slug) (not self-link?))]
    [:li.lemma-connection-item
     (cond-> {:data-connection-kind (name kind)
              :data-target-lemma target-lemma
              :data-in-catalogue (str (boolean clickable?))}
       clickable? (assoc :data-target-slug target-slug))
     (cond
       clickable?
       [:div.lemma-connection-head
        [:a.lemma-connection-link
         (connection-anchor-attrs target-slug nav-opts)
         [:strong display]
         " → "
         [:span.lemma-connection-target target-lemma]]
        [:span.lemma-pill.lemma-pill-link "In catalogue"]]

       self-link?
       [:div.lemma-connection-head
        [:span.lemma-connection-plain
         [:strong display]]]

       :else
       [:div.lemma-connection-head
        [:span.lemma-connection-plain
         [:strong display]
         " · Target lemma: "
         [:span.lemma-pattern-pl target-lemma]]
        [:span.lemma-pill.lemma-pill-muted "Outside catalogue"]])
     (when (seq note)
       [:p.lemma-cue (glossary-prose note)])]))

(defn- sense-groups-content [sense-groups]
  (seq
   (first
    (reduce
     (fn [[nodes next-num] {:keys [pos senses]}]
       [(conj nodes
              [:div.lemma-pos-group
               [:h3.lemma-pos-heading
                (glossary-term (get logic/pos->glossary-slug pos) (pos-label pos))]
               [:ol.lemma-sense-list
                (cond-> {}
                  (> next-num 1) (assoc :start (str next-num)))
                (for [s senses]
                  (sense-item s))]])
        (+ next-num (count senses))])
     [[] 1]
     sense-groups))))

(defn- study-status-badge
  ([status] (study-status-badge status nil))
  ([status id]
   (when status
     (glossary-pill
      (get logic/study-status->glossary-slug status)
      (get reference-study-status-labels status (name status))
      (cond-> {:class (str "lemma-pill-status-" (name status))
               :data-lemma-study-status (name status)}
        id (assoc :id id))))))

(defn- profile-study-bar [{:keys [slug learner-study]}]
  (when learner-study
    (let [{:keys [study-status known? recall-direction directions]} learner-study]
      [:div#profile-study-bar.profile-study-bar {:aria-label "Your study status"}
       [:div.profile-study-meta
        (study-status-badge study-status "profile-study-status")
        (when (= :both recall-direction)
          [:div#profile-direction-details.profile-direction-list
           (for [{:keys [direction status reps]} directions]
             [:span.lemma-pill.lemma-pill-muted
              {:data-profile-direction (name direction)
               :data-profile-direction-status (name status)}
              (str (get study-direction-labels direction (name direction))
                   ": "
                   (get reference-study-status-labels status (name status))
                   (when (pos? reps)
                     (str " (" reps (if (= 1 reps) " rep)" " reps)"))))])])]
       [:button#profile-known-toggle-btn.lemma-btn.lemma-btn-sm
        {:type "button"
         :data-toggle-known-lemma slug
         :data-known-action (if known? "restore" "mark-known")
         :on/click {:effect (ui/dispatch :lemma/set-known-lemma
                                         {:slug slug :known (not known?) :source :profile})}}
        (if known? "Restore to study queue" "Already know")]])))

(defn- profile-personal-note-section [slug personal-note editing-note note-draft]
  (let [has-note? (boolean (seq personal-note))
        current-text (or personal-note "")]
    [:section#profile-personal-note-section.lemma-section
     {:aria-label "Private personal note"}
     [:h2 (glossary-term "personal-note" "Personal note")]
     [:div#profile-personal-note-display {:bind/show (ui/js "!" editing-note)}
      (if has-note?
        [:div
         [:p#profile-personal-note-text.study-personal-note-text personal-note]
         [:div.study-note-actions
          [:button#profile-edit-personal-note-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/effects
                                (ui/set-signal note-draft current-text)
                                (ui/set-signal editing-note true))}}
           "Edit note"]
          [:button#profile-clear-personal-note-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/effects
                                (ui/set-signal note-draft "")
                                (ui/set-signal editing-note false)
                                (ui/dispatch :lemma/set-personal-note
                                             {:slug slug :note ""}))}}
           "Clear note"]]]
        [:div
         [:p.lemma-cue "Add a private mnemonic or reminder for this lemma."]
         [:div.study-note-actions
          [:button#profile-add-personal-note-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/effects
                                (ui/set-signal note-draft "")
                                (ui/set-signal editing-note true))}}
           "Add personal note"]]])]
     [:form#profile-personal-note-form.study-note-form
      {:bind/show editing-note
       :on/submit {:effect (ui/effects
                            (ui/set-signal editing-note false)
                            (ui/dispatch :lemma/set-personal-note
                                         {:slug slug :note note-draft}))
                   :modifiers {:prevent true}}}
      [:p#profile-personal-note-visibility-notice.study-note-notice
       "Personal notes are private to your account and appear only on the back of Study Cards (never on the front) and on the Lemma Profile."]
      [:textarea#profile-personal-note-input
       {:rows 3
        :maxlength (str logic/personal-note-max-length)
        :placeholder "Write a private plain-text mnemonic or study reminder (up to 1,000 characters)..."
        :aria-label "Personal note"
        :bind/value note-draft}]
      [:div.study-note-actions
       [:button#profile-save-personal-note-btn.lemma-btn.lemma-btn-sm.lemma-btn-primary
        {:type "submit"}
        "Save note"]
       (when has-note?
         [:button#profile-clear-personal-note-edit-btn.lemma-btn.lemma-btn-sm
          {:type "button"
           :on/click {:effect (ui/effects
                               (ui/set-signal note-draft "")
                               (ui/set-signal editing-note false)
                               (ui/dispatch :lemma/set-personal-note
                                            {:slug slug :note ""}))}}
          "Clear note"])
       [:button#profile-cancel-personal-note-btn.lemma-btn.lemma-btn-sm
        {:type "button"
         :on/click {:effect (ui/set-signal editing-note false)}}
        "Cancel"]]]]))

(defn- profile-article-body
  [profile {:keys [return-to note-signals]}]
  (let [sense-groups (logic/group-senses-by-pos (:senses profile))
        extended-senses (:extended-senses profile)
        extended-sense-groups (when (seq extended-senses)
                                (logic/group-senses-by-pos extended-senses))
        nav-opts {:return-to return-to
                  :current-slug (:slug profile)}
        g-rows (grammar-rows (:grammar profile) (:connections profile) nav-opts)
        connection-groups (logic/group-connections-by-kind (:connections profile))]
    [:article
     (cond-> {:id "lemma-profile" :data-lemma-slug (:slug profile)}
       (and (:has-pronunciation-clip profile)
            (seq (:pronunciation-clip-url profile)))
       (assoc :data-lemma-autoplay-src (:pronunciation-clip-url profile)))
     [:header.lemma-header
      [:div.lemma-card-head
       (glossary-term "frequency-rank" (str "Rank #" (:rank profile)) {:class "lemma-rank"})
       (when-let [cov-text (logic/format-cumulative-coverage (:cumulative-coverage profile))]
         [:span#lemma-profile-coverage.lemma-coverage-badge
          {:data-cumulative-coverage (str (:cumulative-coverage profile))}
          (str "· Top " (:rank profile) ": " cov-text " ")
          (glossary-term "corpus-coverage" "corpus coverage")])
       (for [{:keys [pos]} sense-groups]
         (pos-pill pos))]
      [:div.lemma-headword-row
       [:h1 (:lemma profile)]
       [:div.lemma-audio-controls
        (play-clip-button profile)
        (autoplay-toggle)]]
      [:p {:id "lemma-glanceable-summary"
           :class "lemma-summary"}
       (:summary profile)]
      (lemma-morphology-strip profile {:surface-role :profile})
      (when (:learner-study profile)
        (profile-study-bar profile))]

     [:section {:id "lemma-senses" :class "lemma-section"}
      [:h2 (glossary-term "core-sense" "Everyday meanings") " & usage"]
      (sense-groups-content sense-groups)]

     (when (seq extended-sense-groups)
       (let [ext-count (count extended-senses)
             summary-label (str "Extended senses (" ext-count
                                (if (= 1 ext-count) " less common usage)" " less common usages)"))]
         [:section {:id "lemma-extended-senses"
                    :class "lemma-extended-section"
                    :aria-label "Extended senses"
                    :data-extended-sense-count (str ext-count)}
          [:sb-details.lemma-extended-details
           {:id (str "lemma-extended-senses-disclosure-" (logic/slug-dom-id (:slug profile)))
            :summary summary-label
            :name "extended-senses"
            :data-extended-senses-slug (:slug profile)}
           [:p.lemma-extended-intro
            (glossary-prose "Extended senses cover less common, formal, literary, colloquial, specialized, or secondary meanings.")]
           (sense-groups-content extended-sense-groups)]]))

     (when (seq g-rows)
       [:section {:id "lemma-grammar" :class "lemma-section"}
        [:h2 "Polish grammar essentials"]
        [:dl.lemma-dl
         (mapcat (fn [[label value]]
                   [[:dt label] [:dd value]])
                 g-rows)]])

     (when (seq (:pitfall profile))
       [:aside {:id "lemma-pitfall" :class "lemma-pitfall"}
        [:h2 "Watch out (English-speaker note)"]
        [:p (glossary-prose (:pitfall profile))]])

     [:section {:id "lemma-surface-forms" :class "lemma-section"}
      [:h2 "Top everyday " (glossary-term "surface-form" "surface forms")]
      [:table.lemma-forms-table
       [:thead
        [:tr
         [:th "Form"]
         [:th "Plain-English role"]]]
       [:tbody
        (for [{:keys [form label]} (:surface-forms profile)]
          [:tr
           [:td [:strong form]]
           [:td (glossary-prose label)]])]]]

     (when (seq connection-groups)
       [:section {:id "lemma-connections" :class "lemma-section"}
        [:h2 "Related " (glossary-term "lemma" "lemmas") " & " (glossary-term "fixed-expression" "fixed expressions")]
        (for [{:keys [kind items]} connection-groups]
          [:div.lemma-pos-group
           [:h3.lemma-pos-heading
            (glossary-term (get logic/connection-kind->glossary-slug kind)
                           (get connection-kind-labels kind (name kind)))]
           [:ul.lemma-connections
            (for [item items]
              (connection-item item nav-opts))]])])

     (when (and (:learner-study profile) note-signals)
       (profile-personal-note-section (:slug profile)
                                      (get-in profile [:learner-study :personal-note])
                                      (:editing-note note-signals)
                                      (:note-draft note-signals)))]))

;; --- Catalogue Browse & Search View ---

(defn- match-badge [{:keys [match-reason matched-forms]}]
  (when match-reason
    (let [label (if (seq matched-forms)
                  (str (get match-reason-labels match-reason "Match") ": " (str/join ", " matched-forms))
                  (get match-reason-labels match-reason "Match"))]
      [:span.lemma-pill.lemma-pill-match label])))

(defn- lemma-card [{:keys [slug lemma rank summary primary-pos top-forms inflection-classes study-status known?] :as entry} return-to]
  [:li.lemma-card {:id (str "lemma-row-" (logic/slug-dom-id slug))
                   :data-lemma-slug slug}
   [:div.lemma-card-head
    (glossary-term "frequency-rank" (str "#" rank) {:class "lemma-rank"})
    [:a.lemma-link {:href (profile-href slug return-to)}
     lemma]
    (play-clip-button entry {:compact? true})
    (when primary-pos
      (pos-pill primary-pos))
    (row-inflection-badges inflection-classes)
    (study-status-badge study-status)
    (match-badge entry)
    (when study-status
      [:span.lemma-card-actions
       [:button.lemma-btn.lemma-btn-sm
        {:type "button"
         :data-toggle-known-lemma slug
         :data-known-action (if known? "restore" "mark-known")
         :on/click {:effect (ui/dispatch :lemma/set-known-lemma
                                         {:slug slug :known (not known?) :source :reference})}}
        (if known? "Restore" "Already know")]])]
   [:p.lemma-summary summary]
   (when (seq top-forms)
     [:p.lemma-forms-inline
      (glossary-term "surface-form" "Common forms")
      (str ": " (str/join ", " top-forms))])])

(defn- infinite-scroll-footer [{:keys [entries total has-more query]}]
  (when (seq entries)
    [:div#lemma-infinite-footer.lemma-infinite-footer {:aria-busy "false"}
     (if has-more
       (list
        [:div#lemma-infinite-sentinel.lemma-infinite-sentinel
         {:aria-hidden "true"
          :data-infinite-sentinel "true"}]
        [:div#lemma-infinite-loading.lemma-infinite-status.lemma-infinite-loading
         {:role "status"
          :aria-live "polite"
          :hidden true
          :data-preserve-attr "hidden"}
         [:span.lemma-spinner {:aria-hidden "true"}]
         [:span "Loading more lemmas…"]]
        [:div#lemma-infinite-error.lemma-infinite-status.lemma-infinite-error
         {:role "alert"
          :hidden true
          :data-preserve-attr "hidden"}
         [:span "Could not load more lemmas. Check your connection and try again."]
         [:button#lemma-infinite-retry-btn.lemma-btn.lemma-btn-sm
          {:type "button"
           :data-infinite-retry "true"}
          "Retry"]])
       [:p#lemma-infinite-end.lemma-infinite-end
        {:role "status"
         :data-infinite-end "true"}
        (if (seq query)
          (str "End of results — all " total (if (= 1 total) " matching lemma shown." " matching lemmas shown."))
          (str "End of list — all " total (if (= 1 total) " ranked Polish lemma shown." " ranked Polish lemmas shown.")))])]))

(defn catalogue-page
  "Render the public continuous-scroll Polish Lemma browse and multi-match lookup page."
  [{:keys [entries total loaded batch-size has-more next-loaded query auth-claims] :as data}]
  (let [search-text (or query "")
        loaded-count (or loaded (count entries))
        effective-batch (or batch-size logic/default-batch-size)
        return-to (if (seq search-text)
                    (str "/reference?q=" (logic/encode-query-value search-text))
                    "/reference")
        search-refresh-params (fn [q-val]
                                (cond-> {:q q-val}
                                  (not= effective-batch logic/default-batch-size)
                                  (assoc :batch-size effective-batch)))]
    (ui/with-signals [q {:name "q" :init search-text :stable? true}]
      [:main#app.lemma-shell
       (cond-> {:data-reference-scroll "true"
                :data-reference-query search-text
                :data-reference-total (str total)
                :data-reference-loaded (str loaded-count)
                :data-reference-batch-size (str effective-batch)
                :data-reference-has-more (if has-more "true" "false")}
         next-loaded (assoc :data-reference-next-loaded (str next-loaded)))
       [:style page-css]
       (audio-loader)
       (reference-scroll-loader)
       (inflection-guide-loader)
       (glossary-loader)
       (glossary-data-node)
       (top-nav-bar {:active :reference :auth-claims auth-claims :return-to return-to})
       [:header.lemma-header
        [:h1 "Polish Lemma Reference"]
        [:p.lemma-subtitle
         "Browse everyday Polish "
         (glossary-term "lemma" "lemmas")
         " by "
         (glossary-term "frequency-rank" "frequency rank")
         " or look up any Polish headword, inflected "
         (glossary-term "surface-form" "surface form")
         ", or English meaning."]]
       [:form.lemma-search-bar
        {:method "get"
         :action "/reference"
         :on/submit {:effect (ui/refresh :lemma/catalogue-page (search-refresh-params q))
                     :modifiers {:prevent true}}}
        [:input#lemma-search.lemma-search-input
         {:type "search"
          :name "q"
          :value search-text
          :placeholder "Search Polish lemma (wziąć, zolty), surface form (weź, ma, ci), or English (supposed)..."
          :aria-label "Search Polish lemmas, surface forms, or English meanings"
          :bind/value q
          :on/input {:effect (ui/refresh :lemma/catalogue-page (search-refresh-params q))
                     :modifiers {:debounce "200ms"}}}]
        [:button.lemma-btn.lemma-btn-primary {:type "submit"} "Search"]
        (when (seq search-text)
          [:a#lemma-search-clear.lemma-btn
           {:href (ui/href :lemma/catalogue-page {})
            :on/click {:effect (ui/effects
                                (ui/set-signal q "")
                                (ui/refresh :lemma/catalogue-page (search-refresh-params "")))
                       :modifiers {:prevent true}}}
           "Clear"])]
       [:div.lemma-meta-row
        [:span#lemma-result-summary
         (if (seq search-text)
           (if has-more
             (str "Showing " loaded-count " of " total " matching lemmas for \"" search-text "\"")
             (str total (if (= 1 total) " matching lemma for " " matching lemmas for ") "\"" search-text "\""))
           (str "Showing " loaded-count " of " total " ranked Polish lemmas"))]]
       (if (seq entries)
         [:ol#lemma-results.lemma-list
          (for [entry entries]
            (lemma-card entry return-to))]
         [:section#lemma-empty.lemma-empty
          [:h2 "No matching lemmas found"]
          [:p (if (seq search-text)
                (str "No lemma, surface form, or English gloss in this catalogue matched \"" search-text "\". Try another spelling or browse the ranked list.")
                "The Polish lemma catalogue is currently empty.")]])
       (infinite-scroll-footer data)
       (inflection-guide-modal)
       (learner-glossary-modal)
       (page-footer)])))

;; --- Full Lemma Profile View ---

(defn profile-page
  "Render the public full Lemma Profile page or a clear not-found state, with signed-in study controls when authenticated."
  [{:keys [slug return-to profile auth-claims]}]
  (let [render-shell (fn [note-signals]
                       [:main#app.lemma-shell
                        [:style page-css]
                        (audio-loader)
                        (reference-scroll-loader)
                        (inflection-guide-loader)
                        (glossary-loader)
                        (glossary-data-node)
                        (top-nav-bar {:active :reference
                                      :auth-claims auth-claims
                                      :return-to (profile-href slug nil)})
                        [:nav.lemma-nav-row {:aria-label "Lemma navigation"}
                         (when (seq return-to)
                           [:a#lemma-return-link.lemma-btn.lemma-btn-primary
                            {:href return-to
                             :data-lemma-return-link "true"}
                            "← Back"])
                         [:a.lemma-btn
                          {:href (ui/href :lemma/catalogue-page {})
                           :data-reference-reset "true"}
                          "← All Polish lemmas"]]
                        (if-not profile
                          [:section#lemma-not-found.lemma-empty
                           [:h1 "Lemma profile not found"]
                           [:p (str "No active Polish lemma profile exists for \"" slug "\".")]
                           [:p
                            [:a.lemma-btn.lemma-btn-primary {:href (ui/href :lemma/catalogue-page {})}
                             "Browse Polish lemmas"]]]
                          (profile-article-body profile {:return-to return-to
                                                         :note-signals note-signals}))
                        (inflection-guide-modal)
                        (learner-glossary-modal)
                        (page-footer)])]
    (if (:learner-study profile)
      (ui/with-signals [profile-editing-note {:init false}
                        profile-note-draft {:init ""}]
        (render-shell {:editing-note profile-editing-note
                       :note-draft profile-note-draft}))
      (render-shell nil))))

;; --- Polish Lemma Spaced Repetition Study Views ---

(def ^:private study-rating-specs
  [[:again "Again" "1" "study-rating-btn study-rating-again"]
   [:hard "Hard" "2" "study-rating-btn"]
   [:good "Good" "3" "study-rating-btn study-rating-good"]
   [:easy "Easy" "4" "study-rating-btn"]])

(def ^:private study-state-labels
  {:new "New"
   :learning "Learning"
   :review "Review"
   :relearning "Relearning"})

(def ^:private recall-direction-mode-labels
  {:pl-to-en "PL → EN"
   :en-to-pl "EN → PL"
   :both "Both (PL ↔ EN)"})

(def ^:private recall-direction-subtitles
  {:pl-to-en "Catalogue-backed Polish → English recognition scheduled with FSRS-6."
   :en-to-pl "Catalogue-backed English → Polish production scheduled with FSRS-6."
   :both "Catalogue-backed recognition & production with independent FSRS-6 schedules and same-day sibling burying."})

(def ^:private short-aspect-labels
  {:imperfective "Imperfective verb"
   :perfective "Perfective verb"
   :biaspectual "Biaspectual verb"})

(defn- study-shortcuts-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaStudyShortcutsInitialized || import('/assets/study-shortcuts.js')"}])

(defn- study-preview-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaStudyPreviewInitialized || import('/assets/study-preview.js')"}])

(defn- study-stream-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaStudyStreamInitialized || import('/assets/study-stream.js')"}])

(defn- js-string-literal [s]
  (str "'"
       (str/escape (str s)
                   {\\ "\\\\"
                    \' "\\'"
                    \" "\\\""
                    \newline "\\n"
                    \return "\\r"})
       "'"))

(defn- preview-refresh-effect []
  (ui/refresh :lemma/study-page
              {:preview-reviews (ui/js "window.__lemmaStudyPreview?.getReviews() || []")
               :preview-known-slugs (ui/js "window.__lemmaStudyPreview?.getKnownSlugs() || []")
               :preview-known-events (ui/js "window.__lemmaStudyPreview?.getKnownEvents?.() || []")
               :preview-extra-new-requests (ui/js "window.__lemmaStudyPreview?.getExtraNewRequests?.() || []")
               :preview-recall-direction (ui/js "window.__lemmaStudyPreview?.getRecallDirection() || 'pl-to-en'")
               :preview-expand-card-back-details (ui/js "Boolean(window.__lemmaStudyPreview?.getExpandCardBackDetails?.())")
               :preview-extra-new (ui/js "window.__lemmaStudyPreview?.getExtraNew() || 0")
               :preview-synced true
               :timezone (ui/js "window.__lemmaStudyPreview?.getTimezone() || 'UTC'")}))

(defn- format-instant [ms]
  (when ms
    (str (Instant/ofEpochMilli (long ms)))))

(defn- study-grammar-rows
  [{:keys [verb-aspect aspect-partner reflexive-note government
           noun-gender number-note structural-note]}
   connections
   current-slug]
  (let [linked-partner (first (filter #(and (= :aspect-partner (:kind %))
                                            (:in-catalogue %)
                                            (seq (:target-slug %))
                                            (not= current-slug (:target-slug %))
                                            (not (logic/self-connection? {:slug current-slug} %)))
                                      connections))]
    (keep identity
          [(when verb-aspect
             [(glossary-term "verb-aspect" "Verb aspect")
              (glossary-term (get logic/aspect->glossary-slug verb-aspect)
                             (get aspect-labels verb-aspect (name verb-aspect)))])
           (when aspect-partner
             [(glossary-term "aspect-partner" "Aspect partner")
              (if linked-partner
                [:a.lemma-connection-link
                 {:href (profile-href (:target-slug linked-partner) "/study")
                  :data-connection-link-target (:target-slug linked-partner)}
                 aspect-partner]
                aspect-partner)])
           (when reflexive-note
             [(glossary-term "reflexive" "Reflexive się")
              (glossary-prose reflexive-note)])
           (when government
             [(glossary-term "case-government" "Case / preposition government")
              (glossary-prose government)])
           (when noun-gender
             [(glossary-term "grammatical-gender" "Grammatical gender")
              (glossary-term (get logic/gender->glossary-slug noun-gender)
                             (get gender-labels noun-gender (name noun-gender)))])
           (when number-note
             [(glossary-term "singular-plural" "Number quirks")
              (glossary-prose number-note)])
           (when structural-note
             [(glossary-term "grammatical-case" "Grammar & structure")
              (glossary-prose structural-note)])])))

(defn- study-connection-chip
  [{:keys [display target-lemma in-catalogue target-slug] :as conn} current-slug]
  (let [self-link? (and (seq current-slug)
                        (logic/self-connection? {:slug current-slug} conn))
        clickable? (and in-catalogue (seq target-slug) (not self-link?))
        chip-label (if (str/includes? (str/lower-case (str display))
                                      (str/lower-case (str target-lemma)))
                     display
                     (str display " (" target-lemma ")"))]
    (if clickable?
      [:a.study-connection-link
       {:href (profile-href target-slug "/study")
        :data-connection-link-target target-slug}
       chip-label]
      [:span.lemma-pill.lemma-pill-muted
       {:data-out-of-catalogue-connection target-lemma}
       chip-label])))

(defn- recognition-prompt-body
  ([prompt] (recognition-prompt-body prompt false))
  ([{:keys [senses]} history?]
   (when (seq senses)
     [(if history?
        :div.study-recognition-examples
        :div#study-card-recognition-examples.study-recognition-examples)
      (cond-> {:data-recognition-examples "true"}
        history? (assoc :data-history-recognition-examples "true"))
      [:ol.study-prompt-sense-list
       (for [{:keys [number pos register examples]} senses]
         [:li {:data-sense-number (str number)}
          [:div.study-example-sense-meta
           (pos-pill pos)
           (when (seq register)
             (register-pill register {:class "lemma-pill-muted"}))]
          [:ul.study-example-list
           (for [{:keys [segments]} examples]
             [:li.study-example-item
              [:span.lemma-pattern-pl (render-bolded-segments segments)]])]])]])))

(defn- production-prompt-senses [senses start-num]
  [:ol.study-prompt-sense-list
   (cond-> {}
     (and start-num (> start-num 1)) (assoc :start (str start-num)))
   (for [{:keys [number gloss when-to-use register examples]} senses]
     [:li (cond-> {} number (assoc :data-sense-number (str number)))
      [:div
       [:span.study-prompt-gloss gloss]
       (when (seq register)
         (list " " (register-pill register)))]
      (when (seq when-to-use)
        [:p.lemma-cue when-to-use])
      (when (seq examples)
        [:ul.study-example-list {:data-production-examples "true"}
         (for [{:keys [segments english]} examples]
           [:li.study-example-item
            [:span.lemma-pattern-pl (render-blanked-segments segments)]
            " — "
            [:span.study-example-en english]])])])])

(defn- production-prompt-body
  ([prompt] (production-prompt-body prompt false))
  ([{:keys [sense-groups]} history?]
   [(if history?
      :div.study-production-prompt
      :div#study-card-production-prompt.study-production-prompt)
    (if history?
      {:data-history-production-prompt "true"}
      {})
    (if (= 1 (count sense-groups))
      (production-prompt-senses (:senses (first sense-groups)) (:start (first sense-groups)))
      (for [{:keys [pos start senses]} sense-groups]
        [:div.lemma-pos-group
         [:h3.lemma-pos-heading
          (glossary-term (get logic/pos->glossary-slug pos) (pos-label pos))]
         (production-prompt-senses senses start)]))]))

(defn- personal-note-section [slug personal-note editing-note note-draft]
  (let [has-note? (boolean (seq personal-note))
        current-text (or personal-note "")]
    [:section#study-personal-note-section.study-personal-note-box
     {:aria-label "Private personal note"
      :data-study-note-box "true"
      :data-note-slug slug
      :data-note-value current-text}
     [:h3.study-back-heading (glossary-term "personal-note" "Personal note")]
     [:div#study-personal-note-display {:bind/show (ui/js "!" editing-note)}
      (if has-note?
        [:div
         [:p#study-personal-note-text.study-personal-note-text personal-note]
         [:div.study-note-actions
          [:button#edit-personal-note-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/effects
                                (ui/set-signal note-draft current-text)
                                (ui/set-signal editing-note true))}}
           "Edit note"]
          [:button#clear-personal-note-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/effects
                                (ui/set-signal note-draft "")
                                (ui/set-signal editing-note false)
                                (ui/dispatch :lemma/set-personal-note
                                             {:slug slug :note ""}))}}
           "Clear note"]]]
        [:div
         [:p.lemma-cue "Add a private mnemonic or reminder for this lemma."]
         [:div.study-note-actions
          [:button#add-personal-note-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/effects
                                (ui/set-signal note-draft "")
                                (ui/set-signal editing-note true))}}
           "Add personal note"]]])]
     [:form#personal-note-form.study-note-form
      {:bind/show editing-note
       :on/submit {:effect (ui/effects
                            (ui/set-signal editing-note false)
                            (ui/dispatch :lemma/set-personal-note
                                         {:slug slug :note note-draft}))
                   :modifiers {:prevent true}}}
      [:p#personal-note-visibility-notice.study-note-notice
       "Personal notes are private to your account and appear only on the back of Study Cards (never on the front) and on the Lemma Profile."]
      [:textarea#personal-note-input
       {:rows 3
        :maxlength (str logic/personal-note-max-length)
        :placeholder "Write a private plain-text mnemonic or study reminder (up to 1,000 characters)..."
        :aria-label "Personal note"
        :bind/value note-draft}]
      [:div.study-note-actions
       [:button#save-personal-note-btn.lemma-btn.lemma-btn-sm.lemma-btn-primary
        {:type "submit"}
        "Save note"]
       (when has-note?
         [:button#clear-personal-note-edit-btn.lemma-btn.lemma-btn-sm
          {:type "button"
           :on/click {:effect (ui/effects
                               (ui/set-signal note-draft "")
                               (ui/set-signal editing-note false)
                               (ui/dispatch :lemma/set-personal-note
                                            {:slug slug :note ""}))}}
          "Clear note"])
       [:button#cancel-personal-note-btn.lemma-btn.lemma-btn-sm
        {:type "button"
         :on/click {:effect (ui/set-signal editing-note false)}}
        "Cancel"]]]]))

(defn- preview-personal-note-section
  ([] (preview-personal-note-section false))
  ([history?]
   [(if history?
      :section.study-personal-note-box
      :section#study-personal-note-section.study-personal-note-box)
    {:aria-label "Private personal note"}
    [:h3.study-back-heading (glossary-term "personal-note" "Personal note")]
    [(if history? :p.lemma-cue :p#preview-personal-note-prompt.lemma-cue)
     "Personal notes are private to your account and aren't authored or saved in preview. Sign in to attach private mnemonics to Study Cards and Lemma Profiles."]
    [:div.study-note-actions
     [(if history? :a.lemma-btn.lemma-btn-sm :a#preview-personal-note-sign-in-link.lemma-btn.lemma-btn-sm)
      {:href (sign-in-href "/study")}
      "Sign in to add personal notes"]]]))

(def ^:private completed-action-labels
  {:again "Again"
   :hard "Hard"
   :good "Good"
   :easy "Easy"
   :known "Already know"})

(defn- caught-up-pacing-guidance [preview? archived?]
  (let [base-copy "Setting a realistic daily new-card limit and practising consistently each day is usually more time-efficient than cramming extra batches. "]
    (cond
      archived?
      [:p.study-caught-up-guidance
       {:data-caught-up-guidance "true"}
       (str base-copy
            (if preview?
              "Sign in to customize your daily limit in Learner settings."
              "You can adjust your daily limit anytime in Learner settings."))]

      preview?
      [:p#study-caught-up-guidance.study-caught-up-guidance
       {:data-caught-up-guidance "true"}
       base-copy
       [:a#study-caught-up-guidance-sign-in.lemma-connection-link
        {:href (sign-in-href "/study")}
        "Sign in to customize your daily limit."]]

      :else
      [:p#study-caught-up-guidance.study-caught-up-guidance
       {:data-caught-up-guidance "true"}
       base-copy
       [:button#study-caught-up-settings-btn.lemma-link-btn
        {:type "button"
         :data-open-learner-settings "true"
         :on/click {:effect (ui/action "(window.__lemmaStudyStream ? window.__lemmaStudyStream.openLearnerSettings() : document.getElementById('fsrs-settings-modal')?.show())")}}
        "Adjust in Learner settings"]])))

(defn- history-personal-note-section [slug personal-note]
  (let [current-text (or personal-note "")
        has-note? (boolean (seq current-text))]
    [:section.study-personal-note-box
     {:aria-label "Private personal note"
      :data-study-note-box "true"
      :data-note-slug slug
      :data-note-value current-text
      :data-history-note-editing "false"}
     [:h3.study-back-heading (glossary-term "personal-note" "Personal note")]
     [:div {:data-history-note-display "true"}
      (if has-note?
        (list
         [:p.study-personal-note-text {:data-history-note-text "true"} current-text]
         [:div.study-note-actions
          [:button.lemma-btn.lemma-btn-sm
           {:type "button" :data-history-note-action "edit"}
           "Edit note"]
          [:button.lemma-btn.lemma-btn-sm
           {:type "button" :data-history-note-action "clear"}
           "Clear note"]])
        (list
         [:p.lemma-cue "Add a private mnemonic or reminder for this lemma."]
         [:div.study-note-actions
          [:button.lemma-btn.lemma-btn-sm
           {:type "button" :data-history-note-action "edit"}
           "Add personal note"]]))]]))

(defn- completed-stream-card-item
  [{:keys [history-index slug direction action profile personal-note
           recognition-prompt production-prompt review-ahead?]}
   expand-extra-details?
   preview?]
  (let [production? (= :en-to-pl direction)
        resolved-recognition (when-not production?
                               (or recognition-prompt (logic/recognition-prompt profile)))
        core-sense-count (count (:senses profile))
        focus-prompt (logic/study-card-focus-prompt direction core-sense-count)
        sense-groups (logic/group-senses-by-pos (:senses profile))
        g-rows (study-grammar-rows (:grammar profile) (:connections profile) slug)
        connections (:connections profile)
        has-extra-details? (boolean (or (seq g-rows) (seq (:pitfall profile)) (seq connections)))
        action-name (name action)]
    [:li.study-stream-item
     {:id (str "study-history-item-" history-index)
      :data-history-item (str history-index)
      :data-stream-item-kind "completed-card"}
     [:section.study-card.study-history-card
      {:data-study-history-card "true"
       :data-history-index (str history-index)
       :data-completed-action action-name
       :data-lemma-slug slug
       :data-study-direction (name direction)
       :data-review-ahead (str (boolean review-ahead?))}
      [:div.study-card-header-row
       [:div.study-card-meta
        (glossary-term "frequency-rank" (str "Rank #" (:rank profile))
                       {:class "lemma-rank" :data-history-rank "true"})
        (glossary-pill "study-card" (get study-direction-labels direction (name direction))
                       {:data-history-direction "true"})
        (when review-ahead?
          (glossary-pill "review-ahead" "Review ahead"
                         {:class "study-review-ahead-pill"}))
        (when production?
          (list
           (for [pos (:pos-list production-prompt)]
             (pos-pill pos {:class "study-prompt-pos" :data-prompt-pos (name pos)}))
           (when-let [aspect (:verb-aspect production-prompt)]
             (glossary-pill (get logic/aspect->glossary-slug aspect)
                            (get short-aspect-labels aspect (name aspect))
                            {:class "study-aspect-pill"}))))
        [:span {:class (str "lemma-pill study-completed-badge study-completed-badge-" action-name)
                :data-completed-badge action-name}
         (str "Completed · " (get completed-action-labels action action-name))]]]
      [:p.study-focus-prompt
       {:data-history-focus-prompt "true"
        :data-core-sense-count (str core-sense-count)}
       (glossary-prose focus-prompt)]
      (if production?
        (production-prompt-body production-prompt true)
        (list
         [:div.lemma-headword-row
          [:h2.study-card-headword {:data-history-headword "true"} (:lemma profile)]
          [:div.lemma-audio-controls
           (play-clip-button profile)]]
         (lemma-morphology-strip profile {:surface-role :study-front})
         (recognition-prompt-body resolved-recognition true)))
      [:div.study-card-back {:data-history-card-back "true"}
       (when production?
         [:div.study-answer-reveal
          [:div.lemma-headword-row
           [:h2.study-card-headword {:data-history-headword "true"} (:lemma profile)]
           [:div.lemma-audio-controls
            (play-clip-button profile)]]
          (lemma-morphology-strip profile {:surface-role :study-back})])
       [:div.study-back-block
        [:h3.study-back-heading "Everyday " (glossary-term "core-sense" "core senses")]
        (sense-groups-content sense-groups)]
       (when has-extra-details?
         [:div.study-extra-details-section {:data-history-extra-details-section "true"}
          [:sb-details.study-extra-details
           (cond-> {:name "study-extra-details"
                    :summary (if expand-extra-details?
                               "Hide extra details"
                               "Show more about this lemma")
                    :data-study-extra-details "true"
                    :data-history-extra-details "true"
                    :data-summary-closed "Show more about this lemma"
                    :data-summary-open "Hide extra details"}
             expand-extra-details? (assoc :open true))
           [:div.study-extra-details-body
            (when (seq g-rows)
              [:div.study-back-block {:data-history-grammar "true"}
               [:h3.study-back-heading "Key grammar cues"]
               [:dl.lemma-dl
                (mapcat (fn [[label value]] [[:dt label] [:dd value]]) g-rows)]])
            (when (seq (:pitfall profile))
              [:aside.lemma-pitfall {:data-history-pitfall "true"}
               [:h2 "Watch out (English-speaker note)"]
               [:p (glossary-prose (:pitfall profile))]])
            (when (seq connections)
              [:div.study-back-block {:data-history-connections "true"}
               [:h3.study-back-heading "Related " (glossary-term "lemma" "lemmas")]
               [:div.study-lookup-row
                (for [conn connections]
                  (study-connection-chip conn slug))]])]]])
       (if preview?
         (preview-personal-note-section true)
         (history-personal-note-section slug personal-note))
       [:div.study-lookup-strip
        [:div.study-lookup-row
         [:a.lemma-btn.lemma-btn-sm
          {:href (profile-href slug "/study")
           :data-history-open-profile "true"}
          "Full Lemma Profile →"]]]
       [:div.study-rating-panel
        [:div.study-rating-grid
         (for [[rating label _key-hint btn-class] study-rating-specs
               :let [chosen? (= rating action)]]
           [:button
            (cond-> {:class btn-class
                     :type "button"
                     :disabled true
                     :aria-disabled "true"
                     :aria-pressed (if chosen? "true" "false")
                     :data-completion-action (name rating)}
              chosen? (assoc :data-chosen-action "true"))
            [:span
             (when chosen? [:span.study-chosen-mark {:aria-hidden "true"} "✓"])
             label]])]
        [:div.study-back-footer
         [:button.lemma-btn.lemma-btn-sm
          (cond-> {:type "button"
                   :disabled true
                   :aria-disabled "true"
                   :aria-pressed (if (= :known action) "true" "false")
                   :data-completion-action "known"}
            (= :known action) (assoc :data-chosen-action "true"))
          (when (= :known action) [:span.study-chosen-mark {:aria-hidden "true"} "✓"])
          "Already know (exclude from queue)"]]]]]]))

(defn- caught-up-milestone-item
  [{:keys [id summary next-due-ms can-study-extra-new review-ahead-available
           extra-new-batch-size review-ahead-batch-size review-ahead-window-hours]}
   preview?]
  (let [extra-batch (long (or extra-new-batch-size logic/extra-new-cards-batch-size))
        ahead-avail (long (or review-ahead-available 0))
        ahead-batch (long (or review-ahead-batch-size logic/review-ahead-batch-size))
        ahead-hours (long (or review-ahead-window-hours logic/review-ahead-window-hours))]
    [:li.study-stream-item.study-stream-milestone-item
     {:data-stream-item-kind "caught-up-milestone"
      :data-caught-up-milestone-id id}
     [:section.lemma-empty.study-caught-up-archived
      {:data-caught-up-milestone "true"
       :data-caught-up-archived "true"
       :aria-label "Earlier all caught up milestone"}
      [:span.lemma-pill.lemma-pill-muted.study-milestone-badge "Earlier milestone"]
      [:h2 "All caught up for today"]
      [:p.study-caught-up-summary summary]
      (when next-due-ms
        [:p.study-caught-up-next-due
         (str "Next scheduled review or daily reset at " (format-instant next-due-ms))])
      (caught-up-pacing-guidance preview? true)
      (when (or can-study-extra-new (and (not preview?) (pos? ahead-avail)))
        [:div.study-ahead-actions
         (when can-study-extra-new
           [:button.lemma-btn
            {:type "button"
             :disabled true
             :aria-disabled "true"
             :data-archived-action "extra-new"}
            (str "Study extra new cards (+" extra-batch ")")])
         (when (and (not preview?) (pos? ahead-avail))
           [:button.lemma-btn
            {:type "button"
             :disabled true
             :aria-disabled "true"
             :data-archived-action "review-ahead"}
            (str "Review ahead ("
                 (min ahead-batch ahead-avail)
                 " due in next " ahead-hours "h)")])])]]))

(defn- stream-section-header-item
  [{:keys [section-kind title subtitle]}]
  [:li.study-stream-item.study-stream-section-item
   {:data-stream-item-kind "section-header"
    :data-stream-section (name section-kind)}
   [:div.study-stream-section-divider
    {:role "heading"
     :aria-level "3"
     :data-stream-section-header (name section-kind)}
    [:span.study-stream-section-title title]
    (when (seq subtitle)
      [:span.study-stream-section-subtitle subtitle])]])

(defn- study-card-panel [{:keys [current-card preview-intervals counts pacing settings next-due-ms preview? preview-synced?]}
                         {:keys [revealed editing-note note-draft]}]
  (let [expand-extra-details? (boolean (:expand-card-back-details settings))
        reset-card-signals (if preview?
                             (ui/set-signal revealed false)
                             (ui/effects
                              (ui/set-signal revealed false)
                              (ui/set-signal editing-note false)
                              (ui/set-signal note-draft "")))]
    (if current-card
      (let [{:keys [slug direction profile state card-key personal-note recognition-prompt production-prompt review-ahead?]} current-card
            production? (= :en-to-pl direction)
            resolved-recognition (when-not production?
                                   (or recognition-prompt (logic/recognition-prompt profile)))
            core-sense-count (count (:senses profile))
            focus-prompt (logic/study-card-focus-prompt direction core-sense-count)
            sense-groups (logic/group-senses-by-pos (:senses profile))
            g-rows (study-grammar-rows (:grammar profile) (:connections profile) slug)
            connections (:connections profile)
            has-extra-details? (boolean (or (seq g-rows) (seq (:pitfall profile)) (seq connections)))
            mark-known-effect (if preview?
                                (ui/effects
                                 (ui/action (str "window.__lemmaStudyPreview?.setKnown("
                                                 (js-string-literal slug) ", true, "
                                                 (js-string-literal (name direction)) ")"))
                                 reset-card-signals
                                 (preview-refresh-effect))
                                (ui/effects
                                 reset-card-signals
                                 (ui/dispatch :lemma/set-known-lemma
                                              {:slug slug :known true :source :study :direction direction})))]
        [:section#study-card.study-card
         (cond-> {:tabindex "-1"
                  :data-study-card-active "true"
                  :data-lemma-slug slug
                  :data-study-card-key card-key
                  :data-study-direction (name direction)
                  :data-study-autoplay-on (if production? "reveal" "front")
                  :data-study-state (name state)
                  :data-review-ahead (str (boolean review-ahead?))}
           (and preview? (not preview-synced?))
           (assoc :data-preview-pending "true")

           (and (:has-pronunciation-clip profile) (seq (:pronunciation-clip-url profile)))
           (assoc :data-lemma-autoplay-src (:pronunciation-clip-url profile)))
         [:div.study-card-header-row
          [:div.study-card-meta
           (glossary-term "frequency-rank" (str "Rank #" (:rank profile)) {:id "study-card-rank" :class "lemma-rank"})
           (glossary-pill "study-card" (get study-direction-labels direction (name direction)) {:id "study-card-direction"})
           (glossary-pill (get logic/study-state->glossary-slug state)
                          (get study-state-labels state (name state))
                          {:id "study-card-state" :class "lemma-pill-muted"})
           (when review-ahead?
             (glossary-pill "review-ahead" "Review ahead"
                            {:id "study-card-review-ahead-badge" :class "study-review-ahead-pill"}))
           (when production?
             (list
              (for [pos (:pos-list production-prompt)]
                (pos-pill pos {:class "study-prompt-pos" :data-prompt-pos (name pos)}))
              (when-let [aspect (:verb-aspect production-prompt)]
                (glossary-pill (get logic/aspect->glossary-slug aspect)
                               (get short-aspect-labels aspect (name aspect))
                               {:id "study-card-aspect" :class "study-aspect-pill"}))))]
          (when production?
            [:div.lemma-audio-controls
             (autoplay-toggle)])]
         [:p#study-card-focus-prompt.study-focus-prompt
          {:data-core-sense-count (str core-sense-count)}
          (glossary-prose focus-prompt)]
         (if production?
           (production-prompt-body production-prompt)
           (list
            [:div.lemma-headword-row
             [:h2#study-card-headword.study-card-headword (:lemma profile)]
             [:div.lemma-audio-controls
              (play-clip-button profile)
              (autoplay-toggle)]]
            (lemma-morphology-strip profile {:surface-role :study-front})
            (recognition-prompt-body resolved-recognition)))
         [:div.study-card-front-actions {:bind/show (ui/js "!" revealed)}
          [:button#reveal-answer-btn.lemma-btn.lemma-btn-primary
           {:type "button"
            :on/click {:effect (ui/set-signal revealed true)}}
           "Reveal answer"]
          [:button#mark-known-btn.lemma-btn
           {:type "button"
            :data-completion-action "known"
            :on/click {:effect mark-known-effect}}
           "Already know"]]
         [:div#study-card-back.study-card-back {:bind/show revealed}
          (when production?
            [:div#study-card-answer.study-answer-reveal
             [:div.lemma-headword-row
              [:h2#study-card-headword.study-card-headword (:lemma profile)]
              [:div.lemma-audio-controls
               (play-clip-button profile)]]
             (lemma-morphology-strip profile {:surface-role :study-back})])
          [:div.study-back-block
           [:h3.study-back-heading "Everyday " (glossary-term "core-sense" "core senses")]
           (sense-groups-content sense-groups)]
          (when has-extra-details?
            [:div#study-card-extra-details-section.study-extra-details-section
             [:sb-details#study-card-extra-details.study-extra-details
              (cond-> {:name "study-extra-details"
                       :summary (if expand-extra-details?
                                  "Hide extra details"
                                  "Show more about this lemma")
                       :data-study-extra-details "true"
                       :data-summary-closed "Show more about this lemma"
                       :data-summary-open "Hide extra details"}
                expand-extra-details? (assoc :open true))
              [:div.study-extra-details-body
               (when (seq g-rows)
                 [:div#study-card-grammar.study-back-block
                  [:h3.study-back-heading "Key grammar cues"]
                  [:dl.lemma-dl
                   (mapcat (fn [[label value]] [[:dt label] [:dd value]]) g-rows)]])
               (when (seq (:pitfall profile))
                 [:aside#study-card-pitfall.lemma-pitfall
                  [:h2 "Watch out (English-speaker note)"]
                  [:p (glossary-prose (:pitfall profile))]])
               (when (seq connections)
                 [:div#study-card-connections.study-back-block
                  [:h3.study-back-heading "Related " (glossary-term "lemma" "lemmas")]
                  [:div.study-lookup-row
                   (for [conn connections]
                     (study-connection-chip conn slug))]])]]])
          (if preview?
            (preview-personal-note-section)
            (personal-note-section slug personal-note editing-note note-draft))
          [:div.study-lookup-strip
           [:div.study-lookup-row
            [:a#study-open-profile-link.lemma-btn.lemma-btn-sm
             {:href (profile-href slug "/study")}
             "Full Lemma Profile →"]]]
          [:div.study-rating-panel
           [:div.study-rating-grid
            (for [[rating label key-hint btn-class] study-rating-specs
                  :let [preview (get preview-intervals rating)
                        interval-label (:label preview)
                        rate-effect (if preview?
                                      (ui/effects
                                       (ui/action (str "window.__lemmaStudyPreview?.recordReview("
                                                       (js-string-literal slug) ", "
                                                       (js-string-literal (name direction)) ", "
                                                       (js-string-literal (name rating)) ")"))
                                       reset-card-signals
                                       (preview-refresh-effect))
                                      (ui/effects
                                       reset-card-signals
                                       (ui/dispatch :lemma/review-study-card
                                                    {:slug slug
                                                     :rating rating
                                                     :direction direction})))]]
              [:button
               {:id (str "rate-" (name rating))
                :class btn-class
                :type "button"
                :data-completion-action (name rating)
                :on/click {:effect rate-effect}}
               [:span label]
               (when interval-label
                 [:span.study-rating-interval interval-label])
               [:span.study-rating-key (str "Key " key-hint)]])]
           [:div.study-back-footer
            [:button#mark-known-back-btn.lemma-btn.lemma-btn-sm
             {:type "button"
              :data-completion-action "known"
              :on/click {:effect mark-known-effect}}
             "Already know (exclude from queue)"]
            [:span.study-shortcut-hint "Shortcuts: Space reveal · 1–4 rate · R replay audio"]]]]])
      (let [active-lemmas (or (:total-active-lemmas counts) 0)
            can-extra-new? (boolean (:can-study-extra-new? pacing))
            extra-batch (or (:extra-new-batch-size pacing) logic/extra-new-cards-batch-size)
            ahead-available (long (or (:review-ahead-available pacing) 0))
            ahead-batch (or (:review-ahead-batch-size pacing) logic/review-ahead-batch-size)
            ahead-hours (or (:review-ahead-window-hours pacing) logic/review-ahead-window-hours)
            eff-limit (long (or (:effective-daily-new-limit pacing) 0))
            intro-today (long (or (:new-introduced-today pacing) 0))]
        [:section#study-empty.lemma-empty {:tabindex "-1"
                                           :data-study-card-active "true"
                                           :data-caught-up (str (pos? active-lemmas))}
         [:h2 (if (pos? active-lemmas)
                "All caught up for today"
                "No active lemmas in the catalogue yet")]
         [:p (logic/caught-up-summary-text
              {:active-lemmas active-lemmas
               :effective-daily-new-limit eff-limit
               :new-introduced-today intro-today
               :can-study-extra-new? can-extra-new?
               :buried-count (or (:buried counts) 0)})]
         (when next-due-ms
           [:p#next-due-info (str "Next scheduled review or daily reset at " (format-instant next-due-ms))])
         (when (pos? active-lemmas)
           (caught-up-pacing-guidance preview? false))
         (when (pos? active-lemmas)
           [:div#study-ahead-actions.study-ahead-actions
            (when preview?
              [:a#study-caught-up-sign-in-link.lemma-btn.lemma-btn-primary
               {:href (sign-in-href "/study")}
               "Sign in to save progress"])
            (when can-extra-new?
              [:button#study-extra-new-btn
               {:class (if preview? "lemma-btn" "lemma-btn lemma-btn-primary")
                :type "button"
                :data-study-unlock-action "true"
                :on/click {:effect (if preview?
                                     (ui/effects
                                      (ui/action (str "window.__lemmaStudyPreview?.addExtraNew(" extra-batch ")"))
                                      reset-card-signals
                                      (preview-refresh-effect))
                                     (ui/effects
                                      reset-card-signals
                                      (ui/dispatch :lemma/request-extra-new-cards
                                                   {:batch-size extra-batch})))}}
               (str "Study extra new cards (+" extra-batch ")")])
            (when (and (not preview?) (pos? ahead-available))
              [:button#review-ahead-btn.lemma-btn
               {:type "button"
                :data-study-unlock-action "true"
                :on/click {:effect (ui/effects
                                    reset-card-signals
                                    (ui/dispatch :lemma/request-review-ahead
                                                 {:window-hours ahead-hours
                                                  :batch-size ahead-batch}))}}
               (str "Review ahead ("
                    (min ahead-batch ahead-available)
                    " due in next " ahead-hours "h)")])
            (when (pos? (or (:known counts) 0))
              [:button.lemma-btn
               {:type "button"
                :on/click {:effect (ui/action "document.getElementById('known-lemmas-modal').show()")}}
               (str "Inspect known lemmas (" (:known counts) ")")])])]))))

(defn- format-milestone-eta [{:keys [status eta-days eta-date]}]
  (case status
    :complete "Complete"
    :paused "Paused"
    (str "~" eta-days (if (= 1 eta-days) " day" " days") " (" eta-date ")")))

(defn- study-progress-and-forecast-panel [{:keys [breakdown forecast]}]
  (when (and breakdown (pos? (or (:total breakdown) 0)))
    (let [total (double (:total breakdown))
          pct (fn [n] (format "%.2f%%" (* 100.0 (/ (double (or n 0)) total))))]
      [:section#study-progress-forecast.study-progress-panel {:aria-label "Study progress and completion forecast"}
       [:div.study-progress-header
        [:h2 "Progress & " (glossary-term "rolling-pace-forecast" "completion forecast")]]
       [:div#study-progress-breakdown.study-breakdown-grid
        (glossary-pill "card-states" (str "New: " (:new breakdown))
                       {:class "lemma-pill-status-new" :data-breakdown-bucket "new"})
        (glossary-pill "card-states" (str "Learning: " (:learning breakdown))
                       {:class "lemma-pill-status-learning" :data-breakdown-bucket "learning"})
        (glossary-pill "card-states" (str "Review: " (:review breakdown))
                       {:class "lemma-pill-status-review" :data-breakdown-bucket "review"})
        (glossary-pill "known-lemma" (str "Already known: " (:known breakdown))
                       {:class "lemma-pill-status-known" :data-breakdown-bucket "known"})]
       [:div.study-breakdown-bar {:aria-hidden "true"}
        (when (pos? (:review breakdown))
          [:div.study-bar-review {:style (str "width: " (pct (:review breakdown)))}])
        (when (pos? (:learning breakdown))
          [:div.study-bar-learning {:style (str "width: " (pct (:learning breakdown)))}])
        (when (pos? (:known breakdown))
          [:div.study-bar-known {:style (str "width: " (pct (:known breakdown)))}])
        (when (pos? (:new breakdown))
          [:div.study-bar-new {:style (str "width: " (pct (:new breakdown)))}])]
       (when forecast
         (let [show-coverage? (boolean (some #(some? (:cumulative-coverage %)) (:milestones forecast)))]
           [:div#study-forecast
            [:p#study-forecast-pace.study-forecast-pace
             {:data-pace-source (name (:pace-source forecast))}
             (str "Pace: " (:pace-label forecast))]
            [:p.study-forecast-note
             (glossary-prose "Retired lemmas and Known Lemmas are excluded from milestone counts.")]
            [:table#study-forecast-milestones.study-milestone-table
             [:thead
              [:tr
               [:th "Milestone"]
               (when show-coverage?
                 [:th (glossary-term "corpus-coverage" "Coverage")])
               [:th "New cards remaining"]
               [:th "Estimated completion"]]]
             [:tbody
              (for [{:keys [id label remaining-new-cards total-cards status cumulative-coverage] :as m} (:milestones forecast)]
                [:tr {:data-milestone-id (name id)
                      :data-milestone-status (name status)}
                 [:td [:strong label]]
                 (when show-coverage?
                   [:td {:data-milestone-coverage (or (some-> cumulative-coverage str) "")}
                    (or (logic/format-cumulative-coverage cumulative-coverage) "—")])
                 [:td (if (zero? remaining-new-cards)
                        (str "0 / " total-cards)
                        (str remaining-new-cards " / " total-cards))]
                 [:td (format-milestone-eta m)]])]]]))])))

(defn- known-lemmas-dialog [known-lemmas preview?]
  [:sb-modal#known-lemmas-modal.study-modal
   {:heading "Known lemmas"
    :close-label "Close known lemmas"}
   [:div#known-lemmas-list-panel
    (if (empty? known-lemmas)
      [:p.lemma-cue
       (glossary-prose "You have not marked any lemmas as already known yet. Use \"Already know\" on a Study Card to exclude a word from your queue without losing any prior review history.")]
      [:div
       [:p.lemma-cue
        (glossary-prose "Excluded from your Study Queue. Restoring a lemma returns it to the queue with its prior FSRS-6 history intact.")]
       [:ul.known-lemma-list
        (for [{:keys [slug lemma rank summary state reps]} known-lemmas]
          [:li.known-lemma-item {:data-known-lemma-slug slug}
           [:div
            [:div.known-lemma-meta
             (glossary-term "frequency-rank" (str "#" rank) {:class "lemma-rank"})
             [:a.lemma-connection-link {:href (profile-href slug "/study")} lemma]
             [:span.lemma-pill.lemma-pill-muted
              (if (pos? reps)
                (str (get study-state-labels state (name state)) " · " reps
                     (if (= 1 reps) " rep" " reps"))
                "Not yet reviewed")]]
            [:p.lemma-cue summary]]
           [:div.known-lemma-actions
            [:button.lemma-btn.lemma-btn-sm
             {:type "button"
              :data-restore-known-lemma slug
              :on/click {:effect (if preview?
                                   (ui/effects
                                    (ui/action (str "window.__lemmaStudyPreview?.setKnown("
                                                    (js-string-literal slug) ", false)"))
                                    (preview-refresh-effect))
                                   (ui/dispatch :lemma/set-known-lemma
                                                {:slug slug :known false :source :known-lemmas-modal}))}}
             "Restore"]]])]])]
   [:button.lemma-btn {:type "button" :slot "footer" :data-sb-close "close"} "Close"]])

(defn- preview-settings-dialog []
  [:sb-modal#preview-settings-modal.study-modal
   {:heading "Learner settings"
    :close-label "Close learner settings"}
   [:div#preview-settings-prompt
    [:p.lemma-summary
     (glossary-prose "Learner settings are saved per account and require signing in.")]
    [:p.lemma-cue
     (glossary-prose "Sign in to customize your daily new-card limit, local day timezone, recall direction, and advanced FSRS-6 scheduler parameters (desired retention, maximum review interval, and custom 21-weight vectors). You can switch recall direction right here in preview using the direction selector in the Study toolbar.")]
    [:div.study-card-front-actions
     [:a#preview-settings-sign-in-link.lemma-btn.lemma-btn-primary
      {:href (sign-in-href "/study")}
      "Sign in to customize learner settings"]]]
   [:button.lemma-btn {:type "button" :slot "footer" :data-sb-close "close"} "Close"]])

(defn- study-settings-dialog [{:keys [settings custom-weights? advanced-customized?]}
                              {:keys [revealed editing-note note-draft server-error]}]
  (let [current-direction (or (:recall-direction settings) logic/default-recall-direction)
        current-timezone (or (:timezone settings) logic/default-timezone)
        current-daily-limit (if (some? (:daily-new-limit settings))
                              (:daily-new-limit settings)
                              logic/default-daily-new-limit)
        current-retention (str (:request-retention settings))
        current-max-interval (str (:maximum-interval settings))
        current-weights (if custom-weights?
                          (str/join ", " (map str (:weights settings)))
                          "")
        advanced-custom? (boolean (if (some? advanced-customized?)
                                    advanced-customized?
                                    (logic/advanced-fsrs-customized? settings)))
        validate-weights-js
        (str "(() => { const v = el.value.trim(); if (!v) { el.setCustomValidity(''); return; } "
             "const parts = v.split(/[\\s,]+/).map(Number); "
             "el.setCustomValidity(parts.length === 21 && parts.every(Number.isFinite) ? '' : "
             "'Enter exactly 21 numbers separated by commas or spaces, or leave blank for official FSRS-6 defaults.'); })()")]
    (ui/with-signals [retention {:init current-retention}
                      max-interval {:init current-max-interval}
                      daily-new-limit {:init (str current-daily-limit)}
                      recall-direction {:init (name current-direction)}
                      timezone-text {:init current-timezone}
                      weights-text {:init current-weights}]
      [:sb-modal#fsrs-settings-modal.study-modal
       {:heading "Learner settings"
        :close-label "Close learner settings"}
       [:form#fsrs-settings-form.study-modal-form
        {:novalidate true
         :data-current-daily-new-limit (str current-daily-limit)
         :data-current-timezone current-timezone
         :data-current-recall-direction (name current-direction)
         :data-current-retention current-retention
         :data-current-max-interval current-max-interval
         :data-current-weights current-weights
         :on/submit
         {:effect (ui/effects
                   (ui/set-signal server-error "")
                   (ui/set-signal revealed false)
                   (ui/set-signal editing-note false)
                   (ui/set-signal note-draft "")
                   (ui/dispatch :lemma/update-study-settings
                                {:request-retention (ui/num retention)
                                 :maximum-interval (ui/num max-interval)
                                 :daily-new-limit (ui/num daily-new-limit)
                                 :recall-direction recall-direction
                                 :timezone (ui/js "((" timezone-text ").trim() || 'UTC')")
                                 :weights (ui/js "((" weights-text ").trim() === '' ? null : (" weights-text ").trim().split(/[\\s,]+/).map(Number))")}))
          :modifiers {:prevent true}}}
        [:p.study-field-help
         (glossary-prose
          (str "Set your daily pacing, local day timezone, and recall direction for your account. "
               "Current: " current-daily-limit " new/day · "
               current-timezone " · "
               (get recall-direction-mode-labels current-direction (name current-direction)) "."))]
        [:div#settings-general-error.study-settings-error
         {:role "alert" :hidden true :data-ignore-morph "true"}]
        [:div.study-field
         [:div.study-field-label
          (glossary-term "daily-new-limit" "Daily new-card limit")
          " "
          [:label {:for "settings-daily-new-limit"} "(0 for review-only days)"]]
         [:input#settings-daily-new-limit
          {:type "number" :step "1" :min "0" :required true
           :aria-label "Daily new-card limit"
           :bind/value daily-new-limit}]
         [:p.study-field-help
          (glossary-prose "Resets at midnight in your local day timezone. Due reviews are never capped.")]]
        [:div.study-field
         [:div.study-field-label
          (glossary-term "daily-new-limit" "Local day timezone")
          " "
          [:label {:for "settings-timezone"} "(IANA)"]]
         [:div.study-tz-row
          [:input#settings-timezone
           {:type "text"
            :required true
            :aria-label "Local day timezone (IANA)"
            :placeholder "UTC or Europe/Warsaw"
            :bind/value timezone-text}]
          [:button#detect-timezone-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/set-signal
                                timezone-text
                                (ui/js "(Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC')"))}}
           "Use browser timezone"]]
         [:p.study-field-help
          (glossary-prose "Determines local calendar day boundaries for your Study Stream, daily new-card resets, and same-day sibling burying.")]]
        [:div.study-field
         [:div.study-field-label
          (glossary-term "study-card" "Recall direction")
          [:label.sr-only {:for "settings-recall-direction"} "Recall direction"]]
         [:select#settings-recall-direction
          {:aria-label "Recall direction"
           :bind/value recall-direction}
          [:option {:value "pl-to-en" :selected (= :pl-to-en current-direction)} "Polish → English (Recognition)"]
          [:option {:value "en-to-pl" :selected (= :en-to-pl current-direction)} "English → Polish (Production)"]
          [:option {:value "both" :selected (= :both current-direction)} "Both directions (PL → EN & EN → PL)"]]
         [:p.study-field-help
          (glossary-prose "Switching directions never deletes FSRS-6 review history. In Both mode, reviewing one direction buries its sibling until the next local calendar day.")]]
        [:sb-details#settings-advanced-details.study-settings-advanced
         {:name "learner-settings-advanced"
          :summary "Advanced"
          :data-advanced-customized (str advanced-custom?)}
         [:span.settings-advanced-summary {:slot "summary"}
          "Advanced"
          (when advanced-custom?
            [:span#settings-advanced-customized-badge.lemma-pill.lemma-pill-muted
             {:data-advanced-customized-badge "true"}
             "Customized"])]
         [:div.study-advanced-body
          [:p#settings-advanced-warning.study-advanced-warning
           (glossary-prose
            "Only change these settings if you understand how they affect the FSRS-6 scheduling algorithm. The official defaults work well for almost every learner.")]
          [:div#settings-advanced-error.study-settings-error
           {:role "alert" :hidden true :data-ignore-morph "true"}]
          [:div.study-preset-row
           [:button.lemma-btn.lemma-btn-sm
            {:type "button"
             :on/click {:effect (ui/set-signal retention "0.85")}}
            "Relaxed (85%)"]
           [:button.lemma-btn.lemma-btn-sm
            {:type "button"
             :on/click {:effect (ui/set-signal retention "0.9")}}
            "Balanced (90%)"]
           [:button.lemma-btn.lemma-btn-sm
            {:type "button"
             :on/click {:effect (ui/set-signal retention "0.95")}}
            "High (95%)"]]
          [:div.study-field
           [:div.study-field-label
            (glossary-term "desired-retention" "Desired retention")
            " "
            [:label {:for "settings-retention"} "(0.70–0.99)"]]
           [:input#settings-retention
            {:type "number" :step "0.01" :min "0.70" :max "0.99" :required true
             :aria-label "Desired retention"
             :bind/value retention}]]
          [:div.study-field
           [:div.study-field-label
            (glossary-term "maximum-interval" "Maximum interval")
            " "
            [:label {:for "settings-max-interval"} "(days)"]]
           [:input#settings-max-interval
            {:type "number" :step "1" :min "1" :required true
             :aria-label "Maximum interval (days)"
             :bind/value max-interval}]]
          [:div.study-field
           [:div.study-field-label
            (glossary-term "fsrs-6" "Custom FSRS-6 weights")
            " "
            [:label {:for "settings-weights"} "(optional, 21 comma-separated numbers)"]]
           [:textarea#settings-weights
            {:rows 3
             :aria-label "Custom FSRS-6 weights"
             :placeholder "Leave blank to use official FSRS-6 defaults"
             :bind/value weights-text
             :on/input {:effect (ui/action validate-weights-js)}}]
           [:p.study-field-help
            (glossary-prose "Leave blank or reset below to use the official FSRS-6 default weights.")]]]]
        [:div.study-toolbar
         [:button#save-settings-btn.lemma-btn.lemma-btn-primary {:type "submit"} "Save settings"]
         [:button#reset-weights-btn.lemma-btn.lemma-btn-sm
          {:type "button"
           :on/click {:effect (ui/effects
                               (ui/set-signal retention (str (:request-retention logic/default-study-settings)))
                               (ui/set-signal max-interval (str (:maximum-interval logic/default-study-settings)))
                               (ui/set-signal daily-new-limit (str logic/default-daily-new-limit))
                               (ui/set-signal recall-direction (name logic/default-recall-direction))
                               (ui/set-signal timezone-text logic/default-timezone)
                               (ui/set-signal weights-text "")
                               (ui/action "document.getElementById('settings-weights')?.setCustomValidity('')"))}}
          "Reset to official defaults"]
         [:button.lemma-btn {:type "button" :data-sb-close "cancel"} "Cancel"]]
        [:p.study-field-help
         [:a#settings-account-link.lemma-connection-link {:href "/auth/account"}
          "Manage account or delete account"]]]])))

(defn- study-history-note-bridge []
  [:button#study-history-note-dispatch-btn
   {:type "button"
    :hidden true
    :aria-hidden "true"
    :on/click {:effect (ui/dispatch :lemma/set-personal-note
                                    {:slug (ui/js "window.__lemmaStudyStream?.pendingNoteSlug || ''")
                                     :note (ui/js "window.__lemmaStudyStream?.pendingNoteText || ''")})}}
   "Save history personal note"])

(defn- study-extra-details-bridge []
  [:button#study-extra-details-dispatch-btn
   {:type "button"
    :hidden true
    :aria-hidden "true"
    :on/click {:effect (ui/dispatch :lemma/set-card-back-details-preference
                                    {:expand-card-back-details (ui/js "Boolean(window.__lemmaStudyStream?.pendingExpandCardBackDetails)")})}}
   "Save card-back details preference"])

(defn- study-stream-region [{:keys [study-stream settings preview?] :as data} card-signals]
  (let [expand-extra-details? (boolean (:expand-card-back-details settings))
        has-history? (boolean (seq study-stream))]
    [:section#study-stream.study-stream {:aria-label "Study Stream"}
     [:ol#study-stream-history.study-stream-history
      (cond-> {:aria-label "Today's Study Stream history"}
        (not has-history?) (assoc :hidden true))
      (for [item study-stream]
        (case (:kind item)
          :completed-card
          (completed-stream-card-item item expand-extra-details? preview?)

          :caught-up-milestone
          (caught-up-milestone-item item preview?)

          :section-header
          (stream-section-header-item item)

          nil))]
     [:div#study-stream-active.study-stream-active
      (study-card-panel data card-signals)]
     [:div#study-stream-announcer.sr-only
      {:role "status"
       :aria-live "polite"
       :aria-atomic "true"
       :data-ignore-morph "true"}]]))

(defn- study-jump-popover []
  [:div#study-jump-popover.study-jump-popover
   {:hidden true
    :data-ignore-morph "true"
    :role "region"
    :aria-label "Jump to active study position"}
   [:button#study-jump-current-btn.study-jump-btn
    {:type "button"}
    [:span#study-jump-label "Jump to current card"]
    [:span {:aria-hidden "true"} "↓"]]])

(defn- study-preview-page
  [{:keys [counts pacing settings known-lemmas recall-direction preview-synced? study-stream] :as data}]
  (let [active-mode (or recall-direction (:recall-direction settings) logic/default-recall-direction)
        intro-today (long (or (:new-introduced-today pacing) 0))
        eff-limit (long (or (:effective-daily-new-limit pacing) (:daily-new-limit settings) logic/default-daily-new-limit))
        extra-allowance (long (or (:extra-new-allowance pacing) 0))
        has-history? (boolean (seq study-stream))]
    (ui/with-signals [revealed {:init false}]
      [:main#app.lemma-shell
       {:data-study-mode "preview"
        :data-preview-synced (str (boolean preview-synced?))
        :data-expand-card-back-details (str (boolean (:expand-card-back-details settings)))
        :data-stream-has-history (str has-history?)}
       [:style page-css]
       (audio-loader)
       (study-shortcuts-loader)
       (study-preview-loader)
       (study-stream-loader)
       (inflection-guide-loader)
       (glossary-loader)
       (glossary-data-node)
       [:div#study-sticky-chrome.study-sticky-chrome
        (top-nav-bar {:active :study :auth-claims nil :return-to "/study"})
        [:div.study-sticky-controls
         [:span#study-direction-badge.lemma-pill
          "Mode: "
          (glossary-term "study-card" (get recall-direction-mode-labels active-mode (name active-mode)))]
         [:div.study-toolbar
          [:label.study-preview-dir-picker
           "Direction"
           [:select#preview-recall-direction
            {:aria-label "Preview recall direction"
             :data-active-direction (name active-mode)
             :on/change {:effect (ui/effects
                                  (ui/action "window.__lemmaStudyPreview?.setRecallDirection(el.value)")
                                  (ui/set-signal revealed false)
                                  (preview-refresh-effect))}}
            [:option {:value "pl-to-en" :selected (= :pl-to-en active-mode)} "PL → EN"]
            [:option {:value "en-to-pl" :selected (= :en-to-pl active-mode)} "EN → PL"]
            [:option {:value "both" :selected (= :both active-mode)} "Both (PL ↔ EN)"]]]
          [:button#open-known-lemmas-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/action "document.getElementById('known-lemmas-modal').show()")}}
           (str "Known lemmas (" (:known counts) ")")]
          [:button#open-settings-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/action "document.getElementById('preview-settings-modal').show()")}}
           "Learner settings"]]]
        [:aside#study-preview-notice.study-preview-notice
         {:role "status" :aria-label "Signed-out preview notice"}
         [:p.study-preview-notice-copy
          [:strong "You're not signed in — preview mode is stored only in this browser. "]
          "Sign in to save your progress or pick up where you left off. Any preview progress merges safely without overwriting existing saved progress."]
         [:a#study-sign-in-link.lemma-btn.lemma-btn-primary.lemma-btn-sm
          {:href (sign-in-href "/study")}
          "Sign in"]]]
       [:button#preview-sync-btn
        {:type "button"
         :hidden true
         :aria-hidden "true"
         :on/click {:effect (preview-refresh-effect)}}
        "Sync preview"]
       [:section.study-overview {:aria-label "Study session overview"}
        [:header.study-header
         [:div
          [:h1 "Polish Lemma Study"]
          [:p#study-mode-subtitle.lemma-subtitle
           (glossary-prose (get recall-direction-subtitles active-mode (:pl-to-en recall-direction-subtitles)))]]]
        [:section#queue-counts.study-stats {:aria-label "Study queue summary"}
         [:div#count-due-learning.study-stat (glossary-term "card-states" "Due learning") ": " (:due-learning counts)]
         [:div#count-due-review.study-stat (glossary-term "card-states" "Due review") ": " (:due-review counts)]
         [:div#count-new-today.study-stat
          (glossary-term "daily-new-limit" "Today's new")
          (str ": " intro-today " / " eff-limit
               (when (pos? extra-allowance) (str " (+" extra-allowance " extra)")))]
         [:div#count-new.study-stat (glossary-term "card-states" "New") ": " (:new counts)]
         (when (or (= :both active-mode) (pos? (or (:buried counts) 0)))
           [:div#count-buried.study-stat (glossary-term "sibling-burying" "Buried today") ": " (or (:buried counts) 0)])
         [:div#count-known.study-stat (glossary-term "known-lemma" "Known") ": " (:known counts)]
         [:div#count-total.study-stat (glossary-term "lemma" "Catalogue") ": " (:total-active-lemmas counts)]]
        (study-progress-and-forecast-panel data)]
       (study-stream-region (assoc data :preview? true) {:revealed revealed})
       (study-jump-popover)
       (known-lemmas-dialog known-lemmas true)
       (preview-settings-dialog)
       (inflection-guide-modal)
       (learner-glossary-modal)
       (page-footer)])))

(defn study-page
  "Render the live Datastar Polish Lemma Study page for signed-in learners or interactive local preview when signed out."
  [{:keys [authenticated? email counts pacing settings known-lemmas recall-direction study-stream] :as data}]
  (if-not authenticated?
    (study-preview-page data)
    (let [active-mode (or recall-direction (:recall-direction settings) logic/default-recall-direction)
          intro-today (long (or (:new-introduced-today pacing) 0))
          eff-limit (long (or (:effective-daily-new-limit pacing) (:daily-new-limit settings) logic/default-daily-new-limit))
          extra-allowance (long (or (:extra-new-allowance pacing) 0))
          has-history? (boolean (seq study-stream))]
      (ui/with-signals [revealed {:init false}
                        editing-note {:init false}
                        note-draft {:init ""}
                        migration-summary {:name "migrationSummary" :init "" :stable? true}
                        migration-done {:name "migrationDone" :init false :stable? true}
                        migration-dismissed {:name "migrationDismissed" :init false :stable? true}
                        server-error {:name "error" :init "" :stable? true}
                        settings-save-seq {:name "settingsSaveSeq" :init "" :stable? true}]
        (let [card-signals {:revealed revealed
                            :editing-note editing-note
                            :note-draft note-draft
                            :server-error server-error}]
          [:main#app.lemma-shell {:data-study-mode "authenticated"
                                  :data-expand-card-back-details (str (boolean (:expand-card-back-details settings)))
                                  :data-stream-has-history (str has-history?)}
           [:style page-css]
           (audio-loader)
           (study-shortcuts-loader)
           (study-preview-loader)
           (study-stream-loader)
           (inflection-guide-loader)
           (glossary-loader)
           (glossary-data-node)
           [:div#study-sticky-chrome.study-sticky-chrome
            (top-nav-bar {:active :study :auth-claims {:email email}})
            [:div.study-sticky-controls
             [:span#study-direction-badge.lemma-pill
              "Mode: "
              (glossary-term "study-card" (get recall-direction-mode-labels active-mode (name active-mode)))]
             [:div.study-toolbar
              [:button#open-known-lemmas-btn.lemma-btn.lemma-btn-sm
               {:type "button"
                :on/click {:effect (ui/action "document.getElementById('known-lemmas-modal').show()")}}
               (str "Known lemmas (" (:known counts) ")")]
              [:button#open-settings-btn.lemma-btn.lemma-btn-sm
               {:type "button"
                :data-open-learner-settings "true"
                :on/click {:effect (ui/action "(window.__lemmaStudyStream ? window.__lemmaStudyStream.openLearnerSettings() : document.getElementById('fsrs-settings-modal')?.show())")}}
               "Learner settings"]]]]
           [:aside#study-migration-summary.study-migration-banner
            {:role "status"
             :aria-label "Preview migration summary"
             :bind/show (ui/js migration-summary " && !" migration-dismissed)}
            [:p#study-migration-summary-text {:bind/text migration-summary}]
            [:button#dismiss-migration-summary-btn.lemma-btn.lemma-btn-sm
             {:type "button"
              :on/click {:effect (ui/set-signal migration-dismissed true)}}
             "Dismiss"]]
           [:span#study-migration-done-flag
            {:hidden true
             :aria-hidden "true"
             :bind/text migration-done}]
           [:span#study-settings-save-seq
            {:hidden true
             :aria-hidden "true"
             :bind/text settings-save-seq}]
           [:span#study-settings-server-error
            {:hidden true
             :aria-hidden "true"
             :bind/text server-error}]
           [:button#preview-migrate-btn
            {:type "button"
             :hidden true
             :aria-hidden "true"
             :on/click {:effect (ui/dispatch :lemma/migrate-study-preview
                                             {:reviews (ui/js "window.__lemmaStudyPreview?.getReviews() || []")
                                              :known-slugs (ui/js "window.__lemmaStudyPreview?.getKnownSlugs() || []")
                                              :known-events (ui/js "window.__lemmaStudyPreview?.getKnownEvents?.() || []")
                                              :recall-direction (ui/js "window.__lemmaStudyPreview?.getRecallDirection() || 'pl-to-en'")
                                              :recall-direction-chosen (ui/js "Boolean(window.__lemmaStudyPreview?.isRecallDirectionChosen?.())")
                                              :expand-card-back-details (ui/js "Boolean(window.__lemmaStudyPreview?.getExpandCardBackDetails?.())")
                                              :expand-card-back-details-chosen (ui/js "Boolean(window.__lemmaStudyPreview?.isExpandCardBackDetailsChosen?.())")
                                              :timezone (ui/js "window.__lemmaStudyPreview?.getTimezone() || 'UTC'")})}}
            "Migrate preview"]
           (study-history-note-bridge)
           (study-extra-details-bridge)
           [:section.study-overview {:aria-label "Study session overview"}
            [:header.study-header
             [:div
              [:h1 "Polish Lemma Study"]
              [:p#study-mode-subtitle.lemma-subtitle
               (glossary-prose (get recall-direction-subtitles active-mode (:pl-to-en recall-direction-subtitles)))]]]
            [:section#queue-counts.study-stats {:aria-label "Study queue summary"}
             [:div#count-due-learning.study-stat (glossary-term "card-states" "Due learning") ": " (:due-learning counts)]
             [:div#count-due-review.study-stat (glossary-term "card-states" "Due review") ": " (:due-review counts)]
             [:div#count-new-today.study-stat
              (glossary-term "daily-new-limit" "Today's new")
              (str ": " intro-today " / " eff-limit
                   (when (pos? extra-allowance) (str " (+" extra-allowance " extra)")))]
             [:div#count-new.study-stat (glossary-term "card-states" "New") ": " (:new counts)]
             (when (or (= :both active-mode) (pos? (or (:buried counts) 0)))
               [:div#count-buried.study-stat (glossary-term "sibling-burying" "Buried today") ": " (or (:buried counts) 0)])
             [:div#count-known.study-stat (glossary-term "known-lemma" "Known") ": " (:known counts)]
             [:div#count-total.study-stat (glossary-term "lemma" "Catalogue") ": " (:total-active-lemmas counts)]]
            (study-progress-and-forecast-panel data)]
           (study-stream-region data card-signals)
           (study-jump-popover)
           (known-lemmas-dialog known-lemmas false)
           (study-settings-dialog data card-signals)
           (inflection-guide-modal)
           (learner-glossary-modal)
           (page-footer)])))))

;; --- Public Landing Page ---

(defn- fmt-coord [v]
  (String/format Locale/ROOT "%.1f" (object-array [(double v)])))

(defn- fmt-rank [n]
  (String/format Locale/ROOT "%,d" (object-array [(long n)])))

(defn- kwjp100-point-coords
  [{:keys [rank coverage]} max-rank]
  (let [left 54.0
        right 656.0
        top 24.0
        bottom 266.0
        plot-w (- right left)
        plot-h (- bottom top)
        denom (max 1.0 (double (dec max-rank)))
        x-ratio (if (<= max-rank 1) 0.0 (/ (double (dec rank)) denom))
        x (+ left (* x-ratio plot-w))
        y (- bottom (* (/ (max 0.0 (min 100.0 (double coverage))) 100.0) plot-h))]
    [x y]))

(defn- kwjp100-coverage-chart [{:keys [max-rank curve-points milestones chart-json]}]
  (let [effective-max (max 1 (or max-rank 1000))
        coords (mapv #(kwjp100-point-coords % effective-max) curve-points)
        line-path (when (seq coords)
                    (str "M "
                         (str/join " L "
                                   (map (fn [[x y]] (str (fmt-coord x) " " (fmt-coord y)))
                                        coords))))
        area-path (when (seq coords)
                    (let [[x0 _] (first coords)
                          [xn _] (peek coords)]
                      (str line-path
                           " L " (fmt-coord xn) " 266.0"
                           " L " (fmt-coord x0) " 266.0 Z")))
        y-ticks [0 20 40 60 80 100]
        x-ticks (filterv #(<= % effective-max) [1 100 250 500 750 1000])
        default-milestone (or (first milestones) (last curve-points))
        default-rank (or (:actual-rank default-milestone) (:rank default-milestone) 1)
        default-cov (or (:formatted default-milestone)
                        (logic/format-cumulative-coverage (:coverage default-milestone))
                        "—")
        default-lemma (:lemma default-milestone)
        [default-x default-y] (if default-milestone
                                (kwjp100-point-coords {:rank default-rank
                                                       :coverage (:coverage default-milestone)}
                                                      effective-max)
                                [54.0 266.0])
        milestone-summary-text
        (str/join ", "
                  (map (fn [{:keys [label formatted]}]
                         (str label " lemmas cover " formatted))
                       milestones))]
    [:div#kwjp100-coverage-chart.landing-chart-card
     {:data-coverage-chart-wrap "true"
      :data-selected-rank (str default-rank)
      :data-max-rank (str effective-max)
      :data-coverage-chart-json chart-json}
     [:div.landing-chart-head
      [:h3.landing-chart-title "Cumulative Polish corpus coverage across ranks 1–" (fmt-rank effective-max)]
      [:p.landing-chart-sub "Share of running everyday Polish words accounted for by the top N lemmas"]]
     [:svg#kwjp100-coverage-svg.landing-chart-svg
      {:viewBox "0 0 680 315"
       :role "img"
       :aria-labelledby "kwjp100-chart-svg-title kwjp100-chart-svg-desc"}
      [:title {:id "kwjp100-chart-svg-title"}
       (str "KWJP100 cumulative Polish corpus coverage curve for ranks 1 to " (fmt-rank effective-max))]
      [:desc {:id "kwjp100-chart-svg-desc"}
       (str "Line graph showing cumulative Polish word-token coverage across frequency ranks 1 through "
            (fmt-rank effective-max)
            " from the fikcja-up-weighted KWJP100 dataset. "
            milestone-summary-text ".")]
      [:defs
       [:linearGradient {:id "kwjp100-area-grad" :x1 "0" :y1 "0" :x2 "0" :y2 "1"}
        [:stop {:offset "0%" :stop-color "#9b2226" :stop-opacity "0.22"}]
        [:stop {:offset "100%" :stop-color "#9b2226" :stop-opacity "0.02"}]]]
      (for [pct y-ticks
            :let [y (- 266.0 (* (/ (double pct) 100.0) 242.0))]]
        [:g
         [:line {:x1 "54" :y1 (fmt-coord y) :x2 "656" :y2 (fmt-coord y)
                 :stroke (if (zero? pct) "#c8c3b6" "#e8e4da")
                 :stroke-width (if (zero? pct) "1.2" "1")}]
         [:text {:x "46" :y (fmt-coord (+ y 4.0))
                 :text-anchor "end"
                 :font-size "11"
                 :fill "#5a606c"}
          (str pct "%")]])
      [:line {:x1 "54" :y1 "24" :x2 "54" :y2 "266" :stroke "#c8c3b6" :stroke-width "1.2"}]
      (for [r x-ticks
            :let [[x _] (kwjp100-point-coords {:rank r :coverage 0} effective-max)]]
        [:g
         [:line {:x1 (fmt-coord x) :y1 "266" :x2 (fmt-coord x) :y2 "271"
                 :stroke "#c8c3b6" :stroke-width "1.2"}]
         [:text {:x (fmt-coord x) :y "286"
                 :text-anchor (cond (= r 1) "start" (= r effective-max) "end" :else "middle")
                 :font-size "11"
                 :fill "#5a606c"}
          (fmt-rank r)]])
      [:text {:x "355" :y "306" :text-anchor "middle" :font-size "11.5" :font-weight "600" :fill "#5a606c"}
       "Polish lemma frequency rank (KWJP100, 1–" (fmt-rank effective-max) ")"]
      (when area-path
        [:path {:id "kwjp100-coverage-area" :d area-path :fill "url(#kwjp100-area-grad)"}])
      (when line-path
        [:path {:id "kwjp100-coverage-curve" :d line-path :fill "none"
                :stroke "#9b2226" :stroke-width "2.75" :stroke-linecap "round" :stroke-linejoin "round"}])
      [:line {:id "kwjp100-hover-line"
              :x1 (fmt-coord default-x) :y1 (fmt-coord default-y)
              :x2 (fmt-coord default-x) :y2 "266.0"
              :stroke "#9b2226" :stroke-width "1.2" :stroke-dasharray "3 3" :opacity "0.7"}]
      (for [{:keys [rank actual-rank label formatted coverage]} milestones
            :let [[mx my] (kwjp100-point-coords {:rank actual-rank :coverage coverage} effective-max)
                  label-y (max 38.0 (- my 32.0))
                  anchor (cond
                           (<= actual-rank 160) "start"
                           (>= actual-rank 820) "end"
                           :else "middle")
                  label-x (cond
                            (<= actual-rank 160) (+ mx 8.0)
                            (>= actual-rank 820) (- mx 8.0)
                            :else mx)]]
        [:g {:data-coverage-milestone-marker (str rank)}
         [:line {:x1 (fmt-coord mx) :y1 (fmt-coord my)
                 :x2 (fmt-coord mx) :y2 (fmt-coord (+ label-y 6.0))
                 :stroke "#9b2226" :stroke-width "1" :opacity "0.45"}]
         [:circle {:cx (fmt-coord mx) :cy (fmt-coord my) :r "4.5"
                   :fill "#ffffff" :stroke "#9b2226" :stroke-width "2.2"}]
         [:text {:x (fmt-coord label-x) :y (fmt-coord (- label-y 1.0))
                 :text-anchor anchor
                 :font-size "11.5" :font-weight "700" :fill "#6e1518"}
          (str label ": " formatted)]])
      [:circle {:id "kwjp100-hover-dot"
                :cx (fmt-coord default-x) :cy (fmt-coord default-y) :r "5.5"
                :fill "#9b2226" :stroke "#ffffff" :stroke-width "2"}]]
     [:div.landing-chart-controls
      [:div.landing-chart-slider-row
       [:label.landing-chart-slider-label {:for "kwjp100-rank-slider"} "Inspect rank:"]
       [:input#kwjp100-rank-slider.landing-chart-slider
        {:type "range"
         :min "1"
         :max (str effective-max)
         :value (str default-rank)
         :aria-label (str "Inspect cumulative Polish corpus coverage by frequency rank from 1 to " (fmt-rank effective-max))}]]
      [:p#kwjp100-chart-readout.landing-chart-readout {:aria-live "polite"}
       (str "Rank #" (fmt-rank default-rank)
            (when default-lemma (str " (" default-lemma ")"))
            ": top " (fmt-rank default-rank)
            (if (= 1 default-rank) " lemma accounts" " lemmas account")
            " for " default-cov " of running everyday Polish words.")]]
     (when (seq milestones)
       [:div#landing-coverage-milestones.landing-milestone-grid {:role "group" :aria-label "Key corpus coverage milestones"}
        (for [{:keys [rank actual-rank label context formatted]} milestones]
          [:button.landing-milestone-card
           {:type "button"
            :data-coverage-milestone-btn (str actual-rank)
            :data-milestone-rank (str rank)
            :data-milestone-coverage formatted
            :aria-pressed (if (= actual-rank default-rank) "true" "false")}
           [:span.landing-milestone-label (str label " lemmas")]
           [:span.landing-milestone-value formatted]
           [:span.landing-milestone-desc context]])])]))

(defn- conceptual-forgetting-curve-diagram []
  [:figure#forgetting-curve-diagram.landing-concept-figure
   {:data-conceptual-diagram "forgetting-curve"}
   [:div.landing-concept-head
    [:span.landing-concept-badge "Conceptual illustration"]
    [:span {:style "font-size: 0.78rem; color: #5a606c;"} "Not measured data"]]
   [:svg#forgetting-curve-svg.landing-concept-svg
    {:viewBox "0 0 540 205"
     :role "img"
     :aria-labelledby "forgetting-curve-title forgetting-curve-desc"}
    [:title {:id "forgetting-curve-title"}
     "Conceptual forgetting curve comparing natural memory decay against spaced repetition reviews"]
    [:desc {:id "forgetting-curve-desc"}
     "A simple conceptual sketch showing that without review, memory fades steeply over time, whereas timely spaced-repetition reviews reset recall and make each subsequent forgetting slope flatter over widening intervals."]
    [:line {:x1 "46" :y1 "24" :x2 "46" :y2 "162" :stroke "#c8c3b6" :stroke-width "1.1"}]
    [:line {:x1 "46" :y1 "162" :x2 "518" :y2 "162" :stroke "#c8c3b6" :stroke-width "1.1"}]
    [:text {:x "40" :y "34" :text-anchor "end" :font-size "10.5" :fill "#5a606c"} "High"]
    [:text {:x "40" :y "160" :text-anchor "end" :font-size "10.5" :fill "#5a606c"} "Low"]
    [:text {:x "14" :y "98" :text-anchor "middle" :font-size "10.5" :font-weight "600" :fill "#5a606c"
            :transform "rotate(-90 14 98)"}
     "Recall"]
    [:line {:x1 "132" :y1 "34" :x2 "132" :y2 "162" :stroke "#d7d2c5" :stroke-width "1" :stroke-dasharray "3 3"}]
    [:line {:x1 "266" :y1 "32" :x2 "266" :y2 "162" :stroke "#d7d2c5" :stroke-width "1" :stroke-dasharray "3 3"}]
    [:line {:x1 "434" :y1 "30" :x2 "434" :y2 "162" :stroke "#d7d2c5" :stroke-width "1" :stroke-dasharray "3 3"}]
    [:text {:x "52" :y "178" :text-anchor "start" :font-size "10.5" :fill "#5a606c"} "Day 1"]
    [:text {:x "132" :y "178" :text-anchor "middle" :font-size "10.5" :fill "#5a606c"} "Review 1"]
    [:text {:x "266" :y "178" :text-anchor "middle" :font-size "10.5" :fill "#5a606c"} "Review 2"]
    [:text {:x "434" :y "178" :text-anchor "middle" :font-size "10.5" :fill "#5a606c"} "Review 3"]
    [:text {:x "518" :y "178" :text-anchor "end" :font-size "10.5" :fill "#5a606c"} "Time →"]
    [:path {:d "M 52 38 C 82 96, 114 126, 162 141 C 236 154, 354 157, 506 159"
            :fill "none" :stroke "#8b919d" :stroke-width "2" :stroke-dasharray "5 4"}]
    [:path {:d "M 52 38 C 76 58, 102 70, 132 78 L 132 38 C 174 53, 218 63, 266 70 L 266 36 C 322 47, 376 55, 434 61 L 434 34 C 464 39, 486 43, 506 47"
            :fill "none" :stroke "#9b2226" :stroke-width "2.2" :stroke-linecap "round" :stroke-linejoin "round" :opacity "0.9"}]
    [:circle {:cx "132" :cy "38" :r "3.2" :fill "#9b2226"}]
    [:circle {:cx "266" :cy "36" :r "3.2" :fill "#9b2226"}]
    [:circle {:cx "434" :cy "34" :r "3.2" :fill "#9b2226"}]
    [:g {:transform "translate(230, 190)"}
     [:line {:x1 "0" :y1 "4" :x2 "18" :y2 "4" :stroke "#9b2226" :stroke-width "2.2"}]
     [:text {:x "24" :y "8" :font-size "10.5" :fill "#1d1f23"} "With spaced repetition"]
     [:line {:x1 "152" :y1 "4" :x2 "170" :y2 "4" :stroke "#8b919d" :stroke-width "2" :stroke-dasharray "5 4"}]
     [:text {:x "176" :y "8" :font-size "10.5" :fill "#5a606c"} "Without review"]]]
   [:figcaption.landing-concept-caption
    "A conceptual sketch of the forgetting curve: memory fades when a word goes unseen, while timely spaced reviews tell your mind to hold onto it for longer stretches."]])

(defn landing-page
  "Render the public landing page at / for signed-out learners."
  [{:keys [coverage auth-claims]}]
  (let [milestones (:milestones coverage)
        top-100 (some #(when (= 100 (:rank %)) (:formatted %)) milestones)
        top-1000 (some #(when (= 1000 (:rank %)) (:formatted %)) milestones)]
    [:main#app.lemma-shell.landing-shell {:data-page "landing"}
     [:style page-css]
     (landing-charts-loader)
     (inflection-guide-loader)
     (glossary-loader)
     (glossary-data-node)
     (top-nav-bar {:active :landing :auth-claims auth-claims})
     [:section#landing-hero.landing-hero {:aria-labelledby "landing-hero-heading"}
      [:p.landing-eyebrow "Lexibench · Polish"]
      [:h1#landing-hero-heading brand-tagline]
      [:p.landing-hero-lead
       "Build a lasting foundation for efficient, rapid Polish learning with a calm daily practice combining the highest-frequency Polish "
       (glossary-term "lemma" "lemmas")
       " with "
       (glossary-term "fsrs-6" "spaced repetition")
       "—so you focus first on the words you will meet everywhere in real Polish."]
      [:div.landing-cta-row
       [:a#landing-hero-start-cta.landing-cta-primary
        {:href (ui/href :lemma/study-page {})}
        "Try Study Preview"]
       [:a#landing-hero-sign-in-cta.landing-cta-secondary
        {:href "/auth/sign-in"}
        "Sign in"]]
      [:p.landing-cta-note
       "Start studying immediately with no account required. If you sign in later, your local preview progress carries over conservatively into your Study Stream."]
      [:div#landing-reference-links.landing-ref-strip {:aria-label "Public Polish learning references"}
       [:span "Explore public references:"]
       [:a.landing-ref-link {:href (ui/href :lemma/catalogue-page {}) :data-landing-ref "reference"}
        "Polish Lemma Reference"]
       [:span {:aria-hidden "true"} "·"]
       [:a.landing-ref-link {:href (ui/href :lemma/inflection-guide-page {}) :data-landing-ref "inflections"}
        "Inflection Guide"]
       [:span {:aria-hidden "true"} "·"]
       [:a.landing-ref-link {:href (ui/href :lemma/glossary-page {}) :data-landing-ref "glossary"}
        "Learner Glossary"]]]

     [:section#landing-coverage-section.landing-section {:aria-labelledby "landing-coverage-heading"}
      [:p.landing-section-kicker "1 · High-frequency vocabulary"]
      [:h2#landing-coverage-heading "Start with the words that matter most"]
      [:p.landing-prose
       "Real Polish is heavily concentrated in a relatively small core of everyday words. Studying in ascending "
       (glossary-term "frequency-rank" "frequency rank")
       " order gives you rapid gains in "
       (glossary-term "corpus-coverage" "corpus coverage")
       "—the share of running Polish words you can recognize when reading and listening."
       (when (and top-100 top-1000)
         (str " In the everyday Polish mix behind this catalogue, just the top 100 lemmas account for "
              top-100
              " of running words, and the top 1,000 reach "
              top-1000
              "."))]
      [:p.landing-prose
       "Each entry groups a word's inflected "
       (glossary-term "surface-form" "surface forms")
       " under one "
       (glossary-term "lemma" "lemma")
       ", with plain-English meanings, example sentences, grammar essentials, and audio—so your daily practice focuses on real usage rather than isolated word lists."]
      (kwjp100-coverage-chart coverage)
      [:p#landing-kwjp100-attribution.landing-attribution
       "Cumulative "
       (glossary-term "corpus-coverage" "corpus coverage")
       " for ranks 1–" (fmt-rank (:max-rank coverage))
       " is computed from the "
       [:em "fikcja"]
       "-up-weighted "
       [:a {:href "https://kwjp.pl" :target "_blank" :rel "noopener noreferrer"} "KWJP100"]
       " balanced Corpus of Contemporary Polish (2011–2020, IPI PAN), licensed under "
       [:a {:href "https://creativecommons.org/licenses/by/4.0/" :target "_blank" :rel "noopener noreferrer"} "CC-BY 4.0"]
       "."]]

     [:section#landing-method-section.landing-section {:aria-labelledby "landing-method-heading"}
      [:p.landing-section-kicker "2 · How memory works"]
      [:h2#landing-method-heading "Daily practice built around how memory works"]
      [:div.landing-method-layout
       [:div
        [:p.landing-prose
         "Consistent daily practice with high-frequency vocabulary and "
         (glossary-term "fsrs-6" "spaced repetition")
         "—one of the best-proven methods for fact learning—creates a reliable, time-efficient foundation for rapid Polish progress. Instead of cramming in long bursts, a realistic "
         (glossary-term "daily-new-limit" "daily new-card limit")
         " keeps reviews manageable every day."]
        [:p.landing-prose
         "Your mind is designed to let go of things it rarely encounters—a pattern known as the "
         [:strong "forgetting curve"]
         ". When you meet a Polish word again right before it fades, that repeated exposure acts as a clear cue telling your mind this is something you want to remember. Over time, each successful recall makes the memory sturdier and stretches the gap until your next review."]
        [:p.landing-prose
         "Lexibench schedules every "
         (glossary-term "study-card" "Study Card")
         " with "
         (glossary-term "fsrs-6" "FSRS-6")
         ", adapting intervals to how well you actually recall each word."]]
       (conceptual-forgetting-curve-diagram)]]

     [:section#landing-real-world-section.landing-section {:aria-labelledby "landing-real-world-heading"}
      [:p.landing-section-kicker "3 · Beyond daily flashcards"]
      [:h2#landing-real-world-heading "A foundation for the rest of your Polish"]
      [:p.landing-prose
       "Daily vocabulary practice is a strong foundation, not the whole journey. Remembering high-frequency "
       (glossary-term "lemma" "lemmas")
       " makes real Polish far less intimidating—and it pays off fastest when you pair it with live, natural language outside the app."]
      [:div.landing-pillars-grid
       [:article.landing-pillar-card
        [:h3 "Real Polish matched to your current stage"]
        [:p
         "Spend regular time with real Polish you can mostly follow—graded readers, learner podcasts, short videos, everyday articles, and natural listening or reading. Seeing familiar "
         (glossary-term "lemma" "lemmas")
         " and "
         (glossary-term "surface-form" "surface forms")
         " in real sentences turns vocabulary recognition into intuitive comprehension."]]
       [:article.landing-pillar-card
        [:h3 "Face-to-face or group classes"]
        [:p
         "Consider combining self-study with a face-to-face or group Polish class. A good class adds steady motivation, authentic real-language exposure, live speaking practice, and direct insights from a teacher who can answer questions and guide your habits."]]]]

     [:section#landing-bottom-cta.landing-bottom-cta {:aria-labelledby "landing-bottom-cta-heading"}
      [:h2#landing-bottom-cta-heading "Ready to try a few Polish cards?"]
      [:p
       "Jump straight into the interactive Study Preview with no sign-up required, or sign in to keep your daily Study Stream synced across devices."]
      [:div.landing-cta-row
       [:a#landing-bottom-start-cta.landing-cta-primary
        {:href (ui/href :lemma/study-page {})}
        "Try Study Preview"]
       [:a#landing-bottom-sign-in-cta.landing-cta-secondary
        {:href "/auth/sign-in"}
        "Sign in"]
       [:a.landing-ref-link {:href (ui/href :lemma/catalogue-page {})} "Browse Lemma Reference"]
       [:a.landing-ref-link {:href (ui/href :lemma/inflection-guide-page {})} "Inflection Guide"]
       [:a.landing-ref-link {:href (ui/href :lemma/glossary-page {})} "Learner Glossary"]]]

     (inflection-guide-modal)
     (learner-glossary-modal)
     (page-footer)]))

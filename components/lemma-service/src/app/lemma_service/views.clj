(ns app.lemma-service.views
  (:require [ai.obney.grain.datastar.ui :as ui]
            [clojure.string :as str]
            [app.lemma-service.core.logic :as logic])
  (:import [java.time Instant]))

;; --- Labels & Shared Styling ---

(def default-glance-dialog-id
  "Default stable DOM ID for the reusable contextual Lemma glance dialog."
  "lemma-glance-dialog")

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

(def ^:private glance-css
  (str
   "sb-modal.lemma-glance-modal, sb-modal.study-modal { "
   "--sb-surface-raised: #ffffff; --sb-border: #e4e1d8; --sb-text-1: #1d1f23; "
   "--sb-text-2: #5a606c; --sb-surface-overlay: rgb(29 31 35 / 0.45); "
   "--sb-brand: #9b2226; --sb-radius: 0.75rem; }"
   "sb-modal.lemma-glance-modal::part(panel), sb-modal.study-modal::part(panel) { inline-size: min(44rem, 100vw - 2rem); max-block-size: 86vh; }"
   "sb-modal.lemma-glance-modal::part(body), sb-modal.study-modal::part(body) { max-block-size: 68vh; overflow-y: auto; color: #1d1f23; }"
   ".lemma-glance-trigger { padding: 0.28rem 0.65rem; font-size: 0.84rem; border-radius: 0.45rem; "
   "border: 1px solid #d7d2c5; background: #faf9f6; color: #9b2226; font-weight: 600; cursor: pointer; }"
   ".lemma-glance-trigger:hover { background: #fdf2f2; border-color: #9b2226; }"
   ".lemma-glance-head { display: flex; align-items: baseline; gap: 0.5rem; flex-wrap: wrap; margin-bottom: 0.35rem; }"
   ".lemma-glance-title { margin: 0 0 0.35rem; font-size: 1.45rem; color: #1d1f23; }"
   ".lemma-glance-actions { display: flex; gap: 0.5rem; flex-wrap: wrap; align-items: center; margin-top: 1rem; }"
   ".lemma-glance-toolbar { display: flex; gap: 0.5rem; flex-wrap: wrap; align-items: center; margin-bottom: 0.85rem; }"
   ".lemma-glance-block { background: #faf9f6; border: 1px solid #e4e1d8; border-radius: 0.55rem; padding: 0.75rem 0.9rem; margin-top: 0.75rem; }"
   ".lemma-glance-block h4 { margin: 0 0 0.25rem; font-size: 0.84rem; text-transform: uppercase; letter-spacing: 0.04em; color: #5a606c; }"
   ".lemma-btn { padding: 0.55rem 0.95rem; font-size: 0.92rem; border-radius: 0.5rem; "
   "border: 1px solid #e4e1d8; background: #ffffff; color: #1d1f23; cursor: pointer; text-decoration: none; display: inline-block; }"
   ".lemma-btn-sm { padding: 0.28rem 0.65rem; font-size: 0.82rem; }"
   ".lemma-btn-primary { background: #9b2226; border-color: #9b2226; color: #ffffff; }"
   ".lemma-pill { display: inline-block; padding: 0.12rem 0.55rem; border-radius: 999px; font-size: 0.78rem; background: #f1efe8; color: #1d1f23; font-weight: 500; }"
   ".lemma-pill-muted { background: #f3f2ee; color: #5a606c; }"
   ".lemma-pill-link { background: #fdf2f2; color: #9b2226; }"
   ".lemma-rank { font-size: 0.8rem; font-weight: 600; color: #5a606c; font-variant-numeric: tabular-nums; }"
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
   ".lemma-pattern-pl { font-weight: 600; color: #1d1f23; }"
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
   ".lemma-headword-row h1, .lemma-headword-row .lemma-glance-title { margin: 0; }"
   ".lemma-audio-controls { display: inline-flex; align-items: center; gap: 0.65rem; flex-wrap: wrap; }"
   ".lemma-audio-btn { display: inline-flex; align-items: center; justify-content: center; "
   "inline-size: 2rem; block-size: 2rem; padding: 0; border-radius: 999px; "
   "border: 1px solid #d7d2c5; background: #faf9f6; color: #9b2226; cursor: pointer; flex: none; "
   "transition: background-color 140ms ease, border-color 140ms ease, color 140ms ease; }"
   ".lemma-audio-btn:hover { background: #fdf2f2; border-color: #9b2226; }"
   ".lemma-audio-btn:focus-visible { outline: 2px solid #9b2226; outline-offset: 2px; }"
   ".lemma-audio-btn[data-audio-state='playing'] { background: #9b2226; border-color: #9b2226; color: #ffffff; }"
   ".lemma-audio-btn-sm { inline-size: 1.75rem; block-size: 1.75rem; }"
   ".lemma-audio-icon { display: block; inline-size: 1rem; block-size: 1rem; }"
   ".lemma-audio-btn[data-audio-state='playing'] .lemma-audio-wave-1 { opacity: 0.95; }"
   ".lemma-audio-btn[data-audio-state='playing'] .lemma-audio-wave-2 { opacity: 1; }"
   "sb-toggle.lemma-autoplay-toggle { "
   "--sb-brand: #9b2226; --sb-brand-light: #9b2226; --sb-border-strong: #c8c3b6; "
   "--sb-toggle-knob: #ffffff; --sb-notch: 0; font-size: 0.84rem; color: #5a606c; }"
   "sb-toggle.lemma-autoplay-toggle::part(label) { font-weight: 500; color: #5a606c; }"))

(def ^:private page-css
  (str
   ":root { --bg: #faf9f6; --surface: #ffffff; --border: #e4e1d8; --ink: #1d1f23; "
   "--muted: #5a606c; --accent: #9b2226; --accent-soft: #fdf2f2; --pill: #f1efe8; --warn-bg: #fff8eb; --warn-border: #e6b85c; }"
   "body { margin: 0; font-family: system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif; "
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
   ".app-topbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 0.75rem; "
   "padding-bottom: 0.9rem; margin-bottom: 1.4rem; border-bottom: 1px solid var(--border); }"
   ".app-nav-links { display: flex; align-items: center; gap: 0.45rem; flex-wrap: wrap; }"
   ".app-nav-link { padding: 0.4rem 0.8rem; border-radius: 0.5rem; font-weight: 600; font-size: 0.94rem; "
   "color: var(--muted); text-decoration: none; border: 1px solid transparent; }"
   ".app-nav-link:hover { color: var(--ink); background: #f1efe8; }"
   ".app-nav-link[aria-current='page'] { color: var(--accent); background: var(--accent-soft); border-color: #f0c9ca; }"
   ".app-auth-controls { display: flex; align-items: center; gap: 0.55rem; flex-wrap: wrap; font-size: 0.86rem; color: var(--muted); }"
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
   "main#app[data-stream-has-history='true'] .study-stream-active { min-height: calc(100vh - var(--study-sticky-height, 9rem) - 6.5rem); }"
   ".study-history-card { background: #fcfbf8; border-color: #dedad0; box-shadow: none; }"
   ".study-completed-badge { font-weight: 600; }"
   ".study-completed-badge-again { background: #fef3f2; color: #8c1d18; }"
   ".study-completed-badge-hard { background: #fff4dd; color: #7c4900; }"
   ".study-completed-badge-good { background: #e7f5ec; color: #164b2c; }"
   ".study-completed-badge-easy { background: #eef4fb; color: #163d6b; }"
   ".study-completed-badge-known { background: #e8eef5; color: #1f3b64; }"
   ".study-history-card button[data-completion-action]:disabled { opacity: 0.48; cursor: default; pointer-events: none; }"
   ".study-history-card button[data-chosen-action='true']:disabled { opacity: 1; border-width: 2px; font-weight: 700; box-shadow: 0 0 0 1px currentColor inset; }"
   ".study-history-card button[data-chosen-action='true'][data-completion-action='again']:disabled { border-color: #b42318; background: #fef3f2; color: #8c1d18; }"
   ".study-history-card button[data-chosen-action='true'][data-completion-action='hard']:disabled { border-color: #b26a00; background: #fff4dd; color: #7c4900; }"
   ".study-history-card button[data-chosen-action='true'][data-completion-action='good']:disabled { border-color: #1f6b3d; background: #e7f5ec; color: #164b2c; }"
   ".study-history-card button[data-chosen-action='true'][data-completion-action='easy']:disabled { border-color: #1d4f8c; background: #eef4fb; color: #163d6b; }"
   ".study-history-card button[data-chosen-action='true'][data-completion-action='known']:disabled { border-color: #2b4c7e; background: #e8eef5; color: #1f3b64; }"
   ".study-chosen-mark { margin-right: 0.25rem; }"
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
   ".study-card-headword { margin: 0; font-size: clamp(1.9rem, 4vw, 2.6rem); letter-spacing: -0.02em; color: var(--ink); }"
   ".study-card-front-actions { display: flex; gap: 0.65rem; flex-wrap: wrap; align-items: center; margin-top: 1.35rem; }"
   ".study-card-back { margin-top: 1.25rem; padding-top: 1.15rem; border-top: 1px solid var(--border); }"
   ".study-back-block { margin-top: 1rem; }"
   ".study-back-block:first-child { margin-top: 0; }"
   ".study-back-heading { margin: 0 0 0.5rem; font-size: 0.86rem; text-transform: uppercase; letter-spacing: 0.04em; color: var(--muted); }"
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
   "@media (max-width: 600px) { "
   ".study-card { padding: 1.15rem 1rem; } "
   ".study-rating-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } "
   ".known-lemma-item { flex-direction: column; } }"
   glance-css))

(defn- pos-label [pos]
  (get pos-labels pos (name pos)))

(defn- page-footer []
  [:footer.lemma-footer
   [:p "Original plain-English A1–B2 Polish learner explanations. Frequency rankings and top surface forms reflect everyday Polish corpus usage."]])

(defn- top-nav-bar [{:keys [active auth-claims]}]
  [:nav.app-topbar {:aria-label "Primary navigation"}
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
     "Lemma Reference"]]
   [:div.app-auth-controls
    (if-let [email (:email auth-claims)]
      (list
       [:span {:data-signed-in-email email} email]
       [:form.app-auth-form {:method "post" :action "/auth/logout"}
        [:button.lemma-btn.lemma-btn-sm {:type "submit"} "Sign out"]])
      [:a.lemma-btn.lemma-btn-sm {:href "/auth/sign-in"} "Sign in"])]])

(defn- valid-dialog-id [dialog-id]
  (let [resolved (or dialog-id default-glance-dialog-id)]
    (when-not (and (string? resolved) (re-matches #"[A-Za-z][A-Za-z0-9_-]*" resolved))
      (throw (ex-info "Contextual glance dialog ID must be a valid HTML ID" {:dialog-id resolved})))
    resolved))

(defn- profile-href [slug return-to]
  (ui/href :lemma/profile-page
           (cond-> {:path-params {:slug slug}}
             return-to (assoc :query-params {:return-to return-to}))))

(defn- glance-refresh-effect [params]
  (ui/refresh :lemma/glance-panel params {:include-nonce? false}))

(defn- audio-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaAudioControllerInitialized || import('/assets/lemma-audio.js')"}])

(defn- reference-scroll-loader []
  [:span {:hidden true
          :aria-hidden "true"
          :data-init "window.__lemmaReferenceScrollInitialized || import('/assets/reference-scroll.js')"}])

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

;; --- Reusable Contextual Glance Components ---

(defn contextual-glance-dialog
  "Render a reusable Starbase sb-modal container that hosts contextual Lemma glanceable summaries."
  ([] (contextual-glance-dialog {}))
  ([{:keys [dialog-id heading include-styles?] :or {include-styles? true}}]
   (let [resolved-id (valid-dialog-id dialog-id)]
     [:div.lemma-glance-host
      (when include-styles?
        [:style glance-css])
      (audio-loader)
      [:sb-modal.lemma-glance-modal
       {:id resolved-id
        :heading (or heading "Lemma glance")
        :close-label "Close lemma glance"}
       [:div#lemma-glance-panel {:data-glance-mode "empty"}
        [:p.lemma-cue "Select a Polish lemma to view its compact glanceable summary."]]
       [:button.lemma-btn {:type "button" :slot "footer" :data-sb-close "close"} "Close"]]])))

(defn contextual-glance-trigger
  "Render a button that opens a Lemma's compact glanceable summary in the contextual modal without navigating away."
  [{:keys [slug label dialog-id return-to class id]}]
  (let [resolved-id (valid-dialog-id dialog-id)
        safe-return (logic/safe-return-path return-to)
        refresh-params (cond-> {:slug slug :expanded false}
                         safe-return (assoc :return-to safe-return))]
    [:button
     (cond-> {:type "button"
              :class (or class "lemma-glance-trigger")
              :data-lemma-glance-trigger slug
              :data-glance-expanded "false"
              :on/click {:effect (ui/effects
                                  (ui/action "el.focus()")
                                  (glance-refresh-effect refresh-params)
                                  (ui/action (str "document.getElementById('" resolved-id "').show()")))}}
       id (assoc :id id))
     (or label slug)]))

;; --- Shared Profile & Cross-Lemma Connection Presentation ---

(defn- connection-anchor-attrs [target-slug {:keys [return-to in-modal? current-slug]}]
  (cond-> {:href (profile-href target-slug return-to)
           :data-connection-link-target target-slug}
    in-modal?
    (assoc :on/click
           {:effect (glance-refresh-effect
                     (cond-> {:slug target-slug :expanded true}
                       current-slug (assoc :back-slug current-slug)
                       return-to (assoc :return-to return-to)))
            :modifiers {:prevent true}})))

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
             ["Verb aspect" (get aspect-labels verb-aspect (name verb-aspect))])
           (when aspect-partner
             ["Aspect partner"
              (if linked-partner
                [:a.lemma-connection-link
                 (connection-anchor-attrs (:target-slug linked-partner) nav-opts)
                 aspect-partner]
                aspect-partner)])
           (when reflexive-note
             ["Reflexive się" reflexive-note])
           (when government
             ["Case / preposition government" government])
           (when noun-gender
             ["Grammatical gender" (get gender-labels noun-gender (name noun-gender))])
           (when number-note
             ["Number quirks" number-note])
           (when structural-note
             ["Grammar & structure" structural-note])])))

(defn- sense-item [{:keys [gloss when-to-use patterns register]}]
  [:li
   [:div
    [:span.lemma-gloss gloss]
    (when (seq register)
      (list " " [:span.lemma-pill register]))]
   [:p.lemma-cue when-to-use]
   [:ul.lemma-patterns
    (for [{:keys [polish english]} patterns]
      [:li
       [:span.lemma-pattern-pl polish]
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
       [:p.lemma-cue note])]))

(defn- sense-groups-content [sense-groups]
  (for [{:keys [pos senses]} sense-groups]
    [:div.lemma-pos-group
     [:h3.lemma-pos-heading (pos-label pos)]
     [:ol.lemma-sense-list
      (for [s senses]
        (sense-item s))]]))

(defn- study-status-badge
  ([status] (study-status-badge status nil))
  ([status id]
   (when status
     [:span
      (cond-> {:class (str "lemma-pill lemma-pill-status-" (name status))
               :data-lemma-study-status (name status)}
        id (assoc :id id))
      (get reference-study-status-labels status (name status))])))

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
                                         {:slug slug :known (not known?)})}}
        (if known? "Restore to study queue" "Already know")]])))

(defn- profile-personal-note-section [slug personal-note editing-note note-draft]
  (let [has-note? (boolean (seq personal-note))
        current-text (or personal-note "")]
    [:section#profile-personal-note-section.lemma-section
     {:aria-label "Private personal note"}
     [:h2 "Personal note"]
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
  [profile {:keys [in-modal? return-to note-signals]}]
  (let [sense-groups (logic/group-senses-by-pos (:senses profile))
        extended-senses (:extended-senses profile)
        extended-sense-groups (when (seq extended-senses)
                                (logic/group-senses-by-pos extended-senses))
        nav-opts {:in-modal? in-modal?
                  :return-to return-to
                  :current-slug (:slug profile)}
        g-rows (grammar-rows (:grammar profile) (:connections profile) nav-opts)
        connection-groups (logic/group-connections-by-kind (:connections profile))
        id-for (fn [base] (if in-modal? (str "lemma-glance-" base) (str "lemma-" base)))]
    [:article
     (cond-> {:id (id-for "profile") :data-lemma-slug (:slug profile)}
       (and (not in-modal?)
            (:has-pronunciation-clip profile)
            (seq (:pronunciation-clip-url profile)))
       (assoc :data-lemma-autoplay-src (:pronunciation-clip-url profile)))
     [:header.lemma-header
      [:div.lemma-card-head
       [:span.lemma-rank (str "Rank #" (:rank profile))]
       (for [{:keys [pos]} sense-groups]
         [:span.lemma-pill (pos-label pos)])]
      [:div.lemma-headword-row
       (if in-modal?
         [:h3.lemma-glance-title (:lemma profile)]
         [:h1 (:lemma profile)])
       [:div.lemma-audio-controls
        (play-clip-button profile)
        (autoplay-toggle)]]
      [:p {:id (if in-modal? "lemma-glance-full-summary" "lemma-glanceable-summary")
           :class "lemma-summary"}
       (:summary profile)]
      (when (and (not in-modal?) (:learner-study profile))
        (profile-study-bar profile))]

     [:section {:id (id-for "senses") :class "lemma-section"}
      [:h2 "Everyday meanings & usage"]
      (sense-groups-content sense-groups)]

     (when (seq extended-sense-groups)
       (let [ext-count (count extended-senses)
             summary-label (str "Extended senses (" ext-count
                                (if (= 1 ext-count) " less common usage)" " less common usages)"))]
         [:section {:id (id-for "extended-senses")
                    :class "lemma-extended-section"
                    :aria-label "Extended senses"
                    :data-extended-sense-count (str ext-count)}
          [:sb-details.lemma-extended-details
           {:id (str (id-for "extended-senses-disclosure-") (logic/slug-dom-id (:slug profile)))
            :summary summary-label
            :name "extended-senses"
            :data-extended-senses-slug (:slug profile)}
           [:p.lemma-extended-intro
            "Less common, formal, literary, colloquial, specialized, or secondary meanings."]
           (sense-groups-content extended-sense-groups)]]))

     (when (seq g-rows)
       [:section {:id (id-for "grammar") :class "lemma-section"}
        [:h2 "Polish grammar essentials"]
        [:dl.lemma-dl
         (mapcat (fn [[label value]]
                   [[:dt label] [:dd value]])
                 g-rows)]])

     (when (seq (:pitfall profile))
       [:aside {:id (id-for "pitfall") :class "lemma-pitfall"}
        [:h2 "Watch out (English-speaker note)"]
        [:p (:pitfall profile)]])

     [:section {:id (id-for "surface-forms") :class "lemma-section"}
      [:h2 "Top everyday surface forms"]
      [:table.lemma-forms-table
       [:thead
        [:tr
         [:th "Form"]
         [:th "Plain-English role"]]]
       [:tbody
        (for [{:keys [form label]} (:surface-forms profile)]
          [:tr
           [:td [:strong form]]
           [:td label]])]]]

     (when (seq connection-groups)
       [:section {:id (id-for "connections") :class "lemma-section"}
        [:h2 "Related lemmas & fixed expressions"]
        (for [{:keys [kind items]} connection-groups]
          [:div.lemma-pos-group
           [:h3.lemma-pos-heading (get connection-kind-labels kind (name kind))]
           [:ul.lemma-connections
            (for [item items]
              (connection-item item nav-opts))]])])

     (when (and (not in-modal?) (:learner-study profile) note-signals)
       (profile-personal-note-section (:slug profile)
                                      (get-in profile [:learner-study :personal-note])
                                      (:editing-note note-signals)
                                      (:note-draft note-signals)))]))

;; --- Contextual Glance Fragment View ---

(defn glance-panel
  "Render the contextual glanceable Lemma summary or its expanded full profile inside #lemma-glance-panel."
  [{:keys [slug expanded? return-to back-slug glance profile]}]
  (cond
    (nil? profile)
    [:div#lemma-glance-panel {:data-glance-mode "unavailable" :data-lemma-slug slug}
     [:h3.lemma-glance-title "Lemma profile unavailable"]
     [:p.lemma-cue (str "No active Polish lemma profile exists for \"" slug "\".")]
     [:div.lemma-glance-actions
      [:a.lemma-btn {:href (ui/href :lemma/catalogue-page {})} "Browse Polish lemmas"]]]

    expanded?
    [:div#lemma-glance-panel
     (cond-> {:data-glance-mode "full" :data-lemma-slug (:slug profile)}
       (and (:has-pronunciation-clip profile) (seq (:pronunciation-clip-url profile)))
       (assoc :data-lemma-autoplay-src (:pronunciation-clip-url profile)))
     [:div.lemma-glance-toolbar
      (when (and (seq back-slug) (not= back-slug (:slug profile)))
        [:button#lemma-glance-back.lemma-btn.lemma-btn-sm
         {:type "button"
          :on/click {:effect (glance-refresh-effect
                              (cond-> {:slug back-slug :expanded true}
                                return-to (assoc :return-to return-to)))}}
         (str "← Back to " back-slug)])
      [:button#lemma-glance-collapse.lemma-btn.lemma-btn-sm
       {:type "button"
        :on/click {:effect (glance-refresh-effect
                            (cond-> {:slug (:slug profile) :expanded false}
                              return-to (assoc :return-to return-to)))}}
       "Compact summary"]
      [:a#lemma-glance-full-link.lemma-btn.lemma-btn-sm
       {:href (profile-href (:slug profile) return-to)
        :data-lemma-expand-from-glimpse (:slug profile)}
       "Open full page →"]]
     (profile-article-body profile {:in-modal? true :return-to return-to})]

    :else
    (let [{:keys [lemma rank summary pos-list primary-sense grammar-cue top-forms]} glance]
      [:div#lemma-glance-panel
       (cond-> {:data-glance-mode "glance" :data-lemma-slug (:slug glance)}
         (and (:has-pronunciation-clip glance) (seq (:pronunciation-clip-url glance)))
         (assoc :data-lemma-autoplay-src (:pronunciation-clip-url glance)))
       [:div.lemma-glance-head
        [:span.lemma-rank (str "Rank #" rank)]
        (for [pos pos-list]
          [:span.lemma-pill (pos-label pos)])]
       [:div.lemma-headword-row
        [:h3.lemma-glance-title lemma]
        [:div.lemma-audio-controls
         (play-clip-button glance)
         (autoplay-toggle)]]
       [:p#lemma-glance-summary.lemma-summary summary]
       (when primary-sense
         [:div.lemma-glance-block
          [:h4 "Primary everyday meaning"]
          [:div
           [:span.lemma-gloss (:gloss primary-sense)]
           (when (seq (:register primary-sense))
             (list " " [:span.lemma-pill (:register primary-sense)]))]
          [:p.lemma-cue (:when-to-use primary-sense)]])
       (when (seq grammar-cue)
         [:div.lemma-glance-block
          [:h4 "Key grammar cue"]
          [:p.lemma-summary grammar-cue]])
       (when (seq top-forms)
         [:p.lemma-forms-inline
          (str "Common forms: " (str/join ", " (map :form top-forms)))])
       [:div.lemma-glance-actions
        [:button#lemma-glance-expand.lemma-btn.lemma-btn-primary
         {:type "button"
          :on/click {:effect (glance-refresh-effect
                              (cond-> {:slug (:slug glance) :expanded true}
                                return-to (assoc :return-to return-to)
                                back-slug (assoc :back-slug back-slug)))}}
         "Expand full Lemma Profile"]
        [:a#lemma-glance-full-link.lemma-btn
         {:href (profile-href (:slug glance) return-to)
          :data-lemma-expand-from-glimpse (:slug glance)}
         "Open full page →"]]])))

;; --- Catalogue Browse & Search View ---

(defn- match-badge [{:keys [match-reason matched-forms]}]
  (when match-reason
    (let [label (if (seq matched-forms)
                  (str (get match-reason-labels match-reason "Match") ": " (str/join ", " matched-forms))
                  (get match-reason-labels match-reason "Match"))]
      [:span.lemma-pill.lemma-pill-match label])))

(defn- lemma-card [{:keys [slug lemma rank summary primary-pos top-forms study-status known?] :as entry} return-to]
  [:li.lemma-card {:id (str "lemma-row-" (logic/slug-dom-id slug))
                   :data-lemma-slug slug}
   [:div.lemma-card-head
    [:span.lemma-rank (str "#" rank)]
    [:a.lemma-link {:href (profile-href slug return-to)}
     lemma]
    (play-clip-button entry {:compact? true})
    (when primary-pos
      [:span.lemma-pill (pos-label primary-pos)])
    (study-status-badge study-status)
    (match-badge entry)
    [:span.lemma-card-actions
     (when study-status
       [:button.lemma-btn.lemma-btn-sm
        {:type "button"
         :data-toggle-known-lemma slug
         :data-known-action (if known? "restore" "mark-known")
         :on/click {:effect (ui/dispatch :lemma/set-known-lemma
                                         {:slug slug :known (not known?)})}}
        (if known? "Restore" "Already know")])
     (contextual-glance-trigger {:slug slug
                                 :label "Quick glance"
                                 :return-to return-to})]]
   [:p.lemma-summary summary]
   (when (seq top-forms)
     [:p.lemma-forms-inline
      (str "Common forms: " (str/join ", " top-forms))])])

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
       (reference-scroll-loader)
       (top-nav-bar {:active :reference :auth-claims auth-claims})
       [:header.lemma-header
        [:h1 "Polish Lemma Reference"]
        [:p.lemma-subtitle
         "Browse everyday Polish lemmas by frequency or look up any Polish headword, inflected surface form, or English meaning."]]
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
       (contextual-glance-dialog {:include-styles? false})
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
                        (top-nav-bar {:active :reference :auth-claims auth-claims})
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
                          (profile-article-body profile {:in-modal? false
                                                         :return-to return-to
                                                         :note-signals note-signals}))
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
               :preview-recall-direction (ui/js "window.__lemmaStudyPreview?.getRecallDirection() || 'pl-to-en'")
               :preview-extra-new (ui/js "window.__lemmaStudyPreview?.getExtraNew() || 0")
               :preview-synced true
               :timezone (ui/js "window.__lemmaStudyPreview?.getTimezone() || 'UTC'")}))

(defn- format-instant [ms]
  (when ms
    (str (Instant/ofEpochMilli (long ms)))))

(defn- open-modal-profile-button [slug label]
  [:button#study-open-profile-btn.lemma-btn.lemma-btn-sm
   {:type "button"
    :data-lemma-glance-trigger slug
    :data-glance-expanded "true"
    :data-lemma-skip-modal-autoplay slug
    :on/click {:effect (ui/effects
                        (ui/action "el.focus()")
                        (glance-refresh-effect {:slug slug
                                                :expanded true
                                                :return-to "/study"})
                        (ui/action (str "document.getElementById('" default-glance-dialog-id "').show()")))}}
   label])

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
             ["Verb aspect" (get aspect-labels verb-aspect (name verb-aspect))])
           (when aspect-partner
             ["Aspect partner"
              (if linked-partner
                (contextual-glance-trigger {:slug (:target-slug linked-partner)
                                            :label aspect-partner
                                            :return-to "/study"})
                aspect-partner)])
           (when reflexive-note
             ["Reflexive się" reflexive-note])
           (when government
             ["Case / preposition government" government])
           (when noun-gender
             ["Grammatical gender" (get gender-labels noun-gender (name noun-gender))])
           (when number-note
             ["Number quirks" number-note])
           (when structural-note
             ["Grammar & structure" structural-note])])))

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
      (contextual-glance-trigger {:slug target-slug
                                  :label chip-label
                                  :return-to "/study"})
      [:span.lemma-pill.lemma-pill-muted
       {:data-out-of-catalogue-connection target-lemma}
       chip-label])))

(defn- production-prompt-senses [senses]
  [:ol.study-prompt-sense-list
   (for [{:keys [gloss when-to-use register]} senses]
     [:li
      [:div
       [:span.study-prompt-gloss gloss]
       (when (seq register)
         (list " " [:span.lemma-pill register]))]
      (when (seq when-to-use)
        [:p.lemma-cue when-to-use])])])

(defn- production-prompt-body [{:keys [sense-groups]}]
  [:div#study-card-production-prompt.study-production-prompt
   (if (= 1 (count sense-groups))
     (production-prompt-senses (:senses (first sense-groups)))
     (for [{:keys [pos senses]} sense-groups]
       [:div.lemma-pos-group
        [:h3.lemma-pos-heading (pos-label pos)]
        (production-prompt-senses senses)]))])

(defn- personal-note-section [slug personal-note editing-note note-draft]
  (let [has-note? (boolean (seq personal-note))
        current-text (or personal-note "")]
    [:section#study-personal-note-section.study-personal-note-box
     {:aria-label "Private personal note"
      :data-study-note-box "true"
      :data-note-slug slug
      :data-note-value current-text}
     [:h3.study-back-heading "Personal note"]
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

(defn- preview-personal-note-section []
  [:section#study-personal-note-section.study-personal-note-box
   {:aria-label "Private personal note"}
   [:h3.study-back-heading "Personal note"]
   [:p#preview-personal-note-prompt.lemma-cue
    "Personal notes are private to your account and aren't authored or saved in preview. Sign in to attach private mnemonics to Study Cards and Lemma Profiles."]
   [:div.study-note-actions
    [:a#preview-personal-note-sign-in-link.lemma-btn.lemma-btn-sm
     {:href "/auth/sign-in"}
     "Sign in to add personal notes"]]])

(defn- study-card-panel [{:keys [current-card preview-intervals counts pacing next-due-ms preview? preview-synced?]}
                         {:keys [revealed editing-note note-draft]}]
  (let [reset-card-signals (if preview?
                             (ui/set-signal revealed false)
                             (ui/effects
                              (ui/set-signal revealed false)
                              (ui/set-signal editing-note false)
                              (ui/set-signal note-draft "")))]
    (if current-card
      (let [{:keys [slug direction profile state card-key personal-note production-prompt review-ahead?]} current-card
            production? (= :en-to-pl direction)
            sense-groups (logic/group-senses-by-pos (:senses profile))
            g-rows (study-grammar-rows (:grammar profile) (:connections profile) slug)
            connections (:connections profile)
            mark-known-effect (if preview?
                                (ui/effects
                                 (ui/action (str "window.__lemmaStudyPreview?.setKnown("
                                                 (js-string-literal slug) ", true)"))
                                 reset-card-signals
                                 (preview-refresh-effect))
                                (ui/effects
                                 reset-card-signals
                                 (ui/dispatch :lemma/set-known-lemma
                                              {:slug slug :known true})))]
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
           [:span#study-card-rank.lemma-rank (str "Rank #" (:rank profile))]
           [:span#study-card-direction.lemma-pill (get study-direction-labels direction (name direction))]
           [:span#study-card-state.lemma-pill.lemma-pill-muted (get study-state-labels state (name state))]
           (when review-ahead?
             [:span#study-card-review-ahead-badge.lemma-pill.study-review-ahead-pill "Review ahead"])
           (when production?
             (list
              (for [pos (:pos-list production-prompt)]
                [:span.lemma-pill.study-prompt-pos {:data-prompt-pos (name pos)} (pos-label pos)])
              (when-let [aspect (:verb-aspect production-prompt)]
                [:span#study-card-aspect.lemma-pill.study-aspect-pill
                 (get short-aspect-labels aspect (name aspect))])))]
          (when production?
            [:div.lemma-audio-controls
             (autoplay-toggle)])]
         (if production?
           (production-prompt-body production-prompt)
           [:div.lemma-headword-row
            [:h2#study-card-headword.study-card-headword (:lemma profile)]
            [:div.lemma-audio-controls
             (play-clip-button profile)
             (autoplay-toggle)]])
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
               (play-clip-button profile)]]])
          [:div.study-back-block
           [:h3.study-back-heading "Everyday core senses"]
           (sense-groups-content sense-groups)]
          (when (seq g-rows)
            [:div#study-card-grammar.study-back-block
             [:h3.study-back-heading "Key grammar cues"]
             [:dl.lemma-dl
              (mapcat (fn [[label value]] [[:dt label] [:dd value]]) g-rows)]])
          (when (seq (:pitfall profile))
            [:aside#study-card-pitfall.lemma-pitfall
             [:h2 "Watch out (English-speaker note)"]
             [:p (:pitfall profile)]])
          (if preview?
            (preview-personal-note-section)
            (personal-note-section slug personal-note editing-note note-draft))
          [:div.study-lookup-strip
           [:div.study-lookup-row
            (open-modal-profile-button slug "Full Lemma Profile")
            [:a.lemma-btn.lemma-btn-sm
             {:href (profile-href slug "/study")
              :data-lemma-expand-from-glimpse slug}
             "Open profile page →"]]
           (when (seq connections)
             [:div#study-card-connections.study-lookup-row
              [:span.lemma-rank "Related lemmas:"]
              (for [conn connections]
                (study-connection-chip conn slug))])]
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
         [:p (cond
               (zero? active-lemmas)
               "Publish Polish Lemma Profiles to begin studying."

               (and (zero? eff-limit) can-extra-new?)
               "No reviews are due right now, and your daily new-card limit is set to 0 for a review-only day."

               (and (pos? intro-today) can-extra-new?)
               (str "You've finished all due reviews and today's " eff-limit
                    " new-card allowance. Your daily new-card limit resets on your next local calendar day.")

               (pos? (or (:buried counts) 0))
               (str "No Polish Study Cards are due right now. "
                    (:buried counts)
                    (if (= 1 (:buried counts))
                      " sibling direction card is buried until tomorrow so seeing the answer today does not distort recall."
                      " sibling direction cards are buried until tomorrow so seeing the answers today does not distort recall."))

               :else
               "No Polish Study Cards are due right now.")]
         (when next-due-ms
           [:p#next-due-info (str "Next scheduled review or daily reset at " (format-instant next-due-ms))])
         (when (pos? active-lemmas)
           [:div#study-ahead-actions.study-ahead-actions
            (when preview?
              [:a#study-caught-up-sign-in-link.lemma-btn.lemma-btn-primary
               {:href "/auth/sign-in"}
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
        [:h2 "Progress & completion forecast"]]
       [:div#study-progress-breakdown.study-breakdown-grid
        [:span.lemma-pill.lemma-pill-status-new {:data-breakdown-bucket "new"}
         (str "New: " (:new breakdown))]
        [:span.lemma-pill.lemma-pill-status-learning {:data-breakdown-bucket "learning"}
         (str "Learning: " (:learning breakdown))]
        [:span.lemma-pill.lemma-pill-status-review {:data-breakdown-bucket "review"}
         (str "Review: " (:review breakdown))]
        [:span.lemma-pill.lemma-pill-status-known {:data-breakdown-bucket "known"}
         (str "Already known: " (:known breakdown))]]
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
         [:div#study-forecast
          [:p#study-forecast-pace.study-forecast-pace
           {:data-pace-source (name (:pace-source forecast))}
           (str "Pace: " (:pace-label forecast))]
          [:p.study-forecast-note
           "Retired lemmas and Known Lemmas are excluded from milestone counts."]
          [:table#study-forecast-milestones.study-milestone-table
           [:thead
            [:tr
             [:th "Milestone"]
             [:th "New cards remaining"]
             [:th "Estimated completion"]]]
           [:tbody
            (for [{:keys [id label remaining-new-cards total-cards status] :as m} (:milestones forecast)]
              [:tr {:data-milestone-id (name id)
                    :data-milestone-status (name status)}
               [:td [:strong label]]
               [:td (if (zero? remaining-new-cards)
                      (str "0 / " total-cards)
                      (str remaining-new-cards " / " total-cards))]
               [:td (format-milestone-eta m)]])]]])])))

(defn- known-lemmas-dialog [known-lemmas preview?]
  [:sb-modal#known-lemmas-modal.study-modal
   {:heading "Known lemmas"
    :close-label "Close known lemmas"}
   [:div#known-lemmas-list-panel
    (if (empty? known-lemmas)
      [:p.lemma-cue
       "You have not marked any lemmas as already known yet. Use \"Already know\" on a Study Card to exclude a word from your queue without losing any prior review history."]
      [:div
       [:p.lemma-cue
        "Excluded from your Study Queue. Restoring a lemma returns it to the queue with its prior FSRS-6 history intact."]
       [:ul.known-lemma-list
        (for [{:keys [slug lemma rank summary state reps]} known-lemmas]
          [:li.known-lemma-item {:data-known-lemma-slug slug}
           [:div
            [:div.known-lemma-meta
             [:span.lemma-rank (str "#" rank)]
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
                                                {:slug slug :known false}))}}
             "Restore"]]])]])]
   [:button.lemma-btn {:type "button" :slot "footer" :data-sb-close "close"} "Close"]])

(defn- preview-settings-dialog []
  [:sb-modal#preview-settings-modal.study-modal
   {:heading "FSRS-6 Study Settings"
    :close-label "Close FSRS-6 settings"}
   [:div#preview-settings-prompt
    [:p.lemma-summary
     "Advanced FSRS-6 scheduler settings are saved per account and require signing in."]
    [:p.lemma-cue
     "Sign in to customize desired retention, maximum review interval, custom 21-weight FSRS-6 parameters, daily new-card limits, and local day timezone. You can switch recall direction right here in preview using the direction selector in the Study toolbar."]
    [:div.study-card-front-actions
     [:a#preview-settings-sign-in-link.lemma-btn.lemma-btn-primary
      {:href "/auth/sign-in"}
      "Sign in to customize FSRS-6 settings"]]]
   [:button.lemma-btn {:type "button" :slot "footer" :data-sb-close "close"} "Close"]])

(defn- study-settings-dialog [{:keys [settings custom-weights?]} {:keys [revealed editing-note note-draft]}]
  (let [current-direction (or (:recall-direction settings) logic/default-recall-direction)
        current-timezone (or (:timezone settings) logic/default-timezone)
        current-daily-limit (if (some? (:daily-new-limit settings))
                              (:daily-new-limit settings)
                              logic/default-daily-new-limit)
        validate-weights-js
        (str "(() => { const v = el.value.trim(); if (!v) { el.setCustomValidity(''); return; } "
             "const parts = v.split(/[\\s,]+/).map(Number); "
             "el.setCustomValidity(parts.length === 21 && parts.every(Number.isFinite) ? '' : "
             "'Enter exactly 21 numbers separated by commas or spaces, or leave blank for official FSRS-6 defaults.'); })()")]
    (ui/with-signals [retention {:init (str (:request-retention settings))}
                      max-interval {:init (str (:maximum-interval settings))}
                      daily-new-limit {:init (str current-daily-limit)}
                      recall-direction {:init (name current-direction)}
                      timezone-text {:init current-timezone}
                      weights-text {:init (if custom-weights?
                                            (str/join ", " (map str (:weights settings)))
                                            "")}]
      [:sb-modal#fsrs-settings-modal.study-modal
       {:heading "FSRS-6 Study Settings"
        :close-label "Close FSRS-6 settings"}
       [:form#fsrs-settings-form.study-modal-form
        {:on/submit
         {:effect (ui/effects
                   (ui/set-signal revealed false)
                   (ui/set-signal editing-note false)
                   (ui/set-signal note-draft "")
                   (ui/dispatch :lemma/update-study-settings
                                {:request-retention (ui/num retention)
                                 :maximum-interval (ui/num max-interval)
                                 :daily-new-limit (ui/num daily-new-limit)
                                 :recall-direction recall-direction
                                 :timezone (ui/js "((" timezone-text ").trim() || 'UTC')")
                                 :weights (ui/js "((" weights-text ").trim() === '' ? null : (" weights-text ").trim().split(/[\\s,]+/).map(Number))")})
                   (ui/action "document.getElementById('fsrs-settings-modal').close('submit')"))
          :modifiers {:prevent true}}}
        [:p.study-field-help
         (str "Choose daily new-card pacing, recall direction, local day timezone, target retention, maximum review interval, and optional 21-weight FSRS-6 parameters for your account. "
              "Current: " current-daily-limit " new/day · "
              (get recall-direction-mode-labels current-direction (name current-direction))
              " · " current-timezone
              " · " (Math/round (* 100.0 (double (:request-retention settings)))) "% · max "
              (:maximum-interval settings) " days · "
              (if custom-weights? "custom weights active." "official FSRS-6 default weights."))]
        [:label "Daily new-card limit (0 for review-only days)"
         [:input#settings-daily-new-limit
          {:type "number" :step "1" :min "0" :required true
           :bind/value daily-new-limit}]
         [:p.study-field-help
          "Resets at midnight in your local day timezone. Due reviews are never capped."]]
        [:label "Recall direction"
         [:select#settings-recall-direction
          {:bind/value recall-direction}
          [:option {:value "pl-to-en" :selected (= :pl-to-en current-direction)} "Polish → English (Recognition)"]
          [:option {:value "en-to-pl" :selected (= :en-to-pl current-direction)} "English → Polish (Production)"]
          [:option {:value "both" :selected (= :both current-direction)} "Both directions (PL → EN & EN → PL)"]]
         [:p.study-field-help
          "Switching directions never deletes FSRS-6 review history. In Both mode, reviewing one direction buries its sibling until the next local calendar day."]]
        [:label "Local day timezone (IANA)"
         [:div.study-tz-row
          [:input#settings-timezone
           {:type "text"
            :required true
            :placeholder "UTC or Europe/Warsaw"
            :bind/value timezone-text}]
          [:button#detect-timezone-btn.lemma-btn.lemma-btn-sm
           {:type "button"
            :on/click {:effect (ui/set-signal
                                timezone-text
                                (ui/js "(Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC')"))}}
           "Use browser timezone"]]
         [:p.study-field-help
          "Determines local calendar day boundaries for daily new-card resets and same-day sibling burying."]]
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
        [:label "Desired retention (0.70–0.99)"
         [:input#settings-retention
          {:type "number" :step "0.01" :min "0.70" :max "0.99" :required true
           :bind/value retention}]]
        [:label "Maximum interval (days)"
         [:input#settings-max-interval
          {:type "number" :step "1" :min "1" :required true
           :bind/value max-interval}]]
        [:label "Custom FSRS-6 weights (optional, 21 comma-separated numbers)"
         [:textarea#settings-weights
          {:rows 3
           :placeholder "Leave blank to use official FSRS-6 defaults"
           :bind/value weights-text
           :on/input {:effect (ui/action validate-weights-js)}}]
         [:p.study-field-help
          "Leave blank or reset below to use the official FSRS-6 default weights."]]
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
         [:button.lemma-btn {:type "button" :data-sb-close "cancel"} "Cancel"]]]])))

(defn- study-history-glance-bridge []
  [:button#study-history-glance-dispatch-btn
   {:type "button"
    :hidden true
    :aria-hidden "true"
    :on/click {:effect (ui/effects
                        (glance-refresh-effect
                         {:slug (ui/js "window.__lemmaStudyStream?.pendingGlanceSlug || ''")
                          :expanded (ui/js "Boolean(window.__lemmaStudyStream?.pendingGlanceExpanded)")
                          :return-to "/study"})
                        (ui/action (str "document.getElementById('" default-glance-dialog-id "').show()")))}}
   "Open history lemma glance"])

(defn- study-history-note-bridge []
  [:button#study-history-note-dispatch-btn
   {:type "button"
    :hidden true
    :aria-hidden "true"
    :on/click {:effect (ui/dispatch :lemma/set-personal-note
                                    {:slug (ui/js "window.__lemmaStudyStream?.pendingNoteSlug || ''")
                                     :note (ui/js "window.__lemmaStudyStream?.pendingNoteText || ''")})}}
   "Save history personal note"])

(defn- study-stream-region [data card-signals]
  [:section#study-stream.study-stream {:aria-label "Study Stream"}
   [:ol#study-stream-history.study-stream-history
    {:hidden true
     :data-ignore-morph "true"
     :aria-label "Completed cards in this session"}]
   [:div#study-stream-active.study-stream-active
    (study-card-panel data card-signals)]
   [:div#study-stream-announcer.sr-only
    {:role "status"
     :aria-live "polite"
     :aria-atomic "true"
     :data-ignore-morph "true"}]])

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
  [{:keys [counts pacing settings known-lemmas recall-direction preview-synced?] :as data}]
  (let [active-mode (or recall-direction (:recall-direction settings) logic/default-recall-direction)
        intro-today (long (or (:new-introduced-today pacing) 0))
        eff-limit (long (or (:effective-daily-new-limit pacing) (:daily-new-limit settings) logic/default-daily-new-limit))
        extra-allowance (long (or (:extra-new-allowance pacing) 0))]
    (ui/with-signals [revealed {:init false}]
      [:main#app.lemma-shell
       {:data-study-mode "preview"
        :data-preview-synced (str (boolean preview-synced?))
        :data-preserve-attr "data-stream-has-history"}
       [:style page-css]
       (audio-loader)
       (study-shortcuts-loader)
       (study-preview-loader)
       (study-stream-loader)
       [:div#study-sticky-chrome.study-sticky-chrome
        (top-nav-bar {:active :study :auth-claims nil})
        [:div.study-sticky-controls
         [:span#study-direction-badge.lemma-pill
          (str "Mode: " (get recall-direction-mode-labels active-mode (name active-mode)))]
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
           "FSRS-6 settings"]]]
        [:aside#study-preview-notice.study-preview-notice
         {:role "status" :aria-label "Signed-out preview notice"}
         [:p.study-preview-notice-copy
          [:strong "You're not signed in — preview mode is stored only in this browser. "]
          "Sign in to save your progress or pick up where you left off. Any preview progress merges safely without overwriting existing saved progress."]
         [:a#study-sign-in-link.lemma-btn.lemma-btn-primary.lemma-btn-sm
          {:href "/auth/sign-in"}
          "Sign in"]]]
       [:button#preview-sync-btn
        {:type "button"
         :hidden true
         :aria-hidden "true"
         :on/click {:effect (preview-refresh-effect)}}
        "Sync preview"]
       (study-history-glance-bridge)
       [:section.study-overview {:aria-label "Study session overview"}
        [:header.study-header
         [:div
          [:h1 "Polish Lemma Study"]
          [:p#study-mode-subtitle.lemma-subtitle
           (get recall-direction-subtitles active-mode (:pl-to-en recall-direction-subtitles))]]]
        [:section#queue-counts.study-stats {:aria-label "Study queue summary"}
         [:div#count-due-learning.study-stat (str "Due learning: " (:due-learning counts))]
         [:div#count-due-review.study-stat (str "Due review: " (:due-review counts))]
         [:div#count-new-today.study-stat
          (str "Today's new: " intro-today " / " eff-limit
               (when (pos? extra-allowance) (str " (+" extra-allowance " extra)")))]
         [:div#count-new.study-stat (str "New: " (:new counts))]
         (when (or (= :both active-mode) (pos? (or (:buried counts) 0)))
           [:div#count-buried.study-stat (str "Buried today: " (or (:buried counts) 0))])
         [:div#count-known.study-stat (str "Known: " (:known counts))]
         [:div#count-total.study-stat (str "Catalogue: " (:total-active-lemmas counts))]]
        (study-progress-and-forecast-panel data)]
       (study-stream-region (assoc data :preview? true) {:revealed revealed})
       (study-jump-popover)
       (known-lemmas-dialog known-lemmas true)
       (preview-settings-dialog)
       (contextual-glance-dialog {:include-styles? false})
       (page-footer)])))

(defn study-page
  "Render the live Datastar Polish Lemma Study page for signed-in learners or interactive local preview when signed out."
  [{:keys [authenticated? email counts pacing settings known-lemmas recall-direction] :as data}]
  (if-not authenticated?
    (study-preview-page data)
    (let [active-mode (or recall-direction (:recall-direction settings) logic/default-recall-direction)
          intro-today (long (or (:new-introduced-today pacing) 0))
          eff-limit (long (or (:effective-daily-new-limit pacing) (:daily-new-limit settings) logic/default-daily-new-limit))
          extra-allowance (long (or (:extra-new-allowance pacing) 0))]
      (ui/with-signals [revealed {:init false}
                        editing-note {:init false}
                        note-draft {:init ""}
                        migration-summary {:name "migrationSummary" :init "" :stable? true}
                        migration-done {:name "migrationDone" :init false :stable? true}
                        migration-dismissed {:name "migrationDismissed" :init false :stable? true}]
        (let [card-signals {:revealed revealed
                            :editing-note editing-note
                            :note-draft note-draft}]
          [:main#app.lemma-shell {:data-study-mode "authenticated"
                                  :data-preserve-attr "data-stream-has-history"}
           [:style page-css]
           (audio-loader)
           (study-shortcuts-loader)
           (study-preview-loader)
           (study-stream-loader)
           [:div#study-sticky-chrome.study-sticky-chrome
            (top-nav-bar {:active :study :auth-claims {:email email}})
            [:div.study-sticky-controls
             [:span#study-direction-badge.lemma-pill
              (str "Mode: " (get recall-direction-mode-labels active-mode (name active-mode)))]
             [:div.study-toolbar
              [:button#open-known-lemmas-btn.lemma-btn.lemma-btn-sm
               {:type "button"
                :on/click {:effect (ui/action "document.getElementById('known-lemmas-modal').show()")}}
               (str "Known lemmas (" (:known counts) ")")]
              [:button#open-settings-btn.lemma-btn.lemma-btn-sm
               {:type "button"
                :on/click {:effect (ui/action "document.getElementById('fsrs-settings-modal').show()")}}
               (str "FSRS-6 (" (Math/round (* 100.0 (double (:request-retention settings)))) "%)")]]]]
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
           [:button#preview-migrate-btn
            {:type "button"
             :hidden true
             :aria-hidden "true"
             :on/click {:effect (ui/dispatch :lemma/migrate-study-preview
                                             {:reviews (ui/js "window.__lemmaStudyPreview?.getReviews() || []")
                                              :known-slugs (ui/js "window.__lemmaStudyPreview?.getKnownSlugs() || []")
                                              :recall-direction (ui/js "window.__lemmaStudyPreview?.getRecallDirection() || 'pl-to-en'")
                                              :recall-direction-chosen (ui/js "Boolean(window.__lemmaStudyPreview?.isRecallDirectionChosen?.())")
                                              :timezone (ui/js "window.__lemmaStudyPreview?.getTimezone() || 'UTC'")})}}
            "Migrate preview"]
           (study-history-glance-bridge)
           (study-history-note-bridge)
           [:section.study-overview {:aria-label "Study session overview"}
            [:header.study-header
             [:div
              [:h1 "Polish Lemma Study"]
              [:p#study-mode-subtitle.lemma-subtitle
               (get recall-direction-subtitles active-mode (:pl-to-en recall-direction-subtitles))]]]
            [:section#queue-counts.study-stats {:aria-label "Study queue summary"}
             [:div#count-due-learning.study-stat (str "Due learning: " (:due-learning counts))]
             [:div#count-due-review.study-stat (str "Due review: " (:due-review counts))]
             [:div#count-new-today.study-stat
              (str "Today's new: " intro-today " / " eff-limit
                   (when (pos? extra-allowance) (str " (+" extra-allowance " extra)")))]
             [:div#count-new.study-stat (str "New: " (:new counts))]
             (when (or (= :both active-mode) (pos? (or (:buried counts) 0)))
               [:div#count-buried.study-stat (str "Buried today: " (or (:buried counts) 0))])
             [:div#count-known.study-stat (str "Known: " (:known counts))]
             [:div#count-total.study-stat (str "Catalogue: " (:total-active-lemmas counts))]]
            (study-progress-and-forecast-panel data)]
           (study-stream-region data card-signals)
           (study-jump-popover)
           (known-lemmas-dialog known-lemmas false)
           (study-settings-dialog data card-signals)
           (contextual-glance-dialog {:include-styles? false})
           (page-footer)])))))

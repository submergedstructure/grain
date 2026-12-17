(ns app.lemma-service.views
  (:require [ai.obney.grain.datastar.ui :as ui]
            [clojure.string :as str]
            [app.lemma-service.core.logic :as logic]))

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

(def ^:private glance-css
  (str
   "sb-modal.lemma-glance-modal { "
   "--sb-surface-raised: #ffffff; --sb-border: #e4e1d8; --sb-text-1: #1d1f23; "
   "--sb-text-2: #5a606c; --sb-surface-overlay: rgb(29 31 35 / 0.45); "
   "--sb-brand: #9b2226; --sb-radius: 0.75rem; }"
   "sb-modal.lemma-glance-modal::part(panel) { inline-size: min(44rem, 100vw - 2rem); max-block-size: 86vh; }"
   "sb-modal.lemma-glance-modal::part(body) { max-block-size: 68vh; overflow-y: auto; color: #1d1f23; }"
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
   ".lemma-card-actions { margin-left: auto; }"
   ".lemma-link { font-size: 1.25rem; font-weight: 700; color: var(--accent); text-decoration: none; }"
   ".lemma-link:hover { text-decoration: underline; }"
   ".lemma-pill-match { background: var(--accent-soft); color: var(--accent); }"
   ".lemma-empty { background: var(--surface); border: 1px dashed var(--border); border-radius: 0.65rem; padding: 1.5rem; text-align: center; }"
   ".lemma-pagination { display: flex; justify-content: space-between; align-items: center; margin-top: 1.25rem; gap: 0.75rem; }"
   ".lemma-footer { margin-top: 2rem; padding-top: 1rem; border-top: 1px solid var(--border); color: var(--muted); font-size: 0.84rem; }"
   glance-css))

(defn- pos-label [pos]
  (get pos-labels pos (name pos)))

(defn- page-footer []
  [:footer.lemma-footer
   [:p "Original plain-English A1–B2 Polish learner explanations. Frequency rankings and top surface forms reflect everyday Polish corpus usage."]])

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

(defn- profile-article-body
  [profile {:keys [in-modal? return-to]}]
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
       (:summary profile)]]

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
              (connection-item item nav-opts))]])])]))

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

(defn- lemma-card [{:keys [slug lemma rank summary primary-pos top-forms] :as entry} return-to]
  [:li.lemma-card {:data-lemma-slug slug}
   [:div.lemma-card-head
    [:span.lemma-rank (str "#" rank)]
    [:a.lemma-link {:href (profile-href slug return-to)}
     lemma]
    (play-clip-button entry {:compact? true})
    (when primary-pos
      [:span.lemma-pill (pos-label primary-pos)])
    (match-badge entry)
    [:span.lemma-card-actions
     (contextual-glance-trigger {:slug slug
                                 :label "Quick glance"
                                 :return-to return-to})]]
   [:p.lemma-summary summary]
   (when (seq top-forms)
     [:p.lemma-forms-inline
      (str "Common forms: " (str/join ", " top-forms))])])

(defn- pagination-bar [{:keys [query page total-pages]}]
  (when (> total-pages 1)
    (let [params-for (fn [target-page]
                       (cond-> {:page target-page}
                         (seq query) (assoc :q query)))]
      [:nav.lemma-pagination {:aria-label "Catalogue pagination"}
       (if (> page 1)
         [:a.lemma-btn {:href (ui/href :lemma/catalogue-page {:query-params (params-for (dec page))})}
          "Previous"]
         [:span])
       [:span (str "Page " page " of " total-pages)]
       (if (< page total-pages)
         [:a.lemma-btn {:href (ui/href :lemma/catalogue-page {:query-params (params-for (inc page))})}
          "Next"]
         [:span])])))

(defn catalogue-page
  "Render the public Polish Lemma browse and multi-match lookup page."
  [{:keys [entries total total-pages page query] :as data}]
  (let [search-text (or query "")
        return-to "/reference"]
    (ui/with-signals [q {:name "q" :init search-text :stable? true}]
      [:main#app.lemma-shell
       [:style page-css]
       [:header.lemma-header
        [:h1 "Polish Lemma Reference"]
        [:p.lemma-subtitle
         "Browse everyday Polish lemmas by frequency or look up any Polish headword, inflected surface form, or English meaning."]]
       [:form.lemma-search-bar
        {:method "get"
         :action "/reference"
         :on/submit {:effect (ui/refresh :lemma/catalogue-page {:q q :page 1})
                     :modifiers {:prevent true}}}
        [:input#lemma-search.lemma-search-input
         {:type "search"
          :name "q"
          :value search-text
          :placeholder "Search Polish lemma (wziąć, zolty), surface form (weź, ma, ci), or English (supposed)..."
          :aria-label "Search Polish lemmas, surface forms, or English meanings"
          :bind/value q
          :on/input {:effect (ui/refresh :lemma/catalogue-page {:q q :page 1})
                     :modifiers {:debounce "200ms"}}}]
        [:button.lemma-btn.lemma-btn-primary {:type "submit"} "Search"]
        (when (seq search-text)
          [:a.lemma-btn {:href (ui/href :lemma/catalogue-page {})
                         :on/click {:effect (ui/effects
                                             (ui/set-signal q "")
                                             (ui/refresh :lemma/catalogue-page {:q "" :page 1}))
                                    :modifiers {:prevent true}}}
           "Clear"])]
       [:div.lemma-meta-row
        [:span#lemma-result-summary
         (if (seq search-text)
           (str total (if (= 1 total) " matching lemma for " " matching lemmas for ") "\"" search-text "\"")
           (str "Showing " (count entries) " of " total " ranked Polish lemmas"))]
        (when (> total-pages 1)
          [:span (str "Page " page " of " total-pages)])]
       (if (seq entries)
         [:ol#lemma-results.lemma-list
          (for [entry entries]
            (lemma-card entry return-to))]
         [:section#lemma-empty.lemma-empty
          [:h2 "No matching lemmas found"]
          [:p (if (seq search-text)
                (str "No lemma, surface form, or English gloss in this catalogue matched \"" search-text "\". Try another spelling or browse the ranked list.")
                "The Polish lemma catalogue is currently empty.")]])
       (pagination-bar data)
       (contextual-glance-dialog {:include-styles? false})
       (page-footer)])))

;; --- Full Lemma Profile View ---

(defn profile-page
  "Render the public full Lemma Profile page or a clear not-found state."
  [{:keys [slug return-to profile]}]
  [:main#app.lemma-shell
   [:style page-css]
   (audio-loader)
   [:nav.lemma-nav-row {:aria-label "Lemma navigation"}
    (when (seq return-to)
      [:a#lemma-return-link.lemma-btn.lemma-btn-primary {:href return-to}
       "← Back"])
    [:a.lemma-btn {:href (ui/href :lemma/catalogue-page {})} "← All Polish lemmas"]]
   (if-not profile
     [:section#lemma-not-found.lemma-empty
      [:h1 "Lemma profile not found"]
      [:p (str "No active Polish lemma profile exists for \"" slug "\".")]
      [:p
       [:a.lemma-btn.lemma-btn-primary {:href (ui/href :lemma/catalogue-page {})}
        "Browse Polish lemmas"]]]
     (profile-article-body profile {:in-modal? false :return-to return-to}))
   (page-footer)])

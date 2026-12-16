(ns app.lemma-service.views
  (:require [ai.obney.grain.datastar.ui :as ui]
            [clojure.string :as str]
            [app.lemma-service.core.logic :as logic]))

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
   :substring "Partial match"})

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
   ".lemma-search-bar { display: flex; gap: 0.5rem; flex-wrap: wrap; margin: 1.25rem 0 1rem; }"
   ".lemma-search-input { flex: 1 1 18rem; padding: 0.7rem 0.9rem; font-size: 1rem; "
   "border: 1px solid var(--border); border-radius: 0.5rem; background: var(--surface); color: var(--ink); }"
   ".lemma-btn { padding: 0.65rem 1rem; font-size: 0.95rem; border-radius: 0.5rem; "
   "border: 1px solid var(--border); background: var(--surface); color: var(--ink); cursor: pointer; text-decoration: none; display: inline-block; }"
   ".lemma-btn-primary { background: var(--accent); border-color: var(--accent); color: #ffffff; }"
   ".lemma-meta-row { display: flex; justify-content: space-between; align-items: baseline; flex-wrap: wrap; gap: 0.5rem; color: var(--muted); font-size: 0.9rem; margin-bottom: 0.85rem; }"
   ".lemma-list { list-style: none; padding: 0; margin: 0; display: grid; gap: 0.75rem; }"
   ".lemma-card { background: var(--surface); border: 1px solid var(--border); border-radius: 0.65rem; padding: 1rem 1.15rem; }"
   ".lemma-card-head { display: flex; align-items: baseline; gap: 0.6rem; flex-wrap: wrap; margin-bottom: 0.3rem; }"
   ".lemma-rank { font-size: 0.8rem; font-weight: 600; color: var(--muted); font-variant-numeric: tabular-nums; }"
   ".lemma-link { font-size: 1.25rem; font-weight: 700; color: var(--accent); text-decoration: none; }"
   ".lemma-link:hover { text-decoration: underline; }"
   ".lemma-pill { display: inline-block; padding: 0.12rem 0.55rem; border-radius: 999px; font-size: 0.78rem; background: var(--pill); color: var(--ink); font-weight: 500; }"
   ".lemma-pill-match { background: var(--accent-soft); color: var(--accent); }"
   ".lemma-summary { margin: 0.25rem 0 0.45rem; font-size: 0.98rem; }"
   ".lemma-forms-inline { margin: 0; color: var(--muted); font-size: 0.86rem; }"
   ".lemma-empty { background: var(--surface); border: 1px dashed var(--border); border-radius: 0.65rem; padding: 1.5rem; text-align: center; }"
   ".lemma-pagination { display: flex; justify-content: space-between; align-items: center; margin-top: 1.25rem; gap: 0.75rem; }"
   ".lemma-section { background: var(--surface); border: 1px solid var(--border); border-radius: 0.65rem; padding: 1.15rem 1.25rem; margin-top: 1rem; }"
   ".lemma-section h2 { margin: 0 0 0.75rem; font-size: 1.1rem; }"
   ".lemma-pos-group { margin-top: 0.85rem; }"
   ".lemma-pos-group:first-of-type { margin-top: 0; }"
   ".lemma-pos-heading { margin: 0 0 0.5rem; font-size: 0.9rem; text-transform: uppercase; letter-spacing: 0.04em; color: var(--muted); }"
   ".lemma-sense-list { margin: 0; padding-left: 1.25rem; display: grid; gap: 0.85rem; }"
   ".lemma-gloss { font-weight: 700; }"
   ".lemma-cue { margin: 0.2rem 0 0.35rem; color: var(--muted); font-size: 0.94rem; }"
   ".lemma-patterns { list-style: none; padding: 0; margin: 0.35rem 0 0; display: grid; gap: 0.25rem; }"
   ".lemma-pattern-pl { font-weight: 600; }"
   ".lemma-pattern-en { color: var(--muted); }"
   ".lemma-dl { display: grid; grid-template-columns: minmax(9rem, 13rem) 1fr; gap: 0.45rem 1rem; margin: 0; }"
   ".lemma-dl dt { font-weight: 600; color: var(--muted); }"
   ".lemma-dl dd { margin: 0; }"
   ".lemma-pitfall { background: var(--warn-bg); border: 1px solid var(--warn-border); border-radius: 0.65rem; padding: 1rem 1.15rem; margin-top: 1rem; }"
   ".lemma-pitfall h2 { margin: 0 0 0.35rem; font-size: 1.02rem; }"
   ".lemma-forms-table { width: 100%; border-collapse: collapse; }"
   ".lemma-forms-table th, .lemma-forms-table td { text-align: left; padding: 0.45rem 0.5rem; border-bottom: 1px solid var(--border); }"
   ".lemma-forms-table th { font-size: 0.84rem; color: var(--muted); font-weight: 600; }"
   ".lemma-connections { list-style: none; padding: 0; margin: 0.35rem 0 0; display: grid; gap: 0.5rem; }"
   ".lemma-connection-item { padding: 0.55rem 0.75rem; border-radius: 0.5rem; background: var(--bg); border: 1px solid var(--border); }"
   ".lemma-footer { margin-top: 2rem; padding-top: 1rem; border-top: 1px solid var(--border); color: var(--muted); font-size: 0.84rem; }"))

(defn- pos-label [pos]
  (get pos-labels pos (name pos)))

(defn- page-footer []
  [:footer.lemma-footer
   [:p "Original plain-English A1–B2 Polish learner explanations. Frequency rankings and top surface forms reflect everyday Polish corpus usage."]])

;; --- Catalogue Browse & Search View ---

(defn- match-badge [{:keys [match-reason matched-forms]}]
  (when match-reason
    (let [label (if (seq matched-forms)
                  (str (get match-reason-labels match-reason "Match") ": " (str/join ", " matched-forms))
                  (get match-reason-labels match-reason "Match"))]
      [:span.lemma-pill.lemma-pill-match label])))

(defn- lemma-card [{:keys [slug lemma rank summary primary-pos top-forms] :as entry}]
  [:li.lemma-card {:data-lemma-slug slug}
   [:div.lemma-card-head
    [:span.lemma-rank (str "#" rank)]
    [:a.lemma-link {:href (ui/href :lemma/profile-page {:path-params {:slug slug}})}
     lemma]
    (when primary-pos
      [:span.lemma-pill (pos-label primary-pos)])
    (match-badge entry)]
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
  (let [search-text (or query "")]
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
            (lemma-card entry))]
         [:section#lemma-empty.lemma-empty
          [:h2 "No matching lemmas found"]
          [:p (if (seq search-text)
                (str "No lemma, surface form, or English gloss in this catalogue matched \"" search-text "\". Try another spelling or browse the ranked list.")
                "The Polish lemma catalogue is currently empty.")]])
       (pagination-bar data)
       (page-footer)])))

;; --- Full Lemma Profile View ---

(defn- grammar-rows [{:keys [verb-aspect aspect-partner reflexive-note government
                             noun-gender number-note structural-note]}]
  (keep identity
        [(when verb-aspect
           ["Verb aspect" (get aspect-labels verb-aspect (name verb-aspect))])
         (when aspect-partner
           ["Aspect partner" aspect-partner])
         (when reflexive-note
           ["Reflexive się" reflexive-note])
         (when government
           ["Case / preposition government" government])
         (when noun-gender
           ["Grammatical gender" (get gender-labels noun-gender (name noun-gender))])
         (when number-note
           ["Number quirks" number-note])
         (when structural-note
           ["Grammar & structure" structural-note])]))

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

(defn- connection-item [{:keys [kind display target-lemma in-catalogue target-slug note]}]
  [:li.lemma-connection-item
   (cond-> {:data-connection-kind (name kind)
            :data-target-lemma target-lemma
            :data-in-catalogue (str (boolean in-catalogue))}
     target-slug (assoc :data-target-slug target-slug))
   [:div
    [:strong display]
    " · Target lemma: "
    [:span.lemma-pattern-pl target-lemma]
    " "
    [:span.lemma-pill (if in-catalogue "In catalogue" "Outside catalogue")]]
   (when (seq note)
     [:p.lemma-cue note])])

(defn profile-page
  "Render the public full Lemma Profile page or a clear not-found state."
  [{:keys [slug profile]}]
  [:main#app.lemma-shell
   [:style page-css]
   [:p
    [:a.lemma-btn {:href (ui/href :lemma/catalogue-page {})} "← All Polish lemmas"]]
   (if-not profile
     [:section#lemma-not-found.lemma-empty
      [:h1 "Lemma profile not found"]
      [:p (str "No active Polish lemma profile exists for \"" slug "\".")]
      [:p
       [:a.lemma-btn.lemma-btn-primary {:href (ui/href :lemma/catalogue-page {})}
        "Browse Polish lemmas"]]]
     (let [sense-groups (logic/group-senses-by-pos (:senses profile))
           g-rows (grammar-rows (:grammar profile))
           connection-groups (logic/group-connections-by-kind (:connections profile))]
       [:article#lemma-profile {:data-lemma-slug (:slug profile)}
        [:header.lemma-header
         [:div.lemma-card-head
          [:span.lemma-rank (str "Rank #" (:rank profile))]
          (for [{:keys [pos]} sense-groups]
            [:span.lemma-pill (pos-label pos)])]
         [:h1 (:lemma profile)]
         [:p#lemma-glanceable-summary.lemma-summary (:summary profile)]]

        [:section#lemma-senses.lemma-section
         [:h2 "Everyday meanings & usage"]
         (for [{:keys [pos senses]} sense-groups]
           [:div.lemma-pos-group
            [:h3.lemma-pos-heading (pos-label pos)]
            [:ol.lemma-sense-list
             (for [s senses]
               (sense-item s))]])]

        (when (seq g-rows)
          [:section#lemma-grammar.lemma-section
           [:h2 "Polish grammar essentials"]
           [:dl.lemma-dl
            (mapcat (fn [[label value]]
                      [[:dt label] [:dd value]])
                    g-rows)]])

        (when (seq (:pitfall profile))
          [:aside#lemma-pitfall.lemma-pitfall
           [:h2 "Watch out (English-speaker note)"]
           [:p (:pitfall profile)]])

        [:section#lemma-surface-forms.lemma-section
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
          [:section#lemma-connections.lemma-section
           [:h2 "Related lemmas & fixed expressions"]
           (for [{:keys [kind items]} connection-groups]
             [:div.lemma-pos-group
              [:h3.lemma-pos-heading (get connection-kind-labels kind (name kind))]
              [:ul.lemma-connections
               (for [item items]
                 (connection-item item))]])])]))
   (page-footer)])

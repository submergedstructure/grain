#!/usr/bin/env bb

(ns lemma-catalogue-validate
  "Validate curated Polish Lemma Profiles against schema, TSV grounding, zero-leakage rules,
   reflexive verb foregrounding, and cross-catalogue consistency."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.string :as str])
  (:import [java.util Locale]))

;; --- Policy Constants ---

(def valid-pos
  "Permitted learner-facing parts of speech matching app.allium."
  #{:verb :noun :adjective :adverb :preposition :pronoun
    :conjunction :particle :numeral :interjection :expression})

(def valid-aspects
  "Permitted Polish verb aspect enums."
  #{:imperfective :perfective :biaspectual})

(def valid-genders
  "Permitted Polish noun gender enums."
  #{:masculine-personal :masculine-animate :masculine-inanimate :feminine :neuter})

(def valid-connection-kinds
  "Permitted cross-Lemma connection kinds."
  #{:aspect-partner :confusable-contrast :fixed-expression})

(def valid-inflection-class-ids
  "Canonical Polish Inflection Class target identifiers matching app.lemma-service.interface.schemas."
  #{:noun-masc-personal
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
    :invariable})

(def inflecting-pos-set
  "Parts of speech that inflect in Polish and carry Inflection Guide metadata."
  #{:noun :adjective :pronoun :numeral :verb})

(def invariable-eligible-pos-set
  "Parts of speech permitted to carry the unlinked :invariable Inflection Class."
  #{:noun :adjective})

(def impersonal-invariable-verb-slugs
  "Invariable impersonal predicates tagged :verb with no conjugation class or personal Principal Parts."
  #{"można" "trzeba" "wiadomo" "widać" "warto" "słychać" "wolno"})

(def defective-classless-verb-slugs
  "Defective verbs that conjugate for person/gender but do not fit the three conjugations or core irregular tables."
  #{"powinien"})

(def invariable-numeral-slugs
  "Invariable quantifiers/numerals tagged :numeral that cannot carry :invariable and have no numeral declension table."
  #{"więcej" "mało" "pół" "mniej" "dużo" "sporo" "trochę"})

(def max-inflection-note-length
  "Maximum character length for a concise front-of-card Inflection Note."
  240)

(def inflection-metalanguage-words
  "Purely morphological/grammatical English terms allowed in Inflection Notes even if they overlap a gloss."
  #{"singular" "plural" "nominative" "genitive" "dative" "accusative" "instrumental" "locative" "vocative"
    "masculine" "feminine" "neuter" "animate" "inanimate" "personal" "non-past" "imperfective" "perfective"
    "biaspectual" "conjugation" "declension" "inflection" "inflected" "inflects" "inflecting" "declines"
    "declining" "conjugates" "conjugating" "indeclinable" "invariable" "invariant" "defective" "suppletive"
    "enclitic" "reflexive" "impersonal" "participle" "imperative" "infinitive" "conditional" "comparative"
    "superlative" "predicative" "adjectival" "collective" "ordinal" "cardinal" "fleeting" "velar" "palatal"
    "palatalizes" "palatalization" "softens" "softening" "alternates" "alternation" "alternations"
    "consonant" "consonants" "vowel" "vowels" "stem" "stems" "ending" "endings" "suffix" "prefix"
    "syllable" "syllables" "plurale" "tantum" "virile" "non-virile" "oblique" "emphatic" "unstressed"
    "stressed" "preposition" "prepositions" "verb" "verbs" "noun" "nouns" "adjective" "adjectives"
    "pronoun" "pronouns" "numeral" "numerals" "adverb" "particle" "clause" "subject" "object" "negation"
    "negative" "positive" "regular" "irregular" "uncountable" "countable" "short" "long" "hard" "soft"
    "past" "present" "future" "tense" "case" "cases" "form" "forms" "gender" "genders" "number" "person"
    "first" "second" "third" "zero" "plus" "both" "only" "also" "always" "never" "usually" "often" "rarely"
    "except" "while" "when" "with" "without" "after" "before" "across" "throughout" "from" "into" "instead"
    "unlike" "still" "even" "takes" "uses" "keeps" "stays" "adds" "drops" "shifts" "equals" "shares" "expresses"
    "follows" "agrees" "governs" "modifies" "modifying" "changes" "expands" "contracts" "retains" "inserts"
    "elides" "reverts" "becomes" "pairs" "stands" "occurs" "appears" "remains" "lacks" "same" "other"
    "every" "each" "most" "some" "many" "unique" "distinct" "identical" "unchanged" "optional" "standard"
    "formal" "informal" "colloquial" "literary" "spoken" "written" "polite" "common" "rare" "compound"
    "predicate" "modal" "auxiliary" "stative" "verbal" "passive" "active" "cluster" "clusters" "final"
    "initial" "double" "standalone" "mid-sentence" "pattern" "patterns" "family" "class" "classes"
    "direct" "indirect" "highly" "mostly" "mainly" "completely" "strictly" "sharply" "normally" "typically"
    "generally" "frequently" "sometimes" "almost" "rather" "very" "more" "less" "under" "over" "between"
    "within" "through" "about" "that" "this" "these" "those" "their" "them" "they" "have" "does"
    "itself" "masc" "neut" "pers" "inan" "anim" "instr" "inst" "impf" "perf"
    "plur" "sing" "pron" "conj" "irreg" "quantifier" "determiner" "demonstrative" "possessive"
    "interrogative" "relative" "indefinite"})

(def inflection-translation-leak-patterns
  "Regex patterns indicating an accidental English gloss or translation inside a front-of-card Inflection Note."
  [[#"=\s*['\"]" "explicit '= \"...\"' gloss"]
   [#"['\"]\s*=\s*[A-Za-z]" "explicit '\"...\" = English' gloss"]
   [#"(?i)\b(?:means|meaning|translates?\s+as|in\s+English|literally)\b" "explicit translation phrasing"]
   [#"(?i)\blit\." "literal translation abbreviation"]
   [#"\(['\"](?:to\s+)?[a-z][a-z\s/-]{2,}['\"]\)" "parenthesized English gloss"]
   [#"(?i)=\s*(?:to|a|an|the|I|you|he|she|it|we|they|my|your|his|her|our|their|not|no)\b" "inline '= English' translation"]])

(def legacy-inflection-structural-note-regex
  "Leading patterns indicating a :structural-note that still holds un-consolidated conjugation or declension text."
  #"(?i)\A(?:Present|Future|Past|Declines|Inflects|Conjugates|Regular\s+'?-|Standard\s+(?:hard|velar|soft|feminine|masculine|neuter)|Irregular\s+(?:conjugation|declension|'iść'|'być'|'dać'|'jeść'|'wiedzieć')|Consonant-(?:ending|stem)|Soft-stem|Velar-stem|Hard-stem|Fleeting\s+(?:vowel|'?-?e'?-?)|Two-form\s+core\s+declension|Case\s+forms:|Acc(?:usative)?\s+sg\s*=|Gen(?:itive)?\s+(?:sg|pl)\b|Nom(?:inative)?\s+(?:sg|pl)\b|Invariable\s+(?:impersonal|numeral|comparative)|Invariant\s+impersonal|Defective\s+modal)")

(def allowed-registers
  "Controlled vocabulary for optional non-neutral register labels."
  #{"colloquial" "formal" "literary" "specialized" "dated" "slang" "vulgar" "ironic" "regional"})

(def banned-neutral-registers
  "Neutral labels that must be omitted rather than emitted as :register."
  #{"neutral" "standard" "everyday" "general" "common" "normal"})

(def inherently-reflexive-lemmas
  "High-frequency inherently reflexive Polish verbs whose headwords display '<verb> się' while keeping a single-word slug."
  #{"dziać" "bać" "dowiedzieć" "podobać" "starać" "pojawić" "zgadzać" "zastanawiać" "zgodzić"
    "spodziewać" "opiekować" "modlić" "domyślać" "troszczyć" "uśmiechać" "zdarzać"
    "uśmiechnąć" "pojawiać" "przyglądać" "odezwać"})

(def surface-form-polish-regex
  "Permitted Polish surface form token (letters, optional hyphen, optional trailing reflexive 'się')."
  #"\A[A-Za-zĄĆĘŁŃÓŚŹŻąćęłńóśźż-]+(?:\s+się)?\z")

(def single-letter-lemmas
  "Single-letter Polish function words checked against letter-name and SI unit noise."
  #{"w" "i" "z" "o" "a" "u"})

(def ipa-char-regex
  "Unicode IPA characters banned from plain-English learner profiles."
  #"[\u0250-\u02AFˈˌːɲɕʑʂʐʈɖŋɔɛ]")

(def ipa-slash-regex
  "Slash-delimited IPA notation such as /bɨtɕ/."
  #"/(?:[^/\s]{1,24}[\u0250-\u02AFˈˌːɲɕʑʂʐʈɖŋɔɛ][^/\s]{0,24})/")

(def sentence-terminal-regex
  "Terminal punctuation expected at the end of a self-contained Example Sentence."
  #"[.!?…][\"”»’)\]]*\z")

(def standalone-sie-regex
  "Standalone Polish reflexive pronoun 'się' outside word characters."
  #"(?iu)(?<!\p{L})się(?!\p{L})")

(defn- parse-example-sentence [text]
  (if-not (and (string? text) (not (str/blank? text)))
    {:error "missing or blank Polish Example Sentence"}
    (let [parts (str/split text #"\*\*" -1)]
      (if (even? (count parts))
        {:error "unmatched '**' target Lemma marker"}
        (loop [idx 0
               segments []
               targets []]
          (if (= idx (count parts))
            {:segments segments :targets targets}
            (let [part (nth parts idx)
                  target? (odd? idx)]
              (cond
                (str/includes? part "*")
                {:error "stray '*' inside Example Sentence"}

                (and target? (str/blank? part))
                {:error "empty '**...**' target Lemma marker"}

                (and target? (not= part (str/trim part)))
                {:error "leading or trailing whitespace inside '**...**' target Lemma marker"}

                target?
                (recur (inc idx) (conj segments {:text part :target? true}) (conj targets part))

                (seq part)
                (recur (inc idx) (conj segments {:text part :target? false}) targets)

                :else
                (recur (inc idx) segments targets)))))))))

(defn- strip-example-markers [text]
  (str/replace (or text "") "**" ""))

;; --- Parsing & Helpers ---

(defn- lemma->slug [lemma]
  (let [lowered (.toLowerCase (.strip ^String (str lemma)) Locale/ROOT)
        base (str/replace lowered #"\s+się\z" "")]
    (-> base
        (str/replace #"/" "-")
        (str/replace #"\s+" "-"))))

(defn- non-blank-string? [v]
  (and (string? v) (not (str/blank? v))))

(defn- parse-args [args]
  (loop [remaining args
         opts {:ground-truth "storage/lemma-curation/kwjp100-top-1000/ground_truth.edn"
               :index "storage/lemma-curation/kwjp100-top-1000/index.edn"
               :full? false
               :check-reciprocity? false
               :allow-legacy-frequency? false
               :allow-warnings? true}]
    (if (empty? remaining)
      opts
      (let [[flag & more] remaining]
        (case flag
          "--input" (recur (rest more) (assoc opts :input (first more)))
          "--ground-truth" (recur (rest more) (assoc opts :ground-truth (first more)))
          "--index" (recur (rest more) (assoc opts :index (first more)))
          "--expected-input" (recur (rest more) (assoc opts :expected-input (first more)))
          "--full" (recur more (assoc opts :full? true :check-reciprocity? true))
          "--check-reciprocity" (recur more (assoc opts :check-reciprocity? true))
          "--allow-legacy-frequency" (recur more (assoc opts :allow-legacy-frequency? true))
          "--strict" (recur more (assoc opts :allow-warnings? false))
          (throw (ex-info (str "Unknown flag: " flag) {:flag flag})))))))

(defn- load-entries [input-path]
  (if (fs/directory? input-path)
    (->> (fs/glob input-path "*.edn")
         sort
         (mapcat #(edn/read-string (slurp (str %))))
         vec)
    (edn/read-string (slurp (str input-path)))))

;; --- Profile Validation Rules ---

(defn- validate-example-sentence [slug prefix idx reflexive? example]
  (if-not (and (map? example)
               (non-blank-string? (:polish example))
               (non-blank-string? (:english example)))
    [(str prefix " example[" idx "]: every Example Sentence needs non-blank :polish and :english")]
    (let [polish (:polish example)
          parsed (parse-example-sentence polish)
          plain (str/trim (strip-example-markers polish))
          unmarked-text (when-not (:error parsed)
                          (str/join " " (map :text (remove :target? (:segments parsed)))))]
      (cond-> []
        (:error parsed)
        (conj (str prefix " example[" idx "]: " (:error parsed) " in " (pr-str polish)))

        (and (not (:error parsed)) (empty? (:targets parsed)))
        (conj (str prefix " example[" idx "]: missing '**...**' target Lemma marker in " (pr-str polish)))

        (and (seq plain) (not (re-find sentence-terminal-regex plain)))
        (conj (str prefix " example[" idx "]: Example Sentence must end with sentence punctuation: " (pr-str polish)))

        (and reflexive?
             (not (:error parsed))
             (re-find standalone-sie-regex (or unmarked-text "")))
        (conj (str prefix " example[" idx "]: inherently reflexive verb leaves 'się' unblanked outside '**...**' in "
                   (pr-str polish)))))))

(defn- validate-sense [slug tier idx reflexive? sense]
  (let [prefix (str slug " " (name tier) "[" idx "]")]
    (into
     (cond-> []
       (not (map? sense))
       (conj (str prefix ": sense must be a map"))

       (not (contains? valid-pos (:pos sense)))
       (conj (str prefix ": invalid :pos " (pr-str (:pos sense))))

       (not (non-blank-string? (:gloss sense)))
       (conj (str prefix ": missing or blank :gloss"))

       (not (non-blank-string? (:when-to-use sense)))
       (conj (str prefix ": missing or blank :when-to-use"))

       (not (and (vector? (:patterns sense)) (<= 1 (count (:patterns sense)) 2)))
       (conj (str prefix ": :patterns must be a vector of 1 to 2 Example Sentences"))

       (and (some? (:register sense))
            (or (not (non-blank-string? (:register sense)))
                (contains? banned-neutral-registers (str/lower-case (str/trim (str (:register sense)))))
                (not (contains? allowed-registers (str/lower-case (str/trim (str (:register sense))))))))
       (conj (str prefix ": invalid :register " (pr-str (:register sense))
                  " (omit when neutral; use controlled vocabulary)")))
     (when (vector? (:patterns sense))
       (mapcat #(validate-example-sentence slug prefix %1 reflexive? %2)
               (range)
               (:patterns sense))))))

(defn- validate-grammar [slug profile]
  (let [g (:grammar profile)
        primary-pos (some-> profile :senses first :pos)]
    (cond-> []
      (not (map? g))
      (conj (str slug ": :grammar must be a map"))

      (and (map? g) (empty? (remove #(nil? (val %)) g)))
      (conj (str slug ": :grammar must include at least one non-nil field"))

      (and (some? (:verb-aspect g)) (not (contains? valid-aspects (:verb-aspect g))))
      (conj (str slug ": invalid :verb-aspect " (pr-str (:verb-aspect g))))

      (and (some? (:noun-gender g)) (not (contains? valid-genders (:noun-gender g))))
      (conj (str slug ": invalid :noun-gender " (pr-str (:noun-gender g))))

      (and (= :verb primary-pos) (nil? (:verb-aspect g)))
      (conj (str slug ": primary POS is :verb but :grammar :verb-aspect is missing"))

      (and (= :noun primary-pos) (nil? (:noun-gender g)))
      (conj (str slug ": primary POS is :noun but :grammar :noun-gender is missing"))

      (some (fn [[k v]]
              (and (contains? #{:aspect-partner :reflexive-note :government :number-note :structural-note :inflection-note} k)
                   (some? v)
                   (not (non-blank-string? v))))
            g)
      (conj (str slug ": grammar note fields must be non-blank strings when present")))))

(defn- english-candidate-words [text]
  (when (string? text)
    (->> (re-seq #"[\p{L}][\p{L}'-]{2,}" (str/lower-case text))
         (map #(str/replace % #"^'+|'+$" ""))
         (remove #(re-find #"[ąćęłńóśźż]" %))
         (filter #(>= (count %) 4))
         set)))

(defn- strip-quoted-polish [text]
  (when (string? text)
    (str/replace text #"'[^']+'" " ")))

(defn- profile-gloss-leak-terms [profile]
  (let [summary-prefix (first (str/split (str (:summary profile)) #"\s+[—–-]\s+" 2))
        gloss-texts (map strip-quoted-polish
                         (concat [summary-prefix]
                                 (map :gloss (:senses profile))
                                 (map :gloss (:extended-senses profile))))
        polish-tokens (into #{}
                            (mapcat #(re-seq #"[\p{L}]+" (str/lower-case (str %))))
                            (concat [(:slug profile) (:lemma profile)]
                                    (map :form (:surface-forms profile))
                                    (map #(strip-example-markers (:polish %))
                                         (mapcat :patterns (concat (:senses profile) (:extended-senses profile))))))
        raw-terms (into #{} (mapcat english-candidate-words) gloss-texts)]
    (set/difference raw-terms inflection-metalanguage-words polish-tokens)))

(defn- token-jaccard [a b]
  (let [ta (into #{} (re-seq #"[\p{L}0-9]+" (str/lower-case (str a))))
        tb (into #{} (re-seq #"[\p{L}0-9]+" (str/lower-case (str b))))
        union-cnt (count (set/union ta tb))]
    (if (zero? union-cnt)
      0.0
      (/ (double (count (set/intersection ta tb))) union-cnt))))

(defn- class-family-matches-pos? [class-id pos-set]
  (let [cname (name class-id)]
    (cond
      (= class-id :invariable)
      (boolean (some invariable-eligible-pos-set pos-set))

      (str/starts-with? cname "verb-")
      (contains? pos-set :verb)

      (str/starts-with? cname "noun-")
      (boolean (some #{:noun :pronoun} pos-set))

      (str/starts-with? cname "pron-")
      (contains? pos-set :pronoun)

      (str/starts-with? cname "num-")
      (contains? pos-set :numeral)

      (str/starts-with? cname "adj-")
      (boolean (some #{:adjective :noun :pronoun :numeral} pos-set))

      :else false)))

(defn- validate-inflections [slug profile]
  (let [g (:grammar profile)
        senses (:senses profile)
        core-pos-set (into #{} (map :pos) senses)
        inflecting-core-pos (set/intersection inflecting-pos-set core-pos-set)
        has-inflecting-core? (boolean (seq inflecting-core-pos))
        has-verb-core? (contains? core-pos-set :verb)
        impersonal-invar-verb? (contains? impersonal-invariable-verb-slugs slug)
        defective-verb? (contains? defective-classless-verb-slugs slug)
        invar-numeral? (and (contains? invariable-numeral-slugs slug)
                            (= #{:numeral} inflecting-core-pos))
        classless-allowed? (or impersonal-invar-verb? defective-verb? invar-numeral?)
        classes (:inflection-classes g)
        pp (:principal-parts g)
        inf-note (:inflection-note g)
        struct-note (:structural-note g)
        num-note (:number-note g)
        reflexive-lemma? (str/ends-with? (str (:lemma profile)) " się")
        leak-terms (when (non-blank-string? inf-note)
                     (set/intersection (english-candidate-words inf-note)
                                       (profile-gloss-leak-terms profile)))]
    (cond-> []
      (and (not has-inflecting-core?) (seq classes))
      (conj (str slug ": purely non-inflecting Core POS must not set :inflection-classes"))

      (and (not has-inflecting-core?) (some? pp))
      (conj (str slug ": non-verb profile must not set :principal-parts"))

      (and (not has-inflecting-core?) (non-blank-string? inf-note))
      (conj (str slug ": purely non-inflecting Core POS must not set :inflection-note"))

      (and (some? classes) (not (vector? classes)))
      (conj (str slug ": :inflection-classes must be a vector"))

      (and has-inflecting-core? (not classless-allowed?) (empty? classes))
      (conj (str slug ": inflecting Core POS " (pr-str inflecting-core-pos) " requires :inflection-classes"))

      (and classless-allowed? (seq classes))
      (conj (str slug ": classless invariable/defective lemma should omit :inflection-classes"))

      (vector? classes)
      (into
       (mapcat
        (fn [{:keys [class pos] :as entry}]
          (cond-> []
            (not (map? entry))
            (conj (str slug ": each :inflection-classes entry must be a map"))

            (not (contains? valid-inflection-class-ids class))
            (conj (str slug ": unknown Inflection Class " (pr-str class)))

            (and (some? pos) (not (contains? inflecting-pos-set pos)))
            (conj (str slug ": :inflection-classes :pos must be an inflecting POS, got " (pr-str pos)))

            (and (= :invariable class)
                 (if pos
                   (not (contains? invariable-eligible-pos-set pos))
                   (not (some invariable-eligible-pos-set core-pos-set))))
            (conj (str slug ": :invariable is only permitted for indeclinable nouns and adjectives"))

            (and (contains? valid-inflection-class-ids class)
                 (not (class-family-matches-pos? class (if pos #{pos} core-pos-set))))
            (conj (str slug ": Inflection Class " (pr-str class)
                       " does not match POS " (pr-str (or pos core-pos-set))))))
        classes))

      (and (vector? classes)
           (> (count classes) 1)
           (some #(nil? (:pos %)) classes))
      (conj (str slug ": multiple :inflection-classes entries require explicit :pos on every entry"))

      (and (vector? classes)
           (some #(> (val %) 1) (frequencies (keep :pos classes))))
      (conj (str slug ": duplicate :pos in :inflection-classes"))

      (and (some? pp) (not has-verb-core?))
      (conj (str slug ": :principal-parts requires :verb in Core Senses"))

      (and has-verb-core? (not impersonal-invar-verb?) (nil? pp))
      (conj (str slug ": verb Lemma requires :principal-parts"))

      (and impersonal-invar-verb? (some? pp))
      (conj (str slug ": invariable impersonal verb must omit :principal-parts"))

      (and (some? pp) (not (map? pp)))
      (conj (str slug ": :principal-parts must be a map"))

      (and (map? pp)
           (seq (set/difference (set (keys pp)) #{:non-past-1sg :non-past-2sg :past-3sg-masc :imperative-2sg})))
      (conj (str slug ": unknown keys in :principal-parts " (pr-str (keys pp))))

      (and (map? pp)
           (or (not (non-blank-string? (:non-past-1sg pp)))
               (not (non-blank-string? (:non-past-2sg pp)))))
      (conj (str slug ": :principal-parts requires non-blank :non-past-1sg and :non-past-2sg"))

      (and (map? pp)
           (some (fn [k] (and (contains? pp k) (some? (get pp k)) (not (non-blank-string? (get pp k)))))
                 [:past-3sg-masc :imperative-2sg]))
      (conj (str slug ": optional :principal-parts fields must be non-blank strings when present"))

      (and reflexive-lemma? (map? pp)
           (some (fn [k]
                   (when-let [v (get pp k)]
                     (not (str/includes? (str/lower-case v) "się"))))
                 [:non-past-1sg :non-past-2sg :past-3sg-masc :imperative-2sg]))
      (conj (str slug ": inherently reflexive verb :principal-parts must retain 'się' in every listed form"))

      (and has-inflecting-core? (not (non-blank-string? inf-note)))
      (conj (str slug ": inflecting Lemma requires a concise spoiler-free :inflection-note"))

      (and (non-blank-string? inf-note) (> (count inf-note) max-inflection-note-length))
      (conj (str slug ": :inflection-note exceeds " max-inflection-note-length " chars (" (count inf-note) ")"))

      (non-blank-string? inf-note)
      (into
       (keep (fn [[rx reason]]
               (when (re-find rx inf-note)
                 (str slug ": :inflection-note may leak English meaning (" reason "): " (pr-str inf-note))))
             inflection-translation-leak-patterns))

      (seq leak-terms)
      (conj (str slug ": :inflection-note overlaps own English gloss term(s) " (pr-str (vec (sort leak-terms)))
                 " in " (pr-str inf-note)))

      (and (non-blank-string? inf-note)
           (non-blank-string? struct-note)
           (>= (token-jaccard inf-note struct-note) 0.55))
      (conj (str slug ": :structural-note duplicates :inflection-note (consolidate inflection remarks)"))

      (and (non-blank-string? inf-note)
           (non-blank-string? num-note)
           (>= (token-jaccard inf-note num-note) 0.55))
      (conj (str slug ": :number-note duplicates :inflection-note (consolidate inflection remarks)"))

      (and has-inflecting-core?
           (non-blank-string? struct-note)
           (re-find legacy-inflection-structural-note-regex (str/trim struct-note)))
      (conj (str slug ": :structural-note appears to retain unconsolidated inflectional remarks: "
                 (pr-str (subs (str/trim struct-note) 0 (min 90 (count (str/trim struct-note))))))))))

(defn- validate-surface-forms [slug profile gt allow-legacy-frequency?]
  (let [sfs (:surface-forms profile)
        allowed (:allowed-forms gt)]
    (cond-> []
      (not (and (vector? sfs) (<= 1 (count sfs) 6)))
      (conj (str slug ": :surface-forms must be a vector of 1 to 6 entries"))

      (and (vector? sfs)
           (not= (count sfs) (count (distinct (map :form sfs)))))
      (conj (str slug ": duplicate :form entries in :surface-forms"))

      (vector? sfs)
      (into
       (mapcat
        (fn [{:keys [form frequency label] :as sf}]
          (let [expected-freq (get allowed form)]
            (cond-> []
              (not (non-blank-string? form))
              (conj (str slug ": blank surface form"))

              (and (non-blank-string? form)
                   (not (re-matches surface-form-polish-regex (str/trim form))))
              (conj (str slug ": surface form " (pr-str form) " must be a valid Polish inflected form"))

              (not (non-blank-string? label))
              (conj (str slug ": blank label for surface form " (pr-str form)))

              (and (contains? sf :frequency) (not allow-legacy-frequency?))
              (conj (str slug ": regenerated surface form " (pr-str form) " must omit :frequency"))

              (and (some? frequency) (not (and (integer? frequency) (>= frequency 0))))
              (conj (str slug ": invalid frequency for surface form " (pr-str form)))

              (and allowed (nil? expected-freq))
              (conj (str slug ": surface form " (pr-str form) " does not appear in TSV for this lemma"))

              (and expected-freq (some? frequency) (not= frequency expected-freq))
              (conj (str slug ": surface form " (pr-str form) " frequency " frequency
                         " does not match TSV ground truth " expected-freq)))))
        sfs)))))

(defn- validate-cumulative-coverage [slug profile gt]
  (let [cov (:cumulative-coverage profile)
        expected-cov (:cumulative-coverage gt)]
    (cond-> []
      (and (some? expected-cov) (nil? cov))
      (conj (str slug ": missing :cumulative-coverage (expected " expected-cov ")"))

      (and (some? cov) (not (and (number? cov) (<= 0.0 (double cov) 100.0))))
      (conj (str slug ": :cumulative-coverage must be a number in [0, 100], got " (pr-str cov)))

      (and (some? expected-cov) (number? cov) (> (Math/abs (- (double cov) (double expected-cov))) 0.005))
      (conj (str slug ": :cumulative-coverage " cov " does not match KWJP100 ground truth " expected-cov)))))

(defn- validate-connections [slug profile index-slugs]
  (let [conns (or (:connections profile) [])
        own-slug (lemma->slug (or (:slug profile) (:lemma profile)))]
    (cond-> []
      (not (vector? conns))
      (conj (str slug ": :connections must be a vector"))

      (vector? conns)
      (into
       (mapcat
        (fn [{:keys [kind display target-lemma in-catalogue target-slug note]}]
          (let [target-derived (when (non-blank-string? target-lemma) (lemma->slug target-lemma))
                actually-in? (contains? index-slugs target-derived)]
            (cond-> []
              (not (contains? valid-connection-kinds kind))
              (conj (str slug ": invalid connection :kind " (pr-str kind)))

              (not (non-blank-string? display))
              (conj (str slug ": blank connection :display"))

              (not (non-blank-string? target-lemma))
              (conj (str slug ": blank connection :target-lemma"))

              (not (boolean? in-catalogue))
              (conj (str slug ": connection :in-catalogue must be boolean"))

              (or (= own-slug target-slug) (= own-slug target-derived))
              (conj (str slug ": self-referential connection targeting " (pr-str target-lemma)))

              (and (some? note) (not (non-blank-string? note)))
              (conj (str slug ": connection :note must be non-blank when present"))

              (and (seq index-slugs) (not= in-catalogue actually-in?))
              (conj (str slug ": connection to " (pr-str target-lemma)
                         " has :in-catalogue " in-catalogue " but index membership is " actually-in?))

              (and in-catalogue (not= target-slug target-derived))
              (conj (str slug ": in-catalogue connection to " (pr-str target-lemma)
                         " must have :target-slug " (pr-str target-derived)
                         ", got " (pr-str target-slug)))

              (and (false? in-catalogue) (some? target-slug))
              (conj (str slug ": out-of-catalogue connection to " (pr-str target-lemma)
                         " must not set :target-slug")))))
        conns)))))

(defn- validate-leakage-and-noise [slug profile]
  (let [all-text (pr-str profile)
        lower-text (str/lower-case all-text)
        glosses (map #(str/lower-case (str (:gloss %)))
                     (concat (:senses profile) (:extended-senses profile)))
        core-glosses (set (map #(str/lower-case (str/trim (str (:gloss %)))) (:senses profile)))
        ext-glosses (set (map #(str/lower-case (str/trim (str (:gloss %)))) (:extended-senses profile)))
        dup-glosses (set/intersection core-glosses ext-glosses)]
    (cond-> []
      (or (re-find ipa-char-regex all-text) (re-find ipa-slash-regex all-text))
      (conj (str slug ": detected IPA notation or phonetic characters"))

      (str/includes? lower-text "freedict")
      (conj (str slug ": detected FreeDict reference"))

      (and (= "jak" (:lemma profile)) (str/includes? lower-text "yak"))
      (conj (str slug ": disallowed homograph noise ('yak') on 'jak'"))

      (and (contains? single-letter-lemmas (:lemma profile))
           (some #(re-find #"\b(?:letter|watt|ampere|ohm|si unit|alphabet)\b" %) glosses))
      (conj (str slug ": disallowed single-letter/unit-abbreviation noise in glosses"))

      (seq dup-glosses)
      (conj (str slug ": duplicate glosses across Core and Extended Senses: " (pr-str dup-glosses))))))

(defn- validate-reflexive-foregrounding [slug profile]
  (when (contains? inherently-reflexive-lemmas slug)
    (let [expected-headword (str slug " się")
          summary (str/lower-case (str (:summary profile)))
          ref-note (str/lower-case (str (get-in profile [:grammar :reflexive-note])))
          core-targets (mapcat #(mapcat (fn [ex] (:targets (parse-example-sentence (:polish ex))))
                                        (:patterns %))
                               (:senses profile))
          patterns (str/lower-case (str/join " " core-targets))]
      (cond-> []
        (not= expected-headword (:lemma profile))
        (conj (str slug ": inherently reflexive verb must display :lemma " (pr-str expected-headword)
                   ", got " (pr-str (:lemma profile))))

        (not (str/includes? summary "się"))
        (conj (str slug ": inherently reflexive verb must foreground 'się' in :summary"))

        (not (str/includes? ref-note "się"))
        (conj (str slug ": inherently reflexive verb must explain 'się' in :grammar :reflexive-note"))

        (not (re-find standalone-sie-regex patterns))
        (conj (str slug ": inherently reflexive verb must include 'się' inside marked Core Sense Example Sentence spans"))))))

(defn- validate-profile [profile ground-truth index-slugs allow-legacy-frequency?]
  (let [slug (:slug profile)
        gt (get ground-truth slug)
        senses (:senses profile)
        ext-senses (or (:extended-senses profile) [])]
    (vec
     (concat
      (cond-> []
        (not (map? profile))
        (conj "Profile entry must be a map")

        (not (non-blank-string? slug))
        (conj "Missing or blank :slug")

        (and (non-blank-string? slug) (nil? gt))
        (conj (str slug ": slug not found in ground truth"))

        (and gt (not (contains? #{(:lemma gt) (str (:lemma gt) " się")} (:lemma profile))))
        (conj (str slug ": :lemma " (pr-str (:lemma profile))
                   " does not match ground-truth headword " (pr-str (:lemma gt))
                   " (or reflexive '" (:lemma gt) " się')"))

        (and gt (not= (:rank profile) (:rank gt)))
        (conj (str slug ": :rank " (pr-str (:rank profile))
                   " does not match ground-truth rank " (pr-str (:rank gt))))

        (not (non-blank-string? (:summary profile)))
        (conj (str slug ": missing or blank :summary"))

        (not (and (vector? senses) (seq senses)))
        (conj (str slug ": :senses must be a non-empty vector"))

        (and (contains? profile :extended-senses) (not (vector? (:extended-senses profile))))
        (conj (str slug ": :extended-senses must be a vector when present"))

        (and (some? (:pitfall profile)) (not (non-blank-string? (:pitfall profile))))
        (conj (str slug ": :pitfall must be nil or a non-blank string")))
      (when (vector? senses)
        (mapcat #(validate-sense slug :senses %1 (str/ends-with? (str (:lemma profile)) " się") %2) (range) senses))
      (when (vector? ext-senses)
        (mapcat #(validate-sense slug :extended-senses %1 (str/ends-with? (str (:lemma profile)) " się") %2) (range) ext-senses))
      (validate-grammar slug profile)
      (validate-inflections slug profile)
      (validate-surface-forms slug profile gt allow-legacy-frequency?)
      (validate-cumulative-coverage slug profile gt)
      (validate-connections slug profile index-slugs)
      (validate-leakage-and-noise slug profile)
      (validate-reflexive-foregrounding slug profile)))))

;; --- Cross-Catalogue Checks ---

(defn- aspect-reciprocity-issues [entries]
  (let [by-slug (into {} (map (juxt :slug identity)) entries)
        slug-set (set (keys by-slug))]
    (vec
     (for [{:keys [slug lemma connections]} entries
           {:keys [kind target-slug target-lemma in-catalogue]} connections
           :when (and (= :aspect-partner kind) in-catalogue (contains? slug-set target-slug))
           :let [target-profile (get by-slug target-slug)
                 back-link? (some #(and (= :aspect-partner (:kind %))
                                        (= slug (:target-slug %)))
                                  (:connections target-profile))]
           :when (not back-link?)]
       {:from-slug slug
        :from-lemma lemma
        :to-slug target-slug
        :to-lemma target-lemma}))))

(defn- coverage-errors [entries expected-slugs]
  (let [actual-slugs (map :slug entries)
        dups (->> (frequencies actual-slugs)
                  (keep (fn [[s n]] (when (> n 1) (str "Duplicate slug: " s " (" n "x)")))))
        actual-set (set actual-slugs)
        missing (sort (set/difference expected-slugs actual-set))
        extra (sort (set/difference actual-set expected-slugs))]
    (cond-> (vec dups)
      (seq missing) (conj (str "Missing " (count missing) " expected slug(s): "
                               (str/join ", " (take 20 missing))))
      (seq extra) (conj (str "Unexpected " (count extra) " extra slug(s): "
                             (str/join ", " (take 20 extra)))))))

(defn- cumulative-coverage-monotonicity-errors [entries]
  (let [with-cov (->> entries
                      (filter #(and (number? (:rank %)) (number? (:cumulative-coverage %))))
                      (sort-by (juxt :rank :slug)))]
    (vec
     (keep (fn [[a b]]
             (when (< (double (:cumulative-coverage b)) (double (:cumulative-coverage a)))
               (str "Non-monotonic :cumulative-coverage: #" (:rank a) " " (:slug a)
                    " (" (:cumulative-coverage a) "%) > #" (:rank b) " " (:slug b)
                    " (" (:cumulative-coverage b) "%)")))
           (partition 2 1 with-cov)))))

;; --- Main Entrypoint ---

(defn -main [& args]
  (let [{:keys [input ground-truth index expected-input full? check-reciprocity? allow-legacy-frequency?]} (parse-args args)
        _ (when-not input
            (throw (ex-info "Usage: bb scripts/lemma_catalogue_validate.bb --input PATH [--expected-input PATH] [--full]" {})))
        gt (edn/read-string (slurp ground-truth))
        idx (edn/read-string (slurp index))
        index-slugs (set (map :slug (:lemmas idx)))
        entries (load-entries input)
        expected-slugs (cond
                         expected-input (set (map :slug (edn/read-string (slurp expected-input))))
                         full? index-slugs
                         :else nil)
        cov-errors (if expected-slugs (coverage-errors entries expected-slugs) [])
        mono-errors (cumulative-coverage-monotonicity-errors entries)
        profile-errors (vec (mapcat #(validate-profile % gt index-slugs allow-legacy-frequency?) entries))
        recip-issues (if check-reciprocity? (aspect-reciprocity-issues entries) [])
        recip-errors (mapv (fn [{:keys [from-slug to-slug]}]
                             (str "Asymmetric aspect-partner link: " from-slug " -> " to-slug
                                  " (missing reciprocal :aspect-partner on " to-slug ")"))
                           recip-issues)
        all-errors (vec (concat cov-errors mono-errors profile-errors (when full? recip-errors)))
        ext-count (count (filter #(seq (:extended-senses %)) entries))
        conn-count (reduce + 0 (map #(count (:connections %)) entries))
        inf-class-count (count (filter #(seq (get-in % [:grammar :inflection-classes])) entries))
        pp-count (count (filter #(some? (get-in % [:grammar :principal-parts])) entries))
        inf-note-count (count (filter #(non-blank-string? (get-in % [:grammar :inflection-note])) entries))]
    (println (format "Validated %d profiles (%d with Extended Senses, %d total connections, %d classified, %d with Principal Parts, %d with Inflection Notes)."
                     (count entries) ext-count conn-count inf-class-count pp-count inf-note-count))
    (when (and check-reciprocity? (not full?) (seq recip-errors))
      (println (format "Reciprocity audit found %d asymmetric aspect-partner link(s):" (count recip-errors)))
      (doseq [e (take 50 recip-errors)]
        (println "  WARN:" e)))
    (if (seq all-errors)
      (do
        (println (format "FAIL: %d validation error(s) found:" (count all-errors)))
        (doseq [e (take 80 all-errors)]
          (println "  ERROR:" e))
        (when (> (count all-errors) 80)
          (println (format "  ... and %d more errors." (- (count all-errors) 80))))
        (System/exit 1))
      (do
        (println "OK: all lemma catalogue validation checks passed.")
        (System/exit 0)))))

(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))

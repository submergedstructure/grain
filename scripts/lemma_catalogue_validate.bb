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

(def allowed-registers
  "Controlled vocabulary for optional non-neutral register labels."
  #{"colloquial" "formal" "literary" "specialized" "dated" "slang" "vulgar" "ironic" "regional"})

(def banned-neutral-registers
  "Neutral labels that must be omitted rather than emitted as :register."
  #{"neutral" "standard" "everyday" "general" "common" "normal"})

(def inherently-reflexive-lemmas
  "High-frequency inherently reflexive Polish verbs whose headwords display '<verb> się' while keeping a single-word slug."
  #{"dziać" "bać" "dowiedzieć" "podobać" "starać" "pojawić" "zgadzać" "zastanawiać" "zgodzić"
    "spodziewać" "opiekować" "modlić" "domyślać" "troszczyć" "uśmiechać" "zdarzać"})

(def single-letter-lemmas
  "Single-letter Polish function words checked against letter-name and SI unit noise."
  #{"w" "i" "z" "o" "a" "u"})

(def ipa-char-regex
  "Unicode IPA characters banned from plain-English learner profiles."
  #"[\u0250-\u02AFˈˌːɲɕʑʂʐʈɖŋɔɛ]")

(def ipa-slash-regex
  "Slash-delimited IPA notation such as /bɨtɕ/."
  #"/(?:[^/\s]{1,24}[\u0250-\u02AFˈˌːɲɕʑʂʐʈɖŋɔɛ][^/\s]{0,24})/")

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
         opts {:ground-truth "storage/lemma-curation/top-1000/ground_truth.edn"
               :index "storage/lemma-curation/top-1000/index.edn"
               :full? false
               :check-reciprocity? false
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

(defn- validate-sense [slug tier idx sense]
  (let [prefix (str slug " " (name tier) "[" idx "]")]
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
      (conj (str prefix ": :patterns must be a vector of 1 to 2 usage patterns"))

      (and (vector? (:patterns sense))
           (some #(not (and (map? %)
                            (non-blank-string? (:polish %))
                            (non-blank-string? (:english %))))
                 (:patterns sense)))
      (conj (str prefix ": every usage pattern needs non-blank :polish and :english"))

      (and (some? (:register sense))
           (or (not (non-blank-string? (:register sense)))
               (contains? banned-neutral-registers (str/lower-case (str/trim (str (:register sense)))))
               (not (contains? allowed-registers (str/lower-case (str/trim (str (:register sense))))))))
      (conj (str prefix ": invalid :register " (pr-str (:register sense))
                 " (omit when neutral; use controlled vocabulary)")))))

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
              (and (contains? #{:aspect-partner :reflexive-note :government :number-note :structural-note} k)
                   (some? v)
                   (not (non-blank-string? v))))
            g)
      (conj (str slug ": grammar note fields must be non-blank strings when present")))))

(defn- validate-surface-forms [slug profile gt]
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
        (fn [{:keys [form frequency label]}]
          (let [expected-freq (get allowed form)]
            (cond-> []
              (not (non-blank-string? form))
              (conj (str slug ": blank surface form"))

              (not (non-blank-string? label))
              (conj (str slug ": blank label for surface form " (pr-str form)))

              (not (and (integer? frequency) (>= frequency 0)))
              (conj (str slug ": invalid frequency for surface form " (pr-str form)))

              (and allowed (nil? expected-freq))
              (conj (str slug ": surface form " (pr-str form) " does not appear in TSV for this lemma"))

              (and expected-freq (not= frequency expected-freq))
              (conj (str slug ": surface form " (pr-str form) " frequency " frequency
                         " does not match TSV ground truth " expected-freq)))))
        sfs)))))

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
          patterns (str/lower-case
                    (str/join " " (mapcat #(map :polish (:patterns %))
                                          (concat (:senses profile) (:extended-senses profile)))))]
      (cond-> []
        (not= expected-headword (:lemma profile))
        (conj (str slug ": inherently reflexive verb must display :lemma " (pr-str expected-headword)
                   ", got " (pr-str (:lemma profile))))

        (not (str/includes? summary "się"))
        (conj (str slug ": inherently reflexive verb must foreground 'się' in :summary"))

        (not (str/includes? ref-note "się"))
        (conj (str slug ": inherently reflexive verb must explain 'się' in :grammar :reflexive-note"))

        (not (str/includes? patterns "się"))
        (conj (str slug ": inherently reflexive verb must include 'się' in usage patterns"))))))

(defn- validate-profile [profile ground-truth index-slugs]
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
        (conj (str slug ": slug not found in TSV ground truth"))

        (and gt (not (contains? #{(:lemma gt) (str (:lemma gt) " się")} (:lemma profile))))
        (conj (str slug ": :lemma " (pr-str (:lemma profile))
                   " does not match TSV headword " (pr-str (:lemma gt))
                   " (or reflexive '" (:lemma gt) " się')"))

        (and gt (not= (:rank profile) (:rank gt)))
        (conj (str slug ": :rank " (pr-str (:rank profile))
                   " does not match TSV rank " (pr-str (:rank gt))))

        (not (non-blank-string? (:summary profile)))
        (conj (str slug ": missing or blank :summary"))

        (not (and (vector? senses) (seq senses)))
        (conj (str slug ": :senses must be a non-empty vector"))

        (and (contains? profile :extended-senses) (not (vector? (:extended-senses profile))))
        (conj (str slug ": :extended-senses must be a vector when present"))

        (and (some? (:pitfall profile)) (not (non-blank-string? (:pitfall profile))))
        (conj (str slug ": :pitfall must be nil or a non-blank string")))
      (when (vector? senses)
        (mapcat #(validate-sense slug :senses %1 %2) (range) senses))
      (when (vector? ext-senses)
        (mapcat #(validate-sense slug :extended-senses %1 %2) (range) ext-senses))
      (validate-grammar slug profile)
      (validate-surface-forms slug profile gt)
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

;; --- Main Entrypoint ---

(defn -main [& args]
  (let [{:keys [input ground-truth index expected-input full? check-reciprocity?]} (parse-args args)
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
        profile-errors (vec (mapcat #(validate-profile % gt index-slugs) entries))
        recip-issues (if check-reciprocity? (aspect-reciprocity-issues entries) [])
        recip-errors (mapv (fn [{:keys [from-slug to-slug]}]
                             (str "Asymmetric aspect-partner link: " from-slug " -> " to-slug
                                  " (missing reciprocal :aspect-partner on " to-slug ")"))
                           recip-issues)
        all-errors (vec (concat cov-errors profile-errors (when full? recip-errors)))
        ext-count (count (filter #(seq (:extended-senses %)) entries))
        conn-count (reduce + 0 (map #(count (:connections %)) entries))]
    (println (format "Validated %d profiles (%d with Extended Senses, %d total connections)."
                     (count entries) ext-count conn-count))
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

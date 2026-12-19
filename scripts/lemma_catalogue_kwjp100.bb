#!/usr/bin/env bb

(ns lemma-catalogue-kwjp100
  "Compute the dispersion-weighted, fikcja-up-weighted KWJP100 Top-1,000 Polish Lemma ranking
   and per-rank cumulative corpus coverage, preserve curated kept profiles, archive retired
   profiles (and optionally their .wav Pronunciation Clips), and prepare 3-pass curation batch
   inputs for newly entering Lemmas.

   Source corpus: KWJP100 (Corpus of Contemporary Polish, 2011-2020, IPI PAN), CC-BY 4.0
   https://github.com/ipipan/kwjp100-varia"
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pp]
            [clojure.set :as set]
            [clojure.string :as str])
  (:import [java.util Locale]
           [java.util.zip GZIPInputStream]))

;; --- Locked KWJP100 Calibration Configuration ---

(def default-kwjp-dir
  "Default directory holding downloaded kwjp100-slowa-lemma-{fikcja,fakt,publicystyka}.csv.gz files."
  "storage/lemma-curation/kwjp100-source")

(def default-existing-catalogue
  "Current live top-1,000 Polish Lemma catalogue EDN."
  "components/lemma-service/resources/lemma-service/top_1000_catalogue.edn")

(def default-out-dir
  "Resumable curation workspace for KWJP100 top-1,000 regeneration."
  "storage/lemma-curation/kwjp100-top-1000")

(def default-archive-dir
  "Committed archive directory for retired curated profiles and .wav Pronunciation Clips."
  "archive/lemma-catalogue")

(def default-audio-dir
  "Live classpath directory holding active Lemma .wav Pronunciation Clips."
  "components/lemma-service/resources/lemma-service/audio")

(def genre-weights
  "Locked KWJP100 subcorpus weights preserving everyday conversational Polish register."
  {"fikcja" 0.60
   "fakt" 0.20
   "publicystyka" 0.20})

(def excluded-pos-tags
  "Non-word, abbreviation, foreign, fragment, and Morfeusz clitic tags excluded from ranking."
  #{"interp" "dig" "sym" "romandig" "brev" "xxs" "xxx" "frag" "numcomp" "aglt"})

(def denominator-excluded-pos-tags
  "Non-word and Morfeusz split-clitic tags excluded from the running word-token denominator."
  #{"interp" "dig" "sym" "aglt"})

(def valid-single-letter-lemmas
  "Legitimate single-letter Polish function words permitted in the top-1,000 catalogue."
  #{"w" "i" "z" "o" "a" "u"})

(def proper-noun-whitelist
  "Proper nouns explicitly approved for inclusion during operator calibration."
  #{"Polska" "Polak"})

(def lemma-merge-map
  "Morfeusz lemma merges aligning KWJP100 headwords with learner-facing Polish Lemmas."
  {"siebie" "się"})

(def excluded-morfeusz-lemmas
  "Morfeusz adverbial splits already covered under their parent lemmas (ten/to, sam)."
  #{"tym" "samo"})

(def inherently-reflexive-slugs
  "Inherently reflexive verbs displaying '<verb> się' as their headword and spoken audio text."
  #{"dziać" "bać" "dowiedzieć" "podobać" "starać" "pojawić" "zgadzać" "zastanawiać" "zgodzić"
    "spodziewać" "opiekować" "modlić" "domyślać" "troszczyć" "uśmiechać" "zdarzać"
    "uśmiechnąć" "pojawiać" "przyglądać" "odezwać"})

(def pilot-candidate-slugs
  "20 diverse newly entering calibration lemmas spanning nouns, verbs, reflexives, adjectives, adverbs, prepositions, particles, numerals, and proper-noun whitelist."
  ["polska" "polak" "wszyscy" "dłoń" "pewien"
   "temu" "ruszyć" "wokół" "rodzic" "powoli"
   "uśmiechnąć" "pojawiać" "spodziewać" "zdarzać" "odezwać"
   "przyglądać" "niewiele" "akurat" "dwadzieścia" "kawa"])

;; --- CLI Parsing ---

(defn- parse-args [args]
  (loop [remaining args
         opts {:kwjp-dir default-kwjp-dir
               :existing default-existing-catalogue
               :out-dir default-out-dir
               :archive-dir default-archive-dir
               :audio-dir default-audio-dir
               :limit 1000
               :batch-size 25
               :write-archive? false
               :archive-audio? false}]
    (if (empty? remaining)
      opts
      (let [[flag & more] remaining]
        (case flag
          "--kwjp-dir" (recur (rest more) (assoc opts :kwjp-dir (first more)))
          "--existing" (recur (rest more) (assoc opts :existing (first more)))
          "--out-dir" (recur (rest more) (assoc opts :out-dir (first more)))
          "--archive-dir" (recur (rest more) (assoc opts :archive-dir (first more)))
          "--audio-dir" (recur (rest more) (assoc opts :audio-dir (first more)))
          "--limit" (recur (rest more) (assoc opts :limit (parse-long (first more))))
          "--batch-size" (recur (rest more) (assoc opts :batch-size (parse-long (first more))))
          "--write-archive" (recur more (assoc opts :write-archive? true))
          "--archive-audio" (recur more (assoc opts :archive-audio? true :write-archive? true))
          (throw (ex-info (str "Unknown flag: " flag) {:flag flag})))))))

;; --- KWJP100 Parsing & Ranking ---

(defn- lemma->slug [lemma]
  (let [lowered (.toLowerCase (.strip ^String (str lemma)) Locale/ROOT)
        base (str/replace lowered #"\s+się\z" "")]
    (-> base
        (str/replace #"/" "-")
        (str/replace #"\s+" "-"))))

(defn- round-2 [x]
  (/ (double (Math/round (* 100.0 (double x)))) 100.0))

(defn- read-kwjp-subcorpus [kwjp-dir sub]
  (let [path (str (fs/path kwjp-dir (str "kwjp100-slowa-lemma-" sub ".csv.gz")))]
    (when-not (fs/exists? path)
      (throw (ex-info (str "Missing KWJP100 source file: " path) {:path path})))
    (with-open [r (io/reader (GZIPInputStream. (io/input-stream path)))]
      (let [rows (doall
                  (for [line (rest (line-seq r))
                        :when (not (str/blank? line))
                        :let [parts (str/split line #",")
                              n (count parts)
                              lemma (str/join "," (subvec parts 0 (- n 8)))
                              pos (nth parts (- n 8))
                              freq (parse-double (nth parts (- n 7)))
                              arf (parse-double (nth parts (- n 5)))]]
                    {:lemma lemma :pos pos :freq freq :arf arf}))
            word-total (reduce + 0.0
                               (map :freq (remove #(contains? denominator-excluded-pos-tags (:pos %)) rows)))
            by-lemma (reduce
                      (fn [acc {:keys [lemma pos freq arf]}]
                        (let [target (get lemma-merge-map lemma lemma)
                              whitelisted? (contains? proper-noun-whitelist target)]
                          (if (or (contains? excluded-pos-tags pos)
                                  (contains? excluded-morfeusz-lemmas target)
                                  (not (or whitelisted? (re-matches #"[a-ząćęłńóśźż]+" target)))
                                  (and (= 1 (count target))
                                       (not (contains? valid-single-letter-lemmas target))))
                            acc
                            (update acc target
                                    (fn [prev]
                                      (let [p (or prev {:freq 0.0 :arf 0.0 :pos-freqs {}})]
                                        (-> p
                                            (update :freq + freq)
                                            (update :arf + arf)
                                            (update-in [:pos-freqs pos] (fnil + 0.0) freq))))))))
                      {}
                      rows)]
        {:sub sub :word-total word-total :lemmas by-lemma}))))

(defn- compute-ranked-lemmas [kwjp-dir limit]
  (let [subs (into {} (map (fn [sub] [sub (read-kwjp-subcorpus kwjp-dir sub)])) (keys genre-weights))
        all-lemmas (reduce set/union (map #(set (keys (:lemmas %))) (vals subs)))
        scored
        (->> all-lemmas
             (map (fn [lemma]
                    (let [norm (fn [sub k]
                                 (let [{:keys [word-total lemmas]} (get subs sub)]
                                   (/ (get-in lemmas [lemma k] 0.0) word-total)))
                          weighted-arf (reduce + 0.0 (map (fn [[sub w]] (* w (norm sub :arf))) genre-weights))
                          token-share (reduce + 0.0 (map (fn [[sub w]] (* w (norm sub :freq))) genre-weights))
                          pos-freqs (apply merge-with + (map #(get-in % [:lemmas lemma :pos-freqs] {}) (vals subs)))
                          dominant-pos (key (apply max-key val pos-freqs))]
                      {:lemma lemma
                       :slug (lemma->slug lemma)
                       :arf-score weighted-arf
                       :token-share token-share
                       :dominant-pos dominant-pos
                       :all-pos (vec (sort (keys pos-freqs)))})))
             (sort-by (juxt (comp - :arf-score) :lemma))
             (take limit)
             vec)
        cum-shares (rest (reductions + 0.0 (map :token-share scored)))]
    (mapv (fn [idx entry cum-share]
            (let [slug (:slug entry)
                  cov (round-2 (* 100.0 cum-share))]
              (-> entry
                  (assoc :rank (inc idx)
                         :cumulative-coverage cov
                         :inherently-reflexive? (contains? inherently-reflexive-slugs slug))
                  (dissoc :arf-score :token-share))))
          (range)
          scored
          cum-shares)))

;; --- Profile Normalization & Archiving ---

(defn- strip-surface-form-frequency [profile]
  (update profile :surface-forms
          (fn [sfs]
            (mapv #(select-keys % [:form :label]) sfs))))

(defn- normalize-connections [profile index-slugs]
  (let [own-slug (:slug profile)
        cleaned (->> (or (:connections profile) [])
                     (remove (fn [{:keys [target-slug target-lemma]}]
                               (or (= own-slug target-slug)
                                   (= own-slug (lemma->slug target-lemma)))))
                     (mapv (fn [{:keys [target-lemma] :as conn}]
                             (let [derived (lemma->slug target-lemma)
                                   in-cat? (contains? index-slugs derived)]
                               (if in-cat?
                                 (assoc conn :in-catalogue true :target-slug derived)
                                 (-> conn
                                     (assoc :in-catalogue false)
                                     (dissoc :target-slug)))))))]
    (cond-> (assoc profile :connections cleaned)
      (nil? (:extended-senses profile)) (assoc :extended-senses []))))

(defn- update-kept-profile [existing-profile ranked-entry index-slugs]
  (-> existing-profile
      (assoc :rank (:rank ranked-entry)
             :cumulative-coverage (:cumulative-coverage ranked-entry))
      strip-surface-form-frequency
      (normalize-connections index-slugs)))

(defn- write-edn! [path data]
  (fs/create-dirs (fs/parent path))
  (spit (str path)
        (with-out-str
          (binding [pp/*print-right-margin* 100]
            (pp/pprint data)))))

(defn- build-calibration-report [ranked existing-by-slug kept new-entries retired]
  (let [cov-at (fn [r] (:cumulative-coverage (nth ranked (dec r))))
        risers (->> kept
                    (map (fn [p]
                           (let [old-r (:rank (get existing-by-slug (:slug p)))]
                             {:slug (:slug p) :lemma (:lemma p) :old old-r :new (:rank p) :delta (- old-r (:rank p))})))
                    (sort-by (comp - :delta))
                    (take 20))
        fallers (->> kept
                     (map (fn [p]
                            (let [old-r (:rank (get existing-by-slug (:slug p)))]
                              {:slug (:slug p) :lemma (:lemma p) :old old-r :new (:rank p) :delta (- old-r (:rank p))})))
                     (sort-by :delta)
                     (take 20))]
    (str
     "# KWJP100 Top-1,000 Calibration Report\n\n"
     "- **Source:** KWJP100 (2011–2020, IPI PAN, CC-BY 4.0)\n"
     "- **Weights:** 60% `fikcja` / 20% `fakt` / 20% `publicystyka` (normalized `ARF`)\n"
     "- **Exclusions:** `interp`, `dig`, `sym`, `romandig`, `brev`, `xxs`, `xxx`, `frag`, `numcomp`, `aglt`; proper nouns except `Polska`, `Polak`; Morfeusz splits `tym`, `samo`; merged `siebie -> się`\n"
     (format "- **Counts:** %d total (%d kept, %d newly entering, %d retired)\n"
             (count ranked) (count kept) (count new-entries) (count retired))
     (format "- **Cumulative Coverage:** Top 10 = %.2f%% | Top 100 = %.2f%% | Top 250 = %.2f%% | Top 500 = %.2f%% | Top 1,000 = %.2f%%\n\n"
             (cov-at 10) (cov-at 100) (cov-at 250) (cov-at 500) (cov-at 1000))
     "## Top 20 Risers\n"
     (str/join "\n" (map #(format "- `%s`: #%d -> #%d (+%d)" (:lemma %) (:old %) (:new %) (:delta %)) risers))
     "\n\n## Top 20 Fallers\n"
     (str/join "\n" (map #(format "- `%s`: #%d -> #%d (%d)" (:lemma %) (:old %) (:new %) (:delta %)) fallers))
     "\n\n## Newly Entering (" (count new-entries) ")\n"
     (str/join ", " (map #(format "#%d `%s`" (:rank %) (:lemma %)) new-entries))
     "\n\n## Retired (" (count retired) ")\n"
     (str/join ", " (map #(format "old #%d `%s`" (:rank %) (:lemma %)) retired))
     "\n")))

;; --- Main Entrypoint ---

(defn -main [& args]
  (let [{:keys [kwjp-dir existing out-dir archive-dir audio-dir limit batch-size write-archive? archive-audio?]} (parse-args args)
        ranked (compute-ranked-lemmas kwjp-dir limit)
        index-slugs (set (map :slug ranked))
        existing-profiles (edn/read-string (slurp existing))
        existing-by-slug (into {} (map (juxt :slug identity)) existing-profiles)
        kept (->> ranked
                  (keep (fn [entry]
                          (when-let [prev (get existing-by-slug (:slug entry))]
                            (update-kept-profile prev entry index-slugs))))
                  (sort-by :rank)
                  vec)
        new-entries (->> ranked
                         (remove #(contains? existing-by-slug (:slug %)))
                         vec)
        retired (->> existing-profiles
                     (remove #(contains? index-slugs (:slug %)))
                     (mapv strip-surface-form-frequency)
                     (sort-by :rank)
                     vec)
        index {:source "KWJP100"
               :weights genre-weights
               :start-rank 1
               :end-rank limit
               :count (count ranked)
               :lemmas (mapv #(select-keys % [:rank :lemma :slug :cumulative-coverage :dominant-pos :inherently-reflexive?]) ranked)}
        ground-truth (into (sorted-map) (map (juxt :slug identity)) ranked)
        batches (vec (partition-all batch-size new-entries))
        new-by-slug (into {} (map (juxt :slug identity)) new-entries)
        pilot-entries (vec (keep #(get new-by-slug %) pilot-candidate-slugs))]
    (fs/create-dirs (fs/path out-dir "inputs"))
    (fs/create-dirs (fs/path out-dir "pass1"))
    (fs/create-dirs (fs/path out-dir "pass2"))
    (fs/create-dirs (fs/path out-dir "pass3"))
    (fs/create-dirs (fs/path out-dir "pilot"))
    (write-edn! (fs/path out-dir "index.edn") index)
    (write-edn! (fs/path out-dir "ground_truth.edn") ground-truth)
    (write-edn! (fs/path out-dir "kept_profiles.edn") kept)
    (write-edn! (fs/path out-dir "retired_profiles.edn") retired)
    (write-edn! (fs/path out-dir "new_entries.edn") new-entries)
    (write-edn! (fs/path out-dir "pilot" "input.edn") pilot-entries)
    (doseq [[idx batch] (map-indexed vector batches)]
      (write-edn! (fs/path out-dir "inputs" (format "batch-%02d.edn" (inc idx))) (vec batch)))
    (spit (str (fs/path out-dir "calibration_report.md"))
          (build-calibration-report ranked existing-by-slug kept new-entries retired))
    (when write-archive?
      (fs/create-dirs archive-dir)
      (write-edn! (fs/path archive-dir "retired_profiles.edn") retired)
      (println (format "Wrote %d retired profiles -> %s/retired_profiles.edn" (count retired) archive-dir)))
    (when archive-audio?
      (let [archive-audio-dir (fs/path archive-dir "audio")
            moved (atom 0)]
        (fs/create-dirs archive-audio-dir)
        (doseq [{:keys [slug]} retired]
          (let [src (fs/path audio-dir (str slug ".wav"))
                dst (fs/path archive-audio-dir (str slug ".wav"))]
            (when (fs/exists? src)
              (fs/move src dst {:replace-existing true})
              (swap! moved inc))))
        (println (format "Archived %d retired .wav clips -> %s" @moved archive-audio-dir))))
    (println (format "KWJP100 Top-%d prepared: %d kept, %d newly entering (%d batches of up to %d + %d pilot), %d retired."
                     limit (count kept) (count new-entries) (count batches) batch-size (count pilot-entries) (count retired)))
    (println (format "Coverage: Top 100 = %.2f%%, Top 500 = %.2f%%, Top 1,000 = %.2f%%"
                     (:cumulative-coverage (nth ranked 99))
                     (:cumulative-coverage (nth ranked 499))
                     (:cumulative-coverage (nth ranked 999))))))

(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))

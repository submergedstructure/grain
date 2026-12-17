#!/usr/bin/env bb

(ns lemma-catalogue-prepare
  "Prepare clean TSV-grounded batch inputs and pilot calibration files for 3-pass Polish Lemma curation.
   Discards FreeDict columns completely and computes exact corpus Surface Form frequencies."
  (:require [babashka.fs :as fs]
            [clojure.pprint :as pp]
            [clojure.string :as str])
  (:import [java.util Locale]))

;; --- CLI Parsing ---

(def default-tsv-path
  "Default source TSV for top Polish lemmas."
  "/Users/jamiep/Documents/subtlex/outputs/top-5000-lemmas/top_5000_lemmas.tsv")

(def default-out-dir
  "Default checkpoint workspace directory for top-1,000 curation."
  "storage/lemma-curation/top-1000")

(def pilot-lemmas
  "25 diverse calibration lemmas spanning function words, verbs, aspect pairs, reflexives, nouns, adjectives, and ranks 1-1000."
  ["być" "nie" "w" "się" "on"
   "mieć" "ten" "ty" "jak" "wiedzieć"
   "pan" "mój" "człowiek" "zrobić" "robić"
   "znać" "wziąć" "brać" "drzwi" "bać"
   "pies" "starać" "okno" "stół" "spotykać"])

(defn- parse-args [args]
  (loop [remaining args
         opts {:tsv default-tsv-path
               :start-rank 1
               :end-rank 1000
               :batch-size 25
               :out-dir default-out-dir
               :min-form-pct 0.5}]
    (if (empty? remaining)
      opts
      (let [[flag val & more] remaining]
        (case flag
          "--tsv" (recur more (assoc opts :tsv val))
          "--start-rank" (recur more (assoc opts :start-rank (parse-long val)))
          "--end-rank" (recur more (assoc opts :end-rank (parse-long val)))
          "--batch-size" (recur more (assoc opts :batch-size (parse-long val)))
          "--out-dir" (recur more (assoc opts :out-dir val))
          "--min-form-pct" (recur more (assoc opts :min-form-pct (parse-double val)))
          (throw (ex-info (str "Unknown flag: " flag) {:flag flag})))))))

;; --- TSV Parsing & Surface Form Grounding ---

(defn- lemma->slug [lemma]
  (-> (.toLowerCase (.strip ^String (str lemma)) Locale/ROOT)
      (str/replace #"/" "-")
      (str/replace #"\s+" "-")))

(defn- parse-surface-forms [occ-str forms-str]
  (let [occ (parse-double occ-str)]
    (->> (str/split (or forms-str "") #",\s*")
         (keep (fn [token]
                 (when-let [[_ form pct-str] (re-matches #"([^:]+):([0-9.]+)%" (str/trim token))]
                   (let [pct (parse-double pct-str)
                         freq (max 1 (Math/round (* occ (/ pct 100.0))))]
                     {:form form
                      :frequency freq
                      :pct pct}))))
         vec)))

(defn- select-candidate-forms [all-forms min-pct]
  (let [kept (->> all-forms
                  (filter #(>= (:pct %) min-pct))
                  (take 6)
                  vec)]
    (if (seq kept)
      kept
      (vec (take 1 all-forms)))))

(defn- parse-tsv-rows [tsv-path start-rank end-rank min-pct]
  (let [lines (str/split-lines (slurp tsv-path))
        header (str/split (first lines) #"\t")]
    (->> (rest lines)
         (remove str/blank?)
         (map #(zipmap header (str/split % #"\t" -1)))
         (map (fn [row]
                (let [rank (parse-long (get row "rank"))
                      lemma (str/trim (get row "lemma"))
                      slug (lemma->slug lemma)
                      all-forms (parse-surface-forms (get row "combined_occurrences")
                                                     (get row "surface_forms_equal_avg_pct"))
                      candidate-forms (select-candidate-forms all-forms min-pct)]
                  {:rank rank
                   :lemma lemma
                   :slug slug
                   :dominant-pos (str/trim (get row "dominant_pos"))
                   :all-pos (vec (remove str/blank? (str/split (get row "all_pos") #",")))
                   :combined-occurrences (Math/round (parse-double (get row "combined_occurrences")))
                   :surface-forms (mapv #(select-keys % [:form :frequency :pct]) candidate-forms)
                   :allowed-forms (into {} (map (juxt :form :frequency)) all-forms)})))
         (filter #(<= start-rank (:rank %) end-rank))
         (sort-by :rank)
         vec)))

(defn- write-edn! [path data]
  (fs/create-dirs (fs/parent path))
  (spit (str path)
        (with-out-str
          (binding [pp/*print-right-margin* 100]
            (pp/pprint data)))))

;; --- Main Entrypoint ---

(defn -main [& args]
  (let [{:keys [tsv start-rank end-rank batch-size out-dir min-form-pct]} (parse-args args)
        rows (parse-tsv-rows tsv start-rank end-rank min-form-pct)
        index {:start-rank start-rank
               :end-rank end-rank
               :count (count rows)
               :lemmas (mapv #(select-keys % [:rank :lemma :slug :dominant-pos]) rows)}
        ground-truth (into (sorted-map) (map (juxt :slug identity)) rows)
        batches (vec (partition-all batch-size rows))
        inputs-dir (fs/path out-dir "inputs")
        pilot-dir (fs/path out-dir "pilot")
        by-lemma (into {} (map (juxt :lemma identity)) rows)]
    (fs/create-dirs inputs-dir)
    (fs/create-dirs (fs/path out-dir "pass1"))
    (fs/create-dirs (fs/path out-dir "pass2"))
    (fs/create-dirs (fs/path out-dir "pass3"))
    (fs/create-dirs pilot-dir)
    (write-edn! (fs/path out-dir "index.edn") index)
    (write-edn! (fs/path out-dir "ground_truth.edn") ground-truth)
    (doseq [[idx batch] (map-indexed vector batches)]
      (let [batch-id (format "batch-%02d.edn" (inc idx))
            clean-batch (mapv #(dissoc % :allowed-forms) batch)]
        (write-edn! (fs/path inputs-dir batch-id) clean-batch)))
    (let [pilot-entries (->> pilot-lemmas
                             (keep #(get by-lemma %))
                             (mapv #(dissoc % :allowed-forms)))]
      (when (seq pilot-entries)
        (write-edn! (fs/path pilot-dir "input.edn") pilot-entries)))
    (println (format "Prepared %d lemmas (ranks %d-%d) into %d batches of up to %d under %s"
                     (count rows) start-rank end-rank (count batches) batch-size out-dir))
    (println (format "Pilot input written with %d diverse calibration lemmas."
                     (count (keep #(get by-lemma %) pilot-lemmas))))))

(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))

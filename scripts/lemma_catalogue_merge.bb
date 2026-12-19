#!/usr/bin/env bb

(ns lemma-catalogue-merge
  "Inspect checkpoint progress, audit cross-catalogue reciprocity, and merge verified Pass 3 batches
   into the live Polish Lemma catalogue EDN."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.pprint :as pp]
            [clojure.string :as str])
  (:import [java.util Locale]))

;; --- CLI Parsing ---

(defn- parse-args [args]
  (loop [remaining args
         opts {:work-dir "storage/lemma-curation/kwjp100-top-1000"
               :out "components/lemma-service/resources/lemma-service/top_1000_catalogue.edn"
               :kept-profiles nil
               :status? false
               :audit-reciprocity? false
               :normalize-links? true}]
    (if (empty? remaining)
      opts
      (let [[flag & more] remaining]
        (case flag
          "--work-dir" (recur (rest more) (assoc opts :work-dir (first more)))
          "--pass-dir" (recur (rest more) (assoc opts :pass-dir (first more)))
          "--kept-profiles" (recur (rest more) (assoc opts :kept-profiles (first more)))
          "--out" (recur (rest more) (assoc opts :out (first more)))
          "--status" (recur more (assoc opts :status? true))
          "--audit-reciprocity" (recur more (assoc opts :audit-reciprocity? true))
          "--no-normalize-links" (recur more (assoc opts :normalize-links? false))
          (throw (ex-info (str "Unknown flag: " flag) {:flag flag})))))))

;; --- Normalization & Reciprocity Audit ---

(defn- lemma->slug [lemma]
  (let [lowered (.toLowerCase (.strip ^String (str lemma)) Locale/ROOT)
        base (str/replace lowered #"\s+się\z" "")]
    (-> base
        (str/replace #"/" "-")
        (str/replace #"\s+" "-"))))

(defn- normalize-profile-links [profile index-slugs lemma-by-slug]
  (let [own-slug (:slug profile)
        cleaned-conns
        (->> (or (:connections profile) [])
             (remove (fn [{:keys [target-slug target-lemma]}]
                       (or (= own-slug target-slug)
                           (= own-slug (lemma->slug target-lemma)))))
             (mapv (fn [{:keys [target-lemma] :as conn}]
                     (let [derived (lemma->slug target-lemma)
                           in-cat? (contains? index-slugs derived)]
                       (if in-cat?
                         (assoc conn
                                :in-catalogue true
                                :target-slug derived
                                :target-lemma (get lemma-by-slug derived target-lemma))
                         (-> conn
                             (assoc :in-catalogue false)
                             (dissoc :target-slug)))))))]
    (cond-> (-> profile
                (assoc :connections cleaned-conns)
                (update :surface-forms (fn [sfs] (mapv #(select-keys % [:form :label]) sfs))))
      (nil? (:extended-senses profile)) (assoc :extended-senses []))))

(defn- load-batch-dir [dir]
  (->> (fs/glob dir "batch-*.edn")
       sort
       (mapcat #(edn/read-string (slurp (str %))))
       (sort-by :rank)
       vec))

(defn- load-combined-entries [work-dir source-dir kept-profiles-opt]
  (let [kept-path (or kept-profiles-opt
                      (let [default-kept (fs/path work-dir "kept_profiles.edn")]
                        (when (fs/exists? default-kept) (str default-kept))))
        kept (if kept-path (edn/read-string (slurp kept-path)) [])
        curated (load-batch-dir source-dir)
        by-slug (merge (into {} (map (juxt :slug identity)) kept)
                       (into {} (map (juxt :slug identity)) curated))]
    (->> (vals by-slug)
         (sort-by :rank)
         vec)))

(defn- print-status! [work-dir]
  (let [input-files (sort (map fs/file-name (fs/glob (fs/path work-dir "inputs") "batch-*.edn")))]
    (println (format "Checkpoint status for %s (%d batches):" work-dir (count input-files)))
    (doseq [stage ["pass1" "pass2" "pass3"]]
      (let [present (set (map fs/file-name (fs/glob (fs/path work-dir stage) "batch-*.edn")))
            missing (remove present input-files)]
        (println (format "  %-6s: %d / %d complete%s"
                         stage (count present) (count input-files)
                         (if (seq missing)
                           (str " (missing: " (str/join ", " (take 8 missing))
                                (when (> (count missing) 8) "...") ")")
                           "")))))))

(defn- print-reciprocity-audit! [entries index-slugs]
  (let [lemma-by-slug (into {} (map (juxt :slug :lemma)) entries)
        normalized (mapv #(normalize-profile-links % index-slugs lemma-by-slug) entries)
        by-slug (into {} (map (juxt :slug identity)) normalized)
        missing-back
        (for [{:keys [slug lemma rank grammar connections]} normalized
              {:keys [kind target-slug target-lemma in-catalogue]} connections
              :when (and (= :aspect-partner kind) in-catalogue (contains? by-slug target-slug))
              :let [target (get by-slug target-slug)
                    has-back? (some #(and (= :aspect-partner (:kind %))
                                          (= slug (:target-slug %)))
                                    (:connections target))]
              :when (not has-back?)]
          {:missing-on-slug target-slug
           :missing-on-rank (:rank target)
           :should-link-to-slug slug
           :should-link-to-lemma lemma
           :from-rank rank
           :from-aspect (:verb-aspect grammar)})]
    (println (format "Reciprocity audit across %d profiles: %d one-sided aspect-partner link(s)."
                     (count normalized) (count missing-back)))
    (doseq [[batch-num items] (sort-by key (group-by #(inc (quot (dec (:missing-on-rank %)) 25)) missing-back))]
      (println (format "  batch-%02d: %s"
                       batch-num
                       (str/join "; " (map #(str (:missing-on-slug %) " <- " (:should-link-to-slug %)) items)))))))

;; --- Main Entrypoint ---

(defn -main [& args]
  (let [{:keys [work-dir pass-dir kept-profiles out status? audit-reciprocity? normalize-links?]} (parse-args args)
        source-dir (or pass-dir (str (fs/path work-dir "pass3")))
        idx (edn/read-string (slurp (str (fs/path work-dir "index.edn"))))
        index-slugs (set (map :slug (:lemmas idx)))]
    (cond
      status?
      (print-status! work-dir)

      audit-reciprocity?
      (print-reciprocity-audit! (load-combined-entries work-dir source-dir kept-profiles) index-slugs)

      :else
      (let [entries (load-combined-entries work-dir source-dir kept-profiles)
            lemma-by-slug (into {} (map (juxt :slug :lemma)) entries)
            merged (if normalize-links?
                     (mapv #(normalize-profile-links % index-slugs lemma-by-slug) entries)
                     entries)]
        (fs/create-dirs (fs/parent out))
        (spit out
              (with-out-str
                (binding [pp/*print-right-margin* 100]
                  (pp/pprint merged))))
        (println (format "Merged %d profiles from %s -> %s" (count merged) source-dir out))))))

(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))

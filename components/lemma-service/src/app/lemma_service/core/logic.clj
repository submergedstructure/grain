(ns app.lemma-service.core.logic
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [malli.core :as m]
            [malli.error :as me]
            [open-spaced-repetition.cljc-fsrs.card :as fsrs-card]
            [open-spaced-repetition.cljc-fsrs.core :as fsrs]
            [open-spaced-repetition.cljc-fsrs.parameters :as fsrs-params]
            [app.lemma-service.core.events :as events]
            [app.lemma-service.interface.schemas :as s])
  (:import java.io.ByteArrayInputStream
           java.io.ByteArrayOutputStream
           java.net.URLDecoder
           java.net.URLEncoder
           java.nio.charset.StandardCharsets
           java.security.MessageDigest
           java.text.Normalizer
           java.text.Normalizer$Form
           java.time.Instant
           java.util.Arrays
           java.util.Locale
           java.util.UUID))

;; --- Text Normalization & Slugs ---

(def default-page-size
  "Default number of Lemma entries per browse or search page."
  50)

(defn fold-polish
  "Normalize Polish or English text for case- and diacritic-insensitive lookup."
  [text]
  (when (string? text)
    (let [lowered (.toLowerCase (.strip ^String text) Locale/ROOT)
          unstroked (-> lowered
                        (str/replace "ł" "l")
                        (str/replace "ß" "ss"))
          decomposed (Normalizer/normalize unstroked Normalizer$Form/NFD)
          stripped (str/replace decomposed #"\p{InCombiningDiacriticalMarks}+" "")]
      (-> stripped
          (str/replace #"\s+" " ")
          str/trim))))

(defn lemma->slug
  "Derive a deterministic stable single-word URL slug from a Polish Lemma headword."
  [lemma]
  (let [lowered (.toLowerCase (.strip ^String (str lemma)) Locale/ROOT)
        base (str/replace lowered #"\s+się\z" "")]
    (-> base
        (str/replace #"/" "-")
        (str/replace #"\s+" "-"))))

(defn slug-tag
  "Build the Grain UUID event tag identifying a Lemma Profile by slug."
  [slug]
  [:lemma (UUID/nameUUIDFromBytes (.getBytes ^String slug StandardCharsets/UTF_8))])

(defn slug-dom-id
  "Derive a deterministic ASCII-safe DOM ID token from a Lemma Profile slug."
  [slug]
  (str (second (slug-tag (str slug)))))

(defn disambiguate-slugs
  "Assign unique deterministic slugs across a sequence of profile maps sorted by rank."
  [profiles]
  (let [ordered (sort-by (juxt :rank :lemma) profiles)]
    (first
     (reduce
      (fn [[acc counts] profile]
        (let [base (or (:slug profile) (lemma->slug (:lemma profile)))
              seen (get counts base 0)
              resolved (if (zero? seen) base (str base "-" (inc seen)))]
          [(conj acc (assoc profile :slug resolved))
           (assoc counts base (inc seen))]))
      [[] {}]
      ordered))))

;; --- Pronunciation Clip Assets & HTTP Media Responses ---

(defn encode-path-segment
  "Percent-encode a UTF-8 URL path segment without turning spaces into plus signs."
  [segment]
  (-> (URLEncoder/encode (str segment) StandardCharsets/UTF_8)
      (str/replace "+" "%20")))

(defn decode-slug-param
  "Safely decode and NFC-normalize a URL slug path parameter, returning nil when invalid."
  [raw-slug]
  (when (and (string? raw-slug) (seq raw-slug))
    (try
      (let [decoded (if (str/includes? raw-slug "%")
                      (URLDecoder/decode (str/replace raw-slug "+" "%2B") StandardCharsets/UTF_8)
                      raw-slug)
            normalized (Normalizer/normalize decoded Normalizer$Form/NFC)]
        (when (and (re-matches #"\A[^\s/\\]{1,120}\z" normalized)
                   (not= "." normalized)
                   (not= ".." normalized)
                   (not (str/includes? normalized "..")))
          normalized))
      (catch IllegalArgumentException _ nil))))

(defn pronunciation-clip-path
  "Build the dedicated public HTTP audio path for a Lemma Profile slug."
  [slug]
  (str "/lemmas/" (encode-path-segment slug) "/audio"))

(defn pronunciation-clip-resource-path
  "Return the classpath resource path for a Lemma slug's WAV Pronunciation Clip, or nil if unsafe."
  [slug]
  (when-let [safe-slug (decode-slug-param slug)]
    (str "lemma-service/audio/" safe-slug ".wav")))

(defn pronunciation-clip-resource
  "Resolve the classpath resource URL for a Lemma slug's Pronunciation Clip, or nil when absent."
  [slug]
  (when-let [path (pronunciation-clip-resource-path slug)]
    (io/resource path)))

(defn pronunciation-clip-available?
  "Return true when a Pronunciation Clip asset exists for the given Lemma slug."
  [slug]
  (boolean (pronunciation-clip-resource slug)))

(defn attach-pronunciation-clip
  "Annotate a Lemma view or query entry map with Pronunciation Clip availability and URL."
  [entry]
  (when entry
    (let [available? (pronunciation-clip-available? (:slug entry))]
      (cond-> (assoc entry :has-pronunciation-clip available?)
        available? (assoc :pronunciation-clip-url (pronunciation-clip-path (:slug entry)))
        (not available?) (dissoc :pronunciation-clip-url)))))

(defn read-resource-bytes
  "Read the full byte array of a classpath resource URL."
  [resource]
  (when resource
    (with-open [in (io/input-stream resource)
                out (ByteArrayOutputStream.)]
      (io/copy in out)
      (.toByteArray out))))

(defn- header-value [headers target]
  (let [needle (str/lower-case target)]
    (some (fn [[k v]]
            (when (= needle (str/lower-case (name k)))
              v))
          headers)))

(defn- sha256-hex [^bytes data]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256") data)]
    (apply str (map #(format "%02x" (bit-and 0xff %)) digest))))

(defn parse-byte-range
  "Parse a single RFC 9110 HTTP Range header value against total-length bytes."
  [range-header total-length]
  (when (and (string? range-header)
             (str/starts-with? (str/lower-case (str/trim range-header)) "bytes="))
    (let [spec (str/trim (subs (str/trim range-header) 6))]
      (when-not (str/includes? spec ",")
        (if-let [[_ start-s end-s] (re-matches #"\A(\d*)-(\d*)\z" spec)]
          (cond
            (or (<= total-length 0) (and (str/blank? start-s) (str/blank? end-s)))
            {:unsatisfiable true}

            (str/blank? start-s)
            (let [suffix (parse-long end-s)]
              (if (or (nil? suffix) (<= suffix 0))
                {:unsatisfiable true}
                {:start (max 0 (- total-length suffix))
                 :end (dec total-length)}))

            :else
            (let [start (parse-long start-s)
                  end (if (str/blank? end-s)
                        (dec total-length)
                        (parse-long end-s))]
              (if (or (nil? start) (nil? end) (>= start total-length) (> start end))
                {:unsatisfiable true}
                {:start start
                 :end (min end (dec total-length))})))
          {:unsatisfiable true})))))

(defn- etag-matches? [if-none-match etag]
  (when (and (string? if-none-match) (seq if-none-match))
    (let [tokens (map str/trim (str/split if-none-match #","))]
      (boolean (some #(or (= "*" %) (= etag %) (= (str "W/" etag) %)) tokens)))))

(defn audio-clip-response
  "Build a cross-device HTTP audio/wav response with byte-range, HEAD and ETag support."
  [{:keys [request-method headers]} clip-bytes]
  (let [head? (= :head request-method)]
    (if-not clip-bytes
      {:status 404
       :headers {"Content-Type" "text/plain; charset=utf-8"
                 "Cache-Control" "no-store"}
       :body (if head? "" "Pronunciation clip not found.")}
      (let [^bytes data clip-bytes
            total (alength data)
            etag (str "\"" (subs (sha256-hex data) 0 24) "\"")
            range-header (header-value headers "range")
            if-none-match (header-value headers "if-none-match")
            parsed-range (parse-byte-range range-header total)
            base-headers {"Content-Type" "audio/wav"
                          "Accept-Ranges" "bytes"
                          "Cache-Control" "no-cache"
                          "ETag" etag}]
        (cond
          (:unsatisfiable parsed-range)
          {:status 416
           :headers {"Content-Range" (str "bytes */" total)
                     "Accept-Ranges" "bytes"
                     "Cache-Control" "no-cache"
                     "Content-Length" "0"}
           :body ""}

          parsed-range
          (let [{:keys [start end]} parsed-range
                length (inc (- end start))
                slice (Arrays/copyOfRange data (int start) (int (inc end)))]
            {:status 206
             :headers (assoc base-headers
                             "Content-Range" (str "bytes " start "-" end "/" total)
                             "Content-Length" (str length)
                             "Vary" "Range")
             :body (if head? "" (ByteArrayInputStream. slice))})

          (etag-matches? if-none-match etag)
          {:status 304
           :headers {"ETag" etag
                     "Cache-Control" "no-cache"
                     "Accept-Ranges" "bytes"}
           :body ""}

          :else
          {:status 200
           :headers (assoc base-headers "Content-Length" (str total))
           :body (if head? "" (ByteArrayInputStream. data))})))))

;; --- Projection Folding & Events ---

(defn build-search-text
  "Build a compact diacritic-folded search text covering headword, slug, Surface Forms, and Core and Extended Sense glosses."
  [{:keys [slug lemma senses extended-senses surface-forms]}]
  (->> (concat
        [lemma slug]
        (map :form surface-forms)
        (map :gloss senses)
        (map :gloss extended-senses))
       (keep fold-polish)
       (remove str/blank?)
       distinct
       (str/join " ")))

(defn profile-state
  "Pure keyed read-model reducer folding lemma publication and retirement events."
  [state event]
  (assoc
   (case (:event/type event)
     :lemma/profile-published
     (let [connections (vec (or (:connections event) []))
           extended-senses (vec (or (:extended-senses event) []))
           base (cond-> {:slug (:slug event)
                         :lemma (:lemma event)
                         :rank (:rank event)
                         :summary (:summary event)
                         :senses (vec (:senses event))
                         :extended-senses extended-senses
                         :grammar (:grammar event)
                         :surface-forms (vec (:surface-forms event))
                         :connections connections
                         :active true
                         :folded-lemma (fold-polish (:lemma event))
                         :search-text (build-search-text event)}
                  (some? (:pitfall event)) (assoc :pitfall (:pitfall event)))]
       base)

     :lemma/profile-retired
     (assoc state :active false))
   :revision (:event/id event)))

(defn clean-profile-payload
  "Strip command envelope keys and normalize optional collections for event emission."
  [command]
  (cond-> (select-keys command [:slug :lemma :rank :summary :senses :grammar :surface-forms])
    (some? (:pitfall command)) (assoc :pitfall (:pitfall command))
    (contains? command :extended-senses) (assoc :extended-senses (vec (or (:extended-senses command) [])))
    (contains? command :connections) (assoc :connections (vec (or (:connections command) [])))))

(defn transition
  "Build an event-store command result with CAS protection on the Lemma Profile's revision."
  [state event-type body]
  (let [tag (slug-tag (:slug body))]
    {:command-result/events [(es/->event {:type event-type :tags #{tag} :body body})]
     :command-result/cas {:types events/types :tags #{tag} :reverse? true :limit 1
                          :predicate-fn (fn [history]
                                          (= (:revision state)
                                             (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}}))

;; --- Search Matching & Ranking ---

(defn- gloss-segments [gloss]
  (->> (str/split (or (fold-polish gloss) "") #"[,;/()]")
       (map str/trim)
       (remove str/blank?)))

(defn- gloss-words [gloss]
  (->> (str/split (or (fold-polish gloss) "") #"[^a-z0-9'-]+")
       (remove str/blank?)))

(defn- gloss-match-kind [folded-q q-len senses]
  (let [glosses (map :gloss senses)]
    (cond
      (some (fn [g]
              (or (some #(= folded-q %) (gloss-segments g))
                  (some #(= folded-q %) (gloss-words g))))
            glosses)
      :exact

      (and (>= q-len 3)
           (or (some (fn [g]
                       (some #(str/starts-with? % folded-q) (gloss-words g)))
                     glosses)
               (some #(str/includes? (fold-polish %) folded-q) glosses)))
      :partial

      :else nil)))

(defn reflexive-query-stem
  "Strip a standalone trailing or leading 'sie' particle from a folded multi-word query."
  [folded-q]
  (when (and (string? folded-q) (str/includes? folded-q " "))
    (let [tokens (str/split folded-q #" ")]
      (when (>= (count tokens) 2)
        (cond
          (= "sie" (peek tokens))
          (let [stem (str/join " " (pop tokens))]
            (when (seq stem) stem))

          (= "sie" (first tokens))
          (let [stem (str/join " " (subvec tokens 1))]
            (when (seq stem) stem))

          :else nil)))))

(defn- verb-profile? [profile]
  (boolean
   (or (some #(= :verb (:pos %)) (:senses profile))
       (some #(= :verb (:pos %)) (:extended-senses profile))
       (some? (get-in profile [:grammar :verb-aspect]))
       (seq (get-in profile [:grammar :reflexive-note])))))

(defn match-profile
  "Evaluate whether a folded query matches a Lemma Profile and compute its ranking tier."
  [folded-q profile]
  (when (and (seq folded-q) (:active profile))
    (let [q-len (count folded-q)
          folded-lemma (:folded-lemma profile)
          verb? (verb-profile? profile)
          lemma-stem (when verb? (reflexive-query-stem folded-lemma))
          surface-forms (:surface-forms profile)
          folded-forms (mapv (fn [sf] (assoc sf :folded (fold-polish (:form sf)))) surface-forms)
          exact-forms (vec (keep #(when (= folded-q (:folded %)) (:form %)) folded-forms))
          prefix-forms (when (>= q-len 2)
                         (vec (keep #(when (str/starts-with? (:folded %) folded-q) (:form %)) folded-forms)))
          substr-forms (when (>= q-len 3)
                         (vec (keep #(when (str/includes? (:folded %) folded-q) (:form %)) folded-forms)))
          reflexive-stem (when verb? (reflexive-query-stem folded-q))
          stem-len (count (or reflexive-stem ""))
          lemma-exact? (= folded-q folded-lemma)
          lemma-stem-exact? (and (some? lemma-stem) (= folded-q lemma-stem))
          stem-exact-lemma? (and (some? reflexive-stem)
                                 (or (= reflexive-stem folded-lemma)
                                     (and (some? lemma-stem) (= reflexive-stem lemma-stem))))
          stem-exact-forms (when reflexive-stem
                             (vec (keep #(when (= reflexive-stem (:folded %)) (:form %)) folded-forms)))
          lemma-prefix? (and (>= q-len 2)
                             (or (str/starts-with? folded-lemma folded-q)
                                 (and (some? lemma-stem) (str/starts-with? lemma-stem folded-q))))
          stem-prefix-lemma? (and (some? reflexive-stem) (>= stem-len 2)
                                  (or (str/starts-with? folded-lemma reflexive-stem)
                                      (and (some? lemma-stem) (str/starts-with? lemma-stem reflexive-stem))))
          stem-prefix-forms (when (and reflexive-stem (>= stem-len 2))
                              (vec (keep #(when (str/starts-with? (:folded %) reflexive-stem) (:form %)) folded-forms)))
          core-gloss-match (gloss-match-kind folded-q q-len (:senses profile))
          extended-gloss-match (gloss-match-kind folded-q q-len (:extended-senses profile))
          lemma-substr? (and (>= q-len 3) (str/includes? folded-lemma folded-q))
          [tier reason matched-forms]
          (cond
            lemma-exact? [0 :exact-lemma exact-forms]
            lemma-stem-exact? [1 :exact-lemma exact-forms]
            stem-exact-lemma? [1 :exact-lemma (or (seq stem-exact-forms) exact-forms)]
            (seq exact-forms) [2 :exact-surface-form exact-forms]
            (seq stem-exact-forms) [2 :exact-surface-form stem-exact-forms]
            lemma-prefix? [3 :lemma-prefix (or prefix-forms [])]
            stem-prefix-lemma? [3 :lemma-prefix (or stem-prefix-forms [])]
            (seq prefix-forms) [4 :surface-form-prefix prefix-forms]
            (seq stem-prefix-forms) [4 :surface-form-prefix stem-prefix-forms]
            (= :exact core-gloss-match) [5 :english-gloss []]
            (= :partial core-gloss-match) [6 :english-gloss []]
            (= :exact extended-gloss-match) [7 :extended-english-gloss []]
            (= :partial extended-gloss-match) [8 :extended-english-gloss []]
            (or lemma-substr? (seq substr-forms)) [9 :substring (or substr-forms [])]
            :else nil)]
      (when (some? tier)
        {:tier tier
         :reason reason
         :matched-forms (vec matched-forms)
         :profile profile}))))

(defn glanceable-entry
  "Project a full Lemma Profile into its compact glanceable summary for browse and search lists."
  ([profile] (glanceable-entry profile nil nil))
  ([profile match-reason matched-forms]
   (attach-pronunciation-clip
    (cond-> {:slug (:slug profile)
             :lemma (:lemma profile)
             :rank (:rank profile)
             :summary (:summary profile)
             :primary-pos (some-> profile :senses first :pos)
             :top-forms (vec (take 4 (map :form (:surface-forms profile))))}
      match-reason (assoc :match-reason match-reason)
      (seq matched-forms) (assoc :matched-forms (vec (distinct matched-forms)))))))

(defn paginate-entries
  "Slice an ordered sequence of entries into a bounded page result map."
  [entries page limit]
  (let [safe-limit (max 1 (min 100 (or limit default-page-size)))
        total (count entries)
        total-pages (max 1 (long (Math/ceil (/ (double total) safe-limit))))
        safe-page (min total-pages (max 1 (or page 1)))
        offset (* (dec safe-page) safe-limit)
        page-items (vec (take safe-limit (drop offset entries)))]
    {:entries page-items
     :total total
     :total-pages total-pages
     :page safe-page
     :page-size safe-limit}))

(defn rank-search-matches
  "Match, rank and paginate Lemma Profiles for a learner lookup query."
  [raw-query profiles page limit]
  (let [folded-q (fold-polish raw-query)
        matches (->> profiles
                     (keep #(match-profile folded-q %))
                     (sort-by (fn [{:keys [tier profile]}]
                                [tier (:rank profile) (:slug profile)]))
                     (mapv (fn [{:keys [reason matched-forms profile]}]
                             (glanceable-entry profile reason matched-forms))))]
    (assoc (paginate-entries matches page limit)
           :query (str/trim (or raw-query "")))))

(defn browse-page-result
  "Convert a keyed read-model page into a glanceable browse result map."
  [{:keys [entries total total-pages page page-size]}]
  {:entries (mapv #(glanceable-entry (:value %)) entries)
   :total total
   :total-pages (max 1 (or total-pages 1))
   :page (or page 1)
   :page-size (or page-size default-page-size)
   :query ""})

;; --- Profile Grouping & Presentation Helpers ---

(defn group-senses-by-pos
  "Group ordered learner senses by part of speech while preserving first-seen POS priority."
  [senses]
  (let [pos-order (reduce (fn [order {:keys [pos]}]
                            (if (some #{pos} order) order (conj order pos)))
                          []
                          senses)
        grouped (group-by :pos senses)]
    (mapv (fn [pos] {:pos pos :senses (vec (get grouped pos))}) pos-order)))

(defn group-connections-by-kind
  "Group structured cross-Lemma connections by kind in learner display order."
  [connections]
  (let [grouped (group-by :kind connections)]
    (->> [:aspect-partner :confusable-contrast :fixed-expression]
         (keep (fn [kind]
                 (when-let [items (seq (get grouped kind))]
                   {:kind kind :items (vec items)})))
         vec)))

(defn safe-return-path
  "Validate an optional internal relative path for returning to a host view."
  [path]
  (when (string? path)
    (let [trimmed (str/trim path)]
      (when (and (str/starts-with? trimmed "/")
                 (not (str/starts-with? trimmed "//"))
                 (not (re-find #"[\r\n]" trimmed)))
        trimmed))))

(defn self-connection?
  "Return true when a cross-Lemma connection targets the owning Lemma Profile itself."
  [{:keys [slug lemma]} {:keys [target-slug target-lemma]}]
  (let [own-slug (or (when (seq slug) slug)
                     (when (seq lemma) (lemma->slug lemma)))
        resolved-slug (or (when (seq target-slug) target-slug)
                          (when (seq target-lemma) (lemma->slug target-lemma)))]
    (boolean (and (seq own-slug)
                  (seq resolved-slug)
                  (= own-slug resolved-slug)))))

(defn self-referential-connections
  "Return any connections on a Lemma Profile that target the profile itself."
  [{:keys [slug lemma connections] :as profile}]
  (vec
   (for [{:keys [display target-lemma target-slug] :as conn} connections
         :when (self-connection? profile conn)]
     (cond-> {:slug (or slug (when (seq lemma) (lemma->slug lemma)))
              :display display
              :target-lemma target-lemma
              :self-connection true}
       (seq target-slug) (assoc :target-slug target-slug)))))

(defn resolve-connections
  "Resolve each cross-Lemma connection live against currently active catalogue profiles, excluding self-links."
  ([connections lookup-active-profile]
   (resolve-connections connections lookup-active-profile nil))
  ([connections lookup-active-profile current-slug]
   (mapv (fn [{:keys [target-lemma target-slug] :as conn}]
           (let [resolved (or (when (seq target-slug)
                                (lookup-active-profile target-slug))
                              (when (seq target-lemma)
                                (lookup-active-profile (lemma->slug target-lemma))))
                 self-target? (and (seq current-slug)
                                   (or (and resolved (= current-slug (:slug resolved)))
                                       (self-connection? {:slug current-slug} conn)))]
             (if (and resolved (not self-target?))
               (assoc conn
                      :in-catalogue true
                      :target-slug (:slug resolved)
                      :target-lemma (:lemma resolved))
               (-> conn
                   (assoc :in-catalogue false)
                   (dissoc :target-slug)))))
         (or connections []))))

(def ^:private glance-aspect-labels
  {:imperfective "Imperfective verb"
   :perfective "Perfective verb"
   :biaspectual "Biaspectual verb"})

(def ^:private glance-gender-labels
  {:masculine-personal "Masculine personal noun"
   :masculine-animate "Masculine animate noun"
   :masculine-inanimate "Masculine inanimate noun"
   :feminine "Feminine noun"
   :neuter "Neuter noun"})

(defn grammar-cue
  "Build a concise plain-English grammar cue for contextual glanceable summaries."
  [{:keys [verb-aspect aspect-partner noun-gender number-note structural-note]}]
  (let [parts (cond-> []
                verb-aspect (conj (get glance-aspect-labels verb-aspect (name verb-aspect)))
                (seq aspect-partner) (conj (str "partner: " aspect-partner))
                noun-gender (conj (get glance-gender-labels noun-gender (name noun-gender)))
                (and (nil? verb-aspect) (nil? noun-gender) (seq number-note)) (conj number-note)
                (and (nil? verb-aspect) (nil? noun-gender) (nil? number-note) (seq structural-note))
                (conj structural-note))]
    (when (seq parts)
      (str/join " · " parts))))

(defn contextual-glance
  "Project an active Lemma Profile with resolved connections into a compact contextual glance map."
  [profile]
  (let [pos-list (mapv :pos (group-senses-by-pos (:senses profile)))
        cue (grammar-cue (:grammar profile))]
    (attach-pronunciation-clip
     (cond-> {:slug (:slug profile)
              :lemma (:lemma profile)
              :rank (:rank profile)
              :summary (:summary profile)
              :primary-pos (first pos-list)
              :pos-list pos-list
              :primary-sense (first (:senses profile))
              :top-forms (vec (take 4 (:surface-forms profile)))
              :connections (vec (or (:connections profile) []))}
       cue (assoc :grammar-cue cue)))))

;; --- Operator Import & Validation Helpers ---

(defn parse-tsv-lemmas
  "Extract unique ordered Polish lemma headwords from a TSV file while discarding translation columns."
  [tsv-text]
  (let [lines (->> (str/split-lines (or tsv-text ""))
                   (map str/trim)
                   (remove str/blank?))
        header (some-> (first lines) (str/split #"\t"))
        header-idx (when (seq header)
                     (first (keep-indexed
                             (fn [idx col]
                               (when (contains? #{"lemma" "headword" "polish" "word"}
                                                (.toLowerCase (str/trim col) Locale/ROOT))
                                 idx))
                             header)))
        data-lines (if (some? header-idx) (rest lines) lines)
        col-idx (or header-idx 0)]
    (->> data-lines
         (keep (fn [line]
                 (let [cols (str/split line #"\t" -1)
                       raw (nth cols col-idx nil)]
                   (when (and raw (not (str/blank? raw)))
                     (str/trim raw)))))
         distinct
         vec)))

(defn link-catalogue-connections
  "Resolve each connection's :in-catalogue and :target-slug against the set of published profiles."
  [profiles]
  (let [by-lemma (reduce (fn [acc {:keys [lemma slug]}]
                           (let [k (lemma->slug lemma)]
                             (if (contains? acc k) acc (assoc acc k slug))))
                         {}
                         profiles)
        valid-slugs (set (map :slug profiles))]
    (mapv
     (fn [{:keys [slug] :as profile}]
       (if-let [connections (seq (:connections profile))]
         (assoc profile :connections
                (mapv (fn [{:keys [target-lemma target-slug] :as conn}]
                        (let [resolved (cond
                                         (and target-slug (contains? valid-slugs target-slug)) target-slug
                                         :else (get by-lemma (lemma->slug target-lemma)))
                              self-target? (or (and (seq slug) (= slug resolved))
                                               (self-connection? profile conn))]
                          (if (and resolved (not self-target?))
                            (assoc conn :in-catalogue true :target-slug resolved)
                            (-> conn
                                (assoc :in-catalogue false)
                                (dissoc :target-slug)))))
                      connections))
         profile))
     profiles)))

(defn validate-catalogue-entries
  "Validate a batch of Lemma Profile maps before Operator import, returning {:valid? bool :errors [...]}."
  [entries]
  (let [schema-errors
        (vec
         (keep-indexed
          (fn [idx entry]
            (when-not (m/validate s/profile-payload entry)
              {:index idx
               :slug (:slug entry)
               :lemma (:lemma entry)
               :explain (me/humanize (m/explain s/profile-payload entry))}))
          entries))
        duplicate-slugs
        (->> (frequencies (keep :slug entries))
             (keep (fn [[slug n]] (when (> n 1) {:duplicate-slug slug :count n})))
             vec)
        slug-set (set (keep :slug entries))
        dangling-links
        (vec
         (for [{:keys [slug connections]} entries
               {:keys [target-lemma in-catalogue target-slug]} connections
               :when (and in-catalogue (not (contains? slug-set target-slug)))]
           {:slug slug
            :target-lemma target-lemma
            :missing-target-slug target-slug}))
        self-links (vec (mapcat self-referential-connections entries))
        errors (vec (concat schema-errors duplicate-slugs dangling-links self-links))]
    {:valid? (empty? errors)
     :count (count entries)
     :errors errors}))

(defn catalogue-diff
  "Compute which profiles to publish and which retired slugs to deactivate during a catalogue refresh."
  [existing-active-slugs incoming-entries]
  (let [incoming-slugs (set (map :slug incoming-entries))
        retire (vec (sort (set/difference (set existing-active-slugs) incoming-slugs)))]
    {:publish (vec incoming-entries)
     :retire retire}))

;; --- Spaced Repetition Scheduling & Study Queue ---

(defn authenticated?
  "True when the request context carries an authenticated user session."
  [ctx]
  (some? (get-in ctx [:auth-claims :user-id])))

(def default-study-direction
  "Default recall direction for Polish Lemma Study Cards."
  :pl-to-en)

(def study-ratings
  "Ordered FSRS-6 ratings presented during Study Card review."
  [:again :hard :good :easy])

(def default-study-settings
  "Official FSRS-6 default parameters from cljc-fsrs."
  fsrs/default-params)

(defn now-ms
  "Return the current wall-clock timestamp in epoch milliseconds, honoring test overrides."
  [ctx]
  (or (:lemma/now-ms ctx) (System/currentTimeMillis)))

(defn study-schedule-tag
  "Deterministic event-store tag scoping CAS checks to one learner, Lemma slug, and direction."
  [user-id slug direction]
  [:study-schedule
   (UUID/nameUUIDFromBytes (.getBytes (str user-id ":" slug ":" (name direction)) StandardCharsets/UTF_8))])

(defn known-lemma-tag
  "Deterministic event-store tag scoping CAS checks to one learner and Lemma slug."
  [user-id slug]
  [:known-lemma
   (UUID/nameUUIDFromBytes (.getBytes (str user-id ":" slug) StandardCharsets/UTF_8))])

(defn study-settings-tag
  "Event-store tag scoping CAS checks to one learner's FSRS-6 study settings."
  [user-id]
  [:study-settings user-id])

(defn effective-study-params
  "Convert stored study settings into a cljc-fsrs parameter map with official FSRS-6 defaults."
  [stored-settings]
  (if stored-settings
    {:weights (mapv double (:weights stored-settings))
     :request-retention (double (:request-retention stored-settings))
     :maximum-interval (long (:maximum-interval stored-settings))}
    default-study-settings))

(defn resolve-settings-weights
  "Determine the candidate 21-weight vector for an FSRS-6 settings update."
  [command existing-settings]
  (cond
    (:reset-weights command) (:weights default-study-settings)
    (some? (:weights command)) (:weights command)
    (and (contains? command :weights) (nil? (:weights command))) (:weights default-study-settings)
    (:weights existing-settings) (:weights existing-settings)
    :else (:weights default-study-settings)))

(defn validate-study-params
  "Validate FSRS-6 parameters via cljc-fsrs, returning either {:params ...} or {:error ...}."
  [params]
  (try
    (let [candidate {:weights (mapv double (:weights params))
                     :request-retention (double (:request-retention params))
                     :maximum-interval (long (:maximum-interval params))}]
      (fsrs-params/validate-params! candidate)
      {:params candidate})
    (catch clojure.lang.ExceptionInfo ex
      {:error (ex-message ex) :details (ex-data ex)})))

(defn custom-weights?
  "Return true when stored or effective weights differ from official FSRS-6 defaults."
  [weights]
  (not= (mapv double weights) (mapv double (:weights default-study-settings))))

(defn stored->fsrs-card
  "Reconstruct a cljc-fsrs card map from persisted schedule state or initialize a new FSRS-6 card."
  [schedule at-ms]
  (if schedule
    {:fsrs-version (:fsrs-version schedule)
     :state (:state schedule)
     :step (:step schedule)
     :stability (:stability schedule)
     :difficulty (:difficulty schedule)
     :elapsed-days (:elapsed-days schedule)
     :scheduled-days (:scheduled-days schedule)
     :reps (:reps schedule)
     :lapses (:lapses schedule)
     :due (Instant/ofEpochMilli (:due-ms schedule))
     :last-repeat (Instant/ofEpochMilli (:last-repeat-ms schedule))}
    (fsrs-card/new-card! (Instant/ofEpochMilli at-ms))))

(defn fsrs-card->fields
  "Convert a cljc-fsrs card map into event/read-model fields using epoch milliseconds."
  [card]
  {:fsrs-version (:fsrs-version card)
   :state (:state card)
   :step (:step card)
   :stability (double (:stability card))
   :difficulty (double (:difficulty card))
   :elapsed-days (long (:elapsed-days card))
   :scheduled-days (long (:scheduled-days card))
   :reps (long (:reps card))
   :lapses (long (:lapses card))
   :due-ms (.toEpochMilli ^Instant (:due card))
   :last-repeat-ms (.toEpochMilli ^Instant (:last-repeat card))})

(defn schedule-review
  "Advance a learner's Study Card schedule with cljc-fsrs FSRS-6 for the given rating and timestamp."
  [schedule rating at-ms params]
  (let [card (stored->fsrs-card schedule at-ms)
        instant (Instant/ofEpochMilli at-ms)
        next-card (fsrs/repeat-card! card rating instant params)]
    (fsrs-card->fields next-card)))

(defn format-delay
  "Format the delay between now and a future due timestamp as a concise interval label."
  [now-timestamp due-timestamp scheduled-days]
  (if (pos? (long scheduled-days))
    (str scheduled-days "d")
    (let [seconds (max 0 (quot (- due-timestamp now-timestamp) 1000))
          minutes (quot seconds 60)]
      (cond
        (>= minutes 60) (str (quot minutes 60) "h")
        (pos? minutes) (str minutes "m")
        :else (str seconds "s")))))

(defn preview-ratings
  "Compute deterministic FSRS-6 next-schedule previews for all four recall ratings."
  [schedule at-ms params]
  (let [card (stored->fsrs-card schedule at-ms)
        instant (Instant/ofEpochMilli at-ms)]
    (into {}
          (map (fn [r]
                 (let [next-card (fsrs/repeat-card! card r instant params)
                       fields (fsrs-card->fields next-card)]
                   [r (assoc fields :label (format-delay at-ms (:due-ms fields) (:scheduled-days fields)))])))
          study-ratings)))

(defn study-schedule-state
  "Fold per-learner Study Card review events into the current FSRS-6 schedule state."
  [_state event]
  (assoc
   (select-keys event [:user-id :slug :direction :fsrs-version :state :step
                       :stability :difficulty :elapsed-days :scheduled-days
                       :reps :lapses :due-ms :last-repeat-ms])
   :revision (:event/id event)))

(defn known-lemma-state
  "Fold per-learner Known Lemma events into the current Known Lemma state."
  [_state event]
  (assoc
   (select-keys event [:user-id :slug :known :updated-at-ms])
   :revision (:event/id event)))

(defn study-settings-state
  "Fold per-learner FSRS-6 settings events into the current settings state."
  [_state event]
  (assoc
   (select-keys event [:user-id :request-retention :maximum-interval :weights :updated-at-ms])
   :revision (:event/id event)))

(defn study-schedule-transition
  "Build an event and CAS guard for recording one learner's review on one Study Card."
  [existing-schedule body]
  (let [user-id (:user-id body)
        slug (:slug body)
        direction (:direction body)
        s-tag (study-schedule-tag user-id slug direction)]
    {:command-result/events [(es/->event {:type :lemma/study-card-reviewed
                                          :tags #{[:user user-id] (slug-tag slug) s-tag}
                                          :body body})]
     :command-result/cas {:types events/schedule-types
                          :tags #{s-tag}
                          :reverse? true
                          :limit 1
                          :predicate-fn (fn [history]
                                          (= (:revision existing-schedule)
                                             (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
     :command/result body}))

(defn known-lemma-transition
  "Build an event and CAS guard for marking or restoring one learner's Known Lemma."
  [existing-mark body]
  (let [user-id (:user-id body)
        slug (:slug body)
        k-tag (known-lemma-tag user-id slug)]
    {:command-result/events [(es/->event {:type :lemma/known-lemma-updated
                                          :tags #{[:user user-id] (slug-tag slug) k-tag}
                                          :body body})]
     :command-result/cas {:types events/known-lemma-types
                          :tags #{k-tag}
                          :reverse? true
                          :limit 1
                          :predicate-fn (fn [history]
                                          (= (:revision existing-mark)
                                             (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
     :command/result body}))

(defn study-settings-transition
  "Build an event and CAS guard for updating one learner's FSRS-6 settings."
  [existing-settings body]
  (let [user-id (:user-id body)
        tag (study-settings-tag user-id)]
    {:command-result/events [(es/->event {:type :lemma/study-settings-updated
                                          :tags #{[:user user-id] tag}
                                          :body body})]
     :command-result/cas {:types events/study-settings-types
                          :tags #{tag}
                          :reverse? true
                          :limit 1
                          :predicate-fn (fn [history]
                                          (= (:revision existing-settings)
                                             (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
     :command/result body}))

(defn- enrich-study-card
  "Prepare the active Study Card with live-resolved connections, Pronunciation Clip metadata, and card key."
  [{:keys [profile schedule state]} lookup-active-profile]
  (let [resolved-profile (attach-pronunciation-clip
                          (assoc profile :connections
                                 (resolve-connections (:connections profile)
                                                      lookup-active-profile
                                                      (:slug profile))))]
    {:slug (:slug profile)
     :direction default-study-direction
     :profile resolved-profile
     :schedule schedule
     :state state
     :card-key (str (:slug profile) ":" (or (:last-repeat-ms schedule) "new"))}))

(defn build-study-queue
  "Assemble a signed-in learner's prioritized catalogue-backed FSRS-6 Study Queue, counts, previews, and Known Lemmas."
  [active-profiles schedules-by-slug known-slugs settings at-ms lookup-active-profile]
  (let [params (effective-study-params settings)
        known-set (set known-slugs)
        enriched (mapv (fn [profile]
                         (let [sched (get schedules-by-slug (:slug profile))]
                           {:profile profile
                            :schedule sched
                            :known (contains? known-set (:slug profile))
                            :state (if sched (:state sched) :new)}))
                       active-profiles)
        known-items (filter :known enriched)
        studyable (remove :known enriched)
        due-learning (->> studyable
                          (filter (fn [{:keys [schedule]}]
                                    (and schedule
                                         (contains? #{:learning :relearning} (:state schedule))
                                         (<= (:due-ms schedule) at-ms))))
                          (sort-by (fn [{:keys [schedule profile]}]
                                     [(:due-ms schedule) (:rank profile) (:slug profile)])))
        due-review (->> studyable
                        (filter (fn [{:keys [schedule]}]
                                  (and schedule
                                       (= :review (:state schedule))
                                       (<= (:due-ms schedule) at-ms))))
                        (sort-by (fn [{:keys [schedule profile]}]
                                   [(:due-ms schedule) (:rank profile) (:slug profile)])))
        unstarted (->> studyable
                       (filter (fn [{:keys [schedule]}]
                                 (or (nil? schedule) (= :new (:state schedule))))))
        next-due-ms (->> studyable
                         (keep (fn [{:keys [schedule]}]
                                 (when (and schedule
                                            (not= :new (:state schedule))
                                            (> (:due-ms schedule) at-ms))
                                   (:due-ms schedule))))
                         (reduce (fn [acc t] (if (or (nil? acc) (< t acc)) t acc)) nil))
        current-raw (or (first due-learning) (first due-review) (first unstarted))
        current-card (when current-raw
                       (enrich-study-card current-raw lookup-active-profile))
        previews (when current-card
                   (preview-ratings (:schedule current-card) at-ms params))
        known-lemmas (mapv (fn [{:keys [profile schedule state]}]
                             {:slug (:slug profile)
                              :lemma (:lemma profile)
                              :rank (:rank profile)
                              :summary (:summary profile)
                              :state state
                              :reps (if schedule (:reps schedule) 0)
                              :lapses (if schedule (:lapses schedule) 0)
                              :stability (when schedule (:stability schedule))
                              :difficulty (when schedule (:difficulty schedule))})
                           known-items)]
    {:current-card current-card
     :preview-intervals previews
     :counts {:due-learning (count due-learning)
              :due-review (count due-review)
              :new (count unstarted)
              :known (count known-items)
              :total-active-lemmas (count active-profiles)}
     :known-lemmas known-lemmas
     :next-due-ms next-due-ms
     :now-ms at-ms
     :settings params
     :custom-weights? (custom-weights? (:weights params))}))

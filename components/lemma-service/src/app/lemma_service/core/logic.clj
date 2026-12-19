(ns app.lemma-service.core.logic
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [clojure.edn :as edn]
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
           java.time.DateTimeException
           java.time.Instant
           java.time.LocalDate
           java.time.ZoneId
           java.time.ZoneOffset
           java.time.temporal.ChronoUnit
           java.util.Arrays
           java.util.Locale
           java.util.UUID
           java.util.regex.Pattern))

;; --- Text Normalization & Slugs ---

(def default-batch-size
  "Default number of Lemma entries loaded per infinite-scroll batch."
  50)

(def default-page-size
  "Default number of Lemma entries per browse or search page."
  default-batch-size)

(def max-catalogue-window
  "Maximum number of Lemma entries rendered in a single continuous-scroll catalogue window."
  10000)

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

(defn encode-query-value
  "Percent-encode a UTF-8 URL query parameter value."
  [value]
  (encode-path-segment value))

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

(def ^:private audio-cache-control
  "public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400")

(defn audio-clip-response
  "Build a cross-device HTTP audio/wav response with edge/browser caching, byte-range, HEAD and ETag support."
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
                          "Cache-Control" audio-cache-control
                          "ETag" etag}]
        (cond
          (:unsatisfiable parsed-range)
          {:status 416
           :headers {"Content-Range" (str "bytes */" total)
                     "Accept-Ranges" "bytes"
                     "Cache-Control" "no-store"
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
                     "Cache-Control" audio-cache-control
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

(defn- clean-surface-form
  "Normalize a Surface Form map, preserving optional :frequency only when non-nil."
  [{:keys [form frequency label]}]
  (cond-> {:form form :label label}
    (some? frequency) (assoc :frequency frequency)))

(defn format-cumulative-coverage
  "Format an optional cumulative corpus coverage percentage to 1 decimal place (e.g. \"42.4%\")."
  [coverage]
  (when (number? coverage)
    (String/format Locale/ROOT "%.1f%%" (object-array [(double coverage)]))))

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
                         :surface-forms (mapv clean-surface-form (:surface-forms event))
                         :connections connections
                         :active true
                         :folded-lemma (fold-polish (:lemma event))
                         :search-text (build-search-text event)}
                  (some? (:cumulative-coverage event)) (assoc :cumulative-coverage (double (:cumulative-coverage event)))
                  (some? (:pitfall event)) (assoc :pitfall (:pitfall event)))]
       base)

     :lemma/profile-retired
     (assoc state :active false))
   :revision (:event/id event)))

(defn clean-profile-payload
  "Strip command envelope keys and normalize optional collections for event emission."
  [command]
  (cond-> (-> (select-keys command [:slug :lemma :rank :summary :senses :grammar])
              (assoc :surface-forms (mapv clean-surface-form (:surface-forms command))))
    (some? (:cumulative-coverage command)) (assoc :cumulative-coverage (double (:cumulative-coverage command)))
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

;; --- Polish Inflection Guide Taxonomy & Validation ---

(def inflection-tabs
  "Ordered five-tab metadata for the public Polish Inflection Guide."
  [{:id :nouns
    :slug "nouns"
    :index 0
    :label "Nouns"
    :summary "Declension tables by Polish grammatical gender and major stem endings."}
   {:id :adjectives
    :slug "adjectives"
    :index 1
    :label "Adjectives"
    :summary "Unified 7-case declension across hard (-y), velar (-ki/-gi), and soft (-i) stems — also followed by ordinal numerals and adjectival nouns."}
   {:id :pronouns
    :slug "pronouns"
    :index 2
    :label "Pronouns"
    :summary "Declension sub-tables by pronoun family, including short enclitic forms and n- forms after prepositions."}
   {:id :numerals
    :slug "numerals"
    :index 3
    :label "Numerals"
    :summary "Cardinal numeral declension and noun-case agreement patterns (ordinals follow Adjectives)."}
   {:id :verbs
    :slug "verbs"
    :index 4
    :label "Verbs"
    :summary "Classical three-conjugation Non-past patterns, shared Past, Imperative, Compound Future & Conditional reference sections, and core irregular verbs."}])

(def ^:private inflection-tab-by-id
  (into {} (map (juxt :id identity)) inflection-tabs))

(def ^:private inflection-tab-by-slug
  (into {} (map (juxt :slug identity)) inflection-tabs))

(def inflection-class-catalog
  "Canonical Polish Inflection Class definitions linking Lemmas to highlighted sections of the Inflection Guide."
  [{:id :noun-masc-personal :tab :nouns :label "Masc. personal (standard)" :short-label "Masc. personal" :linkable? true}
   {:id :noun-masc-personal-a :tab :nouns :label "Masc. personal (-a)" :short-label "Masc. pers. -a" :linkable? true}
   {:id :noun-masc-animate :tab :nouns :label "Masc. animate" :short-label "Masc. animate" :linkable? true}
   {:id :noun-masc-inanimate :tab :nouns :label "Masc. inanimate" :short-label "Masc. inanimate" :linkable? true}
   {:id :noun-fem-a :tab :nouns :label "Fem. (-a)" :short-label "Fem. -a" :linkable? true}
   {:id :noun-fem-i :tab :nouns :label "Fem. (-i)" :short-label "Fem. -i" :linkable? true}
   {:id :noun-fem-consonant :tab :nouns :label "Fem. (consonant)" :short-label "Fem. cons." :linkable? true}
   {:id :noun-neut-o-e :tab :nouns :label "Neut. (-o / -e)" :short-label "Neut. -o/-e" :linkable? true}
   {:id :noun-neut-e-nasal :tab :nouns :label "Neut. (-ę)" :short-label "Neut. -ę" :linkable? true}
   {:id :noun-neut-um :tab :nouns :label "Neut. (-um)" :short-label "Neut. -um" :linkable? true}
   {:id :noun-plural-only :tab :nouns :label "Plural-only (plurale tantum)" :short-label "Plural-only" :linkable? true}
   {:id :adj-hard :tab :adjectives :label "Adj. hard stem (-y)" :short-label "Adj. hard (-y)" :linkable? true}
   {:id :adj-velar :tab :adjectives :label "Adj. velar stem (-ki / -gi)" :short-label "Adj. velar (-ki/-gi)" :linkable? true}
   {:id :adj-soft :tab :adjectives :label "Adj. soft stem (-i)" :short-label "Adj. soft (-i)" :linkable? true}
   {:id :pron-personal :tab :pronouns :label "Pronoun: personal" :short-label "Pron. personal" :linkable? true}
   {:id :pron-personal-ja-ty :tab :pronouns :label "Pronoun: personal (ja / ty)" :short-label "Pron. ja/ty" :linkable? true}
   {:id :pron-personal-on-ona-ono :tab :pronouns :label "Pronoun: personal (on / ona / ono)" :short-label "Pron. on/ona/ono" :linkable? true}
   {:id :pron-personal-pl :tab :pronouns :label "Pronoun: personal (my / wy / oni / one)" :short-label "Pron. my/wy/oni" :linkable? true}
   {:id :pron-reflexive :tab :pronouns :label "Pronoun: reflexive (się / siebie)" :short-label "Pron. reflexive" :linkable? true}
   {:id :pron-possessive :tab :pronouns :label "Pronoun: possessive" :short-label "Pron. possessive" :linkable? true}
   {:id :pron-demonstrative :tab :pronouns :label "Pronoun: demonstrative" :short-label "Pron. demonstrative" :linkable? true}
   {:id :pron-interrogative-relative :tab :pronouns :label "Pronoun: interrogative / relative" :short-label "Pron. interrog./rel." :linkable? true}
   {:id :pron-indefinite-negative :tab :pronouns :label "Pronoun: indefinite / negative" :short-label "Pron. indef./neg." :linkable? true}
   {:id :num-jeden :tab :numerals :label "Numeral: jeden (1)" :short-label "Num. jeden" :linkable? true}
   {:id :num-dwa :tab :numerals :label "Numeral: dwa / oba (2)" :short-label "Num. dwa" :linkable? true}
   {:id :num-trzy-cztery :tab :numerals :label "Numeral: trzy / cztery (3–4)" :short-label "Num. trzy/cztery" :linkable? true}
   {:id :num-piec-plus :tab :numerals :label "Numeral: pięć+ (5+)" :short-label "Num. pięć+" :linkable? true}
   {:id :num-sto-plus :tab :numerals :label "Numeral: sto / hundreds & thousands" :short-label "Num. sto+" :linkable? true}
   {:id :verb-conj-1 :tab :verbs :label "Verb Conj. I (-ę / -esz)" :short-label "Verb Conj. I" :linkable? true}
   {:id :verb-conj-2 :tab :verbs :label "Verb Conj. II (-ę / -isz, -ysz)" :short-label "Verb Conj. II" :linkable? true}
   {:id :verb-conj-3-am :tab :verbs :label "Verb Conj. III (-am / -asz)" :short-label "Verb Conj. III (-am)" :linkable? true}
   {:id :verb-conj-3-em :tab :verbs :label "Verb Conj. III (-em / -esz)" :short-label "Verb Conj. III (-em)" :linkable? true}
   {:id :verb-irregular-byc :tab :verbs :label "Verb irregular: być" :short-label "Irreg. być" :linkable? true}
   {:id :verb-irregular-jesc :tab :verbs :label "Verb irregular: jeść" :short-label "Irreg. jeść" :linkable? true}
   {:id :verb-irregular-wiedziec :tab :verbs :label "Verb irregular: wiedzieć" :short-label "Irreg. wiedzieć" :linkable? true}
   {:id :verb-irregular-dac :tab :verbs :label "Verb irregular: dać" :short-label "Irreg. dać" :linkable? true}
   {:id :verb-irregular-isc :tab :verbs :label "Verb irregular: iść" :short-label "Irreg. iść" :linkable? true}
   {:id :invariable :tab nil :label "Invariable" :short-label "Invariable" :linkable? false}])

(def inflection-class-by-id
  "Lookup map from Inflection Class keyword to its canonical metadata."
  (into {} (map (juxt :id identity)) inflection-class-catalog))

(def ^:private inflection-class-by-key
  (into {} (map (fn [entry] [(name (:id entry)) entry])) inflection-class-catalog))

(def ^:private inflecting-pos-set
  #{:noun :adjective :pronoun :numeral :verb})

(def ^:private invariable-eligible-pos-set
  #{:noun :adjective})

(defn inflection-guide-href
  "Build a direct shareable URL for the Polish Inflection Guide, optionally targeting a tab and highlighted class."
  ([] "/inflections")
  ([tab] (inflection-guide-href tab nil))
  ([tab class-id]
   (let [class-meta (when class-id
                      (or (get inflection-class-by-id class-id)
                          (get inflection-class-by-key (name class-id))))
         linkable-class (when (:linkable? class-meta) class-meta)
         tab-meta (or (when linkable-class (get inflection-tab-by-id (:tab linkable-class)))
                      (when tab (or (get inflection-tab-by-id tab)
                                    (get inflection-tab-by-slug (name tab)))))
         params (cond-> []
                  tab-meta (conj (str "tab=" (encode-query-value (:slug tab-meta))))
                  linkable-class (conj (str "class=" (encode-query-value (name (:id linkable-class))))))]
     (if (seq params)
       (str "/inflections?" (str/join "&" params))
       "/inflections"))))

(defn resolve-inflection-guide-request
  "Normalize optional raw :tab and :class query params into valid Inflection Guide state with graceful degradation."
  [{:keys [tab class]}]
  (let [raw-tab (when (string? tab) (str/trim tab))
        raw-class (when (string? class) (str/trim class))
        tab-lookup (when (seq raw-tab)
                     (get inflection-tab-by-slug (str/lower-case raw-tab)))
        class-lookup (when (seq raw-class)
                       (let [found (get inflection-class-by-key (str/lower-case raw-class))]
                         (when (:linkable? found) found)))
        unknown-tab? (and (seq raw-tab) (nil? tab-lookup))
        unknown-class? (and (seq raw-class) (nil? class-lookup))
        resolved-tab-meta (or (when class-lookup (get inflection-tab-by-id (:tab class-lookup)))
                              tab-lookup
                              (first inflection-tabs))
        notice (cond
                 (and unknown-class? unknown-tab?)
                 (str "Inflection tab \"" raw-tab "\" and class \"" raw-class
                      "\" were not found — showing the full guide.")

                 unknown-class?
                 (str "Inflection class \"" raw-class
                      "\" was not found — showing the full guide.")

                 unknown-tab?
                 (str "Inflection tab \"" raw-tab
                      "\" was not found — showing Nouns.")

                 :else nil)]
    (cond-> {:active-tab (:id resolved-tab-meta)
             :active-tab-slug (:slug resolved-tab-meta)
             :active-tab-index (:index resolved-tab-meta)
             :tabs inflection-tabs
             :classes (filterv :linkable? inflection-class-catalog)}
      class-lookup (assoc :highlight-class (:id class-lookup)
                          :highlight-class-key (name (:id class-lookup))
                          :highlight-meta class-lookup)
      notice (assoc :notice notice))))

;; --- Curated Learner Glossary & Precision Prose Linking ---

(def glossary-resource
  "Classpath resource containing the curated four-category Polish Learner Glossary."
  "lemma-service/learner_glossary.edn")

(def glossary-categories
  "Ordered four-category metadata for the public Learner Glossary."
  [{:id :parts-of-speech-and-meaning
    :slug "parts-of-speech-and-meaning"
    :label "Parts of Speech & Meaning"
    :summary "Word classes, lemmas, surface forms, core vs. extended senses, registers, and cross-lemma contrasts."}
   {:id :cases-and-gender
    :slug "cases-and-gender"
    :label "Cases & Gender"
    :summary "Polish's seven grammatical cases, case government, gender subtypes, number quirks, and invariable words."}
   {:id :verbs-and-inflection
    :slug "verbs-and-inflection"
    :label "Verbs & Inflection"
    :summary "Verb aspect, conjugations, principal parts, tenses, moods, stem alternations, palatalization, and stress."}
   {:id :study-and-spaced-repetition
    :slug "study-and-spaced-repetition"
    :label "Study & Spaced Repetition"
    :summary "FSRS-6 scheduling, recall directions, frequency rank, corpus coverage, sibling burying, daily pacing, progress forecasts, and personal study tools."}])

(def ^:private glossary-category-by-id
  (into {} (map (juxt :id identity)) glossary-categories))

(def ^:private glossary-category-by-slug
  (into {} (map (juxt :slug identity)) glossary-categories))

(def banned-ambiguous-prose-patterns
  "Ordinary English words excluded from automatic prose linking to preserve precision over recall."
  #{"case" "cases" "hard" "new" "good" "easy" "again" "review" "number" "register"
    "stress" "form" "forms" "known" "learning" "verb" "noun" "word" "rank"
    "sense" "senses" "core" "extended"
    "aspect" "gender" "past" "future" "present" "stem" "root" "note" "pace"})

(def pos->glossary-slug
  "Mapping from every LearnerPos keyword to its curated Glossary Entry slug."
  {:verb "verb"
   :noun "noun"
   :adjective "adjective"
   :adverb "adverb"
   :preposition "preposition"
   :pronoun "pronoun"
   :conjunction "conjunction"
   :particle "particle"
   :numeral "numeral"
   :interjection "interjection"
   :expression "fixed-expression"})

(def aspect->glossary-slug
  "Mapping from every VerbAspect keyword to its curated Glossary Entry slug."
  {:imperfective "imperfective"
   :perfective "perfective"
   :biaspectual "biaspectual"})

(def gender->glossary-slug
  "Mapping from every NounGender keyword to its curated Glossary Entry slug."
  {:masculine-personal "masculine-personal"
   :masculine-animate "masculine-animate"
   :masculine-inanimate "masculine-inanimate"
   :feminine "feminine"
   :neuter "neuter"})

(def connection-kind->glossary-slug
  "Mapping from every ConnectionKind keyword to its curated Glossary Entry slug."
  {:aspect-partner "aspect-partner"
   :confusable-contrast "confusable-contrast"
   :fixed-expression "fixed-expression"})

(def study-status->glossary-slug
  "Mapping from every reference study status keyword to its curated Glossary Entry slug."
  {:known "known-lemma"
   :new "card-states"
   :learning "card-states"
   :review "card-states"})

(def study-state->glossary-slug
  "Mapping from every FSRS card state keyword to its curated Glossary Entry slug."
  {:new "card-states"
   :learning "card-states"
   :review "card-states"
   :relearning "card-states"})

(defn glossary-href
  "Build a direct shareable URL for the public Learner Glossary, optionally targeting an entry, category, or search query."
  ([] "/glossary")
  ([entry-slug] (glossary-href entry-slug nil))
  ([entry-slug {:keys [category q]}]
   (let [cat-meta (when (and category (not= :all category) (not= "all" category))
                    (or (get glossary-category-by-id category)
                        (get glossary-category-by-slug (name category))))
         trimmed-q (when (string? q) (str/trim q))
         params (cond-> []
                  (seq entry-slug) (conj (str "entry=" (encode-query-value (str entry-slug))))
                  cat-meta (conj (str "category=" (encode-query-value (:slug cat-meta))))
                  (seq trimmed-q) (conj (str "q=" (encode-query-value trimmed-q))))]
     (if (seq params)
       (str "/glossary?" (str/join "&" params))
       "/glossary"))))

(defn- enrich-glossary-entry
  "Attach derived category metadata, shareable URLs, resolved Inflection Guide links, and folded search fields."
  [idx {:keys [slug title category polish-name aliases prose-patterns lead examples
               related-glossary inflection-links] :as entry}]
  (let [cat-meta (get glossary-category-by-id category)
        resolved-inflections
        (mapv (fn [{:keys [tab class label]}]
                (let [class-meta (when class (get inflection-class-by-id class))
                      tab-meta (or (when class-meta (get inflection-tab-by-id (:tab class-meta)))
                                   (get inflection-tab-by-id tab))]
                  {:tab (:id tab-meta)
                   :tab-slug (:slug tab-meta)
                   :tab-index (:index tab-meta)
                   :class (when (:linkable? class-meta) (:id class-meta))
                   :class-key (when (:linkable? class-meta) (name (:id class-meta)))
                   :label (or label (:label class-meta) (:label tab-meta))
                   :href (inflection-guide-href (:id tab-meta) (when (:linkable? class-meta) (:id class-meta)))}))
              (or inflection-links []))
        folded-aliases (mapv fold-polish (or aliases []))
        folded-examples (mapv fold-polish (or examples []))]
    (assoc entry
           :order idx
           :category-label (:label cat-meta)
           :category-slug (:slug cat-meta)
           :href (glossary-href slug)
           :aliases (vec (or aliases []))
           :prose-patterns (vec (or prose-patterns []))
           :examples (vec (or examples []))
           :related-glossary (vec (or related-glossary []))
           :inflection-links resolved-inflections
           :folded-slug (fold-polish slug)
           :folded-title (fold-polish title)
           :folded-polish-name (when (seq polish-name) (fold-polish polish-name))
           :folded-aliases folded-aliases
           :folded-lead (fold-polish lead)
           :folded-examples folded-examples)))

(defn- load-glossary-entries
  "Load and enrich the curated Learner Glossary catalog from classpath EDN."
  []
  (let [url (or (io/resource glossary-resource)
                (throw (ex-info "Curated Learner Glossary resource not found." {:resource glossary-resource})))
        raw (edn/read-string (slurp url))]
    (vec (map-indexed enrich-glossary-entry raw))))

(def glossary-entries
  "Ordered vector of all curated Learner Glossary Entries."
  (load-glossary-entries))

(def glossary-entry-by-slug
  "Lookup map from stable Glossary Entry slug string to its enriched map."
  (into {} (map (juxt :slug identity)) glossary-entries))

(defn glossary-entry
  "Return the enriched Glossary Entry for slug, or nil if unknown."
  [slug]
  (when (string? slug)
    (get glossary-entry-by-slug (str/lower-case (str/trim slug)))))

(defn validate-glossary-catalog
  "Validate all curated Glossary Entries, cross-links, Inflection Guide targets, and prose-linking allow-lists."
  ([] (validate-glossary-catalog glossary-entries))
  ([entries]
   (let [slug-counts (frequencies (map :slug entries))
         slug-set (set (keys slug-counts))]
     (vec
      (concat
       (for [[slug cnt] slug-counts :when (> cnt 1)]
         (str "Duplicate Glossary Entry slug: " slug))
       (mapcat
        (fn [{:keys [slug title category lead examples related-glossary inflection-links prose-patterns]}]
          (cond-> []
            (str/blank? slug)
            (conj "Glossary Entry is missing a slug.")

            (str/blank? title)
            (conj (str "Glossary Entry " slug " is missing a title."))

            (not (contains? glossary-category-by-id category))
            (conj (str "Glossary Entry " slug " has unknown category " category "."))

            (str/blank? lead)
            (conj (str "Glossary Entry " slug " is missing a plain-English lead."))

            (not (<= 1 (count examples) 2))
            (conj (str "Glossary Entry " slug " must have 1-2 concrete examples."))

            (some str/blank? examples)
            (conj (str "Glossary Entry " slug " contains a blank example."))

            true
            (into
             (for [target related-glossary
                   :when (or (= target slug) (not (contains? slug-set target)))]
               (str "Glossary Entry " slug " has invalid related-glossary target: " target)))

            true
            (into
             (for [{:keys [tab class]} inflection-links
                   :let [tab-meta (get inflection-tab-by-id tab)
                         class-meta (when class (get inflection-class-by-id class))]
                   :when (or (nil? tab-meta)
                             (and class (or (nil? class-meta)
                                            (not (:linkable? class-meta))
                                            (not= (:tab class-meta) tab))))]
               (str "Glossary Entry " slug " has invalid inflection-link: " tab " / " class)))

            true
            (into
             (for [pat prose-patterns
                   :let [folded (fold-polish pat)]
                   :when (or (str/blank? folded)
                             (contains? banned-ambiguous-prose-patterns folded))]
               (str "Glossary Entry " slug " has disallowed ambiguous prose pattern: " pat)))))
        entries))))))

(defn- glossary-search-rank
  "Return a numeric match tier (0 best, 3 body match) or nil if an entry does not match folded query."
  [{:keys [folded-slug folded-title folded-polish-name folded-aliases folded-lead folded-examples]}
   folded-q tokens]
  (let [head-fields (remove str/blank? (concat [folded-slug folded-title folded-polish-name] folded-aliases))
        body-text (str/join " " (concat head-fields [folded-lead] folded-examples))]
    (cond
      (some #(= % folded-q) head-fields) 0
      (some #(str/starts-with? % folded-q) head-fields) 1
      (some #(str/includes? % folded-q) head-fields) 2
      (or (str/includes? body-text folded-q)
          (and (> (count tokens) 1)
               (every? #(str/includes? body-text %) tokens))) 3
      :else nil)))

(defn search-glossary-entries
  "Filter and rank curated Glossary Entries by optional category id and case-/diacritic-insensitive search query."
  ([category-id query-text]
   (search-glossary-entries glossary-entries category-id query-text))
  ([entries category-id query-text]
   (let [cat-filtered (if (and category-id (not= :all category-id))
                        (filterv #(= category-id (:category %)) entries)
                        (vec entries))
         folded-q (fold-polish (or query-text ""))]
     (if (str/blank? folded-q)
       cat-filtered
       (let [tokens (vec (remove str/blank? (str/split folded-q #"\s+")))]
         (->> cat-filtered
              (keep (fn [entry]
                      (when-let [tier (glossary-search-rank entry folded-q tokens)]
                        [tier (:order entry) entry])))
              (sort-by (juxt first second))
              (mapv #(nth % 2))))))))

(defn resolve-glossary-request
  "Normalize raw :entry, :category, and :q params into valid Learner Glossary state with graceful degradation."
  [{:keys [entry category q]}]
  (let [raw-entry (when (string? entry) (str/trim entry))
        raw-category (when (string? category) (str/trim category))
        raw-q (if (string? q) (str/trim q) "")
        entry-lookup (when (seq raw-entry)
                       (glossary-entry raw-entry))
        unknown-entry? (and (seq raw-entry) (nil? entry-lookup))
        cat-lookup (when (and (seq raw-category)
                              (not= "all" (str/lower-case raw-category)))
                     (get glossary-category-by-slug (str/lower-case raw-category)))
        unknown-cat? (and (seq raw-category)
                          (not= "all" (str/lower-case raw-category))
                          (nil? cat-lookup))
        active-category (cond
                          (and entry-lookup cat-lookup (not= (:id cat-lookup) (:category entry-lookup)))
                          :all

                          cat-lookup
                          (:id cat-lookup)

                          :else
                          :all)
        active-category-slug (if (= :all active-category)
                               "all"
                               (get-in glossary-category-by-id [active-category :slug]))
        filtered-entries (search-glossary-entries glossary-entries active-category raw-q)
        category-counts (into {:all (count glossary-entries)}
                              (map (fn [{:keys [id]}]
                                     [id (count (filter #(= id (:category %)) glossary-entries))]))
                              glossary-categories)
        notice (cond
                 (and unknown-entry? unknown-cat?)
                 (str "Glossary entry \"" raw-entry "\" and category \"" raw-category
                      "\" were not found — showing the full Learner Glossary.")

                 unknown-entry?
                 (str "Glossary entry \"" raw-entry
                      "\" was not found — browse or search all curated terms below.")

                 unknown-cat?
                 (str "Glossary category \"" raw-category
                      "\" was not found — showing all categories.")

                 :else nil)]
    (cond-> {:categories glossary-categories
             :category-counts category-counts
             :active-category active-category
             :active-category-slug active-category-slug
             :query raw-q
             :entries filtered-entries
             :all-entries glossary-entries
             :total-entries (count glossary-entries)
             :matching-count (count filtered-entries)}
      entry-lookup (assoc :focused-slug (:slug entry-lookup)
                          :focused-entry entry-lookup)
      notice (assoc :notice notice))))

(def ^:private prose-pattern-index
  (let [pairs (for [{:keys [slug prose-patterns]} glossary-entries
                    pat prose-patterns
                    :let [trimmed (str/trim (str pat))]
                    :when (seq trimmed)]
                [(.toLowerCase ^String trimmed Locale/ROOT) slug])
        pattern->slug (into {} pairs)
        ordered (sort-by (fn [[pat _]] [(- (count pat)) pat]) pattern->slug)
        alt (str/join "|" (map (fn [[pat _]] (Pattern/quote pat)) ordered))]
    {:pattern->slug pattern->slug
     :regex (when (seq alt)
              (Pattern/compile
               (str "(?iu)(?<![\\p{L}\\p{N}_-])(?:" alt ")(?![\\p{L}\\p{N}_-])")))}))

(defn- link-unquoted-prose-span
  "Split an unquoted English explanatory text span into plain and allow-listed glossary-linked segments."
  [text]
  (let [{:keys [pattern->slug ^Pattern regex]} prose-pattern-index]
    (if (or (str/blank? text) (nil? regex))
      [{:text (str text) :glossary-slug nil}]
      (let [matcher (.matcher regex ^CharSequence text)]
        (loop [idx 0
               out []]
          (if (.find matcher)
            (let [start (.start matcher)
                  end (.end matcher)
                  matched (subs text start end)
                  slug (get pattern->slug (.toLowerCase ^String matched Locale/ROOT))
                  out' (cond-> out
                         (> start idx) (conj {:text (subs text idx start) :glossary-slug nil})
                         true (conj {:text matched :glossary-slug slug}))]
              (recur end out'))
            (cond-> out
              (< idx (count text)) (conj {:text (subs text idx) :glossary-slug nil}))))))))

(def ^:private glossary-quoted-span-pattern
  #"(?<![\p{L}\p{N}])'[^'\n]{1,64}'(?![\p{L}\p{N}])")

(defn link-glossary-prose
  "Tokenize curated explanatory prose (grammar notes, Inflection Notes, pitfalls, surface-form labels, and Inflection Guide notes) into plain and glossary-linked segments while skipping single-quoted Polish words."
  [text]
  (if (or (not (string? text)) (str/blank? text))
    []
    (let [matcher (re-matcher glossary-quoted-span-pattern text)]
      (loop [idx 0
             out []]
        (if (.find matcher)
          (let [start (.start matcher)
                end (.end matcher)
                before (when (> start idx) (subs text idx start))
                quoted (subs text start end)
                out' (cond-> out
                       (seq before) (into (link-unquoted-prose-span before))
                       true (conj {:text quoted :glossary-slug nil}))]
            (recur end out'))
          (let [tail (when (< idx (count text)) (subs text idx))]
            (cond-> out
              (seq tail) (into (link-unquoted-prose-span tail)))))))))

(defn- json-escape-string
  "Escape a string value as a valid JSON string literal."
  [s]
  (let [sb (StringBuilder. "\"")]
    (dotimes [i (count s)]
      (let [ch (.charAt ^String s i)]
        (case ch
          \" (.append sb "\\\"")
          \\ (.append sb "\\\\")
          \backspace (.append sb "\\b")
          \formfeed (.append sb "\\f")
          \newline (.append sb "\\n")
          \return (.append sb "\\r")
          \tab (.append sb "\\t")
          (if (< (int ch) 0x20)
            (.append sb (format "\\u%04x" (int ch)))
            (.append sb ch)))))
    (.append sb "\"")
    (str sb)))

(defn- encode-json
  "Encode a simple Clojure value (nil, boolean, number, string, keyword, sequential, map) as JSON."
  [v]
  (cond
    (nil? v) "null"
    (boolean? v) (if v "true" "false")
    (number? v) (str v)
    (string? v) (json-escape-string v)
    (keyword? v) (json-escape-string (name v))
    (map? v) (str "{"
                  (str/join "," (map (fn [[k val]]
                                       (str (json-escape-string (if (keyword? k) (name k) (str k)))
                                            ":" (encode-json val)))
                                     v))
                  "}")
    (sequential? v) (str "[" (str/join "," (map encode-json v)) "]")
    :else (json-escape-string (str v))))

(def ^:private glossary-client-json-delay
  (delay
    (encode-json
     {:categories (mapv (fn [{:keys [id slug label summary]}]
                          {:id (name id)
                           :slug slug
                           :label label
                           :summary summary})
                        glossary-categories)
      :entries (mapv (fn [{:keys [slug title category-slug category-label polish-name aliases
                                  lead examples related-glossary inflection-links href]}]
                       {:slug slug
                        :title title
                        :categorySlug category-slug
                        :categoryLabel category-label
                        :polishName (or polish-name "")
                        :aliases aliases
                        :lead lead
                        :examples examples
                        :related (mapv (fn [r-slug]
                                         {:slug r-slug
                                          :title (:title (get glossary-entry-by-slug r-slug))
                                          :href (glossary-href r-slug)})
                                       related-glossary)
                        :inflectionLinks (mapv (fn [{:keys [tab-slug tab-index class-key label href]}]
                                                 {:tabSlug tab-slug
                                                  :tabIndex tab-index
                                                  :classKey (or class-key "")
                                                  :label label
                                                  :href href})
                                               inflection-links)
                        :href href})
                     glossary-entries)})))

(defn glossary-client-json
  "Return the cached JSON payload of all curated Glossary Entries for the browser overlay and instant search."
  []
  @glossary-client-json-delay)

(defn format-principal-parts
  "Format verb Principal Parts into structured display tokens (always 1st+2nd sg non-past, optional past and imperative)."
  [{:keys [non-past-1sg non-past-2sg past-3sg-masc imperative-2sg] :as pp}]
  (when (and pp (seq non-past-1sg) (seq non-past-2sg))
    (let [non-past (str non-past-1sg ", " non-past-2sg)
          parts (cond-> [non-past]
                  (seq past-3sg-masc) (conj (str "past " past-3sg-masc))
                  (seq imperative-2sg) (conj (str "imp. " imperative-2sg)))]
      {:non-past-1sg non-past-1sg
       :non-past-2sg non-past-2sg
       :past-3sg-masc past-3sg-masc
       :imperative-2sg imperative-2sg
       :text (str/join " · " parts)})))

(defn resolve-profile-inflections
  "Resolve a Lemma Profile's Inflection Classes, verb Principal Parts, and Inflection Note for presentation."
  [profile]
  (let [grammar (:grammar profile)
        raw-classes (vec (or (:inflection-classes grammar) []))
        multi? (> (count raw-classes) 1)
        resolved-classes
        (vec
         (keep (fn [{:keys [class pos]}]
                 (when-let [meta (get inflection-class-by-id class)]
                   (let [tab (:tab meta)
                         linkable? (boolean (:linkable? meta))]
                     (cond-> {:class class
                              :class-key (name class)
                              :pos pos
                              :show-pos? (boolean (and multi? pos))
                              :label (:label meta)
                              :short-label (:short-label meta)
                              :linkable? linkable?}
                       tab (assoc :tab tab
                                  :tab-key (name tab)
                                  :tab-index (:index (get inflection-tab-by-id tab)))
                       linkable? (assoc :href (inflection-guide-href tab class))))))
               raw-classes))
        principal-parts (format-principal-parts (:principal-parts grammar))
        inflection-note (when (seq (:inflection-note grammar))
                          (:inflection-note grammar))]
    {:classes resolved-classes
     :principal-parts principal-parts
     :inflection-note inflection-note
     :has-inflection? (boolean (or (seq resolved-classes)
                                   principal-parts
                                   inflection-note))}))

(defn inflection-validation-errors
  "Return a vector of validation error maps for invalid Inflection Class assignments or verb Principal Parts on a Lemma Profile."
  [{:keys [slug senses extended-senses grammar]}]
  (let [entries (vec (or (:inflection-classes grammar) []))
        core-pos-set (into #{} (map :pos) senses)
        all-pos-set (into core-pos-set (map :pos) extended-senses)
        class-errors
        (vec
         (mapcat
          (fn [{:keys [class pos]}]
            (let [meta (get inflection-class-by-id class)]
              (cond
                (nil? meta)
                [{:slug slug
                  :class class
                  :reason "Unknown Inflection Class target."}]

                (and pos (not (contains? inflecting-pos-set pos)))
                [{:slug slug
                  :class class
                  :pos pos
                  :reason "Inflection Class POS must be an inflecting part of speech."}]

                (and (= :invariable class)
                     (if pos
                       (not (contains? invariable-eligible-pos-set pos))
                       (not (some invariable-eligible-pos-set core-pos-set))))
                [{:slug slug
                  :class class
                  :pos pos
                  :reason "Invariable classification is only permitted for indeclinable nouns and adjectives."}]

                :else [])))
          entries))
        duplicate-pos-errors
        (->> entries
             (keep :pos)
             frequencies
             (keep (fn [[pos n]]
                     (when (> n 1)
                       {:slug slug
                        :pos pos
                        :reason "Duplicate Inflection Class entry for the same part of speech."})))
             vec)
        duplicate-unscoped-errors
        (let [unscoped (filterv #(nil? (:pos %)) entries)]
          (if (> (count unscoped) 1)
            [{:slug slug
              :reason "Multiple Inflection Class entries require distinct :pos qualifiers."}]
            []))
        pp-errors
        (if (and (some? (:principal-parts grammar))
                 (not (contains? all-pos-set :verb))
                 (nil? (:verb-aspect grammar)))
          [{:slug slug
            :reason "Verb Principal Parts require a verb Lemma Profile."}]
          [])]
    (vec (concat class-errors duplicate-pos-errors duplicate-unscoped-errors pp-errors))))

(defn glanceable-entry
  "Project a full Lemma Profile into its compact glanceable summary for browse and search lists."
  ([profile] (glanceable-entry profile nil nil))
  ([profile match-reason matched-forms]
   (let [inflection-classes (:classes (resolve-profile-inflections profile))]
     (attach-pronunciation-clip
      (cond-> {:slug (:slug profile)
               :lemma (:lemma profile)
               :rank (:rank profile)
               :summary (:summary profile)
               :primary-pos (some-> profile :senses first :pos)
               :top-forms (vec (take 4 (map :form (:surface-forms profile))))}
        (seq inflection-classes) (assoc :inflection-classes inflection-classes)
        match-reason (assoc :match-reason match-reason)
        (seq matched-forms) (assoc :matched-forms (vec (distinct matched-forms))))))))

(defn- matched-search-entries
  "Match and rank active Lemma Profiles for a learner lookup query."
  [raw-query profiles]
  (let [folded-q (fold-polish raw-query)]
    (->> profiles
         (keep #(match-profile folded-q %))
         (sort-by (fn [{:keys [tier profile]}]
                    [tier (:rank profile) (:slug profile)]))
         (mapv (fn [{:keys [reason matched-forms profile]}]
                 (glanceable-entry profile reason matched-forms))))))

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

(defn window-entries
  "Slice an ordered sequence of entries into a cumulative continuous-scroll window map."
  [entries loaded batch-size]
  (let [safe-batch (max 1 (min 100 (or batch-size default-batch-size)))
        safe-loaded (max safe-batch (min max-catalogue-window (or loaded safe-batch)))
        total (count entries)
        window-items (vec (take safe-loaded entries))
        loaded-count (count window-items)
        has-more? (< loaded-count total)]
    {:entries window-items
     :total total
     :loaded loaded-count
     :batch-size safe-batch
     :has-more has-more?
     :next-loaded (when has-more?
                    (min total (+ loaded-count safe-batch)))}))

(defn rank-search-matches
  "Match, rank and paginate Lemma Profiles for a learner lookup query."
  [raw-query profiles page limit]
  (let [matches (matched-search-entries raw-query profiles)]
    (assoc (paginate-entries matches page limit)
           :query (str/trim (or raw-query "")))))

(defn rank-search-window
  "Match, rank and slice Lemma Profiles into a cumulative continuous-scroll window."
  [raw-query profiles loaded batch-size]
  (let [matches (matched-search-entries raw-query profiles)]
    (assoc (window-entries matches loaded batch-size)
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

(defn browse-window-result
  "Convert a keyed read-model window page into a glanceable continuous-scroll browse result map."
  [{:keys [entries total]} batch-size]
  (let [safe-batch (max 1 (min 100 (or batch-size default-batch-size)))
        items (mapv #(glanceable-entry (:value %)) entries)
        loaded-count (count items)
        safe-total (or total loaded-count)
        has-more? (< loaded-count safe-total)]
    {:entries items
     :total safe-total
     :loaded loaded-count
     :batch-size safe-batch
     :has-more has-more?
     :next-loaded (when has-more?
                    (min safe-total (+ loaded-count safe-batch)))
     :query ""}))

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

(def example-blank
  "Uniform production-front blank replacing any marked inflected Lemma occurrence without hinting length or reflexivity."
  "___")

(def ^:private sentence-terminal-pattern
  #"[.!?…][\"”»’)\]]*\z")

(def ^:private standalone-sie-pattern
  #"(?iu)(?<!\p{L})się(?!\p{L})")

(defn inherently-reflexive-lemma?
  "Return true when a Lemma Profile headword represents an inherently reflexive '<verb> się' verb."
  [profile]
  (boolean
   (and (string? (:lemma profile))
        (str/ends-with? (.toLowerCase (str/trim (:lemma profile)) Locale/ROOT) " się"))))

(defn- standalone-sie-text?
  [text]
  (= "się" (.toLowerCase (str/trim (or text "")) Locale/ROOT)))

(defn parse-example-sentence
  "Parse inline **...** marked target Lemma spans in a Polish Example Sentence.
   Returns {:segments [{:text ... :target? bool}] :targets [\"...\"]} or {:error \"...\"}."
  [text]
  (if-not (and (string? text) (not (str/blank? text)))
    {:error "Example Sentence Polish text must be a non-blank string."}
    (let [parts (str/split text #"\*\*" -1)]
      (if (even? (count parts))
        {:error "Unmatched '**' target Lemma marker in Example Sentence."}
        (loop [idx 0
               segments []
               targets []]
          (if (= idx (count parts))
            {:segments segments
             :targets targets}
            (let [part (nth parts idx)
                  target? (odd? idx)]
              (cond
                (str/includes? part "*")
                {:error "Stray '*' character in Example Sentence target marker."}

                (and target? (str/blank? part))
                {:error "Empty '**...**' target Lemma marker in Example Sentence."}

                (and target? (not= part (str/trim part)))
                {:error "Target Lemma marker '**...**' must not have leading or trailing whitespace."}

                target?
                (recur (inc idx)
                       (conj segments {:text part :target? true})
                       (conj targets part))

                (seq part)
                (recur (inc idx)
                       (conj segments {:text part :target? false})
                       targets)

                :else
                (recur (inc idx) segments targets)))))))))

(defn strip-example-markers
  "Remove inline ** target Lemma markers from a Polish Example Sentence."
  [text]
  (str/replace (or text "") "**" ""))

(defn- merge-plain-text
  [left right]
  (let [combined (str left right)
        collapsed (-> combined
                      (str/replace #"[ \t]{2,}" " ")
                      (str/replace #"[ \t]+([,.;:!?…])" "$1"))]
    collapsed))

(defn blank-example-sentence
  "Replace marked target Lemma spans with a uniform blank ('___') for EN -> PL fronts.
   For inherently reflexive verbs with separated 'się', elides standalone marked 'się' so only
   a single uniform blank appears with zero reflexivity leak."
  ([polish]
   (blank-example-sentence polish {}))
  ([polish {:keys [inherently-reflexive?]}]
   (let [parsed (parse-example-sentence polish)]
     (if (or (:error parsed) (empty? (:targets parsed)))
       (let [plain (strip-example-markers polish)]
         {:text plain
          :segments [{:text plain :blank? false}]})
       (let [elide-split-sie? (and inherently-reflexive?
                                   (some #(not (standalone-sie-text? %)) (:targets parsed)))
             raw-segments
             (reduce
              (fn [acc {:keys [text target?]}]
                (cond
                  (and target? elide-split-sie? (standalone-sie-text? text))
                  acc

                  target?
                  (conj acc {:text example-blank :blank? true})

                  (and (seq acc) (not (:blank? (peek acc))))
                  (conj (pop acc) {:text (merge-plain-text (:text (peek acc)) text) :blank? false})

                  :else
                  (conj acc {:text text :blank? false})))
              []
              (:segments parsed))
             cleaned
             (vec
              (keep-indexed
               (fn [idx {:keys [text blank?] :as seg}]
                 (if blank?
                   seg
                   (let [t (cond-> text
                             (zero? idx) (str/replace #"\A[ \t]+" "")
                             (= idx (dec (count raw-segments))) (str/replace #"[ \t]+\z" ""))
                         t (str/replace t #"[ \t]+([,.;:!?…])" "$1")]
                     (when (seq t)
                       {:text t :blank? false}))))
               raw-segments))]
         {:text (apply str (map :text cleaned))
          :segments cleaned})))))

(defn example-sentence-validation-errors
  "Validate that every Core and Extended Sense Example Sentence has valid **...** target Lemma markers,
   forms a self-contained sentence, and leaves zero unblanked obligatory 'się' on inherently reflexive verbs."
  [{:keys [slug senses extended-senses] :as profile}]
  (let [reflexive? (inherently-reflexive-lemma? profile)
        tier-errors
        (fn [tier tier-senses]
          (for [[sense-idx {:keys [patterns]}] (map-indexed vector tier-senses)
                [ex-idx {:keys [polish]}] (map-indexed vector patterns)
                :let [parsed (parse-example-sentence polish)
                      plain (str/trim (strip-example-markers polish))
                      unmarked-text (when-not (:error parsed)
                                      (str/join " " (map :text (remove :target? (:segments parsed)))))]
                err (cond-> []
                      (:error parsed)
                      (conj (:error parsed))

                      (and (not (:error parsed)) (empty? (:targets parsed)))
                      (conj "Example Sentence must explicitly mark the inflected Lemma occurrence(s) with **...**.")

                      (and (seq plain) (not (re-find sentence-terminal-pattern plain)))
                      (conj "Example Sentence must be a self-contained sentence ending with terminal punctuation.")

                      (and reflexive?
                           (not (:error parsed))
                           (re-find standalone-sie-pattern (or unmarked-text "")))
                      (conj "Inherently reflexive verb Example Sentence must mark obligatory 'się' inside **...** so it never leaks unblanked."))]
            {:slug slug
             :tier tier
             :sense-index sense-idx
             :example-index ex-idx
             :polish polish
             :reason err}))
        core-errors (vec (tier-errors :senses senses))
        ext-errors (vec (tier-errors :extended-senses extended-senses))
        reflexive-core-missing-sie
        (when reflexive?
          (let [core-targets (mapcat (fn [{:keys [patterns]}]
                                       (mapcat #(:targets (parse-example-sentence (:polish %))) patterns))
                                     senses)]
            (when-not (some #(re-find standalone-sie-pattern %) core-targets)
              [{:slug slug
                :tier :senses
                :reason "Inherently reflexive verb Core Senses must include 'się' inside marked target Lemma spans."}])))]
    (vec (concat core-errors ext-errors reflexive-core-missing-sie))))

(defn- coverage-monotonicity-errors
  "Verify that any :cumulative-coverage values across entries ordered by ascending :rank are non-decreasing."
  [entries]
  (let [with-cov (->> entries
                      (filter #(and (number? (:rank %)) (number? (:cumulative-coverage %))))
                      (sort-by (juxt :rank :slug)))]
    (vec
     (keep (fn [[a b]]
             (when (< (double (:cumulative-coverage b)) (double (:cumulative-coverage a)))
               {:slug (:slug b)
                :rank (:rank b)
                :cumulative-coverage (:cumulative-coverage b)
                :previous-slug (:slug a)
                :previous-rank (:rank a)
                :previous-cumulative-coverage (:cumulative-coverage a)
                :reason "Cumulative corpus coverage must be monotonically non-decreasing across ascending ranks."}))
           (partition 2 1 with-cov)))))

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
        inflection-errors (vec (mapcat inflection-validation-errors entries))
        example-errors (vec (mapcat example-sentence-validation-errors entries))
        coverage-errors (coverage-monotonicity-errors entries)
        errors (vec (concat schema-errors duplicate-slugs dangling-links self-links inflection-errors example-errors coverage-errors))]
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

(def default-recall-direction
  "Default per-account recall direction mode for the Study Queue."
  :pl-to-en)

(def default-timezone
  "Default IANA timezone identifier for local calendar day boundaries."
  "UTC")

(def personal-note-max-length
  "Maximum character count for a plain-text per-Lemma Personal Note."
  1000)

(def default-daily-new-limit
  "Default per-account daily limit for newly introduced Study Cards."
  10)

(def default-expand-card-back-details
  "Default collapsed state for secondary details below Everyday core senses on revealed Study Card backs."
  false)

(defn study-card-focus-prompt
  "Return the adaptive top-of-card recall focus question based on StudyDirection and Core Sense count."
  [direction core-sense-count]
  (let [multi? (> (long (or core-sense-count 0)) 1)]
    (case direction
      :en-to-pl
      (if multi?
        "What lemma has these meanings?"
        "What lemma has this meaning?")
      (if multi?
        "What are the meanings of this lemma? Focus first on primary meaning (numbered 1)."
        "What is the meaning of this lemma?"))))

(def extra-new-cards-batch-size
  "Default batch size when a learner explicitly requests extra new Study Cards."
  5)

(def review-ahead-window-hours
  "Default lookahead window in hours for optional review-ahead batches."
  24)

(def review-ahead-batch-size
  "Default maximum number of Study Cards unlocked by one review-ahead batch."
  10)

(def forecast-rolling-window-days
  "Rolling calendar-day window length used to compute actual daily new-card pace."
  14)

(def forecast-min-active-days
  "Minimum distinct active days in the rolling window before switching from daily-limit cold-start estimate."
  3)

(def preview-storage-ttl-days
  "Maximum local browser retention window in days for signed-out Study preview activity."
  7)

(def preview-max-reviews
  "Maximum number of locally recorded preview reviews accepted for preview rendering or sign-in migration."
  200)

(def ms-per-hour
  "Number of milliseconds in one hour."
  (* 60 60 1000))

(def forecast-rank-milestones
  "Ordered vocabulary rank milestones shown in the completion forecast."
  [{:id :top-100 :label "Top 100" :max-rank 100}
   {:id :top-500 :label "Top 500" :max-rank 500}
   {:id :top-1000 :label "Top 1,000" :max-rank 1000}
   {:id :overall :label "All active lemmas" :max-rank nil}])

(def ^:private direction-order
  {:pl-to-en 0
   :en-to-pl 1})

(def ^:private opposite-direction
  {:pl-to-en :en-to-pl
   :en-to-pl :pl-to-en})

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

(defn parse-zone-id
  "Parse an IANA timezone identifier string into a ZoneId, returning nil when invalid."
  [tz]
  (when (and (string? tz) (not (str/blank? tz)))
    (try
      (ZoneId/of (str/trim tz))
      (catch DateTimeException _
        nil))))

(defn resolve-zone-id
  "Return a valid ZoneId for tz, falling back to UTC."
  [tz]
  (or (parse-zone-id tz) ZoneOffset/UTC))

(defn local-date-for
  "Return the java.time.LocalDate for epoch-ms in zone."
  ^LocalDate [epoch-ms ^ZoneId zone]
  (.toLocalDate (.atZone (Instant/ofEpochMilli (long epoch-ms)) zone)))

(defn local-day-key
  "Return the ISO local calendar date string (YYYY-MM-DD) for epoch-ms in zone."
  [epoch-ms ^ZoneId zone]
  (str (local-date-for epoch-ms zone)))

(def ^:private utc-zone
  (ZoneId/of "UTC"))

(defn utc-day-key
  "Return the YYYY-MM-DD UTC calendar date string for epoch milliseconds."
  [ms]
  (local-day-key ms utc-zone))

(defn surrounding-utc-day-keys
  "Return the 5 UTC date keys spanning [D-2..D+2] around ms to cover any IANA timezone local calendar day."
  [ms]
  (let [d (local-date-for ms utc-zone)]
    (mapv #(str (.plusDays d (long %))) [-2 -1 0 1 2])))

(defn same-local-day?
  "Return true when two epoch-millisecond timestamps fall on the same local calendar day in zone."
  [ms-a ms-b ^ZoneId zone]
  (boolean
   (and (some? ms-a)
        (some? ms-b)
        (= (local-day-key ms-a zone) (local-day-key ms-b zone)))))

(defn next-local-day-start-ms
  "Return the epoch-millisecond timestamp for 00:00 of the next local calendar day after epoch-ms in zone."
  [epoch-ms ^ZoneId zone]
  (let [local-date (local-date-for epoch-ms zone)]
    (.toEpochMilli (.toInstant (.atStartOfDay (.plusDays local-date 1) zone)))))

(defn enabled-directions
  "Return the ordered vector of StudyDirection keywords enabled by recall-direction."
  [recall-direction]
  (case recall-direction
    :en-to-pl [:en-to-pl]
    :both [:pl-to-en :en-to-pl]
    [:pl-to-en]))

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

(defn personal-note-tag
  "Deterministic event-store tag scoping CAS checks to one learner's Personal Note for a Lemma."
  [user-id slug]
  [:personal-note
   (UUID/nameUUIDFromBytes (.getBytes (str user-id ":" slug) StandardCharsets/UTF_8))])

(defn study-settings-tag
  "Event-store tag scoping CAS checks to one learner's FSRS-6 study settings."
  [user-id]
  [:study-settings user-id])

(defn study-pacing-tag
  "Event-store tag scoping CAS checks to one learner's same-day study pacing requests."
  [user-id]
  [:study-pacing user-id])

(defn effective-study-params
  "Convert stored study settings into a cljc-fsrs parameter map with official FSRS-6 defaults."
  [stored-settings]
  (if stored-settings
    {:weights (mapv double (:weights stored-settings))
     :request-retention (double (:request-retention stored-settings))
     :maximum-interval (long (:maximum-interval stored-settings))}
    default-study-settings))

(defn effective-study-settings
  "Return effective FSRS-6 parameters together with recall direction, local timezone, daily new-card limit, and card-back extra-details preference."
  [stored-settings]
  (assoc (effective-study-params stored-settings)
         :recall-direction (or (:recall-direction stored-settings) default-recall-direction)
         :timezone (or (:timezone stored-settings) default-timezone)
         :daily-new-limit (if (some? (:daily-new-limit stored-settings))
                            (long (:daily-new-limit stored-settings))
                            default-daily-new-limit)
         :expand-card-back-details (if (some? (:expand-card-back-details stored-settings))
                                     (boolean (:expand-card-back-details stored-settings))
                                     default-expand-card-back-details)))

(defn resolve-settings-weights
  "Determine the candidate 21-weight vector for an FSRS-6 settings update."
  [command existing-settings]
  (cond
    (:reset-weights command) (:weights default-study-settings)
    (some? (:weights command)) (:weights command)
    (and (contains? command :weights) (nil? (:weights command))) (:weights default-study-settings)
    (:weights existing-settings) (:weights existing-settings)
    :else (:weights default-study-settings)))

(defn resolve-settings-recall-direction
  "Determine the effective recall direction for a study settings update."
  [command existing-settings]
  (or (:recall-direction command)
      (:recall-direction existing-settings)
      default-recall-direction))

(defn resolve-settings-daily-new-limit
  "Determine the effective daily new-card limit for a study settings update."
  [command existing-settings]
  (cond
    (and (contains? command :daily-new-limit) (some? (:daily-new-limit command)))
    (long (:daily-new-limit command))

    (some? (:daily-new-limit existing-settings))
    (long (:daily-new-limit existing-settings))

    :else
    default-daily-new-limit))

(defn resolve-settings-expand-card-back-details
  "Determine the effective card-back extra-details preference for a study settings update."
  [command existing-settings]
  (cond
    (contains? command :expand-card-back-details)
    (boolean (:expand-card-back-details command))

    (some? (:expand-card-back-details existing-settings))
    (boolean (:expand-card-back-details existing-settings))

    :else
    default-expand-card-back-details))

(defn resolve-settings-timezone
  "Validate and resolve the IANA timezone identifier for a study settings update."
  [command existing-settings]
  (let [raw (:timezone command)]
    (cond
      (and (contains? command :timezone) (some? raw))
      (if-let [zone (parse-zone-id raw)]
        {:timezone (.getId zone)}
        {:error (str "Invalid IANA timezone identifier: " raw)})

      (and (contains? command :timezone) (nil? raw))
      {:timezone default-timezone}

      (seq (:timezone existing-settings))
      {:timezone (:timezone existing-settings)}

      :else
      {:timezone default-timezone})))

(defn normalize-personal-note
  "Trim and normalize a plain-text Personal Note, returning {:note text-or-nil} or {:error message}."
  [raw-note]
  (if (nil? raw-note)
    {:note nil}
    (let [normalized (-> (str raw-note)
                         (str/replace "\r\n" "\n")
                         (str/replace "\r" "\n")
                         str/trim)]
      (cond
        (str/blank? normalized)
        {:note nil}

        (> (count normalized) personal-note-max-length)
        {:error (str "Personal note must be at most " personal-note-max-length " characters.")}

        :else
        {:note normalized}))))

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

(defn advanced-fsrs-customized?
  "Return true when desired retention, maximum interval, or FSRS-6 weights differ from official defaults."
  [settings]
  (let [effective (effective-study-settings settings)]
    (boolean
     (or (not= (double (:request-retention effective))
               (double (:request-retention default-study-settings)))
         (not= (long (:maximum-interval effective))
               (long (:maximum-interval default-study-settings)))
         (custom-weights? (:weights effective))))))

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
  "Fold per-learner Study Card review and account-erasure events into the current FSRS-6 schedule state."
  [state event]
  (if (= :lemma/account-data-erased (:event/type event))
    (assoc state :erased true :revision (:event/id event))
    (let [first-reviewed (or (:first-reviewed-ms state)
                             (:reviewed-at-ms event)
                             (:last-repeat-ms event))]
      (assoc
       (select-keys event [:user-id :slug :direction :fsrs-version :state :step
                           :stability :difficulty :elapsed-days :scheduled-days
                           :reps :lapses :due-ms :last-repeat-ms])
       :first-reviewed-ms first-reviewed
       :erased false
       :revision (:event/id event)))))

(defn known-lemma-state
  "Fold per-learner Known Lemma and account-erasure events into the current Known Lemma state."
  [state event]
  (if (= :lemma/account-data-erased (:event/type event))
    (assoc state
           :known false
           :updated-at-ms (:erased-at-ms event)
           :revision (:event/id event))
    (assoc
     (select-keys event [:user-id :slug :known :updated-at-ms])
     :revision (:event/id event))))

(defn personal-note-state
  "Fold per-learner Personal Note and account-erasure events into the current Personal Note state."
  [state event]
  (if (= :lemma/account-data-erased (:event/type event))
    (assoc state
           :note nil
           :updated-at-ms (:erased-at-ms event)
           :revision (:event/id event))
    (assoc
     (select-keys event [:user-id :slug :note :updated-at-ms])
     :revision (:event/id event))))

(defn study-settings-state
  "Fold per-learner FSRS-6 settings and account-erasure events into the current settings state."
  [state event]
  (if (= :lemma/account-data-erased (:event/type event))
    (assoc state
           :erased true
           :updated-at-ms (:erased-at-ms event)
           :revision (:event/id event))
    (-> (select-keys event [:user-id :request-retention :maximum-interval :weights :updated-at-ms])
        (assoc :recall-direction (or (:recall-direction event) default-recall-direction)
               :timezone (or (:timezone event) default-timezone)
               :daily-new-limit (if (some? (:daily-new-limit event))
                                  (long (:daily-new-limit event))
                                  default-daily-new-limit)
               :expand-card-back-details (if (some? (:expand-card-back-details event))
                                           (boolean (:expand-card-back-details event))
                                           default-expand-card-back-details)
               :erased false
               :revision (:event/id event)))))

(defn study-pacing-state
  "Fold same-day study-ahead pacing requests, completions, and account-erasure events into per-account pacing state."
  [state event]
  (case (:event/type event)
    :lemma/account-data-erased
    {:user-id (:user-id event)
     :local-day nil
     :extra-new-allowance 0
     :review-ahead-started-ms nil
     :review-ahead-until-ms nil
     :review-ahead-remaining 0
     :review-ahead-completed #{}
     :request-revision nil
     :revision (:event/id event)}

    :lemma/extra-new-cards-requested
    (let [same-day? (and (:user-id state) (= (:local-day state) (:local-day event)))
          prev-extra (if same-day? (long (or (:extra-new-allowance state) 0)) 0)]
      {:user-id (:user-id event)
       :local-day (:local-day event)
       :extra-new-allowance (+ prev-extra (long (:batch-size event)))
       :review-ahead-started-ms (when same-day? (:review-ahead-started-ms state))
       :review-ahead-until-ms (when same-day? (:review-ahead-until-ms state))
       :review-ahead-remaining (if same-day? (long (or (:review-ahead-remaining state) 0)) 0)
       :review-ahead-completed (if same-day? (or (:review-ahead-completed state) #{}) #{})
       :request-revision (:event/id event)
       :revision (:event/id event)})

    :lemma/review-ahead-requested
    (let [same-day? (and (:user-id state) (= (:local-day state) (:local-day event)))
          prev-extra (if same-day? (long (or (:extra-new-allowance state) 0)) 0)]
      {:user-id (:user-id event)
       :local-day (:local-day event)
       :extra-new-allowance prev-extra
       :review-ahead-started-ms (:started-at-ms event)
       :review-ahead-until-ms (:until-ms event)
       :review-ahead-remaining (long (:batch-size event))
       :review-ahead-completed #{}
       :request-revision (:event/id event)
       :revision (:event/id event)})

    :lemma/study-card-reviewed
    (if (:user-id state)
      (let [remaining (long (or (:review-ahead-remaining state) 0))
            started-ms (:review-ahead-started-ms state)
            until-ms (:review-ahead-until-ms state)
            reviewed-at (:reviewed-at-ms event)
            completed (or (:review-ahead-completed state) #{})
            consume-ahead? (and (:review-ahead event)
                                (pos? remaining)
                                (some? started-ms)
                                (some? until-ms)
                                (>= reviewed-at started-ms)
                                (<= reviewed-at until-ms))]
        (assoc state
               :review-ahead-remaining (if consume-ahead? (dec remaining) remaining)
               :review-ahead-completed (if consume-ahead?
                                         (conj completed [(:slug event) (:direction event)])
                                         completed)
               :revision (:event/id event)))
      {:user-id (:user-id event)
       :local-day nil
       :extra-new-allowance 0
       :review-ahead-started-ms nil
       :review-ahead-until-ms nil
       :review-ahead-remaining 0
       :review-ahead-completed #{}
       :request-revision nil
       :revision (:event/id event)})))

(defn account-data-erased-event
  "Build the :lemma/account-data-erased event for purging live study projections of a deleted account."
  [user-id {:keys [schedule-keys known-slugs note-slugs stream-days has-settings has-pacing]} erased-at-ms]
  (es/->event {:type :lemma/account-data-erased
               :tags #{[:user user-id]}
               :body {:user-id user-id
                      :schedule-keys (vec schedule-keys)
                      :known-slugs (vec known-slugs)
                      :note-slugs (vec note-slugs)
                      :stream-days (vec stream-days)
                      :has-settings (boolean has-settings)
                      :has-pacing (boolean has-pacing)
                      :erased-at-ms (long erased-at-ms)}}))

(defn study-schedule-transition
  "Build an event and CAS guard for recording one learner's review on one Study Card."
  ([existing-schedule body]
   (study-schedule-transition existing-schedule body nil))
  ([existing-schedule body trailing-events]
   (let [user-id (:user-id body)
         slug (:slug body)
         direction (:direction body)
         s-tag (study-schedule-tag user-id slug direction)
         primary (es/->event {:type :lemma/study-card-reviewed
                              :tags #{[:user user-id] (slug-tag slug) s-tag}
                              :body body})]
     {:command-result/events (vec (cons primary trailing-events))
      :command-result/cas {:types events/schedule-types
                           :tags #{s-tag}
                           :reverse? true
                           :limit 1
                           :predicate-fn (fn [history]
                                           (= (:revision existing-schedule)
                                              (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
      :command/result body})))

(defn known-lemma-transition
  "Build an event and CAS guard for marking or restoring one learner's Known Lemma."
  ([existing-mark body]
   (known-lemma-transition existing-mark body nil))
  ([existing-mark body trailing-events]
   (let [user-id (:user-id body)
         slug (:slug body)
         k-tag (known-lemma-tag user-id slug)
         primary (es/->event {:type :lemma/known-lemma-updated
                              :tags #{[:user user-id] (slug-tag slug) k-tag}
                              :body body})]
     {:command-result/events (vec (cons primary trailing-events))
      :command-result/cas {:types events/known-lemma-types
                           :tags #{k-tag}
                           :reverse? true
                           :limit 1
                           :predicate-fn (fn [history]
                                           (= (:revision existing-mark)
                                              (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
      :command/result body})))

(defn personal-note-transition
  "Build an event and CAS guard for creating, updating, or clearing one learner's Personal Note."
  [existing-note body]
  (let [user-id (:user-id body)
        slug (:slug body)
        n-tag (personal-note-tag user-id slug)]
    {:command-result/events [(es/->event {:type :lemma/personal-note-updated
                                          :tags #{[:user user-id] (slug-tag slug) n-tag}
                                          :body body})]
     :command-result/cas {:types events/personal-note-types
                          :tags #{n-tag}
                          :reverse? true
                          :limit 1
                          :predicate-fn (fn [history]
                                          (= (:revision existing-note)
                                             (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
     :command/result body}))

(defn study-settings-transition
  "Build an event and CAS guard for updating one learner's FSRS-6 settings."
  ([existing-settings body]
   (study-settings-transition existing-settings body nil nil))
  ([existing-settings body trailing-events datastar-signals]
   (let [user-id (:user-id body)
         tag (study-settings-tag user-id)
         primary (es/->event {:type :lemma/study-settings-updated
                              :tags #{[:user user-id] tag}
                              :body body})]
     (cond-> {:command-result/events (vec (cons primary trailing-events))
              :command-result/cas {:types events/study-settings-types
                                   :tags #{tag}
                                   :reverse? true
                                   :limit 1
                                   :predicate-fn (fn [history]
                                                   (= (:revision existing-settings)
                                                      (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
              :command/result body}
       (seq datastar-signals)
       (assoc :datastar/signals datastar-signals)))))

(defn study-pacing-transition
  "Build an event and CAS guard for recording a learner's same-day extra-new or review-ahead request."
  ([existing-pacing event-type body]
   (study-pacing-transition existing-pacing event-type body nil))
  ([existing-pacing event-type body leading-events]
   (let [user-id (:user-id body)
         tag (study-pacing-tag user-id)
         primary (es/->event {:type event-type
                              :tags #{[:user user-id] tag}
                              :body body})]
     {:command-result/events (vec (concat leading-events [primary]))
      :command-result/cas {:types events/study-pacing-request-types
                           :tags #{tag}
                           :reverse? true
                           :limit 1
                           :predicate-fn (fn [history]
                                           (= (:request-revision existing-pacing)
                                              (reduce (fn [_ e] (reduced (:event/id e))) nil history)))}
      :command/result body})))

;; --- Calendar-Day Study Stream & Caught-Up Milestones ---

(def ^:private stream-entry-kind-order
  {:review 0
   :known 0
   :caught-up 1
   :extra-new 2
   :review-ahead 2})

(defn caught-up-summary-text
  "Build the concise learner-facing pacing summary text for an 'All caught up for today' box."
  [{:keys [active-lemmas effective-daily-new-limit new-introduced-today can-study-extra-new? buried-count]}]
  (let [active-lemmas (long (or active-lemmas 0))
        eff-limit (long (or effective-daily-new-limit 0))
        intro-today (long (or new-introduced-today 0))
        buried (long (or buried-count 0))]
    (cond
      (zero? active-lemmas)
      "Publish Polish Lemma Profiles to begin studying."

      (and (zero? eff-limit) can-study-extra-new?)
      "No reviews are due right now, and your daily new-card limit is set to 0 for a review-only day."

      (and (pos? intro-today) can-study-extra-new?)
      (str "You've finished all due reviews and today's " eff-limit
           " new-card allowance. Your daily new-card limit resets on your next local calendar day.")

      (pos? buried)
      (str "No Polish Study Cards are due right now. "
           buried
           (if (= 1 buried)
             " sibling direction card is buried until tomorrow so seeing the answer today does not distort recall."
             " sibling direction cards are buried until tomorrow so seeing the answers today does not distort recall."))

      :else
      "No Polish Study Cards are due right now.")))

(defn caught-up-milestone-payload
  "Build a :lemma/study-caught-up-reached event payload capturing pacing state at the moment a learner caught up."
  [user-id queue-snapshot at-ms]
  (let [{:keys [counts pacing next-due-ms]} queue-snapshot
        eff-limit (long (or (:effective-daily-new-limit pacing) 0))
        intro-today (long (or (:new-introduced-today pacing) 0))
        buried (long (or (:buried counts) 0))
        can-extra? (boolean (:can-study-extra-new? pacing))
        ahead-avail (long (or (:review-ahead-available pacing) 0))
        extra-batch (long (or (:extra-new-batch-size pacing) extra-new-cards-batch-size))
        ahead-batch (long (or (:review-ahead-batch-size pacing) review-ahead-batch-size))
        ahead-hours (long (or (:review-ahead-window-hours pacing) review-ahead-window-hours))]
    {:user-id user-id
     :local-day (:local-day pacing)
     :reached-at-ms (long at-ms)
     :effective-daily-new-limit eff-limit
     :new-introduced-today intro-today
     :buried-count buried
     :next-due-ms next-due-ms
     :can-study-extra-new can-extra?
     :review-ahead-available ahead-avail
     :extra-new-batch-size extra-batch
     :review-ahead-batch-size ahead-batch
     :review-ahead-window-hours ahead-hours
     :summary (caught-up-summary-text
               {:active-lemmas (:total-active-lemmas counts)
                :effective-daily-new-limit eff-limit
                :new-introduced-today intro-today
                :can-study-extra-new? can-extra?
                :buried-count buried})}))

(defn study-caught-up-event
  "Create a :lemma/study-caught-up-reached event for a learner."
  [user-id payload]
  (es/->event {:type :lemma/study-caught-up-reached
               :tags #{[:user user-id]}
               :body payload}))

(defn study-stream-route
  "Route Study Stream domain events into per-account UTC-day buckets, omitting non-Study Known Lemma changes."
  [event]
  (let [user-id (:user-id event)
        ev-id (:event/id event)]
    (when (and user-id ev-id)
      (case (:event/type event)
        :lemma/study-card-reviewed
        (let [at-ms (long (:reviewed-at-ms event))
              utc-day (utc-day-key at-ms)
              entry {:id ev-id
                     :kind :review
                     :at-ms at-ms
                     :slug (:slug event)
                     :direction (:direction event)
                     :rating (:rating event)
                     :review-ahead (boolean (:review-ahead event))}]
          [[[user-id utc-day] {:user-id user-id :utc-day utc-day :entry entry}]])

        :lemma/known-lemma-updated
        (if (and (:known event) (= :study (:source event)))
          (let [at-ms (long (:updated-at-ms event))
                utc-day (utc-day-key at-ms)
                entry {:id ev-id
                       :kind :known
                       :at-ms at-ms
                       :slug (:slug event)
                       :direction (or (:direction event) default-study-direction)}]
            [[[user-id utc-day] {:user-id user-id :utc-day utc-day :entry entry}]])
          [])

        :lemma/study-caught-up-reached
        (let [at-ms (long (:reached-at-ms event))
              utc-day (utc-day-key at-ms)
              entry (assoc (select-keys event [:effective-daily-new-limit
                                               :new-introduced-today
                                               :buried-count
                                               :next-due-ms
                                               :can-study-extra-new
                                               :review-ahead-available
                                               :extra-new-batch-size
                                               :review-ahead-batch-size
                                               :review-ahead-window-hours
                                               :summary])
                           :id ev-id
                           :kind :caught-up
                           :at-ms at-ms)]
          [[[user-id utc-day] {:user-id user-id :utc-day utc-day :entry entry}]])

        :lemma/extra-new-cards-requested
        (let [at-ms (long (:requested-at-ms event))
              utc-day (utc-day-key at-ms)
              entry {:id ev-id
                     :kind :extra-new
                     :at-ms at-ms
                     :batch-size (long (:batch-size event))}]
          [[[user-id utc-day] {:user-id user-id :utc-day utc-day :entry entry}]])

        :lemma/review-ahead-requested
        (let [at-ms (long (:started-at-ms event))
              utc-day (utc-day-key at-ms)
              span-ms (max ms-per-hour (- (long (:until-ms event)) at-ms))
              window-hours (max 1 (long (Math/round (/ (double span-ms) (double ms-per-hour)))))
              entry {:id ev-id
                     :kind :review-ahead
                     :at-ms at-ms
                     :batch-size (long (:batch-size event))
                     :window-hours window-hours}]
          [[[user-id utc-day] {:user-id user-id :utc-day utc-day :entry entry}]])

        :lemma/account-data-erased
        (mapv (fn [utc-day]
                [[user-id utc-day] {:user-id user-id :utc-day utc-day :erase? true :revision ev-id}])
              (:stream-days event))

        []))))

(defn study-stream-state
  "Fold routed Study Stream entries into a per-account UTC-day chronological vector."
  [state {:keys [user-id utc-day entry erase? revision]}]
  (if erase?
    {:user-id user-id
     :utc-day utc-day
     :entries []
     :revision revision}
    (let [existing (or (:entries state) [])
          already? (some #(= (:id %) (:id entry)) existing)
          entries (if already? existing (conj existing entry))]
      {:user-id user-id
       :utc-day utc-day
       :entries entries
       :revision (:id entry)})))

(defn today-raw-stream-entries
  "Filter and chronologically order raw Study Stream entries falling in the current local calendar day."
  [raw-entries at-ms ^ZoneId zone]
  (->> (or raw-entries [])
       (filter (fn [e]
                 (and (integer? (:at-ms e))
                      (<= (long (:at-ms e)) (long at-ms))
                      (same-local-day? (long (:at-ms e)) (long at-ms) zone))))
       (map-indexed (fn [idx e] [idx e]))
       (sort-by (fn [[idx e]]
                  [(long (:at-ms e))
                   (get stream-entry-kind-order (:kind e) 0)
                   idx]))
       (mapv second)))

(defn stream-section-header
  "Build a continuation or later-return section header item for the Study Stream."
  [section-kind id {:keys [batch-size window-hours]}]
  (case section-kind
    :extra-new
    {:kind :section-header
     :id id
     :section-kind :extra-new
     :title "Extra new cards"
     :subtitle (if batch-size
                 (str "You chose to learn +" batch-size " extra new cards beyond today's daily limit.")
                 "You chose to learn extra new cards beyond today's daily limit.")}

    :review-ahead
    {:kind :section-header
     :id id
     :section-kind :review-ahead
     :title "Reviewing ahead"
     :subtitle (if window-hours
                 (str "You chose to review upcoming cards due within the next " window-hours " hours ahead of schedule.")
                 "You chose to review upcoming cards ahead of schedule.")}

    {:kind :section-header
     :id id
     :section-kind :newly-due
     :title "Newly due cards"
     :subtitle "Cards that became due later today after you caught up."}))

(defn- drop-trailing-active-caught-up
  "When the active end of the Study Stream is caught up right now, omit the trailing active caught-up milestone (and any empty continuation after it) from history so it is not duplicated."
  [entries]
  (let [n (count entries)]
    (cond
      (zero? n) entries

      (= :caught-up (:kind (peek entries)))
      (recur (pop entries))

      (and (>= n 2)
           (contains? #{:extra-new :review-ahead} (:kind (peek entries)))
           (= :caught-up (:kind (nth entries (- n 2)))))
      (recur (subvec entries 0 (- n 2)))

      :else
      entries)))

(defn- dedupe-consecutive-caught-up
  "Collapse consecutive caught-up milestones so only the latest snapshot before subsequent activity remains."
  [entries]
  (reduce
   (fn [acc e]
     (if (and (= :caught-up (:kind e))
              (= :caught-up (:kind (peek acc))))
       (conj (pop acc) e)
       (conj acc e)))
   []
   entries))

;; --- Production Prompt Projection ---

(def ^:private polish-diacritic-pattern
  #"[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")

(def ^:private single-quoted-span-pattern
  #"(?<!\p{L})'[^']+'(?!\p{L})")

(defn- profile-polish-tokens
  "Collect lowercase Polish tokens belonging to a Lemma Profile's headword, slug, and surface forms."
  [profile]
  (into #{}
        (map #(.toLowerCase ^String % Locale/ROOT))
        (concat (str/split (or (:lemma profile) "") #"\s+")
                (when (seq (:slug profile)) [(:slug profile)])
                (map :form (:surface-forms profile)))))

(defn- strip-polish-parentheticals
  "Remove parenthetical clauses that quote Polish phrases, contain Polish diacritics, or name target Lemma forms."
  [text target-tokens]
  (-> (or text "")
      (str/replace #"\s*\(([^()]*)\)"
                   (fn [[full inner]]
                     (let [inner-tokens (set (re-seq #"\p{L}+" (.toLowerCase ^String inner Locale/ROOT)))]
                       (if (or (re-find single-quoted-span-pattern inner)
                               (re-find polish-diacritic-pattern inner)
                               (some target-tokens inner-tokens))
                         ""
                         full))))
      (str/replace #"\s+([,;:.!?])" "$1")
      (str/replace #"\s{2,}" " ")
      str/trim))

(defn- clause-has-polish-leak?
  "Return true when a disambiguation clause contains Polish diacritics, Polish citations, or target Lemma tokens."
  [clause target-tokens]
  (let [without-english-quote (str/replace clause #"(?i)\bEnglish\s+'[^']+'" "English")
        tokens (set (re-seq #"\p{L}+" (.toLowerCase ^String without-english-quote Locale/ROOT)))]
    (boolean
     (or (re-find polish-diacritic-pattern clause)
         (re-find single-quoted-span-pattern without-english-quote)
         (some #(and (>= (count %) 4) (contains? target-tokens %)) tokens)))))

(defn sanitize-production-gloss
  "Remove Polish citations and headword leaks from a Core Sense English gloss for EN -> PL card fronts."
  [gloss target-tokens]
  (let [stripped (strip-polish-parentheticals gloss target-tokens)
        parts (->> (str/split stripped #"\s*;\s*")
                   (remove (fn [part]
                             (or (str/blank? part)
                                 (re-find polish-diacritic-pattern part)
                                 (some (fn [quoted]
                                         (let [q-tokens (set (re-seq #"\p{L}+"
                                                                     (.toLowerCase ^String quoted Locale/ROOT)))]
                                           (or (re-find polish-diacritic-pattern quoted)
                                               (some target-tokens q-tokens))))
                                       (re-seq single-quoted-span-pattern part)))))
                   (map str/trim))
        joined (str/join "; " parts)]
    (if-not (str/blank? joined)
      joined
      (let [fallback (-> stripped
                         (str/replace single-quoted-span-pattern "")
                         (str/replace #"\s+([,;:.!?])" "$1")
                         (str/replace #"\s{2,}" " ")
                         str/trim)]
        (if (str/blank? fallback) stripped fallback)))))

(defn sanitize-production-cue
  "Return a concise, Polish-free English disambiguation cue from a Core Sense when-to-use description, or nil."
  [cue target-tokens]
  (let [stripped (strip-polish-parentheticals cue target-tokens)
        clauses (->> (str/split stripped #"\s*;\s*")
                     (map str/trim)
                     (remove str/blank?)
                     (keep (fn [clause]
                             (if-not (clause-has-polish-leak? clause target-tokens)
                               clause
                               (let [trimmed (str/replace
                                              clause
                                              #",?\s+(?:such as|including|for example|especially|like|often with|often followed by|or with common verbs|as well as|in fixed|in phrases)\b.*$"
                                              "")]
                                 (when (and (not= trimmed clause)
                                            (>= (count trimmed) 15)
                                            (not (clause-has-polish-leak? trimmed target-tokens)))
                                   trimmed))))))]
    (when (seq clauses)
      (let [joined (str/join "; " clauses)]
        (if (re-find #"[.!?]\z" joined) joined (str joined "."))))))

(defn recognition-prompt
  "Build numbered Polish-only Core Sense Example Sentences for a PL -> EN Study Card front, matching full Lemma Profile order."
  [profile]
  (let [ordered-senses (mapcat :senses (group-senses-by-pos (:senses profile)))]
    {:rank (:rank profile)
     :senses (vec
              (map-indexed
               (fn [idx {:keys [pos register patterns]}]
                 (cond-> {:number (inc idx)
                          :pos pos
                          :examples (mapv (fn [{:keys [polish]}]
                                            (let [parsed (parse-example-sentence polish)]
                                              {:polish polish
                                               :segments (if (:error parsed)
                                                           [{:text (strip-example-markers polish) :target? false}]
                                                           (:segments parsed))}))
                                          patterns)}
                   (seq register) (assoc :register register)))
               ordered-senses))}))

(defn production-prompt
  "Build a leak-free EN -> PL production Study Card front from active Core Senses with uniformly blanked Polish Example Sentences."
  [profile]
  (let [target-tokens (profile-polish-tokens profile)
        reflexive? (inherently-reflexive-lemma? profile)
        sense-groups (group-senses-by-pos (:senses profile))
        [sanitized-groups _]
        (reduce
         (fn [[groups next-num] {:keys [pos senses]}]
           (let [mapped-senses
                 (vec
                  (map-indexed
                   (fn [i {:keys [gloss when-to-use register patterns]}]
                     (let [clean-cue (sanitize-production-cue when-to-use target-tokens)
                           examples (mapv (fn [{:keys [polish english]}]
                                            (let [blanked (blank-example-sentence
                                                           polish
                                                           {:inherently-reflexive? reflexive?})]
                                              {:blanked-polish (:text blanked)
                                               :segments (:segments blanked)
                                               :english english}))
                                          patterns)]
                       (cond-> {:number (+ next-num i)
                                :gloss (sanitize-production-gloss gloss target-tokens)
                                :examples examples}
                         (seq clean-cue) (assoc :when-to-use clean-cue)
                         (and (seq register)
                              (not (re-find polish-diacritic-pattern register)))
                         (assoc :register register))))
                   senses))]
             [(conj groups {:pos pos
                            :start next-num
                            :senses mapped-senses})
              (+ next-num (count mapped-senses))]))
         [[] 1]
         sense-groups)]
    (cond-> {:rank (:rank profile)
             :pos-list (mapv :pos sanitized-groups)
             :sense-groups sanitized-groups}
      (get-in profile [:grammar :verb-aspect])
      (assoc :verb-aspect (get-in profile [:grammar :verb-aspect])))))

(defn sibling-buried?
  "Return true when a Study Card in :both mode is buried for the rest of the current local day because its sibling direction was reviewed today."
  [recall-direction schedule sibling-schedule at-ms zone]
  (boolean
   (and (= :both recall-direction)
        sibling-schedule
        (<= (:last-repeat-ms sibling-schedule) at-ms)
        (same-local-day? (:last-repeat-ms sibling-schedule) at-ms zone)
        (or (nil? schedule)
            (not (same-local-day? (:last-repeat-ms schedule) at-ms zone))
            (< (:last-repeat-ms schedule) (:last-repeat-ms sibling-schedule))))))

;; --- Study Status Rollup & Rolling Forecast ---

(defn direction-study-status
  "Map a single directional StudyCardSchedule (or nil) to :new, :learning, or :review."
  [schedule]
  (case (or (:state schedule) :new)
    :review :review
    (:learning :relearning) :learning
    :new))

(defn lemma-study-status
  "Compute a learner's conservative per-Lemma study status (:known, :new, :learning, :review) across enabled directions."
  [known? pl-sched en-sched recall-direction]
  (if known?
    :known
    (let [dirs (enabled-directions recall-direction)
          statuses (mapv (fn [dir]
                           (direction-study-status (if (= :pl-to-en dir) pl-sched en-sched)))
                         dirs)]
      (cond
        (every? #(= :new %) statuses) :new
        (every? #(= :review %) statuses) :review
        :else :learning))))

(defn direction-study-detail
  "Build per-direction study status metadata for a full Lemma Profile."
  [direction schedule]
  {:direction direction
   :status (direction-study-status schedule)
   :fsrs-state (or (:state schedule) :new)
   :reps (long (or (:reps schedule) 0))
   :lapses (long (or (:lapses schedule) 0))
   :due-ms (:due-ms schedule)
   :last-repeat-ms (:last-repeat-ms schedule)})

(defn lemma-study-summary
  "Build signed-in study status, per-direction detail, Known Lemma state, and Personal Note for a Lemma Profile."
  [slug known? schedules-by-key recall-direction personal-note]
  (let [pl-sched (get schedules-by-key [slug :pl-to-en])
        en-sched (get schedules-by-key [slug :en-to-pl])
        dirs (enabled-directions recall-direction)]
    {:study-status (lemma-study-status known? pl-sched en-sched recall-direction)
     :known? (boolean known?)
     :recall-direction recall-direction
     :personal-note personal-note
     :directions (mapv (fn [dir]
                         (direction-study-detail dir (if (= :pl-to-en dir) pl-sched en-sched)))
                       dirs)}))

(defn attach-reference-study-status
  "Annotate Reference browse or search entries with signed-in per-Lemma study status and Known state."
  [result known-slugs schedules-by-key recall-direction]
  (let [known-set (set known-slugs)]
    (update result :entries
            (fn [entries]
              (mapv (fn [{:keys [slug] :as entry}]
                      (let [known? (contains? known-set slug)
                            pl-sched (get schedules-by-key [slug :pl-to-en])
                            en-sched (get schedules-by-key [slug :en-to-pl])]
                        (assoc entry
                               :study-status (lemma-study-status known? pl-sched en-sched recall-direction)
                               :known? known?
                               :recall-direction recall-direction)))
                    entries)))))

(defn compute-progress-breakdown
  "Count active Lemmas in each conservative study status bucket (:new, :learning, :review, :known)."
  [active-profiles schedules-by-key known-set recall-direction]
  (let [counts (reduce (fn [acc {:keys [slug]}]
                         (let [known? (contains? known-set slug)
                               pl-sched (get schedules-by-key [slug :pl-to-en])
                               en-sched (get schedules-by-key [slug :en-to-pl])
                               st (lemma-study-status known? pl-sched en-sched recall-direction)]
                           (update acc st inc)))
                       {:new 0 :learning 0 :review 0 :known 0}
                       active-profiles)]
    (assoc counts :total (count active-profiles))))

(defn compute-rolling-pace
  "Compute rolling actual daily new-card pace over the recent window, with cold-start daily-limit fallback or paused state."
  [schedules-by-key daily-new-limit at-ms ^ZoneId zone]
  (let [today (local-date-for at-ms zone)
        window-start (.minusDays today (dec forecast-rolling-window-days))
        intro-dates (->> (vals schedules-by-key)
                         (keep (fn [sched]
                                 (let [intro-ms (or (:first-reviewed-ms sched) (:last-repeat-ms sched))]
                                   (when (and intro-ms (<= intro-ms at-ms))
                                     (local-date-for intro-ms zone)))))
                         vec)
        earliest-day (reduce (fn [acc ^LocalDate d]
                               (if (or (nil? acc) (.isBefore d acc)) d acc))
                             nil
                             intro-dates)
        in-window (filterv (fn [^LocalDate d]
                             (and (not (.isBefore d window-start))
                                  (not (.isAfter d today))))
                           intro-dates)
        new-in-window (count in-window)
        active-days (count (distinct in-window))
        span-days (if earliest-day
                    (long (min forecast-rolling-window-days
                               (max 1 (inc (.between ChronoUnit/DAYS earliest-day today)))))
                    0)
        use-rolling? (and (>= active-days forecast-min-active-days)
                          (pos? span-days)
                          (pos? new-in-window))
        rolling-pace (when use-rolling?
                       (/ (double new-in-window) (double span-days)))]
    (cond
      use-rolling?
      {:pace-source :rolling
       :effective-pace rolling-pace
       :rolling-pace rolling-pace
       :active-days-in-window active-days
       :new-cards-in-window new-in-window
       :window-span-days span-days
       :cold-start? false
       :paused? false
       :pace-label (format "%.1f new cards/day (%d-day rolling pace)" rolling-pace span-days)}

      (pos? (long daily-new-limit))
      {:pace-source :daily-limit
       :effective-pace (double daily-new-limit)
       :rolling-pace nil
       :active-days-in-window active-days
       :new-cards-in-window new-in-window
       :window-span-days span-days
       :cold-start? true
       :paused? false
       :pace-label (str daily-new-limit " new cards/day (estimated from your daily limit)")}

      :else
      {:pace-source :paused
       :effective-pace 0.0
       :rolling-pace nil
       :active-days-in-window active-days
       :new-cards-in-window new-in-window
       :window-span-days span-days
       :cold-start? true
       :paused? true
       :pace-label "Paused — daily new limit is 0 with no recent pace"})))

(defn- milestone-cumulative-coverage
  "Return the cumulative corpus coverage percentage of the highest-ranked active profile within max-rank, or nil."
  [active-profiles max-rank]
  (let [eligible (cond->> (filter #(number? (:cumulative-coverage %)) active-profiles)
                   max-rank (filter #(<= (:rank %) max-rank)))]
    (when (seq eligible)
      (double (:cumulative-coverage (apply max-key :rank eligible))))))

(defn compute-milestone-forecast
  "Compute completion ETAs and cumulative corpus coverage for upcoming rank milestones (Top 100, Top 500, Top 1,000, and overall active catalogue)."
  ([studyable-profiles schedules-by-key directions pace-info new-remaining-today at-ms ^ZoneId zone]
   (compute-milestone-forecast studyable-profiles studyable-profiles schedules-by-key directions pace-info new-remaining-today at-ms zone))
  ([studyable-profiles active-profiles schedules-by-key directions pace-info new-remaining-today at-ms ^ZoneId zone]
   (let [today (local-date-for at-ms zone)
         pace (double (:effective-pace pace-info))
         paused? (:paused? pace-info)]
     (mapv (fn [{:keys [id label max-rank]}]
             (let [matching (if max-rank
                              (filter #(<= (:rank %) max-rank) studyable-profiles)
                              studyable-profiles)
                   coverage (milestone-cumulative-coverage active-profiles max-rank)
                   total-lemmas (count matching)
                   total-cards (* total-lemmas (count directions))
                   remaining-cards (reduce
                                    (fn [acc {:keys [slug]}]
                                      (+ acc
                                         (count (filter (fn [dir]
                                                          (let [s (get schedules-by-key [slug dir])]
                                                            (or (nil? s) (= :new (:state s)))))
                                                        directions))))
                                    0
                                    matching)
                   remaining-lemmas (count
                                     (filter (fn [{:keys [slug]}]
                                               (some (fn [dir]
                                                       (let [s (get schedules-by-key [slug dir])]
                                                         (or (nil? s) (= :new (:state s)))))
                                                     directions))
                                             matching))
                   started-cards (- total-cards remaining-cards)
                   base (cond
                          (zero? remaining-cards)
                          {:id id
                           :label label
                           :max-rank max-rank
                           :status :complete
                           :total-lemmas total-lemmas
                           :remaining-lemmas 0
                           :total-cards total-cards
                           :started-cards started-cards
                           :remaining-new-cards 0
                           :eta-days 0
                           :eta-date (str today)}

                          (or paused? (<= pace 0.0))
                          {:id id
                           :label label
                           :max-rank max-rank
                           :status :paused
                           :total-lemmas total-lemmas
                           :remaining-lemmas remaining-lemmas
                           :total-cards total-cards
                           :started-cards started-cards
                           :remaining-new-cards remaining-cards
                           :eta-days nil
                           :eta-date nil}

                          :else
                          (let [eta-days (long (Math/ceil (/ (double remaining-cards) pace)))
                                extra-after-today (max 0 (- remaining-cards (long new-remaining-today)))
                                days-ahead (if (zero? extra-after-today)
                                             0
                                             (long (Math/ceil (/ (double extra-after-today) pace))))
                                eta-date (str (.plusDays today days-ahead))]
                            {:id id
                             :label label
                             :max-rank max-rank
                             :status :in-progress
                             :total-lemmas total-lemmas
                             :remaining-lemmas remaining-lemmas
                             :total-cards total-cards
                             :started-cards started-cards
                             :remaining-new-cards remaining-cards
                             :eta-days eta-days
                             :eta-date eta-date}))]
               (cond-> base
                 (some? coverage) (assoc :cumulative-coverage coverage))))
           forecast-rank-milestones))))

(defn- enrich-study-card
  "Prepare the active Study Card with live-resolved connections, Pronunciation Clip metadata, Personal Note, and card key."
  [{:keys [profile direction schedule state review-ahead?]} personal-note lookup-active-profile]
  (let [resolved-profile (attach-pronunciation-clip
                          (assoc profile :connections
                                 (resolve-connections (:connections profile)
                                                      lookup-active-profile
                                                      (:slug profile))))]
    (cond-> {:slug (:slug profile)
             :direction direction
             :profile resolved-profile
             :schedule schedule
             :state state
             :review-ahead? (boolean review-ahead?)
             :personal-note personal-note
             :card-key (str (:slug profile) ":" (name direction) ":" (or (:last-repeat-ms schedule) "new"))}
      (= :pl-to-en direction)
      (assoc :recognition-prompt (recognition-prompt resolved-profile))

      (= :en-to-pl direction)
      (assoc :production-prompt (production-prompt resolved-profile)))))

(defn- enrich-completed-stream-card
  "Prepare a completed Study Stream card with live-resolved connections, Pronunciation Clip metadata, directional prompt, and current Personal Note."
  [{:keys [id kind at-ms slug direction rating review-ahead]} history-index profile personal-note lookup-active-profile]
  (let [dir (or direction default-study-direction)
        resolved-profile (attach-pronunciation-clip
                          (assoc profile :connections
                                 (resolve-connections (:connections profile)
                                                      lookup-active-profile
                                                      (:slug profile))))
        action (if (= :known kind) :known rating)]
    (cond-> {:kind :completed-card
             :id (str id)
             :history-index history-index
             :at-ms at-ms
             :slug slug
             :direction dir
             :action action
             :review-ahead? (boolean review-ahead)
             :profile resolved-profile
             :personal-note personal-note}
      (= :pl-to-en dir)
      (assoc :recognition-prompt (recognition-prompt resolved-profile))

      (= :en-to-pl dir)
      (assoc :production-prompt (production-prompt resolved-profile)))))

(defn build-study-stream
  "Assemble the chronological calendar-day Study Stream items (completed cards, archived caught-up milestones, and continuation/return section headers)."
  [raw-entries active-profiles-by-slug notes-by-slug at-ms ^ZoneId zone current-card lookup-active-profile]
  (let [today-entries (today-raw-stream-entries raw-entries at-ms zone)
        active-filtered (filterv (fn [{:keys [kind slug]}]
                                   (if (contains? #{:review :known} kind)
                                     (contains? active-profiles-by-slug slug)
                                     true))
                                 today-entries)
        collapsed (dedupe-consecutive-caught-up active-filtered)
        trimmed (if (nil? current-card)
                  (drop-trailing-active-caught-up collapsed)
                  collapsed)
        {:keys [items after-caught-up?]}
        (reduce
         (fn [{:keys [items card-idx after-caught-up?]} entry]
           (case (:kind entry)
             (:review :known)
             (let [next-idx (inc card-idx)
                   profile (get active-profiles-by-slug (:slug entry))
                   items' (cond-> items
                            after-caught-up?
                            (conj (stream-section-header :newly-due (str "return-" (:id entry)) {})))
                   card (enrich-completed-stream-card entry
                                                      next-idx
                                                      profile
                                                      (get notes-by-slug (:slug entry))
                                                      lookup-active-profile)]
               {:items (conj items' card)
                :card-idx next-idx
                :after-caught-up? false})

             :caught-up
             {:items (conj items (assoc entry :kind :caught-up-milestone :id (str (:id entry))))
              :card-idx card-idx
              :after-caught-up? true}

             :extra-new
             {:items (conj items (stream-section-header :extra-new (str "extra-new-" (:id entry)) entry))
              :card-idx card-idx
              :after-caught-up? false}

             :review-ahead
             {:items (conj items (stream-section-header :review-ahead (str "review-ahead-" (:id entry)) entry))
              :card-idx card-idx
              :after-caught-up? false}

             {:items items :card-idx card-idx :after-caught-up? after-caught-up?}))
         {:items [] :card-idx 0 :after-caught-up? false}
         trimmed)]
    (if (and (some? current-card) after-caught-up?)
      (conj items (stream-section-header :newly-due "return-active" {}))
      items)))

(defn build-study-queue
  "Assemble a signed-in learner's prioritized FSRS-6 Study Queue, calendar-day Study Stream, daily pacing, progress breakdown, and rolling milestone forecast."
  ([active-profiles schedules-by-key known-slugs settings at-ms lookup-active-profile]
   (build-study-queue active-profiles schedules-by-key known-slugs {} settings nil at-ms nil lookup-active-profile nil))
  ([active-profiles schedules-by-key known-slugs notes-by-slug settings at-ms query-timezone lookup-active-profile]
   (build-study-queue active-profiles schedules-by-key known-slugs notes-by-slug settings nil at-ms query-timezone lookup-active-profile nil))
  ([active-profiles schedules-by-key known-slugs notes-by-slug settings pacing at-ms query-timezone lookup-active-profile]
   (build-study-queue active-profiles schedules-by-key known-slugs notes-by-slug settings pacing at-ms query-timezone lookup-active-profile nil))
  ([active-profiles schedules-by-key known-slugs notes-by-slug settings pacing at-ms query-timezone lookup-active-profile raw-stream-entries]
   (let [effective (effective-study-settings settings)
         params (select-keys effective [:weights :request-retention :maximum-interval])
         recall-direction (:recall-direction effective)
         daily-new-limit (:daily-new-limit effective)
         timezone-str (or (when-let [z (parse-zone-id query-timezone)] (.getId z))
                          (:timezone effective)
                          default-timezone)
         zone (resolve-zone-id timezone-str)
         today-key (local-day-key at-ms zone)
         directions (enabled-directions recall-direction)
         known-set (set known-slugs)
         known-profiles (filter #(contains? known-set (:slug %)) active-profiles)
         studyable-profiles (remove #(contains? known-set (:slug %)) active-profiles)
         candidate-cards
         (for [profile studyable-profiles
               direction directions
               :let [slug (:slug profile)
                     sched (get schedules-by-key [slug direction])
                     sibling-sched (get schedules-by-key [slug (get opposite-direction direction)])
                     buried? (sibling-buried? recall-direction sched sibling-sched at-ms zone)]]
           {:profile profile
            :direction direction
            :schedule sched
            :state (if sched (:state sched) :new)
            :buried? buried?})
         buried-cards (filter :buried? candidate-cards)
         eligible-cards (remove :buried? candidate-cards)
         due-learning (->> eligible-cards
                           (filter (fn [{:keys [schedule]}]
                                     (and schedule
                                          (contains? #{:learning :relearning} (:state schedule))
                                          (<= (:due-ms schedule) at-ms))))
                           (sort-by (fn [{:keys [schedule profile direction]}]
                                      [(:due-ms schedule) (:rank profile) (:slug profile)
                                       (get direction-order direction 0)])))
         due-review (->> eligible-cards
                         (filter (fn [{:keys [schedule]}]
                                   (and schedule
                                        (= :review (:state schedule))
                                        (<= (:due-ms schedule) at-ms))))
                         (sort-by (fn [{:keys [schedule profile direction]}]
                                    [(:due-ms schedule) (:rank profile) (:slug profile)
                                     (get direction-order direction 0)])))
         unstarted (->> eligible-cards
                        (filter (fn [{:keys [schedule]}]
                                  (or (nil? schedule) (= :new (:state schedule)))))
                        (sort-by (fn [{:keys [profile direction]}]
                                   [(:rank profile) (:slug profile) (get direction-order direction 0)])))
         same-day-pacing? (and pacing (= (:local-day pacing) today-key))
         extra-new-allowance (if same-day-pacing? (long (or (:extra-new-allowance pacing) 0)) 0)
         effective-daily-new-limit (+ daily-new-limit extra-new-allowance)
         new-introduced-today (count
                               (filter (fn [sched]
                                         (let [intro-ms (or (:first-reviewed-ms sched) (:last-repeat-ms sched))]
                                           (and intro-ms
                                                (<= intro-ms at-ms)
                                                (same-local-day? intro-ms at-ms zone))))
                                       (vals schedules-by-key)))
         new-remaining-today (max 0 (- effective-daily-new-limit new-introduced-today))
         new-eligible-today (if (pos? new-remaining-today)
                              (take new-remaining-today unstarted)
                              ())
         review-ahead-window-end-ms (+ at-ms (* review-ahead-window-hours ms-per-hour))
         review-ahead-candidates
         (->> eligible-cards
              (filter (fn [{:keys [schedule]}]
                        (and schedule
                             (not= :new (:state schedule))
                             (> (:due-ms schedule) at-ms)
                             (<= (:due-ms schedule) review-ahead-window-end-ms))))
              (sort-by (fn [{:keys [schedule profile direction]}]
                         [(:due-ms schedule) (:rank profile) (:slug profile)
                          (get direction-order direction 0)])))
         review-ahead-enabled? (boolean
                                (and same-day-pacing?
                                     (pos? (long (or (:review-ahead-remaining pacing) 0)))
                                     (some? (:review-ahead-started-ms pacing))
                                     (some? (:review-ahead-until-ms pacing))
                                     (> (:review-ahead-until-ms pacing) at-ms)))
         review-ahead-completed (if review-ahead-enabled?
                                  (or (:review-ahead-completed pacing) #{})
                                  #{})
         review-ahead-queue
         (if review-ahead-enabled?
           (->> eligible-cards
                (filter (fn [{:keys [profile direction schedule]}]
                          (and schedule
                               (not= :new (:state schedule))
                               (> (:due-ms schedule) at-ms)
                               (<= (:due-ms schedule) (:review-ahead-until-ms pacing))
                               (not (contains? review-ahead-completed [(:slug profile) direction])))))
                (sort-by (fn [{:keys [schedule profile direction]}]
                           [(:due-ms schedule) (:rank profile) (:slug profile)
                            (get direction-order direction 0)]))
                (take (long (:review-ahead-remaining pacing)))
                (map #(assoc % :review-ahead? true)))
           ())
         unbury-at-ms (next-local-day-start-ms at-ms zone)
         future-eligible-ms (keep (fn [{:keys [schedule]}]
                                    (when (and schedule
                                               (not= :new (:state schedule))
                                               (> (:due-ms schedule) at-ms))
                                      (:due-ms schedule)))
                                  eligible-cards)
         future-buried-ms (map (fn [{:keys [schedule]}]
                                 (if (and schedule (not= :new (:state schedule)))
                                   (max unbury-at-ms (:due-ms schedule))
                                   unbury-at-ms))
                               buried-cards)
         future-new-reset-ms (when (and (seq unstarted)
                                        (zero? new-remaining-today)
                                        (pos? daily-new-limit))
                               [unbury-at-ms])
         next-due-ms (reduce (fn [acc t] (if (or (nil? acc) (< t acc)) t acc))
                             nil
                             (concat future-eligible-ms future-buried-ms future-new-reset-ms))
         current-raw (or (first due-learning)
                         (first due-review)
                         (first new-eligible-today)
                         (first review-ahead-queue))
         current-card (when current-raw
                        (enrich-study-card current-raw
                                           (get notes-by-slug (get-in current-raw [:profile :slug]))
                                           lookup-active-profile))
         previews (when current-card
                    (preview-ratings (:schedule current-card) at-ms params))
         breakdown (compute-progress-breakdown active-profiles schedules-by-key known-set recall-direction)
         pace-info (compute-rolling-pace schedules-by-key daily-new-limit at-ms zone)
         milestones (compute-milestone-forecast
                     studyable-profiles active-profiles schedules-by-key directions pace-info new-remaining-today at-ms zone)
         known-lemmas (mapv (fn [profile]
                              (let [slug (:slug profile)
                                    pl-sched (get schedules-by-key [slug :pl-to-en])
                                    en-sched (get schedules-by-key [slug :en-to-pl])
                                    all-scheds (remove nil? [pl-sched en-sched])
                                    primary (or pl-sched en-sched)]
                                {:slug slug
                                 :lemma (:lemma profile)
                                 :rank (:rank profile)
                                 :summary (:summary profile)
                                 :state (if primary (:state primary) :new)
                                 :reps (reduce + 0 (map :reps all-scheds))
                                 :lapses (reduce + 0 (map :lapses all-scheds))
                                 :stability (when primary (:stability primary))
                                 :difficulty (when primary (:difficulty primary))
                                 :directions (into {}
                                                   (map (fn [s]
                                                          [(:direction s)
                                                           (select-keys s [:state :reps :lapses :stability :difficulty :due-ms])]))
                                                   all-scheds)}))
                            known-profiles)
         active-profiles-by-slug (into {} (map (fn [p] [(:slug p) p])) active-profiles)
         study-stream (build-study-stream raw-stream-entries
                                          active-profiles-by-slug
                                          notes-by-slug
                                          at-ms
                                          zone
                                          current-card
                                          lookup-active-profile)]
     {:current-card current-card
      :study-stream study-stream
      :preview-intervals previews
      :counts {:due-learning (count due-learning)
               :due-review (count due-review)
               :new (count unstarted)
               :buried (count buried-cards)
               :known (count known-profiles)
               :total-active-lemmas (count active-profiles)}
      :pacing {:local-day today-key
               :daily-new-limit daily-new-limit
               :extra-new-allowance extra-new-allowance
               :effective-daily-new-limit effective-daily-new-limit
               :new-introduced-today new-introduced-today
               :new-remaining-today new-remaining-today
               :extra-new-batch-size extra-new-cards-batch-size
               :can-study-extra-new? (boolean (seq unstarted))
               :review-ahead-window-hours review-ahead-window-hours
               :review-ahead-batch-size review-ahead-batch-size
               :review-ahead-available (count review-ahead-candidates)
               :review-ahead-active? (boolean (seq review-ahead-queue))
               :review-ahead-remaining (count review-ahead-queue)
               :daily-reset-at-ms unbury-at-ms}
      :breakdown breakdown
      :forecast (assoc pace-info
                       :window-days forecast-rolling-window-days
                       :min-active-days forecast-min-active-days
                       :milestones milestones)
      :known-lemmas known-lemmas
      :next-due-ms next-due-ms
      :now-ms at-ms
      :settings effective
      :recall-direction recall-direction
      :timezone timezone-str
      :custom-weights? (custom-weights? (:weights params))
      :advanced-customized? (advanced-fsrs-customized? effective)})))

(defn maybe-caught-up-event
  "Evaluate the Study Queue for the given state at at-ms and return a :lemma/study-caught-up-reached event if the queue is caught up with active profiles."
  [user-id {:keys [profiles active-profiles-by-slug schedules-by-key known-slugs settings pacing]} at-ms query-timezone]
  (let [queue (build-study-queue profiles
                                 schedules-by-key
                                 known-slugs
                                 {}
                                 settings
                                 pacing
                                 at-ms
                                 query-timezone
                                 #(get active-profiles-by-slug %)
                                 nil)]
    (when (and (nil? (:current-card queue))
               (pos? (get-in queue [:counts :total-active-lemmas] 0)))
      (study-caught-up-event user-id (caught-up-milestone-payload user-id queue at-ms)))))

;; --- Signed-Out Study Preview & Conservative Sign-In Migration ---

(def ^:private migration-direction-labels
  {:pl-to-en "PL → EN"
   :en-to-pl "EN → PL"
   :both "Both (PL ↔ EN)"})

(defn- ordered-valid-preview-reviews
  "Filter preview reviews to active Lemma slugs, cap count, clamp timestamps, and preserve chronological order."
  [active-slug-set reviews clamp-now-ms]
  (->> (or reviews [])
       (filter #(and (contains? active-slug-set (:slug %))
                     (contains? #{:pl-to-en :en-to-pl} (:direction %))
                     (contains? #{:again :hard :good :easy} (:rating %))
                     (integer? (:reviewed-at-ms %))))
       (take preview-max-reviews)
       (map-indexed (fn [idx r]
                      (let [ts (long (:reviewed-at-ms r))]
                        (assoc r
                               :idx idx
                               :reviewed-at-ms (if clamp-now-ms
                                                 (min ts (long clamp-now-ms))
                                                 ts)))))
       (sort-by (juxt :reviewed-at-ms :idx))
       vec))

(defn replay-preview-schedules
  "Replay local signed-out preview reviews deterministically through FSRS-6 to derive preview schedule maps."
  [active-slug-set reviews params]
  (let [ordered (ordered-valid-preview-reviews active-slug-set reviews nil)]
    (reduce
     (fn [acc {:keys [slug direction rating reviewed-at-ms]}]
       (let [k [slug direction]
             existing (get acc k)
             scheduled (schedule-review existing rating reviewed-at-ms params)
             first-reviewed (or (:first-reviewed-ms existing) reviewed-at-ms)]
         (assoc acc k (assoc scheduled
                             :slug slug
                             :direction direction
                             :first-reviewed-ms first-reviewed))))
     {}
     ordered)))

(defn- ordered-valid-preview-known-events
  "Filter preview Study-view Known events to active slugs, cap count, clamp timestamps, and preserve chronological order."
  [active-slug-set known-events clamp-now-ms]
  (->> (or known-events [])
       (filter #(and (contains? active-slug-set (:slug %))
                     (contains? #{:pl-to-en :en-to-pl} (:direction %))
                     (integer? (:at-ms %))))
       (take preview-max-reviews)
       (map-indexed (fn [idx k]
                      (let [ts (long (:at-ms k))]
                        (assoc k
                               :idx idx
                               :at-ms (if clamp-now-ms
                                        (min ts (long clamp-now-ms))
                                        ts)))))
       (sort-by (juxt :at-ms :idx))
       vec))

(defn- ordered-valid-preview-extra-requests
  "Filter preview extra-new requests, clamp timestamps, and preserve chronological order."
  [extra-requests clamp-now-ms]
  (->> (or extra-requests [])
       (filter #(and (integer? (:at-ms %))
                     (integer? (:batch-size %))
                     (pos? (long (:batch-size %)))))
       (take 50)
       (map-indexed (fn [idx r]
                      (let [ts (long (:at-ms r))]
                        {:at-ms (if clamp-now-ms (min ts (long clamp-now-ms)) ts)
                         :batch-size (min 100 (long (:batch-size r)))
                         :idx idx})))
       (sort-by (juxt :at-ms :idx))
       vec))

(defn- preview-caught-up-at?
  "Check whether a preview state is caught up at ev-ms and return a caught-up milestone entry map if so."
  [active-profiles schedules known-set settings today-key extra-new ev-ms tz-str lookup-active-profile id]
  (let [pacing (when (pos? extra-new)
                 {:local-day today-key
                  :extra-new-allowance extra-new
                  :review-ahead-remaining 0
                  :review-ahead-completed #{}})
        q (build-study-queue active-profiles
                             schedules
                             known-set
                             {}
                             settings
                             pacing
                             ev-ms
                             tz-str
                             lookup-active-profile
                             nil)]
    (when (and (nil? (:current-card q))
               (pos? (get-in q [:counts :total-active-lemmas] 0)))
      (assoc (caught-up-milestone-payload nil q ev-ms)
             :id id
             :kind :caught-up
             :at-ms ev-ms))))

(defn- replay-preview-stream-entries
  "Chronologically replay today's preview reviews, Study-view Known marks, and extra-new requests to derive raw Study Stream entries including caught-up milestones."
  [active-profiles valid-reviews valid-known-events valid-extra-requests final-known-set settings at-ms tz-str ^ZoneId zone lookup-active-profile]
  (let [today-key (local-day-key at-ms zone)
        prior-reviews (filterv #(not (same-local-day? (:reviewed-at-ms %) at-ms zone)) valid-reviews)
        today-reviews (filterv #(same-local-day? (:reviewed-at-ms %) at-ms zone) valid-reviews)
        today-known (filterv #(same-local-day? (:at-ms %) at-ms zone) valid-known-events)
        today-extra (filterv #(same-local-day? (:at-ms %) at-ms zone) valid-extra-requests)
        active-slug-set (into #{} (map :slug) active-profiles)
        initial-schedules (replay-preview-schedules active-slug-set prior-reviews default-study-settings)
        initial-known (set/difference final-known-set (into #{} (map :slug) today-known))
        timeline (->> (concat
                       (map-indexed (fn [i r]
                                      {:kind :review
                                       :at-ms (long (:reviewed-at-ms r))
                                       :ord i
                                       :slug (:slug r)
                                       :direction (:direction r)
                                       :rating (:rating r)})
                                    today-reviews)
                       (map-indexed (fn [i k]
                                      {:kind :known
                                       :at-ms (long (:at-ms k))
                                       :ord (+ 1000 i)
                                       :slug (:slug k)
                                       :direction (:direction k)})
                                    today-known)
                       (map-indexed (fn [i x]
                                      {:kind :extra-new
                                       :at-ms (long (:at-ms x))
                                       :ord (+ 2000 i)
                                       :batch-size (:batch-size x)})
                                    today-extra))
                      (sort-by (fn [{:keys [at-ms kind ord]}]
                                 [at-ms (get stream-entry-kind-order kind 0) ord]))
                      vec)]
    (:entries
     (reduce
      (fn [{:keys [schedules known extra-new entries step]} ev]
        (let [ev-ms (:at-ms ev)
              step' (inc step)]
          (case (:kind ev)
            :review
            (let [{:keys [slug direction rating]} ev
                  k [slug direction]
                  prior (get schedules k)
                  scheduled (schedule-review prior rating ev-ms default-study-settings)
                  schedules' (assoc schedules k (assoc scheduled
                                                       :slug slug
                                                       :direction direction
                                                       :first-reviewed-ms (or (:first-reviewed-ms prior) ev-ms)))
                  review-entry {:id (str "pv-r-" step')
                                :kind :review
                                :at-ms ev-ms
                                :slug slug
                                :direction direction
                                :rating rating
                                :review-ahead false}
                  cu (preview-caught-up-at? active-profiles schedules' known settings today-key extra-new ev-ms tz-str lookup-active-profile (str "pv-cu-" step'))]
              {:schedules schedules'
               :known known
               :extra-new extra-new
               :entries (cond-> (conj entries review-entry) cu (conj cu))
               :step step'})

            :known
            (let [{:keys [slug direction]} ev
                  known' (conj known slug)
                  known-entry {:id (str "pv-k-" step')
                               :kind :known
                               :at-ms ev-ms
                               :slug slug
                               :direction direction}
                  cu (preview-caught-up-at? active-profiles schedules known' settings today-key extra-new ev-ms tz-str lookup-active-profile (str "pv-cu-" step'))]
              {:schedules schedules
               :known known'
               :extra-new extra-new
               :entries (cond-> (conj entries known-entry) cu (conj cu))
               :step step'})

            :extra-new
            (let [need-cu? (not= :caught-up (:kind (peek entries)))
                  cu (when need-cu?
                       (preview-caught-up-at? active-profiles schedules known settings today-key extra-new ev-ms tz-str lookup-active-profile (str "pv-cu-" step')))
                  extra-new' (+ extra-new (long (:batch-size ev)))
                  en-entry {:id (str "pv-en-" step')
                            :kind :extra-new
                            :at-ms ev-ms
                            :batch-size (long (:batch-size ev))}]
              {:schedules schedules
               :known known
               :extra-new extra-new'
               :entries (cond-> entries
                          cu (conj cu)
                          true (conj en-entry))
               :step step'}))))
      {:schedules initial-schedules
       :known initial-known
       :extra-new 0
       :entries []
       :step 0}
      timeline))))

(defn build-study-preview-queue
  "Assemble a signed-out visitor's interactive FSRS-6 Study Preview queue and calendar-day Study Stream from local browser preview state."
  [active-profiles {:keys [preview-reviews preview-known-slugs preview-known-events
                           preview-extra-new-requests preview-recall-direction
                           preview-expand-card-back-details preview-extra-new timezone preview-synced]}
   at-ms lookup-active-profile]
  (let [active-slug-set (into #{} (map :slug) active-profiles)
        valid-reviews (ordered-valid-preview-reviews active-slug-set preview-reviews at-ms)
        valid-known-events (ordered-valid-preview-known-events active-slug-set preview-known-events at-ms)
        valid-extra-reqs (ordered-valid-preview-extra-requests preview-extra-new-requests at-ms)
        schedules-by-key (replay-preview-schedules active-slug-set valid-reviews default-study-settings)
        known-set (into #{} (filter active-slug-set) (or preview-known-slugs []))
        recall-dir (or preview-recall-direction default-recall-direction)
        expand-details? (boolean preview-expand-card-back-details)
        tz-str (or (when-let [z (parse-zone-id timezone)] (.getId z))
                   default-timezone)
        zone (resolve-zone-id tz-str)
        today-key (local-day-key at-ms zone)
        today-extra-sum (reduce + 0 (map :batch-size
                                         (filter #(same-local-day? (:at-ms %) at-ms zone) valid-extra-reqs)))
        extra-new (max 0 (long (or preview-extra-new 0)) (long today-extra-sum))
        settings (assoc default-study-settings
                        :recall-direction recall-dir
                        :timezone tz-str
                        :daily-new-limit default-daily-new-limit
                        :expand-card-back-details expand-details?)
        pacing (when (pos? extra-new)
                 {:local-day today-key
                  :extra-new-allowance extra-new
                  :review-ahead-remaining 0
                  :review-ahead-completed #{}})
        raw-stream (replay-preview-stream-entries active-profiles
                                                  valid-reviews
                                                  valid-known-events
                                                  valid-extra-reqs
                                                  known-set
                                                  settings
                                                  at-ms
                                                  tz-str
                                                  zone
                                                  lookup-active-profile)]
    (assoc (build-study-queue active-profiles
                              schedules-by-key
                              known-set
                              {}
                              settings
                              pacing
                              at-ms
                              tz-str
                              lookup-active-profile
                              raw-stream)
           :authenticated? false
           :preview? true
           :preview-synced? (boolean preview-synced)
           :preview-review-count (count valid-reviews))))

(defn- join-english-list
  "Join a sequence of short phrases with commas and 'and'."
  [parts]
  (case (count parts)
    0 ""
    1 (first parts)
    2 (str (first parts) " and " (second parts))
    (str (str/join ", " (butlast parts)) ", and " (last parts))))

(defn format-preview-migration-summary
  "Build a concise learner-facing summary describing what preview activity was imported versus preserved."
  [{:keys [imported-reviews imported-known-lemmas preserved-lemmas
           recall-direction-status recall-direction
           expand-card-back-details-status expand-card-back-details]}]
  (let [imported-parts
        (cond-> []
          (pos? imported-reviews)
          (conj (str imported-reviews " preview " (if (= 1 imported-reviews) "review" "reviews")))

          (pos? imported-known-lemmas)
          (conj (str imported-known-lemmas " known " (if (= 1 imported-known-lemmas) "lemma" "lemmas")))

          (= :imported recall-direction-status)
          (conj (str (get migration-direction-labels recall-direction (name recall-direction))
                     " recall direction"))

          (= :imported expand-card-back-details-status)
          (conj (if expand-card-back-details
                  "expanded card-back details preference"
                  "collapsed card-back details preference")))
        preserved-parts
        (cond-> []
          (pos? preserved-lemmas)
          (conj (str "preserved existing account progress for "
                     preserved-lemmas " "
                     (if (= 1 preserved-lemmas) "lemma" "lemmas")))

          (= :preserved recall-direction-status)
          (conj "kept your saved recall direction")

          (= :preserved expand-card-back-details-status)
          (conj "kept your saved card-back details preference"))]
    (cond
      (and (seq imported-parts) (seq preserved-parts))
      (str "Imported " (join-english-list imported-parts)
           "; " (join-english-list preserved-parts) ".")

      (seq imported-parts)
      (str "Imported " (join-english-list imported-parts) " into your account.")

      (seq preserved-parts)
      (str (str/capitalize (join-english-list preserved-parts))
           "; no preview changes were overwritten.")

      :else
      "No preview activity to import.")))

(defn plan-study-preview-migration
  "Compute the conservative non-destructive migration events and summary for merging preview activity into a signed-in account."
  [user-id active-profiles-by-slug existing-schedules-by-key existing-known-slugs
   existing-settings {:keys [reviews known-slugs known-events recall-direction recall-direction-chosen
                             expand-card-back-details expand-card-back-details-chosen timezone]} now]
  (let [active-slug-set (set (keys active-profiles-by-slug))
        existing-known-set (set existing-known-slugs)
        valid-reviews (ordered-valid-preview-reviews active-slug-set reviews now)
        valid-known-events (ordered-valid-preview-known-events active-slug-set known-events now)
        known-event-by-slug (reduce (fn [acc ev] (assoc acc (:slug ev) ev)) {} valid-known-events)
        valid-known-slugs (vec (distinct (filter active-slug-set (or known-slugs []))))
        touched-slugs (vec (distinct (concat (map :slug valid-reviews) valid-known-slugs)))
        has-existing-progress? (fn [slug]
                                 (or (contains? existing-schedules-by-key [slug :pl-to-en])
                                     (contains? existing-schedules-by-key [slug :en-to-pl])
                                     (contains? existing-known-set slug)))
        preserved-slugs (filterv has-existing-progress? touched-slugs)
        eligible-slug-set (set (remove has-existing-progress? touched-slugs))
        params (effective-study-params existing-settings)
        eligible-reviews (filterv #(contains? eligible-slug-set (:slug %)) valid-reviews)
        review-replay
        (reduce
         (fn [{:keys [schedules events imported-slugs]} {:keys [slug direction rating reviewed-at-ms]}]
           (let [k [slug direction]
                 prior (get schedules k)
                 scheduled (schedule-review prior rating reviewed-at-ms params)
                 body (assoc scheduled
                             :user-id user-id
                             :slug slug
                             :direction direction
                             :rating rating
                             :reviewed-at-ms reviewed-at-ms
                             :review-ahead false)
                 s-tag (study-schedule-tag user-id slug direction)
                 ev (es/->event {:type :lemma/study-card-reviewed
                                 :tags #{[:user user-id] (slug-tag slug) s-tag}
                                 :body body})]
             {:schedules (assoc schedules k (assoc scheduled
                                                   :slug slug
                                                   :direction direction
                                                   :first-reviewed-ms (or (:first-reviewed-ms prior) reviewed-at-ms)))
              :events (conj events ev)
              :imported-slugs (conj imported-slugs slug)}))
         {:schedules {} :events [] :imported-slugs #{}}
         eligible-reviews)
        eligible-known-slugs (filterv #(contains? eligible-slug-set %) valid-known-slugs)
        preview-dir (or recall-direction default-recall-direction)
        known-events-emitted
        (mapv (fn [slug]
                (let [ke (get known-event-by-slug slug)
                      ev-dir (or (:direction ke)
                                 (if (= :en-to-pl preview-dir) :en-to-pl default-study-direction))
                      ev-ms (long (or (:at-ms ke) now))]
                  (es/->event {:type :lemma/known-lemma-updated
                               :tags #{[:user user-id] (slug-tag slug) (known-lemma-tag user-id slug)}
                               :body {:user-id user-id
                                      :slug slug
                                      :known true
                                      :source :study
                                      :direction ev-dir
                                      :updated-at-ms ev-ms}})))
              eligible-known-slugs)
        explicitly-chosen? (boolean (or recall-direction-chosen
                                        (and recall-direction (not= recall-direction default-recall-direction))))
        account-dir (or (:recall-direction existing-settings) default-recall-direction)
        recall-direction-status
        (cond
          (and (nil? existing-settings) explicitly-chosen?)
          :imported

          (and (some? existing-settings) explicitly-chosen? (not= preview-dir account-dir))
          :preserved

          :else
          :unchanged)
        preview-expand? (boolean expand-card-back-details)
        expand-explicitly-chosen? (boolean (or expand-card-back-details-chosen
                                               (and (some? expand-card-back-details)
                                                    (not= preview-expand? default-expand-card-back-details))))
        account-expand? (boolean (if (some? existing-settings)
                                   (:expand-card-back-details existing-settings)
                                   default-expand-card-back-details))
        expand-details-status
        (cond
          (and (nil? existing-settings) expand-explicitly-chosen?)
          :imported

          (and (some? existing-settings) expand-explicitly-chosen? (not= preview-expand? account-expand?))
          :preserved

          :else
          :unchanged)
        import-settings? (or (= :imported recall-direction-status)
                             (= :imported expand-details-status))
        resolved-tz (or (when-let [z (parse-zone-id timezone)] (.getId z))
                        default-timezone)
        settings-events
        (if import-settings?
          [(es/->event {:type :lemma/study-settings-updated
                        :tags #{[:user user-id] (study-settings-tag user-id)}
                        :body (assoc default-study-settings
                                     :user-id user-id
                                     :recall-direction (if (= :imported recall-direction-status)
                                                         preview-dir
                                                         default-recall-direction)
                                     :timezone resolved-tz
                                     :daily-new-limit default-daily-new-limit
                                     :expand-card-back-details (if (= :imported expand-details-status)
                                                                preview-expand?
                                                                default-expand-card-back-details)
                                     :updated-at-ms now)})]
          [])
        all-events (vec (concat (:events review-replay) known-events-emitted settings-events))
        imported-slugs (set/union (:imported-slugs review-replay) (set eligible-known-slugs))
        summary-data {:imported-reviews (count (:events review-replay))
                      :imported-lemmas (count imported-slugs)
                      :imported-known-lemmas (count known-events-emitted)
                      :preserved-lemmas (count preserved-slugs)
                      :preserved-slugs preserved-slugs
                      :recall-direction-status recall-direction-status
                      :recall-direction (if (= :imported recall-direction-status) preview-dir account-dir)
                      :expand-card-back-details-status expand-details-status
                      :expand-card-back-details (if (= :imported expand-details-status) preview-expand? account-expand?)}
        summary-text (format-preview-migration-summary summary-data)]
    {:events all-events
     :imported-slugs imported-slugs
     :import-settings? import-settings?
     :imported-schedules (:schedules review-replay)
     :imported-known-slugs (set eligible-known-slugs)
     :new-settings (when (seq settings-events) (first settings-events))
     :result (assoc summary-data :summary summary-text)}))

(defn study-preview-migration-transition
  "Build an atomic event append, CAS guard, and Datastar confirmation signals for preview migration."
  [user-id {:keys [events imported-slugs import-settings? result]}]
  (let [cas-types (set/union events/schedule-types
                             events/known-lemma-types
                             events/study-settings-types)
        cas-predicate
        (fn [history]
          (let [final
                (reduce
                 (fn [acc e]
                   (let [t (:event/type e)
                         slug (:slug e)]
                     (cond
                       (and (= :lemma/study-card-reviewed t)
                            (contains? imported-slugs slug))
                       (reduced {:conflict? true})

                       (and (= :lemma/known-lemma-updated t)
                            (contains? imported-slugs slug))
                       (assoc-in acc [:known slug] (boolean (:known e)))

                       (and import-settings?
                            (= :lemma/study-settings-updated t))
                       (reduced {:conflict? true})

                       :else acc)))
                 {:known {}}
                 history)]
            (and (not (:conflict? final))
                 (not (some true? (vals (:known final)))))))
        base {:command/result result
              :datastar/signals {:migrationSummary (:summary result)
                                 :migrationDone true
                                 :migrationDismissed false}}]
    (if (seq events)
      (assoc base
             :command-result/events events
             :command-result/cas {:types cas-types
                                  :tags #{[:user user-id]}
                                  :predicate-fn cas-predicate})
      base)))

;; --- Public Landing Page KWJP100 Coverage Curve ---

(def landing-coverage-max-rank
  "Maximum frequency rank plotted on the public landing page KWJP100 coverage curve."
  1000)

(def ^:private landing-coverage-resource
  "Classpath resource carrying the regenerated KWJP100 top-1,000 catalogue."
  "lemma-service/top_1000_catalogue.edn")

(def ^:private landing-milestone-specs
  "Canonical frequency-rank milestones highlighted on the public landing page."
  [{:rank 100
    :label "Top 100"
    :context "Over two in five running words"}
   {:rank 500
    :label "Top 500"
    :context "Nearly three in five running words"}
   {:rank 1000
    :label "Top 1,000"
    :context "Roughly two-thirds of everyday Polish"}])

(def ^:private landing-axis-ranks
  "Notable x-axis ranks always preserved in the sampled coverage curve."
  #{1 10 25 50 100 250 500 750 1000})

(def ^:private kwjp100-reference-points-delay
  (delay
    (when-let [url (io/resource landing-coverage-resource)]
      (->> (edn/read-string (slurp url))
           (keep (fn [{:keys [rank lemma cumulative-coverage]}]
                   (when (and (int? rank)
                              (<= 1 rank landing-coverage-max-rank)
                              (number? cumulative-coverage))
                     {:rank rank
                      :lemma lemma
                      :coverage (double cumulative-coverage)})))
           (sort-by :rank)
           vec))))

(defn- sample-landing-curve-points
  "Downsample up to 1,000 rank-coverage points into a crisp, faithful SVG curve while keeping steep early ranks and milestones exact."
  [points required-ranks]
  (let [n (count points)]
    (if (<= n 150)
      (vec points)
      (let [first-rank (:rank (first points))
            last-rank (:rank (peek points))
            keep-ranks (set/union #{first-rank last-rank}
                                  landing-axis-ranks
                                  required-ranks)]
        (into []
              (filter (fn [{:keys [rank]}]
                        (or (contains? keep-ranks rank)
                            (<= rank 50)
                            (and (<= rank 200) (zero? (mod rank 2)))
                            (zero? (mod rank 5)))))
              points)))))

(defn build-landing-coverage-data
  "Derive the 1..1,000 KWJP100 cumulative corpus coverage curve and key rank milestones for the public landing page."
  ([active-profiles]
   (build-landing-coverage-data active-profiles {}))
  ([active-profiles {:keys [max-rank]}]
   (let [effective-max-rank (max 1 (min landing-coverage-max-rank (or max-rank landing-coverage-max-rank)))
         live-points (->> active-profiles
                          (keep (fn [{:keys [rank lemma cumulative-coverage]}]
                                  (when (and (int? rank)
                                             (<= 1 rank effective-max-rank)
                                             (number? cumulative-coverage))
                                    {:rank rank
                                     :lemma lemma
                                     :coverage (double cumulative-coverage)})))
                          (sort-by :rank)
                          vec)
         [source raw-points] (if (seq live-points)
                               [:live-catalogue live-points]
                               [:kwjp100-reference
                                (filterv #(<= (:rank %) effective-max-rank)
                                         (or @kwjp100-reference-points-delay []))])
         highest-rank (if (seq raw-points) (:rank (peek raw-points)) effective-max-rank)
         milestones (into []
                          (keep (fn [{:keys [rank label context]}]
                                  (when (<= rank highest-rank)
                                    (when-let [pt (last (filter #(<= (:rank %) rank) raw-points))]
                                      {:rank rank
                                       :actual-rank (:rank pt)
                                       :label label
                                       :context context
                                       :lemma (:lemma pt)
                                       :coverage (:coverage pt)
                                       :formatted (format-cumulative-coverage (:coverage pt))}))))
                          landing-milestone-specs)
         curve-points (sample-landing-curve-points raw-points (into #{} (map :actual-rank) milestones))
         chart-payload {:maxRank highest-rank
                        :points (mapv (fn [{:keys [rank lemma coverage]}]
                                        {:rank rank
                                         :lemma lemma
                                         :coverage coverage
                                         :formatted (format-cumulative-coverage coverage)})
                                      curve-points)
                        :milestones (mapv (fn [{:keys [rank actual-rank label lemma coverage formatted]}]
                                            {:rank rank
                                             :actualRank actual-rank
                                             :label label
                                             :lemma lemma
                                             :coverage coverage
                                             :formatted formatted})
                                          milestones)}]
     {:source source
      :max-rank highest-rank
      :point-count (count raw-points)
      :milestones milestones
      :curve-points curve-points
      :first-point (first raw-points)
      :last-point (peek raw-points)
      :chart-json (encode-json chart-payload)})))

(ns app.lemma-service.interface-test
  (:require [ai.obney.grain.code-agent-tools.interface :as tools]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-model.interface :as em]
            [ai.obney.grain.event-model-validator.interface :as emv]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [app.lemma-service.interface :as lemmas]
            [app.lemma-service.interface.schemas :as s])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time OffsetDateTime]))

(defn- with-context [f]
  (let [dir (.toFile (Files/createTempDirectory "lemma-test-" (make-array FileAttribute 0)))
        store (es/start {:conn {:type :in-memory}})
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir (str dir)
                                               :db-name "read-models"
                                               :map-size (* 128 1024 1024)}))
        ctx {:tenant-id (random-uuid)
             :event-store store
             :cache cache}]
    (rmp/l1-clear!)
    (try
      (f ctx)
      (finally
        (kv/stop cache)
        (es/stop store)
        (doseq [file (reverse (file-seq dir))]
          (io/delete-file file))))))

(defn- run-query [ctx query-name params]
  (qp/process-query
   (assoc ctx :query (assoc params
                            :query/name query-name
                            :query/id (random-uuid)
                            :query/timestamp (OffsetDateTime/now)))))

(defn- sample-profile
  ([] (sample-profile {}))
  ([overrides]
   (merge {:slug "dom"
           :lemma "dom"
           :rank 95
           :summary "house, home — masculine inanimate noun (locative: w domu)"
           :senses [{:pos :noun
                     :gloss "house, home"
                     :when-to-use "Physical house or the place where you live."
                     :patterns [{:polish "Wracam do **domu**." :english "I'm going home."}]}]
           :grammar {:noun-gender :masculine-inanimate
                     :structural-note "Locative singular takes -u: 'w domu'."}
           :surface-forms [{:form "domu" :frequency 19000 :label "home / of the house (gen/loc sg)"}
                           {:form "dom" :frequency 15000 :label "house / home (nom/acc sg)"}
                           {:form "domy" :frequency 4200 :label "houses (nom/acc pl)"}]
           :connections []}
          overrides)))

;; --- Event Model Topology & Allium Trace Links ---

(deftest event-model-topology-and-allium-composition
  (testing "registered lemma Event Model passes strict runtime verification"
    (let [verdict (emv/verify-event-model!)]
      (is (:valid? verdict) (pr-str (:findings verdict)))))

  (testing "boot validator rejects mismatched topology with findings"
    (let [broken (assoc-in (em/registered-model)
                           [:lemma :commands :lemma/publish-profile :produces]
                           #{:lemma/nonexistent-event})
          error (try
                  (emv/verify-or-throw! {:model broken})
                  nil
                  (catch clojure.lang.ExceptionInfo ex ex))]
      (is (some? error))
      (is (seq (get-in (ex-data error) [:verdict :findings])))))

  (testing "Allium trace links in lemma Event Model resolve in app.allium"
    (let [result (tools/validate-spec-composition
                  (em/registered-model)
                  {:project-root "."
                   :event-model-opts emv/strict-defaults})]
      (is (:valid? result) (pr-str result)))))

;; --- Schemas and TSV Import Helpers ---

(deftest representative-catalogue-satisfies-schemas-and-quality-obligations
  (let [entries (edn/read-string (slurp (io/resource "lemma-service/representative_catalogue.edn")))
        verdict (lemmas/validate-catalogue-entries entries)
        by-slug (into {} (map (juxt :slug identity)) entries)
        noun-genders (set (keep #(get-in % [:grammar :noun-gender]) entries))]
    (is (= 30 (count entries)))
    (is (:valid? verdict) (pr-str (:errors verdict)))
    (is (= #{:masculine-personal :masculine-animate :masculine-inanimate :feminine :neuter}
           noun-genders))
    (testing "representative catalogue spans all five Inflection Guide tabs, irregulars, multi-POS, reflexive verbs, and invariable words"
      (let [resolved-all (mapv lemmas/resolve-profile-inflections entries)
            covered-tabs (into #{} (comp (mapcat :classes) (keep :tab)) resolved-all)]
        (is (= #{:nouns :adjectives :pronouns :numerals :verbs} covered-tabs))
        (is (= [:verb-irregular-byc] (mapv :class (:classes (lemmas/resolve-profile-inflections (get by-slug "być"))))))
        (is (= "boję się" (get-in (get by-slug "bać") [:grammar :principal-parts :non-past-1sg])))
        (is (= "boisz się" (get-in (get by-slug "bać") [:grammar :principal-parts :non-past-2sg])))
        (is (= "bój się" (get-in (get by-slug "bać") [:grammar :principal-parts :imperative-2sg])))
        (is (= [:num-jeden :adj-hard] (mapv :class (:classes (lemmas/resolve-profile-inflections (get by-slug "jeden"))))))
        (is (= [:adj-velar :adj-velar] (mapv :class (:classes (lemmas/resolve-profile-inflections (get by-slug "polski"))))))
        (is (= [:invariable] (mapv :class (:classes (lemmas/resolve-profile-inflections (get by-slug "kakao"))))))
        (is (empty? (:classes (lemmas/resolve-profile-inflections (get by-slug "w")))))
        (is (empty? (:classes (lemmas/resolve-profile-inflections (get by-slug "nie")))))
        (is (empty? (:classes (lemmas/resolve-profile-inflections (get by-slug "jak")))))))
    (is (every? #(m/validate s/profile-payload %) entries))
    (is (every? (fn [{:keys [slug lemma connections]}]
                  (every? (fn [{:keys [target-slug target-lemma]}]
                            (and (not= slug target-slug)
                                 (not= slug (lemmas/lemma->slug target-lemma))
                                 (not= (lemmas/lemma->slug lemma) (lemmas/lemma->slug target-lemma))))
                          connections))
                entries))
    (is (not (str/includes? (str/lower-case (pr-str (get by-slug "jak"))) "yak")))
    (testing "representative catalogue exercises both profiles with Extended Senses and profiles with none"
      (let [with-ext (filter #(seq (:extended-senses %)) entries)
            without-ext (filter #(empty? (:extended-senses %)) entries)]
        (is (seq with-ext))
        (is (seq without-ext))
        (is (= 2 (count (:extended-senses (get by-slug "wziąć")))))
        (is (empty? (:extended-senses (get by-slug "stół"))))
        (is (empty? (:extended-senses (get by-slug "okno"))))))
    (testing "optional pitfall and extended-senses validate cleanly"
      (is (m/validate s/profile-payload (sample-profile {:pitfall nil})))
      (is (m/validate s/profile-payload (sample-profile {:pitfall "Remember locative 'w domu'."})))
      (is (m/validate s/profile-payload (sample-profile {:extended-senses []})))
      (is (m/validate s/profile-payload
                      (sample-profile
                       {:extended-senses [{:pos :noun
                                           :gloss "dynasty, house"
                                           :when-to-use "Historical or literary term for a noble family."
                                           :patterns [{:polish "To był **dom** królewski." :english "That was a royal house."}]
                                           :register "literary"}]})))
      (is (not (m/validate s/profile-payload
                           (sample-profile
                            {:extended-senses [{:pos :noun
                                                :gloss "bad sense without patterns"
                                                :when-to-use "Missing patterns."
                                                :patterns []}]})))))
    (testing "value types and enums preserve structural equality"
      (let [p1 {:polish "Weź parasol." :english "Take an umbrella."}
            p2 {:polish "Weź parasol." :english "Take an umbrella."}]
        (is (= p1 p2))
        (is (= :perfective (get-in (get by-slug "wziąć") [:grammar :verb-aspect])))))))

(deftest catalogue-validation-and-tsv-parsing
  (testing "TSV parser extracts unique ordered lemmas while discarding translation columns"
    (let [tsv (str "rank\tlemma\tfreedict_translations\tin_freedict\n"
                   "1\tbyć\tto be; exist\ttrue\n"
                   "2\twziąć\tto take\ttrue\n"
                   "3\tbyć\tduplicate\ttrue\n"
                   "4\tżółty\tyellow\ttrue\n")]
      (is (= ["być" "wziąć" "żółty"] (lemmas/parse-tsv-lemmas tsv)))))

  (testing "validation rejects invalid rank, blank fields, dangling links and self-referential connections"
    (let [bad-rank (lemmas/validate-catalogue-entries [(sample-profile {:rank 0})])
          dangling (lemmas/validate-catalogue-entries
                    [(sample-profile
                      {:connections [{:kind :confusable-contrast
                                      :display "mieszkanie"
                                      :target-lemma "mieszkanie"
                                      :in-catalogue true
                                      :target-slug "mieszkanie"}]})])
          self-link-by-slug (lemmas/validate-catalogue-entries
                             [(sample-profile
                               {:connections [{:kind :fixed-expression
                                               :display "w domu"
                                               :target-lemma "dom"
                                               :in-catalogue true
                                               :target-slug "dom"}]})])
          self-link-by-lemma (lemmas/validate-catalogue-entries
                              [(sample-profile
                                {:connections [{:kind :fixed-expression
                                                :display "w domu"
                                                :target-lemma "Dom"
                                                :in-catalogue false}]})])]
      (is (false? (:valid? bad-rank)))
      (is (false? (:valid? dangling)))
      (is (false? (:valid? self-link-by-slug)))
      (is (false? (:valid? self-link-by-lemma))))))

;; --- Operator Commands and Lifecycle ---

(deftest publish-update-and-retire-lemma-profile
  (with-context
    (fn [ctx]
      (let [created (lemmas/publish-profile! ctx (sample-profile))]
        (is (nil? (:cognitect.anomalies/category created)))
        (is (= "dom" (:lemma (lemmas/profile ctx "dom")))))

      (let [updated (lemmas/publish-profile!
                     ctx
                     (sample-profile {:summary "house, home — refreshed summary"
                                      :pitfall "Use 'w domu' for 'at home', not 'w domie'."}))]
        (is (nil? (:cognitect.anomalies/category updated)))
        (is (= "house, home — refreshed summary" (:summary (lemmas/profile ctx "dom"))))
        (is (= "Use 'w domu' for 'at home', not 'w domie'." (:pitfall (lemmas/profile ctx "dom")))))

      (let [rejected (lemmas/publish-profile! ctx (sample-profile {:rank 0}))
            self-linked (lemmas/publish-profile!
                         ctx
                         (sample-profile
                          {:connections [{:kind :fixed-expression
                                          :display "w domu"
                                          :target-lemma "dom"
                                          :in-catalogue true
                                          :target-slug "dom"}]}))]
        (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category rejected)))
        (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category self-linked))))

      (let [retired (lemmas/retire-profile! ctx "dom")]
        (is (nil? (:cognitect.anomalies/category retired)))
        (is (nil? (lemmas/profile ctx "dom")))
        (is (= :cognitect.anomalies/not-found
               (:cognitect.anomalies/category (run-query ctx :lemma/profile {:slug "dom"})))))

      (let [double-retire (lemmas/retire-profile! ctx "dom")]
        (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category double-retire))))

      (testing "event history is preserved after retirement"
        (let [history (into [] (es/read (:event-store ctx)
                                        {:tenant-id (:tenant-id ctx)
                                         :types #{:lemma/profile-published :lemma/profile-retired}}))]
          (is (= [:lemma/profile-published :lemma/profile-published :lemma/profile-retired]
                 (mapv :event/type history)))))

      (testing "operator commands deny HTTP/Datastar authorization while learner queries allow public access"
        (is (false? ((get-in @cp/command-registry* [:lemma/publish-profile :authorized?]) {})))
        (is (false? ((get-in @cp/command-registry* [:lemma/retire-profile :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/browse :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/search :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/profile :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/catalogue-page :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/profile-page :authorized?]) {})))
        (is (nil? (get @qp/query-registry* :lemma/glance)))
        (is (nil? (get @qp/query-registry* :lemma/glance-panel)))))))

(deftest operator-catalogue-refresh-retires-removed-slugs
  (with-context
    (fn [ctx]
      (let [first-load (lemmas/ensure-seed-catalogue! ctx lemmas/representative-catalogue-resource)]
        (is (= 30 (:published first-load)))
        (is (= 0 (:retired first-load)))
        (is (= 30 (count (lemmas/active-slugs ctx)))))

      (let [second-seed (lemmas/ensure-seed-catalogue! ctx lemmas/representative-catalogue-resource)]
        (is (= 0 (:published second-seed)))
        (is (= 30 (:total second-seed))))

      (let [refresh (lemmas/import-catalogue! ctx [(sample-profile {:slug "dom" :lemma "dom" :rank 1})])]
        (is (= 1 (:published refresh)))
        (is (= 30 (:retired refresh)))
        (is (= ["dom"] (lemmas/active-slugs ctx)))))))

;; --- Learner Browse and Search Ranking ---

(deftest ranked-browse-and-multi-match-lookup
  (with-context
    (fn [ctx]
      (lemmas/load-representative-catalogue! ctx)

      (testing "browse orders active lemmas by ascending everyday frequency rank with pagination"
        (let [page1 (:query/result (run-query ctx :lemma/browse {:page 1 :limit 5}))
              page2 (:query/result (run-query ctx :lemma/browse {:page 2 :limit 5}))]
          (is (= 30 (:total page1)))
          (is (= 6 (:total-pages page1)))
          (is (= ["być" "w" "nie" "mieć" "na"] (mapv :lemma (:entries page1))))
          (is (= ["ten" "on" "jak" "ty" "mój"] (mapv :lemma (:entries page2))))))

      (testing "diacritic-insensitive Polish headword lookup matches żółty, wziąć and człowiek"
        (is (= "żółty" (-> (run-query ctx :lemma/search {:q "zolty"}) :query/result :entries first :lemma)))
        (is (= "wziąć" (-> (run-query ctx :lemma/search {:q "wziac"}) :query/result :entries first :lemma)))
        (is (= "człowiek" (-> (run-query ctx :lemma/search {:q "czlowiek"}) :query/result :entries first :lemma)))
        (is (= "stół" (-> (run-query ctx :lemma/search {:q "STOL"}) :query/result :entries first :lemma))))

      (testing "ambiguous surface forms return all matching lemmas ranked by everyday relevance"
        (let [ma-res (:query/result (run-query ctx :lemma/search {:q "ma"}))
              ci-res (:query/result (run-query ctx :lemma/search {:q "ci"}))]
          (is (= ["mieć" "mój"] (mapv :lemma (:entries ma-res))))
          (is (= [["ma"] ["ma"]] (mapv :matched-forms (:entries ma-res))))
          (is (= ["ten" "ty"] (mapv :lemma (:entries ci-res))))
          (is (= [["ci"] ["ci"]] (mapv :matched-forms (:entries ci-res))))))

      (testing "opaque surface forms and English glosses resolve to the expected lemmas"
        (is (= "wziąć" (-> (run-query ctx :lemma/search {:q "weź"}) :query/result :entries first :lemma)))
        (is (= "być" (-> (run-query ctx :lemma/search {:q "jest"}) :query/result :entries first :lemma)))
        (is (= "on" (-> (run-query ctx :lemma/search {:q "go"}) :query/result :entries first :lemma)))
        (is (= "wiedzieć" (-> (run-query ctx :lemma/search {:q "wiem"}) :query/result :entries first :lemma)))
        (is (= "mieć" (-> (run-query ctx :lemma/search {:q "supposed"}) :query/result :entries first :lemma))))

      (testing "unmatched search returns a clear empty result"
        (let [empty-res (:query/result (run-query ctx :lemma/search {:q "nonexistentpolishword"}))]
          (is (= 0 (:total empty-res)))
          (is (empty? (:entries empty-res)))))

      (testing "Datastar page queries return valid hiccup with #app root for browse, profile and not-found"
        (let [browse-view (run-query ctx :lemma/catalogue-page {:q "ma"})
              profile-view (run-query ctx :lemma/profile-page {:slug "zrobić"})
              missing-view (run-query ctx :lemma/profile-page {:slug "missing-lemma"})]
          (is (= :main#app.lemma-shell (first (:datastar/hiccup browse-view))))
          (is (= 2 (get-in browse-view [:query/result :total])))
          (is (= :main#app.lemma-shell (first (:datastar/hiccup profile-view))))
          (is (= "zrobić" (get-in profile-view [:query/result :profile :lemma])))
          (is (= :main#app.lemma-shell (first (:datastar/hiccup missing-view))))
          (is (nil? (get-in missing-view [:query/result :profile]))))))))

;; --- Cross-Lemma Live Resolution ---

(deftest live-cross-lemma-connection-resolution
  (with-context
    (fn [ctx]
      (lemmas/load-representative-catalogue! ctx)

      (testing "in-catalogue and out-of-catalogue connections across all three kinds resolve accurately"
        (let [wziac-conns (into {} (map (juxt :target-lemma identity)) (:connections (lemmas/profile ctx "wziąć")))
              zrobic-conns (into {} (map (juxt :target-lemma identity)) (:connections (lemmas/profile ctx "zrobić")))
              wiedziec-conns (into {} (map (juxt :target-lemma identity)) (:connections (lemmas/profile ctx "wiedzieć")))
              nie-conns (into {} (map (juxt :target-lemma identity)) (:connections (lemmas/profile ctx "nie")))
              brac-conns (into {} (map (juxt :target-lemma identity)) (:connections (lemmas/profile ctx "brać")))]
          (is (true? (get-in wziac-conns ["brać" :in-catalogue])))
          (is (= "brać" (get-in wziac-conns ["brać" :target-slug])))
          (is (false? (get-in wziac-conns ["udział" :in-catalogue])))
          (is (nil? (get-in wziac-conns ["udział" :target-slug])))
          (is (false? (get-in zrobic-conns ["robić" :in-catalogue])))
          (is (nil? (get-in zrobic-conns ["robić" :target-slug])))
          (is (true? (get-in wiedziec-conns ["znać" :in-catalogue])))
          (is (false? (get-in wiedziec-conns ["umieć" :in-catalogue])))
          (is (true? (get-in nie-conns ["mieć" :in-catalogue])))
          (is (false? (get-in brac-conns ["udział" :in-catalogue])))))

      (testing "legacy self-referential connections in event history never resolve or render as self-links"
        (let [legacy-body (sample-profile
                           {:slug "legacy-dom"
                            :lemma "legacy-dom"
                            :rank 999
                            :grammar {:verb-aspect :imperfective
                                      :aspect-partner "legacy-dom"}
                            :connections [{:kind :aspect-partner
                                           :display "legacy-dom"
                                           :target-lemma "legacy-dom"
                                           :in-catalogue true
                                           :target-slug "legacy-dom"}
                                          {:kind :fixed-expression
                                           :display "w legacy-domu"
                                           :target-lemma "legacy-dom"
                                           :in-catalogue true
                                           :target-slug "legacy-dom"
                                           :note "Historical fixed expression."}]})]
          (es/append (:event-store ctx)
                     {:tenant-id (:tenant-id ctx)
                      :events [(es/->event {:type :lemma/profile-published
                                            :tags #{}
                                            :body legacy-body})]})
          (let [resolved (lemmas/profile ctx "legacy-dom")
                page-hiccup (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "legacy-dom"}))
                self-link-targets (fn [hiccup]
                                    (->> (tree-seq coll? seq hiccup)
                                         (filter map?)
                                         (filter #(= "legacy-dom" (:data-connection-link-target %)))))]
            (is (every? #(and (false? (:in-catalogue %)) (nil? (:target-slug %)))
                        (:connections resolved)))
            (is (empty? (self-link-targets page-hiccup)))
            (is (not (str/includes? (pr-str page-hiccup) "Outside catalogue"))))))

      (testing "retiring a target lemma degrades links to plain out-of-catalogue text immediately"
        (lemmas/retire-profile! ctx "brać")
        (let [wziac (lemmas/profile ctx "wziąć")
              brac-conn (first (filter #(= "brać" (:target-lemma %)) (:connections wziac)))]
          (is (false? (:in-catalogue brac-conn)))
          (is (nil? (:target-slug brac-conn)))))

      (testing "publishing a previously out-of-catalogue lemma activates its link immediately"
        (lemmas/publish-profile!
         ctx
         (sample-profile {:slug "robić"
                          :lemma "robić"
                          :rank 37
                          :summary "to do, to make (ongoing) — imperfective partner of zrobić"
                          :senses [{:pos :verb
                                    :gloss "to do, to make"
                                    :when-to-use "Ongoing or habitual doing and making."
                                    :patterns [{:polish "Co **robisz**?" :english "What are you doing?"}]}]
                          :grammar {:verb-aspect :imperfective
                                    :aspect-partner "zrobić (perfective)"}
                          :surface-forms [{:form "robić" :frequency 28000 :label "to do / make (infinitive)"}]}))
        (let [zrobic (lemmas/profile ctx "zrobić")
              robic-conn (first (filter #(= "robić" (:target-lemma %)) (:connections zrobic)))]
          (is (true? (:in-catalogue robic-conn)))
          (is (= "robić" (:target-slug robic-conn))))))))

(deftest profile-page-safe-return-paths-and-no-glance-modal
  (with-context
    (fn [ctx]
      (lemmas/load-representative-catalogue! ctx)

      (testing "profile-page accepts safe relative return-to paths and ignores external URLs"
        (let [safe-view (run-query ctx :lemma/profile-page {:slug "wziąć" :return-to "/study/session-1"})
              unsafe-http (run-query ctx :lemma/profile-page {:slug "wziąć" :return-to "https://evil.example/phish"})
              unsafe-proto (run-query ctx :lemma/profile-page {:slug "wziąć" :return-to "//evil.example/phish"})]
          (is (= "/study/session-1" (get-in safe-view [:query/result :return-to])))
          (is (nil? (get-in unsafe-http [:query/result :return-to])))
          (is (nil? (get-in unsafe-proto [:query/result :return-to])))))

      (testing "catalogue-page omits Quick glance controls and modal markup while retaining audio loader"
        (let [cat-html (pr-str (:datastar/hiccup (run-query ctx :lemma/catalogue-page {})))]
          (is (not (str/includes? cat-html "Quick glance")))
          (is (not (str/includes? cat-html "lemma-glance-dialog")))
          (is (not (str/includes? cat-html "data-lemma-glance-trigger")))
          (is (str/includes? cat-html "lemma-audio.js")))))))

;; --- Optional Extended Senses ---

(deftest extended-senses-replay-presentation-and-ranking
  (with-context
    (fn [ctx]
      (lemmas/load-representative-catalogue! ctx)

      (testing "compact browse summaries focus strictly on Core Senses"
        (let [browse-entry (first (filter #(= "wziąć" (:slug %))
                                          (:entries (:query/result (run-query ctx :lemma/browse {:page 1 :limit 50})))))
              full-profile (:query/result (run-query ctx :lemma/profile {:slug "wziąć"}))]
          (is (not (contains? browse-entry :extended-senses)))
          (is (= :verb (:primary-pos browse-entry)))
          (is (= 2 (count (:extended-senses full-profile))))))

      (testing "profile-page renders sb-details only when Extended Senses exist"
        (let [with-ext-page (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "wziąć"}))
              without-ext-page (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "stół"}))
              find-sb-details (fn [hiccup]
                                (->> (tree-seq coll? seq hiccup)
                                     (filter #(and (vector? %)
                                                   (keyword? (first %))
                                                   (str/starts-with? (name (first %)) "sb-details")))))]
          (let [details-nodes (find-sb-details with-ext-page)
                attrs (second (first details-nodes))]
            (is (= 1 (count details-nodes)))
            (is (= "Extended senses (2 less common usages)" (:summary attrs)))
            (is (nil? (:open attrs)))
            (is (str/includes? (pr-str with-ext-page) "to marry, to take as a spouse"))
            (is (str/includes? (pr-str with-ext-page) "Particle")))
          (is (empty? (find-sb-details without-ext-page)))
          (is (not (str/includes? (pr-str without-ext-page) "lemma-extended-senses")))))

      (testing "English-gloss search finds Extended Senses with :extended-english-gloss reason"
        (let [lord-res (:query/result (run-query ctx :lemma/search {:q "lord"}))
              cop-res (:query/result (run-query ctx :lemma/search {:q "cop"}))
              topical-res (:query/result (run-query ctx :lemma/search {:q "topical"}))]
          (is (= "pan" (-> lord-res :entries first :lemma)))
          (is (= :extended-english-gloss (-> lord-res :entries first :match-reason)))
          (is (= "pies" (-> cop-res :entries first :lemma)))
          (is (= :extended-english-gloss (-> cop-res :entries first :match-reason)))
          (is (= "aktualny" (-> topical-res :entries first :lemma)))
          (is (= :extended-english-gloss (-> topical-res :entries first :match-reason)))))

      (testing "Core Sense English-gloss matches strictly outrank Extended Sense matches regardless of frequency rank"
        (lemmas/publish-profile!
         ctx
         (sample-profile
          {:slug "ext-high-rank"
           :lemma "zamek"
           :rank 1
           :summary "castle, lock — everyday noun"
           :senses [{:pos :noun
                     :gloss "castle, lock"
                     :when-to-use "Everyday meaning."
                     :patterns [{:polish "Widzę stary **zamek**." :english "I see an old castle."}]}]
           :extended-senses [{:pos :noun
                              :gloss "shelter, refuge"
                              :when-to-use "Literary usage for a fortified refuge."
                              :patterns [{:polish "Szukali **zamku** przed burzą." :english "They sought shelter from the storm."}]
                              :register "literary"}]}))
        (lemmas/publish-profile!
         ctx
         (sample-profile
          {:slug "ext-mid-rank"
           :lemma "kryjówka"
           :rank 50
           :summary "hiding place — everyday noun"
           :senses [{:pos :noun
                     :gloss "hiding place"
                     :when-to-use "Everyday meaning."
                     :patterns [{:polish "To jest tajna **kryjówka**." :english "This is a secret hiding place."}]}]
           :extended-senses [{:pos :noun
                              :gloss "shelter, safe haven"
                              :when-to-use "Secondary usage for a protective place."
                              :patterns [{:polish "Udało im się znaleźć **kryjówkę**." :english "They managed to find shelter."}]
                              :register "formal"}]}))
        (lemmas/publish-profile!
         ctx
         (sample-profile
          {:slug "core-low-rank"
           :lemma "schronienie"
           :rank 800
           :summary "shelter, refuge — everyday noun"
           :senses [{:pos :noun
                     :gloss "sheltering place"
                     :when-to-use "Everyday word for shelter."
                     :patterns [{:polish "Znaleźli ciepłe **schronienie**." :english "They found warm shelter."}]}]
           :extended-senses []}))
        (let [res (:query/result (run-query ctx :lemma/search {:q "shelter"}))]
          (is (= ["schronienie" "zamek" "kryjówka"] (mapv :lemma (:entries res))))
          (is (= [:english-gloss :extended-english-gloss :extended-english-gloss]
                 (mapv :match-reason (:entries res))))))

      (testing "legacy profile-published events without :extended-senses replay cleanly with empty extended senses"
        (let [legacy-body (dissoc (sample-profile {:slug "legacy-okno" :lemma "legacy-okno" :rank 900})
                                  :extended-senses)
              find-sb-details (fn [hiccup]
                                (->> (tree-seq coll? seq hiccup)
                                     (filter #(and (vector? %)
                                                   (keyword? (first %))
                                                   (str/starts-with? (name (first %)) "sb-details")))))]
          (es/append (:event-store ctx)
                     {:tenant-id (:tenant-id ctx)
                      :events [(es/->event {:type :lemma/profile-published
                                            :tags #{}
                                            :body legacy-body})]})
          (let [replayed (lemmas/profile ctx "legacy-okno")
                page (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "legacy-okno"}))]
            (is (= [] (:extended-senses replayed)))
            (is (empty? (find-sb-details page)))
            (is (not (str/includes? (pr-str page) "lemma-extended-senses")))))))))

;; --- Top 1000 Polish Lemma Catalogue & Reflexive Lookup ---

(deftest top-1000-catalogue-satisfies-schemas-reciprocity-and-quality-obligations
  (let [entries (edn/read-string (slurp (io/resource lemmas/live-catalogue-resource)))
        verdict (lemmas/validate-catalogue-entries entries)
        by-slug (into {} (map (juxt :slug identity)) entries)
        slug-set (set (keys by-slug))
        bac (get by-slug "bać")
        asymmetric-aspects
        (for [{:keys [slug connections]} entries
              {:keys [kind target-slug in-catalogue]} connections
              :when (and (= :aspect-partner kind) in-catalogue (contains? slug-set target-slug))
              :let [target (get by-slug target-slug)]
              :when (not (some #(and (= :aspect-partner (:kind %)) (= slug (:target-slug %)))
                               (:connections target)))]
          [slug target-slug])]
    (is (= 1000 (count entries)))
    (is (= (vec (range 1 1001)) (mapv :rank entries)))
    (is (= "w" (:lemma (first entries))))
    (is (= "drogi" (:lemma (last entries))))
    (is (:valid? verdict) (pr-str (take 10 (:errors verdict))))
    (is (empty? asymmetric-aspects) (pr-str asymmetric-aspects))
    (is (every? #(every? (fn [sf] (not (contains? sf :frequency))) (:surface-forms %)) entries))
    (is (every? #(and (number? (:cumulative-coverage %)) (<= 0.0 (double (:cumulative-coverage %)) 100.0)) entries))
    (is (every? (fn [[a b]] (<= (double (:cumulative-coverage a)) (double (:cumulative-coverage b))))
                (partition 2 1 entries)))
    (is (= "Polska" (:lemma (get by-slug "polska"))))
    (is (= "Polak" (:lemma (get by-slug "polak"))))
    (is (pos? (count (filter #(seq (:extended-senses %)) entries))))
    (is (pos? (count (filter #(empty? (:extended-senses %)) entries))))
    (is (not (str/includes? (str/lower-case (pr-str (get by-slug "jak"))) "yak")))
    (testing "inherently reflexive verbs display '<verb> się' headwords with single-word slugs and matching audio clips"
      (let [reflexive-slugs ["dziać" "bać" "dowiedzieć" "podobać" "starać"
                             "pojawić" "zastanawiać" "zgodzić"
                             "uśmiechnąć" "pojawiać" "spodziewać" "przyglądać" "zdarzać" "odezwać"]]
        (doseq [slug reflexive-slugs]
          (let [entry (get by-slug slug)]
            (is (= (str slug " się") (:lemma entry)) slug)
            (is (true? (lemmas/pronunciation-clip-available? slug)) slug)))
        (is (= "bać się" (:lemma bac)))
        (is (= 328 (:rank bac)))
        (is (str/includes? (str/lower-case (:summary bac)) "się"))
        (is (str/includes? (str/lower-case (get-in bac [:grammar :reflexive-note])) "się"))
        (is (some #(str/includes? (str/lower-case (:polish %)) "się")
                  (mapcat :patterns (:senses bac))))
        (is (every? #(lemmas/pronunciation-clip-available? (:slug %)) entries))
        (doseq [{:keys [connections]} entries
                {:keys [target-slug target-lemma]} connections
                :when (contains? (set reflexive-slugs) target-slug)]
          (is (= (str target-slug " się") target-lemma)))))
    (testing "top-1,000 catalogue carries complete verified inflection classifications, verb Principal Parts, and spoiler-free Inflection Notes"
      (let [inflecting-pos #{:noun :adjective :pronoun :numeral :verb}
            impersonal-invar-verbs #{"można" "trzeba" "wiadomo" "widać" "warto" "wolno"}
            classless-allowed (into impersonal-invar-verbs #{"powinien" "więcej" "mało" "pół"})
            inflecting-entries (filter #(some inflecting-pos (map :pos (:senses %))) entries)
            non-inflecting-entries (remove #(some inflecting-pos (map :pos (:senses %))) entries)
            verb-entries (filter #(some #{:verb} (map :pos (:senses %))) entries)
            conjugating-verbs (remove #(contains? impersonal-invar-verbs (:slug %)) verb-entries)
            resolved-all (mapv lemmas/resolve-profile-inflections entries)
            covered-tabs (into #{} (comp (mapcat :classes) (keep :tab)) resolved-all)]
        (is (= #{:nouns :adjectives :pronouns :numerals :verbs} covered-tabs))
        (is (every? (fn [{:keys [slug grammar]}]
                      (or (contains? classless-allowed slug)
                          (seq (:inflection-classes grammar))))
                    inflecting-entries))
        (is (every? #(seq (get-in % [:grammar :inflection-note])) inflecting-entries))
        (is (every? (fn [{:keys [grammar]}]
                      (and (empty? (:inflection-classes grammar))
                           (nil? (:principal-parts grammar))
                           (nil? (:inflection-note grammar))))
                    non-inflecting-entries))
        (is (every? (fn [{:keys [lemma grammar]}]
                      (let [pp (:principal-parts grammar)
                            reflexive? (str/ends-with? lemma " się")]
                        (and (seq (:non-past-1sg pp))
                             (seq (:non-past-2sg pp))
                             (or (not reflexive?)
                                 (every? #(str/includes? (str/lower-case %) "się")
                                         (keep pp [:non-past-1sg :non-past-2sg :past-3sg-masc :imperative-2sg]))))))
                    conjugating-verbs))
        (is (every? (fn [{:keys [grammar]}]
                      (let [note (:inflection-note grammar)]
                        (not (re-find #"(?i)(?:=\s*['\"]|['\"]\s*=\s*[A-Za-z]|\b(?:means|meaning|translates?\s+as|in\s+English|literally)\b|\blit\.)"
                                      note))))
                    inflecting-entries))
        (is (= [:verb-irregular-byc]
               (mapv :class (:classes (lemmas/resolve-profile-inflections (get by-slug "być"))))))
        (is (= [:num-jeden :adj-hard]
               (mapv :class (:classes (lemmas/resolve-profile-inflections (get by-slug "jeden"))))))
        (is (= [:noun-fem-a]
               (mapv :class (:classes (lemmas/resolve-profile-inflections (get by-slug "polska"))))))))))

(deftest live-1000-catalogue-loading-and-reflexive-verb-lookup
  (with-context
    (fn [ctx]
      (testing "default ensure-seed-catalogue! loads all 1,000 profiles idempotently"
        (let [first-load (lemmas/ensure-seed-catalogue! ctx)
              second-load (lemmas/ensure-seed-catalogue! ctx)]
          (is (= 1000 (:published first-load)))
          (is (= 0 (:retired first-load)))
          (is (= 1000 (:total first-load)))
          (is (= 0 (:published second-load)))
          (is (= 1000 (:total second-load)))))

      (testing "ranked browse spans ranks 1 through 1,000 across 20 pages of 50"
        (let [page1 (:query/result (run-query ctx :lemma/browse {:page 1 :limit 50}))
              page20 (:query/result (run-query ctx :lemma/browse {:page 20 :limit 50}))]
          (is (= 1000 (:total page1)))
          (is (= 20 (:total-pages page1)))
          (is (= "w" (-> page1 :entries first :lemma)))
          (is (= "drogi" (-> page20 :entries last :lemma)))))

      (testing "inherently reflexive verbs match with or without się while displaying '<verb> się'"
        (let [by-headword (:query/result (run-query ctx :lemma/search {:q "bać"}))
              by-reflexive (:query/result (run-query ctx :lemma/search {:q "bać się"}))
              by-ascii (:query/result (run-query ctx :lemma/search {:q "bac sie"}))
              by-form (:query/result (run-query ctx :lemma/search {:q "boję się"}))
              by-bare-form (:query/result (run-query ctx :lemma/search {:q "boję"}))
              by-reversed (:query/result (run-query ctx :lemma/search {:q "się boję"}))
              by-starac (:query/result (run-query ctx :lemma/search {:q "starać się"}))
              by-starac-stem (:query/result (run-query ctx :lemma/search {:q "starać"}))
              bare-sie (:query/result (run-query ctx :lemma/search {:q "się"}))
              ma-sie (:query/result (run-query ctx :lemma/search {:q "ma się"}))]
          (is (= "bać się" (-> by-headword :entries first :lemma)))
          (is (= "bać" (-> by-headword :entries first :slug)))
          (is (= :exact-lemma (-> by-headword :entries first :match-reason)))
          (is (= "bać się" (-> by-reflexive :entries first :lemma)))
          (is (= :exact-lemma (-> by-reflexive :entries first :match-reason)))
          (is (= "bać się" (-> by-ascii :entries first :lemma)))
          (is (= "bać się" (-> by-form :entries first :lemma)))
          (is (= :exact-surface-form (-> by-form :entries first :match-reason)))
          (is (= ["boję"] (-> by-form :entries first :matched-forms)))
          (is (= "bać się" (-> by-bare-form :entries first :lemma)))
          (is (= "bać się" (-> by-reversed :entries first :lemma)))
          (is (= "starać się" (-> by-starac :entries first :lemma)))
          (is (= "starać się" (-> by-starac-stem :entries first :lemma)))
          (is (= "się" (-> bare-sie :entries first :lemma)))
          (is (= "mieć" (-> ma-sie :entries first :lemma)))
          (is (not (some #(= "mój" (:lemma %)) (:entries ma-sie))))))

      (testing "cross-catalogue links resolve reciprocally across the top 1,000 and display '<verb> się' targets"
        (let [robic (lemmas/profile ctx "robić")
              zrobic (lemmas/profile ctx "zrobić")
              bac (lemmas/profile ctx "bać")
              sie (lemmas/profile ctx "się")
              pojawiac (lemmas/profile ctx "pojawiać")
              robic-ap (first (filter #(= "zrobić" (:target-lemma %)) (:connections robic)))
              zrobic-ap (first (filter #(= "robić" (:target-lemma %)) (:connections zrobic)))
              sie-bac (first (filter #(= "bać" (:target-slug %)) (:connections sie)))
              pojawiac-ap (first (filter #(= "pojawić" (:target-slug %)) (:connections pojawiac)))
              out-conn (first (filter #(false? (:in-catalogue %)) (:connections bac)))]
          (is (true? (:in-catalogue robic-ap)))
          (is (= "zrobić" (:target-slug robic-ap)))
          (is (true? (:in-catalogue zrobic-ap)))
          (is (= "robić" (:target-slug zrobic-ap)))
          (is (= "bać się" (:target-lemma sie-bac)))
          (is (= "pojawić się" (:target-lemma pojawiac-ap)))
          (is (some? out-conn))
          (is (nil? (:target-slug out-conn)))))))

  (with-context
    (fn [ctx]
      (testing "upgrading from the representative fixture to the live top-1,000 catalogue retires removed slugs"
        (lemmas/load-representative-catalogue! ctx)
        (is (some? (lemmas/profile ctx "żółty")))
        (is (= "bać się" (:lemma (lemmas/profile ctx "bać"))))
        (let [upgrade (lemmas/load-live-catalogue! ctx)]
          (is (= 1000 (:published upgrade)))
          (is (= 3 (:retired upgrade)))
          (is (nil? (lemmas/profile ctx "żółty")))
          (is (nil? (lemmas/profile ctx "aktualny")))
          (is (nil? (lemmas/profile ctx "kakao")))
          (is (= "bać się" (:lemma (lemmas/profile ctx "bać")))))))))

;; --- Pronunciation Clips & Reflexive Ranking ---

(deftest pronunciation-clip-availability-and-http-media-responses
  (with-context
    (fn [ctx]
      (lemmas/load-representative-catalogue! ctx)

      (testing "clip availability and URLs annotate browse, search, and profile outputs"
        (let [wziac-prof (lemmas/profile ctx "wziąć")
              bac-prof (lemmas/profile ctx "bać")
              zolty-prof (lemmas/profile ctx "żółty")
              browse-by-slug (into {} (map (juxt :slug identity))
                                   (:entries (lemmas/browse ctx {:page 1 :limit 50})))]
          (is (true? (:has-pronunciation-clip wziac-prof)))
          (is (= (lemmas/pronunciation-clip-path "wziąć") (:pronunciation-clip-url wziac-prof)))
          (is (true? (:has-pronunciation-clip bac-prof)))
          (is (= (lemmas/pronunciation-clip-path "bać") (:pronunciation-clip-url bac-prof)))
          (is (false? (:has-pronunciation-clip zolty-prof)))
          (is (nil? (:pronunciation-clip-url zolty-prof)))
          (is (true? (get-in browse-by-slug ["być" :has-pronunciation-clip])))
          (is (false? (get-in browse-by-slug ["żółty" :has-pronunciation-clip])))))

      (testing "audio handler serves WAV bytes, HEAD, partial ranges, 304 ETag and 416 errors for active slugs"
        (let [full-resp (lemmas/pronunciation-clip-response
                         ctx {:request-method :get :path-params {:slug "wziąć"} :headers {}})
              encoded-resp (lemmas/pronunciation-clip-response
                            ctx {:request-method :get :path-params {:slug "wzi%C4%85%C4%87"} :headers {}})
              head-resp (lemmas/pronunciation-clip-response
                         ctx {:request-method :head :path-params {:slug "wziąć"} :headers {}})
              full-bytes (with-open [in (:body full-resp)] (.readAllBytes in))
              total (alength full-bytes)
              etag (get-in full-resp [:headers "ETag"])
              range-resp (lemmas/pronunciation-clip-response
                          ctx {:request-method :get
                               :path-params {:slug "wziąć"}
                               :headers {"range" "bytes=0-15"}})
              range-bytes (with-open [in (:body range-resp)] (.readAllBytes in))
              suffix-resp (lemmas/pronunciation-clip-response
                           ctx {:request-method :get
                                :path-params {:slug "wziąć"}
                                :headers {"range" "bytes=-32"}})
              suffix-bytes (with-open [in (:body suffix-resp)] (.readAllBytes in))
              bad-range-resp (lemmas/pronunciation-clip-response
                              ctx {:request-method :get
                                   :path-params {:slug "wziąć"}
                                   :headers {"range" (str "bytes=" total "-")}})
              not-mod-resp (lemmas/pronunciation-clip-response
                            ctx {:request-method :get
                                 :path-params {:slug "wziąć"}
                                 :headers {"if-none-match" etag}})]
          (is (= 200 (:status full-resp)))
          (is (= "audio/wav" (get-in full-resp [:headers "Content-Type"])))
          (is (= "bytes" (get-in full-resp [:headers "Accept-Ranges"])))
          (is (= "public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400"
                 (get-in full-resp [:headers "Cache-Control"])))
          (is (= (str total) (get-in full-resp [:headers "Content-Length"])))
          (is (= "RIFF" (String. full-bytes 0 4 "US-ASCII")))
          (is (= "WAVE" (String. full-bytes 8 4 "US-ASCII")))
          (is (= 200 (:status encoded-resp)))
          (is (= 200 (:status head-resp)))
          (is (= "" (:body head-resp)))
          (is (= 206 (:status range-resp)))
          (is (= "public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400"
                 (get-in range-resp [:headers "Cache-Control"])))
          (is (= (str "bytes 0-15/" total) (get-in range-resp [:headers "Content-Range"])))
          (is (= "16" (get-in range-resp [:headers "Content-Length"])))
          (is (= 16 (alength range-bytes)))
          (is (= "RIFF" (String. range-bytes 0 4 "US-ASCII")))
          (is (= 206 (:status suffix-resp)))
          (is (= 32 (alength suffix-bytes)))
          (is (= 416 (:status bad-range-resp)))
          (is (= "no-store" (get-in bad-range-resp [:headers "Cache-Control"])))
          (is (= (str "bytes */" total) (get-in bad-range-resp [:headers "Content-Range"])))
          (is (= 304 (:status not-mod-resp)))
          (is (= "public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400"
                 (get-in not-mod-resp [:headers "Cache-Control"])))))

      (testing "missing clips, unknown slugs, unsafe paths and retired profiles return 404"
        (let [missing-resp (lemmas/pronunciation-clip-response
                            ctx {:request-method :get :path-params {:slug "żółty"} :headers {}})]
          (is (= 404 (:status missing-resp)))
          (is (= "no-store" (get-in missing-resp [:headers "Cache-Control"]))))
        (is (= 404 (:status (lemmas/pronunciation-clip-response
                             ctx {:request-method :get :path-params {:slug "no-such-slug"} :headers {}}))))
        (is (= 404 (:status (lemmas/pronunciation-clip-response
                             ctx {:request-method :get :path-params {:slug "../top_1000_catalogue.edn"} :headers {}}))))
        (lemmas/retire-profile! ctx "wziąć")
        (is (= 404 (:status (lemmas/pronunciation-clip-response
                             ctx {:request-method :get :path-params {:slug "wziąć"} :headers {}})))))

      (testing "views render icon-only play buttons only when clips exist and autoplay toggles only on profiles"
        (let [find-nodes (fn [hiccup pred]
                           (->> (tree-seq coll? seq hiccup)
                                (filter #(and (vector? %) (pred %)))))
              play-btns (fn [hiccup]
                          (find-nodes hiccup #(and (map? (second %))
                                                   (contains? (second %) :data-lemma-audio-play))))
              toggles (fn [hiccup]
                        (find-nodes hiccup #(and (keyword? (first %))
                                                 (str/starts-with? (name (first %)) "sb-toggle"))))
              cat-hiccup (:datastar/hiccup (run-query ctx :lemma/catalogue-page {}))
              bac-profile (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "bać"}))
              zolty-profile (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "żółty"}))]
          (is (some #(= "bać" (get-in % [1 :data-lemma-audio-play])) (play-btns cat-hiccup)))
          (is (not (some #(= "żółty" (get-in % [1 :data-lemma-audio-play])) (play-btns cat-hiccup))))
          (is (empty? (toggles cat-hiccup)))
          (is (= 1 (count (play-btns bac-profile))))
          (is (= 1 (count (toggles bac-profile))))
          (is (empty? (play-btns zolty-profile)))
          (is (= 1 (count (toggles zolty-profile))))))

      (testing "exact headword matches outrank reflexive stem matches in search tie-breaking"
        (lemmas/publish-profile!
         ctx
         (sample-profile {:slug "testverb"
                          :lemma "testverb"
                          :rank 500
                          :senses [{:pos :verb
                                    :gloss "to test"
                                    :when-to-use "Plain test verb."
                                    :patterns [{:polish "Zawsze **testverb** to dobrze." :english "Always test it well."}]}]
                          :grammar {:verb-aspect :imperfective}
                          :surface-forms [{:form "testverb" :frequency 100 :label "infinitive"}]}))
        (lemmas/publish-profile!
         ctx
         (sample-profile {:slug "testverb-r"
                          :lemma "testverb się"
                          :rank 10
                          :senses [{:pos :verb
                                    :gloss "to test oneself"
                                    :when-to-use "Reflexive test verb."
                                    :patterns [{:polish "Lubię **testverb się** codziennie." :english "I like to test myself daily."}]}]
                          :grammar {:verb-aspect :imperfective
                                    :reflexive-note "Always reflexive with się."}
                          :surface-forms [{:form "testverb" :frequency 200 :label "infinitive (with się)"}]}))
        (is (= ["testverb" "testverb się"]
               (mapv :lemma (:entries (:query/result (run-query ctx :lemma/search {:q "testverb"}))))))
        (is (= ["testverb się" "testverb"]
               (mapv :lemma (:entries (:query/result (run-query ctx :lemma/search {:q "testverb się"}))))))))))

;; --- Spaced Repetition Study ---

(defn- learner-ctx
  ([ctx user-id email]
   (assoc ctx :auth-claims {:user-id user-id :email email}))
  ([ctx user-id email now-ms]
   (assoc ctx :auth-claims {:user-id user-id :email email} :lemma/now-ms now-ms)))

(deftest study-authorization-and-interim-signed-out-prompt
  (with-context
    (fn [ctx]
      (lemmas/load-representative-catalogue! ctx)
      (testing "mutating study commands and study-queue query require authentication"
        (is (= :cognitect.anomalies/forbidden
               (:cognitect.anomalies/category (lemmas/review-study-card! ctx "być" :good))))
        (is (= :cognitect.anomalies/forbidden
               (:cognitect.anomalies/category (lemmas/set-known-lemma! ctx "być" true))))
        (is (= :cognitect.anomalies/forbidden
               (:cognitect.anomalies/category (lemmas/set-personal-note! ctx "być" "Private mnemonic"))))
        (is (= :cognitect.anomalies/forbidden
               (:cognitect.anomalies/category
                (lemmas/update-study-settings! ctx {:request-retention 0.85 :maximum-interval 365}))))
        (is (= :cognitect.anomalies/forbidden
               (:cognitect.anomalies/category
                (lemmas/migrate-study-preview! ctx {:reviews [] :known-slugs []}))))
        (is (= :cognitect.anomalies/forbidden
               (:cognitect.anomalies/category (lemmas/study-queue ctx)))))

      (testing "signed-out visitors to /study get an interactive Study preview with persistent sign-in notice and prompts"
        (let [resp (run-query ctx :lemma/study-page {})
              rendered (pr-str (:datastar/hiccup resp))]
          (is (false? (:authenticated? (:query/result resp))))
          (is (true? (:preview? (:query/result resp))))
          (is (= "być" (get-in resp [:query/result :current-card :slug])))
          (is (str/includes? rendered "study-preview-notice"))
          (is (str/includes? rendered "preview-recall-direction"))
          (is (str/includes? rendered "preview-personal-note-sign-in-link"))
          (is (str/includes? rendered "preview-settings-sign-in-link"))
          (is (str/includes? rendered "/auth/sign-in"))
          (is (str/includes? rendered "/reference")))))))

(deftest catalogue-backed-fsrs6-queue-priority-and-beyond-1000-ranks
  (with-context
    (fn [ctx]
      (let [t0 1760000000000
            learner (learner-ctx ctx (random-uuid) "ania@example.org" t0)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "rank-1250" :lemma "wiosna" :rank 1250}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "rank-2" :lemma "w" :rank 2}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "rank-1" :lemma "być" :rank 1}))

        (testing "Study Queue derives cards from all active ranks (including > 1000) in ascending rank order"
          (let [q (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (= "rank-1" (get-in q [:current-card :slug])))
            (is (= :pl-to-en (get-in q [:current-card :direction])))
            (is (= :new (get-in q [:current-card :state])))
            (is (= {:due-learning 0 :due-review 0 :new 3 :buried 0 :known 0 :total-active-lemmas 3}
                   (:counts q)))
            (is (= "1m" (get-in q [:preview-intervals :again :label])))
            (is (= "5m" (get-in q [:preview-intervals :hard :label])))
            (is (= "10m" (get-in q [:preview-intervals :good :label])))
            (is (= "8d" (get-in q [:preview-intervals :easy :label])))))

        (testing "FSRS-6 ratings advance states and queue prioritizes due learning > due review > unstarted rank order"
          (let [r1 (lemmas/review-study-card! learner "rank-1" :good)]
            (is (nil? (:cognitect.anomalies/category r1)))
            (is (= 6 (:fsrs-version (:command/result r1))))
            (is (= :learning (:state (:command/result r1))))
            (is (= 1 (:reps (:command/result r1)))))

          (let [r2 (lemmas/review-study-card! learner "rank-2" :easy)]
            (is (nil? (:cognitect.anomalies/category r2)))
            (is (= :review (:state (:command/result r2))))
            (is (= 8 (:scheduled-days (:command/result r2)))))

          (let [q-after-two (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (= "rank-1250" (get-in q-after-two [:current-card :slug])))
            (is (= 1 (get-in q-after-two [:counts :new])))
            (is (some? (:next-due-ms q-after-two))))

          (let [t-learning-due (+ t0 (* 11 60 1000))
                q-learning (:query/result (lemmas/study-queue learner {:now-ms t-learning-due}))]
            (is (= "rank-1" (get-in q-learning [:current-card :slug])))
            (is (= 1 (get-in q-learning [:counts :due-learning]))))

          (let [t-both-due (+ t0 (* 9 24 60 60 1000))
                q-both (:query/result (lemmas/study-queue learner {:now-ms t-both-due}))]
            (is (= "rank-1" (get-in q-both [:current-card :slug])))
            (is (= 1 (get-in q-both [:counts :due-learning])))
            (is (= 1 (get-in q-both [:counts :due-review])))
            (lemmas/review-study-card! (assoc learner :lemma/now-ms t-both-due) "rank-1" :good)
            (let [q-review (:query/result (lemmas/study-queue learner {:now-ms t-both-due}))]
              (is (= "rank-2" (get-in q-review [:current-card :slug])))
              (is (= 0 (get-in q-review [:counts :due-learning])))
              (is (= 1 (get-in q-review [:counts :due-review]))))))))))

(deftest reversible-known-lemmas-preserve-fsrs-history-and-isolate-accounts
  (with-context
    (fn [ctx]
      (let [t0 1760000000000
            user-a (random-uuid)
            user-b (random-uuid)
            ctx-a (learner-ctx ctx user-a "a@example.org" t0)
            ctx-b (learner-ctx ctx user-b "b@example.org" t0)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "byc" :lemma "być" :rank 1}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "miec" :lemma "mieć" :rank 2}))

        (lemmas/review-study-card! ctx-a "byc" :good)
        (let [sched-before (lemmas/study-schedule ctx user-a "byc")]
          (is (= :learning (:state sched-before)))
          (is (= 1 (:reps sched-before)))

          (testing "marking a reviewed Lemma as Known excludes it from queue and blocks review without deleting FSRS state"
            (is (nil? (:cognitect.anomalies/category (lemmas/set-known-lemma! ctx-a "byc" true))))
            (is (true? (lemmas/known-lemma? ctx user-a "byc")))
            (is (= :cognitect.anomalies/conflict
                   (:cognitect.anomalies/category (lemmas/review-study-card! ctx-a "byc" :good))))
            (let [q-a (:query/result (lemmas/study-queue ctx-a {:now-ms (+ t0 (* 15 60 1000))}))]
              (is (= "miec" (get-in q-a [:current-card :slug])))
              (is (= 1 (get-in q-a [:counts :known])))
              (is (= ["byc"] (mapv :slug (:known-lemmas q-a))))
              (is (= 1 (:reps (first (:known-lemmas q-a)))))))

          (testing "other accounts remain completely isolated"
            (is (false? (lemmas/known-lemma? ctx user-b "byc")))
            (let [q-b (:query/result (lemmas/study-queue ctx-b {:now-ms t0}))]
              (is (= "byc" (get-in q-b [:current-card :slug])))
              (is (= {:due-learning 0 :due-review 0 :new 2 :buried 0 :known 0 :total-active-lemmas 2}
                     (:counts q-b)))))

          (testing "restoring a Known Lemma restores exact prior FSRS-6 schedule history"
            (is (nil? (:cognitect.anomalies/category (lemmas/set-known-lemma! ctx-a "byc" false))))
            (is (false? (lemmas/known-lemma? ctx user-a "byc")))
            (let [sched-after (lemmas/study-schedule ctx user-a "byc")
                  q-a (:query/result (lemmas/study-queue ctx-a {:now-ms (+ t0 (* 15 60 1000))}))]
              (is (= (select-keys sched-before [:state :reps :lapses :stability :difficulty :due-ms])
                     (select-keys sched-after [:state :reps :lapses :stability :difficulty :due-ms])))
              (is (= "byc" (get-in q-a [:current-card :slug])))
              (is (= 0 (get-in q-a [:counts :known])))))

          (testing "marking and restoring an unstarted Lemma creates no phantom schedule"
            (lemmas/set-known-lemma! ctx-a "miec" true)
            (lemmas/set-known-lemma! ctx-a "miec" false)
            (is (nil? (lemmas/study-schedule ctx user-a "miec")))))))))

(deftest profile-updates-and-retirement-flow-into-study-queue-while-preserving-history
  (with-context
    (fn [ctx]
      (let [t0 1760000000000
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "jan@example.org" t0)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "dom" :lemma "dom" :rank 1
                                                      :summary "initial summary"}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "kot" :lemma "kot" :rank 2}))

        (lemmas/review-study-card! learner "dom" :good)
        (let [saved (lemmas/study-schedule ctx user-id "dom")]
          (testing "updating a Lemma Profile flows immediately into its Study Card"
            (lemmas/publish-profile! ctx (sample-profile {:slug "dom" :lemma "dom" :rank 1
                                                          :summary "refreshed summary"}))
            (let [q (:query/result (lemmas/study-queue learner {:now-ms (+ t0 (* 15 60 1000))}))]
              (is (= "refreshed summary" (get-in q [:current-card :profile :summary])))))

          (testing "retiring a Lemma Profile removes its Study Card from queue while preserving FSRS history"
            (lemmas/retire-profile! ctx "dom")
            (is (= :cognitect.anomalies/not-found
                   (:cognitect.anomalies/category (lemmas/review-study-card! learner "dom" :good))))
            (is (= :cognitect.anomalies/not-found
                   (:cognitect.anomalies/category (lemmas/set-known-lemma! learner "dom" true))))
            (let [q (:query/result (lemmas/study-queue learner {:now-ms (+ t0 (* 15 60 1000))}))]
              (is (= "kot" (get-in q [:current-card :slug])))
              (is (= 1 (get-in q [:counts :total-active-lemmas]))))

            (lemmas/publish-profile! ctx (sample-profile {:slug "dom" :lemma "dom" :rank 1
                                                          :summary "republished summary"}))
            (let [restored-sched (lemmas/study-schedule ctx user-id "dom")
                  q (:query/result (lemmas/study-queue learner {:now-ms (+ t0 (* 15 60 1000))}))]
              (is (= (select-keys saved [:state :reps :stability :difficulty :due-ms])
                     (select-keys restored-sched [:state :reps :stability :difficulty :due-ms])))
              (is (= "dom" (get-in q [:current-card :slug])))
              (is (= "republished summary" (get-in q [:current-card :profile :summary]))))))))))

(deftest study-settings-validation-custom-weights-and-views
  (with-context
    (fn [ctx]
      (let [t0 1760000000000
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "zofia@example.org" t0)
            custom-weights [0.22 1.30 2.40 8.50 6.40 0.85 3.00 0.01 1.85 0.16 0.80
                            1.50 0.06 0.30 1.55 0.60 1.85 0.55 0.09 0.14 0.16]]
        (lemmas/load-representative-catalogue! ctx)

        (testing "valid retention, maximum interval, and 21-weight vector persist and affect previews"
          (let [before (:query/result (lemmas/study-queue learner {:now-ms t0}))
                updated (lemmas/update-study-settings!
                         learner
                         {:request-retention 0.85
                          :maximum-interval 180
                          :weights custom-weights})
                after (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (nil? (:cognitect.anomalies/category updated)))
            (is (= 0.85 (get-in after [:settings :request-retention])))
            (is (= 180 (get-in after [:settings :maximum-interval])))
            (is (true? (:custom-weights? after)))
            (is (not= (get-in before [:preview-intervals :easy :scheduled-days])
                      (get-in after [:preview-intervals :easy :scheduled-days])))))

        (testing "reset-weights restores official FSRS-6 defaults while keeping retention and max interval"
          (let [reset-res (lemmas/update-study-settings!
                           learner
                           {:request-retention 0.88
                            :maximum-interval 365
                            :reset-weights true})
                after (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (nil? (:cognitect.anomalies/category reset-res)))
            (is (= 0.88 (get-in after [:settings :request-retention])))
            (is (false? (:custom-weights? after)))))

        (testing "invalid retention, max interval, or out-of-bounds weights are rejected"
          (is (= :cognitect.anomalies/incorrect
                 (:cognitect.anomalies/category
                  (lemmas/update-study-settings! learner {:request-retention 1.0 :maximum-interval 365}))))
          (is (= :cognitect.anomalies/incorrect
                 (:cognitect.anomalies/category
                  (lemmas/update-study-settings! learner {:request-retention 0.9 :maximum-interval 0}))))
          (is (= :cognitect.anomalies/incorrect
                 (:cognitect.anomalies/category
                  (lemmas/update-study-settings! learner {:request-retention 0.9
                                                          :maximum-interval 365
                                                          :weights (vec (repeat 21 999.0))}))))
          (is (= :cognitect.anomalies/incorrect
                 (:cognitect.anomalies/category
                  (lemmas/update-study-settings! learner {:request-retention 0.9
                                                          :maximum-interval 365
                                                          :weights [1.0 2.0]})))))

        (testing "Study view renders reflexive się headword, Pronunciation Clip controls, Core Senses, and top-level nav"
          (let [bac-only-ctx (assoc learner :lemma/now-ms t0)]
            (lemmas/retire-profile! ctx "być")
            (doseq [slug (remove #{"bać"} (lemmas/active-slugs ctx))]
              (lemmas/retire-profile! ctx slug))
            (let [study-resp (run-query bac-only-ctx :lemma/study-page {})
                  study-text (pr-str (:datastar/hiccup study-resp))
                  ref-text (pr-str (:datastar/hiccup (run-query bac-only-ctx :lemma/catalogue-page {})))]
              (is (str/includes? study-text "bać się"))
              (is (str/includes? study-text "data-lemma-audio-play"))
              (is (str/includes? study-text "data-lemma-autoplay-toggle"))
              (is (str/includes? study-text "study-open-profile-link"))
              (is (not (str/includes? study-text "lemma-glance-dialog")))
              (is (str/includes? study-text "/reference"))
              (is (str/includes? ref-text "/study")))))))))

;; --- Recall Directions & Personal Notes ---

(deftest configurable-recall-direction-independent-schedules-and-replay
  (with-context
    (fn [ctx]
      (let [t0 1765972800000
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "kasia@example.org" t0)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "byc" :lemma "być" :rank 1}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "miec" :lemma "mieć" :rank 2}))

        (testing "legacy study-settings-updated events without recall-direction or timezone replay cleanly"
          (es/append (:event-store ctx)
                     {:tenant-id (:tenant-id ctx)
                      :events [(es/->event {:type :lemma/study-settings-updated
                                            :tags #{[:user user-id] [:study-settings user-id]}
                                            :body {:user-id user-id
                                                   :request-retention 0.88
                                                   :maximum-interval 365
                                                   :weights [0.212 1.2931 2.3065 8.2956 6.4133 0.8334 3.0194
                                                             0.001 1.8722 0.1666 0.796 1.4835 0.0614 0.2629
                                                             1.6483 0.6014 1.8729 0.5425 0.0912 0.0658 0.1542]
                                                   :updated-at-ms t0}})]})
          (let [replayed (lemmas/learner-study-settings ctx user-id)
                q (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (= :pl-to-en (:recall-direction replayed)))
            (is (= "UTC" (:timezone replayed)))
            (is (= :pl-to-en (:recall-direction q)))
            (is (= "UTC" (:timezone q)))))

        (testing "switching recall direction keeps per-direction FSRS-6 schedules completely independent and non-destructive"
          (lemmas/review-study-card! learner "byc" :good :pl-to-en)
          (let [pl-sched-before (lemmas/study-schedule ctx user-id "byc" :pl-to-en)]
            (is (= :learning (:state pl-sched-before)))
            (is (nil? (lemmas/study-schedule ctx user-id "byc" :en-to-pl)))

            (is (nil? (:cognitect.anomalies/category
                       (lemmas/update-study-settings!
                        learner
                        {:request-retention 0.88
                         :maximum-interval 365
                         :recall-direction :en-to-pl}))))

            (let [q-en (:query/result (lemmas/study-queue learner {:now-ms t0}))]
              (is (= :en-to-pl (:recall-direction q-en)))
              (is (= "byc" (get-in q-en [:current-card :slug])))
              (is (= :en-to-pl (get-in q-en [:current-card :direction])))
              (is (= :new (get-in q-en [:current-card :state])))
              (is (= 2 (get-in q-en [:counts :new]))))

            (let [en-rev (lemmas/review-study-card! learner "byc" :easy :en-to-pl)]
              (is (nil? (:cognitect.anomalies/category en-rev)))
              (is (= :review (:state (:command/result en-rev))))
              (is (= :en-to-pl (:direction (:command/result en-rev)))))

            (is (nil? (:cognitect.anomalies/category
                       (lemmas/update-study-settings!
                        learner
                        {:request-retention 0.88
                         :maximum-interval 365
                         :recall-direction :pl-to-en}))))

            (let [pl-sched-after (lemmas/study-schedule ctx user-id "byc" :pl-to-en)
                  en-sched-after (lemmas/study-schedule ctx user-id "byc" :en-to-pl)
                  q-pl (:query/result (lemmas/study-queue learner {:now-ms (+ t0 (* 11 60 1000))}))]
              (is (= (select-keys pl-sched-before [:state :reps :due-ms :stability :difficulty])
                     (select-keys pl-sched-after [:state :reps :due-ms :stability :difficulty])))
              (is (= :review (:state en-sched-after)))
              (is (= "byc" (get-in q-pl [:current-card :slug])))
              (is (= :pl-to-en (get-in q-pl [:current-card :direction]))))))

        (testing "invalid IANA timezone identifiers are rejected"
          (is (= :cognitect.anomalies/incorrect
                 (:cognitect.anomalies/category
                  (lemmas/update-study-settings!
                   learner
                   {:request-retention 0.9
                    :maximum-interval 365
                    :timezone "Mars/Olympus_Mons"})))))))))

(deftest same-day-sibling-burying-timezone-boundary-and-known-lemma-scope
  (with-context
    (fn [ctx]
      (let [t-2230-utc 1766010600000
            t-2245-utc (+ t-2230-utc (* 15 60 1000))
            t-2315-utc (+ t-2230-utc (* 45 60 1000))
            t-next-utc (+ t-2230-utc (* 3 60 60 1000))
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "piotr@example.org" t-2230-utc)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "byc" :lemma "być" :rank 1}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "miec" :lemma "mieć" :rank 2}))

        (is (nil? (:cognitect.anomalies/category
                   (lemmas/update-study-settings!
                    learner
                    {:request-retention 0.9
                     :maximum-interval 365
                     :recall-direction :both
                     :timezone "UTC"}))))

        (testing "in Both mode, pl-to-en precedes en-to-pl for unstarted rank #1 and reviewing buries sibling until next local day"
          (let [q0 (:query/result (lemmas/study-queue learner {:now-ms t-2230-utc}))]
            (is (= "byc" (get-in q0 [:current-card :slug])))
            (is (= :pl-to-en (get-in q0 [:current-card :direction])))
            (is (= 4 (get-in q0 [:counts :new])))
            (is (= 0 (get-in q0 [:counts :buried]))))

          (lemmas/review-study-card! learner "byc" :good :pl-to-en)

          (let [q-same-day (:query/result (lemmas/study-queue learner {:now-ms t-2230-utc}))]
            (is (= "miec" (get-in q-same-day [:current-card :slug])))
            (is (= :pl-to-en (get-in q-same-day [:current-card :direction])))
            (is (= 1 (get-in q-same-day [:counts :buried])))
            (is (= 2 (get-in q-same-day [:counts :new]))))

          (testing "the reviewed direction itself still appears for its same-day learning step while its sibling remains buried"
            (let [q-learning-due (:query/result (lemmas/study-queue learner {:now-ms t-2245-utc}))]
              (is (= "byc" (get-in q-learning-due [:current-card :slug])))
              (is (= :pl-to-en (get-in q-learning-due [:current-card :direction])))
              (is (= 1 (get-in q-learning-due [:counts :due-learning])))
              (is (= 1 (get-in q-learning-due [:counts :buried])))))

          (testing "local timezone boundary determines when a buried sibling unburies"
            (let [q-still-utc (:query/result (lemmas/study-queue learner {:now-ms t-2315-utc :timezone "UTC"}))
                  q-warsaw (:query/result (lemmas/study-queue learner {:now-ms t-2315-utc :timezone "Europe/Warsaw"}))
                  q-next-utc (:query/result (lemmas/study-queue learner {:now-ms t-next-utc :timezone "UTC"}))]
              (is (= 1 (get-in q-still-utc [:counts :buried])))
              (is (= 0 (get-in q-warsaw [:counts :buried])))
              (is (= 0 (get-in q-next-utc [:counts :buried]))))))

        (testing "marking a Lemma as Known excludes both directions and restoring preserves both directional schedules"
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-next-utc) "byc" :easy :en-to-pl)
          (let [pl-before (lemmas/study-schedule ctx user-id "byc" :pl-to-en)
                en-before (lemmas/study-schedule ctx user-id "byc" :en-to-pl)]
            (is (some? pl-before))
            (is (some? en-before))
            (is (nil? (:cognitect.anomalies/category (lemmas/set-known-lemma! learner "byc" true))))
            (is (= :cognitect.anomalies/conflict
                   (:cognitect.anomalies/category (lemmas/review-study-card! learner "byc" :good :pl-to-en))))
            (is (= :cognitect.anomalies/conflict
                   (:cognitect.anomalies/category (lemmas/review-study-card! learner "byc" :good :en-to-pl))))
            (let [q-known (:query/result (lemmas/study-queue learner {:now-ms t-next-utc}))
                  known-entry (first (:known-lemmas q-known))]
              (is (= "miec" (get-in q-known [:current-card :slug])))
              (is (= 1 (get-in q-known [:counts :known])))
              (is (= 2 (:reps known-entry)))
              (is (= #{:pl-to-en :en-to-pl} (set (keys (:directions known-entry))))))
            (is (nil? (:cognitect.anomalies/category (lemmas/set-known-lemma! learner "byc" false))))
            (is (= pl-before (lemmas/study-schedule ctx user-id "byc" :pl-to-en)))
            (is (= en-before (lemmas/study-schedule ctx user-id "byc" :en-to-pl)))))))))

(deftest leak-free-production-prompts-across-catalogue-and-views
  (with-context
    (fn [ctx]
      (let [t0 1765972800000
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "ola@example.org" t0)
            polish-diacritics #"[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]"]
        (lemmas/load-representative-catalogue! ctx)

        (testing "production-prompt projects Core Senses with Polish-free glosses/cues, blanked Example Sentences, POS groups, and verb aspect"
          (let [byc-prompt (lemmas/production-prompt (lemmas/profile ctx "być"))
                wziac-prompt (lemmas/production-prompt (lemmas/profile ctx "wziąć"))
                jak-prompt (lemmas/production-prompt (lemmas/profile ctx "jak"))
                byc-senses (mapcat :senses (:sense-groups byc-prompt))
                wziac-senses (mapcat :senses (:sense-groups wziac-prompt))
                byc-gloss-cue (str/join " " (mapcat (juxt :gloss :when-to-use) byc-senses))
                wziac-gloss-cue (str/join " " (mapcat (juxt :gloss :when-to-use) wziac-senses))
                byc-text (pr-str byc-prompt)
                wziac-text (pr-str wziac-prompt)]
            (is (= :imperfective (:verb-aspect byc-prompt)))
            (is (= :perfective (:verb-aspect wziac-prompt)))
            (is (nil? (:verb-aspect jak-prompt)))
            (is (= [:adverb :conjunction] (:pos-list jak-prompt)))
            (is (= 2 (count (:sense-groups jak-prompt))))
            (is (= [1 2 3] (mapv :number (mapcat :senses (:sense-groups jak-prompt)))))
            (is (not (re-find polish-diacritics byc-gloss-cue)))
            (is (not (str/includes? byc-text "to jest")))
            (is (not (str/includes? byc-text "nie ma")))
            (is (not (str/includes? byc-text "Jestem")))
            (is (str/includes? byc-text "___ w domu."))
            (is (str/includes? byc-text "I am at home."))
            (is (not (re-find polish-diacritics wziac-gloss-cue)))
            (is (not (str/includes? wziac-text "brać")))
            (is (not (str/includes? wziac-text "Weź")))))

        (testing "all 1,000 live catalogue lemmas produce Polish-free glosses/cues and leak-free uniformly blanked Example Sentences"
          (let [entries (edn/read-string (slurp (io/resource lemmas/live-catalogue-resource)))]
            (is (:valid? (lemmas/validate-catalogue-entries entries)))
            (doseq [entry entries
                    :let [prompt (lemmas/production-prompt entry)
                          reflexive? (str/ends-with? (:lemma entry) " się")
                          senses (mapcat :senses (:sense-groups prompt))]]
              (is (seq senses) (:slug entry))
              (doseq [{:keys [gloss when-to-use examples]} senses]
                (is (not (str/blank? gloss)) (:slug entry))
                (is (nil? (re-find polish-diacritics gloss)) (pr-str [(:slug entry) gloss]))
                (when when-to-use
                  (is (nil? (re-find polish-diacritics when-to-use)) (pr-str [(:slug entry) when-to-use])))
                (is (<= 1 (count examples) 2) (:slug entry))
                (doseq [{:keys [blanked-polish english]} examples]
                  (is (str/includes? blanked-polish "___") (pr-str [(:slug entry) blanked-polish]))
                  (is (not (str/includes? blanked-polish "**")) (pr-str [(:slug entry) blanked-polish]))
                  (is (not (str/blank? english)) (:slug entry))
                  (when reflexive?
                    (is (nil? (re-find #"(?iu)(?<!\p{L})się(?!\p{L})" blanked-polish))
                        (pr-str [(:slug entry) blanked-polish]))))))))

        (testing "EN -> PL Study view keeps Polish headword, audio play button, and Personal Note strictly inside #study-card-back"
          (lemmas/update-study-settings! learner {:request-retention 0.9
                                                  :maximum-interval 365
                                                  :recall-direction :en-to-pl})
          (lemmas/set-personal-note! learner "być" "Remember instrumental for professions!")
          (let [hiccup (:datastar/hiccup (run-query learner :lemma/study-page {:now-ms t0}))
                find-by-id (fn [tree target-id]
                             (->> (tree-seq coll? seq tree)
                                  (filter #(and (vector? %)
                                                (keyword? (first %))
                                                (str/includes? (name (first %)) (str "#" target-id))))
                                  first))
                card-node (find-by-id hiccup "study-card")
                front-node (find-by-id hiccup "study-card-production-prompt")
                back-node (find-by-id hiccup "study-card-back")
                front-text (pr-str front-node)
                back-text (pr-str back-node)]
            (is (= "en-to-pl" (get-in card-node [1 :data-study-direction])))
            (is (= "reveal" (get-in card-node [1 :data-study-autoplay-on])))
            (is (some? front-node))
            (is (not (str/includes? front-text "być")))
            (is (not (str/includes? front-text "data-lemma-audio-play")))
            (is (not (str/includes? front-text "Remember instrumental")))
            (is (str/includes? (pr-str card-node) "Imperfective verb"))
            (is (str/includes? back-text "być"))
            (is (str/includes? back-text "data-lemma-audio-play"))
            (is (str/includes? back-text "Remember instrumental for professions!"))
            (is (str/includes? back-text "personal-note-visibility-notice"))))))))

(deftest private-personal-notes-crud-isolation-and-retirement-preservation
  (with-context
    (fn [ctx]
      (let [t0 1765972800000
            user-a (random-uuid)
            user-b (random-uuid)
            ctx-a (learner-ctx ctx user-a "a@example.org" t0)
            ctx-b (learner-ctx ctx user-b "b@example.org" t0)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "dom" :lemma "dom" :rank 1}))

        (testing "learner creates, edits, normalizes, and shares one Personal Note across both recall directions"
          (let [created (lemmas/set-personal-note! ctx-a "dom" "  Dom like 'dome'\r\nSecond line  ")]
            (is (nil? (:cognitect.anomalies/category created)))
            (is (= "Dom like 'dome'\nSecond line" (lemmas/personal-note ctx user-a "dom")))
            (is (nil? (lemmas/personal-note ctx user-b "dom")))

            (let [q-pl (:query/result (lemmas/study-queue ctx-a {:now-ms t0}))
                  q-b (:query/result (lemmas/study-queue ctx-b {:now-ms t0}))]
              (is (= "Dom like 'dome'\nSecond line" (get-in q-pl [:current-card :personal-note])))
              (is (nil? (get-in q-b [:current-card :personal-note]))))

            (lemmas/update-study-settings! ctx-a {:request-retention 0.9
                                                  :maximum-interval 365
                                                  :recall-direction :en-to-pl})
            (let [q-en (:query/result (lemmas/study-queue ctx-a {:now-ms t0}))]
              (is (= :en-to-pl (get-in q-en [:current-card :direction])))
              (is (= "Dom like 'dome'\nSecond line" (get-in q-en [:current-card :personal-note]))))))

        (testing "Personal Note survives Lemma Profile retirement and republication"
          (lemmas/retire-profile! ctx "dom")
          (is (= :cognitect.anomalies/not-found
                 (:cognitect.anomalies/category (lemmas/set-personal-note! ctx-a "dom" "Updated"))))
          (lemmas/publish-profile! ctx (sample-profile {:slug "dom" :lemma "dom" :rank 1}))
          (is (= "Dom like 'dome'\nSecond line" (lemmas/personal-note ctx user-a "dom"))))

        (testing "notes exceeding 1,000 characters are rejected and blank input clears the note"
          (is (= :cognitect.anomalies/incorrect
                 (:cognitect.anomalies/category
                  (lemmas/set-personal-note! ctx-a "dom" (apply str (repeat 1001 "a"))))))
          (is (nil? (:cognitect.anomalies/category (lemmas/set-personal-note! ctx-a "dom" "   "))))
          (is (nil? (lemmas/personal-note ctx user-a "dom")))
          (let [q-after (:query/result (lemmas/study-queue ctx-a {:now-ms t0}))]
            (is (nil? (get-in q-after [:current-card :personal-note])))))))))

;; --- Daily Pacing & Reference Integration ---

(deftest daily-new-card-limit-local-day-reset-and-uncapped-due-reviews
  (with-context
    (fn [ctx]
      (let [t-day1-utc-2230 1765924200000
            t-day1-plus-15m (+ t-day1-utc-2230 (* 15 60 1000))
            t-day1-utc-2330 (+ t-day1-utc-2230 (* 60 60 1000))
            t-day2-utc-0010 (+ t-day1-utc-2230 (* 100 60 1000))
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "pacer@example.org" t-day1-utc-2230)]
        (doseq [n (range 1 6)]
          (lemmas/publish-profile! ctx (sample-profile {:slug (str "word-" n)
                                                        :lemma (str "word-" n)
                                                        :rank n})))

        (testing "default daily new-card limit is 10 and negative values are rejected"
          (let [q0 (:query/result (lemmas/study-queue learner {:now-ms t-day1-utc-2230}))]
            (is (= 10 (get-in q0 [:settings :daily-new-limit])))
            (is (= 10 (get-in q0 [:pacing :daily-new-limit])))
            (is (= 0 (get-in q0 [:pacing :new-introduced-today])))
            (is (= 10 (get-in q0 [:pacing :new-remaining-today]))))
          (is (= :cognitect.anomalies/incorrect
                 (:cognitect.anomalies/category
                  (lemmas/update-study-settings! learner {:request-retention 0.9
                                                          :maximum-interval 365
                                                          :daily-new-limit -1})))))

        (testing "reaching daily new-card limit enters caught-up state while due learning/reviews remain uncapped"
          (is (nil? (:cognitect.anomalies/category
                     (lemmas/update-study-settings! learner {:request-retention 0.9
                                                             :maximum-interval 365
                                                             :timezone "UTC"
                                                             :daily-new-limit 2}))))
          (lemmas/review-study-card! learner "word-1" :good :pl-to-en)
          (lemmas/review-study-card! learner "word-2" :easy :pl-to-en)
          (let [q-capped (:query/result (lemmas/study-queue learner {:now-ms t-day1-utc-2230}))]
            (is (nil? (:current-card q-capped)))
            (is (= 3 (get-in q-capped [:counts :new])))
            (is (= 2 (get-in q-capped [:pacing :new-introduced-today])))
            (is (= 0 (get-in q-capped [:pacing :new-remaining-today])))
            (is (true? (get-in q-capped [:pacing :can-study-extra-new?]))))

          (let [q-due-learning (:query/result (lemmas/study-queue learner {:now-ms t-day1-plus-15m}))]
            (is (= "word-1" (get-in q-due-learning [:current-card :slug])))
            (is (= 1 (get-in q-due-learning [:counts :due-learning])))
            (is (= 0 (get-in q-due-learning [:pacing :new-remaining-today]))))

          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day1-plus-15m) "word-1" :good :pl-to-en)
          (let [q-after-relearning (:query/result (lemmas/study-queue learner {:now-ms t-day1-plus-15m}))]
            (is (= 2 (get-in q-after-relearning [:pacing :new-introduced-today])))
            (is (nil? (:current-card q-after-relearning)))))

        (testing "daily new-card limit of 0 allows review-only days without blocking due reviews"
          (is (nil? (:cognitect.anomalies/category
                     (lemmas/update-study-settings! learner {:request-retention 0.9
                                                             :maximum-interval 365
                                                             :daily-new-limit 0}))))
          (let [sched-2 (lemmas/study-schedule ctx user-id "word-2" :pl-to-en)
                q-review-only (:query/result (lemmas/study-queue learner {:now-ms (:due-ms sched-2)}))]
            (is (= 0 (get-in q-review-only [:pacing :daily-new-limit])))
            (is (= "word-1" (get-in q-review-only [:current-card :slug])))
            (is (= 2 (get-in q-review-only [:counts :due-review])))))

        (testing "local calendar day rollover resets today's new-card count according to timezone"
          (is (nil? (:cognitect.anomalies/category
                     (lemmas/update-study-settings! learner {:request-retention 0.9
                                                             :maximum-interval 365
                                                             :timezone "UTC"
                                                             :daily-new-limit 2}))))
          (let [q-still-utc (:query/result (lemmas/study-queue learner {:now-ms t-day1-utc-2330}))
                q-warsaw (:query/result (lemmas/study-queue learner {:now-ms t-day1-utc-2330 :timezone "Europe/Warsaw"}))
                q-next-utc (:query/result (lemmas/study-queue learner {:now-ms t-day2-utc-0010}))]
            (is (= 2 (get-in q-still-utc [:pacing :new-introduced-today])))
            (is (nil? (:current-card q-still-utc)))
            (is (= 0 (get-in q-warsaw [:pacing :new-introduced-today])))
            (is (= "word-3" (get-in q-warsaw [:current-card :slug])))
            (is (= 0 (get-in q-next-utc [:pacing :new-introduced-today])))
            (is (= "word-3" (get-in q-next-utc [:current-card :slug])))))))))

(deftest explicit-study-extra-new-cards-and-review-ahead-batches
  (with-context
    (fn [ctx]
      (let [t0 1765972800000
            hour-ms (* 60 60 1000)
            day-ms (* 24 hour-ms)
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "ahead@example.org" t0)]
        (doseq [n (range 1 12)]
          (lemmas/publish-profile! ctx (sample-profile {:slug (str "item-" n)
                                                        :lemma (str "item-" n)
                                                        :rank n})))

        (testing "unauthenticated callers cannot request extra new cards or review ahead"
          (is (= :cognitect.anomalies/forbidden
                 (:cognitect.anomalies/category (lemmas/request-extra-new-cards! ctx {}))))
          (is (= :cognitect.anomalies/forbidden
                 (:cognitect.anomalies/category (lemmas/request-review-ahead! ctx {})))))

        (testing "request-extra-new-cards unlocks a same-day batch that stacks and resets next local day"
          (lemmas/update-study-settings! learner {:request-retention 0.9
                                                  :maximum-interval 365
                                                  :timezone "UTC"
                                                  :daily-new-limit 1})
          (lemmas/review-study-card! learner "item-1" :easy :pl-to-en)
          (let [q-caught-up (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (nil? (:current-card q-caught-up)))
            (is (= 0 (get-in q-caught-up [:pacing :extra-new-allowance]))))

          (is (nil? (:cognitect.anomalies/category
                     (lemmas/request-extra-new-cards! learner {:batch-size 2}))))
          (let [q-extra (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (= "item-2" (get-in q-extra [:current-card :slug])))
            (is (= 2 (get-in q-extra [:pacing :extra-new-allowance])))
            (is (= 3 (get-in q-extra [:pacing :effective-daily-new-limit])))
            (is (= 2 (get-in q-extra [:pacing :new-remaining-today]))))

          (lemmas/review-study-card! learner "item-2" :good :pl-to-en)
          (lemmas/review-study-card! learner "item-3" :good :pl-to-en)
          (let [q-after-extra (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (nil? (:current-card q-after-extra)))
            (is (= 0 (get-in q-after-extra [:pacing :new-remaining-today]))))

          (let [q-tomorrow (:query/result (lemmas/study-queue learner {:now-ms (+ t0 day-ms)}))]
            (is (= 0 (get-in q-tomorrow [:pacing :extra-new-allowance])))
            (is (= 1 (get-in q-tomorrow [:pacing :effective-daily-new-limit])))))

        (testing "request-review-ahead unlocks cards due within 24h without looping rated cards"
          (let [q-before (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (= 2 (get-in q-before [:pacing :review-ahead-available])))
            (is (false? (get-in q-before [:pacing :review-ahead-active?]))))

          (is (nil? (:cognitect.anomalies/category
                     (lemmas/request-review-ahead! learner {:window-hours 24 :batch-size 10}))))
          (let [q-ahead-1 (:query/result (lemmas/study-queue learner {:now-ms t0}))]
            (is (= "item-2" (get-in q-ahead-1 [:current-card :slug])))
            (is (true? (get-in q-ahead-1 [:current-card :review-ahead?])))
            (is (true? (get-in q-ahead-1 [:pacing :review-ahead-active?]))))

          (lemmas/review-study-card! (assoc learner :lemma/now-ms (+ t0 1000)) "item-2" :again :pl-to-en)
          (let [q-ahead-2 (:query/result (lemmas/study-queue learner {:now-ms (+ t0 1000)}))]
            (is (= "item-3" (get-in q-ahead-2 [:current-card :slug])))
            (is (true? (get-in q-ahead-2 [:current-card :review-ahead?])))
            (is (= 9 (:review-ahead-remaining (lemmas/study-pacing ctx user-id)))))

          (lemmas/review-study-card! (assoc learner :lemma/now-ms (+ t0 2000)) "item-3" :easy :pl-to-en)
          (let [q-ahead-done (:query/result (lemmas/study-queue learner {:now-ms (+ t0 2000)}))]
            (is (nil? (:current-card q-ahead-done)))
            (is (= 8 (:review-ahead-remaining (lemmas/study-pacing ctx user-id))))))))))

(deftest rolling-pace-forecast-cold-start-paused-and-exclusions
  (with-context
    (fn [ctx]
      (let [day-ms (* 24 60 60 1000)
            t-day1 1764590400000
            t-day2 (+ t-day1 day-ms)
            t-day3 (+ t-day1 (* 2 day-ms))
            t-day4 (+ t-day1 (* 3 day-ms))
            user-id (random-uuid)
            learner (learner-ctx ctx user-id "forecast@example.org" t-day1)]
        (doseq [r [1 2 3 4 5 6 7 8 9 10 150 600]]
          (lemmas/publish-profile! ctx (sample-profile {:slug (str "r-" r)
                                                        :lemma (str "r-" r)
                                                        :rank r})))

        (testing "cold start falls back to configured daily new-card limit clearly labeled"
          (let [q (:query/result (lemmas/study-queue learner {:now-ms t-day1}))
                forecast (:forecast q)
                by-id (into {} (map (juxt :id identity)) (:milestones forecast))]
            (is (= :daily-limit (:pace-source forecast)))
            (is (true? (:cold-start? forecast)))
            (is (str/includes? (:pace-label forecast) "estimated from your daily limit"))
            (is (= 10 (:remaining-new-cards (:top-100 by-id))))
            (is (= 1 (:eta-days (:top-100 by-id))))
            (is (= 11 (:remaining-new-cards (:top-500 by-id))))
            (is (= 2 (:eta-days (:top-500 by-id))))
            (is (= 12 (:remaining-new-cards (:overall by-id))))
            (is (= {:new 12 :learning 0 :review 0 :known 0 :total 12} (:breakdown q)))))

        (testing "daily limit 0 during cold start displays clear paused state"
          (lemmas/update-study-settings! learner {:request-retention 0.9
                                                  :maximum-interval 365
                                                  :daily-new-limit 0})
          (let [q-paused (:query/result (lemmas/study-queue learner {:now-ms t-day1}))
                forecast (:forecast q-paused)
                top-100 (first (:milestones forecast))]
            (is (= :paused (:pace-source forecast)))
            (is (true? (:paused? forecast)))
            (is (= :paused (:status top-100)))
            (is (nil? (:eta-days top-100)))
            (is (nil? (:eta-date top-100)))))

        (testing "marking Known Lemmas and retiring profiles excludes them from forecast counts"
          (lemmas/update-study-settings! learner {:request-retention 0.9
                                                  :maximum-interval 365
                                                  :daily-new-limit 10})
          (lemmas/set-known-lemma! learner "r-10" true)
          (lemmas/retire-profile! ctx "r-600")
          (let [q (:query/result (lemmas/study-queue learner {:now-ms t-day1}))
                by-id (into {} (map (juxt :id identity)) (get-in q [:forecast :milestones]))]
            (is (= {:new 10 :learning 0 :review 0 :known 1 :total 11} (:breakdown q)))
            (is (= 9 (:remaining-new-cards (:top-100 by-id))))
            (is (= 10 (:remaining-new-cards (:overall by-id))))))

        (testing "after 3 distinct active days in the rolling window, forecast switches to rolling actual pace"
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day1) "r-1" :easy :pl-to-en)
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day1) "r-2" :easy :pl-to-en)
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day2) "r-3" :easy :pl-to-en)
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day2) "r-4" :easy :pl-to-en)
          (let [q-day2 (:query/result (lemmas/study-queue learner {:now-ms t-day2}))]
            (is (= :daily-limit (get-in q-day2 [:forecast :pace-source]))))

          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day3) "r-5" :easy :pl-to-en)
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day3) "r-6" :easy :pl-to-en)
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day4) "r-7" :good :pl-to-en)
          (lemmas/review-study-card! (assoc learner :lemma/now-ms t-day4) "r-8" :good :pl-to-en)
          (let [q-day4 (:query/result (lemmas/study-queue learner {:now-ms t-day4}))
                forecast (:forecast q-day4)
                by-id (into {} (map (juxt :id identity)) (:milestones forecast))]
            (is (= :rolling (:pace-source forecast)))
            (is (false? (:cold-start? forecast)))
            (is (= 4 (:active-days-in-window forecast)))
            (is (= 8 (:new-cards-in-window forecast)))
            (is (= 2.0 (:effective-pace forecast)))
            (is (= 1 (:remaining-new-cards (:top-100 by-id))))
            (is (= 1 (:eta-days (:top-100 by-id))))
            (is (= 2 (:remaining-new-cards (:overall by-id))))
            (is (= 1 (:eta-days (:overall by-id))))
            (is (= {:new 2 :learning 2 :review 6 :known 1 :total 11} (:breakdown q-day4)))))))))

(deftest bidirectional-reference-status-rollup-known-toggle-and-profile-notes
  (with-context
    (fn [ctx]
      (let [t0 1765972800000
            user-id (random-uuid)
            other-id (random-uuid)
            learner (learner-ctx ctx user-id "ref@example.org" t0)
            other (learner-ctx ctx other-id "other@example.org" t0)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "byc" :lemma "być" :rank 1}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "miec" :lemma "mieć" :rank 2}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "dom" :lemma "dom" :rank 3}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "kot" :lemma "kot" :rank 4}))

        (testing "signed-out Reference queries and views contain zero signed-in status or study clutter"
          (let [b-out (lemmas/browse ctx {})
                p-out (lemmas/profile ctx "byc")
                cat-html (pr-str (:datastar/hiccup (run-query ctx :lemma/catalogue-page {})))
                prof-html (pr-str (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "byc"})))]
            (is (every? #(nil? (:study-status %)) (:entries b-out)))
            (is (nil? (:learner-study p-out)))
            (is (not (str/includes? cat-html "data-lemma-study-status")))
            (is (not (str/includes? cat-html "data-toggle-known-lemma")))
            (is (not (str/includes? prof-html "div#profile-study-bar")))
            (is (not (str/includes? prof-html "section#profile-personal-note-section")))))

        (testing "signed-in Reference uses conservative Both-mode rollup and exposes per-direction detail on Lemma Profile"
          (lemmas/update-study-settings! learner {:request-retention 0.9
                                                  :maximum-interval 365
                                                  :recall-direction :both})
          (lemmas/review-study-card! learner "byc" :easy :pl-to-en)
          (lemmas/review-study-card! learner "byc" :easy :en-to-pl)
          (lemmas/review-study-card! learner "miec" :easy :pl-to-en)
          (lemmas/set-known-lemma! learner "dom" true)
          (lemmas/set-personal-note! learner "miec" "Note from study/profile")

          (let [by-slug (into {} (map (juxt :slug identity)) (:entries (lemmas/browse learner {})))
                search-by-slug (into {} (map (juxt :slug identity)) (:entries (lemmas/search learner {:q "miec"})))
                other-by-slug (into {} (map (juxt :slug identity)) (:entries (lemmas/browse other {})))]
            (is (= :review (get-in by-slug ["byc" :study-status])))
            (is (= :learning (get-in by-slug ["miec" :study-status])))
            (is (= :known (get-in by-slug ["dom" :study-status])))
            (is (true? (get-in by-slug ["dom" :known?])))
            (is (= :new (get-in by-slug ["kot" :study-status])))
            (is (= :learning (get-in search-by-slug ["miec" :study-status])))
            (is (= :new (get-in other-by-slug ["byc" :study-status]))))

          (let [p-miec (lemmas/profile learner "miec")
                study-info (:learner-study p-miec)
                dir-map (into {} (map (juxt :direction :status)) (:directions study-info))
                prof-html (pr-str (:datastar/hiccup (run-query learner :lemma/profile-page {:slug "miec"})))]
            (is (= :learning (:study-status study-info)))
            (is (= {:pl-to-en :review :en-to-pl :new} dir-map))
            (is (= "Note from study/profile" (:personal-note study-info)))
            (is (str/includes? prof-html "profile-direction-details"))
            (is (str/includes? prof-html "profile-known-toggle-btn"))
            (is (str/includes? prof-html "Note from study/profile"))
            (is (str/includes? prof-html "profile-personal-note-visibility-notice"))))))))

(deftest signed-out-study-preview-and-conservative-migration
  (with-context
    (fn [ctx]
      (let [t0 1765972800000
            t1 (+ t0 15000)
            t2 (+ t0 30000)
            brand-new-id (random-uuid)
            returning-id (random-uuid)
            brand-new (learner-ctx ctx brand-new-id "newlearner@example.org" t2)
            returning (learner-ctx ctx returning-id "returning@example.org" t0)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "byc" :lemma "być" :rank 1}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "w" :lemma "w" :rank 2}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "nie" :lemma "nie" :rank 3}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "miec" :lemma "mieć" :rank 4}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "dom" :lemma "dom" :rank 5}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "kot" :lemma "kot" :rank 6}))

        (testing "signed-out /study query replays preview reviews, Known Lemmas, and recall directions via FSRS-6"
          (let [initial (:query/result (run-query ctx :lemma/study-page {:now-ms t0}))]
            (is (true? (:preview? initial)))
            (is (= "byc" (get-in initial [:current-card :slug])))
            (is (= :pl-to-en (:recall-direction initial)))
            (is (= "1m" (get-in initial [:preview-intervals :again :label])))
            (is (= "8d" (get-in initial [:preview-intervals :easy :label]))))

          (let [after-review (:query/result
                              (run-query ctx :lemma/study-page
                                         {:now-ms t2
                                          :preview-reviews [{:slug "byc" :direction :pl-to-en :rating :easy :reviewed-at-ms t0}
                                                            {:slug "ghost" :direction :pl-to-en :rating :good :reviewed-at-ms t1}]
                                          :preview-known-slugs ["w" "ghost"]
                                          :preview-recall-direction :pl-to-en
                                          :preview-synced true}))]
            (is (= "nie" (get-in after-review [:current-card :slug])))
            (is (= 1 (get-in after-review [:counts :known])))
            (is (= ["w"] (mapv :slug (:known-lemmas after-review))))
            (is (= 1 (:preview-review-count after-review))))

          (let [en-mode (:query/result
                         (run-query ctx :lemma/study-page
                                    {:now-ms t2
                                     :preview-recall-direction :en-to-pl
                                     :preview-synced true}))]
            (is (= :en-to-pl (:recall-direction en-mode)))
            (is (= :en-to-pl (get-in en-mode [:current-card :direction])))
            (is (some? (get-in en-mode [:current-card :production-prompt]))))

          (let [both-mode (:query/result
                           (run-query ctx :lemma/study-page
                                      {:now-ms t2
                                       :preview-reviews [{:slug "byc" :direction :pl-to-en :rating :easy :reviewed-at-ms t0}]
                                       :preview-recall-direction :both
                                       :preview-synced true}))]
            (is (= :both (:recall-direction both-mode)))
            (is (= 1 (get-in both-mode [:counts :buried])))
            (is (= "w" (get-in both-mode [:current-card :slug])))))

        (testing "brand-new Account imports preview reviews, Known Lemmas, and chosen recall direction automatically"
          (let [res (lemmas/migrate-study-preview!
                     brand-new
                     {:reviews [{:slug "byc" :direction :pl-to-en :rating :good :reviewed-at-ms t0}
                                {:slug "w" :direction :pl-to-en :rating :easy :reviewed-at-ms t1}
                                {:slug "missing-slug" :direction :pl-to-en :rating :easy :reviewed-at-ms t1}]
                      :known-slugs ["nie" "missing-slug"]
                      :recall-direction :en-to-pl
                      :recall-direction-chosen true
                      :timezone "Europe/Warsaw"})
                summary (:command/result res)]
            (is (nil? (:cognitect.anomalies/category res)))
            (is (= 2 (:imported-reviews summary)))
            (is (= 1 (:imported-known-lemmas summary)))
            (is (= 0 (:preserved-lemmas summary)))
            (is (= :imported (:recall-direction-status summary)))
            (is (= :en-to-pl (:recall-direction summary)))
            (is (str/includes? (:summary summary) "2 preview reviews"))
            (is (str/includes? (:summary summary) "1 known lemma"))
            (is (str/includes? (:summary summary) "EN → PL"))
            (is (true? (get-in res [:datastar/signals :migrationDone])))
            (is (= (:summary summary) (get-in res [:datastar/signals :migrationSummary])))

            (let [byc-sched (lemmas/study-schedule brand-new brand-new-id "byc" :pl-to-en)
                  w-sched (lemmas/study-schedule brand-new brand-new-id "w" :pl-to-en)
                  settings (lemmas/learner-study-settings brand-new brand-new-id)]
              (is (= :learning (:state byc-sched)))
              (is (= 1 (:reps byc-sched)))
              (is (= :review (:state w-sched)))
              (is (= 1 (:reps w-sched)))
              (is (true? (lemmas/known-lemma? brand-new brand-new-id "nie")))
              (is (= :en-to-pl (:recall-direction settings)))
              (is (= "Europe/Warsaw" (:timezone settings))))))

        (testing "returning Account conservatively merges only New Lemmas and never overwrites existing schedules, Known Lemmas, or saved StudySettings"
          (lemmas/update-study-settings! returning {:request-retention 0.85
                                                    :maximum-interval 180
                                                    :recall-direction :both
                                                    :daily-new-limit 12})
          (lemmas/review-study-card! returning "byc" :easy :pl-to-en)
          (lemmas/review-study-card! returning "w" :good :en-to-pl)
          (lemmas/set-known-lemma! returning "miec" true)

          (let [byc-before (lemmas/study-schedule returning returning-id "byc" :pl-to-en)
                w-en-before (lemmas/study-schedule returning returning-id "w" :en-to-pl)
                settings-before (lemmas/learner-study-settings returning returning-id)
                res (lemmas/migrate-study-preview!
                     (assoc returning :lemma/now-ms t2)
                     {:reviews [{:slug "byc" :direction :pl-to-en :rating :again :reviewed-at-ms t1}
                                {:slug "w" :direction :pl-to-en :rating :easy :reviewed-at-ms t1}
                                {:slug "miec" :direction :pl-to-en :rating :good :reviewed-at-ms t1}
                                {:slug "dom" :direction :pl-to-en :rating :easy :reviewed-at-ms t1}]
                      :known-slugs ["byc" "kot"]
                      :recall-direction :en-to-pl
                      :recall-direction-chosen true
                      :timezone "America/New_York"})
                summary (:command/result res)]
            (is (nil? (:cognitect.anomalies/category res)))
            (is (= 1 (:imported-reviews summary)))
            (is (= 1 (:imported-known-lemmas summary)))
            (is (= 3 (:preserved-lemmas summary)))
            (is (= #{"byc" "w" "miec"} (set (:preserved-slugs summary))))
            (is (= :preserved (:recall-direction-status summary)))
            (is (= :both (:recall-direction summary)))
            (is (str/includes? (:summary summary) "1 preview review"))
            (is (str/includes? (:summary summary) "1 known lemma"))
            (is (str/includes? (:summary summary) "preserved existing account progress for 3 lemmas"))
            (is (str/includes? (:summary summary) "kept your saved recall direction"))

            (is (= byc-before (lemmas/study-schedule returning returning-id "byc" :pl-to-en)))
            (is (false? (lemmas/known-lemma? returning returning-id "byc")))
            (is (= w-en-before (lemmas/study-schedule returning returning-id "w" :en-to-pl)))
            (is (nil? (lemmas/study-schedule returning returning-id "w" :pl-to-en)))
            (is (true? (lemmas/known-lemma? returning returning-id "miec")))
            (is (nil? (lemmas/study-schedule returning returning-id "miec" :pl-to-en)))
            (is (= :review (:state (lemmas/study-schedule returning returning-id "dom" :pl-to-en))))
            (is (true? (lemmas/known-lemma? returning returning-id "kot")))
            (is (= settings-before (lemmas/learner-study-settings returning returning-id))))

          (testing "migrating when every previewed Lemma already has Account progress emits zero events and reports preservation"
            (let [res (lemmas/migrate-study-preview!
                       (assoc returning :lemma/now-ms (+ t2 5000))
                       {:reviews [{:slug "byc" :direction :pl-to-en :rating :again :reviewed-at-ms t2}
                                  {:slug "dom" :direction :pl-to-en :rating :again :reviewed-at-ms t2}]
                        :known-slugs ["miec"]
                        :recall-direction :both
                        :recall-direction-chosen true})
                  summary (:command/result res)]
              (is (nil? (:cognitect.anomalies/category res)))
              (is (= 0 (:imported-reviews summary)))
              (is (= 0 (:imported-known-lemmas summary)))
              (is (= 3 (:preserved-lemmas summary)))
              (is (str/includes? (:summary summary) "Preserved existing account progress for 3 lemmas"))
              (is (true? (get-in res [:datastar/signals :migrationDone]))))))))))

;; --- Infinite Scroll Catalogue Windowing & Legacy URL Handling ---

(deftest infinite-scroll-catalogue-window-and-signed-in-enrichment
  (with-context
    (fn [ctx]
      (let [subset (vec (take 130 (edn/read-string (slurp (io/resource "lemma-service/top_1000_catalogue.edn")))))
            user-id (random-uuid)
            signed-in-ctx (assoc ctx :auth-claims {:user-id user-id :email "scroll@example.org"})]
        (is (= 130 (:published (lemmas/import-catalogue! ctx subset))))

        (testing "initial browse window loads default batch of 50 with sentinel and without pagination controls"
          (let [res (run-query ctx :lemma/catalogue-page {})
                data (:query/result res)
                html (pr-str (:datastar/hiccup res))]
            (is (= 130 (:total data)))
            (is (= 50 (:loaded data)))
            (is (= 50 (:batch-size data)))
            (is (true? (:has-more data)))
            (is (= 100 (:next-loaded data)))
            (is (= 50 (count (:entries data))))
            (is (= 1 (-> data :entries first :rank)))
            (is (= 50 (-> data :entries last :rank)))
            (is (str/includes? html "reference-scroll.js"))
            (is (str/includes? html ":div#lemma-infinite-sentinel"))
            (is (str/includes? html ":div#lemma-infinite-loading"))
            (is (str/includes? html ":button#lemma-infinite-retry-btn"))
            (is (not (str/includes? html ":p#lemma-infinite-end")))
            (is (not (str/includes? html "lemma-pagination")))
            (is (not (str/includes? html "Page 1 of")))))

        (testing "subsequent windows advance smoothly to the explicit end-of-list state"
          (let [b2 (:query/result (run-query ctx :lemma/catalogue-page {:loaded 100}))
                b3-res (run-query ctx :lemma/catalogue-page {:loaded 130})
                b3 (:query/result b3-res)
                b3-html (pr-str (:datastar/hiccup b3-res))
                clamped (:query/result (run-query ctx :lemma/catalogue-page {:loaded 500}))]
            (is (= 100 (:loaded b2)))
            (is (true? (:has-more b2)))
            (is (= 130 (:next-loaded b2)))
            (is (= 130 (:loaded b3)))
            (is (false? (:has-more b3)))
            (is (nil? (:next-loaded b3)))
            (is (str/includes? b3-html ":p#lemma-infinite-end"))
            (is (str/includes? b3-html "all 130 ranked Polish lemmas shown."))
            (is (not (str/includes? b3-html ":div#lemma-infinite-sentinel")))
            (is (= 130 (:loaded clamped)))
            (is (false? (:has-more clamped)))))

        (testing "multi-match search streams across batches with query preserved in return-to links"
          (let [s1-res (run-query ctx :lemma/catalogue-page {:q "to"})
                s1 (:query/result s1-res)
                s1-html (pr-str (:datastar/hiccup s1-res))
                total-matches (:total s1)
                s2-res (run-query ctx :lemma/catalogue-page {:q "to" :loaded total-matches})
                s2 (:query/result s2-res)
                s2-html (pr-str (:datastar/hiccup s2-res))]
            (is (> total-matches 50))
            (is (= 50 (:loaded s1)))
            (is (true? (:has-more s1)))
            (is (str/includes? s1-html "return-to=%2Freference%3Fq%3Dto"))
            (is (not (str/includes? s1-html "page=")))
            (is (= total-matches (:loaded s2)))
            (is (false? (:has-more s2)))
            (is (str/includes? s2-html "lemma-infinite-end"))
            (is (str/includes? s2-html (str "all " total-matches " matching lemmas shown.")))))

        (testing "legacy pagination :page query parameter is gracefully ignored without failing schema validation"
          (let [legacy-browse (:query/result (run-query ctx :lemma/catalogue-page {:page 3}))
                legacy-search (:query/result (run-query ctx :lemma/catalogue-page {:q "być" :page "invalid"}))]
            (is (= 50 (:loaded legacy-browse)))
            (is (= 1 (-> legacy-browse :entries first :rank)))
            (is (= "być" (:query legacy-search)))
            (is (= "być" (-> legacy-search :entries first :lemma)))))

        (testing "unmatched search renders empty state without infinite scroll footer"
          (let [empty-res (run-query ctx :lemma/catalogue-page {:q "xyzzypl"})
                html (pr-str (:datastar/hiccup empty-res))]
            (is (= 0 (get-in empty-res [:query/result :total])))
            (is (str/includes? html ":section#lemma-empty"))
            (is (not (str/includes? html ":div#lemma-infinite-footer")))))

        (testing "signed-in study status enrichment covers rows across all loaded batches"
          (let [batch2-slug (:slug (nth subset 51))]
            (is (nil? (:cognitect.anomalies/category (lemmas/set-known-lemma! signed-in-ctx batch2-slug true))))
            (let [res (run-query signed-in-ctx :lemma/catalogue-page {:loaded 100})
                  entries (get-in res [:query/result :entries])
                  by-slug (into {} (map (juxt :slug identity)) entries)]
              (is (= 100 (count entries)))
              (is (= :known (get-in by-slug [batch2-slug :study-status])))
              (is (true? (get-in by-slug [batch2-slug :known?])))
              (is (= :new (get-in by-slug [(:slug (first subset)) :study-status]))))))))))

(deftest scrollable-study-stream-markup-and-chrome
  (with-context
    (fn [ctx]
      (let [user-id (random-uuid)
            signed-in-ctx (learner-ctx ctx user-id "stream@example.org" 1765972800000)]
        (lemmas/publish-profile! ctx (sample-profile {:slug "byc" :lemma "być" :rank 1}))
        (lemmas/publish-profile! ctx (sample-profile {:slug "miec" :lemma "mieć" :rank 2}))
        (lemmas/set-personal-note! signed-in-ctx "byc" "Initial stream note")

        (testing "signed-in Study page renders sticky chrome, above-stream forecast, Study Stream containers, bridges, and jump popover"
          (let [res (run-query signed-in-ctx :lemma/study-page {:now-ms 1765972800000})
                html (pr-str (:datastar/hiccup res))
                forecast-idx (str/index-of html ":section#study-progress-forecast")
                stream-idx (str/index-of html ":section#study-stream")]
            (is (some? forecast-idx))
            (is (some? stream-idx))
            (is (< forecast-idx stream-idx))
            (is (str/includes? html "study-stream.js"))
            (is (str/includes? html ":div#study-sticky-chrome"))
            (is (str/includes? html ":ol#study-stream-history"))
            (is (str/includes? html ":data-ignore-morph \"true\""))
            (is (str/includes? html ":div#study-stream-active"))
            (is (str/includes? html ":div#study-stream-announcer"))
            (is (str/includes? html ":div#study-jump-popover"))
            (is (str/includes? html ":button#study-jump-current-btn"))
            (is (not (str/includes? html "study-history-glance-dispatch-btn")))
            (is (not (str/includes? html "lemma-glance-dialog")))
            (is (str/includes? html ":button#study-history-note-dispatch-btn"))
            (is (str/includes? html ":data-completion-action \"again\""))
            (is (str/includes? html ":data-completion-action \"good\""))
            (is (str/includes? html ":data-completion-action \"known\""))
            (is (str/includes? html ":data-study-note-box \"true\""))
            (is (str/includes? html ":data-note-value \"Initial stream note\""))
            (is (str/includes? html "prefers-reduced-motion: reduce"))))

        (testing "signed-out Study Preview renders matching Study Stream chrome with sticky notice and without signed-in note dispatch bridge"
          (let [res (run-query ctx :lemma/study-page {:now-ms 1765972800000})
                html (pr-str (:datastar/hiccup res))
                sticky-idx (str/index-of html ":div#study-sticky-chrome")
                notice-idx (str/index-of html ":aside#study-preview-notice")
                forecast-idx (str/index-of html ":section#study-progress-forecast")
                stream-idx (str/index-of html ":section#study-stream")]
            (is (some? sticky-idx))
            (is (some? notice-idx))
            (is (< sticky-idx notice-idx forecast-idx stream-idx))
            (is (str/includes? html "study-stream.js"))
            (is (str/includes? html ":ol#study-stream-history"))
            (is (str/includes? html ":div#study-jump-popover"))
            (is (not (str/includes? html "study-history-glance-dispatch-btn")))
            (is (not (str/includes? html "lemma-glance-dialog")))
            (is (not (str/includes? html ":button#study-history-note-dispatch-btn")))))))))

;; --- Polish Inflection Guide & Linked Lemma Classifications ---

(deftest polish-inflection-guide-and-classifications
  (with-context
    (fn [ctx]
      (testing "public :lemma/inflection-guide query resolves five tabs, deep links, and graceful degradation"
        (let [default-res (:query/result (lemmas/inflection-guide ctx {}))
              verbs-res (:query/result (lemmas/inflection-guide ctx {:tab "verbs"}))
              class-only-res (:query/result (lemmas/inflection-guide ctx {:class "verb-conj-1"}))
              unknown-class-res (:query/result (lemmas/inflection-guide ctx {:tab "nouns" :class "no-such-class"}))
              unknown-both-res (:query/result (lemmas/inflection-guide ctx {:tab "bogus" :class "broken"}))]
          (is (= [:nouns :adjectives :pronouns :numerals :verbs]
                 (mapv :id (:tabs default-res))))
          (is (= :nouns (:active-tab default-res)))
          (is (nil? (:highlight-class default-res)))
          (is (nil? (:notice default-res)))
          (is (= :verbs (:active-tab verbs-res)))
          (is (= 4 (:active-tab-index verbs-res)))
          (is (= :verbs (:active-tab class-only-res)))
          (is (= :verb-conj-1 (:highlight-class class-only-res)))
          (is (= "Verb Conj. I (-ę / -esz)" (get-in class-only-res [:highlight-meta :label])))
          (is (= :nouns (:active-tab unknown-class-res)))
          (is (nil? (:highlight-class unknown-class-res)))
          (is (str/includes? (:notice unknown-class-res) "no-such-class"))
          (is (= :nouns (:active-tab unknown-both-res)))
          (is (nil? (:highlight-class unknown-both-res)))
          (is (str/includes? (:notice unknown-both-res) "bogus"))))

      (testing "standalone /inflections page renders all five tabs, shareable deep links, and graceful notice"
        (let [page-res (run-query ctx :lemma/inflection-guide-page {:tab "verbs" :class "verb-conj-3-em"})
              page-hiccup (:datastar/hiccup page-res)
              html (pr-str page-hiccup)
              style-css (->> (tree-seq coll? seq page-hiccup)
                             (filter #(and (vector? %) (not (map-entry? %)) (= :style (first %))))
                             (mapcat #(filter string? (rest %)))
                             (apply str))
              adj-res (run-query ctx :lemma/inflection-guide-page {:tab "adjectives" :class "adj-velar"})
              adj-html (pr-str (:datastar/hiccup adj-res))
              bad-res (run-query ctx :lemma/inflection-guide-page {:tab "unknown" :class "broken-target"})
              bad-html (pr-str (:datastar/hiccup bad-res))]
          (is (str/includes? html "Polish Inflection Guide"))
          (is (str/includes? html "inflection-guide.js"))
          (is (str/includes? html ":sb-tabs.inflection-tabs"))
          (is (str/includes? html ":data-inflection-highlight-class \"verb-conj-3-em\""))
          (is (str/includes? html ":data-inflection-highlighted \"true\""))
          (is (str/includes? adj-html ":data-adj-stem-highlighted \"true\""))
          (is (str/includes? style-css ".inflect-card[data-inflection-highlighted=true]"))
          (is (str/includes? style-css ".inflect-stem-chip[data-adj-stem-highlighted=true]"))
          (is (not (re-find #"['\"&<>]" style-css))
              "Inline <style> CSS must avoid HTML-escapable characters so Hiccup never emits &apos; inside rawtext CSS")
          (is (str/includes? html "verb-irregular-byc"))
          (is (str/includes? html "verb-irregular-isc"))
          (is (str/includes? html "noun-neut-um"))
          (is (str/includes? html "adj-velar"))
          (is (str/includes? html "pron-reflexive"))
          (is (str/includes? html "num-piec-plus"))
          (is (str/includes? bad-html ":aside#inflection-guide-notice.inflect-notice"))
          (is (str/includes? bad-html "broken-target"))))

      (testing "operator publish and catalogue validation reject broken Inflection Class targets and invalid invariable POS"
        (let [bad-target (sample-profile {:slug "bad-target"
                                          :lemma "badtarget"
                                          :grammar {:noun-gender :masculine-inanimate
                                                    :inflection-classes [{:class :does-not-exist}]}})
              bad-invariable (sample-profile {:slug "bad-inv"
                                              :lemma "badinv"
                                              :senses [{:pos :preposition
                                                        :gloss "through"
                                                        :when-to-use "Preposition example."
                                                        :patterns [{:polish "Idziemy **przez** las." :english "We are walking through the forest."}]}]
                                              :grammar {:inflection-classes [{:class :invariable}]}})
              bad-dup-pos (sample-profile {:slug "bad-dup"
                                           :lemma "baddup"
                                           :grammar {:noun-gender :masculine-inanimate
                                                     :inflection-classes [{:pos :noun :class :noun-masc-inanimate}
                                                                          {:pos :noun :class :noun-neut-o-e}]}})
              bad-pp-noun (sample-profile {:slug "bad-pp"
                                           :lemma "badpp"
                                           :grammar {:noun-gender :masculine-inanimate
                                                     :principal-parts {:non-past-1sg "x" :non-past-2sg "y"}}})]
          (is (some? (:cognitect.anomalies/category (lemmas/publish-profile! ctx bad-target))))
          (is (not (:valid? (lemmas/validate-catalogue-entries [bad-target]))))
          (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (lemmas/publish-profile! ctx bad-invariable))))
          (is (not (:valid? (lemmas/validate-catalogue-entries [bad-invariable]))))
          (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (lemmas/publish-profile! ctx bad-dup-pos))))
          (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (lemmas/publish-profile! ctx bad-pp-noun))))))

      (testing "unclassified Lemma Profiles omit inflection display cleanly without error, while updates flow immediately into Reference and Study"
        (let [unclassified (sample-profile {:slug "dom" :lemma "dom" :rank 1
                                            :grammar {:noun-gender :masculine-inanimate}})
              user-id (random-uuid)
              signed-in-ctx (learner-ctx ctx user-id "inflect@example.org" 1765972800000)]
          (is (nil? (:cognitect.anomalies/category (lemmas/publish-profile! ctx unclassified))))
          (let [browse-entry (first (:entries (lemmas/browse ctx {:page 1 :limit 10})))
                prof-html (pr-str (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "dom"})))
                study-html (pr-str (:datastar/hiccup (run-query signed-in-ctx :lemma/study-page {:now-ms 1765972800000})))]
            (is (nil? (:inflection-classes browse-entry)))
            (is (not (str/includes? prof-html ":data-lemma-morphology \"true\"")))
            (is (not (str/includes? study-html ":data-lemma-morphology \"true\""))))

          (is (nil? (:cognitect.anomalies/category
                     (lemmas/publish-profile!
                      ctx
                      (assoc unclassified
                             :grammar {:noun-gender :masculine-inanimate
                                       :inflection-classes [{:class :noun-masc-inanimate}]
                                       :inflection-note "Regular masc inanimate with locative sg w domu."})))))
          (let [browse-entry (first (:entries (lemmas/browse ctx {:page 1 :limit 10})))
                prof-hiccup (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "dom"}))
                prof-html (pr-str prof-hiccup)
                note-node (->> (tree-seq coll? seq prof-hiccup)
                               (filter #(and (vector? %)
                                             (map? (second %))
                                             (= "true" (:data-inflection-note (second %)))))
                               first)
                note-text (letfn [(extract [node]
                                    (cond
                                      (string? node) node
                                      (vector? node) (apply str (map extract (if (map? (second node))
                                                                               (drop 2 node)
                                                                               (rest node))))
                                      (sequential? node) (apply str (map extract node))
                                      :else ""))]
                            (extract note-node))
                study-pl-html (pr-str (:datastar/hiccup (run-query signed-in-ctx :lemma/study-page {:now-ms 1765972800000})))
                preview-pl-html (pr-str (:datastar/hiccup (run-query ctx :lemma/study-page {:now-ms 1765972800000})))
                prod-prompt (lemmas/production-prompt (lemmas/profile ctx "dom"))]
            (is (= [:noun-masc-inanimate] (mapv :class (:inflection-classes browse-entry))))
            (is (= "/inflections?tab=nouns&class=noun-masc-inanimate"
                   (:href (first (:inflection-classes browse-entry)))))
            (is (str/includes? prof-html "noun-masc-inanimate"))
            (is (= "Regular masc inanimate with locative sg w domu." note-text))
            (is (str/includes? (pr-str note-node) ":data-glossary-term \"masculine-inanimate\""))
            (is (str/includes? (pr-str note-node) ":data-glossary-term \"locative\""))
            (is (str/includes? study-pl-html ":data-morphology-role \"study-front\""))
            (is (str/includes? study-pl-html "noun-masc-inanimate"))
            (is (str/includes? preview-pl-html ":data-morphology-role \"study-front\""))
            (is (str/includes? preview-pl-html "noun-masc-inanimate"))
            (is (nil? (:inflection-classes prod-prompt)))
            (is (nil? (:principal-parts prod-prompt)))
            (is (nil? (:inflection-note prod-prompt))))

          (lemmas/update-study-settings! signed-in-ctx {:request-retention 0.9
                                                        :maximum-interval 36500
                                                        :recall-direction :en-to-pl})
          (let [study-en-html (pr-str (:datastar/hiccup (run-query signed-in-ctx :lemma/study-page {:now-ms 1765972800000})))]
            (is (not (str/includes? study-en-html ":data-morphology-role \"study-front\"")))
            (is (str/includes? study-en-html ":data-morphology-role \"study-back\""))))))))

;; --- Study Card Focus Prompts & Collapsible Card-Back Details ---

(defn- hiccup-text
  "Flatten all string leaves inside a Hiccup node in document order."
  [node]
  (cond
    (string? node) node
    (vector? node) (let [children (if (map? (second node)) (subvec node 2) (subvec node 1))]
                     (apply str (map hiccup-text children)))
    (sequential? node) (apply str (map hiccup-text node))
    :else ""))

(deftest study-card-focus-prompts-and-collapsible-card-back-details
  (testing "adaptive top-of-card recall focus prompt selects exact wording by direction and Core Sense count"
    (is (= "What is the meaning of this lemma?"
           (lemmas/study-card-focus-prompt :pl-to-en 1)))
    (is (= "What are the meanings of this lemma? Focus first on primary meaning (numbered 1)."
           (lemmas/study-card-focus-prompt :pl-to-en 2)))
    (is (= "What are the meanings of this lemma? Focus first on primary meaning (numbered 1)."
           (lemmas/study-card-focus-prompt :pl-to-en 4)))
    (is (= "What lemma has this meaning?"
           (lemmas/study-card-focus-prompt :en-to-pl 1)))
    (is (= "What lemma has these meanings?"
           (lemmas/study-card-focus-prompt :en-to-pl 2))))

  (with-context
    (fn [ctx]
      (let [t0 1766000000000
            multi-with-extra
            (sample-profile
             {:slug "miec"
              :lemma "mieć"
              :rank 1
              :summary "To have, own, or be supposed to do something."
              :senses [{:pos :verb
                        :gloss "to have; to own"
                        :when-to-use "Everyday possession or state."
                        :patterns [{:polish "**Mam** czas." :english "I have time."}]}
                       {:pos :verb
                        :gloss "to be supposed to"
                        :when-to-use "Obligation or plan before an infinitive."
                        :patterns [{:polish "**Mam** iść." :english "I am supposed to go."}]}]
              :grammar {:verb-aspect :imperfective
                        :government "Takes accusative for the object."
                        :inflection-classes [{:class :verb-conj-3-am}]
                        :principal-parts {:non-past-1sg "mam" :non-past-2sg "masz"}
                        :inflection-note "Regular -am/-asz conjugation."}
              :pitfall "Do not confuse mieć with być in age expressions."
              :surface-forms [{:form "mam" :frequency 100 :label "1st sg present"}]
              :connections [{:kind :confusable-contrast
                             :display "być"
                             :target-lemma "być"
                             :in-catalogue true
                             :target-slug "byc"
                             :note "State of being vs. possession."}]})
            single-no-extra
            (sample-profile
             {:slug "kino"
              :lemma "kino"
              :rank 2
              :summary "Cinema or movie theater."
              :senses [{:pos :noun
                        :gloss "cinema; movie theater"
                        :when-to-use "Going out to watch a film."
                        :patterns [{:polish "Idę do **kina**." :english "I am going to the cinema."}]}]
              :grammar {:inflection-classes [{:class :noun-neut-o-e}]
                        :inflection-note "Regular neuter -o noun."}
              :pitfall nil
              :surface-forms [{:form "kina" :frequency 50 :label "genitive sg"}]
              :connections []})
            target-byc
            (sample-profile
             {:slug "byc"
              :lemma "być"
              :rank 3
              :summary "To be."
              :senses [{:pos :verb
                        :gloss "to be"
                        :when-to-use "Core copula."
                        :patterns [{:polish "**Jestem** tu." :english "I am here."}]}]
              :grammar {:verb-aspect :imperfective}
              :surface-forms [{:form "jest" :frequency 200 :label "3rd sg present"}]
              :connections []})
            user-id (random-uuid)
            signed-in (learner-ctx ctx user-id "focus-cards@example.org" t0)
            returning-id (random-uuid)
            returning (learner-ctx ctx returning-id "returning-focus@example.org" t0)
            brand-new-id (random-uuid)
            brand-new (learner-ctx ctx brand-new-id "brand-new-focus@example.org" t0)
            find-by-id (fn [hiccup target-id]
                         (let [id-re (re-pattern (str "#" (java.util.regex.Pattern/quote target-id) "(?:\\.|\\z)"))]
                           (first
                            (filter #(and (vector? %)
                                          (keyword? (first %))
                                          (or (re-find id-re (name (first %)))
                                              (and (map? (second %))
                                                   (= target-id (:id (second %))))))
                                    (tree-seq coll? seq hiccup)))))]
        (is (nil? (:cognitect.anomalies/category (lemmas/publish-profile! ctx multi-with-extra))))
        (is (nil? (:cognitect.anomalies/category (lemmas/publish-profile! ctx single-no-extra))))
        (is (nil? (:cognitect.anomalies/category (lemmas/publish-profile! ctx target-byc))))

        (testing "unauthenticated set-card-back-details-preference is rejected"
          (is (= :cognitect.anomalies/forbidden
                 (:cognitect.anomalies/category
                  (lemmas/set-card-back-details-preference! ctx true)))))

        (testing "multi-sense PL -> EN card renders plural focus prompt and defaults collapsible extra details closed while keeping core senses, note, and full profile link outside"
          (let [res (run-query signed-in :lemma/study-page {:now-ms t0})
                hiccup (:datastar/hiccup res)
                prompt-node (find-by-id hiccup "study-card-focus-prompt")
                back-node (find-by-id hiccup "study-card-back")
                details-node (find-by-id back-node "study-card-extra-details")
                details-str (pr-str details-node)
                settings-form-str (pr-str (find-by-id hiccup "fsrs-settings-form"))]
            (is (= "What are the meanings of this lemma? Focus first on primary meaning (numbered 1)."
                   (hiccup-text prompt-node)))
            (is (str/includes? (pr-str prompt-node) ":data-glossary-term \"lemma\""))
            (is (some? details-node))
            (is (not (:open (second details-node))))
            (is (= "Show more about this lemma" (:summary (second details-node))))
            (is (str/includes? details-str "study-card-grammar"))
            (is (str/includes? details-str "study-card-pitfall"))
            (is (str/includes? details-str "study-card-connections"))
            (is (not (str/includes? details-str "study-personal-note-section")))
            (is (not (str/includes? details-str "study-open-profile-link")))
            (is (some? (find-by-id back-node "study-personal-note-section")))
            (is (some? (find-by-id back-node "study-open-profile-link")))
            (is (not (str/includes? settings-form-str "expand-card-back-details"))
                "Study Settings dialog must not add a duplicate toggle for card-back details")))

        (testing "inline card-back preference persists on Account, survives UpdateStudySettings, and renders EN -> PL revealed header outside collapsible details"
          (let [pref-res (lemmas/set-card-back-details-preference! signed-in true)]
            (is (nil? (:cognitect.anomalies/category pref-res)))
            (is (true? (:expand-card-back-details (lemmas/learner-study-settings signed-in user-id)))))

          (let [upd-res (lemmas/update-study-settings! signed-in {:request-retention 0.88
                                                                  :maximum-interval 200
                                                                  :recall-direction :en-to-pl
                                                                  :daily-new-limit 15})]
            (is (nil? (:cognitect.anomalies/category upd-res)))
            (is (true? (:expand-card-back-details (lemmas/learner-study-settings signed-in user-id)))
                "Saving Study Settings preserves the learner's sticky card-back extra-details preference"))

          (let [res (run-query signed-in :lemma/study-page {:now-ms t0})
                hiccup (:datastar/hiccup res)
                prompt-node (find-by-id hiccup "study-card-focus-prompt")
                back-node (find-by-id hiccup "study-card-back")
                answer-node (find-by-id back-node "study-card-answer")
                details-node (find-by-id back-node "study-card-extra-details")]
            (is (= "What lemma has these meanings?" (hiccup-text prompt-node)))
            (is (str/includes? (pr-str prompt-node) ":data-glossary-term \"lemma\""))
            (is (true? (:open (second details-node))))
            (is (= "Hide extra details" (:summary (second details-node))))
            (is (some? answer-node))
            (is (str/includes? (pr-str answer-node) "mieć"))
            (is (str/includes? (pr-str answer-node) "verb-conj-3-am"))
            (is (str/includes? (pr-str answer-node) "mam, masz"))
            (is (not (str/includes? (pr-str details-node) "study-card-answer"))))

          (is (nil? (:cognitect.anomalies/category
                     (lemmas/set-card-back-details-preference! signed-in false))))
          (let [settings-after (lemmas/learner-study-settings signed-in user-id)]
            (is (false? (:expand-card-back-details settings-after)))
            (is (= :en-to-pl (:recall-direction settings-after)))
            (is (= 15 (:daily-new-limit settings-after)))))

        (testing "single-sense Lemma without lower secondary details shows singular prompt and omits collapsible extra-details section cleanly"
          (is (nil? (:cognitect.anomalies/category (lemmas/set-known-lemma! signed-in "miec" true))))
          (let [en-hiccup (:datastar/hiccup (run-query signed-in :lemma/study-page {:now-ms t0}))
                en-prompt (find-by-id en-hiccup "study-card-focus-prompt")]
            (is (= "What lemma has this meaning?" (hiccup-text en-prompt)))
            (is (str/includes? (pr-str en-prompt) ":data-glossary-term \"lemma\""))
            (is (nil? (find-by-id en-hiccup "study-card-extra-details-section")))
            (is (nil? (find-by-id en-hiccup "study-card-extra-details")))
            (is (some? (find-by-id en-hiccup "study-personal-note-section")))
            (is (some? (find-by-id en-hiccup "study-open-profile-link"))))

          (lemmas/update-study-settings! signed-in {:request-retention 0.88
                                                    :maximum-interval 200
                                                    :recall-direction :pl-to-en
                                                    :daily-new-limit 15})
          (let [pl-hiccup (:datastar/hiccup (run-query signed-in :lemma/study-page {:now-ms t0}))
                pl-prompt (find-by-id pl-hiccup "study-card-focus-prompt")]
            (is (= "What is the meaning of this lemma?" (hiccup-text pl-prompt)))
            (is (str/includes? (pr-str pl-prompt) ":data-glossary-term \"lemma\""))
            (is (nil? (find-by-id pl-hiccup "study-card-extra-details-section")))
            (is (str/includes? (pr-str pl-hiccup) "noun-neut-o-e"))))

        (testing "signed-out Study Preview honors preview-expand-card-back-details and migrates conservatively for brand-new vs returning Accounts"
          (let [default-prev (:datastar/hiccup (run-query ctx :lemma/study-page {:now-ms t0}))
                expanded-prev (:datastar/hiccup (run-query ctx :lemma/study-page
                                                           {:now-ms t0
                                                            :preview-expand-card-back-details true
                                                            :preview-synced true}))]
            (is (not (:open (second (find-by-id default-prev "study-card-extra-details")))))
            (is (true? (:open (second (find-by-id expanded-prev "study-card-extra-details"))))))

          (let [mig (lemmas/migrate-study-preview!
                     brand-new
                     {:reviews []
                      :known-slugs []
                      :expand-card-back-details true
                      :expand-card-back-details-chosen true
                      :timezone "Europe/Warsaw"})
                summary (:command/result mig)]
            (is (nil? (:cognitect.anomalies/category mig)))
            (is (= :imported (:expand-card-back-details-status summary)))
            (is (true? (:expand-card-back-details summary)))
            (is (str/includes? (:summary summary) "expanded card-back details preference"))
            (is (true? (:expand-card-back-details (lemmas/learner-study-settings brand-new brand-new-id)))))

          (lemmas/set-card-back-details-preference! returning false)
          (let [mig (lemmas/migrate-study-preview!
                     returning
                     {:reviews []
                      :known-slugs []
                      :expand-card-back-details true
                      :expand-card-back-details-chosen true})
                summary (:command/result mig)]
            (is (nil? (:cognitect.anomalies/category mig)))
            (is (= :preserved (:expand-card-back-details-status summary)))
            (is (false? (:expand-card-back-details summary)))
            (is (str/includes? (:summary summary) "Kept your saved card-back details preference"))
            (is (false? (:expand-card-back-details (lemmas/learner-study-settings returning returning-id))))))

        (testing "legacy study-settings-updated events without :expand-card-back-details replay cleanly as collapsed (false)"
          (let [legacy-user-id (random-uuid)
                legacy-event (es/->event
                              {:type :lemma/study-settings-updated
                               :tags #{[:user legacy-user-id] [:study-settings legacy-user-id]}
                               :body {:user-id legacy-user-id
                                      :request-retention 0.9
                                      :maximum-interval 36500
                                      :weights (:weights (lemmas/learner-study-settings signed-in user-id))
                                      :recall-direction :pl-to-en
                                      :timezone "UTC"
                                      :daily-new-limit 10
                                      :updated-at-ms t0}})]
            (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events [legacy-event]})
            (let [replayed (lemmas/learner-study-settings ctx legacy-user-id)]
              (is (some? replayed))
              (is (false? (:expand-card-back-details replayed))))))))))

;; --- Contextual Example Sentences on Study Card Fronts ---

(deftest contextual-example-sentences-on-study-card-fronts-and-validation
  (testing "parse-example-sentence and blank-example-sentence handle single, multiple, reflexive, split-się, standalone się, and clitic spans"
    (let [single (lemmas/parse-example-sentence "**Jestem** w domu.")
          multi (lemmas/parse-example-sentence "**Nie**, to **nie** mój pies.")]
      (is (= ["Jestem"] (:targets single)))
      (is (= [{:text "Jestem" :target? true} {:text " w domu." :target? false}] (:segments single)))
      (is (= ["Nie" "nie"] (:targets multi)))
      (is (= "___ w domu." (:text (lemmas/blank-example-sentence "**Jestem** w domu."))))
      (is (= "___, to ___ mój pies." (:text (lemmas/blank-example-sentence "**Nie**, to **nie** mój pies."))))
      (is (= "___ pająków."
             (:text (lemmas/blank-example-sentence "**Boję się** pająków." {:inherently-reflexive? true}))))
      (is (= "Bardzo ___ mi to miasto."
             (:text (lemmas/blank-example-sentence "Bardzo **podoba** mi **się** to miasto." {:inherently-reflexive? true}))))
      (is (= "___ mi, że pytasz."
             (:text (lemmas/blank-example-sentence "**Podoba** mi **się**, że pytasz." {:inherently-reflexive? true}))))
      (is (= "Myję ___ rano."
             (:text (lemmas/blank-example-sentence "Myję **się** rano." {:inherently-reflexive? false}))))
      (is (= "Chciał___ pojechać nad morze."
             (:text (lemmas/blank-example-sentence "Chciał**bym** pojechać nad morze.")))))
    (is (some? (:error (lemmas/parse-example-sentence "**Jestem w domu."))))
    (is (some? (:error (lemmas/parse-example-sentence "**** w domu."))))
    (is (some? (:error (lemmas/parse-example-sentence "** Jestem ** w domu."))))
    (is (some? (:error (lemmas/parse-example-sentence "*Jestem** w domu.")))))

  (with-context
    (fn [ctx]
      (let [t0 1766000000000
            user-id (random-uuid)
            signed-in (learner-ctx ctx user-id "examples-study@example.org" t0)
            find-by-id (fn [hiccup target-id]
                         (let [id-re (re-pattern (str "#" (java.util.regex.Pattern/quote target-id) "(?:\\.|\\z)"))]
                           (first
                            (filter #(and (vector? %)
                                          (keyword? (first %))
                                          (or (re-find id-re (name (first %)))
                                              (and (map? (second %))
                                                   (= target-id (:id (second %))))))
                                    (tree-seq coll? seq hiccup)))))]

        (testing "publish-profile! and validate-catalogue-entries reject missing/malformed markers, fragments, and unblanked reflexive się"
          (let [unmarked (sample-profile {:slug "unmarked" :lemma "dom"
                                          :senses [{:pos :noun :gloss "house" :when-to-use "Home."
                                                    :patterns [{:polish "Wracam do domu." :english "I go home."}]}]})
                malformed (sample-profile {:slug "malformed" :lemma "dom"
                                           :senses [{:pos :noun :gloss "house" :when-to-use "Home."
                                                     :patterns [{:polish "Wracam do **domu." :english "I go home."}]}]})
                fragment (sample-profile {:slug "fragment" :lemma "dom"
                                          :senses [{:pos :noun :gloss "house" :when-to-use "Home."
                                                    :patterns [{:polish "do **domu**" :english "home"}]}]})
                leaking-sie (sample-profile {:slug "bac-leak" :lemma "bać się"
                                             :senses [{:pos :verb :gloss "to be afraid" :when-to-use "Fear."
                                                       :patterns [{:polish "Bardzo się o ciebie **bałam**." :english "I worried about you."}]}]
                                             :grammar {:verb-aspect :imperfective :reflexive-note "Always with się."}})
                valid-split-sie (sample-profile {:slug "podobac-ok" :lemma "podobać się" :rank 1
                                                 :senses [{:pos :verb :gloss "to appeal to, to like" :when-to-use "Liking something."
                                                           :patterns [{:polish "Bardzo **podoba** mi **się** to miasto." :english "I really like this city."}]}]
                                                 :grammar {:verb-aspect :imperfective :reflexive-note "Always with się."}})]
            (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (lemmas/publish-profile! ctx unmarked))))
            (is (not (:valid? (lemmas/validate-catalogue-entries [unmarked]))))
            (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (lemmas/publish-profile! ctx malformed))))
            (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (lemmas/publish-profile! ctx fragment))))
            (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (lemmas/publish-profile! ctx leaking-sie))))
            (is (nil? (:cognitect.anomalies/category (lemmas/publish-profile! ctx valid-split-sie))))
            (let [prod (lemmas/production-prompt (lemmas/profile ctx "podobac-ok"))
                  blanked (get-in prod [:sense-groups 0 :senses 0 :examples 0 :blanked-polish])]
              (is (= "Bardzo ___ mi to miasto." blanked))
              (is (not (str/includes? blanked "się"))))))

        (testing "PL -> EN front shows numbered Polish-only Core Sense Example Sentences with POS/register tags and bolded targets, omitting English and Extended Senses"
          (lemmas/load-representative-catalogue! ctx)
          (let [jak-rec (lemmas/recognition-prompt (lemmas/profile ctx "jak"))]
            (is (= [1 2 3] (mapv :number (:senses jak-rec))))
            (is (= [:adverb :conjunction :conjunction] (mapv :pos (:senses jak-rec))))
            (is (= [nil nil "colloquial"] (mapv :register (:senses jak-rec))))
            (is (every? #(and (not (contains? % :gloss))
                              (not (contains? % :when-to-use))
                              (every? (fn [ex] (not (contains? ex :english))) (:examples %)))
                        (:senses jak-rec))))

          (let [pl-hiccup (:datastar/hiccup (run-query signed-in :lemma/study-page {:now-ms t0}))
                preview-hiccup (:datastar/hiccup (run-query ctx :lemma/study-page {:now-ms t0}))
                rec-node (find-by-id pl-hiccup "study-card-recognition-examples")
                back-node (find-by-id pl-hiccup "study-card-back")
                rec-str (pr-str rec-node)
                back-str (pr-str back-node)]
            (is (some? rec-node))
            (is (some? (find-by-id preview-hiccup "study-card-recognition-examples")))
            (is (str/includes? rec-str "Verb"))
            (is (str/includes? rec-str ":data-lemma-target \"true\""))
            (is (str/includes? rec-str "Jestem"))
            (is (str/includes? rec-str " w domu."))
            (is (not (str/includes? rec-str "I am at home.")))
            (is (not (str/includes? rec-str "to be (identity")))
            (is (not (str/includes? rec-str "po obiedzie")))
            (is (not (str/includes? rec-str "**")))
            (is (str/includes? back-str ":data-lemma-target \"true\""))
            (is (str/includes? back-str "I am at home."))
            (is (not (str/includes? back-str "po obiedzie")))))

        (testing "full Lemma Profile bolds inflected Lemma consistently across both Core Senses and Extended Senses"
          (let [prof-hiccup (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "być"}))
                core-str (pr-str (find-by-id prof-hiccup "lemma-senses"))
                ext-str (pr-str (find-by-id prof-hiccup "lemma-extended-senses"))]
            (is (str/includes? core-str ":data-lemma-target \"true\""))
            (is (str/includes? core-str "Jestem"))
            (is (not (str/includes? core-str "**")))
            (is (str/includes? ext-str ":data-lemma-target \"true\""))
            (is (str/includes? ext-str "Jesteśmy"))
            (is (not (str/includes? ext-str "**")))))

        (testing "legacy profile-published event without ** markers replays and renders gracefully without error"
          (let [legacy-body {:slug "legacy-pat"
                             :lemma "kot"
                             :rank 999
                             :summary "cat — masculine animate noun"
                             :senses [{:pos :noun
                                       :gloss "cat"
                                       :when-to-use "Everyday pet."
                                       :patterns [{:polish "Kot śpi." :english "The cat is sleeping."}]}]
                             :extended-senses []
                             :grammar {:noun-gender :masculine-animate}
                             :surface-forms [{:form "kot" :frequency 100 :label "cat (nom sg)"}]
                             :connections []}
                legacy-ev (es/->event {:type :lemma/profile-published
                                       :tags #{[:lemma (java.util.UUID/nameUUIDFromBytes (.getBytes "legacy-pat" "UTF-8"))]}
                                       :body legacy-body})]
            (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events [legacy-ev]})
            (let [p (lemmas/profile ctx "legacy-pat")
                  page (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "legacy-pat"}))]
              (is (= "kot" (:lemma p)))
              (is (str/includes? (pr-str page) "Kot śpi.")))))))))

(deftest curated-learner-glossary-catalog-search-prose-linking-and-ui-coverage
  (with-context
    (fn [ctx]
      (testing "curated Learner Glossary catalog passes structural, cross-link, and precision-policy validation"
        (is (= 4 (count lemmas/glossary-categories)))
        (is (= [:parts-of-speech-and-meaning
                :cases-and-gender
                :verbs-and-inflection
                :study-and-spaced-repetition]
               (mapv :id lemmas/glossary-categories)))
        (is (empty? (lemmas/validate-glossary-catalog)))
        (is (>= (count lemmas/glossary-entries) 60))
        (doseq [cat-id (map :id lemmas/glossary-categories)]
          (is (pos? (count (filter #(= cat-id (:category %)) lemmas/glossary-entries)))
              (str "Expected entries in category " cat-id))))

      (testing "100% of structured UI domain enums and views.clj literal glossary triggers resolve to curated entries"
        (doseq [[label-map expected-keys]
                [[lemmas/pos->glossary-slug [:verb :noun :adjective :adverb :preposition :pronoun
                                             :conjunction :particle :numeral :interjection :expression]]
                 [lemmas/aspect->glossary-slug [:imperfective :perfective :biaspectual]]
                 [lemmas/gender->glossary-slug [:masculine-personal :masculine-animate :masculine-inanimate
                                                :feminine :neuter]]
                 [lemmas/connection-kind->glossary-slug [:aspect-partner :confusable-contrast :fixed-expression]]
                 [lemmas/study-status->glossary-slug [:known :new :learning :review]]
                 [lemmas/study-state->glossary-slug [:new :learning :review :relearning]]]]
          (is (= (set expected-keys) (set (keys label-map))))
          (doseq [[k slug] label-map]
            (is (some? (lemmas/glossary-entry slug))
                (str "Missing Glossary Entry for " k " -> " slug))))
        (let [views-src (slurp "components/lemma-service/src/app/lemma_service/views.clj")
              literal-slugs (concat
                             (map second (re-seq #"\(glossary-(?:term|pill)\s+\"([a-z0-9-]+)\"" views-src))
                             (map second (re-seq #":title-glossary-slug\s+\"([a-z0-9-]+)\"" views-src))
                             (map second (re-seq #"\[\"([a-z0-9-]+)\"\s+\"[^\"]+\"\]" views-src)))]
          (is (seq literal-slugs))
          (doseq [slug (distinct literal-slugs)]
            (is (some? (lemmas/glossary-entry slug))
                (str "Broken glossary target slug in views.clj: " slug)))))

      (testing "foundational catalogue and study entries exist in expected categories with required details and cross-links"
        (let [lemma-entry (lemmas/glossary-entry "lemma")
              surface-entry (lemmas/glossary-entry "surface-form")
              core-entry (lemmas/glossary-entry "core-sense")
              rank-entry (lemmas/glossary-entry "frequency-rank")
              coverage-entry (lemmas/glossary-entry "corpus-coverage")]
          (is (= :parts-of-speech-and-meaning (:category lemma-entry)))
          (is (= :parts-of-speech-and-meaning (:category surface-entry)))
          (is (= :parts-of-speech-and-meaning (:category core-entry)))
          (is (= :study-and-spaced-repetition (:category rank-entry)))
          (is (= :study-and-spaced-repetition (:category coverage-entry)))
          (is (str/includes? (:polish-name lemma-entry) "lemat"))
          (is (str/includes? (:polish-name lemma-entry) "forma podstawowa"))
          (is (str/includes? (:lead lemma-entry) "goes, went, and gone"))
          (is (str/includes? (:lead lemma-entry) "bać się"))
          (is (some #(and (str/includes? % "być") (str/includes? % "dom")) (:examples lemma-entry)))
          (is (every? (set (:related-glossary lemma-entry))
                      ["surface-form" "core-sense" "inflection-class" "infinitive" "known-lemma" "frequency-rank"]))
          (is (not (some #(= "lemma" %) (:related-glossary lemma-entry))))
          (is (some #(= "lemma" %) (:related-glossary surface-entry)))
          (is (some #(= "lemma" %) (:related-glossary core-entry)))
          (is (some #(= "lemma" %) (:related-glossary rank-entry)))
          (is (some #(= "corpus-coverage" %) (:related-glossary rank-entry)))
          (is (some #(= "lemma" %) (:related-glossary coverage-entry)))
          (is (some #(= "frequency-rank" %) (:related-glossary coverage-entry)))
          (is (seq (lemmas/validate-glossary-catalog
                    [(assoc lemma-entry :prose-patterns ["sense"])])))
          (is (seq (lemmas/validate-glossary-catalog
                    [(assoc lemma-entry :prose-patterns ["core"])])))
          (is (seq (lemmas/validate-glossary-catalog
                    [(assoc lemma-entry :prose-patterns ["extended"])])))
          (is (seq (lemmas/validate-glossary-catalog
                    [(assoc lemma-entry :related-glossary ["lemma"])])))))

      (testing "instant search matches titles, abbreviations, Polish grammatical names (with or without diacritics), and explanation text"
        (doseq [alias-q ["lemma" "lemmas" "base form" "dictionary form" "headword" "citation form" "lemat"]]
          (is (= "lemma" (:slug (first (lemmas/search-glossary-entries :all alias-q))))
              (str "Expected lemma as top match for query: " alias-q)))
        (doseq [sense-q ["sense" "core sense" "extended sense"]]
          (is (= "core-sense" (:slug (first (lemmas/search-glossary-entries :all sense-q))))
              (str "Expected core-sense as top match for query: " sense-q)))
        (is (= "surface-form" (:slug (first (lemmas/search-glossary-entries :all "surface form")))))
        (is (= "frequency-rank" (:slug (first (lemmas/search-glossary-entries :all "frequency rank")))))
        (is (= "corpus-coverage" (:slug (first (lemmas/search-glossary-entries :all "corpus coverage")))))
        (is (= "corpus-coverage" (:slug (first (lemmas/search-glossary-entries :all "pokrycie korpusu")))))
        (is (= "genitive" (:slug (first (lemmas/search-glossary-entries :all "gen.")))))
        (is (= "genitive" (:slug (first (lemmas/search-glossary-entries :all "dopełniacz")))))
        (is (= "genitive" (:slug (first (lemmas/search-glossary-entries :all "dopelniacz")))))
        (is (= "imperfective" (:slug (first (lemmas/search-glossary-entries :all "impf.")))))
        (is (= "imperfective" (:slug (first (lemmas/search-glossary-entries :all "aspekt niedokonany")))))
        (is (= "masculine-personal" (:slug (first (lemmas/search-glossary-entries :all "masc.")))))
        (is (= "person-number" (:slug (first (lemmas/search-glossary-entries :all "1st sg")))))
        (is (= "fsrs-6" (:slug (first (lemmas/search-glossary-entries :all "FSRS")))))
        (is (= "reflexive" (:slug (first (lemmas/search-glossary-entries :all "się")))))
        (is (= "reflexive" (:slug (first (lemmas/search-glossary-entries :all "sie")))))
        (is (some #(= "fleeting-vowel" (:slug %))
                  (lemmas/search-glossary-entries :verbs-and-inflection "consonant cluster"))))

      (testing "resolve-glossary-request handles direct entry slugs, category filtering, and graceful degradation for unknown params"
        (let [direct (lemmas/resolve-glossary-request {:entry "imperfective"})
              unknown-entry (lemmas/resolve-glossary-request {:entry "does-not-exist"})
              unknown-cat (lemmas/resolve-glossary-request {:category "bogus-category"})
              study-only (lemmas/resolve-glossary-request {:category "study-and-spaced-repetition"})]
          (is (= "imperfective" (:focused-slug direct)))
          (is (nil? (:notice direct)))
          (is (= :all (:active-category direct)))
          (is (nil? (:focused-slug unknown-entry)))
          (is (str/includes? (:notice unknown-entry) "does-not-exist"))
          (is (= (count lemmas/glossary-entries) (:matching-count unknown-entry)))
          (is (= :all (:active-category unknown-cat)))
          (is (str/includes? (:notice unknown-cat) "bogus-category"))
          (is (= :study-and-spaced-repetition (:active-category study-only)))
          (is (every? #(= :study-and-spaced-repetition (:category %)) (:entries study-only)))))

      (testing "precision-over-recall prose linker links unambiguous linguistic/study terms and excludes ambiguous ordinary words and single-quoted Polish words"
        (let [note "Fleeting e drops in oblique forms; palatalization softens velar stems before locative -e, and plural-only nouns take genitive plural with 3rd sg neuter verbs."
              segments (lemmas/link-glossary-prose note)
              linked-slugs (set (keep :glossary-slug segments))]
          (is (= note (apply str (map :text segments))))
          (is (contains? linked-slugs "fleeting-vowel"))
          (is (contains? linked-slugs "grammatical-case"))
          (is (contains? linked-slugs "palatalization"))
          (is (contains? linked-slugs "locative"))
          (is (contains? linked-slugs "plural-only"))
          (is (contains? linked-slugs "genitive"))
          (is (contains? linked-slugs "person-number"))
          (is (contains? linked-slugs "neuter")))
        (let [ordinary "In this case, a good new review is not hard or easy to register by number or form, and you can stress the word again while learning a known verb or noun. A core sense-free rank check makes sense in extended form too."
              segments (lemmas/link-glossary-prose ordinary)]
          (is (= ordinary (apply str (map :text segments))))
          (is (empty? (keep :glossary-slug segments))))
        (let [foundational "Retired lemmas and Known Lemmas share surface forms across core senses and extended senses ordered by frequency rank for fast corpus coverage; each lemma has a surface form, core sense, and extended sense."
              segments (lemmas/link-glossary-prose foundational)
              linked-by-slug (group-by :glossary-slug (filter :glossary-slug segments))]
          (is (= foundational (apply str (map :text segments))))
          (is (= ["lemmas" "lemma"] (mapv :text (get linked-by-slug "lemma"))))
          (is (= ["Known Lemmas"] (mapv :text (get linked-by-slug "known-lemma"))))
          (is (= ["surface forms" "surface form"] (mapv :text (get linked-by-slug "surface-form"))))
          (is (= ["core senses" "extended senses" "core sense" "extended sense"]
                 (mapv :text (get linked-by-slug "core-sense"))))
          (is (= ["frequency rank"] (mapv :text (get linked-by-slug "frequency-rank"))))
          (is (= ["corpus coverage"] (mapv :text (get linked-by-slug "corpus-coverage")))))
        (let [quoted "Use 'genitive' only inside quotes vs real genitive outside quotes."
              segments (lemmas/link-glossary-prose quoted)
              linked (filter :glossary-slug segments)]
          (is (= 1 (count linked)))
          (is (= "genitive" (:text (first linked))))))

      (testing "public :lemma/glossary and :lemma/glossary-page queries execute cleanly without authentication"
        (let [q-res (:query/result (lemmas/glossary ctx {:entry "sibling-burying"}))
              page-res (run-query ctx :lemma/glossary-page {:entry "sibling-burying"})]
          (is (= "sibling-burying" (:focused-slug q-res)))
          (is (some? (:datastar/hiccup page-res)))
          (is (str/includes? (pr-str (:datastar/hiccup page-res)) "Polish Learner Glossary"))
          (is (str/includes? (pr-str (:datastar/hiccup page-res)) "Sibling burying")))))))

(deftest calendar-day-study-stream-milestones-and-learner-settings
  (with-context
    (fn [ctx]
      (let [base-day 1765962000000
            minute-ms 60000
            hour-ms 3600000
            day-ms (* 24 hour-ms)
            user-a (random-uuid)
            user-b (random-uuid)
            user-c (random-uuid)]
        (doseq [[idx [slug lemma]] (map-indexed vector [["być" "być"]
                                                        ["w" "w"]
                                                        ["nie" "nie"]
                                                        ["mieć" "mieć"]
                                                        ["na" "na"]
                                                        ["dom" "dom"]
                                                        ["rok" "rok"]
                                                        ["czas" "czas"]])]
          (lemmas/publish-profile! ctx (sample-profile {:slug slug :lemma lemma :rank (inc idx)})))

        (testing "first visit of the day with due cards never shows a phantom earlier caught-up box"
          (let [q (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" base-day)
                                                     {:now-ms base-day}))]
            (is (= "być" (get-in q [:current-card :slug])))
            (is (empty? (:study-stream q)))
            (is (false? (:advanced-customized? q)))))

        (testing "calendar-day Study Stream preserves ratings, repeat ratings, and Study-sourced Known marks while excluding Reference/Profile toggles"
          (lemmas/update-study-settings! (learner-ctx ctx user-a "a@example.org" base-day)
                                         {:request-retention 0.9
                                          :maximum-interval 36500
                                          :daily-new-limit 2
                                          :timezone "UTC"
                                          :recall-direction :pl-to-en})
          (is (false? (:advanced-customized?
                       (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" base-day)
                                                          {:now-ms base-day})))))

          (lemmas/review-study-card! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 1 minute-ms)))
                                     "być" :again :pl-to-en)
          (lemmas/set-known-lemma! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 2 minute-ms)))
                                   "w" true {:source :study :direction :pl-to-en})
          (lemmas/set-known-lemma! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 3 minute-ms)))
                                   "czas" true {:source :reference})
          (lemmas/set-known-lemma! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 4 minute-ms)))
                                   "rok" true {:source :profile})
          (lemmas/review-study-card! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 5 minute-ms)))
                                     "być" :good :pl-to-en)
          (let [q-mid (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" (+ base-day (* 5 minute-ms)))
                                                         {:now-ms (+ base-day (* 5 minute-ms))}))
                stream (:study-stream q-mid)]
            (is (= [[:completed-card "być" :again :pl-to-en]
                    [:completed-card "w" :known :pl-to-en]
                    [:completed-card "być" :good :pl-to-en]]
                   (mapv (juxt :kind :slug :action :direction) stream)))
            (is (= "nie" (get-in q-mid [:current-card :slug])))))

        (testing "reaching caught up keeps trailing active caught-up un-duplicated, then archives it with mode-specific headers on extra-new, review-ahead, and later newly due returns"
          (lemmas/review-study-card! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 6 minute-ms)))
                                     "nie" :good :pl-to-en)
          (let [t-cu (+ base-day (* 6 minute-ms))
                q-cu (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-cu)
                                                        {:now-ms t-cu}))]
            (is (nil? (:current-card q-cu)))
            (is (= [:completed-card :completed-card :completed-card :completed-card]
                   (mapv :kind (:study-stream q-cu))))

            (let [t-return (+ base-day (* 18 minute-ms))
                  q-ret (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-return)
                                                           {:now-ms t-return}))
                  kinds (mapv (fn [item]
                                (if (= :section-header (:kind item))
                                  [:section-header (:section-kind item) (:title item)]
                                  (:kind item)))
                              (:study-stream q-ret))]
              (is (= "być" (get-in q-ret [:current-card :slug])))
              (is (= [:completed-card :completed-card :completed-card :completed-card
                      :caught-up-milestone
                      [:section-header :newly-due "Newly due cards"]]
                     kinds)))

            (lemmas/review-study-card! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 19 minute-ms)))
                                       "być" :easy :pl-to-en)
            (lemmas/review-study-card! (learner-ctx ctx user-a "a@example.org" (+ base-day (* 20 minute-ms)))
                                       "nie" :easy :pl-to-en)
            (let [t-cu2 (+ base-day (* 20 minute-ms))
                  q-cu2 (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-cu2)
                                                           {:now-ms t-cu2}))]
              (is (nil? (:current-card q-cu2)))
              (is (= 1 (count (filter #(= :caught-up-milestone (:kind %)) (:study-stream q-cu2)))))
              (is (= :newly-due (:section-kind (first (filter #(= :section-header (:kind %)) (:study-stream q-cu2)))))))

            (let [t-extra (+ base-day (* 21 minute-ms))]
              (lemmas/request-extra-new-cards! (learner-ctx ctx user-a "a@example.org" t-extra)
                                               {:batch-size 1})
              (let [q-ex (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-extra)
                                                            {:now-ms t-extra}))
                    headers (mapv :section-kind (filter #(= :section-header (:kind %)) (:study-stream q-ex)))]
                (is (= "mieć" (get-in q-ex [:current-card :slug])))
                (is (= 2 (count (filter #(= :caught-up-milestone (:kind %)) (:study-stream q-ex)))))
                (is (= [:newly-due :extra-new] headers))))

            (let [t-ex-done (+ base-day (* 22 minute-ms))]
              (lemmas/review-study-card! (learner-ctx ctx user-a "a@example.org" t-ex-done)
                                         "mieć" :good :pl-to-en)
              (let [t-ra (+ base-day (* 23 minute-ms))]
                (lemmas/request-review-ahead! (learner-ctx ctx user-a "a@example.org" t-ra)
                                              {:window-hours 24 :batch-size 5})
                (let [q-ra (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-ra)
                                                              {:now-ms t-ra}))
                      headers (mapv :section-kind (filter #(= :section-header (:kind %)) (:study-stream q-ra)))]
                  (is (= "mieć" (get-in q-ra [:current-card :slug])))
                  (is (true? (get-in q-ra [:current-card :review-ahead?])))
                  (is (= 3 (count (filter #(= :caught-up-milestone (:kind %)) (:study-stream q-ra)))))
                  (is (= [:newly-due :extra-new :review-ahead] headers)))))))

        (testing "mid-day recall direction switch keeps earlier cards' directions, retiring a lemma omits it cleanly, and next day resets stream"
          (let [t-dir (+ base-day (* 24 minute-ms))]
            (lemmas/update-study-settings! (learner-ctx ctx user-a "a@example.org" t-dir)
                                           {:request-retention 0.85
                                            :maximum-interval 36500
                                            :daily-new-limit 2
                                            :timezone "UTC"
                                            :recall-direction :en-to-pl})
            (let [q-dir (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-dir)
                                                           {:now-ms t-dir}))
                  card-dirs (mapv :direction (filter #(= :completed-card (:kind %)) (:study-stream q-dir)))]
              (is (true? (:advanced-customized? q-dir)))
              (is (every? #(= :pl-to-en %) card-dirs)))

            (lemmas/retire-profile! ctx "nie")
            (let [q-ret (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-dir)
                                                           {:now-ms t-dir}))
                  slugs (set (keep :slug (filter #(= :completed-card (:kind %)) (:study-stream q-ret))))]
              (is (not (contains? slugs "nie")))
              (is (contains? slugs "być")))
            (lemmas/publish-profile! ctx (sample-profile {:slug "nie" :lemma "nie" :rank 3}))

            (let [t-next-day (+ base-day day-ms)
                  q-next (:query/result (lemmas/study-queue (learner-ctx ctx user-a "a@example.org" t-next-day)
                                                            {:now-ms t-next-day}))]
              (is (empty? (:study-stream q-next))))))

        (testing "changing timezone mid-day re-evaluates local calendar day boundary cleanly"
          (let [t-late 1766014200000
                t-earlier (- t-late (* 3 hour-ms))
                ctx-b-early (learner-ctx ctx user-b "b@example.org" t-earlier)
                ctx-b-late (learner-ctx ctx user-b "b@example.org" t-late)]
            (lemmas/review-study-card! ctx-b-early "być" :good :pl-to-en)
            (lemmas/review-study-card! ctx-b-late "w" :good :pl-to-en)
            (let [q-utc (:query/result (lemmas/study-queue ctx-b-late {:now-ms t-late}))]
              (is (= ["być" "w"] (mapv :slug (filter #(= :completed-card (:kind %)) (:study-stream q-utc))))))
            (lemmas/update-study-settings! ctx-b-late
                                           {:request-retention 0.9
                                            :maximum-interval 36500
                                            :daily-new-limit 10
                                            :timezone "Europe/Warsaw"
                                            :recall-direction :pl-to-en})
            (let [q-waw (:query/result (lemmas/study-queue ctx-b-late {:now-ms t-late}))]
              (is (= ["w"] (mapv :slug (filter #(= :completed-card (:kind %)) (:study-stream q-waw))))))))

        (testing "0-limit day without activity never shows phantom caught-up, but explicit extra-new anchors caught-up milestone"
          (let [t-z (+ base-day (* 2 hour-ms))
                ctx-c (learner-ctx ctx user-c "c@example.org" t-z)]
            (lemmas/update-study-settings! ctx-c
                                           {:request-retention 0.9
                                            :maximum-interval 36500
                                            :daily-new-limit 0
                                            :timezone "UTC"
                                            :recall-direction :pl-to-en})
            (let [q0 (:query/result (lemmas/study-queue ctx-c {:now-ms t-z}))]
              (is (nil? (:current-card q0)))
              (is (empty? (:study-stream q0))))
            (lemmas/request-extra-new-cards! ctx-c {:batch-size 2})
            (let [q1 (:query/result (lemmas/study-queue ctx-c {:now-ms t-z}))
                  kinds (mapv (fn [item]
                                (if (= :section-header (:kind item))
                                  [:section-header (:section-kind item)]
                                  (:kind item)))
                              (:study-stream q1))]
              (is (= "być" (get-in q1 [:current-card :slug])))
              (is (= [:caught-up-milestone [:section-header :extra-new]] kinds)))))

        (testing "signed-out Study Preview replays calendar-day Study Stream & caught-up milestones and migrates same-day entries into signed-in stream"
          (let [t-prev (+ base-day (* 4 hour-ms))
                t-yest (- t-prev day-ms)
                preview-page (run-query ctx :lemma/study-page
                                        {:now-ms t-prev
                                         :timezone "UTC"
                                         :preview-synced true
                                         :preview-reviews [{:slug "być" :direction :pl-to-en :rating :easy :reviewed-at-ms t-yest}
                                                           {:slug "w" :direction :pl-to-en :rating :good :reviewed-at-ms (- t-prev (* 2 minute-ms))}]
                                         :preview-known-slugs ["nie"]
                                         :preview-known-events [{:slug "nie" :direction :pl-to-en :at-ms (- t-prev (* 1 minute-ms))}]})
                preview-res (:query/result preview-page)
                preview-hiccup (pr-str (:datastar/hiccup preview-page))]
            (is (= [[:completed-card "w" :good]
                    [:completed-card "nie" :known]]
                   (mapv (juxt :kind :slug :action) (:study-stream preview-res))))
            (is (str/includes? preview-hiccup "Learner settings"))
            (is (not (str/includes? preview-hiccup "FSRS-6 Study Settings")))
            (let [user-mig (random-uuid)
                  ctx-mig (learner-ctx ctx user-mig "mig@example.org" t-prev)]
              (lemmas/migrate-study-preview! ctx-mig
                                             {:reviews [{:slug "być" :direction :pl-to-en :rating :easy :reviewed-at-ms t-yest}
                                                        {:slug "w" :direction :pl-to-en :rating :good :reviewed-at-ms (- t-prev (* 2 minute-ms))}]
                                              :known-slugs ["nie"]
                                              :known-events [{:slug "nie" :direction :pl-to-en :at-ms (- t-prev (* 1 minute-ms))}]
                                              :timezone "UTC"})
              (let [q-mig (:query/result (lemmas/study-queue ctx-mig {:now-ms t-prev}))]
                (is (= [[:completed-card "w" :good]
                        [:completed-card "nie" :known]]
                       (mapv (juxt :kind :slug :action) (:study-stream q-mig))))))))

        (testing "Learner settings view renders default-closed Advanced FSRS-6 section with warning, Customized badge when customized, and daily pacing guidance in caught-up state"
          (let [page-res (run-query (learner-ctx ctx user-a "a@example.org" (+ base-day (* 24 minute-ms)))
                                    :lemma/study-page
                                    {:now-ms (+ base-day (* 24 minute-ms))})
                hiccup-str (pr-str (:datastar/hiccup page-res))]
            (is (str/includes? hiccup-str "Learner settings"))
            (is (str/includes? hiccup-str "settings-advanced-details"))
            (is (str/includes? hiccup-str "settings-advanced-warning"))
            (is (str/includes? hiccup-str "settings-advanced-customized-badge"))
            (is (str/includes? hiccup-str "Customized"))))))))

(deftest kwjp100-optional-surface-form-frequencies-cumulative-coverage-and-attribution
  (testing "surface-form :frequency is optional while legacy profiles with :frequency remain valid"
    (let [count-free (sample-profile {:slug "kawa"
                                      :lemma "kawa"
                                      :rank 877
                                      :cumulative-coverage 64.92
                                      :summary "coffee — feminine noun"
                                      :senses [{:pos :noun
                                                :gloss "coffee"
                                                :when-to-use "The hot drink or coffee beans."
                                                :patterns [{:polish "Piję czarną **kawę** rano."
                                                            :english "I drink black coffee in the morning."}]}]
                                      :grammar {:noun-gender :feminine
                                                :inflection-classes [{:class :noun-fem-a}]
                                                :inflection-note "Regular feminine -a declension: genitive sg 'kawy', accusative sg 'kawę'."}
                                      :surface-forms [{:form "kawa" :label "coffee (nom sg)"}
                                                      {:form "kawy" :label "of coffee (gen sg)"}
                                                      {:form "kawę" :label "coffee (acc sg)"}]})
          legacy (sample-profile {:slug "dom" :rank 95})]
      (is (m/validate s/profile-payload count-free))
      (is (m/validate s/profile-payload legacy))
      (is (:valid? (lemmas/validate-catalogue-entries [legacy count-free])))
      (is (not (m/validate s/profile-payload (assoc count-free :cumulative-coverage -0.1))))
      (is (not (m/validate s/profile-payload (assoc count-free :cumulative-coverage 100.5))))))

  (testing "validate-catalogue-entries rejects non-monotonic :cumulative-coverage across ascending ranks"
    (let [p1 (sample-profile {:slug "w" :lemma "w" :rank 1 :cumulative-coverage 3.5
                              :surface-forms [{:form "w" :label "in"}]})
          p2 (sample-profile {:slug "na" :lemma "na" :rank 2 :cumulative-coverage 2.9
                              :surface-forms [{:form "na" :label "on"}]})
          verdict (lemmas/validate-catalogue-entries [p1 p2])]
      (is (not (:valid? verdict)))
      (is (some #(str/includes? (str (:reason %)) "monotonically non-decreasing") (:errors verdict)))))

  (testing "profile publishing, Study milestone coverage, subtle profile coverage, and KWJP100 CC-BY 4.0 attribution render cleanly"
    (with-context
      (fn [ctx]
        (let [user-id (random-uuid)
              authed (assoc ctx :auth-claims {:user-id user-id})
              p1 (sample-profile {:slug "w" :lemma "w" :rank 1 :cumulative-coverage 2.94
                                  :surface-forms [{:form "w" :label "in"}
                                                  {:form "we" :label "in (before consonant clusters)"}]})
              p100 (sample-profile {:slug "czas" :lemma "czas" :rank 100 :cumulative-coverage 42.36
                                    :summary "time — masculine inanimate noun"
                                    :senses [{:pos :noun
                                              :gloss "time"
                                              :when-to-use "Duration, clock time, or era."
                                              :patterns [{:polish "Nie mam teraz **czasu**."
                                                          :english "I don't have time right now."}]}]
                                    :grammar {:noun-gender :masculine-inanimate}
                                    :surface-forms [{:form "czas" :label "time (nom/acc sg)"}
                                                    {:form "czasu" :label "of time (gen sg)"}]})
              p500 (sample-profile {:slug "nos" :lemma "nos" :rank 500 :cumulative-coverage 58.35
                                    :summary "nose — masculine inanimate noun"
                                    :senses [{:pos :noun
                                              :gloss "nose"
                                              :when-to-use "Part of the face."
                                              :patterns [{:polish "Boli mnie **nos**."
                                                          :english "My nose hurts."}]}]
                                    :grammar {:noun-gender :masculine-inanimate}
                                    :surface-forms [{:form "nos" :label "nose (nom/acc sg)"}
                                                    {:form "nosa" :label "of the nose (gen sg)"}]})
              p-no-cov (sample-profile {:slug "stary" :lemma "stary" :rank 900
                                        :surface-forms [{:form "stary" :label "old (masc sg)"}]})]
          (is (= {:published 4 :retired 0 :total 4}
                 (lemmas/import-catalogue! ctx [p1 p100 p500 p-no-cov])))
          (let [loaded (lemmas/profile ctx "czas")
                no-cov-loaded (lemmas/profile ctx "stary")]
            (is (= 42.36 (:cumulative-coverage loaded)))
            (is (every? #(not (contains? % :frequency)) (:surface-forms loaded)))
            (is (nil? (:cumulative-coverage no-cov-loaded))))

          (testing "marking rank 100 as Known Lemma excludes it from remaining counts while preserving Top 100 coverage"
            (lemmas/set-known-lemma! authed "czas" true)
            (let [q (:query/result (lemmas/study-queue authed {:now-ms 1700000000000}))
                  milestones (into {} (map (juxt :id identity)) (get-in q [:forecast :milestones]))]
              (is (= 42.36 (:cumulative-coverage (:top-100 milestones))))
              (is (= 58.35 (:cumulative-coverage (:top-500 milestones))))
              (is (= 58.35 (:cumulative-coverage (:top-1000 milestones))))
              (is (= 58.35 (:cumulative-coverage (:overall milestones))))
              (is (= "42.4%" (lemmas/format-cumulative-coverage (:cumulative-coverage (:top-100 milestones)))))))

          (let [cat-html (pr-str (:datastar/hiccup (run-query ctx :lemma/catalogue-page {})))
                prof-html (pr-str (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "czas"})))
                no-cov-html (pr-str (:datastar/hiccup (run-query ctx :lemma/profile-page {:slug "stary"})))
                study-html (pr-str (:datastar/hiccup (run-query authed :lemma/study-page {:now-ms 1700000000000})))]
            (is (str/includes? cat-html "KWJP100"))
            (is (str/includes? cat-html "CC-BY 4.0"))
            (is (str/includes? cat-html "https://kwjp.pl"))
            (is (str/includes? cat-html "https://creativecommons.org/licenses/by/4.0/"))
            (is (str/includes? prof-html "lemma-profile-coverage"))
            (is (str/includes? prof-html "42.4%"))
            (is (str/includes? prof-html "corpus-coverage"))
            (is (not (str/includes? no-cov-html "lemma-profile-coverage")))
            (is (str/includes? study-html "data-milestone-coverage"))
            (is (str/includes? study-html "42.4%"))
            (is (str/includes? study-html "58.4%"))))))))

;; --- Public Landing Page Coverage & Routing ---

(deftest public-landing-page-coverage-curve-and-view-obligations
  (testing "build-landing-coverage-data caps ranks at 1,000, uses live coverage when present, and falls back to KWJP100 1..1,000 reference data"
    (let [fallback (lemmas/build-landing-coverage-data [] {})
          ms-by-rank (into {} (map (juxt :rank identity)) (:milestones fallback))]
      (is (= :kwjp100-reference (:source fallback)))
      (is (= 1000 (:max-rank fallback)))
      (is (= 1000 (:point-count fallback)))
      (is (= "42.4%" (:formatted (get ms-by-rank 100))))
      (is (= "58.4%" (:formatted (get ms-by-rank 500))))
      (is (= "66.3%" (:formatted (get ms-by-rank 1000))))
      (is (every? #(<= 1 (:rank %) 1000) (:curve-points fallback)))
      (is (apply <= (map :coverage (:curve-points fallback)))))

    (let [custom (lemmas/build-landing-coverage-data
                  [{:rank 1 :lemma "w" :cumulative-coverage 3.0}
                   {:rank 100 :lemma "czas" :cumulative-coverage 42.36}
                   {:rank 500 :lemma "nos" :cumulative-coverage 58.4}
                   {:rank 1000 :lemma "ostatni" :cumulative-coverage 66.26}
                   {:rank 1500 :lemma "poza" :cumulative-coverage 72.1}]
                  {})]
      (is (= :live-catalogue (:source custom)))
      (is (= 1000 (:max-rank custom)))
      (is (= 4 (:point-count custom)))
      (is (not (some #(> (:rank %) 1000) (:curve-points custom))))))

  (testing ":lemma/landing-page query registration wires / and gates signed-in learners to /study"
    (let [entry (get @qp/query-registry* :lemma/landing-page)
          gate-check (get-in entry [:datastar/gate :check])]
      (is (= "/" (:datastar/path entry)))
      (is (= "/study" (get-in entry [:datastar/gate :redirect])))
      (is (= {:lemma/profiles 1} (:grain/read-models entry)))
      (is (fn? gate-check))
      (is (true? (gate-check {})))
      (is (false? (gate-check {:auth-claims {:user-id (random-uuid)}})))))

  (testing "landing query and Datastar page render KWJP100 graph, conceptual forgetting curve, real-world guidance, valid glossary triggers, and CTAs"
    (with-context
      (fn [ctx]
        (let [data-res (lemmas/landing ctx)
              page-res (run-query ctx :lemma/landing-page {})
              hiccup (:datastar/hiccup page-res)
              rendered (pr-str hiccup)
              glossary-terms (->> (tree-seq coll? seq hiccup)
                                  (filter map?)
                                  (keep :data-glossary-term)
                                  set)
              external-hrefs (->> (tree-seq coll? seq hiccup)
                                  (filter map?)
                                  (keep :href)
                                  (filter #(or (str/starts-with? % "http://")
                                               (str/starts-with? % "https://")))
                                  set)]
          (is (nil? (:cognitect.anomalies/category data-res)))
          (is (= 1000 (get-in data-res [:query/result :max-rank])))
          (is (str/includes? rendered "landing-hero-start-cta"))
          (is (str/includes? rendered "landing-hero-sign-in-cta"))
          (is (str/includes? rendered "landing-bottom-start-cta"))
          (is (str/includes? rendered "landing-bottom-sign-in-cta"))
          (is (str/includes? rendered "/study"))
          (is (str/includes? rendered "/auth/sign-in"))
          (is (str/includes? rendered "/reference"))
          (is (str/includes? rendered "/inflections"))
          (is (str/includes? rendered "/glossary"))
          (is (str/includes? rendered "kwjp100-coverage-svg"))
          (is (str/includes? rendered "42.4%"))
          (is (str/includes? rendered "58.4%"))
          (is (str/includes? rendered "66.3%"))
          (is (str/includes? rendered "KWJP100"))
          (is (str/includes? rendered "CC-BY 4.0"))
          (is (str/includes? rendered "forgetting-curve-diagram"))
          (is (str/includes? rendered "Conceptual illustration"))
          (is (str/includes? rendered "forgetting curve"))
          (is (str/includes? rendered "best-proven methods for fact learning"))
          (is (str/includes? rendered "face-to-face or group"))
          (is (str/includes? rendered "insights from a teacher"))
          (is (contains? glossary-terms "lemma"))
          (is (contains? glossary-terms "corpus-coverage"))
          (is (contains? glossary-terms "frequency-rank"))
          (is (contains? glossary-terms "fsrs-6"))
          (is (every? #(some? (lemmas/glossary-entry %)) glossary-terms))
          (is (nil? (lemmas/glossary-entry "forgetting-curve")))
          (is (= #{"https://kwjp.pl" "https://creativecommons.org/licenses/by/4.0/"}
                 external-hrefs))
          (is (str/includes? rendered "Lexibench"))
          (is (str/includes? rendered "Faster language learning, built on a modern foundation."))
          (is (str/includes? rendered "data-nav-link \"brand\"")))))))

(deftest lexibench-branding-titles-and-head-metadata
  (testing "every Datastar page query declares a Lexibench browser title"
    (doseq [[qname expected]
            [[:lemma/landing-page "Lexibench — Faster language learning, built on a modern foundation."]
             [:lemma/study-page "Study Polish — Lexibench"]
             [:lemma/catalogue-page "Polish Lemma Reference — Lexibench"]
             [:lemma/profile-page "Polish Lemma Profile — Lexibench"]
             [:lemma/inflection-guide-page "Polish Inflection Guide — Lexibench"]
             [:lemma/glossary-page "Polish Learner Glossary — Lexibench"]]]
      (is (= expected (get-in @qp/query-registry* [qname :datastar/title])) (str qname))))

  (testing "datastar-route-overrides attaches Lexibench favicon, meta description, and Open Graph tags per route while preserving base head scripts"
    (let [base-head [[:script {:type "module" :src "/assets/example.js"}]]
          overrides (lemmas/datastar-route-overrides "/assets" base-head)
          landing-head (pr-str (get-in overrides [:lemma/landing-page :datastar/shim-opts :head]))
          study-head (pr-str (get-in overrides [:lemma/study-page :datastar/shim-opts :head]))
          profile-head (pr-str (get-in overrides [:lemma/profile-page :datastar/shim-opts :head]))]
      (is (= 6 (count overrides)))
      (is (str/includes? landing-head "/assets/favicon.svg"))
      (is (str/includes? landing-head "/favicon.ico"))
      (is (str/includes? landing-head "https://lexibench.com/"))
      (is (str/includes? landing-head "https://lexibench.com/assets/lexibench-og.png"))
      (is (str/includes? landing-head "Faster language learning, built on a modern foundation."))
      (is (str/includes? landing-head "/assets/example.js"))
      (is (str/includes? study-head "https://lexibench.com/study"))
      (is (not (str/includes? profile-head ":property \"og:url\""))))))

(ns app.lemma-service.interface-test
  (:require [ai.obney.grain.code-agent-tools.interface :as tools]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.datastar.ui :as ui]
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
                                               :map-size (* 32 1024 1024)}))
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
                     :patterns [{:polish "wracam do domu" :english "I'm going home"}]}]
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
    (is (= 26 (count entries)))
    (is (:valid? verdict) (pr-str (:errors verdict)))
    (is (= #{:masculine-personal :masculine-animate :masculine-inanimate :feminine :neuter}
           noun-genders))
    (is (every? #(m/validate s/profile-payload %) entries))
    (is (every? (fn [{:keys [slug lemma connections]}]
                  (every? (fn [{:keys [target-slug target-lemma]}]
                            (and (not= slug target-slug)
                                 (not= slug (lemmas/lemma->slug target-lemma))
                                 (not= (lemmas/lemma->slug lemma) (lemmas/lemma->slug target-lemma))))
                          connections))
                entries))
    (is (not (str/includes? (str/lower-case (pr-str (get by-slug "jak"))) "yak")))
    (testing "optional pitfall accepts nil and non-nil"
      (is (m/validate s/profile-payload (sample-profile {:pitfall nil})))
      (is (m/validate s/profile-payload (sample-profile {:pitfall "Remember locative 'w domu'."}))))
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
        (is (true? ((get-in @qp/query-registry* [:lemma/glance :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/catalogue-page :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/profile-page :authorized?]) {})))
        (is (true? ((get-in @qp/query-registry* [:lemma/glance-panel :authorized?]) {})))))))

(deftest operator-catalogue-refresh-retires-removed-slugs
  (with-context
    (fn [ctx]
      (let [first-load (lemmas/ensure-seed-catalogue! ctx)]
        (is (= 26 (:published first-load)))
        (is (= 0 (:retired first-load)))
        (is (= 26 (count (lemmas/active-slugs ctx)))))

      (let [second-seed (lemmas/ensure-seed-catalogue! ctx)]
        (is (= 0 (:published second-seed)))
        (is (= 26 (:total second-seed))))

      (let [refresh (lemmas/import-catalogue! ctx [(sample-profile {:slug "dom" :lemma "dom" :rank 1})])]
        (is (= 1 (:published refresh)))
        (is (= 26 (:retired refresh)))
        (is (= ["dom"] (lemmas/active-slugs ctx)))))))

;; --- Learner Browse and Search Ranking ---

(deftest ranked-browse-and-multi-match-lookup
  (with-context
    (fn [ctx]
      (lemmas/ensure-seed-catalogue! ctx)

      (testing "browse orders active lemmas by ascending everyday frequency rank with pagination"
        (let [page1 (:query/result (run-query ctx :lemma/browse {:page 1 :limit 5}))
              page2 (:query/result (run-query ctx :lemma/browse {:page 2 :limit 5}))]
          (is (= 26 (:total page1)))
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

;; --- Cross-Lemma Live Resolution & Contextual Glance ---

(deftest live-cross-lemma-connection-resolution
  (with-context
    (fn [ctx]
      (lemmas/ensure-seed-catalogue! ctx)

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
                glance-hiccup (:datastar/hiccup (run-query ctx :lemma/glance-panel
                                                           {:slug "legacy-dom"
                                                            :expanded true
                                                            :back-slug "legacy-dom"}))
                self-link-targets (fn [hiccup]
                                    (->> (tree-seq coll? seq hiccup)
                                         (filter map?)
                                         (filter #(= "legacy-dom" (:data-connection-link-target %)))))]
            (is (every? #(and (false? (:in-catalogue %)) (nil? (:target-slug %)))
                        (:connections resolved)))
            (is (empty? (self-link-targets page-hiccup)))
            (is (empty? (self-link-targets glance-hiccup)))
            (is (not (str/includes? (pr-str page-hiccup) "Outside catalogue")))
            (is (not (str/includes? (pr-str glance-hiccup) "lemma-glance-back"))))))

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
                                    :patterns [{:polish "Co robisz?" :english "What are you doing?"}]}]
                          :grammar {:verb-aspect :imperfective
                                    :aspect-partner "zrobić (perfective)"}
                          :surface-forms [{:form "robić" :frequency 28000 :label "to do / make (infinitive)"}]}))
        (let [zrobic (lemmas/profile ctx "zrobić")
              robic-conn (first (filter #(= "robić" (:target-lemma %)) (:connections zrobic)))]
          (is (true? (:in-catalogue robic-conn)))
          (is (= "robić" (:target-slug robic-conn))))))))

(deftest contextual-glance-queries-and-reusable-components
  (with-context
    (fn [ctx]
      (lemmas/ensure-seed-catalogue! ctx)

      (testing "glance data query returns compact summary for active lemmas and not-found for unknown or retired slugs"
        (let [res (:query/result (run-query ctx :lemma/glance {:slug "wziąć"}))
              missing (run-query ctx :lemma/glance {:slug "robić"})]
          (is (= "wziąć" (:lemma res)))
          (is (= 47 (:rank res)))
          (is (= :verb (:primary-pos res)))
          (is (str/includes? (:grammar-cue res) "Perfective verb"))
          (is (<= 1 (count (:top-forms res)) 4))
          (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category missing)))))

      (testing "glance-panel Datastar fragment renders compact, expanded and unavailable states"
        (let [compact (run-query ctx :lemma/glance-panel {:slug "wziąć" :expanded false :return-to "/study/deck-1"})
              expanded (run-query ctx :lemma/glance-panel {:slug "wziąć" :expanded true :return-to "/study/deck-1" :back-slug "brać"})
              unavailable (run-query ctx :lemma/glance-panel {:slug "robić"})]
          (is (= :div#lemma-glance-panel (first (:datastar/hiccup compact))))
          (is (= "glance" (get-in compact [:datastar/hiccup 1 :data-glance-mode])))
          (is (= :div#lemma-glance-panel (first (:datastar/hiccup expanded))))
          (is (= "full" (get-in expanded [:datastar/hiccup 1 :data-glance-mode])))
          (is (= :div#lemma-glance-panel (first (:datastar/hiccup unavailable))))
          (is (= "unavailable" (get-in unavailable [:datastar/hiccup 1 :data-glance-mode])))))

      (testing "profile-page accepts safe relative return-to paths and ignores external URLs"
        (let [safe-view (run-query ctx :lemma/profile-page {:slug "wziąć" :return-to "/study/session-1"})
              unsafe-http (run-query ctx :lemma/profile-page {:slug "wziąć" :return-to "https://evil.example/phish"})
              unsafe-proto (run-query ctx :lemma/profile-page {:slug "wziąć" :return-to "//evil.example/phish"})]
          (is (= "/study/session-1" (get-in safe-view [:query/result :return-to])))
          (is (nil? (get-in unsafe-http [:query/result :return-to])))
          (is (nil? (get-in unsafe-proto [:query/result :return-to])))))

      (testing "reusable contextual glance dialog and trigger compile through ui/hiccup and reject invalid IDs"
        (let [compiled (ui/hiccup
                        [:section
                         (lemmas/contextual-glance-trigger {:slug "wziąć" :label "Peek wziąć" :return-to "/study"})
                         (lemmas/contextual-glance-dialog)]
                        {:query-registry @qp/query-registry*})]
          (is (= :section (first compiled)))
          (is (thrown? clojure.lang.ExceptionInfo
                       (lemmas/contextual-glance-dialog {:dialog-id "bad id; alert(1)"})))
          (is (thrown? clojure.lang.ExceptionInfo
                       (lemmas/contextual-glance-trigger {:slug "wziąć" :dialog-id "bad'id"}))))))))

(ns app.hosting-backup-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :as sh]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [config.core :as config]
            [app.jwt.interface :as jwt]
            [app.lemma-service.interface :as lemmas]
            [app.user-service.interface :as users]
            [app.web-api.core :as app])
  (:import [java.net URI]
           [java.net.http HttpClient HttpClient$Redirect HttpRequest HttpResponse$BodyHandlers]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]))

(defn- http-get [port path headers]
  (let [client (-> (HttpClient/newBuilder)
                   (.followRedirects HttpClient$Redirect/NEVER)
                   .build)
        builder (-> (HttpRequest/newBuilder (URI/create (str "http://127.0.0.1:" port path)))
                    (.timeout (Duration/ofSeconds 5))
                    .GET)
        _ (doseq [[k v] headers]
            (.header builder k v))
        response (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response)
     :headers (into {} (map (fn [[k vs]] [(str/lower-case k) (vec vs)])) (.map (.headers response)))
     :body (.body response)}))

(defn- first-header [response header-name]
  (first (get-in response [:headers (str/lower-case header-name)])))

(defn- has-meta? [html attr-name attr-val content-val]
  (or (str/includes? html (str attr-name "=\"" attr-val "\" content=\"" content-val "\""))
      (str/includes? html (str "content=\"" content-val "\" " attr-name "=\"" attr-val "\""))))

(defn- delete-tree! [dir]
  (when (and dir (.exists (io/file dir)))
    (doseq [file (reverse (file-seq (io/file dir)))]
      (io/delete-file file))))

(defn- run-backup-cli [& args]
  (apply sh/sh "bb" "scripts/sqlite_backup.bb" args))

(defn- parse-edn-output [out]
  (edn/read-string (str/trim out)))

(deftest online-backup-verify-and-restore-preserves-learner-state
  (let [root (.toFile (Files/createTempDirectory "grain-hosting-backup-" (make-array FileAttribute 0)))
        live-db (str (io/file root "live" "events.sqlite"))
        backup-dir (str (io/file root "backups"))
        restored-db (str (io/file root "restored" "events.sqlite"))
        base-opts {:webserver/http-port 0
                   :webserver/http-host "127.0.0.1"
                   :env "dev"
                   :nrepl-port nil
                   :auth/signing-secret "test-signing-secret-at-least-32-characters-long"
                   :event-store-conn/type :sqlite}
        live-system (app/start (config/load-env (assoc base-opts :event-store-conn/database-file live-db)))]
    (try
      (let [ctx (::app/context live-system)
            _ (lemmas/ensure-seed-catalogue! ctx lemmas/representative-catalogue-resource)
            live-slug-count (count (lemmas/active-slugs ctx))
            otp (users/start-email-otp! ctx "backup-learner@example.org" nil "/study")
            verified (users/verify-email-otp! ctx (:challenge-token otp) (:dev-code otp))
            claims (users/session ctx (:session-token verified))
            user-id (:user-id claims)
            authed-ctx (assoc ctx :auth-claims claims)
            reviewed (lemmas/review-study-card! authed-ctx "być" :good :pl-to-en)
            _ (is (not (:cognitect.anomalies/category reviewed)))
            marked (lemmas/set-known-lemma! authed-ctx "mieć" true)
            _ (is (not (:cognitect.anomalies/category marked)))
            noted (lemmas/set-personal-note! authed-ctx "być" "Remember irregular present tense")
            _ (is (not (:cognitect.anomalies/category noted)))
            settings-res (lemmas/update-study-settings! authed-ctx {:request-retention 0.88
                                                                    :maximum-interval 180
                                                                    :recall-direction :both
                                                                    :timezone "Europe/Warsaw"
                                                                    :daily-new-limit 15})
            _ (is (not (:cognitect.anomalies/category settings-res)))]

        (testing "online snapshot succeeds while Grain SQLite WAL event store is live"
          (let [{:keys [exit out err]} (run-backup-cli "snapshot" live-db backup-dir)]
            (is (zero? exit) (str out err))
            (let [{:keys [status archive sha256-file events integrity]} (parse-edn-output out)]
              (is (= :ok status))
              (is (= "ok" integrity))
              (is (pos? events))
              (is (.exists (io/file archive)))
              (is (.exists (io/file sha256-file)))

              (testing "verify succeeds on intact archive and detects checksum tampering"
                (let [verify-ok (run-backup-cli "verify" archive)]
                  (is (zero? (:exit verify-ok)) (str (:out verify-ok) (:err verify-ok)))
                  (is (= events (:events (parse-edn-output (:out verify-ok))))))
                (let [orig-sha (slurp sha256-file)]
                  (try
                    (spit sha256-file "0000000000000000000000000000000000000000000000000000000000000000  tampered\n")
                    (let [verify-bad (run-backup-cli "verify" archive)]
                      (is (pos? (:exit verify-bad)))
                      (is (str/includes? (:err verify-bad) "checksum mismatch")))
                    (finally
                      (spit sha256-file orig-sha)))))

              (testing "restore refuses overwrite without --force and restores cleanly into a fresh volume"
                (let [restore-res (run-backup-cli "restore" archive restored-db)]
                  (is (zero? (:exit restore-res)) (str (:out restore-res) (:err restore-res)))
                  (is (= :ok (:status (parse-edn-output (:out restore-res))))))
                (let [no-force (run-backup-cli "restore" archive restored-db)]
                  (is (pos? (:exit no-force)))
                  (is (str/includes? (:err no-force) "--force")))
                (let [with-force (run-backup-cli "restore" archive restored-db "--force")]
                  (is (zero? (:exit with-force)) (str (:out with-force) (:err with-force)))))

              (testing "booting Grain against the restored store preserves accounts, schedules, Known Lemmas, Personal Notes, settings, and catalogue"
                (let [restored-system (app/start (config/load-env (assoc base-opts :event-store-conn/database-file restored-db)))]
                  (try
                    (let [rctx (::app/context restored-system)
                          schedule (lemmas/study-schedule rctx user-id "być" :pl-to-en)
                          settings (lemmas/learner-study-settings rctx user-id)]
                      (is (= live-slug-count (count (lemmas/active-slugs rctx))))
                      (is (= :learning (:state schedule)))
                      (is (= 1 (:reps schedule)))
                      (is (true? (lemmas/known-lemma? rctx user-id "mieć")))
                      (is (= "Remember irregular present tense"
                             (lemmas/personal-note rctx user-id "być")))
                      (is (= "Europe/Warsaw" (:timezone settings)))
                      (is (= 15 (:daily-new-limit settings)))
                      (is (= :both (:recall-direction settings)))
                      (is (= user-id (:user-id (users/session rctx (:session-token verified))))))
                    (finally
                      (app/stop restored-system)))))))))
      (finally
        (app/stop live-system)
        (delete-tree! root)))))

(deftest deployment-artifacts-syntax-and-guardrails
  (testing "shell entrypoint passes POSIX sh -n syntax check"
    (let [{:keys [exit err]} (sh/sh "sh" "-n" "deploy/entrypoint.sh")]
      (is (zero? exit) err)))

  (testing "Fly.io, Litestream, ADR 0012, and deployment cutover runbook specify concrete Lexibench production settings"
    (let [fly-toml (slurp "fly.toml")
          litestream-yml (slurp "deploy/litestream.yml")
          dockerfile (slurp "Dockerfile")
          deployment-md (slurp "docs/deployment.md")
          adr-0012 (slurp "docs/adr/0012-lexibench-domain-cutover-and-branding.md")]
      (is (str/includes? fly-toml "app = \"lexibench\""))
      (is (not (str/includes? fly-toml "grain-polish-study")))
      (is (str/includes? fly-toml "primary_region = \"fra\""))
      (is (str/includes? fly-toml "memory = \"2gb\""))
      (is (str/includes? fly-toml "auto_stop_machines = \"off\""))
      (is (str/includes? fly-toml "min_machines_running = 1"))
      (is (str/includes? fly-toml "source = \"lexibench_data\""))
      (is (str/includes? fly-toml "destination = \"/data\""))
      (is (str/includes? fly-toml "path = \"/healthcheck\""))
      (is (str/includes? fly-toml "CATALOGUE__AUTO_SEED = \"true\""))
      (is (str/includes? fly-toml "BACKUP_S3_PATH = \"lexibench/events.sqlite\""))
      (is (str/includes? fly-toml "soft_limit = 400"))
      (is (str/includes? fly-toml "hard_limit = 500"))
      (is (str/includes? litestream-yml "path: /data/events.sqlite"))
      (is (str/includes? litestream-yml "lexibench/events.sqlite"))
      (is (str/includes? litestream-yml "snapshot-interval: 24h"))
      (is (str/includes? litestream-yml "retention: 720h"))
      (is (str/includes? dockerfile "clojure -T:build uber"))
      (is (str/includes? dockerfile "litestream/litestream:"))
      (doseq [needle ["lexibench.com"
                      "www.lexibench.com"
                      "test.lexibench.com"
                      "lexibench-backups"
                      "d55b062637980b94f707f6fb05281a88"
                      "Me@jamiep.org"
                      "X-Robots-Tag"
                      "noindex, nofollow"
                      "https://lexibench.com/auth/oauth/google/callback"
                      "64.29.17.1"
                      "216.198.79.1"
                      "lexibench-app"
                      "CF_API_TOKEN"
                      "Name.com"
                      "0012-lexibench-domain-cutover-and-branding.md"]]
        (is (str/includes? deployment-md needle) (str "docs/deployment.md missing " needle)))
      (doseq [stale ["grain-polish-study" "app.example.com" "grain-polish-backups"]]
        (is (not (str/includes? deployment-md stale)) (str "docs/deployment.md still contains placeholder " stale)))
      (doseq [needle ["Faster language learning, built on a modern foundation."
                      "lexibench.com"
                      "www.lexibench.com"
                      "test.lexibench.com"
                      "d55b062637980b94f707f6fb05281a88"
                      "X-Robots-Tag: noindex, nofollow"
                      "#36"
                      "64.29.17.1"
                      "216.198.79.1"]]
        (is (str/includes? adr-0012 needle) (str "ADR 0012 missing " needle))))))

(deftest lexibench-http-branding-metadata-and-favicon-caching
  (let [root (.toFile (Files/createTempDirectory "lexibench-http-branding-" (make-array FileAttribute 0)))
        opts (config/load-env {:webserver/http-port 0
                               :webserver/http-host "127.0.0.1"
                               :env "dev"
                               :nrepl-port nil
                               :auth/signing-secret "test-signing-secret-at-least-32-characters-long"
                               :event-store-conn/type :sqlite
                               :event-store-conn/database-file (str (io/file root "events.sqlite"))})
        system (app/start opts)]
    (try
      (let [ctx (::app/context system)
            jetty (get-in system [::app/http :ai.obney.grain.webserver.core/server :io.pedestal.http/server])
            port (.getLocalPort (first (.getConnectors jetty)))
            otp (users/start-email-otp! ctx "branding-learner@example.org" nil "/study")
            verified (users/verify-email-otp! ctx (:challenge-token otp) (:dev-code otp))
            claims (users/session ctx (:session-token verified))
            now-sec (long (/ (System/currentTimeMillis) 1000))
            refresh-due-token (jwt/sign (:auth/secret ctx) "session"
                                        {:tenant-id (str (:tenant-id ctx))
                                         :user-id (str (:user-id claims))
                                         :email (:email claims)
                                         :version 0
                                         :iat (- now-sec (* 2 86400))}
                                        (+ now-sec (* 28 86400)))
            cookie-headers {"Cookie" (str "auth-token=" refresh-due-token)}]
        (testing "all public and authenticated HTML routes serve Lexibench titles, lang=en, favicon links, and Open Graph metadata"
          (doseq [[path hdrs expected-title expected-og-url]
                  [["/" {} "Lexibench — Faster language learning, built on a modern foundation." "https://lexibench.com/"]
                   ["/study" {} "Study Polish — Lexibench" "https://lexibench.com/study"]
                   ["/reference" {} "Polish Lemma Reference — Lexibench" "https://lexibench.com/reference"]
                   ["/lemmas/by%C4%87" {} "Polish Lemma Profile — Lexibench" nil]
                   ["/inflections" {} "Polish Inflection Guide — Lexibench" "https://lexibench.com/inflections"]
                   ["/glossary" {} "Polish Learner Glossary — Lexibench" "https://lexibench.com/glossary"]
                   ["/auth/sign-in" {} "Sign in — Lexibench" "https://lexibench.com/auth/sign-in"]
                   ["/auth/account" cookie-headers "Account — Lexibench" nil]
                   ["/auth/account-deleted" {} "Account deleted — Lexibench" nil]]]
            (let [resp (http-get port path hdrs)
                  body (:body resp)]
              (is (= 200 (:status resp)) path)
              (is (= "no-store" (first-header resp "cache-control")) path)
              (is (str/includes? body "lang=\"en\"") path)
              (is (str/includes? body (str "<title>" expected-title "</title>")) path)
              (is (str/includes? body "/assets/favicon.svg") path)
              (is (str/includes? body "/favicon.ico") path)
              (is (str/includes? body "name=\"description\"") path)
              (is (has-meta? body "property" "og:site_name" "Lexibench") path)
              (is (has-meta? body "property" "og:type" "website") path)
              (is (has-meta? body "property" "og:image" "https://lexibench.com/assets/lexibench-og.png") path)
              (is (has-meta? body "name" "twitter:card" "summary_large_image") path)
              (when expected-og-url
                (is (has-meta? body "property" "og:url" expected-og-url) path)))))

        (testing "favicon and Open Graph image assets are publicly cacheable without leaking Set-Cookie"
          (doseq [path ["/assets/favicon.svg" "/favicon.ico" "/assets/lexibench-og.png"]]
            (let [resp (http-get port path cookie-headers)]
              (is (= 200 (:status resp)) path)
              (is (= "public, max-age=300, s-maxage=86400, stale-while-revalidate=86400"
                     (first-header resp "cache-control"))
                  path)
              (is (nil? (first-header resp "set-cookie")) path)))))
      (finally
        (app/stop system)
        (delete-tree! root)))))

FROM clojure:temurin-21-tools-deps-bookworm-slim AS builder

RUN apt-get update \
 && apt-get install -y --no-install-recommends git ca-certificates \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /workspace

COPY deps.edn workspace.edn ./
COPY projects/app/deps.edn projects/app/deps.edn
COPY bases/web-api/deps.edn bases/web-api/deps.edn
COPY components/auth-provider/deps.edn components/auth-provider/deps.edn
COPY components/auth-provider-local/deps.edn components/auth-provider-local/deps.edn
COPY components/auth-provider-stytch/deps.edn components/auth-provider-stytch/deps.edn
COPY components/jwt/deps.edn components/jwt/deps.edn
COPY components/lemma-service/deps.edn components/lemma-service/deps.edn
COPY components/status-service/deps.edn components/status-service/deps.edn
COPY components/ui-agent/deps.edn components/ui-agent/deps.edn
COPY components/ui-agent-sdk/deps.edn components/ui-agent-sdk/deps.edn
COPY components/user-service/deps.edn components/user-service/deps.edn

RUN cd projects/app && clojure -P && clojure -P -T:build

COPY bases bases
COPY components components
COPY projects/app/build.clj projects/app/build.clj

RUN cd projects/app && clojure -T:build uber

FROM litestream/litestream:0.3.13 AS litestream

FROM eclipse-temurin:21-jre-jammy AS runtime

RUN apt-get update \
 && apt-get install -y --no-install-recommends sqlite3 ca-certificates curl \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY --from=litestream /usr/local/bin/litestream /usr/local/bin/litestream
COPY --from=builder /workspace/projects/app/target/app.jar /app/app.jar
COPY deploy/litestream.yml /app/litestream.yml
COPY deploy/entrypoint.sh /app/entrypoint.sh

RUN chmod +x /app/entrypoint.sh && mkdir -p /data

ENV ENV=production \
    WEBSERVER__HTTP_HOST=0.0.0.0 \
    WEBSERVER__HTTP_PORT=8080 \
    EVENT_STORE_CONN__TYPE=sqlite \
    EVENT_STORE_CONN__DATABASE_FILE=/data/events.sqlite \
    CACHE_MAP_SIZE_MB=256 \
    CATALOGUE__AUTO_SEED=true

EXPOSE 8080

ENTRYPOINT ["/app/entrypoint.sh"]

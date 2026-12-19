# Deploy to Fly.io (EU) behind Cloudflare Free

This guide covers deploying the application as a single always-on EU Fly.io machine (~2 GB RAM, ~$13–$15/month baseline) with persistent SQLite storage, automated off-box backups to Cloudflare R2 via Litestream, production Stytch Consumer Auth, and Cloudflare Free edge caching.

For the architectural trade-offs behind this setup, see [ADR 0011](adr/0011-single-eu-fly-hosting-with-cloudflare-edge-caching.md).

## 1. Cost & Resource Baseline

| Layer | Configuration | Estimated Monthly Cost |
| --- | --- | --- |
| Compute (Fly.io EU) | 1× always-on `shared-cpu-2x`, 2 GB RAM (`fra` Frankfurt, or `ams` / `lhr`) | ~$11.40 |
| Persistent volume (Fly.io) | 3 GB `grain_data` mounted at `/data` (`snapshot_retention = 14`) | ~$0.45 |
| Off-box backups (Cloudflare R2) | Litestream WAL replication + 24h snapshots, 30-day retention (10 GB free tier, $0 egress) | $0 |
| CDN / TLS / DDoS (Cloudflare Free) | Proxied custom HTTPS domain + edge caching for `/assets/*` and `/lemmas/*/audio` | $0 |
| Authentication (Stytch Consumer Auth) | Google OAuth + Email 6-digit OTP (up to 10,000 MAU free tier) | $0 |
| **Total baseline** | | **~$12–$15/mo** |

JVM memory is bounded inside the 2 GB container (`-Xms256m -Xmx1024m -XX:MaxMetaspaceSize=256m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError`), leaving headroom for SQLite, LMDB (`/tmp` disposable read-model cache with `CACHE_MAP_SIZE_MB=256`), Litestream (~20–40 MB), and OS page cache.

## 2. Prerequisites

- [Fly CLI (`flyctl`)](https://fly.io/docs/flyctl/install/) authenticated with `fly auth login`
- A custom domain managed in **Cloudflare Free**
- A **Cloudflare R2** bucket (for example `grain-polish-backups`) and an R2 S3 API token with **Object Read & Write** permission scoped to that bucket
- A **Stytch Consumer Auth** live project with **Google OAuth** and **Email OTP** enabled

## 3. Provision Fly.io App, Persistent Volume & Secrets

1. Choose your unique Fly app name and update `app = "..."` (and `primary_region` if you prefer `ams` or `lhr` over `fra`) in [fly.toml](../fly.toml).
2. Create the Fly app and its persistent EU volume:

```sh
fly apps create grain-polish-study
fly volumes create grain_data --region fra --size 3 --snapshot-retention 14
```

3. Generate a random signing secret (at least 32 characters) and store all production secrets outside Git via `fly secrets set`:

```sh
SIGNING_SECRET="$(openssl rand -base64 48)"

fly secrets set \
  AUTH__PUBLIC_ORIGIN="https://app.example.com" \
  AUTH__SIGNING_SECRET="${SIGNING_SECRET}" \
  STYTCH__PROJECT_ID="project-live-..." \
  STYTCH__SECRET="secret-live-..." \
  STYTCH__PUBLIC_TOKEN="public-token-live-..." \
  BACKUP_S3_BUCKET="grain-polish-backups" \
  BACKUP_S3_ENDPOINT="https://<cloudflare-account-id>.r2.cloudflarestorage.com" \
  LITESTREAM_ACCESS_KEY_ID="<r2-access-key-id>" \
  LITESTREAM_SECRET_ACCESS_KEY="<r2-secret-access-key>"
```

> Never commit production secrets or `.env` files to Git. Non-secret defaults (`ENV=production`, `WEBSERVER__HTTP_HOST=0.0.0.0`, `CATALOGUE__AUTO_SEED=true`, `STYTCH__BASE_URL=https://api.stytch.com`) live in [fly.toml](../fly.toml).

## 4. Configure Production Stytch Consumer Auth

In your Stytch Live Dashboard:

1. Under **Redirect URLs**, allowlist `https://<your-domain>/auth/oauth/google/callback` for **Login** and **Signup**.
2. Enable **Google OAuth** (with your production Google OAuth client credentials) and **Email OTP** (6-digit codes).
3. Verify `AUTH__PUBLIC_ORIGIN` matches your exact custom HTTPS origin without a trailing slash (`https://<your-domain>`). Because `auth-config` derives both the OAuth callback URL and the `Secure` cookie flag from `AUTH__PUBLIC_ORIGIN`, HTTPS cookies and OAuth redirects work reliably behind Fly Proxy and Cloudflare TLS termination.

## 5. Configure Custom Domain & Cloudflare Free

### DNS & TLS

1. Allocate Fly IP addresses (shared IPv4 is free; IPv6 is free) and register your custom hostname on Fly:

```sh
fly ips allocate-v4 --shared
fly ips allocate-v6
fly certs add app.example.com
fly certs show app.example.com
```

2. In Cloudflare DNS, add the `A`/`AAAA` (or `CNAME`) records pointing to Fly.io with the **orange cloud (Proxied)** enabled.
3. Wait until `fly certs show app.example.com` reports the Fly origin certificate as issued.
4. In Cloudflare **SSL/TLS → Overview**, set encryption mode to **Full (strict)** and enable **Always Use HTTPS** under **SSL/TLS → Edge Certificates**.

### Cloudflare Free Edge Caching Rules

Cloudflare Free does not cache `.wav` or extensionless `/lemmas/:slug/audio` paths by default. Create two **Caching → Cache Rules** (Cloudflare Free includes 10 rules):

1. **Cache Pronunciation Clips (`/lemmas/*/audio`)**
   - **When incoming requests match:** `URI Path` *wildcard* `/lemmas/*/audio` (or expression `(starts_with(http.request.uri.path, "/lemmas/") and ends_with(http.request.uri.path, "/audio"))`)
   - **Cache eligibility:** *Eligible for cache*
   - **Edge TTL:** *Use cache-control header if present, bypass cache if not*
   - **Browser TTL:** *Respect origin TTL*
   - **Cache Key:** *Ignore query string*
   - **Why it is safe:** The application excludes `/lemmas/:slug/audio` from session middleware so responses never emit `Set-Cookie`. Active clips send `Cache-Control: public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400`, strong `ETag`, and `Accept-Ranges: bytes`; unknown or retired slugs return `404` with `Cache-Control: no-store`.

2. **Cache Static UI Scripts (`/assets/*`)**
   - **When incoming requests match:** `URI Path` *starts with* `/assets/`
   - **Cache eligibility:** *Eligible for cache*
   - **Edge TTL:** *Use cache-control header if present, bypass cache if not*
   - **Browser TTL:** *Respect origin TTL*
   - **Why it is safe:** Versioned/content-hashed bundles (`datastar-rocket-1.0.5.js`, `starbase-*-<hash>.js`, `ui-sdk-*.js`) emit `Cache-Control: public, max-age=31536000, immutable`; unversioned app scripts emit `Cache-Control: public, max-age=300, s-maxage=86400, stale-while-revalidate=86400`.

### Keep Live Datastar SSE Streams Unbuffered

All live pages (`/`, `/study`, `/reference`, `/lemmas/:slug`, `/inflections`, `/glossary`) use persistent Server-Sent Events (`text/event-stream`) with 10-second Datastar heartbeats (well below Cloudflare's 100-second idle timeout). The application emits:

- `Cache-Control: no-cache, no-store, no-transform` and `X-Accel-Buffering: no` on all `text/event-stream` responses
- `Cache-Control: no-store` on all HTML pages, redirects, `/auth/*`, `/actions`, `/query`, `/command`, and `/healthcheck`

In the Cloudflare Dashboard:

- **Disable Rocket Loader** (**Speed → Optimization → Content Optimization**), which breaks ES module scripts and Datastar initialization.
- Leave **Caching** on dynamic HTML routes at default (Cloudflare respects `Cache-Control: no-store` and never caches responses with `no-store`).
- After deploying updates to unversioned `/assets/*.js` files—or after retiring a Lemma Profile whose Pronunciation Clip was cached—run **Caching → Configuration → Purge Cache** (or purge specific URLs) if immediate global edge invalidation is needed.

## 6. Build, Local Container Test & Deploy

### Verify the Uberjar & Container Locally

Build and run the exact production container locally (with `ENV=dev` and `BACKUP_MODE=disabled` so no cloud secrets are needed):

```sh
docker build -t grain-polish-study:local .
docker run --rm -p 8080:8080 \
  -e ENV=dev \
  -e BACKUP_MODE=disabled \
  -e AUTH__PUBLIC_ORIGIN=http://127.0.0.1:8080 \
  -e CATALOGUE__AUTO_SEED=true \
  grain-polish-study:local
```

Verify healthcheck and headers locally:

```sh
curl -fsSI http://127.0.0.1:8080/healthcheck
curl -fsSI http://127.0.0.1:8080/assets/datastar-rocket-1.0.5.js
curl -fsSI http://127.0.0.1:8080/lemmas/nie/audio
```

### Deploy to Fly.io

```sh
fly deploy
fly status
fly logs
```

On the very first boot against an empty `/data` volume, `CATALOGUE__AUTO_SEED=true` idempotently seeds the 1,000-lemma Polish catalogue before `/healthcheck` begins serving `200 OK`. Subsequent deploys detect the existing catalogue and start immediately without duplicating profiles.

Because `[deploy] strategy = "immediate"` runs a single machine attached to the persistent volume, deploys trigger a clean `SIGTERM` shutdown (stopping Jetty, draining SQLite writes, and flushing Litestream WAL frames to R2) followed by a brief few-second reconnect.

## 7. Launch Smoke-Test Checklist

Run these checks against your live custom HTTPS domain (`DOMAIN=https://app.example.com`):

1. **Health & TLS:**
   - `curl -fsSI "${DOMAIN}/healthcheck"` returns `200`, `Cache-Control: no-store`, and no `Set-Cookie`.
2. **Root `/` & Landing Experience:**
   - Visiting `${DOMAIN}/` signed out renders the public landing page with the KWJP100 cumulative coverage graph and Study Preview / Sign In CTAs (`Cache-Control: no-store`).
   - Visiting `${DOMAIN}/` while signed in redirects (`302`, `Cache-Control: no-store`) directly to `/study`.
3. **Edge-Cached Static Assets & Pronunciation Clips:**
   - `curl -fsSI "${DOMAIN}/assets/datastar-rocket-1.0.5.js"` returns `Cache-Control: public, max-age=31536000, immutable` and `CF-Cache-Status: HIT` on repeat requests.
   - `curl -fsSI "${DOMAIN}/lemmas/nie/audio"` returns `Content-Type: audio/wav`, `Accept-Ranges: bytes`, `ETag`, `Cache-Control: public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400`, no `Set-Cookie`, and `CF-Cache-Status: HIT` on repeat requests.
   - Byte-range playback works: `curl -fsSI -H "Range: bytes=0-15" "${DOMAIN}/lemmas/nie/audio"` returns `206 Partial Content`.
   - Unknown slug is not cached: `curl -sSI "${DOMAIN}/lemmas/does-not-exist/audio"` returns `404` with `Cache-Control: no-store`.
4. **Unbuffered Live Study Stream:**
   - Open `${DOMAIN}/study` in a browser, flip and rate a Study Card, and verify instant live updates with zero browser console errors.
   - Confirm the SSE response carries `Content-Type: text/event-stream;charset=UTF-8`, `Cache-Control: no-cache, no-store, no-transform`, and `X-Accel-Buffering: no`.
5. **Production Stytch Sign-In & Durability:**
   - Complete **Google OAuth** and **Email 6-digit OTP** sign-in on `${DOMAIN}`, verify cookies are `HttpOnly; Secure; SameSite=Lax`, review a Study Card, save a Personal Note, and mark a Known Lemma.
   - Restart the Fly machine (`fly machine restart`) and confirm the Study Card schedule, Known Lemma, and Personal Note persist intact.

## 8. Off-Box Backups & Restore Verification Runbook

### How Automated Backups Work

- **Off-box continuous WAL + daily snapshots (primary):** [deploy/litestream.yml](../deploy/litestream.yml) runs Litestream alongside the JVM, streaming SQLite WAL changes to Cloudflare R2 every 60 seconds, capturing full snapshots every 24 hours, retaining 30 days (`720h`) of recovery history, and validating remote checksums every 24 hours.
- **On-Fly daily volume snapshots (secondary):** Fly Volumes retains 14 daily volume snapshots (`snapshot_retention = 14`).

### Verify Live Off-Box Backups

Inspect available off-box generations and snapshots from inside the Fly machine (or locally with your R2 credentials exported):

```sh
fly ssh console -C "litestream generations -config /app/litestream.yml /data/events.sqlite"
fly ssh console -C "litestream snapshots -config /app/litestream.yml /data/events.sqlite"
```

### Periodic Restore Verification Drill (Recommended Monthly)

Test a full restore into a temporary directory without touching production data:

```sh
mkdir -p /tmp/restore-drill
LITESTREAM_ACCESS_KEY_ID="<r2-key>" \
LITESTREAM_SECRET_ACCESS_KEY="<r2-secret>" \
BACKUP_S3_BUCKET="grain-polish-backups" \
BACKUP_S3_ENDPOINT="https://<cloudflare-account-id>.r2.cloudflarestorage.com" \
  litestream restore -config deploy/litestream.yml -o /tmp/restore-drill/events.sqlite /data/events.sqlite

bb scripts/sqlite_backup.bb verify /tmp/restore-drill/events.sqlite
```

`bb scripts/sqlite_backup.bb verify` checks `PRAGMA integrity_check = ok`, confirms all Grain event-store tables (`tenants`, `events`, `event_tags`), and prints the total event count and latest event timestamp.

You can also capture or restore standalone compressed `.sqlite.gz` + `.sha256` archives locally or via SSH at any time:

```sh
bb scripts/sqlite_backup.bb snapshot /data/events.sqlite /tmp/manual-backups
bb scripts/sqlite_backup.bb verify /tmp/manual-backups/events-*.sqlite.gz
bb scripts/sqlite_backup.bb restore /tmp/manual-backups/events-*.sqlite.gz /tmp/restored.sqlite
```

### Disaster Recovery: Restoring After Volume Loss

1. Provision a replacement Fly persistent volume in the same region:
   ```sh
   fly volumes create grain_data --region fra --size 3 --snapshot-retention 14
   ```
2. Temporarily enable one-shot restore on empty volume and deploy (or restore manually via `fly ssh console` before starting the JVM):
   ```sh
   fly secrets set BACKUP_AUTO_RESTORE=true
   fly deploy
   ```
   When `/data/events.sqlite` is absent on the fresh volume, [deploy/entrypoint.sh](../deploy/entrypoint.sh) runs `litestream restore -if-db-not-exists -if-replica-exists` from Cloudflare R2 before starting the JVM. Grain then rebuilds its disposable LMDB read models from the restored event log automatically before opening `/healthcheck`.
3. Verify restored event counts and learner progress, then disable auto-restore so intentional fresh starts are never silently overwritten:
   ```sh
   fly secrets unset BACKUP_AUTO_RESTORE
   ```

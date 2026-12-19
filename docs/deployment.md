# Deploy Lexibench to Fly.io (EU) & Cut Over `lexibench.com` on Cloudflare Free

This runbook covers provisioning and launching **Lexibench** (*"Faster language learning, built on a modern foundation."*) as a single always-on EU Fly.io machine (~2 GB RAM, ~$12–$15/month baseline) with persistent SQLite storage, automated off-box backups to Cloudflare R2 (`lexibench-backups`) via Litestream, fresh Stytch Consumer Auth Live + Google OAuth credentials branded as **Lexibench**, migrating `lexibench.com` DNS from Name.com to Cloudflare Free (`Me@jamiep.org`), re-homing the legacy Vercel site to non-indexed `https://test.lexibench.com`, and launching production on canonical `https://lexibench.com`.

For the architectural and product trade-offs behind this setup, see:
- [ADR 0011](adr/0011-single-eu-fly-hosting-with-cloudflare-edge-caching.md) (EU Fly.io hosting, persistent SQLite, Litestream R2 backups, and Cloudflare Free edge caching)
- [ADR 0012](adr/0012-lexibench-domain-cutover-and-branding.md) (`lexibench.com` canonical apex + `www` `301` redirect, Name.com → Cloudflare Free cutover, `test.lexibench.com` legacy Vercel re-homing, Lexibench branding, and deferring custom domain email to `#36`)

## Production Settings Summary

| Setting | Value |
| --- | --- |
| Canonical production URL | `https://lexibench.com` |
| Permanent `301` redirect | `https://www.lexibench.com/*` → `https://lexibench.com/$1` (preserving query string) |
| Legacy Vercel site URL | `https://test.lexibench.com` (Cloudflare-proxied, `X-Robots-Tag: noindex, nofollow`) |
| Fly.io EU app name | `lexibench` (fallback: `lexibench-app` if `lexibench` is globally taken) |
| Fly.io region & volume | `fra` (Frankfurt), 3 GB `lexibench_data` mounted at `/data` (`snapshot_retention = 14`) |
| Cloudflare account (DNS + R2) | `Me@jamiep.org` (`d55b062637980b94f707f6fb05281a88`) |
| Cloudflare R2 backup bucket | `lexibench-backups` (`https://d55b062637980b94f707f6fb05281a88.r2.cloudflarestorage.com`) |
| Stytch OAuth callback URL | `https://lexibench.com/auth/oauth/google/callback` |
| Prior Vercel apex `A` records (rollback) | `64.29.17.1`, `216.198.79.1` |

## 1. Cost & Resource Baseline

| Layer | Configuration | Estimated Monthly Cost |
| --- | --- | --- |
| Compute (Fly.io EU) | 1× always-on `shared-cpu-2x`, 2 GB RAM (`fra` Frankfurt) | ~$11.40 |
| Persistent volume (Fly.io) | 3 GB `lexibench_data` mounted at `/data` (`snapshot_retention = 14`) | ~$0.45 |
| Off-box backups (Cloudflare R2) | `lexibench-backups` in `Me@jamiep.org` account — Litestream WAL + 24h snapshots, 30-day retention (10 GB free tier, $0 egress) | $0 |
| CDN / TLS / DDoS (Cloudflare Free) | Proxied `lexibench.com`, `www` `301` redirect, `test.lexibench.com` `noindex`, edge caching for `/assets/*` and `/lemmas/*/audio` | $0 |
| Authentication (Stytch Consumer Auth) | Fresh Live project branded as **Lexibench** — Google OAuth + Email 6-digit OTP (up to 10,000 MAU free tier; default Stytch OTP sender) | $0 |
| **Total baseline** | | **~$12–$15/mo** |

JVM memory is bounded inside the 2 GB container (`-Xms256m -Xmx1024m -XX:MaxMetaspaceSize=256m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError`), leaving headroom for SQLite, LMDB (`/tmp` disposable read-model cache with `CACHE_MAP_SIZE_MB=256`), Litestream (~20–40 MB), and OS page cache.

## 2. Prerequisites

- [Fly CLI (`flyctl`)](https://fly.io/docs/flyctl/install/) authenticated with `fly auth login`
- Access to `Me@jamiep.org`’s **Cloudflare** account (`d55b062637980b94f707f6fb05281a88`) for **Cloudflare Free DNS** and **Cloudflare R2**
- Access to the **Name.com** registrar account managing `lexibench.com`
- Access to the legacy **Vercel** project currently serving `lexibench.com`
- Access to **Google Cloud Console** and **Stytch Dashboard** to configure fresh **Lexibench** Live OAuth + OTP credentials
- **Not required at launch:** Custom domain email (`MX`/`SPF`/`DKIM`, Cloudflare Email Routing, custom Stytch OTP sender domain — deferred to `#36`) and local Keychain / Wrangler DNS profiles.

## 3. Provision Fly.io EU App, Volume, Cloudflare R2 Bucket & Secrets

### 3.1 Create the Cloudflare R2 Backup Bucket

In `Me@jamiep.org`’s Cloudflare Dashboard (account ID `d55b062637980b94f707f6fb05281a88`):

1. Go to **R2 Object Storage → Create bucket** and create **`lexibench-backups`** (location: Western Europe / Automatic).
2. Go to **R2 Object Storage → Manage R2 API Tokens → Create API token**:
   - **Permissions:** *Object Read & Write*
   - **Specify bucket(s):** Apply only to `lexibench-backups`
3. Record the generated **Access Key ID** and **Secret Access Key**. The S3 API endpoint is:
   `https://d55b062637980b94f707f6fb05281a88.r2.cloudflarestorage.com`

### 3.2 Create the Fly.io EU App & Persistent Volume

1. Create the Fly app (if `lexibench` is already taken globally on Fly.io, fall back to `lexibench-app` and update `app = "lexibench-app"` in [fly.toml](../fly.toml)):

```sh
fly apps create lexibench
# Fallback if `lexibench` is taken globally:
# fly apps create lexibench-app
```

2. Create the 3 GB persistent EU volume in `fra`:

```sh
fly volumes create lexibench_data --region fra --size 3 --snapshot-retention 14
```

3. Allocate Fly's shared IPv4 (free) and IPv6 (free) addresses and request the Fly origin TLS certificate for `lexibench.com`:

```sh
fly ips allocate-v4 --shared
fly ips allocate-v6
fly ips list
fly certs add lexibench.com
fly certs show lexibench.com
```

Record the allocated IPv4 and IPv6 addresses (plus the `_acme-challenge.lexibench.com` CNAME target printed by `fly certs show lexibench.com` if you want Fly to validate TLS while Cloudflare Proxy is enabled).

## 4. Configure Fresh Stytch Live & Google OAuth Branded as Lexibench

Create fresh production credentials branded as **Lexibench** so learners see **Lexibench** on the Google consent screen and in Stytch 6-digit OTP emails:

### 4.1 Google Cloud OAuth Consent Screen & Client

1. In **Google Cloud Console**, open or create the production project for **Lexibench**.
2. Under **Google Auth Platform → Branding / OAuth consent screen**:
   - **App name:** `Lexibench`
   - **User support email & developer contact:** your operator email
   - **Authorized domain:** `lexibench.com`
   - **App home page:** `https://lexibench.com`
3. Under **Clients → Create OAuth client ID (Web application)**:
   - Name: `Lexibench Production (Stytch)`
   - **Authorized redirect URIs:** copy the exact **Live** Google OAuth callback URL shown in your Stytch Live Dashboard (`https://api.stytch.com/v1/public/oauth/google/callback` or the project-specific live URL Stytch provides).
4. Record the Google **Client ID** and **Client Secret**.

### 4.2 Stytch Consumer Auth Live Project

1. In the **Stytch Dashboard**, create a fresh **Consumer Authentication** project named **`Lexibench`** and switch to the **Live** environment.
2. Under **Configuration → Project settings / Email templates**, verify the application display name is **`Lexibench`**. (Keep Stytch's default OTP sender for launch; custom domain sender configuration is deferred to `#36`.)
3. Under **Authentication → OAuth → Google**, enable **Google** and paste your Google **Client ID** and **Client Secret**.
4. Under **Authentication → Email OTP**, ensure **6-digit Email OTP** is enabled.
5. Under **Redirect URLs**, allowlist the exact callback URL for both **Login** and **Signup**:
   - `https://lexibench.com/auth/oauth/google/callback`
6. From **API Keys (Live)**, copy `STYTCH__PROJECT_ID` (`project-live-...`), `STYTCH__SECRET` (`secret-live-...`), and `STYTCH__PUBLIC_TOKEN` (`public-token-live-...`).

### 4.3 Set Production Secrets on Fly.io

Generate a random signing secret (at least 32 characters) and store all production secrets outside Git via `fly secrets set`:

```sh
SIGNING_SECRET="$(openssl rand -base64 48)"

fly secrets set \
  AUTH__PUBLIC_ORIGIN="https://lexibench.com" \
  AUTH__SIGNING_SECRET="${SIGNING_SECRET}" \
  STYTCH__PROJECT_ID="project-live-..." \
  STYTCH__SECRET="secret-live-..." \
  STYTCH__PUBLIC_TOKEN="public-token-live-..." \
  BACKUP_S3_BUCKET="lexibench-backups" \
  BACKUP_S3_ENDPOINT="https://d55b062637980b94f707f6fb05281a88.r2.cloudflarestorage.com" \
  LITESTREAM_ACCESS_KEY_ID="<r2-access-key-id>" \
  LITESTREAM_SECRET_ACCESS_KEY="<r2-secret-access-key>"
```

> Never commit production secrets or `.env` files to Git. Non-secret defaults (`ENV=production`, `WEBSERVER__HTTP_HOST=0.0.0.0`, `CATALOGUE__AUTO_SEED=true`, `BACKUP_S3_PATH=lexibench/events.sqlite`, `STYTCH__BASE_URL=https://api.stytch.com`) live in [fly.toml](../fly.toml). Because `auth-config` derives both the OAuth callback URL (`https://lexibench.com/auth/oauth/google/callback`) and the `Secure` cookie flag from `AUTH__PUBLIC_ORIGIN`, HTTPS cookies and OAuth redirects work reliably behind Fly Proxy and Cloudflare TLS termination.

## 5. Migrate `lexibench.com` from Name.com to Cloudflare Free

1. Log in to **`Me@jamiep.org`’s Cloudflare Dashboard** (account `d55b062637980b94f707f6fb05281a88`) and click **Add a domain** → enter `lexibench.com` → choose the **Free** plan.
2. Review any auto-imported records and clean them up so the zone matches the target cutover records in Sections 6 and 7. Note the two assigned Cloudflare nameservers (for example `ada.ns.cloudflare.com` and `bob.ns.cloudflare.com`).
3. Log in to **Name.com**, open `lexibench.com` → **Nameservers**, remove the existing `ns*.name.com` nameservers, and enter the two Cloudflare nameservers.
   - This is a direct nameserver flip; expect a brief DNS propagation gap while resolvers pick up the new Cloudflare nameservers.
4. Confirm in the Cloudflare Dashboard (or via `dig +short NS lexibench.com`) that `lexibench.com` becomes **Active**.

## 6. Re-Home Legacy Vercel Site to `https://test.lexibench.com`

Keep the legacy Vercel site reachable at `https://test.lexibench.com` while blocking search engine indexing at Cloudflare edge:

1. In the legacy **Vercel** project → **Settings → Domains**:
   - Add **`test.lexibench.com`** and note Vercel's exact CNAME target (typically `cname.vercel-dns.com` or a project-specific `*.vercel-dns-017.com` target).
   - Once you are ready to point apex `lexibench.com` to Fly.io, remove `lexibench.com` and `www.lexibench.com` from the Vercel project so Vercel stops trying to renew apex certificates.
2. In **Cloudflare DNS → Records**, add the `test` record initially as **DNS only (grey cloud)** so Vercel can complete HTTP-01 domain validation and issue its initial TLS certificate without proxy interference:
   - **Type:** `CNAME`
   - **Name:** `test`
   - **Target:** `<vercel-cname-target>` (e.g. `cname.vercel-dns.com`)
   - **Proxy status:** **DNS only (grey cloud)**
3. Wait until Vercel reports `test.lexibench.com` as **Valid Configuration** and `curl -fsSI https://test.lexibench.com` succeeds with a valid Vercel TLS certificate.
4. Return to **Cloudflare DNS → Records** and toggle `test` to **Proxied (orange cloud)** (with zone SSL/TLS set to **Full (strict)**).
5. In **Cloudflare → Rules → Transform Rules → Modify Response Header**, create a rule named **`Noindex legacy test.lexibench.com`**:
   - **When incoming requests match:** Custom filter expression:
     ```
     (http.host eq "test.lexibench.com")
     ```
   - **Then:** *Set static* response header:
     - **Header name:** `X-Robots-Tag`
     - **Value:** `noindex, nofollow`
6. **Vercel ACME renewal note:** Because `test.lexibench.com` is proxied through Cloudflare, Vercel's automatic Let's Encrypt HTTP-01 renewal (`/.well-known/acme-challenge/*`) usually passes through over HTTP/HTTPS as long as no firewall/redirect rule blocks that path. If Vercel ever emails a certificate renewal warning for `test.lexibench.com`, temporarily switch `test` to **DNS only (grey cloud)** for a few minutes until Vercel renews the certificate, then switch it back to **Proxied (orange cloud)**.

## 7. Cut Over Apex `lexibench.com`, `www` 301 Redirect & Edge Caching

### 7.1 DNS Records & Fly TLS Certificate

In **Cloudflare DNS → Records** for `lexibench.com`:

1. Add Fly's `_acme-challenge` CNAME record (from `fly certs show lexibench.com`, **DNS only / grey cloud**) so Fly.io can issue and renew its Let's Encrypt origin certificate seamlessly even while apex `lexibench.com` is Cloudflare-proxied.
2. Point apex `@` (`lexibench.com`) to your Fly.io IP addresses (from `fly ips list`):
   - **Type:** `A` | **Name:** `@` | **Content:** `<fly-shared-ipv4>` | **Proxy status:** **Proxied (orange cloud)**
   - **Type:** `AAAA` | **Name:** `@` | **Content:** `<fly-ipv6>` | **Proxy status:** **Proxied (orange cloud)**
   - *(If you did not add the `_acme-challenge` CNAME, leave `@` **DNS only** until `fly certs show lexibench.com` reports the certificate as issued, then switch `@` to **Proxied**.)*
3. Add a proxied placeholder record for `www` so Cloudflare Edge executes the `301` redirect rule:
   - **Type:** `AAAA` | **Name:** `www` | **Content:** `100::` | **Proxy status:** **Proxied (orange cloud)**

### 7.2 SSL/TLS & Rocket Loader

In the Cloudflare Dashboard for `lexibench.com`:

1. **SSL/TLS → Overview:** Set encryption mode to **Full (strict)**.
2. **SSL/TLS → Edge Certificates:** Enable **Always Use HTTPS**.
3. **Speed → Optimization → Content Optimization:** **Disable Rocket Loader** (Rocket Loader breaks ES module scripts and Datastar initialization).

### 7.3 Permanent `www` → Apex `301` Redirect Rule

In **Cloudflare → Rules → Redirect Rules**, create a rule named **`Redirect www to canonical apex`**:

- **When incoming requests match:** Custom filter expression:
  ```
  (http.host eq "www.lexibench.com")
  ```
- **Then:**
  - **Type:** *Dynamic*
  - **Expression:** `concat("https://lexibench.com", http.request.uri.path)`
  - **Status code:** `301`
  - **Preserve query string:** Checked (enabled)

### 7.4 Cloudflare Free Edge Caching Rules

Cloudflare Free does not cache `.wav` or extensionless `/lemmas/:slug/audio` paths by default. Create two **Caching → Cache Rules** (Cloudflare Free includes 10 rules):

1. **Cache Pronunciation Clips (`/lemmas/*/audio`)**
   - **When incoming requests match:** Custom filter expression:
     ```
     (starts_with(http.request.uri.path, "/lemmas/") and ends_with(http.request.uri.path, "/audio"))
     ```
   - **Cache eligibility:** *Eligible for cache*
   - **Edge TTL:** *Use cache-control header if present, bypass cache if not*
   - **Browser TTL:** *Respect origin TTL*
   - **Cache Key:** *Ignore query string*
   - **Why it is safe:** The application excludes `/lemmas/:slug/audio` from session middleware so responses never emit `Set-Cookie`. Active clips send `Cache-Control: public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400`, strong `ETag`, and `Accept-Ranges: bytes`; unknown or retired slugs return `404` with `Cache-Control: no-store`.

2. **Cache Static UI Assets (`/assets/*`)**
   - **When incoming requests match:** Custom filter expression:
     ```
     (starts_with(http.request.uri.path, "/assets/"))
     ```
   - **Cache eligibility:** *Eligible for cache*
   - **Edge TTL:** *Use cache-control header if present, bypass cache if not*
   - **Browser TTL:** *Respect origin TTL*
   - **Why it is safe:** Versioned/content-hashed bundles (`datastar-rocket-1.0.5.js`, `starbase-*-<hash>.js`, `ui-sdk-*.js`) emit `Cache-Control: public, max-age=31536000, immutable`; unversioned app scripts, `/assets/favicon.svg`, `/assets/lexibench-og.png`, and `/favicon.ico` emit `Cache-Control: public, max-age=300, s-maxage=86400, stale-while-revalidate=86400` without `Set-Cookie`.

### 7.5 Keep Live Datastar SSE Streams Unbuffered

All live pages (`/`, `/study`, `/reference`, `/lemmas/:slug`, `/inflections`, `/glossary`) use persistent Server-Sent Events (`text/event-stream`) with 10-second Datastar heartbeats (well below Cloudflare's 100-second idle timeout). The application emits:

- `Cache-Control: no-cache, no-store, no-transform` and `X-Accel-Buffering: no` on all `text/event-stream` responses
- `Cache-Control: no-store` on all HTML pages, redirects, `/auth/*`, `/actions`, `/query`, `/command`, and `/healthcheck`

Leave **Caching** on dynamic HTML routes at default (Cloudflare respects `Cache-Control: no-store`). After deploying updates to unversioned `/assets/*` files—or retiring a Lemma Profile whose Pronunciation Clip was cached—run **Caching → Configuration → Purge Cache** if immediate global edge invalidation is needed.

## 8. Optional: Execute Cloudflare Configuration via API

If you prefer executing the Cloudflare DNS, SSL/TLS, Rocket Loader, Redirect, Transform, and Cache Rules via API instead of clicking through the dashboard, create a temporary **`lexibench.com`-scoped API token** in `Me@jamiep.org`’s Cloudflare Dashboard with permissions:
- **Zone → DNS → Edit**
- **Zone → Zone Settings → Edit**
- **Zone → Single Redirect → Edit**
- **Zone → Transform Rules → Edit**
- **Zone → Cache Rules → Edit**

No local Keychain or Wrangler profile is required—export the token only in your current shell session:

```sh
export CF_API_TOKEN="<lexibench-scoped-token>"
export CF_ACCOUNT_ID="d55b062637980b94f707f6fb05281a88"
export FLY_IPV4="<fly-shared-ipv4>"
export FLY_IPV6="<fly-ipv6>"
export VERCEL_TEST_CNAME="cname.vercel-dns.com"

# 1. Look up the lexibench.com zone ID (after adding the zone to Cloudflare)
export CF_ZONE_ID="$(curl -fsS \
  -H "Authorization: Bearer ${CF_API_TOKEN}" \
  "https://api.cloudflare.com/client/v4/zones?name=lexibench.com&account.id=${CF_ACCOUNT_ID}" \
  | bb -e '(-> (slurp *in*) (cheshire.core/parse-string true) :result first :id println)')"

# 2. Create DNS records (start `test` with proxied=false until Vercel issues TLS, then PATCH proxied=true)
curl -fsS -X POST "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/dns_records" \
  -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
  --data "{\"type\":\"A\",\"name\":\"@\",\"content\":\"${FLY_IPV4}\",\"proxied\":true}"

curl -fsS -X POST "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/dns_records" \
  -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
  --data "{\"type\":\"AAAA\",\"name\":\"@\",\"content\":\"${FLY_IPV6}\",\"proxied\":true}"

curl -fsS -X POST "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/dns_records" \
  -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
  --data '{"type":"AAAA","name":"www","content":"100::","proxied":true}'

curl -fsS -X POST "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/dns_records" \
  -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
  --data "{\"type\":\"CNAME\",\"name\":\"test\",\"content\":\"${VERCEL_TEST_CNAME}\",\"proxied\":false}"

# 3. Set SSL Full (strict), Always Use HTTPS, and disable Rocket Loader
for setting in \
  'ssl:{"value":"strict"}' \
  'always_use_https:{"value":"on"}' \
  'rocket_loader:{"value":"off"}'; do
  key="${setting%%:*}"
  payload="${setting#*:}"
  curl -fsS -X PATCH "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/settings/${key}" \
    -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
    --data "${payload}"
done

# 4. Create www -> apex 301 Redirect Rule
curl -fsS -X PUT "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/rulesets/phases/http_request_dynamic_redirect/entrypoint" \
  -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
  --data '{
    "rules": [{
      "action": "redirect",
      "description": "Redirect www to canonical apex",
      "enabled": true,
      "expression": "(http.host eq \"www.lexibench.com\")",
      "action_parameters": {
        "from_value": {
          "status_code": 301,
          "target_url": {"expression": "concat(\"https://lexibench.com\", http.request.uri.path)"},
          "preserve_query_string": true
        }
      }
    }]
  }'

# 5. Create X-Robots-Tag: noindex, nofollow Response Header Transform Rule for test.lexibench.com
curl -fsS -X PUT "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/rulesets/phases/http_response_headers_transform/entrypoint" \
  -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
  --data '{
    "rules": [{
      "action": "rewrite",
      "description": "Noindex legacy test.lexibench.com",
      "enabled": true,
      "expression": "(http.host eq \"test.lexibench.com\")",
      "action_parameters": {
        "headers": {
          "X-Robots-Tag": {"operation": "set", "value": "noindex, nofollow"}
        }
      }
    }]
  }'

# 6. Create Cache Rules for /lemmas/*/audio and /assets/*
curl -fsS -X PUT "https://api.cloudflare.com/client/v4/zones/${CF_ZONE_ID}/rulesets/phases/http_request_cache_settings/entrypoint" \
  -H "Authorization: Bearer ${CF_API_TOKEN}" -H "Content-Type: application/json" \
  --data '{
    "rules": [
      {
        "action": "set_cache_settings",
        "description": "Cache Pronunciation Clips (/lemmas/*/audio)",
        "enabled": true,
        "expression": "(starts_with(http.request.uri.path, \"/lemmas/\") and ends_with(http.request.uri.path, \"/audio\"))",
        "action_parameters": {
          "cache": true,
          "edge_ttl": {"mode": "respect_origin"},
          "browser_ttl": {"mode": "respect_origin"},
          "cache_key": {"ignore_query_strings_order": true, "custom_key": {"query_string": {"exclude": {"all": true}}}}
        }
      },
      {
        "action": "set_cache_settings",
        "description": "Cache Static UI Assets (/assets/*)",
        "enabled": true,
        "expression": "(starts_with(http.request.uri.path, \"/assets/\"))",
        "action_parameters": {
          "cache": true,
          "edge_ttl": {"mode": "respect_origin"},
          "browser_ttl": {"mode": "respect_origin"}
        }
      }
    ]
  }'
```

Once `test.lexibench.com` shows a valid Vercel TLS certificate, toggle the `test` CNAME record to `"proxied": true` and revoke the temporary API token once cutover is verified.

## 9. Build, Local Container Test & Deploy

### Verify the Uberjar & Container Locally

Build and run the exact production container locally (with `ENV=dev` and `BACKUP_MODE=disabled` so no cloud secrets are needed):

```sh
docker build -t lexibench:local .
docker run --rm -p 8080:8080 \
  -e ENV=dev \
  -e BACKUP_MODE=disabled \
  -e AUTH__PUBLIC_ORIGIN=http://127.0.0.1:8080 \
  -e CATALOGUE__AUTO_SEED=true \
  lexibench:local
```

Verify healthcheck, favicon, assets, and audio headers locally:

```sh
curl -fsSI http://127.0.0.1:8080/healthcheck
curl -fsSI http://127.0.0.1:8080/assets/favicon.svg
curl -fsSI http://127.0.0.1:8080/favicon.ico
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

## 10. Launch Smoke-Test Checklist

Run these checks against live production (`DOMAIN=https://lexibench.com`):

1. **Health & TLS:**
   - `curl -fsSI "${DOMAIN}/healthcheck"` returns `200`, `Cache-Control: no-store`, and no `Set-Cookie`.
2. **Canonical `www` → Apex `301` Redirect:**
   - `curl -sSI "https://www.lexibench.com/study?utm_source=smoke"` returns `301` with `Location: https://lexibench.com/study?utm_source=smoke`.
3. **Legacy `test.lexibench.com` Re-Homing & Non-Indexing:**
   - `curl -fsSI "https://test.lexibench.com"` returns `200` over valid TLS with `X-Robots-Tag: noindex, nofollow`.
4. **Lexibench Branding, Favicon & Link-Preview Metadata:**
   - Visiting `${DOMAIN}/` signed out renders the public **Lexibench** landing page (*"Faster language learning, built on a modern foundation."*) with the **Lexibench** header wordmark, KWJP100 cumulative coverage graph, Study Preview / Sign In CTAs, and `Cache-Control: no-store`.
   - `curl -fsS "${DOMAIN}/"` contains `<title>Lexibench — Faster language learning, built on a modern foundation.</title>`, `og:url` = `https://lexibench.com/`, `og:image` = `https://lexibench.com/assets/lexibench-og.png`, and `/assets/favicon.svg`.
   - `curl -fsSI "${DOMAIN}/assets/favicon.svg"` and `curl -fsSI "${DOMAIN}/favicon.ico"` return `200` with public cache headers and no `Set-Cookie`.
   - Visiting `${DOMAIN}/` while signed in redirects (`302`, `Cache-Control: no-store`) directly to `/study`.
5. **Edge-Cached Static Assets & Pronunciation Clips:**
   - `curl -fsSI "${DOMAIN}/assets/datastar-rocket-1.0.5.js"` returns `Cache-Control: public, max-age=31536000, immutable` and `CF-Cache-Status: HIT` on repeat requests.
   - `curl -fsSI "${DOMAIN}/lemmas/nie/audio"` returns `Content-Type: audio/wav`, `Accept-Ranges: bytes`, `ETag`, `Cache-Control: public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400`, no `Set-Cookie`, and `CF-Cache-Status: HIT` on repeat requests.
   - Byte-range playback works: `curl -fsSI -H "Range: bytes=0-15" "${DOMAIN}/lemmas/nie/audio"` returns `206 Partial Content`.
   - Unknown slug is not cached: `curl -sSI "${DOMAIN}/lemmas/does-not-exist/audio"` returns `404` with `Cache-Control: no-store`.
6. **Unbuffered Live Study Stream:**
   - Open `${DOMAIN}/study` in a browser, flip and rate a Study Card, and verify instant live updates with zero browser console errors.
   - Confirm the SSE response carries `Content-Type: text/event-stream;charset=UTF-8`, `Cache-Control: no-cache, no-store, no-transform`, and `X-Accel-Buffering: no`.
7. **Production Stytch Sign-In (Branded as Lexibench) & Durability:**
   - Complete **Google OAuth** (confirming **Lexibench** on Google's consent screen) and **Email 6-digit OTP** (confirming **Lexibench** in the OTP email) on `${DOMAIN}`, verify cookies are `HttpOnly; Secure; SameSite=Lax`, review a Study Card, save a Personal Note, and mark a Known Lemma.
   - Restart the Fly machine (`fly machine restart`) and confirm the Study Card schedule, Known Lemma, and Personal Note persist intact.

## 11. Emergency Rollback to Legacy Vercel Site

If a critical launch issue requires immediately reverting `https://lexibench.com` back to the legacy Vercel site:

1. In the legacy **Vercel** project → **Settings → Domains**, re-add `lexibench.com` (and `www.lexibench.com` if needed).
2. In **Cloudflare DNS → Records**, remove the Fly.io `AAAA` record on `@` and point apex `@` `A` records back to the prior Vercel apex IPs:
   - `64.29.17.1`
   - `216.198.79.1`
   *(Keep DNS-only briefly if Vercel needs to re-issue its apex TLS certificate, then optionally re-enable Proxy.)*
3. Pause or adjust the `www` → apex redirect rule only if the legacy Vercel project requires `www.lexibench.com` directly.

## 12. Off-Box Backups & Restore Verification Runbook

### How Automated Backups Work

- **Off-box continuous WAL + daily snapshots (primary):** [deploy/litestream.yml](../deploy/litestream.yml) runs Litestream alongside the JVM, streaming SQLite WAL changes to Cloudflare R2 (`lexibench-backups`, `lexibench/events.sqlite`) every 60 seconds, capturing full snapshots every 24 hours, retaining 30 days (`720h`) of recovery history, and validating remote checksums every 24 hours.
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
BACKUP_S3_BUCKET="lexibench-backups" \
BACKUP_S3_PATH="lexibench/events.sqlite" \
BACKUP_S3_ENDPOINT="https://d55b062637980b94f707f6fb05281a88.r2.cloudflarestorage.com" \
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

1. Provision a replacement Fly persistent volume in `fra`:
   ```sh
   fly volumes create lexibench_data --region fra --size 3 --snapshot-retention 14
   ```
2. Temporarily enable one-shot restore on empty volume and deploy (or restore manually via `fly ssh console` before starting the JVM):
   ```sh
   fly secrets set BACKUP_AUTO_RESTORE=true
   fly deploy
   ```
   When `/data/events.sqlite` is absent on the fresh volume, [deploy/entrypoint.sh](../deploy/entrypoint.sh) runs `litestream restore -if-db-not-exists -if-replica-exists` from Cloudflare R2 (`lexibench-backups`) before starting the JVM. Grain then rebuilds its disposable LMDB read models from the restored event log automatically before opening `/healthcheck`.
3. Verify restored event counts and learner progress, then disable auto-restore so intentional fresh starts are never silently overwritten:
   ```sh
   fly secrets unset BACKUP_AUTO_RESTORE
   ```

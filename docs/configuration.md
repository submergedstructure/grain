# Configure Grain Starter

Grain Starter reads its packaged defaults through yogthos/config. To override a setting, point `CONFIG` at an EDN file or set the corresponding environment variable. For example, `WEBSERVER__HTTP_PORT=8090` changes the HTTP port. [Configuration defaults](../bases/web-api/resources/config.edn)

## Production sign-in (Stytch Consumer Auth)

Production strictly requires Stytch Consumer Auth (`Google OAuth` and `Email 6-digit OTP`) and never permits the local development authentication provider.

| Environment variable | Value |
| --- | --- |
| `ENV` | `production` |
| `AUTH__PUBLIC_ORIGIN` | The public HTTPS origin used to build OAuth callback URLs (for example `https://app.example.com`) |
| `AUTH__SIGNING_SECRET` | A stable random secret of at least 32 characters for session and OAuth/OTP state cookies |
| `STYTCH__PROJECT_ID` | Your Stytch Consumer project ID (`project-live-...` or `project-test-...`) |
| `STYTCH__SECRET` | Your Stytch backend API secret |
| `STYTCH__PUBLIC_TOKEN` | Your Stytch public token used for Google OAuth start redirects |
| `STYTCH__BASE_URL` | Stytch API base URL (`https://api.stytch.com` for live, `https://test.stytch.com` for test) |

Allowlist `${AUTH__PUBLIC_ORIGIN}/auth/oauth/google/callback` as a Login and Signup Redirect URL in your Stytch Dashboard and enable Google OAuth and Email OTP. For credential-free local development, follow the [local development guide](local-development.md).

## Hosting, storage & catalogue settings

| Environment variable | Default (`config.edn`) | Purpose |
| --- | --- | --- |
| `WEBSERVER__HTTP_HOST` | `127.0.0.1` | Bind address (`0.0.0.0` in container / Fly.io deployments) |
| `WEBSERVER__HTTP_PORT` | `8080` | HTTP listener port |
| `EVENT_STORE_CONN__TYPE` | `:sqlite` | Event store backend (`:sqlite` or `:postgres`) |
| `EVENT_STORE_CONN__DATABASE_FILE` | `storage/events.sqlite` | SQLite event store path (`/data/events.sqlite` on Fly.io persistent volume) |
| `CACHE_MAP_SIZE_MB` | `64` | Disposable LMDB read-model cache map size in MiB (`256` in Fly.io production) |
| `CATALOGUE__AUTO_SEED` | `false` | When `true`, idempotently seeds the live 1,000-lemma Polish catalogue on startup if the event store has no active Lemma Profiles |

For full Fly.io EU deployment, Cloudflare Free edge caching, and automated off-box backup settings, see the [deployment guide](deployment.md).

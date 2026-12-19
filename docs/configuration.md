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

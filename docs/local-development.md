# Run Grain Starter locally

You'll need Git, a JDK (21 recommended), and the Clojure CLI. No cloud credentials or Docker containers are required for local sign-in. From the repository root, start the application (with an optional loopback nREPL):

```sh
(cd projects/app && NREPL_PORT=7888 clojure -M:run)
```

In a second terminal, once the app is listening, `curl -fsS http://127.0.0.1:8080/healthcheck` returns `OK`. SQLite stores events in `projects/app/storage/events.sqlite` with this launch command.

## Try local self-serve sign-in

In `ENV=dev`, the application selects the credential-free local authentication provider automatically (`:auth/provider :local`). Production strictly forbids this provider and requires Stytch credentials.

1. Open [Study](http://127.0.0.1:8080/study) or the [sign-in page](http://127.0.0.1:8080/auth/sign-in).
2. Choose either:
   - **Sign in with a 6-digit email code:** Enter any email address. Local development displays the generated 6-digit code directly on the verification screen so you can enter it in the same tab.
   - **Continue with Google:** Opens the local development Google OAuth simulator where you can enter any email address and complete the PKCE OAuth callback flow.
3. First-time learners receive an account automatically. Signing in with either method using the same verified email opens the exact same account.
4. Click your email address in the top navigation bar to open `/auth/account`, where you can sign out across all sessions or permanently delete your account.

To deactivate an account as an operator from an nREPL connected to `127.0.0.1:7888`:

```clojure
(require '[ai.obney.grain.code-agent-tools.interface :as tools])
(tools/invoke-command! {:command/name :user/deactivate :email-address "you@example.org"})
```

Press Ctrl-C in the app terminal to stop.

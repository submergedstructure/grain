(ns app.user-service.views)

(def sign-in
  "<!doctype html><html lang='en'><meta charset='utf-8'><title>Sign in to Grain Starter</title><main><h1>Sign in to Grain Starter</h1><form method='post' action='/auth/magic-link'><label>Email <input type='email' name='email-address' autocomplete='email' maxlength='254' required></label> <button>Email me a sign-in link</button></form></main></html>")

(def check-email
  "<!doctype html><html lang='en'><title>Check your email</title><main><h1>Check your email</h1><p>If this address has an active account, a sign-in link will arrive shortly.</p></main></html>")

(def invalid-link
  "<!doctype html><html lang='en'><title>Sign-in link unavailable</title><main><h1>This link is invalid or expired</h1><a href='/auth/sign-in'>Request another link</a></main></html>")

(def signed-in
  "<!doctype html><html lang='en'><title>Grain Starter</title><main><h1>Signed in to Grain Starter</h1><p><a href='/study'>Study Polish lemmas</a> · <a href='/reference'>Polish Lemma Reference</a></p><form method='post' action='/auth/logout'><button>Sign out</button></form></main></html>")

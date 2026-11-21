# Native account security and official Turnstile integration

## Implemented account scope

The authenticated native management page has an Account security section. It reads only a projected account status: administrator username, password-configured flag, public/private dashboard status, and Turnstile mode. The source `get_settings` response includes other secrets; the account model does not retain, render, serialize, or log them. Password and JWT signing key are not returned by the current handler. Secret input uses ephemeral Compose `remember` state and password masking; it does not use saved instance state, navigation arguments, or local persistence.

Supported writes are credential changes, public-to-private dashboard conversion, and replacing the JWT signing key with 32 cryptographically random bytes encoded as 64 hex characters. Each operation has an explicit native form with a current-password prompt and consequences. Reauthentication calls the existing `login` action without replacing the active management token. A failed reauthentication is distinguished from an expired management session. A fresh settings read guards against changes since the form loaded. Writes contain only the necessary site fields, never an appearance block or an entire settings snapshot. Credential and signing-key writes clear the local session even when the write outcome is uncertain. The native sign-in page then displays the result or asks the operator to check the outcome before retrying.

Credential changes alone do not revoke existing JWTs: the server verifies a shared signing key and does not include a credential version. The separate Revoke all sessions operation changes that key. Server-side cache propagation may delay revocation on other instances until site settings are reloaded. This does not revoke or modify the deployment API secret used by agents.

Private-to-public conversion and disabling/changing Turnstile are deliberately absent. Account settings remain read-only when Turnstile is enabled because the widget flow is wired to initial sign-in only. Account mutations require a separate fresh reauthentication.

## Handler evidence

- `CF-Monitor/src/handlers/admin.js`: `sanitizeAdminSettings` removes `jwt_secret` and `password` and supplies `password_configured`; `get_settings` still returns the reporting `api_secret` and other configured secrets.
- `save_settings` requires an administrator password either already configured or present in this request, hashes a nonempty `password`, and leaves the password unchanged when it is omitted or empty.
- `CF-Monitor/src/utils/settings.js`: `saveSiteOptions` merges with existing site options. Appearance options are replaced separately, so account writes never include any appearance fields.
- The handler has no dedicated current-password/recent-login requirement. The native client performs an explicit supported `login` call immediately before writing; that is client behavior, not a new server security guarantee.
- `CF-Monitor/src/middleware/auth.js`: JWTs are signed using `jwt_secret`; password/username edits do not rotate it. The `logout` action clears browser cookies but does not revoke a JWT. Clearing the app token is sufficient for local sign-out after a credential write; JWT rotation is needed for broad revocation.

## Official challenge-only integration

Official documentation explicitly supports Turnstile inside an Android WebView, with JavaScript, DOM storage, access to `challenges.cloudflare.com`, and an unmodified consistent browser environment. It does not offer a native Kotlin challenge engine. A widget-only WebView can coexist with native credentials and native management; it does not need to display the web console or receive passwords.

The shared Worker and Docker router serves `GET /verify/turnstile` with the configured public site key and the official script. VPStool loads the exact first-party HTTPS URL and sends a one-use message port to the main frame at that origin. The page returns widget status or the single-use result on that port. The dialog closes on success, error, cancellation, or timeout. The username, password, and admin JWT stay in the native API transport. Siteverify uses the existing server-side secret.

The existing server contracts require TWO distinct successful challenge tokens when both login and global access are needed:

1. Native login posts `action: login` with `X-Turnstile-Token` containing a fresh widget token. `handleLoginAction` verifies it with Siteverify when either Turnstile mode is enabled. No token means a real `verificationFailed` denial.
2. For global API access, redeem a separate fresh widget token at `GET /api/config` using `X-Turnstile-Token`. The global middleware calls Siteverify and the config response returns `turnstile_verified`. Retain that opaque, server-issued credential only in the matching endpoint's in-memory session and send it as `X-Turnstile-Verified` on protected API requests. The server currently sets its expiry to one hour. Do not reuse the login token here: Turnstile tokens are single-use and expire after 300 seconds. Refresh through another legitimate widget challenge when needed.

`/admin/api` bypasses the global middleware but its `login` handler independently requires Turnstile. DNSHub/WAF/public API access can still need the global verification credential. Reauthentication for an account edit requires another fresh login challenge token. A future flow should pass it only to that reauthentication attempt; it must not disable or silently change the site's verification policy.

Cloudflare edge Managed Challenge pages still block native requests and retain their `cf-mitigated: challenge` diagnosis. Cloudflare Access Service Auth is a separate, administrator-configured API authentication option. It requires an Access application and provisioned credentials and does not resolve a WAF Managed Challenge. VPStool has no Access credential integration.

Protected management API access uses the in-memory proof from sign-in. Once the proof expires, sign out and sign back in to obtain a new one. Anonymous public monitoring and account edit reauthentication are outside this initial sign-in flow. A device test requires an HTTPS deployment serving the new route and a widget authorized for that hostname. The isolated tests use fixtures for the provider boundary and do not verify a live Android WebView challenge.

## Verification

Focused tests were written first, observed failing on missing account APIs, then passed against the actual production Kotlin sources using the cached Kotlin 2.3.10 compiler and JUnit. The isolated resource/Compose check compiles the actual native admin/account screens and their current dependencies with the Compose compiler and links real resources with Android aapt2. These checks do not substitute for the parent's combined Gradle build or device tests. No APK was packaged by this worker.

Sources:

- https://developers.cloudflare.com/turnstile/get-started/mobile-implementation/
- https://developers.cloudflare.com/turnstile/get-started/server-side-validation/
- https://developers.cloudflare.com/turnstile/additional-configuration/hostname-management/
- https://developers.cloudflare.com/cloudflare-one/access-controls/service-credentials/service-tokens/

# Android native slice: app authorization (Sign in with the browser) — 2026-12-09

Decision: D16 in `docs/DECISIONS.md`. Branch `codex/initial-implementation`.

## 1. How app requests pass the gateway today (investigation before the change)

Source: `deploy/gateway/traefik/dynamic/routes.yml`, `deploy/gateway/authelia/configuration.yml`.

- Every request to `ripiano.<domain>` goes through the `ripiano` router (priority 10) with the `authelia` forwardAuth middleware. Authelia's only rule is `two_factor` for `*.<domain>` (default `deny`). No path or header is exempt inside Authelia; exemptions are Traefik routers with a higher priority (100) and without the `authelia` middleware.
- `ripiano-direct-public` (no Authelia): `PathPrefix(/api/share-links/)`, `PathPrefix(/api/share-bundles/)`, the PWA manifests, and `/icon-N.png`.
- `ripiano-direct-token` (no Authelia): `Path(/mcp)` with `Authorization: ^Bearer \S+$`, and `PathPrefix(/api/)` with `Authorization: ^Token \S+$`.
- So a personal API token (`Authorization: Token rip_…`) on any `/api/` path skips Authelia; Ripiano's `ApiTokenMiddleware` then authenticates it (401 if unknown/expired/revoked/inactive) and refuses the security and outbound prefixes (403). A `Token` header on a page path (`/`), a `Bearer` header on `/api/`, or Basic auth still hit Authelia.

Consequences for the new credential:

- The device credential is sent the same way, `Authorization: Token ripd_…` on `/api/`, so it matches the existing `ripiano-direct-token` rule with no change. Ripiano rejects unknown, expired, revoked, or inactive ones (401).
- The authorize page `GET/POST /api/app-auth/authorize` is a normal browser request without an `Authorization` header, so it stays behind Authelia (two-factor) and then needs a Ripiano session.
- The code exchange `POST /api/app-auth/token` has no credential yet (the app holds only the code and the PKCE verifier), so behind the gateway it would be redirected to Authelia. **One gateway change was strictly needed:** `(Path(/api/app-auth/token) && Method(POST))` was added to `ripiano-direct-public`. Why this does not weaken the gateway: it is one exact path and one method; the endpoint reads no cookie or session, only a 256-bit single-use code that lives 120 s and can only be minted on the authorize page behind Authelia (and the Ripiano password), plus the verifier whose S256 hash was bound to that code; failures are throttled per client address. Nothing else under `/api/app-auth/` is exempt; `DELETE /api/app-auth/token` (sign-out) carries `Token ripd_…` and passes the existing token rule.

## 2. Scope

Server (`services/api`):

- `archive/app_auth.py` (new): authorize page (server-rendered HTML, CSP `default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'`, `Referrer-Policy: no-referrer`, `Cache-Control: private, no-store`, X-Frame-Options DENY), code exchange, sign-out, Signed-in devices list and revoke, device-credential authentication, revocation helper.
- `archive/models.py` + migration `0071_app_authorization.py` (additive: two new tables `AppAuthorizationCode`, `DeviceCredential`).
- `archive/api_tokens.py`: the middleware hands `Token ripd_…` to `app_auth.authenticate`; personal tokens are additionally blocked from `/api/app-auth`; password change revokes device credentials (except the one making the change) and unused codes; schema security-scheme description mentions `ripd_`.
- `archive/security_views.py`: turning on two-step sign-in also signs out other phones; a password change from a phone does not create a cookie session.
- `archive/people_views.py`: turning an account off ends its phones.
- `archive/messages_it.py`: Italian for 7 new API errors and the page copy (DISPLAY).
- `ripiano/urls.py`, `archive/test_api_contract.py` + `api_contract_v1.json` (additions only: 4 operations recorded; `git diff` shows 184 added lines, 0 removed).

PWA (`apps/web`): `DevicesPanel.tsx` + locale (Security → Signed-in devices with Sign out), `App.tsx` returns to the authorize page after signing in when opened as `/?next=/api/app-auth/authorize?…` (only that prefix is accepted, so it cannot redirect elsewhere).

Android (`apps/android`): `NativeAppAuth.kt` (pure helpers), `NativeApi.kt` (credential kinds, encrypted pending sign-in taken once), `NativeActivity.kt` (button, browser launch with `ACTION_VIEW` + `CATEGORY_BROWSABLE`, redirect handling in `onCreate`/`onNewIntent`, exchange, 401 handling, sign-out revokes server-side), `NativeAccountManager.kt` / `NativeAccountUi.kt` (Signed-in devices card, `BrowserSignInButton`), manifest intent filter for scheme `io.ripiano.app`, strings EN/IT.

Gateway: `routes.yml` (one exact route) and README. Docs: README, USER_GUIDE ("Signed-in devices"), DECISIONS (D16), FEATURE_PARITY, android-native-parity.md, Android README, HANDOFF_2026-12-09 note.

## 3. API contract (new)

| Method and path | Auth | Request | Success | Errors |
| --- | --- | --- | --- | --- |
| `GET /api/app-auth/authorize?response_type=code&client_id=ripiano-android&redirect_uri=io.ripiano.app:/auth&code_challenge=<43 b64url>&code_challenge_method=S256&state=<16–128 unreserved>&device_name=<1–100>` | browser session | query | 200 HTML consent page | 400 HTML (bad/missing field; never redirects), 302 to `/?next=<this path>` when signed out, 403 HTML with any header credential |
| `POST /api/app-auth/authorize` | session + CSRF | form: same fields + `password`, `decision=allow\|cancel`, `csrfmiddlewaretoken` | 303 to `io.ripiano.app:/auth?code=<43>&state=<state>`; cancel: 303 to `…?error=access_denied&state=<state>` | 403 CSRF (JSON), 401 HTML signed out, 400 HTML wrong password, 429 throttled |
| `POST /api/app-auth/token` | none (CSRF-exempt, no cookie read; refused if an `Authorization` header is sent) | JSON `{grant_type:"authorization_code", code, code_verifier (43–128 unreserved), client_id:"ripiano-android", redirect_uri:"io.ripiano.app:/auth"}` | 201 `{id, name, prefix, created_at, expires_at, last_used_at, current:false, token:"ripd_…", token_type:"Token", username, owner}` | 400 invalid request / expired or used code / verifier mismatch / inactive account, 409 20 active phones, 429 throttled |
| `DELETE /api/app-auth/token` | `Token ripd_…` | — | 200 `{revoked:true}` (this phone only) | 401 without a device credential; 403 for a personal token |
| `GET /api/account/devices` | session or `Token ripd_…` (personal tokens: 403) | — | 200 `{devices:[{id, name, prefix, created_at, expires_at, last_used_at, current}]}` | 401 |
| `DELETE /api/account/devices/<uuid>` | session or `Token ripd_…` | — | 200 `{revoked:true}` | 404 not yours / already revoked, 401 |

Device credential: `ripd_` + 43 base64url characters (256 bits), SHA-256 hash stored, prefix (10 chars) shown. Expiry slides to 90 days after the last use (written at most every 5 minutes), capped at 365 days after sign-in. CSRF: not applicable, it is header-only (`_dont_enforce_csrf_checks`, same as personal tokens); it is never read from a cookie, and a `Bearer` header is not accepted. Permissions: exactly the session's (same view checks, admin-only rules, password re-entry for password change / 2FA / token creation / agent and People password-confirmed actions). A phone cannot approve another phone (authorize refuses header-authenticated requests).

Revocation: phone sign-out, Signed-in devices (PWA/Android), password change (all phones except the one that changed it; admin resets end all), turning on 2FA (all other phones), account turned off (all; inactive accounts are also refused at request time).

## 4. Tests

- `archive/test_app_auth.py`: 39 tests (with parameters): RFC 7636 S256 vector; full flow; credential acts like a session (CSRF-free POST, `/api/session`, people/workflows/mail/sources/backups/agents/security/tokens/devices = 200) while a personal token gets 403 on the same routes and cannot sign phones in/out; admin-only rules still apply to a non-admin's phone; authorize needs a session (anonymous GET → `/?next=`, POST without CSRF 403, POST without session 401, phone cannot approve); Allow needs CSRF and the password; Cancel returns `access_denied` without a code; 10 malformed requests never redirect (foreign/changed redirect URI, client, `plain`, response type, short challenge, bad state, empty/long name); device name escaped; single use and replay; wrong verifier burns the code; expiry; 6 malformed exchange bodies leave the code usable; throttling (11th failure 429); disabled person (revoked, inactive refused, exchange refused); removed and expired credentials refused; another person's device cannot be removed; sign-out ends only this phone; password change keeps the changing phone, ends the others, an admin-style change ends all and burns unused codes; 2FA on ends other phones; cookies (sessionid/csrftoken/others) and `Bearer` never authenticate; CSRF enforced for sessions but not for the header; sliding expiry with the one-year cap; 20-device limit; Italian page and errors; personal tokens keep working.
- `test_api_language.py` passes (all new strings translated); `test_api_contract.py` passes with the regenerated contract (additions only).
- Full server suite: `RIPIANO_DEBUG=1 .venv/bin/python -m pytest -q` → **570 passed, 18 skipped**.
- Web: `npm run build` passes (`tsc -b` + Vite).
- Android: `NativeAppAuthTest` 12 instrumented tests (PKCE verifier length/charset and randomness, S256 RFC vector, authorize URL fields and no verifier leak, redirect parsing and state check incl. duplicates/wrong path/authority/https/bad code, exchange body and grant parsing, credential kinds, pending expiry and JSON validation, device names, device list parsing and path, full access for a device credential vs token mode, encrypted credential round-trip and not token mode, pending sign-in encrypted and taken once). Full gradle command (`testDebugUnitTest connectedDebugAndroidTest lintDebug assembleDebug`) passes: 248 connected tests, 0 failures; lint 16 warnings and 1 hint, equal to the baseline (two `UseKtx` warnings from the first run were fixed with the KTX `edit {}`).

Emulator (API 37, Pixel 9a size): the debug APK shows **Sign in with the browser** and its help under **Connect** on the server screen; a stray `io.ripiano.app:/auth?code=…&state=…` intent without a started sign-in shows "This browser sign-in took too long or was already used. Try again." and sends nothing.

## 5. Not exercised

- The flow through the real Traefik + Authelia gateway and Let's Encrypt, Chrome on a physical phone (custom-scheme redirect after the form POST), and the fixture backend (needs owner-created accounts). The Traefik rule syntax `Path(...) && Method(...)` is standard Traefik v3 but was not run here.
- A malicious app registering the same custom scheme (see open questions).

## 6. Resource impact

No new dependencies. Two small tables; one indexed hash lookup per `ripd_` request and at most one UPDATE every 5 minutes per phone (same pattern as personal tokens). No measurable image size, RAM, or CPU change on the server.

## 7. Open security questions for the owner / reviewer

1. **Custom scheme vs App Links.** `io.ripiano.app:/auth` (RFC 8252 private-use scheme) can be claimed by another installed app. PKCE stops an app that only intercepts the redirect (it lacks the verifier), but a malicious app can start its own flow and the person could press Allow. Verified App Links would need `/.well-known/assetlinks.json` with the release signing fingerprint on every self-hosted server; left out for now. The page asks to allow only a phone where the person just chose Sign in with the browser, and asks for the password.
2. **Throttle behind the gateway.** Exchange failures are throttled per client address (10 per 15 minutes). Without `RIPIANO_TRUSTED_PROXIES` all outside clients share the Pi's address, so a stranger could temporarily block the exchange for everyone (no access is gained). Same trade-off as the existing sign-in throttle.
3. **Password on Allow.** Chosen so a stolen browser session alone cannot mint a year-long credential (matches personal token creation). If the owner prefers one tap, it could be dropped for sessions younger than a few minutes.
4. **Device credential has session power.** A stolen phone credential can do anything the person can except password-confirmed actions. Mitigations: hashed storage, Keystore encryption, 90-day idle expiry, list and revoke in both clients, password change ends it.

## 8. Independent review

Independent review (2026-12-09): no Critical/High/Medium; Lows L1–L4 and fixes.

The reviewer read commit `b07f8c8` (`archive/app_auth.py`, `archive/api_tokens.py`, `NativeAppAuth.kt`, `NativeActivity.kt`) and probed the server by hand. Findings and fixes:

- **L1 (Android): a forged redirect could cancel a real sign-in.** `receiveAppAuth` took (read and deleted) the pending state and verifier before checking the state, so any app sending `io.ripiano.app:/auth?state=x&code=…` during a sign-in destroyed it. Fix: `NativeApi.peekPendingAuthorization()` reads without removing; the pure `nativeReceiveAppAuthReply(address, pending, now)` decides, and the waiting sign-in is removed only when the state matches (code, Cancel, or a malformed reply with our state) or it has expired. A reply with a missing, repeated, or different state, or the wrong address, is the new `NativeAppAuthRedirect.Unexpected` → `Ignored`: the sign-in stays and the app shows only "Ignored an unexpected sign-in reply." Unreadable stored data is dropped. Tests: `forgedReplyLeavesTheWaitingSignInAlone` (pure decision for forged, real, Cancel, malformed, expired, and nothing waiting) and `peekKeepsTheWaitingSignInUntilItIsUsed` (encrypted store: forged reply first, then the real one, then nothing; unreadable data cleared); `redirectNeedsTheSameState` now separates Unexpected from Invalid.
- **L2 (consent page): the warning was weak.** The page now says, in a highlighted note, "Allow sends this approval to the Ripiano app on this phone, through the io.ripiano.app link." and "Only approve if you just tapped “Sign in with the browser” in the Ripiano app on your own phone; if you didn’t, choose Cancel." (Italian from `Accept-Language`, like the rest of the page). The residual custom-scheme risk (RFC 8252 §8.1) is recorded as accepted in DECISIONS D16. Test: `test_consent_page_says_where_the_approval_goes_and_when_to_cancel` (EN and IT).
- **L3: removing a phone left the share links it created.** Additive migration `0072_share_device`: nullable `device` FK (SET_NULL) on `ShareLink` and `ShareBundle`, set when the link or bundle is created with a device credential. `app_auth.revoke_device()` ends the phone and its active links and bundles (`revoked_reason` `device_removed` for removal under Signed-in devices, `device_signed_out` for sign-out on the phone; bundle ZIPs deleted on commit). Expiry is left alone; password change and account off already end all links. Copy: PWA DevicesPanel and Android Signed-in devices card ("Signing a phone out here also ends the share links and bundles made on it. If the phone was lost, remove it here and also change your password.", EN/IT), USER_GUIDE "Signed-in devices". Test: `test_removing_or_signing_out_a_phone_ends_the_links_it_created[removed|signed_out]` (the phone's link and bundle 404 and the ZIP is gone; links from another phone and from the browser keep working).
- **L4: failed exchanges counted against password sign-in.** They used `signin:a:<ip>`. Now `throttle.app_auth_exchange_throttle_keys()` returns their own buckets `appauth:x:<ip>` (10 failures per 15 minutes) and `appauth:a:<ip>`; the consent page's password check stays on the sign-in buckets (it is a password attempt). The client address comes from the shared `throttle.client_address()` (`X-Real-IP`, which nginx sets after resolving `RIPIANO_TRUSTED_PROXIES` in `apps/web/real-ip.sh`), so no change to sign-in itself was needed. Tests: `test_failed_exchanges_never_block_password_sign_in`, `test_failed_password_sign_ins_never_block_the_exchange`, `test_exchange_throttle_is_per_address`.
- **Missing tests the reviewer probed by hand:** `test_admin_password_reset_signs_out_that_persons_phones` (`PATCH /api/people/<id>` with a new password → that person's phone 401, reason `password_changed`, the admin's phone unaffected) and `test_turning_an_account_off_signs_out_its_phones_and_ends_their_links` (all phones 401, reason `account_off`, the phone's link ended).

Results after the fixes: see section 9.

## 9. Results after the review fixes

- Server: `RIPIANO_DEBUG=1 .venv/bin/python -m pytest -q` → **578 passed, 18 skipped** (`test_app_auth.py` 47 with parameters). Migration `0072_share_device` is additive (two nullable columns).
- Web: `npm run build` passes.
- Android (versionCode 9, `0.1.0-native-test.9`, no `src/debug` overlay): `./gradlew :app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` passes; **250 connected tests, 0 failures** (`NativeAppAuthTest` 14); lint 16 warnings and 1 hint (baseline). The APK verifies (v2, debug key), `aapt` shows `io.ripiano.app.native` versionCode 9, no fixture certificate and no `networkSecurityConfig`; installed and launched on the API 37 emulator (connect screen).
- Resource impact: none measurable (two nullable columns, one extra filtered UPDATE when a phone is removed or signs out).

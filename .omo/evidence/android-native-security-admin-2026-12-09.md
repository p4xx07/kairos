# Native Android account security and administration — 2026-12-09

## Scope

New files: `NativeAccount.kt` (pure models, request bodies, checks, role gating, QR path parser), `NativeAccountManager.kt` (screen state classes and the request controller), `NativeAccountUi.kt` (Security, People and groups, Backups and jobs screens and dialogs), and `NativeAccountTest.kt`. `NativeActivity.kt` gains three screens, three **⋮** menu entries, `usingToken`/`sessionOwner` session state (from `/api/session` after connect, sign-in, and setup), and resets the new state in `invalidateAccountUi()`. Strings in English and Italian. No backend change, no new dependency. All colours come from the theme (`Tone`; the QR code uses `RipianoLight` card/ink so it stays dark on light in every theme).

**Navigation.** The Library **⋮** menu now lists Tags & filing, **Security**, **People and groups** (only when the direct session is an admin), **Backups and jobs**, Appearance and language, Sign out. System back returns to the Library and forgets typed passwords, the setup secret, recovery codes, and a just-created token.

**Security** (PWA `SecurityPanel.tsx`, `PasswordPanel.tsx`, `TokensPanel.tsx`; API `security_views.py`, `api_tokens.py`):

- Status from `GET /api/account/security` (on/off, recovery codes left).
- Password: current, new, repeat → `POST /api/account/password`. Client checks: current present, 12–128 characters, repeat matches; the server's other rules (common, keyboard rows, username-like) come back as its message. Copy warns that other devices sign out and tokens, agents, and share links end; the token list reloads after a change.
- Turn on: password → `POST …/setup`; shows the QR code (the server's segno SVG `qr_svg` is parsed into module runs and drawn on a Canvas — no SVG library), the base32 key in groups of four (selectable), and **Open in authenticator app** for the `otpauth://totp/` link (only that scheme is opened; "no app" is explained). Confirm with six digits → `POST …/enable`; recovery codes shown once; notice says other devices were signed out.
- When on: password + authenticator/recovery code → **Create new recovery codes** (`…/recovery-codes`) or **Turn off** (`…/disable`, after a confirmation dialog).
- Tokens: list (`GET /api/account/tokens`), create (name 1–100, 7/30/90/180/365 days, password; token shown once, selectable, **Copy** to the clipboard marked sensitive on Android 13+), revoke with confirmation (`DELETE /api/account/tokens/<id>`).

**People and groups** (PWA `PeoplePanel.tsx`; API `people_views.py`): list people (name/username, Admin/Member, account off, last sign-in, groups); admin password field at the top (needed for add, reset, on/off, as the server requires `current_password`); add person (username 1–150 with `[\w.@+-]`, not already used, optional name ≤150, password 12–128, groups); reset password (not for yourself or other admins, with the PWA's warning); turn account off/on (not yourself, confirmation dialog with the PWA's consequences); membership dialog (`PATCH /api/people/<id>` with the full group list); groups create, rename (API supports `PATCH name`; the PWA has no rename yet), delete with confirmation. A non-admin answer (`admin: false`) shows "Only an admin can do this."

**Backups and jobs** (PWA `AppBackups`, `JobsPanel.tsx`; API `views.backups`, `job_views.py`):

- Backups (admin, direct sign-in): schedule, last finished backup, **Back up now** (`POST /api/backups`, disabled while one is queued/running; 409/503 messages shown), recent runs with status, trigger, snapshot, error, and **Retry**/**Cancel** when `can_retry`/`can_cancel` (`POST /api/backups/<id>/retry|cancel`). Restore is stated as web app / server command line only. Browse copies are not included.
- Jobs (`GET /api/jobs`, any sign-in including tokens): worker/queue problem banner, waiting documents with state (processing/stalled/queued/waiting for worker or queue) and **Retry**/**Cancel** per flags, failed documents with **Retry OCR**, permanent deletions with retry, learning with retry (`POST /api/filing-model`), workflow failures read-only.

**Tokens and 403.** With a personal API token the Security screen and the Backups section show "This sign-in uses a personal API token, which cannot manage account security, people, or backups. Sign out and sign in directly…" without calling the blocked routes; People is hidden. Any 403 on a token sign-in maps to the same message (`nativeAccountError`).

## Tests

`NativeAccountTest` (21 instrumented tests), 97 connected tests in total, all passing:

- role gating for token/session × admin/member, `nativeSessionOwner`, the 403 message rule, reset/toggle rules (self, other admin);
- password change, 2FA setup/enable/confirm bodies and refusals (missing password, short/long, mismatch, 5 digits, letters, blank/over-long code);
- status and recovery code parsing; setup parsing with grouped secret, otpauth validation, QR run parsing and size from `width/scale`, fallback size, and refusal of non-segno drawings;
- token create checks and body, token list parsing (bad ids dropped, null last use), created-token validation, token path refusal;
- people/groups parsing, add-person checks and body (sorted groups, trimmed values), reset/active/membership bodies, group create/rename checks (case-insensitive duplicates, unchanged, case-only rename), paths;
- backups parsing (last complete, active run, bad ids), backup action path refusal (e.g. `restore`), jobs parsing and empty state, job paths and short time formatting.

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554 (API 37) succeeded. Lint: 16 warnings, 1 hint — same as the baseline (one UseKtx warning and one AutoboxingStateCreation hint in the new code were fixed). APK size change is negligible (Kotlin and strings only).

## Not exercised

- No screen of this slice was run against a server: the fixture scenario (password change, 2FA on with a real authenticator code, recovery codes, regenerate, turn off, token create/copy/revoke, people add/reset/off/on/membership, group create/rename/delete, back up now, backup retry/cancel, job retry/cancel, token-mode explanation) is pending because the fixture needs an owner-created token and account.
- The QR drawing was verified by parser tests against segno 1.6.6 output format, not visually on the emulator.
- Opening the otpauth link with a real authenticator app was not tried.

## Open on Android

Browse copies, agent grants (MCP), share link and bundle management, restore (intentionally web/CLI only).

## Independent review

Done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

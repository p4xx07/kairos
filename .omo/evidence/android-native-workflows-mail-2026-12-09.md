# Native Android workflows and email intake — 2026-12-09

## Scope

Mirror of the PWA's `WorkflowsPanel.tsx` and `MailPanel.tsx` and their API. No server change, no new dependency.

- **Entry**: one **Workflows and email** item in the Library **⋮** menu (keeps the menu at seven entries) opens a screen with two pill tabs, **Workflows** and **Email**. Back closes an open editor first, then the screen. Documents opened from a run return to this screen.
- **Files**: `NativeAutomation.kt` (pure models, parsing, request bodies, checks, `NativeAutomationText` summaries), `NativeAutomationManager.kt` (state and requests, guarded by the account-scoped `NativeAutomationState` object, which `invalidateAccountUi()` replaces), `NativeAutomationUi.kt` (Compose). `NativeActivity.kt` only wires the menu item, route, state, and document return.
- **Workflows**: `GET /api/workflows` (workflows + last 50 runs), `POST /api/workflows`, `PATCH /api/workflows/<id>` (save, pause/resume), `DELETE` after a confirmation dialog, and `POST /api/workflows/<id>/run` with a document chosen from a Library search (owner documents only; the dialog shows "does not match" or the run's status and detail). List entries show the PWA's sentence summary (port of `describe()`; English and Italian strings, plurals for day counts and password counts). Recipes: tag by word, review reminder, notify, unlock PDFs, title from pattern, plus blank. The editor has a live summary and every field `_apply` accepts: name, trigger pills (added / changed / scheduled), days (negative = before) and date-field pills, conditions (phrase, tag, sender, type, file name, source chips), actions (add/remove tags via multi-select picker, sender, type, storage path, title pattern with the `TITLE_PLACEHOLDERS` list, custom field values by kind with yes/no pills, needs action + note, note, share with people/groups at view/edit via pills, webhook, email + attach original, PDF passwords), and order. Client checks mirror the server (name 1–100, days −3650..3650, order 0..10000, text limits, title template line/length/placeholders, http(s) webhook without credentials, comma-separated emails, custom field value rules from `normalize_value`, ≤20 fields/shares/passwords, ≤50 tags, PDF passwords only for "added"); the server's own error text is shown for anything else. **Recent runs**: status (Applied / Skipped / Problem in the danger colour), time, document (opens it), detail; a problem count and an **Only problems** filter.
- **PDF passwords are write-only**: the draft never receives a saved password, only `pdf_password_count`. Nothing typed → field omitted (kept); typed lines replace; **Forget** or a non-"added" trigger sends `[]` (as the PWA). Typed passwords are cleared when the screen closes.
- **Email**: `GET /api/mail` (accounts, rules, recent, OAuth providers). Mailboxes show user · host:port or "Signed in with Google/Microsoft", last check / server error / not checked, and the last **Test** result. **Test** (`POST …/test`) stores the folder list for the rule editor; **Check now** (`POST …/check`) then refreshes every 2 s until the check finishes or a minute passes ("queued" notice); Pause/Resume (`PATCH enabled`), Edit (IMAP only), Remove with confirmation. IMAP add/edit: name, host (server regex), security pills SSL/TLS / STARTTLS / None (port follows 993/143; warning for None), port 1–65535, user name, password (required on create, empty keeps the saved one on edit, never displayed); save then test, like the PWA. Rules: name, mailbox picker, folder (typed or picked from the last test; server folder regex), what to import pills, filters, inline pictures, max age 1–3650, order, after-import pills with move-to folder, title source pills, sender, type, tags. Rule cards show scope, filters, and "Imports … · then …". **Recent mail** lists rule · sender, subject, outcome (documents added / nothing to import / detail) and time; failures in the danger colour with a count.
- **OAuth (Gmail/Outlook)**: `POST /api/mail/oauth/<provider>/start` returns the provider URL; only an https URL is opened, with `Intent.ACTION_VIEW` (no Custom Tabs). The provider redirects to `/api/mail/oauth/callback`, which needs a Ripiano web session in that browser and redirects to the web app, so it cannot return to the app. The card says so before and after opening ("finishes in the Ripiano web app… then tap Refresh"); no browser → "finish it in the web app".
- **Tokens**: the server blocks `/api/workflows` and `/api/mail` for personal API tokens. A token sign-in shows "This sign-in uses a personal API token, which cannot manage workflows or email. Sign out and sign in directly…" and calls nothing; any token 403 maps to the same message.
- Colours only from `Tone`/the Material scheme; 48 dp targets for buttons, checkboxes, radio rows; headings marked for accessibility; strings in English and Italian.

## Tests

`NativeAutomationTest` (21 instrumented tests); 149 connected tests in total, all passing:

- parsing: workflows (null ids, boolean/number custom values, unknown share kinds dropped, unknown trigger/date field fall back), runs and failure count, run-now result, mail overview (no secret kept even if the server sent one, null dates/ids, bad OAuth provider ids dropped), test result;
- workflow bodies: trimmed fields, `https://` placeholder becomes "", empty ids become null, duplicate tags removed, typed values per field kind, shares, no `pdf_password_count`; PDF passwords kept / replaced / forgotten / cleared on another trigger / refused on another trigger / too long;
- workflow validation against each server rule; `normalize_value` rules for date, text, number, boolean; recipes; request paths (OAuth provider id checked);
- summaries in English and Italian: full sentence with sources, phrase, tags, sender, storage path, custom fields, yes/no, share, email, unlock; scheduled before/after with singular/plural; missing names as "…"; the placeholder webhook ignored; live preview with typed days and passwords;
- mailbox bodies (password only when typed, required on create), mailbox validation (name, host, port, security, user, password length), default ports; rule body and validation (mailbox must exist, folder charset, move-to, max age, order, text length); mail summaries (scope, filters, imports in both languages, account line, status, processed results);
- polling ("still waiting" until a new check), https-only OAuth URLs, and the token 403 rule.

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554 (API 37) succeeded. Lint: 16 warnings, 1 hint — the baseline (four new string warnings, a repeated word and three plural candidates, were fixed by rewording). No size, RAM, or CPU impact on the server; the APK only gains code and strings.

## Not exercised

- The screens were not checked on the emulator: the Library menu needs a signed-in server.
- The manual fixture scenario (create/edit/pause/run/remove a workflow, recent runs with a failure, IMAP add/test/check/edit/remove against a test mailbox, rules, recent mail, OAuth start, token sign-in message) is pending because the fixture backend needs an owner-created token.
- OAuth completion was not tried; by design it finishes in the web app.
- Emailing a single document (`EmailDocumentPanel`) is not part of this slice and remains open on Android.

## Independent review

Done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

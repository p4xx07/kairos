# Native Android sources, agents, search by meaning, and emailing a document — 2026-12-09

## Scope

Mirror of the PWA's `SourcesPanel.tsx`, `AgentPanel.tsx`, `SemanticPanel.tsx`, `LearningPanel.tsx`, and `EmailDocumentPanel.tsx` and their API. No server change, no new dependency.

- **Entry**: the Library **⋮** item is renamed **Automation** (Italian "Automazione") and its screen gains three pill tabs next to Workflows and Email: **Sources**, **Agents**, **Search and suggestions**. The menu keeps its seven entries. Back closes an open source editor or the agent-remove dialog first, then the screen.
- **Files**: `NativeSources.kt` (pure models, parsing, request bodies, checks, `NativeSourcesText` descriptions), `NativeSourcesManager.kt` (state `NativeSourcesState` lives inside `NativeAutomationState`, which `invalidateAccountUi()` replaces, so late answers are dropped; every callback checks the state object), `NativeSourcesUi.kt` (Compose), `NativeEmailDocument.kt` (state inside `NativeExtrasState`, replaced on each document open; actions; Compose). `NativeAutomationManager/Ui.kt` gain tab routing and expose their shared composables; `NativeActivity.kt` only wires the email section.
- **Sources**: `GET /api/sources` (+ `GET /api/source-apps`, optional), `POST /api/sources`, `PATCH /api/sources/<id>` (save, pause/resume), `DELETE` after a confirmation (not for the built-in folder), `POST …/preview` (files the next check would import with sizes, already imported, skipped reasons; the bot name for Telegram; an `ok:false` answer shows the server's error), `POST …/run` (notice, reload now and after 4 s like the PWA), `POST …/chats` (allow / ignore / remove a Telegram chat), `POST …/connect`. Cards show the PWA's description (port of `describe()`, English and Italian, plurals for chats, retention days, and check interval) and status (not connected / checking / problem in the danger colour / last checked with counts / not checked). The editor covers every field `_apply` accepts, per kind: S3 (address, bucket, region, path or virtual-hosted, access key, secret key), WebDAV (address, user name, password), server folder (admins only; built-in folder keeps its kind), Google Drive / OneDrive / Dropbox (sign in after saving), Telegram (bot token, reply language); folder and subfolders, name patterns, file types from the server's list, largest file (1–25 MB, Telegram 20), changed-after date, after import (keep / move with processed folder and retention / delete), tags, sender, type, check interval. Client checks mirror the server (name, required fields per kind, lengths, bot token pattern, date, processed folder not containing the source folder, ranges, ≤20 tags). Changing kind follows the PWA (Telegram → keep and ≤20 MB).
- **Secrets are write-only**: drafts never receive a secret, only `has_secret`; nothing typed → `secret` omitted (kept). Cloud and folder kinds never send one. Admin **Sign-in apps** (`PUT /api/source-apps`) show the redirect address, provider status, a console link (https only), client ID, and a client secret field that starts empty; a new app needs the secret, a saved one keeps it when empty, an empty client ID removes the app. Typed secrets, passwords, and the new agent token are cleared when the screen closes.
- **Cloud sign-in**: `POST /api/sources/<id>/connect` returns the provider URL; only an https URL is opened with `Intent.ACTION_VIEW`. The callback (`/api/sources/oauth/callback`) needs a Ripiano web session and redirects to the web app, so the card says before and after opening that it finishes in the web app and to tap **Refresh** (same as mail OAuth).
- **Agents**: `GET /api/agents` + `GET /api/agents/events`, `POST /api/agents` (name 1–100, distinct known scopes — find titles and tags, read OCR text, add/remove tags, set sender and type, plus any scope the server lists that the app does not know, described with the server's text — optional tag filter, 1–365 days, password; an active agent with the same name is refused before sending), token shown once in a card with **Copy** (clipboard marked sensitive on Android 13+) and the MCP URL (`<server>/mcp`), `DELETE /api/agents/<id>` (revoke, confirmed), and `DELETE /api/agents/<id>?forget=1` with `{password}` for revoked or expired agents (dialog with password, server error shown in place). Grants show state (active/expired with expiry date, revoked with the reason: password changed, account off), permissions, tag filter, last use; revoked/expired are behind a show/hide toggle. **Recent activity** shows agent, tool (PWA names; unknown tools described in words), document title, outcome, time, 20 at a time.
- **Search by meaning** (admins on a direct sign-in, as the PWA shows it only to the archive owner): `GET/PATCH /api/semantic-settings` and `POST …/test`. Mode radio rows with the PWA's details, pgvector note when the database lacks it, Ollama address (client check: http(s), host, no credentials, no path), model with the default named, keep loaded, Save, Test connection, documents ready/waiting, last problem. There is no separate rebuild endpoint: saving with a mode other than Off queues indexing on the server.
- **Learned suggestions** (everyone, also with a token): `GET/POST/PATCH /api/filing-model`. Automatic filing checkbox with the PWA's explanation, state (learning / failed / last learned / not learned), per-kind quality and automatic-filing readiness, **Learn now**; refreshed every 3 s while learning.
- **Email this document**: `GET/POST /api/documents/<id>/email` from the Preview tab for owner documents not in trash, opened with **Write an email** like the PWA. Not configured → the PWA's explanation. Recipients (1–10, address check, the bad address named), message ≤2000, original or searchable PDF (disabled until ready), recent sends with status and detail; refreshes every 2 s while a send is queued (up to a minute).
- **Tokens**: the server blocks `/api/sources`, `/api/source-apps`, `/api/agents`, `/api/semantic-settings`, and `/api/documents/<id>/email` for personal API tokens. Those tabs and the email section show "sign in directly" and call nothing; any token 403 maps to the same message. Only learned suggestions load with a token.
- Colours only from `Tone` (NativeTheme.kt) and the Material scheme; 48 dp rows and buttons; content descriptions for remove/ignore/revoke buttons naming the item; headings marked; strings in English and Italian.

## Tests

`NativeSourcesTest` (17 instrumented tests); 165 connected tests in total, all passing:

- source parsing (cloud `connected` null/false, large negative Telegram chat ids, null ids, status) and card state;
- S3 body (trimmed name, endpoint without trailing slash, path without leading slash, nulls for empty date/sender/type, de-duplicated tags, sorted file types);
- every client check against the server rule; write-only secrets (kept when empty on edit, never sent for cloud drives); folder owner rule incl. built-in; Telegram token pattern, keep, no subfolders, 20 MB; kind changes; draft from a source never carries a secret;
- preview parsing, sizes, chat bodies, encoded paths; sign-in app requests (secret required for a new app, kept when empty, removal);
- agents: active/expired/revoked split with microsecond timestamps, scope choices incl. unknown server scopes, events newest first, create checks and body, forget path and body, MCP URL;
- semantic status parsing, Ollama address rule, request checks and body;
- filing model parsing, learned state, automatic-filing readiness with remaining count, PATCH body;
- document email checks (count, bad address named, length, searchable not ready), body, parsing, queued detection;
- token 403 rule; descriptions and words in English and Italian (S3, Telegram, built-in, cloud, status, scopes, tools, grant state, learned quality, automatic filing, send status).

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554 (API 37) succeeded. Lint: 16 warnings, 1 hint — the baseline (nine plural-candidate and four date-dash warnings in the new strings were fixed by rewording or plurals). No size, RAM, or CPU impact on the server; the APK only gains code and strings.

## Not exercised

- The screens were not checked on the emulator: the Library menu and document detail need a signed-in server.
- The manual fixture scenario (add/edit/preview/check/pause/remove an S3 or WebDAV source, Telegram chat approval, cloud Connect account start, sign-in apps as admin, create/copy/revoke/remove an agent, semantic settings save/test, Learn now and automatic filing, emailing a document with SMTP on and off, token sign-in messages) is pending because the fixture backend needs an owner-created token.
- Cloud sign-in completion was not tried; by design it finishes in the web app.

## Independent review

Pending.

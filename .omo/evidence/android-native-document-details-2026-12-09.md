# Native Android document detail parity, part 1 — 2026-12-09

## Scope

New files: `NativeDocumentExtras.kt` (models, pure validation/payload/parsing helpers, `NativeExtrasState`, and the `NativeDocumentExtras` request controller) and `NativeDocumentExtrasUi.kt` (composables). `NativeActivity.kt` only gains the tabs, the per-document state reset, and the delete button/dialog in Notes.

Document detail tabs are now Preview, Details, **Custom details** (owner), Notes, **Changes**, **Paper** (owner). Sections load the first time their tab is opened.

**Custom details** (PWA `CustomFieldsPanel.tsx`; API `custom_field_views.py`, owner only on the server):

- `GET /api/documents/<id>/custom-fields`; fields with a value are shown, plus any the person added with **Add an existing field** (dialog listing unset fields), as in the PWA.
- Input per type, matching the four server kinds: text (max 500), number (decimal keyboard), date (YYYY-MM-DD with hint), boolean (Not set / Yes / No chips like the PWA's segmented control). Unknown future kinds are shown read-only with a pointer to the web app.
- Client checks mirror `normalize_value`: trimmed text 1–500; number parses as a decimal, at most 18 whole digits and 6 decimal places after trailing zeros are stripped (a single decimal comma is accepted and sent as a dot); real calendar date in `YYYY-MM-DD`; boolean true/false. Problems are shown under the field before any request.
- **Save** `PUT .../custom-fields/<field>` with `{"value": ...}` (boolean as JSON boolean); **Clear** sends `{"value": null}`. After a change the fields reload, and a loaded history reloads too.
- **Add a custom field**: name 1–100 + type chips, `POST /api/custom-fields`; the new field appears on the document ready to set. Rename, type change and delete of fields are left to the web app (said on screen).

**Note deletion** (`DELETE /api/documents/<id>/notes/<note>`):

- Delete button on a note card only when allowed: owner → any note; edit share → own note (author equals the signed-in username). In personal-API-token mode the app does not know the username, so only owners see the button. The server still enforces the rule; any refusal shows its message.
- Confirmation dialog with the note excerpt; on success the note disappears, a notice shows and notes reload.

**Changes** (`GET /api/documents/<id>/history`, any access level; the server already strips owner-only details for shares):

- Newest-first cards: actor (user, agent, workflow, email rule, source, matching rules, learned filing, barcodes, detection, or "A removed person"), timestamp, action label (Added, Moved to Trash, Restored, New file version), and change lines with field labels (title, date, sender, type, storage path, ASN, tags, version, source, custom field name, sharing, rejected suggestion). Tags read as `+added, −removed`; sources and access levels are labelled as in `DocumentHistory.tsx`. **Show older changes** follows `next_offset`.

**Paper** (`physical_views.py`, owner only):

- Loads `/api/documents/<id>/copies`, `/api/paper-categories`, `/api/locations`.
- Each copy: sticker code, category, location path or "Location not assigned", "Last known:" + "Marked missing" when missing, and **Mark missing / Mark found** (`PATCH /api/copies/<id>/status {"missing": bool}`), with a per-copy content description.
- Reserved code shows "Code reserved · digital only"; the form then reads **Keep paper with this code** and hides the category, as in the PWA.
- **Keep paper copy**: category radio list with the suggestion ported from `paperCategorySuggestion.ts` (existing copy's topic first; one tag or ancestor that names a category or a known alias → that prefix with "Suggested from the … tag"; several → VAR with the ambiguity hint), optional box/shelf from a dialog or a typed path (`location_path`, validated with the server's 1–12 parts / 100 chars / 1200 total rule; typing a path clears the chosen box and vice versa). `POST .../copies` with `category_prefix`, `location_id` or `location_path`, `reserve_only: false`. With copies present, the form is behind **Add another paper copy**.
- Label printing is **not** ported: `/api/copies/<id>/label` returns an HTML page (QR SVG), not a PDF or image, so there is no file to share/save without a WebView or new rendering. The section says to print from the web app for now.

Cross-cutting: every response checks that `state.extras` is still the same object; a new document, Back, or account change replaces it (`showDocument`, `backFromDocument`, `invalidateAccountUi`), so late answers are dropped. Owner-only sections are hidden for shared documents and the controller refuses them too. All routes used are allowed for personal API tokens; any 403 shows the server's message (for tokens that is the plain "API tokens cannot …" text) or a localized "You do not have permission for this action." English and Italian strings (118 each). No backend change, no new dependency.

## Checks

New instrumented test class `NativeDocumentExtrasTest` (13 tests): custom field parsing (typed values, null, unknown kind, invalid entry); text, number (comma, exponent, NaN, thousands separator, 18-digit and 6-decimal limits, trailing zeros), date and boolean validation; PUT/clear/create bodies and path; note deletion rule matrix (owner, edit author, other author, token, view); history page parsing (lists vs scalars, empty values, actors, missing id, null offset); tag diff text; copy/category/location parsing and path sorting; paper-category suggestion (alias, parent tag, category name, accents, ambiguity, none, existing copy, alias without category); location path rule; keep-copy and status bodies; 403/other/non-API error messages.

`./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on the API 37 emulator: succeeded, 58 connected tests (45 before + 13), 0 failures; unit tests passed. Lint unchanged at 16 warnings and 1 hint, none in the new files. The debug APK installed and launched without a crash.

## Not exercised

The manual scenario against the isolated fixture backend is pending, because the fixture needs an owner-created API token. Without a server the new tabs cannot be reached, so they have not been seen on a device: layout of the six-chip tab row and the paper form at Pixel 9a width (and in Italian), real custom-field saves and server validation messages, note deletion as owner and as an edit share, history entries, creating copies with a typed path, and mark missing/found. Physical Pixel 9a test: pending.

Not ported in this slice: sticker label printing, moving a copy, replacing a label, reserving a code without paper, per-copy movement history, custom-field rename/type change/delete, and the other document tools (versions, pages, split/merge, links, sharing, email).

## Review

Independent review: done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

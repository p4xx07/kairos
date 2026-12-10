# Android native — Library and daily-work remainder (2026-12-09)

Branch: `codex/initial-implementation`. Slice: `library-remainder`. No new dependencies, no backend change.

## Scope (compared with the PWA: `App.tsx` Library, `SharedPanel.tsx`, `InboxPanel.tsx`, `ActionPanel.tsx`)

1. **Custom-field filters** (`NativeLibraryQuery.kt`, `NativeLibraryWorkUi.kt` `CustomFieldFilter`): field picker from `/api/custom-fields`; yes/no chips, "contains" text, exact number/date, or a number/date range. Sent as `custom_field_id`, `custom_value`, `custom_min`, `custom_max` on `view=documents` only, kept with cursor paging. `nativeCheckCustomFilter` mirrors the server's `normalize_filter_value` / `normalize_filter_range` (yes/no, 500 characters, number/date checks, ranges only for number/date, start ≤ end, exact XOR range; decimal comma → dot). Choosing a value clears the range and vice versa, as `updateFilter` does in the PWA. A deleted field is dropped by `keepKnown`.
2. **Saved views** (`NativeSavedViews.kt`, `NativeLibraryWork.kt`): custom fields are now applied and saved (the `CUSTOM_FIELD` gap and its strings are gone; another person's field is still reported). Rename (`PATCH /api/saved-views/<id>`; a recipient with edit access uses `PATCH /api/shared-filing/saved_view/<id>` with `name` only), update with the current search and filters (full payload minus name; pin and name stay), share through `/api/object-access/saved_view/<id>[/<grant>]` (person or group from `/api/people`, view/edit, change level, remove with confirmation). Tokens are blocked on these routes by the server; the app does not call them and says to sign in directly.
3. **Bulk actions** (`NativeBulk.kt`): `bulk-date` set/clear (`YYYY-MM-DD` real date or `null`), `bulk-learned-filing` (assignments/updated/skipped; unchanged stay selected), `bulk-reprocess` `mode=rebuild` (skipped stay selected), `GET /api/documents/export?document_ids=…` (1–20 distinct, ZIP up to 1 GB into private cache, then the system save dialog as `ripiano-documents.zip`). These were the remaining items in the PWA bulk menu that map to the API.
4. **Search**: Search tips card (examples, the other fields, Italian names; tap a field chip to add it). Search by meaning: the PWA has no toggle — the server uses hybrid search automatically when `/api/semantic-search/available` is on, the text has ≥3 characters, no `field:` terms, and relevance order; the app shows a note in exactly that case (`nativeMeaningSearch`). The list's `suggestion` ("Did you mean") is shown when nothing matched.
5. **Shared with me / Inbox / Needs action**: Shared chips from `/api/shared-filing` (saved searches, tags, senders, types) mapped to `view=shared` params like `SharedPanel.tsx` (typed words appended to a shared search's text); rows show the owner and Can view/Can edit. Inbox rows show OCR error, partly-readable warning, exact copy, with Try OCR again (`POST …/retry`), Mark as checked (`processing_warning_reviewed`), Keep both (`duplicate_reviewed`), Move copy to Trash (`POST …/trash`, only once settled). Needs action rows show due date (server order is due date) and note, with Done (`action_status: done`) and Add to calendar (all-day `ACTION_INSERT`, UTC midnight). Owner-only; actions never appear on someone else's document.
6. **Large text**: Library header stacks at font scale ≥1.5; Scan/PDFs/Photos/QR goes 2×2 at ≥1.25 (Italian "Scansiona" broke mid-word at 1.3 in one row); Filters/Saved/Select and the selection bar use `FlowRow`; bottom-bar labels grow up to 1.3× and shrink to fit one line ("Needs action", "Da sistemare" were ellipsized or would wrap and clip in the fixed 80 dp bar); everything above the document list now scrolls with it; the connect/sign-in/setup forms scroll (at 2.0 the Connect button could fall below the screen). The bulk menu dialogs scroll.

## Tests

- `NativeLibraryWorkTest` (23): custom filter path/paging/shape/type rules/comma/keepKnown; shared view level; rename routes; update payload; share paths and grant body; bulk date/learned/rebuild payloads and results; export limits; meaning-search conditions; suggestion parsing; shared chips and list paths; inbox/shared document parsing; inbox and needs-action action availability and requests; calendar start.
- `NativeSavedViewsTest` updated: custom fields applied (and shared/broken ones reported), payload carries custom fields, round trip with a range.
- `NativeLargeTextTest` (1): renders header, intake row, filter row, selection bar, and bottom bar at 1.0/1.3/2.0 in English and Italian on the emulator's width; asserts every section stays on screen and saves screenshots (`large-text-<lang>-<scale>.png` in the app's external files folder). Screenshots were inspected; after the fixes no label breaks mid-word or clips.
- Emulator, real app at `font_scale 2.0` (reset to 1.0 afterwards): connect screen (Connect and Appearance reachable) and Appearance and language (scrolls) checked by screenshot. The Library list itself cannot be reached without a server (HTTPS only), hence the composable-level test above.

## Build

`./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` — see result below.

- Unit tests: pass. Connected tests on `emulator-5554` (API 37): 236 tests, 0 failures, 0 errors (24 of them new in this slice).
- Lint: 0 errors, 16 warnings, 1 hint — the baseline; none in the new or changed Library code. (Two `TypographyDashes` warnings on the search-tip date were removed by passing the date as an argument.)
- `assembleDebug`: success.

## Not exercised

- The server scenario on the fixture backend (it needs an owner-created token): custom filters against real fields, saved-view rename/update/share, bulk date/learned/rebuild/export, shared chips, and the inbox/needs-action buttons were not run against a server.
- The Inbox "resolve all exact copies" bulk button and OCR-retry polling from `InboxPanel.tsx`; creating a collection directly on the Overview.
- TalkBack walk-through of the new controls (labels and roles are set but not listened to).

## Independent review

Done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

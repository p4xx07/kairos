# Android native — final listed gaps (2026-12-10)

Branch: `codex/initial-implementation`. Slice: `android-native-final-gaps`. No new dependencies, no backend change, versionCode unchanged.

## Scope (compared with the PWA: `InboxPanel.tsx`, `DashboardCollections.tsx`, `PagesPanel.tsx`, `TagPanel.tsx`, `FilingVocabularyPanel.tsx`, `ShareObject.tsx`, `ShareLinksPanel.tsx`, `App.tsx` Backups)

1. **Inbox: Resolve all exact copies** (`NativeLibraryWork.kt`, `NativeLibraryWorkUi.kt` `ResolveCopiesBox`). Shown on Inbox when a listed document is an open exact copy. After the PWA's confirmation ("Keep originals, trash copies") it pages `GET /api/documents?view=exceptions` (at most 50 pages, as in the PWA), keeps the owner's settled, unreviewed, untrashed copies (`nativeResolvableCopies`), and sends `POST /api/documents/bulk-trash` `{action: "trash"}` in batches of 100 (`nativeResolveBatches`). The count goes to a plural notice and the Inbox reloads (also after an error, as in the PWA). Account guard (coordinator review note): `NativeAccountGuard` captures the server origin and account name at the start; before every page fetch and every bulk-trash call, and in the callback, the work checks the same `NativeLibraryWorkState` instance (replaced on account change) and the same origin/account, and stops silently otherwise.
2. **Overview: Add collection** (`NativeCollections.kt`, wired in `NativeActivity.kt` `createCollection`). Name (1–100), optional search words (≤200) and tag (from `/api/tags`, loaded with the Library choices when the Overview opens); `POST /api/saved-views` with `dashboard_pinned: true` (`nativeCollectionPayload`). Hidden at six own pinned collections (`nativeCanAddCollection`). **Or add a saved search** pins one of the person's unpinned saved searches (`nativePinnableViews`, existing PATCH). Draft state is per account and reset when the Overview opens.
3. **Pages & versions** (`NativeDocumentPages.kt`, `NativeDocumentPagesUi.kt`).
   - **Use an existing document as a new version**: Library search (≥2 characters) filtered to the owner's other ready, unsplit, untrashed documents (`nativeVersionSources`), radio list with original name and version; `POST /api/documents/<id>/versions/from-document` with `source_document_id`, `source_version_number`, and the current `version_number` (`nativeFromDocumentBody`). `source_stale` clears the choice, reloads, and searches again; `stale` reloads. The share-revocation note is appended as for other version changes. `NativeDocument` now reads `original_name`.
   - **Preview an older version**: offered for versions whose file name is PDF/JPEG/PNG (`nativeVersionPreviewable`); downloads `/versions/<id>/download` to the private cache limited to those types and draws it with the existing `NativePreviewer` (PdfRenderer / EXIF-aware bitmap) in a full-screen dialog with Previous/Next (`nativeStepPage`), page announcement, and Save. The file is deleted on close, when another preview opens, or when the document/account changes (`closePreview` before every `NativeExtrasState` replacement); a late download for a closed preview is deleted.
4. **Filing** (`NativeFilingRules.kt`, `NativeFilingRulesUi.kt`, `NativeFiling.kt`, `NativeFilingUi.kt`). All three exist in the PWA, so all three were done.
   - **Matching phrases**: `/api/rules` (tags) and `/api/filing-rules?kind=correspondent|document_type` loaded with the filing screen (failure shown, rest still works); add with field `either` and one of `phrase/any/all/fuzzy/regex` (`nativeRuleRequest`), remove (`nativeRuleDeletePath`). The server validates regular expressions and duplicates; its message is shown.
   - **Tag barcodes**: set/change/clear with `PATCH /api/tags/<id>` `barcode_value`; client check mirrors `_tag_barcode_value` with the default settings (printable ASCII ≤100, not `PATCHT`, `ASN<digits>`, or `TAG:…`). New tags accept comma-separated matching phrases (≤20 × ≤200, `keywords`) and a barcode, as the PWA create form. The PWA's label print (`/api/tags/<id>/label`, an HTML page) is not offered on Android.
   - **Sharing tags, senders, types**: `/api/object-access/<tag|correspondent|document_type>/<id>[/<grant>]` with people/groups from `/api/people` (view/edit, change, remove with confirmation). Personal API tokens never call these routes; the dialog says to sign in directly, and a token 403 maps to the same message.
5. **Security gaps.** **Share link management**: the PWA manages links only per document (`ShareLinksPanel.tsx` inside the document); Android already has that on the Sharing tab (list, create, revoke). There is no account-wide link list in the PWA, so none was added. **Browse copies** (PWA Backups screen): admin-only card in **Backups and jobs** using `GET/POST /api/browse-exports` and `POST /api/browse-exports/<id>/cancel|retry` (`NativeBrowseRun`, `nativeBrowseActive`, `nativeBrowseActionPath`): build (disabled while one runs), status, document count, server folder, error, cancel queued, retry failed/cancelled when none is running. Hidden for tokens and non-admins like Backups.

EN and IT strings for everything (Italian follows the PWA's wording; share notices are gender-neutral). Buttons are at least 48 dp, icon-free, with content descriptions naming the item where the label alone is ambiguous.

## Tests

- `NativeFinalGapsTest` (18 instrumented): exceptions paging path; resolvable copy selection; 100-document batches; account guard; collection payload and refusals; six-collection limit and pinnable views; version sources; from-document body and path; `original_name` parsing; previewable versions and preview types; preview page steps; rule parsing (tag and target); rule requests and delete paths; barcode rules; new-tag phrases and barcode; object-access paths; browse-copy parsing, single run, and action paths.

## Build

`./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on `emulator-5554` (API 37):

- Unit tests: pass. Connected tests: 268 tests, 0 failures, 0 errors (18 new).
- Lint: 0 errors, 16 warnings, 1 hint — the baseline; none in new or changed code.
- `assembleDebug`: success.

## Not exercised

- The server scenario on the fixture backend (the fixture needs an owner-created token; not started here). Resolve all, collection creation, from-document, version preview with a real older file, rules/barcodes/sharing, and browse copies were not run against a server.
- No screenshots of the new screens (they need a signed-in server).
- Physical Pixel 9a.

## Independent review

Done: see [android-native-final-gaps-review-2026-12-10.md](android-native-final-gaps-review-2026-12-10.md) (four Lows, all fixed). (A coordinator review note during the slice — account switch during "resolve all" — was addressed before commit.)

# Native Android Library selection and bulk actions — 2026-12-09

## Scope

The native Library (view `documents`, owner's documents only) gains a selection mode, matching the PWA's Library bulk controls:

- Enter by long-pressing a document card (the long-press has an accessibility label, "Select <title>") or with the explicit **Select** button next to **Filters**. In selection mode each card is a checkbox-role toggle with a visible checkbox; tapping no longer opens the document.
- A top bar replaces the Library header: "N selected" (polite live region), **Select loaded** (or **Select first 100 loaded**), **Actions**, **Cancel**, and a hint line (including the 100-document limit). System back leaves selection mode.
- **Actions** opens a dialog: Add tag, Remove tag, Set sender, Set document type (each opens a searchable account-scoped list; sender/type include Clear), Retry OCR for failed documents, and Move to Trash (separate confirmation dialog with the PWA's restore wording).
- Requests use the PWA's endpoints and payloads: `POST /api/documents/bulk-tags` (`action` add/remove, `tag_id`), `/bulk-filing` (`field` correspondent/document_type, `value_id` or explicit `null`), `/bulk-reprocess` (`mode: retry`), `/bulk-trash` (`action: trash`), each with `document_ids`. The selection is validated before sending (1–100 unique UUIDs, UUID tag/filing IDs).
- Success shows the server's count in the notice (plurals in English and Italian, e.g. "Added Tax to 3 documents."); errors show the server's message (e.g. 409 for documents still processing, 403 for a token without access), with a generic fallback. The list reloads afterwards. OCR retry keeps the not-eligible documents selected (as the PWA does); every other action clears the selection.
- Selection is cleared on account change (`invalidateAccountUi`), view change, applying filters, and a new search. **Refresh** and the reload after a finished upload keep it when the view and search text are unchanged. A late bulk response is dropped after an account change; navigation is disabled while a bulk request runs.
- Not offered in Shared, Inbox, Needs action, or Trash. No backend change.

Not ported in this slice: bulk date, learned filing, rebuild PDFs, merge, bundles, and selected-document export.

## Checks

New `NativeBulkTest` (8 instrumented tests): toggling selects only owned, non-trashed documents and deselects; the 100 limit blocks additions but not removals; Select loaded keeps order, skips non-owned and duplicates, caps at 100; tag, filing (including explicit JSON `null` to clear), trash, and retry payloads and paths; empty, duplicate, non-UUID, oversized selections and bad tag/filing IDs are refused before a request; result parsing for `updated` and `scheduled`/`skipped_ids`, and the remaining selection after OCR retry.

`./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded on the API 37 emulator: 30 connected tests (22 before + 8), 0 failures; unit tests passed; lint unchanged at 16 warnings and 1 hint, none in the new code. The debug APK installed and launched on the connection screen without a crash.

## Not exercised

The manual emulator scenario against the isolated fixture backend is pending, because the fixture needs an owner-created API token. Selecting cards, the actions dialog, server results, and the list reload have not been seen on a device with real documents. Physical Pixel 9a test: pending.

## Review

Independent review: done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

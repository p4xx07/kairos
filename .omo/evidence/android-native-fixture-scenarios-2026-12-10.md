# Native Android scenarios on the isolated fixture backend — 2026-12-10

## Setup

Isolated HTTPS fixture backend (SQLite, 56 fake documents, user `pixeltest`; not the owner's archive), API 37 emulator, debug build with a temporary network-security overlay trusting the fixture certificate. Signed in with a one-day personal API token kept only in the session scratchpad. The fixture database was missing migrations 0070–0072 and was migrated first (the first bulk-trash returned a server error because `archive_sharebundle.device_id` did not exist yet). No document finished processing because the fixture runs without a worker, so features that need a ready document were not reachable.

## Exercised

- Connect with the token; the Library listed the fixture documents.
- [Overview](android-native-fixture-2026-12-10-overview-collection.png): totals (56 documents, 1 needs action, 55 waiting), "2 exact copies to review", **Add collection** created and pinned a collection with its count and first documents.
- Library **Select** → **Actions** → Add tag / Remove tag on two documents: "Added Android Paid to 2 documents." / "Removed … from 2 documents."
- [Inbox **Resolve all exact copies**](android-native-fixture-2026-12-10-inbox-resolved.png): after confirmation, "1 copy moved to Trash"; the copy still waiting for OCR was correctly left alone.
- Document [Notes](android-native-fixture-2026-12-10-note-added.png): add a note, delete it with confirmation ("Note deleted.").
- Changes tab (empty state), owner **More** menu (Custom details, Sharing, Pages & versions, Related, Paper).
- Sharing with a personal token: read-only message, people and links shown, no change controls.
- Pages & versions: version list; page tools correctly say they need finished processing.
- Trash → Restore document.

## Defects

1. **Fixed:** when Resolve all exact copies failed on the server, the error was cleared at once by the list reload, so nothing was shown. The list now reloads only on success (`NativeLibraryWork.kt`).
2. **Open (UX):** on a 1080 px wide screen the document tab row cuts off "Changes" and hides **More** off-screen with no visual hint that the row scrolls.

## Not exercised

Use an existing document as a new version and older-version preview (need ready documents), tags with matching phrases and barcodes, pagoPA create/Mark paid (the QR scanner cannot run on the emulator and direct HTTP calls to the fixture were not permitted in this session), Paper copies and locations, dark mode on the fixture, sign-in-required screens. Physical Pixel 9a and the real gateway are still pending.

## Cleanup

Overlay removed, app data cleared, the fixture token expired in the fixture database and its file deleted, fixture server stopped.

## Second run, after the rename to Kairos (evening of 2026-12-10)

Same fixture backend (migrated to 0073), Kairos debug build (`io.kairos.app.native`) with the temporary overlay, a new one-day token. Fixture data prepared in the fixture database through the Django test client and ORM: one document from a pagoPA QR payload (`POST /api/payment-notices`, as the Android client) and two small PDFs marked ready so page and version tools are reachable.

- [Launcher](kairos-fixture-2026-12-10-launcher.png): the Kairos wing icon and label.
- Document tabs (after b50fac7): Preview, Details, Notes, Changes on the first line and **More** on the second, fully visible; defect 2 of the first run is fixed.
- [pagoPA notice](kairos-fixture-2026-12-10-pagopa.png) in Details: €82.00, grouped notice code, creditor fiscal code, Copy buttons. **Mark paid** → "Marked paid", ["Paid on Dec 10, 2026" with Undo](kairos-fixture-2026-12-10-pagopa-paid.png); **Undo** → "Marked not paid".
- Pages & versions: page thumbnail and page tools on a ready document; **Use an existing document as a new version**: search "Version source", choose it, Use as new version → "Current: version 2 · Added from …", version 1 kept.
- [Preview version 1](kairos-fixture-2026-12-10-version-preview.png) inside the app, with Close and Save.
- Tags & filing: created "Fixture Kairos tag" with matching phrases `tari, rifiuti` and barcode `FIXTURE-TAG-01`; the server stored two phrase rules and the barcode value.

Still not exercised: the QR scanner itself (needs a camera), browser sign-in through a real gateway, the physical Pixel 9a. Cleanup done again: overlay removed, app data cleared, token expired and its file deleted, fixture server stopped.

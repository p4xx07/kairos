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

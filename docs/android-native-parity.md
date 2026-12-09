# Native Android replacement and parity inventory

Owner decision D15 (2026-12-07): replace the WebView shell. The debug APK now launches native Compose screens, but remains a test build. This document tracks the native client; it is not evidence that parity has been reached.

## Acceptance contract

- The app's product screens are native Android UI. No Ripiano page is loaded in a WebView. An external system browser may be used for a gateway authorization step and for external links.
- The app offers Ripiano in Android's share sheet for one PDF, one image, and multiple images. Multiple images become one multipage PDF in the received order. The app copies received content into private durable storage before reporting it queued, uses one idempotency key per resulting document, keeps failed uploads for retry, and never reports success before the API accepts the file.
- Existing PWA account and permission rules apply to the native client. Sessions, two-step sign-in, account switching, pending files, sign-out, and the optional external gateway must not expose one person's documents or drafts to another.
- All PWA functions below have a native route and a real interaction test before the Android release is called complete. Backend API behavior can be shared; web rendering cannot.
- English and Italian text, screen reader labels, large text, light/dark/AMOLED themes, phone and tablet layouts, and system back navigation are checked on Android.

## Native screen inventory

| Area | PWA surface to reproduce natively | Android gate |
| --- | --- | --- |
| Entry and account | Server setup, external gateway authorization, initial owner setup, sign-in, TOTP/recovery, sign-out, security and password | Two people and a disabled account tested; gateway flow tested without WebView |
| Library | Search syntax and semantic search, filters, sorts, saved views, pagination, selection and bulk actions, uploads | Search/selection/refresh and offline retry on a phone |
| Document | Original/archive preview and download; metadata, tags, dates, notes, custom fields, versions, pages, split/merge, links, history, sharing, email, paper copies, retry/trash | Every document action exposed by the PWA is reachable and permission checked |
| Daily work | Inbox, Needs action, Shared with me, Trash, Overview and dashboard collections | Empty, loading, error, pending OCR and member views tested |
| Filing and paper | Tags, correspondents, types, storage paths, rules, physical locations, sticker/QR lookup, paper-copy history | Scan a sticker and file a paper copy |
| Automation and sources | Workflows, Sources, email integrations, Agents, semantic settings | Create/edit/test/run and error states exercised where the account permits |
| Administration | People/groups, backups/restore status, jobs, archive settings and other owner controls | Owner and member permission matrix; no hidden web fallback |
| Android intake | Native scanner, file/photo picker, system PDF/image sharing, queued upload recovery | Single PDF/image and multi-image PDF tested from another Android app |

## Implementation sequence

1. Establish a native UI/data architecture with API client, secure credential storage, lifecycle state, navigation, reusable forms, localization, and design tokens. Keep the debug APK labelled as a test build while parity is incomplete.
2. Resolve native authentication through the optional Authelia gateway. Basic test use can now use a personal API token created in the PWA, stored with Android Keystore and revoked through the web Security screen. For complete parity, use an explicit browser-to-app authorization exchange with short-lived single-use credentials, device-bound storage, revocation, and server-side tests; do not copy browser cookies into the app.
3. Implement native daily intake first: sign-in, library, document detail, scanner, picker, and share-sheet receiving with durable uploads. Test on an emulator and the owner's phone.
4. Port the remaining inventory in small feature slices. Each slice updates the parity table and README, has behavior tests and Android UI scenarios, and receives independent review in `.omo/evidence/`.
5. Before a production release, run the full cross-client permission and behavior matrix, perform real-device testing, configure release signing, and replace the test artifact with a release candidate.

## Current evidence and limitations

- `NativeActivity` is the launcher and has `ACTION_SEND` and `ACTION_SEND_MULTIPLE` filters. The old WebView activity and AndroidX WebKit dependency were removed from the test build.
- Android SDK and an emulator system image are installed locally. A temporary API 37 emulator was configured at the Pixel 9a's 1080 × 2424 screen size and used for the native UI and share-sheet tests. No physical phone is connected.
- The server accepts native scan IDs for idempotent `/api/documents` uploads and currently limits files to 25 MB by default. PDF/JPEG/PNG are supported; multi-image share conversion needs a memory-bounded native path.
- The native test build has server setup, direct session or personal API token access, a paginated Library, manual refresh, share-sheet intake, native scanner, PDF/photo picker, three native document sections (Preview, Details, Notes), PDF/image preview and save, title/date/follow-up editing, document note reading/creation, owner selection or creation of senders/types/tags, trash/restore/failed-job retry, and account-partitioned pending storage. The system share test with Google Photos produced a two-page A4 PDF in the correct order. Instrumented tests cover ordered pages, account binding, picker grouping, selective edit payloads and owner-only filing, name validation, note page parsing, page cursors, native rendering, exact-byte save, encrypted token restoration, and trash state parsing. A local isolated HTTPS backend accepted PDF, photo, scanner, and token-mode PDF uploads; document edits, a 55-document Library, preview, saving an original, trash/restore, sender/type/tag filing, creation of a new tag, and native note creation were exercised. Full gateway authorization, the rest of the PWA inventory including note deletion, independent review, and physical-device validation are still open. See [native test evidence](../.omo/evidence/android-native-usable-2026-12-07.md), [trash evidence](../.omo/evidence/android-native-trash-2026-12-07.md), [filing evidence](../.omo/evidence/android-native-filing-2026-12-07.md), [filing creation evidence](../.omo/evidence/android-native-create-filing-2026-12-07.md), [notes evidence](../.omo/evidence/android-native-notes-2026-12-07.md), [document layout evidence](../.omo/evidence/android-native-document-layout-2026-12-08.md), and their links to earlier slices.
- Library-only native filters now cover sort, document date boundaries, and paper-copy status. The selected values stay with cursor paging and are validated before the request. The isolated backend scenario exercised title sorting across a page boundary, date exclusion, paper-copy exclusion, invalid date feedback, and clearing filters. Sender, document type, and tag selectors (one each, account-scoped, nested tag paths, tag includes sub-tags) were added on 2026-12-09 and exercised on the emulator; custom-field, saved-view, and shared-view filter controls remain open. See [Library filter evidence](../.omo/evidence/android-native-library-filters-2026-12-08.md) and [filing filter evidence](../.omo/evidence/android-native-filing-filters-2026-12-09.md).
- No full-parity Android release APK is available yet. The workflow artifact is an installable native test build until the gates above pass.

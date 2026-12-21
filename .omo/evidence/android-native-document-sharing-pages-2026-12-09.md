# Native Android document detail, part 2: sharing, links, pages, versions, related — 2026-12-09

## Scope

Mirror of the PWA's `DocumentAccessPanel.tsx`, `ShareLinksPanel.tsx`, `PagesPanel.tsx`, `DocumentLinks.tsx`, `BundlePanel.tsx`, the Library merge action in `App.tsx`, and the ASN field in `DocumentPanel.tsx`, against their API. No server change, no new dependency.

- **Tabs** (`NativeDocumentTabs.kt`): the phone row keeps four tabs for everyone (Preview, Details, Notes, Changes). The owner also gets a **More** chip whose menu opens Custom details, Sharing, Pages & versions, Related, and Paper; while one is open the chip reads "More: <section>". Opening a document on an owner-only tab as a share falls back to Details. The row still scrolls horizontally for large text.
- **Files**: `NativeDocumentSharing.kt` (models, parsing, request bodies, link URL check, state, `NativeSharingActions`), `NativeDocumentSharingUi.kt`, `NativeDocumentPages.kt` (versions, page arrangement, split groups, related documents, state, `NativePagesActions` with activity hooks), `NativeDocumentPagesUi.kt`. The new per-document state lives in `NativeExtrasState` (replaced on every document open, back, and account change; every callback checks the object identity). Bundle state lives in `NativeState.bundle`, replaced each time the dialog opens and in `invalidateAccountUi()`.
- **Sharing with people/groups** (owner): `GET /api/documents/<id>/access`, `GET /api/people` for the chooser (the owner and turned-off accounts left out; people as "Name (username)", then groups), `POST …/access` with `user_id` or `group_id` and `level` (Can view / Can edit details pills), `PATCH …/access/<grant>` from the pills on each row, `DELETE` after a confirmation. Notices follow the PWA ("anna can now view.", group wording, "can no longer open").
- **Public links** (owner): `GET/POST /api/documents/<id>/shares`, `DELETE …/shares/<id>`. Expiry 1/7/30 days as in the PWA. The API has no password or original-vs-searchable option for document links (they always serve the verified original), so none is offered. The created link is shown once with **Copy link** (clipboard marked sensitive on Android 13+) and **Share link** (`ACTION_SEND` text via the system chooser), and only when it is an http(s) address ending in `/api/share-links/<43-char token>`; otherwise the app says to revoke it and check the server's public address. The list shows active (expiry), expired, or revoked with the reason (password changed, account off); revoke is confirmed.
- **Share as one link** (Library selection → Actions): `GET/POST /api/share-bundles`, `DELETE /api/share-bundles/<id>`. Optional name (≤200), 1/3/7/14/30 days, 1–50 selected documents, link shown once with Copy and Share, active bundles with preparing/failed/downloaded count and expiry (polled every 2 s while building, up to a minute), revoke, and self-revoked bundles with their reason.
- **Merge into one PDF** (Library selection → Actions): `POST /api/documents/merge` with the selected ids in selection order (2–50), confirmation listing the order; notice "Created “…”. The selected documents are unchanged.", selection cleared, Library reloaded.
- **Versions** (owner): `GET /api/documents/<id>/versions` (current plus older with note, time, PWA size label), **Save** an older file through `GET …/versions/<v>/download` and the system save dialog (generic `NativeApi.download` with any non-JSON type; the activity's save flow was generalised and keeps its origin/account checks), **Make current** (`POST …/restore` with the expected version, confirmed), **Upload a new version** (`ActivityResultContracts.OpenDocument` with the PWA's accepted types, streamed multipart `file` + `version_number`; only the document the picker was opened for receives it). Successful changes refresh the open document (new preview) and the version list; page tools wait until processing has finished. Revoked share-link counts are added to the notice.
- **Pages** (owner, not for a kept full scan): `GET …/pages` (count, source, signed), thumbnails from `GET …/pages/<n>.png?v=<version>` (12 cards at a time with **Show more pages**, PNG downsampled ×2, cached per version), rotate left/right, move earlier/later (announced), remove/keep, **New document after page N**, **Save as new version** (`POST …/pages` with order, rotations of kept pages keyed by original index, signature consent checkbox for signed PDFs, expected version), **Split into N documents** (`POST …/split`, then buttons to open the new documents), **Undo changes**. A 409 with `code: "stale"` reloads the document and pages. `NativeApiException` now carries the server's `code`.
- **Related documents** (owner): `GET/POST /api/documents/<id>/links`, `DELETE …/links/<target>` (confirmed); search through the Library list endpoint, at most ten candidates, excluding this document and those already linked; tapping a related document opens it.
- **ASN**: Details shows the owner's **Archive number (ASN)** (digits only, 1–999999999 or empty, mirrored client-side; sent only when changed, `null` clears). Edit shares never send it.
- **Tokens**: the server blocks non-GET `/access` and `/shares`, `/api/people`, and `/api/share-bundles` for personal API tokens. With a token the Sharing tab lists grants and links read-only and says to sign in directly, the bundle dialog only shows that note, and any token 403 maps to the same message. Versions, pages, links, and merge work with a token.
- Trashed documents show a note instead of the owner sections. Colours only from `Tone`; 48 dp targets; content descriptions name the page or person for icon-like buttons; headings marked; English and Italian strings.

## Tests

`NativeDocumentSharingTest` (10) and `NativeDocumentPagesTest` (11) instrumented tests; 186 connected tests in total, all passing:

- grants parsing (bad level/target skipped), chooser filtering, grant/level bodies, paths;
- share link parsing and expiry body; public URL check (path prefix, token shape, no query, scheme, link vs bundle);
- bundle body checks (empty, duplicate, malformed id, title length, days, 50 limit), bundle parsing, self-revoked bundles by expiry;
- token 403 rule; owner-only tabs hidden for view/edit shares; merge request (selection order, 2–50) and result;
- ASN check and patch (unchanged, change, clear, invalid refused, edit share never sends it), document fields `asn`, `is_split_source`, `version_number`;
- version parsing, PWA size label, version file names and multipart name sanitising, expected-version body, summaries;
- page info, rotate/move/changed, edit body (order, rotations of kept pages only, consent, version), split groups (removed pages, no empty groups), split body;
- related parsing, link candidates, link body refusing self and bad ids.

Test values are obviously fake (`"A".repeat(43)` link token, `example.test` hosts).

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554 (API 37) succeeded. Lint: 16 warnings, 1 hint — the baseline (plural-candidate warnings and three `mutableIntStateOf` hints in the new code were fixed). No server size, RAM, or CPU impact; page thumbnails use the server's existing cached 48 dpi previews.

## Not exercised

- The screens were not checked on the emulator: document detail and the Library selection need a signed-in server.
- The manual fixture scenario (grant/change/remove access for a person and a group, create/copy/share/revoke a link, token read-only view, bundle create and download, merge, page rotate/remove/reorder/save, signed-PDF consent, split, version upload/save/restore, related link/unlink, ASN save and conflict) is pending because the fixture backend needs an owner-created token.
- Still open on Android: using an existing document as a new version (`/versions/from-document`), previewing an older version inside the app (it is saved to a file), and printing labels.

## Independent review

Done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

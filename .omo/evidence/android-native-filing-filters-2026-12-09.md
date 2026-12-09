# Native Android Library filing filters — 2026-12-09

## Scope

**Library → Filters** gains a **Filing** section with three selectors: sender, document type, and tag. Each opens a single-choice list (Any first, then the account's own items; a search field appears above six items). Nested tags read as paths, for example `Finance and taxes › Bank`; choosing a tag shows that its sub-tags are included, matching the API's tag-subtree filter. Choices load from `GET /api/correspondents`, `/api/document-types`, and `/api/tags` when Filters opens, with a Retry action if loading fails. Chosen IDs are sent as `correspondent_id`, `document_type_id`, and `tag_id` together with search, the other filters, and the paging cursor, only for the Library view. Shared, Inbox, Needs action, and Trash never receive them. Changing or signing out of an account clears the choices, the loaded options, and any in-flight option request; a chosen ID that no longer exists in the account is dropped when options load. IDs that are not UUIDs are refused before a request.

## Emulator scenario

The isolated HTTPS fixture backend (SQLite, 56 documents, user `pixeltest`; not the owner's archive) ran with a new 7-day certificate for `10.0.2.2`, because the previous one expired on 2026-12-08. A one-day personal API token was created for the scenario, kept only in the session scratchpad, revoked afterwards, and its file deleted. The API 37 arm64 emulator (1080 × 2424 / 422 dpi) used a temporary debug-only network-security overlay trusting that certificate.

- [Filters screen with the Filing section](android-native-filing-filters.png): Sender, Document type, and Tag each read "Any".
- The tag list showed `Android New Tag`, `Android Paid`, the starter tags, and nested paths such as `Events and travel › Bookings` and `Finance and taxes › Bank`. Typing `paid` narrowed it to [Any and Android Paid](android-native-tag-picker.png).
- Choosing `Android Paid` showed "Includes documents with its sub-tags". Choosing `Android Sender` and `Android Invoice` and applying listed [only `ripiano-test`](android-native-filing-filtered.png).
- Searching `page` with these filters showed "No documents match this search or these filters". Switching to Shared loaded without an error, so the owner-only filters were not sent there.
- **Clear filters** reset all three selectors to Any, and applying restored the full Library (`ripiano-test`, `page-fixture-051`, …).
- After choosing a tag, applying, and **Sign out**, reconnecting showed all three selectors back on Any.

The tag-subtree match itself is covered by the API tests; the fixture has no documents under a parent tag, so it was not exercised on the emulator.

## Checks

`NativeDocumentTest` adds four tests: filing IDs travel with search and cursor and never reach other views; non-UUID IDs are refused; choices from another account or deleted items are dropped; nested tags read as paths and a looping or missing parent stops safely. The overlay was removed and app data cleared before the distributable build. `:app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded with 22 connected tests and no new lint warnings. `apksigner verify` succeeded; `aapt` reported `io.ripiano.app.native`, version code 8, `0.1.0-native-test.8`; the APK contains no fixture certificate or network-security configuration. The clean APK installed over the test build and launched on the connection screen. SHA-256: `6fb7bb647594b364b679ec9a62cc953ab618b633a0f27db2d4193f6e4b51eeca`.

## Open

Independent review: pending (not performed). Physical Pixel 9a test: pending. Custom-field filters, saved views, shared-view filters, and the remaining parity gaps listed in [android-native-parity.md](../../docs/android-native-parity.md) are still open. This is a test build, not full parity or a production release.

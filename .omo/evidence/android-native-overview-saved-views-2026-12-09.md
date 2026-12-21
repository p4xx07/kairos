# Native Android Overview and saved views — 2026-12-09

## Scope

**Overview** (`NativeOverview.kt`, screen `overview`):

- Reached from a 48dp dashboard icon button (content description "Overview" / "Panoramica") in the Library header, next to **Refresh** and **Sign out**. The bottom NavigationBar keeps its five items so its labels are not squeezed at Pixel 9a width; the header's text buttons are unchanged. Hidden in selection mode. System back and **Back** return to the list.
- Data from `GET /api/overview`, the same endpoint as the PWA's OverviewPanel: tiles for documents (opens Library), size of originals, need action (opens Needs action), and waiting or being processed (pending + processing, with the split; falls back to `waiting` on older servers). A "Needs a look" / "All calm" card lists unreadable, partly readable, and duplicate documents (open Inbox) and overdue follow-ups (open Needs action); mailbox errors and failed workflow runs have no native screen yet, so they say "open the web app to check". It also shows the processing problem (worker not running or queue unreachable), whether the maintenance worker is down (archive owner only), last backup or "No backup yet" (owner) / "Backups are visible to the archive owner" (others), mailbox and active-workflow counts, and an untagged link that opens the Library with `is:untagged` (as the PWA does). Below that: a 12-month bar chart (one merged content description listing every month's count) and ranked lists for document types, most used tags, and sources.
- **Your dashboard**: pinned saved views (`dashboard_pinned`, up to six). Each card loads `GET /api/documents?view=documents&q=…&sort=newest&<filters>` (custom-field parameters included for own views, so the count matches the PWA) and shows the total and first three documents. Tapping a document opens it, and back returns to the Overview. Tapping the name or **Open all in Library** applies the view to the Library. Each card has its own loading or error state. **Manage saved searches** opens the saved-search screen.
- Loading (spinner), error (server message or fallback, with **Retry**), and empty states for the overview, collections, and charts. **Refresh** reloads everything.

**Saved searches** (`NativeSavedViews.kt`, screen `savedViews`):

- Reached from **Saved searches** next to **Filters** in Library, and from the Overview.
- Lists own views (`GET /api/saved-views`) and views shared with the person (`saved_views` of `GET /api/shared-filing`, "Shared by <name>"). If only the shared list fails, own views still show, with an error line.
- Tapping a card applies it: search text plus `NativeLibraryFilters` (dates, paper copy, sender, type, tag), keeping the current sort because saved views store none, then opens Library. Nothing is dropped silently: custom-field filters (`custom_field_id`/`custom_value`/`custom_min`/`custom_max`) are not in the native Library yet and are named in the notice and on the card. A shared view's sender/type/tag IDs belong to its owner and cannot filter the recipient's Library, so they are left out and named too. Invalid stored values (bad UUID, unknown paper-copy value, unreadable or reversed dates) are left out with a notice.
- **Save current search**: name (1–100), the Library's applied search and filters (`POST /api/saved-views`), with a note that sort is not saved. Server errors such as a duplicate name (409) are shown.
- Own views: **Pin to Overview** / **Unpin** (`PATCH dashboard_pinned`; hidden once six are pinned, and the server's limit message is shown if reached) and **Delete** with confirmation (`DELETE`). Shared views have no change actions. The detail path builder refuses non-own or non-UUID IDs.
- All requests are guarded by `accountGeneration` plus new overview, saved-view, and preview generations, and the new state is cleared in `invalidateAccountUi()`. These routes are not blocked for personal API tokens. Any 403 or other error shows the server message.
- English and Italian strings (with Italian `many` plural forms). No backend change and no new dependency. The new icon is an inline vector drawable.

Not ported: renaming a saved view, updating it with the current filters, sharing it, creating a collection directly on the Overview, the "open this dashboard first" device preference, and the Background jobs panel the PWA embeds in the Overview.

## Checks

New instrumented tests:

- `NativeOverviewTest` (5): totals, charts, sources sorting, health and owner detection, the attention list and its targets; the calm, non-owner, older-server case; zeros for empty or malformed responses; collection preview total and first three; size and month-label formatting.
- `NativeSavedViewsTest` (10): parsing own and shared views (owner name, invalid entries skipped); full mapping onto Library filters with the sort kept; custom fields reported while the rest still applies; a shared view's sender/type/tag left out but text, dates, and paper copy kept; invalid values dropped and reported; the collection path keeps custom fields for own views only; the save payload (trimmed, explicit nulls, no sort, no pin); payload rejection (name, search length, reversed dates); detail route only for own UUID views; a save → parse → apply round trip.

`./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded on the API 37 emulator: 45 connected tests (30 before + 15), 0 failures; unit tests passed. Lint is unchanged at 16 warnings and 1 hint. An early draft added one PluralsCandidate warning on the processing detail string; it was reworded before the final run. The debug APK installed and launched on the connection screen without a crash.

## Not exercised

The manual emulator scenario against the isolated fixture backend is pending, because the fixture needs an owner-created API token. Without a server the Overview and saved-search screens cannot be reached, so they have not been seen on a device: layout at Pixel 9a width (header icon plus the Filters / Saved searches / Select row, in Italian too), real counts, collection previews, applying, saving, pinning, and deleting. Physical Pixel 9a test: pending.

## Review

Independent review: done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

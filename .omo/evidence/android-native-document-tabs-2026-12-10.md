# Android native: document tab row reachable at any text size (2026-12-10)

## Defect
On the fixture run (1080x2424, 422 dpi emulator, English) the document tab row scrolled sideways: "Changes" was cut to "Chan" and the owner-only **More** chip (Custom details, Sharing, Pages & versions, Related, Paper) was off screen with no hint that the row scrolls.

## Change
- `NativeDocumentTabs.kt`: the row is a `FlowRow` (already used in the app, no new dependency) with 8dp spacing in both directions, so chips wrap onto further lines instead of scrolling. Each chip is a 48dp `Surface` with `Modifier.selectable`, one accessibility node with its selected state. Main tabs use `Role.Tab`; **More** uses `Role.DropdownList`, so it says it opens a menu and stays tappable for TalkBack while one of its sections is open (Compose drops the click action of a selected `Role.Tab`).
- Strings: the Details tab is labelled **Details** / **Dettagli** (`tab_details`); the unused `document_details` ("Document details" / "Dettagli del documento") was removed.

## Tests
- `NativeLargeTextTest.documentTabsStayOnScreenWithLargeText` (new): renders `DocumentTabs` with the detail screen's 24dp padding at font scale 1.0, 1.3, 2.0 in English and Italian for an owner (Preview open), an owner with Pages & versions open (More reads "More: Pages & versions" / "Altro: Pagine e versioni"), and a share. Through the accessibility tree it checks every chip is visible, fully inside the screen, at least 48dp tall, announced as a tab (More as a drop-down list), with the right selected state; More is clickable for the owner and absent for a share. Screenshots: `document-tabs-<owner|owner-pages|shared>-<lang>-<scale>.png` in the app's external files folder. Two are kept here: `android-native-document-tabs-owner-en-1.0.png` (all five chips, More on the second line) and `android-native-document-tabs-owner-it-2.0.png` (Italian at 2.0x with "Altro: Pagine e versioni" on its own line).
- Full run: `:app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` passed; 281 instrumented tests, 0 failures. Lint: 14 warnings, 1 hint (baseline 16 warnings, 1 hint); none in the changed files.

## Not exercised
- The tab row inside the full document screen against the fixture backend (needs an owner-created token); the composable is the same one `NativeActivity` uses.

## Independent review
Pending.

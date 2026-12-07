# Native Android filing creation — 2026-12-07

## Scope

The searchable native sender/type/tag pickers now offer **Create “name”** when the typed name is nonempty, at most 100 characters, and not already among the visible account's choices (case insensitive). Creating a sender or document type selects it. Creating a tag preserves the other tag selections in the dialog and selects the new tag. The document is filed when the owner taps **Save**. Server-side validation remains authoritative; a duplicate created concurrently returns an API error in the dialog.

## Manual scenario

- The isolated HTTPS fixture backend and the API 37 arm64 emulator at 1080 × 2424 / 422 dpi were restarted. The native app restored its encrypted test token and opened fixture document `ripiano-test`, which already had the `Android Paid` tag.
- In its tag picker, typing `Android New Tag` offered [Create “Android New Tag”](android-native-create-tag-action.png). Tapping it closed the picker and showed two selected tags. Tapping **Save** showed [Document saved](android-native-created-tag-saved.png).
- A direct read of the isolated SQLite fixture database found both `Android New Tag` and `Android Paid` linked to that document. No real user token or archive was involved.

## Checks and open work

`NativeDocumentTest` covers trimmed names, empty names, names over 100 characters, and case-insensitive duplicates. The temporary CA trust overlay used only for the emulator scenario was removed before the distributable APK was built. The clean build ran `:app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` successfully; all 15 connected tests passed. `apksigner verify` succeeded, `aapt` reported package `io.ripiano.app.native` with version code 4, and APK inspection found no local CA or test network configuration. The final APK installed and launched on the API 37 emulator. Its SHA-256 is `c2c0842e07b7b11b3d9e14cae42da4b0f430739a272af3dc90daca3cda7b34df`.

Native screens for editing/organizing vocabulary, nested tags, shared filing objects, and other PWA filing controls remain open. Independent review and a physical Pixel 9a test also remain open.

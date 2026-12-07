# Native Android document notes — 2026-12-07

## Scope

The native document screen loads notes through the paginated `/api/documents/{id}/notes` endpoint. Anyone who can read the document can see its notes. Owners and edit recipients can add a note of 1–2000 trimmed characters; view-only recipients have no add control. The app preserves a failed draft, prevents a second submission while a request is pending, and clears note state when leaving a document or switching accounts. Note deletion remains open.

## Manual scenario

- An isolated HTTPS backend served fixture owner `pixeltest` and an API 37 arm64 emulator at 1080 × 2424 / 422 dpi. A temporary debug-only trust overlay let the emulator reach the fixture. The app connected with a one-day fixture token and opened document `ripiano-test`.
- The native document screen initially showed **No notes yet**. A note was entered and **Add note** tapped. The UI showed **Note added** and then [the new note with its author and date](android-native-note-added.png).
- An isolated SQLite database query found `Android note from native testz` authored by `pixeltest` on the same document. The trailing `z` came from the emulator's `adb input text` method and is part of the test fixture text, not an app transformation.

## Checks and open work

`NativeDocumentTest` covers parsing the note body, author, and next-page offset. After removing the temporary trust overlay, `:app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded with 16 connected tests. `apksigner verify` succeeded; `aapt` reported package `io.ripiano.app.native` with version code 5; APK inspection found no local CA or test network configuration. The clean APK installed and launched on the emulator. SHA-256: `a6af1fe49dcb88185d5d5f85b11e26ccf884576b1a813f37c47f01c338bc4668`.

Independent review, pagination with more than 50 actual notes, note deletion, and physical Pixel 9a validation remain open.

# Native Android document sections — 2026-12-08

## Scope

The document screen now has three native sections: Preview, Document details, and Notes. Opening a document starts in Preview. Selecting another section starts at its top, keeps the document's drafts and loaded data in activity state, and keeps system Back on the document route. The section controls can scroll horizontally when text is enlarged. The selected color follows Ripiano's green palette. The destructive Trash action follows the editable fields and Save action in Details.

## Emulator scenario

The API 37 arm64 emulator was configured at 1080 × 2424 / 422 dpi, near the Pixel 9a screen dimensions. Against an isolated HTTPS fixture backend, the app opened `ripiano-test` and showed its [PDF Preview with page navigation](android-native-document-preview-tab.png). Tapping **Document details** showed the [title and filing controls](android-native-document-details-tab.png) near the top. Tapping **Notes** showed the [note entry and an existing note](android-native-document-notes-tab.png) without scrolling through the full detail form. Returning to Preview showed the already loaded PDF. A temporary debug-only CA overlay was used for the fixture and removed before the distributable build.

## Checks and open work

After removing the temporary trust overlay, `:app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded with 16 connected tests. `apksigner verify` succeeded; `aapt` reported package `io.ripiano.app.native` with version code 6; APK inspection found no local CA or test network configuration. The clean APK installed and launched on the emulator. SHA-256: `be26ffd4b932e3940a4536cf819e212d4442bdc4ce5dc04b85371f246a0d0bc6`.

The document layout is a usability improvement, not full UI parity; some document actions still have no native route. Independent review, large-text visual validation, and physical Pixel 9a testing remain open.

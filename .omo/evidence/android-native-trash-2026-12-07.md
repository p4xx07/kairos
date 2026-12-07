# Native Android daily actions — 2026-12-07

## Scope

The native test client gained manual Library refresh, owner-only Trash and restore, and retry for a failed processing job. Restore is on each Trash list row because the API deliberately returns 404 for a trashed document's detail. The account transition now invalidates in-flight list, detail, edit, preview, and document-action callbacks and clears the previous account's visible query, draft, documents, and notices.

## Manual scenario on the isolated HTTPS backend

- On the API 37 arm64 emulator at the Pixel 9a's 1080 × 2424 / 422 dpi screen dimensions, connect with the isolated fixture account's personal API token. Search for `ripiano-test`, open the ready fixture, tap **Move to Trash**, and confirm. The API accepts the operation and the native UI reports success.
- Open Trash. The row appears with a [Restore document button](android-native-trash-restorable.png). Tap it. The native UI reports [Document restored and an empty Trash](android-native-trash-restored.png). The isolated database has `trashed_at = NULL` for the fixture afterward. A first implementation tried to open the Trash row and got the API's expected 404; the list-based restore fixes that actual workflow failure.
- The local backend and certificate were created only for emulator testing. No user archive or real token was used. The temporary CA trust overlay was removed before the distributable APK was built.

## Automated checks and remaining gates

- With the temporary test CA overlay, `:app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest` passed; 11 instrumentation tests include Trash state parsing. After removing that overlay, `:app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` passed, again with 11 instrumentation tests. `apksigner verify` passed and the APK contains neither `local_dev_ca` nor `local_test_network_security`. For the update, `versionCode` was raised to 2; the clean build and 11 instrumented tests passed again, and `adb install -r` replaced the previous app. The final APK SHA-256 is `7eba82755785fdf3afb7775bf94fbbaae2e964a942fb498ca5691a81da096a2d`.
- The retry UI and account-transition race guard were inspected in code; a slow-network race and a failed OCR job have not been manually reproduced. Independent review, a physical Pixel 9a check, full gateway authorization, and the remaining native PWA parity screens remain open.

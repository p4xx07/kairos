# Native Android document preview — 2026-12-07

## Slice

The separate Compose `NativeActivity` downloads a document original through the signed-in native API client and renders PDF pages and JPEG/PNG images with Android platform APIs. It keeps the download in private cache and deletes it when leaving the document, signing out, changing server, or destroying the activity. This is still a migration preview; the APK launcher remains the WebView prototype.

## Verification

- After removing local test trust configuration, `JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ANDROID_HOME=/Users/debotta/Library/Android/sdk ./gradlew :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug --no-daemon` passed on the API 37 arm64 emulator with 8 instrumentation tests (including two PDF pages in order and a PNG image), lint, and APK assembly.
- On the same emulator configured at 1080 × 2424 / 422 dpi, signed in to an isolated local HTTPS Ripiano backend, searched for `shared-images`, opened the original document, and observed page 1 red and page 2 blue through the native detail screen: [page 1](android-native-preview-page1.png), [page 2](android-native-preview-page2.png).
- The local self-signed certificate was trusted only by a temporary debug-only network-security config for this manual test. That config and certificate were removed before final build and are not part of the deliverable.
- `unzip -l apps/android/app/build/outputs/apk/debug/app-debug.apk | rg 'local_dev_ca|local_test_network_security'` returned no matches.

## Open gates

- No independent review has been recorded for this slice.
- No physical Pixel 9a validation. Native gateway authorization and the rest of the PWA actions remain unimplemented.
- The save/export action was added in the next slice; see [save evidence](android-native-save-2026-12-07.md).

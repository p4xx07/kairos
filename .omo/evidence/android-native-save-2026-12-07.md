# Native Android document save — 2026-12-07

## Slice

The separate Compose detail screen offers Save original and, when an archive version exists, Save archive. An authenticated native download is held temporarily in private cache; Android's system document picker chooses the destination. The temporary file is deleted after copy, cancellation, account/server change, or activity destruction. The launcher is still the WebView prototype.

## Verification

- After removing local test trust configuration, `JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ANDROID_HOME=/Users/debotta/Library/Android/sdk ./gradlew :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug --no-daemon` passed on the API 37 arm64 emulator with 9 instrumentation tests (including a MediaStore round-trip proving saved bytes match the source and the private temporary file is removed), lint, and APK assembly.
- Manual scenario against an isolated HTTPS Ripiano backend: signed in, searched for `shared-images`, opened the native PDF detail, tapped Save original, selected Downloads in Android's document picker, and saw [the success state](android-native-save-success.png). `adb shell ls -l /sdcard/Download/shared-images.pdf` showed 4,846 bytes. After pulling it, `pdfinfo` reported two A4 pages (595 × 842 pt).
- The local self-signed certificate was trusted only by a temporary debug-only network-security config for this manual test. It was removed before the final build and is not included in the APK.
- `unzip -l apps/android/app/build/outputs/apk/debug/app-debug.apk | rg 'local_dev_ca|local_test_network_security'` returned no matches.

## Open gates

- No independent review has been recorded for this slice.
- Save archive was not manually exercised because the test document had no processed archive version.
- No physical Pixel 9a validation. Native gateway authorization and the rest of the PWA actions remain unimplemented.

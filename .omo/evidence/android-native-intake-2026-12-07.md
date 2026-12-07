# Android native migration and share intake — 2026-12-07

Branch: `codex/initial-implementation`. This is a migration slice, **not** a completed native client or release APK. The old WebView activity remains the launcher.

## What changed

- Added a separate Compose `NativeActivity` preview with HTTPS server setup, owner setup, sign-in including a two-step code, and a basic native Library/document path. The native HTTP client stores session cookies encrypted with Android Keystore and does not render server pages.
- Registered PDF/image `ACTION_SEND` and image `ACTION_SEND_MULTIPLE` on the preview activity. Shares are copied to private storage before showing a queued message. Multiple images become a single A4 PDF in the sent order. Pending files are partitioned by server and signed-in account; files received while signed out require explicit account binding. Each upload carries a stable UUID and the original stays queued until the server returns a JSON document ID.
- Added an adaptive launcher/share icon based on the existing Ripiano folder mark. The GitHub Actions artifact is named `ripiano-android-webview-prototype` until parity is reached.

## Verification

- Built and ran `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:assembleDebug :app:lintDebug --no-daemon` with Java 17 and Android SDK 36. **BUILD SUCCESSFUL**; the two new instrumented share tests passed on an API 37 arm64 emulator. After a resource text correction, `:app:assembleDebug :app:lintDebug` also passed. Android lint reports 0 errors, 14 warnings and 1 hint in `apps/android/app/build/reports/lint-results-debug.txt`; the remaining warnings include the existing WebView launcher and the Android target level.
- Configured the emulator to 1080 × 2424 at 422 dpi, matching the Pixel 9a display dimensions. No phone was connected. The [native server screen](android-native-preview-pixel9a.png) rendered without a WebView.
- Android's package resolver listed `io.ripiano.app.NativeActivity` for a PDF `ACTION_SEND` and a JPEG `ACTION_SEND_MULTIPLE`.
- In Google Photos, selected two local test images and opened Android's share sheet. Ripiano appeared as a target. Sending them to the preview staged one PDF. `pdfinfo` reported two A4 pages (595 × 842 pt); [page 1](android-share-page1.png) was red and [page 2](android-share-page2.png) was blue, matching selection order.
- An Android `ACTION_SEND` for a local PDF with read grant staged a private `__ripiano-test.pdf` file. The instrumented test separately verified that a single PDF is byte-for-byte copied and that an unassigned file is invisible to both accounts until explicitly bound to one.
- An initial instrumented test failed because it counted earlier manual shares in the same emulator. The test now uses an isolated private root and passed on rerun; this was test contamination, not a product failure.

## Open gates and review

- The upload path has **not** been exercised against a live authenticated Ripiano server or the optional Authelia gateway. A JSON confirmation check protects the pending file from being deleted on an HTML gateway response, but this needs end-to-end testing.
- Most PWA functions, native scanner integration with the new UI, account/gateway pairing, accessibility, dark themes, and tablet layout remain to be built. The existing launcher is still WebView. No native release APK is ready.
- The emulator uses Android API 37 with Pixel 9a screen dimensions; it is not Pixel 9a hardware. Real-phone capture, share-sheet, and layout checks remain open.
- Independent review required by `AGENTS.md` is pending. This file records test evidence and the author's self-check only; it is not an independent approval.

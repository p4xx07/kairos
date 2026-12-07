# Native Android test build — usable intake slice, 2026-12-07

## Scope

`NativeActivity` is now the sole launcher and Android share target. The WebView activity and AndroidX WebKit dependency were removed. The test build supports direct Ripiano sign-in or a personal API token for basic use through the optional Authelia gateway. Tokens are encrypted with an Android Keystore key, isolated from session cookies, partition pending files by token fingerprint, and are cleared on sign-out. The server's existing token policy continues to block privileged and outbound operations.

## Evidence

- Android SDK 36 build with Java 17: `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` passed after switching the launcher. `aapt dump badging` named `io.ripiano.app.NativeActivity` as the launchable activity; `adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER io.ripiano.app` resolved to `NativeActivity`. The APK installed and the native server screen opened in the API 37 arm64 emulator configured at 1080 × 2424 / 422 dpi.
- An isolated local HTTPS Ripiano backend had a one-day personal API token for fixture account `pixeltest`. Entering the server and token in the native screen reached [the Library](android-native-token-library.png) without a browser session. Picking a PDF from Android Downloads uploaded it through the token and showed [success with the new document](android-native-token-upload.png). Force-stopping and reopening the app restored the encrypted token and loaded [the Library again](android-native-token-restored.png).
- The upload was against the local Django API token middleware. The external Traefik gateway's `Authorization: Token ...` bypass rule was inspected but the real Raspberry Pi gateway was not available for a live end-to-end test.
- The final debug APK uses `io.ripiano.app.native` and the launcher label `Ripiano Native Test`, so it installs beside the older WebView package. After removing the temporary local certificate trust config, `:app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` passed, including 10 instrumentation tests. `aapt dump badging` reported package `io.ripiano.app.native` and launchable `io.ripiano.app.NativeActivity`; the final APK installed and opened the native server screen. `apksigner verify` passed and `unzip -l ... | rg 'local_dev_ca|local_test_network_security'` returned no matches.
- Earlier slices exercised PDF/image share order, native scanner and pickers, document editing, paging, preview, and saving an original: [intake](android-native-intake-2026-12-07.md), [picker](android-native-picker-2026-12-07.md), [document](android-native-document-2026-12-07.md), [paging](android-native-library-paging-2026-12-07.md), [preview](android-native-preview-2026-12-07.md), [save](android-native-save-2026-12-07.md).

## Open gates

- The personal API token is an interim basic-access option. Full PWA parity needs a browser-to-app gateway authorization exchange and native screens for privileged actions.
- Physical Pixel 9a validation and independent review remain pending. The APK is a test build, not a production release.

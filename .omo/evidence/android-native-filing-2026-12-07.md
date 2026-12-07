# Native Android filing — 2026-12-07

## Scope

The owner document detail now loads sender, document type, and tag choices from Ripiano and offers native searchable pickers. Selected values are sent in the existing version-checked PATCH only when changed. Tags are selected together and committed with **Done**; cancelling the picker leaves the draft unchanged. Shared edit access keeps its existing title/date/follow-up fields and cannot send owner filing IDs from this client.

## Manual scenario

An isolated HTTPS backend served fixture owner `pixeltest`. The Android API 37 arm64 emulator was configured at 1080 × 2424 / 422 dpi to match the Pixel 9a screen. Three fixture metadata items were created through Ripiano's API: `Android Sender`, `Android Invoice`, and `Android Paid`. The app loaded the choices using a fixture personal token, selected all three in native pickers, and showed the [chosen values](android-native-filing-chosen.png). Tapping **Save** showed [Document saved](android-native-filing-saved.png). A fresh API list response for fixture `ripiano-test` contained the selected sender ID/name, type ID/name, and tag ID/name; a second document with the same title remained unchanged.

The test backend, token, and CA are isolated local fixtures. The CA trust overlay used for emulator traffic was removed before the distributable APK build.

## Checks and open work

`NativeDocumentTest` covers selective filing PATCH, clearing fields, and owner-only filing when a shared recipient edits. After removing the temporary CA overlay, `:app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` passed, including 14 instrumentation tests. `apksigner verify` passed; `aapt dump badging` reports `io.ripiano.app.native`, version code 3 and version name `0.1.0-native-test.3`. The clean APK installed with `adb install -r`, and neither `local_dev_ca` nor `local_test_network_security` is inside it. SHA-256: `b767a1a085c65904df02019b5eccf74ea69a18f3151852eeb232adc59926fe14`.

Creating/renaming vocabulary entries, shared filing-object permissions, physical-copy filing, and the rest of the PWA metadata surface still need native UI. Independent review and a physical Pixel 9a run remain open.

# Native Android Library filters — 2026-12-08

## Scope

The Library now has a native [Filters screen](android-native-library-filters.png) for server-supported sort orders, document date boundaries, and paper-copy status. The Apply action remains visible at the bottom, and the selected sort is named even when its choice is offscreen in the horizontal row. Search text, applied filters, and the page cursor are sent together for each list request. Other views do not receive Library-only filter parameters. Invalid or reversed dates remain in the form with an error; Clear resets the draft and Apply reloads the full Library.

## Emulator scenario

An isolated HTTPS fixture backend with 56 documents served a temporary token to the API 37 arm64 emulator at 1080 × 2424 / 422 dpi. The native Library initially listed `ripiano-test` and `page-fixture-051` first. Choosing **Title: A–Z** and applying it showed [the list starting at `page-fixture-000`](android-native-library-sorted.png). Scrolling to the end of the first page showed `page-fixture-049` and **Load more**; tapping it appended `page-fixture-050` and `page-fixture-051` in the same order. Entering a 2026 start date excluded the fixture documents without document dates. Entering `2026-02-30` kept the form open with [a validation error](android-native-library-invalid-date.png). Choosing **Has paper copy** produced no matches for the digital fixture documents. Clearing and applying filters restored the default list.

## Checks and open work

`NativeDocumentTest` checks encoded search/cursor/filter parameters, isolation of filters from another view, valid dates, and invalid or reversed dates. The temporary debug-only CA trust overlay used for the emulator scenario was removed before the distributable build. `:app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded with 18 connected tests. After the final empty-state correction, `:app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded again with 18 connected tests. `apksigner verify` succeeded; `aapt` reported package `io.ripiano.app.native` with version code 7; APK inspection found no local CA or test network configuration. The clean APK installed and launched on the emulator. SHA-256: `87fc98adea4404b78acd305369666bfc52628907bdbea41504cf0ed7aa716dc4`.

Sender, type, tag and custom-field filter controls, saved searches, filter persistence, independent review, and a physical Pixel 9a test remain open.

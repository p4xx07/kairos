# Native Android Library pagination — 2026-12-07

Branch: `codex/initial-implementation`. The Compose Library is still a preview; the launcher remains the WebView prototype.

## Change

- The Library now retains the API's signed `next_cursor` and offers Load more. Page results append without duplicate IDs. Switching the view or submitting a new search invalidates an older response before it can replace the current list. A page request uses the search that was actually submitted, even if the person has typed an unsubmitted query afterward.

## Verification

- An isolated local SQLite Ripiano instance contained 55 documents for the test account. On the API 37 arm64 emulator at 1080 × 2424, the first API page displayed 50 documents and [Load more](android-native-library-load-more.png). Tapping it exposed the remaining five, including the three earlier intake test documents, and the button disappeared at the [end of the list](android-native-library-page-two.png).
- An Android instrumentation test verifies cursor extraction, a null end cursor, and duplicate removal when appending two pages. After removing the temporary local certificate, `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:assembleDebug :app:lintDebug --no-daemon` passed with six instrumented tests on the emulator. Lint reports 0 errors, 14 warnings and 1 hint. The final APK contains no local test certificate or network override.

## Open gates

- Search sort/filter controls, saved views, bulk actions, offline paging behavior, and large-library performance remain native parity work. Real Pixel 9a validation is open.
- Independent review required by `AGENTS.md` is pending; this is author test evidence only.

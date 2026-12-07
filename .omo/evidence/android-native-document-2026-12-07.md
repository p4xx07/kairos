# Native Android document detail — 2026-12-07

Branch: `codex/initial-implementation`. This is a native preview slice; the launcher remains the WebView prototype and PWA parity is still open.

## Change

- The Compose detail screen reads `access` and `edit_version` from the document response. A view-only document shows text without edit controls. An editable document exposes title, document date, follow-up state, due date, and action note.
- PATCH sends only changed fields with the server edit version. An unchanged Save does not call the API, avoiding an unnecessary history entry or workflow trigger. A 409 response tells the person to reopen the document. The document JSON model is separate from the activity and treats nullable dates as empty text.
- The five Library destinations now use vector icons adapted from Material Symbols. The source commit and Apache 2.0 terms are recorded under `apps/android/third_party/material_symbols`.

## Verification

- On the API 37 arm64 emulator, the [detail screen](android-native-document-detail.png) rendered at 1080 × 2424. Through the actual local HTTPS Ripiano backend, the preview changed `shared-document` to `shared-document checked` and set its follow-up state to `open`. A direct query of the isolated SQLite test database confirmed both values. The native Needs action tab then showed the renamed document. The [Library navigation screenshot](android-native-library-navigation.png) shows the vector icons.
- After removing the temporary local test certificate configuration, `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:assembleDebug :app:lintDebug --no-daemon` passed. Five instrumented tests passed, including tests for selective PATCH fields, null date handling, and blocking view-only edit construction. Lint reports 0 errors, 14 warnings and 1 hint.
- A first lint run while the temporary test certificate was present failed because its throwaway network XML omitted `includeSubdomains`. The certificate and XML were removed, and the clean build passed. They are absent from the source tree and final APK.

## Open gates

- Native date selection is still a text field; the full PWA detail actions, files/preview, edit conflict resolution, permissions across two accounts, gateway, accessibility, dark themes, and physical Pixel 9a validation remain open.
- Independent review required by `AGENTS.md` is pending. This file records author testing and self-check only.

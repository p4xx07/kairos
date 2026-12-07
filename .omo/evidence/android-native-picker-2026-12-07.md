# Native Android picker, scanner, and upload — 2026-12-07

Branch: `codex/initial-implementation`. This is a migration slice. The WebView prototype remains the launcher, and the native client does not yet have PWA parity.

## Change

- Added Scan, PDFs, and Photos actions to the Compose Library. PDF selection queues separate documents; multiple photos queue one ordered PDF. The scanner returns a PDF to the same private, account-partitioned queue. The selected server and account are saved across an Activity recreation while a picker or scanner is open.
- Changed both the native preview and the older WebView scanner multipart uploads to stream with an explicit `Content-Length`. During the live test, the earlier chunked request reached Django with an empty `request.FILES` and returned `400 Missing document file`. With the fixed length, the upload succeeded.
- The native UI now distinguishes an absent document date from the literal text `null` and offers Retry only while that account has pending files.

## Verification

- `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:assembleDebug :app:lintDebug --no-daemon` passed on the API 37 arm64 emulator. Three instrumented tests passed, including the selected PDF/photo grouping test.
- A separate SQLite database and media root under `/private/tmp` served the actual Django API over local HTTPS. A temporary debug-only test certificate was used to let the emulator trust that local endpoint; the certificate and network config were removed from the repository after testing. No user archive or NAS was contacted.
- The emulator completed owner setup via the native activity. Its Android file picker selected `ripiano-test.pdf`; the backend returned a document and the Library showed it. Android's system photo picker selected red then blue images; the backend stored one `shared-images` PDF with two A4 pages (`pdfinfo`: 595 × 842 pt). The ML Kit scanner opened, captured the emulator's synthetic camera scene, and stored one `shared-document` PDF. A database query found all three documents with source `android` and distinct scan UUIDs.
- The isolated backend had no running Redis/Celery worker. It accepted and durably stored originals, but OCR and archive generation were not exercised in this test.
- The [Library screenshot](android-native-intake-library.png) shows all three uploaded documents at 1080 × 2424, the Pixel 9a screen dimensions. The screenshot is from a generic emulator, not Pixel hardware.

## Open gates

- Scanner capture used the emulator's synthetic camera. Real Pixel 9a camera, gallery permission behavior, large scans, offline retry, app process death, gateway authorization, and another user's account remain untested.
- Most PWA screens are still absent from the native client. This is not a distributable native release.
- Independent review required by `AGENTS.md` is pending; this is author test evidence only.

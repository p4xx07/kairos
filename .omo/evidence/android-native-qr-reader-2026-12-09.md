# Native Android QR reader (pagoPA notices and Ripiano labels) — 2026-12-09

## Scope

Owner goal: get a document's data from its QR code without scanning the whole document.

- **Dependency (owner-approved)**: `com.google.android.gms:play-services-code-scanner:16.1.0`, the newest version Gradle resolved from Google Maven (`+` resolved to 16.1.0, then pinned). It brings `com.google.mlkit:barcode-scanning-common:17.0.0`; the scanner UI and model live in Play services, so the app needs no camera permission and the APK grows only slightly (debug APK 20 MB). No server change.
- **Library**: a **QR** button (QR icon + short label, full "Read QR code" description for screen readers) joins Scan / PDFs / Photos. The four buttons use narrow padding so the row fits a ~410 dp phone in English and Italian; labels wrap rather than truncate at large font sizes. `GmsBarcodeScanning` with QR + Data Matrix and auto-zoom. A scanner failure (no Play services, module download in progress) shows the API's error message, or a fallback.
- **pagoPA**: `NativePagoPa.parse` is a port of `services/api/archive/pagopa.py` (case/space tolerant, absent or zero amount = unknown, 18 + 11 ASCII digits, amount ≤ 11 digits, ≤ 200 characters). The sheet shows the amount (`NumberFormat` currency in EUR, app locale), the notice code grouped 4-4-4-4-2, the creditor fiscal code, and a title field (default "Avviso pagoPA", 300-character limit), with Create / Cancel. `POST /api/payment-notices` with `X-Ripiano-Client: android`: 201 → "Payment notice added" and opens the document on Details; 200 → "Already in Ripiano" and opens it; 409 → explains it is in Trash; 400 → server refused; other refusals show the server message.
- **Offline**: the durable queue is implemented (not the Retry-only fallback). Network errors, 5xx, 401, 408, 429, and gateway redirects keep the raw QR text in `files/pending-pagopa/<sha(server)>/<sha(account)>/<notice code>.json` (fsync + rename; one file per notice, so a repeat scan replaces it). The account key is the same one SharedImport uses (username, or the token fingerprint). `retryShared()` (sign-in, session refresh, Retry button, finished intake) also calls `NativeQrReader.retry()`, which sends only the signed-in server/account's queue: 201/200 delete the entry ("N saved payment notices added"), 409/400 delete it and say why, other refusals keep it and show the message, no answer stops until next time. Account changes bump an epoch so late answers are dropped.
- **Ripiano labels**: the PWA's `stickerCodeFrom` rule — a label address `http(s)://<any host>/…?sticker=CODE` or `?location=CODE` — plus bare printed codes (`R-XXXXXXXX`, `ABC-00042`, `L-XXXXXXXX`). Paper stickers → `GET /api/stickers/<code>` and the document opens on **Paper**; location labels → `GET /api/locations/lookup/<code>`, a dialog lists the paper documents there (tap opens Paper). 404 → "not found"; 410 (document in Trash) shows the server message.
- **Other text**: shown (first 2000 characters) with Copy and "This is not a pagoPA payment notice or a Ripiano label".
- **Document detail**: `NativeDocument.paymentNotices` parses `payment_notices`. **Details** shows a "pagoPA notice" card per notice: amount, grouped notice code, creditor fiscal code, each with Copy (amount copied as a plain number, notice code as 18 digits); **Mark paid**, or "Paid on <date>" (localized, device time zone) with **Undo** — hidden for view-only shares, which see "Not paid yet". `POST /api/documents/<id>/payment-notices/<notice>/paid` with `{"paid": true|false}`; the response replaces the document, and the follow-up draft follows the server when the person had not changed it.
- `NativeApi.requestWithStatus` returns the success status (201 vs 200) and takes extra headers; `request` is unchanged for callers.
- Strings in English and Italian; colours only from `Tone`; new QR glyph drawn for Ripiano (`drawable/qr_code.xml`).

## Tests

`NativeQrReaderTest` (20 instrumented tests); 128 connected tests in total, all passing:

- parser parity with `test_pagopa.py`: valid, case/space tolerance, "", "0", "000" and absent amount → unknown, and every rejected payload (17/19 digits, 10/12-digit fiscal code, letters, decimal and negative amounts, 12-digit amount, extra field, version 001, BOLLETTINO, Arabic-Indic digits, "PAGOPA", "", null, 42, 300 characters); 11-digit maximum accepted;
- 4-4-4-4-2 grouping; amount formatting (US/UK "€82.00", "€1,234.56"; Italian "1.234,56 €"; plain copy values); localized paid date and fallback;
- code recognition: pagoPA first; sticker/location addresses on any host, with other query parameters, fragments, and percent-encoding; bare codes; rejection of unrelated URLs, `?stickers=`, short codes, non-http schemes, unsafe codes, Wi-Fi QR text;
- request paths and bodies (payload, trimmed/omitted title, 300-character limit, client header, mark paid true/false);
- outcome mapping: 201, 200, 409, 400, 403, 502, 401, 302, IOException, no server;
- `payment_notices` parsing (amount, null amount, paid, broken entry skipped, missing list), sticker and location lookup parsing;
- queue: partitioned by server and account (other account, other server, empty account see nothing), one entry per notice code, broken files dropped, non-pagoPA text refused.

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554 (API 37) succeeded. Lint: 16 warnings, 1 hint — the baseline (one new `LocalContextResourcesRead` warning was fixed with `pluralStringResource`). The debug APK installs and starts on the emulator.

## Not exercised

- The Google code scanner screen itself (needs a camera image and Play services UI interaction) and the Library row at Pixel 9a width were not checked on screen: the Library needs a signed-in server.
- The manual fixture scenario (create from QR 201/200/409, offline queue then retry, sticker lookup, Mark paid / Undo, view-only share) is pending because the fixture backend needs an owner-created token.

## Independent review

Done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

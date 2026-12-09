# Native Android paper archive and physical locations — 2026-12-09

## Scope

Mirrors the PWA's `PhysicalPanel.tsx` (locations, paper categories, contents of a location) and the paper-copy section of `DocumentPanel.tsx`, against `services/api/archive/physical_views.py`. No server change and no new dependency.

- **Entry**: Library **⋮** → **Paper archive** (screen `paper`, state `NativeState.paper`, reset in `invalidateAccountUi`; every response checks the state object is still current). Documents opened from it return to it (`detailReturn = "paper"`) and the lists reload.
- **Paper copies tab**: every paper copy with code, category, document title, location or last known place, missing badge, **Open document** (opens the Paper tab) and **Label**. Filters: category, location (nested places included), missing only. Without a location the server pages `GET /api/documents?view=documents&copy_status=paper|missing[&q=sticker:PREFIX-]` and the copies come from each document's `physical_copies` (reserved codes left out, category/missing re-checked client-side for documents with several copies). With a location it pages `GET /api/locations/lookup/<code>` (present and missing lists with their own cursors). There is no "all copies" endpoint; the Library route already paginates and filters by paper status, so none was added.
- **Locations tab**: tree order with indentation and full path; add by name inside a chosen parent (`{name, parent_id}`) or by a typed path (`{path, parent_id}`, existing levels reused); **Edit** dialog renames and/or moves (`PATCH` with only the changed keys; the parent picker excludes the place and its descendants, as the server refuses cycles); **Delete location** is refused client-side when the place has children and otherwise confirmed, and the server's 409 messages (copies stored there, copies of trashed documents) are shown; **Contents** opens a location detail listing present and missing copies with "Show more"; **Label** for each place.
- **Categories tab**: list of prefixes and names, **Rename** (name only; `"prefix"` is never sent), add a category (prefix input keeps A–Z only, max 5; client rules mirror the server: `[A-Z]{3,5}`, not ASN/TAG, not already used; name 1–100).
- **Document Paper tab** (owner only, as before): each copy gains **Move** (choose a place or type a path; unchanged target → "already there"; missing copies say "mark it found first", reserved codes cannot move), **Label**, **History** (`GET /api/copies/<id>/history`: place, time, note, who), and **Replace label** (category choice + confirmation, `POST /api/copies/<id>/replace-label`; notice shows old → new code). A reserved code shows the hint and **Change code**. A document without any copy can **Reserve code** (`reserve_only: true`, using the category chosen in the Keep form). 404/409 refusals reload the copies so the card shows the current state.
- **Labels**: the server's `/api/copies/<id>/label` and `/api/locations/<id>/label` return HTML pages only (segno SVG inside), so labels are drawn natively. `NativeQrEncoder` is a pure-Kotlin ISO/IEC 18004 encoder (byte mode UTF-8, level M, versions 1–10, all eight masks with penalty-based choice). `NativeLabel.kt` draws the web label's 70 × 40 mm layout: 30 mm QR with a two-module quiet zone, brand line ("ripiano · <category>" or "ripiano · location"), heading (document title or location name, 3 lines), the code sized by a port of `code_font_pt`, and the location path shortened by a port of `label_path`. **Print sticker (70 × 40 mm)** and **Print on an A4 sheet** use `PrintManager` with a `PrintDocumentAdapter` writing a one-page `PdfDocument` (custom 70 × 40 mm media without margins, or ISO A4 with the label at true size and a light cut outline). **Save as PDF** and **Save as PNG image** (300 dpi) go through the existing system save dialog (`saveDownload`). **Share code** sends the code and address as text. The dialog shows a preview image with a content description. Label colours come from `Tone.labelInk` / `labelPaper` / `labelCut` (dark ink on white in every theme).
- **QR content**: `<app server origin>/?sticker=CODE` or `?location=CODE`, falling back to the bare code if the origin is unusable or too long. The server uses `PUBLIC_ORIGIN`; both are accepted by the app's QR reader and the PWA (`stickerCodeFrom` takes any host).
- **segno difference found**: segno 1.6.6 `write_padding_bits` adds a whole zero byte when the terminated bit stream is already byte-aligned (always the case in byte mode when the terminator fits). ISO/IEC 18004 7.4.10 adds none. Server labels therefore carry one extra 0x00 data codeword before the pad codewords; they still decode to the same text, so this is harmless and the server is unchanged. The app follows the standard.
- Token sessions: all paper routes are allowed for personal API tokens; any 403 shows the server's message or the standard "You do not have permission" text.
- Accessibility: buttons with 48 dp minimum height, per-item content descriptions ("Move paper copy MED-00042", "Label for Home / Shelf"), radio rows with `Role.RadioButton`. Strings in English and Italian (copy from the PWA locales).

## Tests

26 new instrumented tests; 212 connected tests in total, all passing on emulator-5554 (API 37).

- `NativeQrEncoderTest` (8): a full version-1 matrix and SHA-256 of version 3 (chosen mask and automatic mask), version 8 (version information, automatic mask) and version 10 (16-bit length) matrices, all equal to segno 1.6.6 output generated with `segno.make_qr(text, error="m", boost_error=False, mode="byte", …)` and its padding quirk patched to the standard rule; capacities and version choice (UTF-8 byte counting, too-long text refused); data codewords and pad bytes; finder, timing and dark-module presence for versions 1–10.
- `NativePaperTest` (18): location parsing (code, parent, depth), tree order, branch/move targets with a looping chain, new-location and patch requests (name vs path, parent, duplicates, cycles, only changed keys), category add/rename validation and prefix input, move requests (location, none, typed path, unchanged, missing, reserved), replace/reserve bodies, movement history parsing, location contents parsing and page merging, lookup paths with cursor validation, archive paths and filtering (reserved left out, category, missing), label addresses, `label_path` and `code_font_pt` parity with the server functions, and drawing a PNG (size, white paper, dark QR finder) and an A4 PDF.

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` succeeded. Lint: 16 warnings, 1 hint (baseline; two new `UseKtx` hints in the label code were fixed with `withTranslation` and `createBitmap`).

## Not exercised

- The Android print dialog with a real or PDF printer, the save dialog, and the share sheet were not driven on screen; the screens need a signed-in server.
- Scanning a printed app label with the QR reader or another phone camera was not done (matrix equality with segno is the evidence that it decodes).
- The manual fixture scenario (create/rename/move/delete locations, delete refusals, categories, move/replace/reserve, history, archive filters and paging) is pending because the fixture backend needs an owner-created token.

## Independent review

Pending.

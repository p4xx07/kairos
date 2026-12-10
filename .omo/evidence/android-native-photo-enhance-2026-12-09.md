# Native Android photo Enhance (auto-crop and filters) — 2026-12-09

## Scope

Owner request: photos received via **Share → Ripiano** and the **Photos** picker should be cropped to the page and made high-contrast like phone scanner apps. Before this slice `SharedImport.kt` placed images unchanged into a PDF. The ML Kit **Scan** flow (`SCANNER_MODE_FULL`, own crop and filters) is unchanged.

New files: `NativeEnhance.kt` (filters, preference store, page detection, homography warp), `NativePdfWriter.kt` (streaming image PDF writer), `NativePhotoReview.kt` (review controller and Compose screen), `NativeEnhanceTest.kt`. `SharedImport.kt` gains review staging, recovery, cancel, and send; `NativeActivity.kt` routes image shares and picked photos to the review and renders the screen over any other screen (no server needed). Strings in English and Italian. All colours come from the theme (`Tone`). No backend change, no new dependency (pure Kotlin on `Bitmap`/`IntArray`; no OpenCV).

**Detection** (on an oriented copy ≤ 800 px): luma → 5×5 box blur (integral image) → Otsu → largest bright 4-connected component → convex hull of its row extremes → largest-area quadrilateral on the hull (start from the extremes of x+y and x−y, then move each corner along the hull while the quad stays convex). Accepted only if the quad covers ≥ 20% of the image, is convex, every angle is 45–135°, it covers ≥ 90% of the hull (text lines are holes in the bright region, so the hull is the reference) and the region fills ≥ 50% of the hull, and it is not already the whole frame (all corners within 1.5%). Otherwise the whole photo is kept and the screen says so for that page. Corners are stored normalised and reused for the full-resolution page, so detection runs once per page.

**Warp**: output size from the longer opposite edges, capped at 2480 px (A4 at 300 dpi); `Matrix.setPolyToPoly` with four point pairs (a homography) and `Canvas.drawBitmap` with bilinear filtering. Full-resolution decode still uses power-of-two `inSampleSize` to ≤ 3000 px, so 12–50 MP photos stay bounded (largest working set ≈ one 3000 px bitmap, one 2480 px bitmap, and two or three `IntArray`s of that size).

**Filters**: Original; Enhanced (each channel divided by a smooth paper estimate — a 1/24 copy with ink removed by a 3×3 max filter, scaled back up — then the darks deepened, so shadows and colour casts become white paper); Grayscale (luma, 1–99% stretch); Black & white (Bradley adaptive threshold over an integral image, window 1/16 of the width, 15%; Int window sums are exact even if the table wraps).

**PDF**: written page by page by `ImagePdfWriter`: JPEG (quality 82, DCTDecode) for colour/grey pages, 1-bit DeviceGray Flate for Black & white (the gradient test page is < 80 KB for two pages including one JPEG page). Page long side 842 pt, aspect from the image. A single photo sent as Original with no crop is queued as the original bytes (JPEG/PNG), as before.

**Durability**: received images are copied (fsync) to `files/photo-review/<id>.staging/`, then `meta.json` (origin, account, name, type, page count) is written and the folder renamed to `<id>`; nothing is reported queued and nothing is uploaded yet. `<id>` becomes the queued file's UUID, which `NativeApi.upload` uses as the idempotency key, so one review gives exactly one document. Send writes `<id>__name.pdf.part` into the existing pending folder for that server/account, then a durable `sent` marker, renames the part into the queue, and deletes the review folder. A restart after the marker completes the rename instead of reopening the review; before it, the review reopens. Cancel (button or system back), also during processing (checked between pages and just before the marker), deletes the part and the review folder. Image work runs on one process-wide thread, so a Send started by a destroyed activity finishes before a new activity looks at the same session. On start or recreation the oldest waiting review reopens; a share that arrives while another review is open waits its turn. Upload success is still only reported after the API accepts the file (unchanged `retryShared`). Single shared PDFs skip the review and keep the old path.

**Screen**: title and help, large preview of the selected page, thumbnail strip (tab role, page x of n descriptions) for several pages, filter chips (48 dp) that apply to all pages, **Auto-crop** switch row (toggleable, switch role), preparing/progress text with a progress bar while sending, Cancel and Send. The filter and crop choice persist in SharedPreferences (`ripiano.photo_enhance`; default Enhanced + auto-crop on).

## Tests

`NativeEnhanceTest` (11 instrumented tests); 108 connected tests in total, all passing:

- a white page rotated 0°, 12°, −18° on a dark background with dense text lines: all four corners within 8 px;
- fallback (null) for a uniform image, a small bright patch, and a page that already fills the frame;
- the homography maps each quad corner onto the output rectangle (≤ 0.5 px); output size from edge lengths and the cap;
- warp output has paper, not background, inside every corner and keeps portrait orientation;
- adaptive threshold on a page lit from one side: text black in light and shadow, lit and shaded paper white, > 85% white;
- Enhanced turns lit and shaded paper white and keeps ink dark; Grayscale is neutral; Original returns the same bitmap;
- filter preference parsing (values, whitespace, unknown/null → Enhanced) and store round trip;
- PDF writer: a 1-bit page plus a JPEG page render with `PdfRenderer` (white paper, black line where expected), size < 80 KB;
- staging → previews → detection → Send (Black & white, crop) queues exactly one `<id>__shared-images.pdf` with two pages, progress 1, 2, and leaves no review; a recreated controller sees the staged session before Send;
- cancel during Send throws, queues nothing, and Cancel removes the session;
- a single Original photo without crop is queued byte-for-byte unchanged.

## Emulator run

Debug APK installed on emulator-5554 (API 37, 1080 × 2424). A generated 1600 × 1200 photo of a 9°-rotated page with text lines and uneven light on a dark desk ([input](android-native-photo-enhance-input-2026-12-09.jpg)) was shared with `am start -a android.intent.action.SEND -t image/jpeg --eu android.intent.extra.STREAM <uri>`. A MediaStore URI could not be read because the shell cannot grant read permission on it ("Could not read the shared file", the expected message for an unreadable share), so the photo was copied into the app's cache with `run-as` and shared as a `file://` URI. Screenshots:

- [Review, Enhanced, auto-cropped and straightened](android-native-photo-enhance-review-enhanced-2026-12-09.png)
- [Review, Black & white](android-native-photo-enhance-review-bw-2026-12-09.png)
- [After Send with no server: "Shared document saved on this device"](android-native-photo-enhance-sent-2026-12-09.png); the queued PDF ([page rendered on the Mac](android-native-photo-enhance-queued-pdf-page-2026-12-09.png)) was 106 KB, 758 × 1019 px.

Also exercised: the first version failed to detect this page (text holes broke the region-area check); the check now compares with the hull, and a dense-text test case was added. Force-stopping the app during review and relaunching reopened the same review with the remembered Black & white choice. Cancel removed the review folder. Warm detection takes about 16 ms and a filter change re-renders in under a second; the first run right after install took a few seconds while ART compiled the code. Test files were removed from the emulator afterwards.

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554 succeeded. Lint: 16 warnings, 1 hint — the baseline (five UseKtx warnings in the new code were fixed). APK size change is negligible (Kotlin and strings only); no server-side change, so no image size, RAM, or CPU impact on the server. On the phone, Send holds about one 3000 px and one 2480 px bitmap plus a few page-sized int arrays at a time.

## Not exercised

- Real camera photos (glare, low contrast between page and desk, pages touching the frame edge, busy backgrounds) on the owner's phone. A light page on a light desk is not detected and falls back to the whole photo.
- Upload of an enhanced PDF to the fixture backend (the fixture needs an owner-created token), and the **Photos** picker path on the emulator (it shares `stageReview` with the share path and is covered by the same tests).
- Manual corner adjustment and per-page filters are not offered (filters apply to all pages).

## Independent review

Done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

# Native Android filing management and appearance — 2026-12-09

## Scope

New files: `NativeFiling.kt` (models, pure payload/validation/tree helpers, `NativeFilingState`, and the `NativeFilingManager` request controller), `NativeFilingUi.kt` (Tags & filing screen and dialogs), `NativeTheme.kt` (theme and language preferences, `NativeAppearanceStore`, light/dark/AMOLED palettes, `RipianoTheme`, `Tone`), and `NativeSettings.kt` (Appearance and language screen). `NativeActivity.kt` gains the header menu, two screens, the account reset of the filing state, the theme wrapper, edge-to-edge system bars, and the locale hook. No backend change, no new dependency.

**Navigation.** The Library header now shows the Overview icon, **Refresh**, and a **⋮** menu (content description "More options") with **Tags & filing**, **Appearance and language**, and **Sign out**, which keeps the header to three controls at Pixel 9a width. **Appearance and language** is also a text button on the connect and sign-in screens. System back leaves both screens.

**Tags & filing** (PWA `TagPanel.tsx`, `FilingVocabularyPanel.tsx`, `CustomFieldsPanel.tsx`, `StoragePathsPanel.tsx`; API `metadata_views.py`, `custom_field_views.py`, `storage_path_views.py`). Five chips switch section; everything loads once from `/api/tags`, `/api/correspondents`, `/api/document-types`, `/api/custom-fields`, and `/api/storage-paths` (a storage-path failure only affects that section).

- **Tags**: tree order (parents first, siblings by name, indent per level, colour dot, parent path under the name); orphaned or looping parent chains still show at top level. Create with name or `Home / Utilities / Bills` path (sent as `path`, like the PWA), **Under:** parent picker, and a nine-colour palette (48 dp radio targets with colour names). Tap a tag to rename, recolour, or move it (the picker lists only tags outside its own branch, plus Top level); one `PATCH /api/tags/<id>` carries only the changed `name`/`color`/`parent_id` (`null` for top level). Delete asks for confirmation ("It will be removed from all documents. Move or delete its nested tags first."). **Add missing starter tags** calls `POST /api/tags/starter` and reports the added count or "All starter tags are already here."
- **Senders** and **Document types**: add, rename, delete (with the PWA's "Remove it from documents first if it is in use" confirmation); the server's 409 message is shown when an item is still used.
- **Custom fields**: add (name + Text/Number/Date/Yes-or-no chips), rename (`PATCH /api/custom-fields/<id>`), delete with "Only fields that no document or saved search uses can be deleted"; type change is pointed to the web app.
- **Storage paths**: list with template and document count; add name + template with the server's placeholder list shown; delete with confirmation.
- Client checks mirror the server: names 1–100 characters and not already used (ignoring case), tag paths of 1–12 parts of 1–100 characters, `#rrggbb` colours, no tag inside itself or its children, templates up to 200 characters without leading `/`, `\`, empty, `.` or `..` parts, known placeholders, at most 6 levels. Unchanged edits just close the dialog.
- After any change, the screen reloads, the Library choices and document filing options are marked for reload, and a deleted sender/type/tag is removed from the active Library filter. Requests are dropped if the account changed (`NativeFilingState` is replaced in `invalidateAccountUi`). A 403 shows the server message or "This sign-in cannot change filing choices. Use the web app." (personal API tokens can reach these routes today).

**Appearance and language** (PWA `theme.ts` and the App shell's appearance/language controls):

- Theme **Use device setting / Light / Dark / AMOLED black**, stored in SharedPreferences `ripiano.appearance` with the PWA's values. Dark uses the PWA's dark tokens from `style.css` (canvas `#101a14`, surface `#1b291f`, primary `#86c995`, danger `#f1aa9e`…); AMOLED uses a pure black background with near-black cards. The whole Compose tree uses `RipianoTheme`; status and navigation bars switch via `enableEdgeToEdge` (activity library already in use). A `values-night` window theme avoids a white flash before Compose draws.
- Every hard-coded colour in `NativeActivity.kt`, `NativeBulk.kt`, `NativeOverview.kt`, `NativeSavedViews.kt`, and `NativeDocumentExtrasUi.kt` (muted text, errors, error/notice/warning cards, white cards, selection, dividers, chart bars) now reads from `Tone`/`LocalRipianoColors`.
- Language **Use device language / English / Italiano**: Android 13+ uses `LocaleManager.applicationLocales` (with `res/xml/locales_config.xml`, so it also appears in system per-app language settings); Android 8–12 wraps the activity context in `attachBaseContext` and recreates. No AppCompat. `bundle { language { enableSplit = false } }` keeps all languages in a bundle build. A language change restarts the activity on API 37 despite the manifest's `configChanges`, so the Settings screen is restored after the restart; dark-mode changes (`uiMode`) no longer restart the activity and lose the current screen.

## Tests

`NativeFilingTest` (13) and `NativeThemeTest` (6) instrumented tests, 77 connected tests in total, all passing:

- tag parsing (invalid colour falls back, nameless rows dropped), tree order/depth/path, orphans and loops, branch and move targets;
- create-tag payloads (name vs path, parent/null, colour) and refusals (empty, too long, duplicate incl. last path part, bad path, 13 levels, bad colour, unknown parent);
- tag PATCH sends only changes, lowercases colour, `null` for top level, refuses loops/self/unknown parent, duplicates, empty name, bad colour, and allows a case-only rename;
- palette validity/uniqueness and ARGB parsing; sender/type payloads, rename/unchanged/duplicate rules and paths; custom-field create/rename rules; storage-path parsing and template validation (each server rule);
- theme/language preference parsing, locale-tag mapping, system-theme resolution, SharedPreferences round trip, palette choice (AMOLED background is black), and WCAG contrast (ink ≥ 7:1; muted, accent, danger ≥ 4.5:1 on background and cards; text on error/notice/warning/selected containers ≥ 4.5:1) for all three palettes.

## Build

From `apps/android`: `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554 (API 37, Pixel 9a size) succeeded. Lint: 16 warnings, 1 hint, the same as the baseline (two new UseKtx and one AppBundleLocaleChanges warning were fixed). APK size change is negligible (a few composables and strings).

Emulator scenario (no backend): connect screen → **Appearance and language** → AMOLED black (black background, light status icons), Italiano (whole UI in Italian, the Settings screen stays open after the restart), English, Dark, Use device language, Use device setting; toggling system night mode switched the colours without restarting. The emulator was left on device theme and language.

## Not exercised

- The Tags & filing screen and the header menu need a signed-in account; they were not exercised against a server. The fixture scenario (create nested tag with path and colour, move, rename, delete with child refusal, starter tags, sender/type/field/path add-rename-delete, 409 messages) is pending because the fixture needs an owner-created token.
- Android 8–12 language path (context wrapping + recreate) was not run; only API 37.
- Dark/AMOLED screens other than Settings were not visually checked.

## Open on Android

Physical locations (create, nest, label print), tag matching phrases and match modes, tag barcodes and label printing, sender/type filing rules, sharing filing items, learned filing, custom field type changes.

## Independent review

Done 2026-12-10, see [android-native-review-2026-12-10.md](android-native-review-2026-12-10.md) (no Critical/High; M1 and L2–L4 fixed in the Android app, L1 and L5 fixed on the server in 055461a).

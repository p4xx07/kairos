# Rename to Kairos and the wing mark — 2026-12-10

Owner request: rename the product from Ripiano to Kairos everywhere, keep the running server, its data, and its phones working, integrate the wing logo from `design/kairos/CLAUDE_HANDOFF.md`, and ship Android test build 11 (decision D17). <!-- legacy name -->

## What changed

- **Server:** Django project module `services/api/kairos` (settings, urls, wsgi, celery; `DJANGO_SETTINGS_MODULE=kairos.settings`), `kairos-api` package name, Dockerfile user and labels, copy in English and Italian, label brand text, export file names, MCP server name, OpenAPI `x-kairos-contract`.
- **Settings:** `archive/env.py` reads `KAIROS_<NAME>` first and the older prefix second (one helper used by `settings.py`, the health probe, and the embedder). Both Compose files pass `KAIROS_*` to the containers with a nested fallback to the older variables, so an existing stack environment keeps working; the web image's `real-ip.sh` does the same for the trusted proxies.
- **Credentials:** new personal API tokens start `kai_`, phone credentials `kaid_`, agent tokens `kaia_`; existing `rip_`, `ripd_`, and `rpa_` ones are still accepted (server, Android, local classifier). <!-- legacy name -->
- **App sign-in:** the Kairos app uses client `kairos-android` and `io.kairos.app:/auth`; the server also accepts the older app's client with its own address only (a crossed pair is refused).
- **Request headers:** `X-Kairos-Client`, `X-Kairos-Scan-ID`, `X-Kairos-Forwarded`, with the older headers still read (`archive/client_headers.py`).
- **Exports:** written as `kairos-export`; older export folders still import.
- **Stored messages:** messages stored by older releases are still translated to Italian.
- **Web:** names, manifests, wordmark "Kairos" with the wing (inline SVG, `currentColor`), favicons 16/32 (`icon-16.png`, `icon-32.png`), Apple touch 180 (`icon-180.png`), manifest `any` 192/512 (transparent wing) and `maskable` 192/512 (`icon-maskable-*.png`). Browser settings saved under the old key prefix are moved once at start (`public/boot.js`); the pending-upload IndexedDB keeps its name so waiting uploads are not lost.
- **Android:** package `io.kairos.app` (sources moved), test app `io.kairos.app.native`, label **Kairos** (the header keeps **Test build**), adaptive icon `kairos_launcher` (transparent foreground from `kairos-android-foreground-432.png` plus density renders of the same master, background colour `#073844`, monochrome layer for themed icons), legacy densities from `kairos-mark-{48..192}.png`, and the wing beside the name in the header. Persisted preference files and the keystore alias were renamed without migration: the new application ID starts with empty app storage, so there is nothing to migrate. Version 11 / `0.1.0-native-test.11`.
- **QR encoder:** the renamed test address exposed a scoring difference from segno (finder-like runs were scored up to twice). `NativeQrEncoder.penalty` now counts them as segno does; references were regenerated with segno (the generator reproduced the old references exactly before producing the new ones).
- **Gateway:** routers use `{{ env "KAIROS_SUBDOMAIN" }}` (default `kairos`, set it to keep an older subdomain); the public icon rule also lets `icon-maskable-*.png` through; `KAIROS_PORT` falls back to the older port variable.
- **Docs and evidence:** prose renamed. Literal paths outside the repository (temporary folders, the scratch folder, the local checkout folder) are left as recorded; absolute paths into the checkout became repo-relative.

## Contrast

| Mark | Background | Ratio |
| --- | --- | --- |
| Wing `#FFBA45` | sidebar light `#173B30` / dark `#14251B` / AMOLED black | 7.25 / 9.43 / 12.36 |
| Wing `#A86400` (light canvas only) | paper `#F8F7F2` (web sign-in, Android header) | 4.36 |
| Wing `#FFBA45` | dark canvas `#101A14` / launcher background `#073844` | 10.48 / 7.45 |

Gold on the light canvas would be 1.58:1, so light surfaces use the deeper amber.

## Places the old name remains (each marked `legacy name`)

Server `archive/env.py`, `api_tokens.py`, `app_auth.py`, `mcp_server.py`, `client_headers.py`, `portable.py`, `api_language.py`, `fulltext.py` (SQL function created by migrations 0055/0056), `semantic.py` (existing table), `mail.py` (mail-secret key derivation), `two_factor.py` (admin session flag); web `boot.js`, `uploadQueue.ts`, `real-ip.sh`; Android `NativeAppAuth.kt` prefixes; local classifier; both Compose files (project, volume, and database names and the variable fallbacks); gateway compose; tests of the compatibility paths; deploy/gateway/classifier/user-guide notes and D17. Unmarked by necessity: migration files 0055, 0056, 0061 (not rewritten), `apps/web/package-lock.json` (lock files are off limits to the agent; `npm ci` accepts the name difference), `.env.example` (the agent may not read `.env*` files; it was restored to its previous content and still uses the older names, which both Compose files accept), `.github/workflows/verify-and-publish.yml` (patch handed to the owner), two binary QA artifacts, and literal historical paths.

## Verification

- Server: `RIPIANO_DEBUG=1` and `KAIROS_DEBUG=1` runs, 598 passed / 18 skipped each (baseline 581 passed; 17 new tests in `test_kairos_names.py`); `makemigrations --check` no changes; `manage.py check` clean. <!-- legacy name -->
- Local classifier: 10 unittest tests pass (2 new for the older setup).
- Web: `npm run build` passes (no unit test runner; Playwright e2e needs a live stack and was not run).
- Compose: `docker compose config` passes for both Compose files with a stack environment using only the older names and with one using only the new names (same database, volumes, and values); gateway compose resolves an older port variable.
- Android: `:app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` passes: 2 unit tests, 280 connected tests on emulator-5554 (API 37), lint 0 errors / 14 warnings / 1 hint (baseline 16 warnings). `apksigner verify` OK; `aapt dump badging`: `io.kairos.app.native`, versionCode 11, versionName `0.1.0-native-test.11`, label `Kairos`, icon `mipmap-anydpi-v26/kairos_launcher.xml`.
- Emulator: installed beside `io.ripiano.app.native` and `io.ripiano.app` (both still installed); the launcher and app drawer show the wing on dark teal, legible and not clipped; the first screen shows the amber wing, "Kairos", and "Test build". <!-- legacy name -->
- APK SHA-256: `e3ed76805e316f833dcaa5aaec5da7e3fae1a9e655a13c76fddc17c89c18a712`.

## Not exercised

A live server upgrade with real data, the real gateway with `KAIROS_SUBDOMAIN`, browser sign-in end to end from the new app (needs an owner-created account on an updated server), a pinned PWA and a 16 px browser tab, and the Pixel 9a. Independent review: pending.

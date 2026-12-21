# Kairos logo and app icon — handoff for Claude

The owner renamed the product **Kairos** and requested a minimal logo that stays legible as a 16 px favicon and also serves as the Android/PWA app icon. This folder contains finished vector masters and rendered PNGs. The current native/web source files were **not** changed because you are working on them concurrently.

## Design

The owner approved the **swept three-feather wing** in `kairos-approved-concept.png`. The wing refers to Kairos's [winged depiction](https://www.ias.edu/ideas/baert-kairos) and the fleeting right moment. The latest owner instruction is to **use the wing without a background**. The canonical logo is the transparent `kairos-mark.svg` or its `png/kairos-mark-*.png` exports, not the teal-square composite. `kairos-app-icon.svg` is a clean, flat vector tracing with a background, retained as an optional reference. The production wing is warm gold `#FFBA45`. Earlier K, face, disk, sandal, and scale concepts were rejected; do not integrate them.

| Purpose | File |
| --- | --- |
| Owner-approved concept image | `kairos-approved-concept.png` |
| Master full app icon | `kairos-app-icon.svg` |
| **Canonical transparent mark** | `kairos-mark.svg`, `png/kairos-mark-*.png` |
| Transparent one-colour mark | `kairos-monochrome.svg` |
| PWA maskable master | `kairos-maskable.svg` |
| Android adaptive foreground/background/monochrome masters | `kairos-adaptive-foreground.svg`, `kairos-background.svg`, `kairos-adaptive-monochrome.svg` |
| All rendered PNGs | `png/` (regenerate with `sh design/kairos/render.sh`) |

Transparent mark PNGs are rendered at **16, 32, 48, 72, 96, 144, 180, 192, 512, and 1024** px. Background composites also remain in `png/`, but should not be used as the primary logo. The Android adaptive foreground and monochrome have extra inset so the mark stays in Android's safe area. Android adaptive icons use a separate background layer; PWA maskable icons need a derived full-tile image. Neither changes the canonical transparent wing.

## Integration when your current work is ready

- Web: use `png/kairos-mark-{16,32}.png` for favicon links, `png/kairos-mark-180.png` for Apple touch, and `png/kairos-mark-{192,512}.png` as manifest `purpose: "any"`. Use the separate maskable files only where the manifest needs `purpose: "maskable"`. Replace visible brand marks with the transparent wing in your planned Kairos rename. Check contrast on both light and dark browser surfaces.
- Android: use the **transparent** `png/kairos-android-foreground-432.png` as the adaptive icon foreground and `png/kairos-android-monochrome-432.png` for themed icons. Android still requires a background layer behind that transparent foreground; use a separate color/resource, not a pre-composited teal-square image. For legacy densities, use transparent `png/kairos-mark-{48,72,96,144,192}.png` at mdpi through xxxhdpi. The current icon resources are `apps/android/app/src/main/res/mipmap-anydpi-v26/kairos_launcher.xml` and `.../drawable/kairos_icon_foreground.xml`. Update the app label as part of your rename. Keep package names, auth callback schemes, persisted preference keys, and API token prefixes stable unless there is a separate migration plan.
- Verify the final integrated icon on the Pixel 9a launcher, the Android share sheet, a pinned PWA, and a 16 px browser tab. Branding asset generation alone is **not** an APK build or an in-app rename.

The files are uncommitted in the shared working tree. Existing unrelated edits in `NativeLibraryWork.kt`, `apps/android/app/src/debug/`, and `inv-before.txt` were left untouched.

# Ripiano Android native test build

**Status:** This APK opens a native Jetpack Compose interface. It contains no Ripiano WebView screen. It is an installable test build for daily intake and document lookup, not the completed Android client with every PWA function. See [native parity inventory](../../docs/android-native-parity.md).

## Try it

1. Install the APK and open **Ripiano Native Test**. The debug test app has a separate package ID, so it can sit beside an older WebView APK without replacing its pending scans. Enter the HTTPS address of the archive. Its certificate must be trusted by Android.
2. If the archive is reachable directly, leave **API token** empty and sign in with your Ripiano username and password. The authenticator code field appears when required.
3. If an Authelia gateway protects the address, sign in through the web browser once, open **Security → API tokens**, create a personal token, and paste it into the Android server screen. The token bypasses the gateway for `/api/` requests and can be revoked in the web Security screen. This test mode covers daily document actions; it does not grant token access to account security, administration, mail, sources, or other privileged functions.
4. Use **Scan**, **PDFs**, or **Photos** to add documents. You can also share a PDF or images from another Android app to Ripiano. Multiple images become one multipage PDF. Failed uploads remain in app-private storage for retry, partitioned by server and account or token.
5. Search and page through Library, Inbox, Needs action, Shared, and Trash. Use **Refresh** when an upload or OCR job finishes. Open a document for native PDF/image preview, save its original or archive through Android's file picker, and edit its title, date, and follow-up when you have edit access. Read paginated document notes or add one when you can edit the document. Owners can choose or create senders, document types, and tags in the detail screen; tap **Save** to attach the selection to the document. They can also move a finished document to Trash, restore it from the Trash list, or retry a failed processing job.

The token and session cookies are encrypted with an Android Keystore key. Signing out clears the credential on the device. Changing server does not transfer pending files to another account. The share inbox asks before assigning files received while signed out.

## Build and verification

Open this directory in Android Studio or run `./gradlew :app:assembleDebug` with Android SDK API 36 and Java 17. The installable file is `app/build/outputs/apk/debug/app-debug.apk`. The local API 37 emulator was configured at the Pixel 9a's 1080 × 2424 / 422 dpi screen dimensions. Previous tests covered PDF/image share order, native scanner and pickers, durable upload, paginated Library, document edits, PDF preview, and saving an original. Token-mode library access, upload, and credential restoration were tested against an isolated HTTPS Ripiano backend; see [native test evidence](../../.omo/evidence/android-native-usable-2026-12-07.md). Trash/restore and the account-switch UI guard are recorded in [trash evidence](../../.omo/evidence/android-native-trash-2026-12-07.md); sender, type, and tag selection in [filing evidence](../../.omo/evidence/android-native-filing-2026-12-07.md); creation in [filing creation evidence](../../.omo/evidence/android-native-create-filing-2026-12-07.md).

The remaining PWA screens and note deletion, full gateway authorization for privileged operations, physical Pixel 9a testing, release signing, and independent review are still open. The app does not claim full PWA parity yet. Native notes are recorded in [notes evidence](../../.omo/evidence/android-native-notes-2026-12-07.md).

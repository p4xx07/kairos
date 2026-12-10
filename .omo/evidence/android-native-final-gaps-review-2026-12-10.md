# Android native: independent review of the final gaps and their review fixes (2026-12-10)

## Scope

- `6042828` — last listed Android gaps (Inbox resolve all exact copies, Overview collections, version from an existing document and older-version preview, matching phrases, tag barcodes, sharing tags/senders/types, admin browse copies).
- `578c901` — fixes from the Android review of 2026-12-10 (account-bound pagoPA and upload queues, restart-safe pending save, version upload off the main thread, secure window for one-time secrets).

## Checked and found sound

- **Resolve all exact copies, server side**: `POST /api/documents/bulk-trash` (`archive/views.py` `bulk_document_trash`) selects only `owner=request.user` documents and refuses the whole batch (404) if any ID is not the caller's, so a shared document can never be trashed by "resolve all" even if the client filter failed. The client also keeps only owner, settled, unreviewed, untrashed copies and sends unique IDs in batches of at most 100 (the server's limit and uniqueness rule).
- **Owner and token gating**: owner-only actions in the new slices are hidden for shared documents and personal-token 403s produce a message, not a crash.
- **Account guard**: `NativeAccountGuard` plus the replaced `NativeLibraryWorkState` stop "resolve all" when the server or account name changes; the pagoPA and pending-upload queues run inside `api.forAccount(identity)` and refuse before sending.
- **Pending-save path restriction**: `restorePendingSave` accepts only a `native-download-*` file directly inside the private cache (`nativeIsPendingSaveFile`, canonical parent check), so a crafted saved-state path cannot point the copy at another file.
- **FLAG_SECURE counter**: `NativeSecureCount` keeps the window secure while any one-time secret is shown and never goes negative.

## Lows found and fixed

1. **Older-version preview temp file could leak on close.** `NativeActivity.onDestroy` cleared the main preview and pending save but not the version preview (`NativeDocumentPages.closePreview`), whose delete also ran on the executor that `api.close()` shuts down. Fix: `onDestroy` now calls `pages.closePreview(state.extras.pages, deleteNow = true)` (deletes on the calling thread). At startup, `nativeSweepStaleDownloads` removes `native-download-*` files left in the cache by an earlier run, skipping the download restored by `restorePendingSave` and files changed in the last minute (one an earlier instance may still be writing).
2. **One-time share links were not under `SecureWhileShown()`.** The "New share link — shown only once" card and the bundle link ("Copy it now…") now call `SecureWhileShown()` inside the shared `CreatedLink` card. The bundle link lives in an `AlertDialog`, whose window the activity flag does not cover, so `SecureWhileShown` now secures the dialog's own window (`DialogWindowProvider`) when called inside a dialog.
3. **Resolve all requests were not bound to the credential.** The loop checked `stillHere()` (origin and account name) but sent requests outside `api.forAccount`, so a different token for the same account name could slip between check and send. Fix: the identity is taken at the start and the work (`nativeResolveAllCopies`, now a testable helper) runs inside `api.forAccount(identity)`; `NativeAccountChangedException`, a cancellation, or a changed identity in the callback ends it silently.
4. **Refused save left an empty file.** When an `ACTION_CREATE_DOCUMENT` result was refused (no pending save any more, or another server/sign-in connected), the 0-byte document the picker created stayed behind. Fix: `nativeSaveOutcome` decides SAVE / CANCELLED / REFUSED; on REFUSED with a URI the app calls `DocumentsContract.deleteDocument` (best effort, off the main thread).

## Tests

`NativeFinalGapsReviewTest` (5 instrumented): resolve all reads every page then trashes only own copies in one batch; nothing more is sent once the account changes; resolve-all requests bound to one token are refused after another token is connected (no network needed); save outcome per result/account; stale download sweep keeps the restored, fresh, non-download, and nested files.

## Build

`./gradlew :app:clean :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator API 37: 279 instrumented tests, 0 failures, 0 skipped. Lint 16 warnings and 1 hint, unchanged from the baseline, none in the changed code.

## Not exercised

The fixture-backend scenario (needs an owner-created token): resolve all against a real server, FLAG_SECURE observed on a device screenshot of the share and bundle links, and the picker-file deletion with a real documents provider.

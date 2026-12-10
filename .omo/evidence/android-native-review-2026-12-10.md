# Android native — independent review (2026-12-10)

## Scope reviewed

- Android native slices from bulk actions (450d3ce) through the Library and daily-work remainder (b033ab1):
  bulk actions, Overview and saved views, document details, Tags & filing and appearance, account security and
  admin, photo review and enhance, QR reader (pagoPA), workflows and email intake, sources and agents, document
  sharing / pages / versions, paper archive and locations, Library remainder.
- pagoPA server code (services/api/archive/payment_notices.py and its tests).

Sign in with the browser (b07f8c8) had its own review (see android-native-app-authorization-2026-12-09.md). The
final-gaps slice (6042828) was not part of this review.

## Findings

No Critical or High findings.

| ID | Severity | Area | Finding | Status |
|----|----------|------|---------|--------|
| M1 | Medium | Android: NativeApi, NativeQrReader.retry, NativeActivity.retryShared | Queued work read the server, token and cookies when each request ran. Connecting another server or token while the pagoPA notice queue or the pending-upload queue was being sent could send account A's queued items with account B's credentials, then delete A's queue files. | Fixed (this change) |
| L1 | Low | pagoPA server | Mark paid / Undo could change a follow-up a person had set themselves, not only the one Ripiano opened for the notice. | Fixed in 055461a |
| L2 | Low | Android: NativeActivity | The version-file picker target and the pending save were plain Activity fields: rotating inside the picker or save dialog recreated the activity and the result was dropped silently. | Fixed (this change) |
| L3 | Low | Android: NativeDocumentPages.uploadVersion | contentResolver.query / getType ran on the main thread (slow with cloud providers). | Fixed (this change) |
| L4 | Low | Android: secrets on screen | No FLAG_SECURE while one-time secrets were shown (agent token, new API token, two-step setup key/QR, recovery codes). | Fixed (this change) |
| L5 | Low | pagoPA server | Creating a notice from a QR at the same moment from web and phone could create two documents. | Fixed in 055461a (recheck inside a per-person lock, pytest added) |

## Fixes in this change

- M1: NativeApi now guards origin, token and cookies with one lock and takes a single consistent snapshot per
  request. `accountIdentity()` names the server plus a SHA-256 digest of the credential (token, browser sign-in or
  session cookie). `forAccount(identity) { … }` binds a queued task to the account it was started for: every
  request, upload, download or version upload inside it is refused with `NativeAccountChangedException` before
  anything is sent once the account changed, and `stillSameAccount()` is checked at the top of each loop pass. The
  notice queue and the shared-upload queue use it, so the other account's queue files are never deleted; response
  cookies are kept only while the session they were sent with is still current.
- L2: the pending save (private cache file, type, account identity) is kept in onSaveInstanceState and survives a
  rotation; it is only saved while the same server and sign-in are connected, and only a `native-download-` file
  directly in the app cache is accepted. A version-file or save result that arrives with no pending target now
  shows "The screen restarted while you were choosing… Please try again." All save paths (original, archive,
  labels, ZIP export, older versions) go through the same pending save. Library/photo/scanner intake already kept
  its account across restarts.
- L3: name, size and type of the picked file are read inside the background request.
- L4: `SecureWhileShown()` sets FLAG_SECURE while any one-time secret is on screen (reference counted) and clears it
  when the last one goes away.

## Tests

- New instrumented tests: app/src/androidTest/java/io/ripiano/app/NativeReviewFixesTest.kt (6 tests: identity,
  refusal after a token change, refusal after a server change or sign-out, identity across an app restart, restored
  save-file validation, secure-window counting).
- `:app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug` on emulator-5554
  (API 37): 274 connected tests, 0 failures. Lint unchanged at the baseline (16 warnings, 1 hint).
- pagoPA server fixes: pytest in services/api/archive/test_pagopa.py (055461a).

Not exercised manually: switching accounts while a real queue is being sent (needs the fixture backend and an
owner-created token), and rotating inside the system picker on a physical Pixel 9a.

## Evidence updated by reference

The slice evidence files in scope now point here for their independent review.

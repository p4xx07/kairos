package io.kairos.app

import android.os.Bundle
import android.provider.DocumentsContract
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import android.net.Uri
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import org.json.JSONObject
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.util.UUID

/** Native Android test client. Full PWA parity and physical-device validation remain release gates. */
class NativeActivity : ComponentActivity() {
    private val api by lazy { NativeApi(this) }
    private val shared by lazy { SharedImport(this) }
    private val state = NativeState()
    private val extras by lazy { NativeDocumentExtras(api, state, this) { loadNotes(0) } }
    private val filing by lazy { NativeFilingManager(api, state, this) }
    private val account by lazy { NativeAccountManager(api, state, this) { signOut() } }
    private val automation by lazy { NativeAutomationManager(api, state, this, ::showDocument) }
    private val emailDocument by lazy { NativeEmailDocumentActions(api, state, this) }
    private val sharing by lazy { NativeSharingActions(api, state, this) }
    private val pages by lazy {
        NativePagesActions(api, state, this, NativePagesHooks(::pickVersionFile, ::saveDownload, ::showDocument, ::refreshOpenDocument))
    }
    private var versionPickExtras: NativeExtrasState? = null
    private val labels by lazy { NativeLabelActions(this, api, state, ::saveDownload) }
    private val paper by lazy { NativePaperManager(api, state, this, ::openDocumentAt, labels) }
    private val copyActions by lazy { NativeCopyActions(api, state, this, { extras.loadPaper() }, labels) }
    private val appearance by lazy { NativeAppearanceStore(this) }
    private val review by lazy { NativePhotoReview(this, shared, ::photosQueued, ::photosCancelled, ::photosIdle) }
    private val qrReader by lazy {
        NativeQrReader(this, api, state, NativeNoticeQueue(filesDir), ::openDocumentAt) { reloadList(state.view) }
    }
    private val libraryActions by lazy {
        NativeLibraryWork(api, state, this, ::showList, ::reloadList) { loadSavedViews(previews = false) }
    }
    private var systemBarsDark: Boolean? = null
    private var listGeneration = 0
    private var accountGeneration = 0
    private var documentGeneration = 0
    private var libraryChoicesGeneration = 0
    private var selectionGeneration = 0
    private var overviewGeneration = 0
    private var savedViewsGeneration = 0
    private var previewsGeneration = 0
    private var previewGeneration = 0
    private var previewDownload: NativeDownload? = null
    private var saveGeneration = 0
    private var pendingSave: NativeDownload? = null
    private var saveIdentity = ""
    private var intakeOrigin = ""
    private var intakeAccount = ""

    private val filesPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        stageSelected(uris, "application/pdf")
    }
    private val photosPicker = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        stageSelected(uris, "image/*")
    }
    private val scannerResult = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val pdf = result.data?.let(GmsDocumentScanningResult::fromActivityResultIntent)?.pdf?.uri
        if (pdf == null) state.error = getString(R.string.scanner_no_pdf)
        else stageSelected(listOf(pdf), "application/pdf")
    }
    private val versionPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val extras = versionPickExtras
        versionPickExtras = null
        // Only the document (and account) the picker was opened for receives the new version. After a restart
        // (e.g. rotation) the document is no longer open: say so instead of dropping the file silently.
        if (uri == null) return@registerForActivityResult
        if (extras != null && state.extras === extras) pages.uploadVersion(uri)
        else state.error = getString(R.string.picker_result_lost)
    }
    private val savePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        val download = pendingSave
        pendingSave = null
        // Kept across a restart (onSaveInstanceState); saved only while the same server and sign-in are connected.
        val outcome = nativeSaveOutcome(result.resultCode == RESULT_OK, uri != null, download != null, saveIdentity, api.accountIdentity())
        if (outcome != NativeSaveOutcome.SAVE) {
            download?.file?.delete()
            if (outcome == NativeSaveOutcome.REFUSED && uri != null) {
                if (download == null) state.error = getString(R.string.picker_result_lost)
                // The picker already created an empty file there: remove it (best effort, the provider may refuse).
                val resolver = contentResolver
                api.async({ runCatching { DocumentsContract.deleteDocument(resolver, uri) } }) { }
            }
            return@registerForActivityResult
        }
        if (download == null || uri == null) return@registerForActivityResult
        state.busy = true
        val generation = accountGeneration
        api.async({ NativeSave.copyToUri(download, contentResolver, uri) }) { result ->
            if (generation != accountGeneration) return@async
            state.busy = false
            result.onSuccess { state.notice = getString(R.string.document_downloaded) }
                .onFailure { state.error = getString(R.string.document_download_failed) }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(NativeAppearanceStore.localized(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        state.theme = appearance.theme
        state.language = appearance.language
        super.onCreate(savedInstanceState)
        setSystemBars(nativeKairosColors(state.theme,
            (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES).dark)
        intakeOrigin = savedInstanceState?.getString("intake_origin").orEmpty()
        intakeAccount = savedInstanceState?.getString("intake_account").orEmpty()
        restorePendingSave(savedInstanceState)
        // Private downloads an earlier run left behind (e.g. closed while a preview was open); never the restored one.
        val keep = pendingSave?.file
        val cache = cacheDir
        api.async({ nativeSweepStaleDownloads(cache, keep, 60_000L) }) { }
        state.server = api.origin
        state.screen = if (api.origin.isEmpty()) "server" else "loading"
        if (savedInstanceState?.getBoolean("settings_open") == true) {
            state.settingsReturn = state.screen
            state.screen = "settings"
        }
        setContent { NativeApp(state, ::connect, ::signIn, ::setup, ::showList, ::loadMore,
            ::showDocument, ::backFromDocument, ::loadPreviewPage, ::saveDocument, ::saveOriginal, ::saveArchive,
            ::trashDocument, ::restoreDocument, ::retryProcessing,
            ::loadFilingOptions, ::createFilingItem, ::loadNotes, ::addNote, ::openLibraryFilters, ::loadLibraryChoices,
            ::reloadList, ::enterSelection, ::toggleSelection, ::selectLoaded, ::clearSelection, ::openBulkActions, ::runBulk,
            ::signOut, ::changeServer, ::bindUnassigned, ::retryShared, ::startScan, ::pickFiles, ::pickPhotos,
            NativeOverviewActions(::openOverview, ::loadOverview, ::openOverviewList, ::searchOverview, ::applySavedView,
                ::openOverviewDocument, ::openSavedViews, { loadSavedViews(previews = false) }, ::saveCurrentView,
                ::setSavedViewPinned, ::deleteSavedView, ::createCollection, ::loadAutomatic), extras, filing, account,
            NativeSettingsActions(::openSettings, ::closeSettings, ::setTheme, ::setLanguage, ::setSystemBars), review,
            qrReader, automation, emailDocument, sharing, pages, paper, copyActions, libraryActions, ::exportSelected,
            ::startBrowserSignIn) }
        if (api.origin.isNotEmpty()) refreshSession()
        if (shared.pending("", "").isNotEmpty()) state.notice = getString(R.string.share_queued)
        // Photos waiting for review were copied durably; reopen them after a restart or recreation.
        review.restore()
        if (savedInstanceState == null) receiveShare(intent)
        if (savedInstanceState == null) receiveAppAuth(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShare(intent)
        receiveAppAuth(intent)
    }

    // ---- Sign in with the browser (D16) ----

    /** Opens Kairos's allow-this-phone page in the system browser (never a WebView), with or without a gateway. */
    private fun startBrowserSignIn() {
        val validated = Origin.serverOrigin(state.server)
        if (validated == null) {
            state.error = getString(R.string.invalid_server)
            return
        }
        val pending = NativePendingAuthorization.start(validated, System.currentTimeMillis())
        api.savePendingAuthorization(pending)
        val address = nativeAuthorizeUrl(pending, nativeDeviceName(android.os.Build.MANUFACTURER, android.os.Build.MODEL))
        try {
            startActivity(Intent(Intent.ACTION_VIEW, address.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
            state.error = ""
            state.notice = getString(R.string.browser_sign_in_opened)
        } catch (_: ActivityNotFoundException) {
            api.takePendingAuthorization()
            state.error = getString(R.string.browser_sign_in_no_browser)
        }
    }

    /** The browser came back to io.kairos.app:/auth: check the state, then trade the code for this phone's sign-in. */
    private fun receiveAppAuth(intent: Intent?) {
        val data = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW || data.scheme != NATIVE_APP_AUTH_SCHEME) return
        intent.data = null // handled once, also if the activity is recreated
        // Peek, don't take: a forged io.kairos.app:/auth link from another app must not end the real sign-in.
        val pending = api.peekPendingAuthorization()
        val reply = nativeReceiveAppAuthReply(data.toString(), pending, System.currentTimeMillis())
        if (reply.removesPending) api.clearPendingAuthorization()
        when (reply) {
            is NativeAppAuthReply.Expired -> state.error = getString(R.string.browser_sign_in_expired)
            NativeAppAuthReply.Ignored -> state.notice = getString(R.string.browser_sign_in_ignored)
            is NativeAppAuthReply.Matched -> when (val redirect = reply.redirect) {
                NativeAppAuthRedirect.Denied -> { state.error = ""; state.notice = getString(R.string.browser_sign_in_cancelled) }
                is NativeAppAuthRedirect.Code -> pending?.let { exchangeAuthorization(it, redirect.code) }
                else -> state.error = getString(R.string.browser_sign_in_invalid)
            }
        }
    }

    private fun exchangeAuthorization(pending: NativePendingAuthorization, code: String) {
        invalidateAccountUi()
        api.setOrigin(pending.origin)
        api.clearSession() // the exchange carries no cookie and no older credential
        state.server = pending.origin
        state.accountName = ""
        state.pendingCount = 0
        state.screen = "loading"
        state.busy = true
        state.error = ""
        state.notice = ""
        val generation = accountGeneration
        api.async({
            shared.assignServer(api.origin)
            NativeAppAuthGrant.fromJson(api.request("/api/app-auth/token", "POST", nativeAppAuthExchangeBody(code, pending.verifier)))
                ?: throw NativeApiException(getString(R.string.browser_sign_in_failed), 0)
        }) { result ->
            if (generation != accountGeneration) return@async
            state.busy = false
            result.onSuccess { grant ->
                api.setToken(grant.token)
                state.accountName = grant.username
                state.usingToken = false
                state.sessionOwner = grant.owner
                state.pendingCount = shared.pending(api.origin, state.accountName).size
                state.notice = getString(R.string.browser_sign_in_done, grant.username)
                state.screen = "list"
                showList("documents")
                offerUnassigned()
                retryShared()
            }.onFailure { error ->
                state.screen = "server"
                state.error = (error as? NativeApiException)?.message?.ifBlank { null } ?: getString(R.string.browser_sign_in_failed)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("intake_origin", intakeOrigin)
        outState.putString("intake_account", intakeAccount)
        outState.putBoolean("settings_open", state.screen == "settings")
        pendingSave?.let {
            outState.putString("pending_save_path", it.file.absolutePath)
            outState.putString("pending_save_mime", it.mime)
            outState.putString("pending_save_identity", saveIdentity)
        }
        super.onSaveInstanceState(outState)
    }

    /** A download waiting for its save location survives a restart; only a file in the private cache is accepted. */
    private fun restorePendingSave(saved: Bundle?) {
        val path = saved?.getString("pending_save_path") ?: return
        val file = File(path)
        if (!nativeIsPendingSaveFile(file, cacheDir)) return
        pendingSave = NativeDownload(file, saved.getString("pending_save_mime").orEmpty().ifBlank { "application/octet-stream" })
        saveIdentity = saved.getString("pending_save_identity").orEmpty()
    }

    private fun beginIntake() {
        intakeOrigin = api.origin
        intakeAccount = state.accountName
        state.error = ""
    }

    private fun pickFiles() {
        beginIntake()
        filesPicker.launch(arrayOf("application/pdf"))
    }

    private fun pickPhotos() {
        beginIntake()
        photosPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun startScan() {
        beginIntake()
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(20)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(this)
            .addOnSuccessListener { scannerResult.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { state.error = getString(R.string.scanner_unavailable) }
    }

    private fun stageSelected(uris: List<Uri>, mime: String) {
        if (uris.isEmpty()) return
        state.intakeBusy = true
        state.notice = getString(R.string.loading)
        val destination = intakeOrigin
        val account = intakeAccount
        if (mime == "image/*") {
            api.async({ shared.stageReview(uris, mime, destination, account) }) { result ->
                state.intakeBusy = false
                state.notice = ""
                result.onSuccess { state.error = ""; review.offer(it) }.onFailure(::showIntakeError)
            }
            return
        }
        api.async({ shared.receiveSelected(uris, mime, destination, account) }) { result ->
            state.intakeBusy = false
            result.onSuccess { files ->
                state.error = ""
                state.notice = resources.getQuantityString(R.plurals.files_queued, files.size, files.size)
                if (api.origin == destination && state.accountName == account && account.isNotEmpty()) {
                    state.pendingCount = shared.pending(destination, account).size
                    retryShared()
                }
            }.onFailure { error ->
                state.error = if (error is IllegalArgumentException) error.message ?: getString(R.string.share_unsupported)
                    else getString(R.string.share_could_not_read)
                state.notice = ""
            }
        }
    }

    private fun showIntakeError(error: Throwable) {
        state.error = if (error is IllegalArgumentException) error.message ?: getString(R.string.share_unsupported)
            else getString(R.string.share_could_not_read)
        state.notice = ""
    }

    /** Send on the photo review queued a document: report it and upload when an account is ready. */
    private fun photosQueued() {
        state.error = ""
        state.notice = getString(R.string.share_queued)
        if (state.accountName.isNotEmpty()) {
            state.pendingCount = shared.pending(api.origin, state.accountName).size
            offerUnassigned()
            retryShared()
        }
    }

    private fun photosCancelled() {
        state.notice = getString(R.string.photo_review_cancelled)
    }

    private fun photosIdle() {
        if (state.accountName.isNotEmpty()) retryShared()
    }

    private fun receiveShare(intent: Intent) {
        if (SharedImport.incomingUris(intent).isEmpty()) return
        state.notice = getString(R.string.loading)
        val account = state.accountName
        val origin = api.origin
        api.async({
            // Images open the review screen first; a single PDF is queued unchanged.
            if (shared.isImageShare(intent)) shared.stageReview(SharedImport.incomingUris(intent), intent.type, origin, account)
            else shared.receive(intent, origin, account)
        }) { result ->
            val staged = result.getOrNull() as? PhotoReviewSession
            if (staged != null) {
                state.error = ""
                state.notice = ""
                review.offer(staged)
                return@async
            }
            result.onSuccess {
                state.error = ""
                state.notice = getString(R.string.share_queued)
                if (state.accountName.isNotEmpty()) {
                    state.pendingCount = shared.pending(api.origin, state.accountName).size
                    offerUnassigned()
                    retryShared()
                }
            }.onFailure {
                state.error = if (it is IllegalArgumentException) it.message ?: getString(R.string.share_unsupported)
                    else getString(R.string.share_could_not_read)
                state.notice = ""
            }
        }
    }

    private fun retryShared() {
        if (api.origin.isEmpty() || state.accountName.isEmpty()) return
        qrReader.retry()
        val origin = api.origin
        val account = state.accountName
        val generation = accountGeneration
        val identity = api.accountIdentity()
        state.pendingCount = shared.pending(origin, account).size
        if (state.pendingCount == 0 || identity.isEmpty()) return
        // Bound to this account: connecting another server or token meanwhile stops before an upload is sent with it.
        api.async({ api.forAccount(identity) {
            for (file in shared.pending(origin, account)) {
                if (!api.stillSameAccount()) throw NativeAccountChangedException()
                api.upload(file)
                if (!file.delete()) throw IllegalStateException("Could not clear uploaded file")
            }
        } }) { result ->
            if (generation != accountGeneration || api.origin != origin || state.accountName != account ||
                api.accountIdentity() != identity) return@async
            result.onSuccess {
                state.pendingCount = shared.pending(origin, account).size
                state.notice = getString(R.string.share_uploaded)
                if (state.screen == "list") reloadList(state.view)
            }.onFailure { error ->
                state.pendingCount = shared.pending(origin, account).size
                state.notice = getString(R.string.share_waiting)
                state.error = if (error is NativeApiException) error.message ?: getString(R.string.share_upload_failed)
                    else getString(R.string.share_upload_failed)
            }
        }
    }

    private fun offerUnassigned() {
        if (api.origin.isNotEmpty() && state.accountName.isNotEmpty())
            state.offerUnassigned = shared.pending(api.origin, "").size
    }

    private fun bindUnassigned() {
        val account = state.accountName
        val origin = api.origin
        val generation = accountGeneration
        state.offerUnassigned = 0
        api.async({ shared.bindToAccount(origin, account) }) { result ->
            if (generation != accountGeneration || api.origin != origin || state.accountName != account) return@async
            result.onSuccess { state.pendingCount = shared.pending(origin, account).size; retryShared() }
                .onFailure { state.error = getString(R.string.share_could_not_read) }
        }
    }

    private fun connect() {
        val validated = Origin.serverOrigin(state.server)
        if (validated == null) {
            state.error = getString(R.string.invalid_server)
            return
        }
        val accessToken = state.token.trim()
        if (accessToken.isNotEmpty() && (accessToken.length !in 30..99 || !nativeHasPrefix(accessToken, NATIVE_TOKEN_PREFIXES) ||
            !accessToken.drop(4).all { it.isLetterOrDigit() || it == '-' || it == '_' })) {
            state.error = getString(R.string.invalid_api_token)
            return
        }
        invalidateAccountUi()
        api.setOrigin(validated)
        api.clearSession()
        if (accessToken.isNotEmpty()) api.setToken(accessToken)
        state.token = ""
        state.server = validated
        refreshSession()
    }

    private fun refreshSession() {
        val generation = accountGeneration
        state.busy = true
        state.error = ""
        val usingToken = api.hasToken
        api.async({ shared.assignServer(api.origin); api.request(if (usingToken) "/api/documents?view=documents&limit=1" else "/api/session") }) { result ->
            if (generation != accountGeneration) return@async
            state.busy = false
            // A language change can restart the activity while Settings is open; stay there and go back later.
            val keepSettings = state.screen == "settings"
            result.onSuccess { session ->
                state.accountName = if (usingToken) api.tokenAccountKey()
                    else if (session.optBoolean("authenticated")) session.optString("username") else ""
                state.usingToken = usingToken
                state.sessionOwner = !usingToken && nativeSessionOwner(session)
                state.pendingCount = if (state.accountName.isEmpty()) 0 else shared.pending(api.origin, state.accountName).size
                state.screen = when {
                    usingToken -> "list"
                    session.optBoolean("setup_required") -> "setup"
                    session.optBoolean("authenticated") -> "list"
                    else -> "login"
                }
                if (state.screen == "list") { showList(state.view); offerUnassigned(); retryShared() }
                if (keepSettings) { state.settingsReturn = state.screen; state.screen = "settings" }
            }.onFailure { error ->
                state.screen = if (keepSettings) "settings" else "server"
                if (keepSettings) state.settingsReturn = "server"
                state.error = error.message ?: "Connection failed"
                if (api.hasDeviceCredential && (error as? NativeApiException)?.status == 401) {
                    // Signed out from Security, by a new password, or expired: forget it and offer sign-in again.
                    api.clearSession()
                    state.error = getString(R.string.browser_sign_in_ended)
                }
            }
        }
    }

    private fun setup() {
        state.busy = true
        state.error = ""
        val body = JSONObject().put("setup_key", state.setupKey).put("username", state.username).put("password", state.password)
        api.async({ api.request("/api/setup", "POST", body) }) { result ->
            state.busy = false
            result.onSuccess {
                state.accountName = state.username
                state.usingToken = false
                loadRole()
                state.screen = "list"; showList("documents"); offerUnassigned(); retryShared()
            }
                .onFailure { state.error = it.message ?: "Setup failed" }
        }
    }

    private fun signIn() {
        state.busy = true
        state.error = ""
        val body = JSONObject().put("username", state.username).put("password", state.password)
        if (state.code.isNotBlank()) body.put("code", state.code)
        api.async({ api.request("/api/session", "POST", body) }) { result ->
            state.busy = false
            result.onSuccess { response ->
                state.accountName = response.optString("username", state.username)
                state.usingToken = false
                loadRole()
                state.password = ""
                state.code = ""
                state.screen = "list"
                showList("documents")
                offerUnassigned()
                retryShared()
            }.onFailure { error ->
                state.codeRequired = (error as? NativeApiException)?.twoFactorRequired == true
                state.error = error.message ?: "Sign-in failed"
            }
        }
    }

    /** Whether this direct sign-in is an admin (People and groups, Backups). Sign-in itself does not say. */
    private fun loadRole() {
        val generation = accountGeneration
        if (api.hasToken) return
        api.async({ api.request("/api/session") }) { result ->
            if (generation != accountGeneration) return@async
            result.onSuccess { state.sessionOwner = nativeSessionOwner(it) }
        }
    }

    private fun showList(view: String) = loadList(view, keepSelection = false)

    /** Reloads without a new search or view; the Library selection survives (e.g. Refresh, finished upload). */
    private fun reloadList(view: String) = loadList(view, keepSelection = true)

    private fun loadList(view: String, keepSelection: Boolean) {
        state.prepareLibrarySearch(view, keepSelection, ::clearSelection)
        val work = state.libraryWork
        if (view == "shared" && (view != state.view || !work.sharedChipsLoaded)) libraryActions.loadSharedChips()
        if (view == "documents") libraryActions.checkSemantic()
        work.suggestion = ""
        listGeneration += 1
        state.detailReturn = "list"
        state.view = view
        state.screen = "list"
        state.busy = true
        state.loadingMore = false
        state.documents = emptyList()
        state.nextCursor = ""
        state.error = ""
        loadPage(view, state.appliedSearch, "", listGeneration, append = false)
    }

    private fun loadMore() {
        val cursor = state.nextCursor
        if (cursor.isEmpty() || state.loadingMore || state.busy) return
        state.loadingMore = true
        state.error = ""
        loadPage(state.view, state.appliedSearch, cursor, listGeneration, append = true)
    }

    private fun loadPage(view: String, search: String, cursor: String, generation: Int, append: Boolean) {
        val path = if (view == "shared") nativeSharedListPath(search, cursor, state.libraryWork.sharedChip)
            else nativeListPath(view, search, cursor, state.libraryFilters)
        api.async({ api.request(path) }) { result ->
            if (generation != listGeneration) return@async
            state.busy = false
            state.loadingMore = false
            result.onSuccess { response ->
                val next = NativePage.fromJson(response)
                state.documents = if (append) appendNativePage(state.documents, next) else next.documents
                state.nextCursor = next.nextCursor
                state.libraryTotal = next.total
                if (!append) state.libraryWork.suggestion = next.suggestion.takeIf { it != search.trim() }.orEmpty()
            }.onFailure { state.error = it.message ?: "Could not load documents" }
        }
    }

    private fun showDocument(id: String) = openDocumentAt(id, "preview")

    /** Opens a document on a given tab (a scanned sticker opens Paper; a pagoPA notice opens Details). */
    private fun openDocumentAt(id: String, tab: String) {
        clearPreview()
        documentGeneration += 1
        val generation = documentGeneration
        val account = accountGeneration
        state.busy = true
        state.error = ""
        api.async({ api.request("/api/documents/$id") }) { result ->
            if (generation != documentGeneration || account != accountGeneration) return@async
            state.busy = false
            result.onSuccess { response ->
                val document = NativeDocument.fromJson(response)
                state.document = document
                state.draftTitle = document.title
                state.draftDate = document.date
                state.draftActionStatus = document.actionStatus
                state.draftDueDate = document.actionDueDate
                state.draftActionNote = document.actionNote
                state.draftAsn = document.asn?.toString().orEmpty()
                state.draftCorrespondentId = document.correspondent?.id.orEmpty()
                state.draftDocumentTypeId = document.documentType?.id.orEmpty()
                state.draftTagIds = document.tags.map { it.id }.toSet()
                state.filingLoading = false
                state.filingReady = false
                state.filingError = ""
                state.filingCreateError = ""
                state.filingCreating = false
                state.filingPicker = ""
                state.notes = emptyList()
                state.notesNextOffset = null
                state.notesBusy = false
                state.noteSaving = false
                state.notesError = ""
                state.noteDraft = ""
                pages.closePreview(state.extras.pages)
                state.extras = NativeExtrasState(document.id)
                state.detailTab = if (tab in NATIVE_OWNER_TABS && document.access != "owner") "details" else tab
                state.screen = "detail"
                if (state.detailTab != "preview") onDetailTab(state.detailTab)
                if (document.access == "owner") loadFilingOptions(document.id)
                loadNotes(0)
                loadPreview(document)
            }.onFailure { state.error = it.message ?: "Could not open document" }
        }
    }

    private fun onDetailTab(tab: String) {
        extras.onTab(tab)
        sharing.onTab(tab)
        pages.onTab(tab)
    }

    private fun pickVersionFile() {
        versionPickExtras = state.extras
        try { versionPicker.launch(NATIVE_VERSION_TYPES) }
        catch (_: Exception) {
            versionPickExtras = null
            state.error = getString(R.string.versions_picker_failed)
        }
    }

    /** Reloads the open document after a version change, keeping the tab and its state; the preview shows the new file. */
    private fun refreshOpenDocument() {
        val document = state.document ?: return
        val generation = documentGeneration
        val account = accountGeneration
        api.async({ NativeDocument.fromJson(api.request("/api/documents/${document.id}")) }) { result ->
            if (generation != documentGeneration || account != accountGeneration || state.document?.id != document.id) return@async
            result.onSuccess { updated ->
                state.document = updated
                state.documents = state.documents.map { if (it.id == updated.id) updated else it }
                clearPreview()
                loadPreview(updated)
            }
        }
    }

    private fun openLibraryFilters() {
        state.draftLibraryFilters = state.libraryFilters
        state.filterError = ""
        state.error = ""
        state.libraryPicker = ""
        state.libraryPickerSearch = ""
        state.screen = "filters"
        loadLibraryChoices()
    }

    private fun loadLibraryChoices() {
        libraryChoicesGeneration += 1
        val generation = libraryChoicesGeneration
        val account = accountGeneration
        state.libraryChoicesLoading = true
        state.libraryChoicesError = ""
        api.async({
            NativeLibraryChoices(NativeFilingItem.list(api.request("/api/correspondents"), "correspondents"),
                NativeFilingItem.list(api.request("/api/document-types"), "document_types"),
                nativeTagPaths(NativeFilingItem.list(api.request("/api/tags"), "tags")),
                NativeCustomField.list(api.request("/api/custom-fields")))
        }) { result ->
            if (generation != libraryChoicesGeneration || account != accountGeneration) return@async
            state.libraryChoicesLoading = false
            result.onSuccess { choices ->
                state.libraryChoices = choices
                state.libraryChoicesReady = true
                state.draftLibraryFilters = state.draftLibraryFilters.keepKnown(choices)
            }.onFailure { state.libraryChoicesError = getString(R.string.library_choices_failed) }
        }
    }

    private fun loadFilingOptions(id: String) {
        if (state.document?.id != id || state.document?.access != "owner") return
        val generation = documentGeneration
        val account = accountGeneration
        state.filingLoading = true
        state.filingError = ""
        api.async({
            Triple(NativeFilingItem.list(api.request("/api/correspondents"), "correspondents"),
                NativeFilingItem.list(api.request("/api/document-types"), "document_types"),
                NativeFilingItem.list(api.request("/api/tags"), "tags"))
        }) { result ->
            if (generation != documentGeneration || account != accountGeneration || state.document?.id != id) return@async
            state.filingLoading = false
            result.onSuccess { (correspondents, types, tags) ->
                state.correspondents = correspondents
                state.documentTypes = types
                state.availableTags = tags
                state.filingReady = true
            }.onFailure { state.filingError = getString(R.string.filing_options_failed) }
        }
    }

    private fun createFilingItem(kind: String, rawName: String, chosenTags: Set<String>) {
        val document = state.document ?: return
        if (document.access != "owner" || !state.filingReady || state.filingCreating || state.filingPicker != kind) return
        val choices = when (kind) {
            "correspondent" -> state.correspondents
            "type" -> state.documentTypes
            "tags" -> state.availableTags
            else -> return
        }
        val name = newFilingName(rawName, choices) ?: return
        val path = when (kind) {
            "correspondent" -> "/api/correspondents"
            "type" -> "/api/document-types"
            else -> "/api/tags"
        }
        val generation = documentGeneration
        val account = accountGeneration
        state.filingCreating = true
        state.filingCreateError = ""
        api.async({ NativeFilingItem.fromJson(api.request(path, "POST", JSONObject().put("name", name))) }) { result ->
            if (generation != documentGeneration || account != accountGeneration ||
                state.document?.id != document.id || state.filingPicker != kind) return@async
            state.filingCreating = false
            result.onSuccess { item ->
                when (kind) {
                    "correspondent" -> {
                        state.correspondents = (state.correspondents + item).sortedBy { it.name.lowercase() }
                        state.draftCorrespondentId = item.id
                    }
                    "type" -> {
                        state.documentTypes = (state.documentTypes + item).sortedBy { it.name.lowercase() }
                        state.draftDocumentTypeId = item.id
                    }
                    else -> {
                        state.availableTags = (state.availableTags + item).sortedBy { it.name.lowercase() }
                        state.draftTagIds = chosenTags + item.id
                    }
                }
                state.filingPicker = ""
                state.filingSearch = ""
            }.onFailure { state.filingCreateError = it.message ?: getString(R.string.filing_create_failed) }
        }
    }

    private fun loadNotes(offset: Int) {
        val document = state.document ?: return
        if (state.notesBusy || state.noteSaving || offset < 0 || (offset > 0 && state.notesNextOffset != offset)) return
        val generation = documentGeneration
        val account = accountGeneration
        state.notesBusy = true
        state.notesError = ""
        api.async({ NativeNotePage.fromJson(api.request("/api/documents/${document.id}/notes?offset=$offset")) }) { result ->
            if (generation != documentGeneration || account != accountGeneration || state.document?.id != document.id) return@async
            state.notesBusy = false
            result.onSuccess { page ->
                state.notes = if (offset == 0) page.notes else (state.notes + page.notes).distinctBy { it.id }
                state.notesNextOffset = page.nextOffset
            }.onFailure { state.notesError = getString(R.string.notes_load_failed) }
        }
    }

    private fun addNote() {
        val document = state.document ?: return
        val body = state.noteDraft.trim()
        if (document.access == "view" || state.noteSaving || state.notesBusy || body.length !in 1..2000) return
        val generation = documentGeneration
        val account = accountGeneration
        state.noteSaving = true
        state.notesError = ""
        api.async({ api.request("/api/documents/${document.id}/notes", "POST", JSONObject().put("body", body)) }) { result ->
            if (generation != documentGeneration || account != accountGeneration || state.document?.id != document.id) return@async
            state.noteSaving = false
            result.onSuccess {
                state.noteDraft = ""
                state.notice = getString(R.string.note_added)
                loadNotes(0)
            }.onFailure { state.notesError = it.message ?: getString(R.string.note_add_failed) }
        }
    }

    private fun loadPreview(document: NativeDocument) {
        val generation = previewGeneration
        state.previewBusy = true
        state.previewError = ""
        api.async({
            val download = api.downloadDocument(UUID.fromString(document.id), document.archiveAvailable)
            try { download to NativePreviewer.render(download, 0) }
            catch (error: Exception) { download.file.delete(); throw error }
        }) { result ->
            if (generation != previewGeneration || state.document?.id != document.id) {
                result.getOrNull()?.first?.file?.delete()
                return@async
            }
            state.previewBusy = false
            result.onSuccess { (download, rendered) ->
                previewDownload = download
                state.previewBitmap = rendered.bitmap
                state.previewPages = rendered.pageCount
                state.previewPage = 0
            }.onFailure { state.previewError = getString(R.string.preview_unavailable) }
        }
    }

    private fun loadPreviewPage(index: Int) {
        val download = previewDownload ?: return
        if (index !in 0 until state.previewPages || state.previewBusy) return
        val generation = previewGeneration
        state.previewBusy = true
        api.async({ NativePreviewer.render(download, index) }) { result ->
            if (generation != previewGeneration) return@async
            state.previewBusy = false
            result.onSuccess { rendered ->
                state.previewBitmap = rendered.bitmap
                state.previewPage = index
            }.onFailure { state.previewError = getString(R.string.preview_unavailable) }
        }
    }

    private fun clearPreview() {
        previewGeneration += 1
        previewDownload?.file?.delete()
        previewDownload = null
        state.previewBitmap = null
        state.previewPages = 0
        state.previewPage = 0
        state.previewBusy = false
        state.previewError = ""
    }

    private fun saveOriginal() = prepareSave(false)

    private fun saveArchive() = prepareSave(true)

    private fun prepareSave(archive: Boolean) {
        val document = state.document ?: return
        val name = document.title.replace(Regex("[\\\\/\\r\\n]+"), "_").take(100).ifBlank { "document" }
        saveDownload({ api.downloadDocument(UUID.fromString(document.id), archive) }, name)
    }

    /** Downloads privately, then asks where to save it. [fileName] gets the matching extension when it has none. */
    private fun saveDownload(fetch: () -> NativeDownload, fileName: String) {
        if (state.busy || pendingSave != null) return
        val generation = saveGeneration
        val origin = api.origin
        val account = state.accountName
        state.busy = true
        state.error = ""
        api.async(fetch) { result ->
            if (generation != saveGeneration || api.origin != origin || state.accountName != account) {
                result.getOrNull()?.file?.delete()
                return@async
            }
            state.busy = false
            result.onSuccess { download ->
                pendingSave = download
                saveIdentity = api.accountIdentity()
                val extension = when (download.mime) {
                    "application/pdf" -> "pdf"
                    "image/png" -> "png"
                    "image/jpeg" -> "jpg"
                    "application/zip" -> "zip"
                    else -> ""
                }
                val name = if (extension.isEmpty() || fileName.endsWith(".$extension", ignoreCase = true)) fileName
                    else "$fileName.$extension"
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = download.mime
                    putExtra(Intent.EXTRA_TITLE, name)
                }
                try { savePicker.launch(intent) }
                catch (_: Exception) {
                    clearPendingSave()
                    state.error = getString(R.string.document_download_failed)
                }
            }.onFailure { state.error = getString(R.string.document_download_failed) }
        }
    }

    private fun clearPendingSave() {
        saveGeneration += 1
        pendingSave?.file?.delete()
        pendingSave = null
    }

    private fun backFromDocument() {
        documentGeneration += 1
        clearPreview()
        clearPendingSave()
        state.confirmTrash = false
        state.document = null
        state.notes = emptyList()
        state.noteDraft = ""
        state.detailTab = "preview"
        pages.closePreview(state.extras.pages)
        state.extras = NativeExtrasState()
        state.screen = when (state.detailReturn) {
            "overview", "automation", "paper" -> state.detailReturn
            else -> "list"
        }
        if (state.screen == "paper") paper.returned()
    }

    private fun saveDocument() {
        val document = state.document ?: return
        if (document.access == "view") return
        val title = state.draftTitle.trim()
        if (title.isEmpty()) {
            state.error = getString(R.string.title_required)
            return
        }
        if (document.access == "owner" && !nativeAsnCheck(state.draftAsn).valid) {
            state.error = getString(R.string.asn_invalid)
            return
        }
        val body = document.patch(NativeDocumentDraft(title, state.draftDate.trim(),
            state.draftActionStatus, state.draftDueDate.trim(), state.draftActionNote.trim(),
            if (state.filingReady && document.access == "owner") state.draftCorrespondentId else null,
            if (state.filingReady && document.access == "owner") state.draftDocumentTypeId else null,
            if (state.filingReady && document.access == "owner") state.draftTagIds else null,
            if (document.access == "owner") state.draftAsn else null))
        if (body.length() == 1) {
            state.notice = getString(R.string.nothing_to_save)
            return
        }
        state.busy = true
        state.error = ""
        val generation = documentGeneration
        val account = accountGeneration
        api.async({ api.request("/api/documents/${document.id}", "PATCH", body) }) { result ->
            if (generation != documentGeneration || account != accountGeneration) return@async
            state.busy = false
            result.onSuccess { response ->
                val updated = NativeDocument.fromJson(response)
                state.document = updated
                state.draftTitle = updated.title
                state.draftDate = updated.date
                state.draftActionStatus = updated.actionStatus
                state.draftDueDate = updated.actionDueDate
                state.draftActionNote = updated.actionNote
                state.draftAsn = updated.asn?.toString().orEmpty()
                state.draftCorrespondentId = updated.correspondent?.id.orEmpty()
                state.draftDocumentTypeId = updated.documentType?.id.orEmpty()
                state.draftTagIds = updated.tags.map { it.id }.toSet()
                state.notice = getString(R.string.document_saved)
                state.documents = state.documents.map { if (it.id == updated.id) updated else it }
            }.onFailure { error ->
                state.error = if ((error as? NativeApiException)?.status == 409)
                    getString(R.string.document_changed) else error.message ?: getString(R.string.document_save_failed)
            }
        }
    }

    private fun trashDocument() = documentOperation("trash", R.string.document_trashed)

    private fun restoreDocument(document: NativeDocument) {
        if (state.view != "trash" || document.access != "owner" || document.trashedAt.isBlank() || state.busy) return
        state.busy = true
        state.error = ""
        val generation = accountGeneration
        val viewGeneration = listGeneration
        api.async({ api.request("/api/documents/${document.id}/restore", "POST") }) { result ->
            if (generation != accountGeneration) return@async
            state.busy = false
            result.onSuccess {
                state.notice = getString(R.string.document_restored)
                if (state.screen == "list" && listGeneration == viewGeneration) showList("trash")
            }.onFailure { error -> state.error = error.message ?: getString(R.string.document_action_failed) }
        }
    }

    private fun retryProcessing() = documentOperation("retry", R.string.processing_retried)

    private fun documentOperation(action: String, successMessage: Int) {
        val document = state.document ?: return
        if (document.access != "owner" || state.busy) return
        state.confirmTrash = false
        state.busy = true
        state.error = ""
        val generation = documentGeneration
        val account = accountGeneration
        api.async({ api.request("/api/documents/${document.id}/$action", "POST") }) { result ->
            if (generation != documentGeneration || account != accountGeneration) return@async
            state.busy = false
            result.onSuccess {
                state.notice = getString(successMessage)
                if (action == "retry") showDocument(document.id)
                else {
                    backFromDocument()
                    showList(state.view)
                }
            }.onFailure { error -> state.error = error.message ?: getString(R.string.document_action_failed) }
        }
    }

    private fun enterSelection(document: NativeDocument?) {
        if (state.screen != "list" || state.view != "documents" || state.bulkBusy) return
        state.selectionMode = true
        if (document != null && document.id !in state.selectedIds)
            state.selectedIds = nativeToggleSelection(state.selectedIds, document)
    }

    private fun toggleSelection(document: NativeDocument) {
        if (!state.selectionMode || state.bulkBusy) return
        state.selectedIds = nativeToggleSelection(state.selectedIds, document)
    }

    private fun selectLoaded() {
        if (state.selectionMode && !state.bulkBusy) state.selectedIds = nativeSelectLoaded(state.documents)
    }

    private fun clearSelection() {
        selectionGeneration += 1
        state.selectionMode = false
        state.selectedIds = emptyList()
        state.bulkStep = ""
    }

    private fun openBulkActions() {
        if (!state.selectionMode || state.selectedIds.isEmpty() || state.bulkBusy) return
        state.bulkStep = "menu"
        if (!state.libraryChoicesLoading) loadLibraryChoices()
    }

    private fun runBulk(action: NativeBulkAction) {
        val selected = state.selectedIds
        if (!state.selectionMode || state.view != "documents" || state.bulkBusy || selected.isEmpty()) return
        val request = try { nativeBulkRequest(action, selected) } catch (_: IllegalArgumentException) {
            state.error = getString(R.string.bulk_failed)
            return
        }
        val account = accountGeneration
        val selection = selectionGeneration
        state.bulkStep = ""
        state.bulkBusy = true
        state.error = ""
        state.notice = ""
        api.async({ NativeBulkResult.fromJson(action, api.request(request.path, "POST", request.body)) }) { result ->
            if (account != accountGeneration) return@async
            state.bulkBusy = false
            result.onSuccess { outcome ->
                state.notice = bulkNotice(action, outcome)
                if (selection == selectionGeneration) {
                    state.selectedIds = outcome.remainingSelection(selected)
                    if (state.selectedIds.isEmpty()) clearSelection()
                }
                if (state.screen == "list" && state.view == "documents") reloadList("documents")
            }.onFailure { error ->
                state.error = (error as? NativeApiException)?.message?.ifBlank { null } ?: getString(R.string.bulk_failed)
            }
        }
    }

    private fun bulkNotice(action: NativeBulkAction, result: NativeBulkResult): String {
        val count = result.count
        return when (action) {
            is NativeBulkAction.AddTag -> resources.getQuantityString(R.plurals.bulk_tag_added, count, action.tag.name, count)
            is NativeBulkAction.RemoveTag -> resources.getQuantityString(R.plurals.bulk_tag_removed, count, action.tag.name, count)
            is NativeBulkAction.SetSender -> action.sender?.let {
                resources.getQuantityString(R.plurals.bulk_sender_set, count, it.name, count)
            } ?: resources.getQuantityString(R.plurals.bulk_sender_cleared, count, count)
            is NativeBulkAction.SetType -> action.type?.let {
                resources.getQuantityString(R.plurals.bulk_type_set, count, it.name, count)
            } ?: resources.getQuantityString(R.plurals.bulk_type_cleared, count, count)
            NativeBulkAction.RetryOcr -> if (count == 0) getString(R.string.bulk_ocr_none) else
                resources.getQuantityString(R.plurals.bulk_ocr_started, count, count) +
                    if (result.skipped > 0) " " + resources.getQuantityString(R.plurals.bulk_ocr_skipped, result.skipped, result.skipped) else ""
            NativeBulkAction.RebuildPdf -> if (count == 0) getString(R.string.bulk_ocr_none) else
                resources.getQuantityString(R.plurals.bulk_rebuild_started, count, count) +
                    if (result.skipped > 0) " " + resources.getQuantityString(R.plurals.bulk_ocr_skipped, result.skipped, result.skipped) else ""
            is NativeBulkAction.SetDate -> action.date?.let {
                resources.getQuantityString(R.plurals.bulk_date_set_done, count, it, count)
            } ?: resources.getQuantityString(R.plurals.bulk_date_cleared, count, count)
            NativeBulkAction.LearnedFiling -> if (count == 0) getString(R.string.bulk_learned_none) else
                resources.getQuantityString(R.plurals.bulk_learned_done, count, result.assignments, count) +
                    if (result.skipped > 0) " " + resources.getQuantityString(R.plurals.bulk_learned_skipped, result.skipped, result.skipped) else ""
            NativeBulkAction.Trash -> resources.getQuantityString(R.plurals.bulk_trashed, count, count)
            NativeBulkAction.Merge -> getString(R.string.bulk_merge_created, result.title)
        }
    }

    /** "Export selected": one ZIP from the server, then the system save dialog. The selection stays. */
    private fun exportSelected() {
        val selected = state.selectedIds
        if (!state.selectionMode || state.view != "documents" || state.bulkBusy) return
        val path = try { nativeExportPath(selected) } catch (_: IllegalArgumentException) {
            state.error = getString(R.string.bulk_export_too_many)
            return
        }
        state.bulkStep = ""
        state.notice = ""
        saveDownload({ api.download(path, "application/zip,application/json", setOf("application/zip"), 1024L * 1024 * 1024) },
            "kairos-documents.zip")
    }

    /** Light or dark status and navigation bar icons over the app's own background, drawn edge to edge. */
    private fun setSystemBars(dark: Boolean) {
        if (systemBarsDark == dark) return
        systemBarsDark = dark
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    private fun openSettings() {
        if (state.selectionMode || state.bulkBusy || state.screen == "settings") return
        state.settingsReturn = state.screen
        state.error = ""
        state.screen = "settings"
    }

    private fun closeSettings() {
        state.screen = state.settingsReturn.takeIf { it != "settings" } ?: "list"
    }

    private fun setTheme(value: NativeThemePreference) {
        appearance.theme = value
        state.theme = value
    }

    private fun setLanguage(value: NativeLanguagePreference) {
        state.language = value
        // Android 13+ applies the per-app locale itself (the manifest handles the change without a restart).
        if (appearance.setLanguage(value)) recreate()
    }

    private fun openOverview() {
        if (state.selectionMode || state.bulkBusy) return
        state.error = ""
        state.screen = "overview"
        state.collectionDraft = NativeCollectionDraft()
        loadOverview()
        if (!state.libraryChoicesReady && !state.libraryChoicesLoading) loadLibraryChoices()
    }

    private var automaticGeneration = 0

    private fun loadAutomatic(group: String, offset: Int) {
        val generation = ++automaticGeneration
        val account = accountGeneration
        state.automaticError = false
        state.automaticLoading = true
        api.async({ api.request("/api/overview?collection=$group&offset=$offset") }) { result ->
            if (generation != automaticGeneration || account != accountGeneration) return@async
            state.automaticLoading = false
            result.onSuccess { state.automatic = it.takeIf { data -> data.has("counts") } }
                .onFailure { state.automaticError = true }
        }
    }

    private fun loadOverview() {
        loadAutomatic(state.automatic?.text("selected") ?: "bills", state.automatic?.optInt("offset") ?: 0)
        overviewGeneration += 1
        val generation = overviewGeneration
        val account = accountGeneration
        state.overviewLoading = true
        state.overviewError = ""
        api.async({ NativeOverview.fromJson(api.request("/api/overview")) }) { result ->
            if (generation != overviewGeneration || account != accountGeneration) return@async
            state.overviewLoading = false
            result.onSuccess { state.overview = it }
                .onFailure { state.overviewError = it.message?.ifBlank { null } ?: getString(R.string.overview_load_failed) }
        }
        loadSavedViews(previews = true)
    }

    /** Own saved views, the ones others shared, and (on the Overview) a preview of each pinned collection. */
    private fun loadSavedViews(previews: Boolean) {
        savedViewsGeneration += 1
        val generation = savedViewsGeneration
        val account = accountGeneration
        state.savedViewsLoading = true
        state.savedViewsError = ""
        api.async({
            val own = NativeSavedView.list(api.request("/api/saved-views"), "views", owned = true)
            val shared = runCatching { NativeSavedView.list(api.request("/api/shared-filing"), "saved_views", owned = false) }
            own to shared
        }) { result ->
            if (generation != savedViewsGeneration || account != accountGeneration) return@async
            state.savedViewsLoading = false
            result.onSuccess { (own, shared) ->
                state.savedViews = own
                state.sharedSavedViews = shared.getOrDefault(emptyList())
                state.sharedSavedViewsError = if (shared.isFailure) getString(R.string.saved_views_shared_failed) else ""
                if (previews) loadCollectionPreviews(own.filter { it.dashboardPinned })
            }.onFailure { state.savedViewsError = it.message?.ifBlank { null } ?: getString(R.string.saved_views_load_failed) }
        }
    }

    private fun loadCollectionPreviews(views: List<NativeSavedView>) {
        previewsGeneration += 1
        val generation = previewsGeneration
        val account = accountGeneration
        state.collectionPreviews = emptyMap()
        if (views.isEmpty()) return
        api.async({
            views.associate { view ->
                view.id to runCatching { NativeCollectionPreview.fromJson(api.request(nativeCollectionPath(view))) }
            }
        }) { result ->
            if (generation != previewsGeneration || account != accountGeneration) return@async
            state.collectionPreviews = result.getOrDefault(emptyMap())
        }
    }

    private fun openOverviewList(view: String) {
        if (view !in setOf("documents", "exceptions", "actions", "shared", "trash")) return
        state.search = ""
        state.libraryFilters = NativeLibraryFilters()
        showList(view)
    }

    private fun searchOverview(query: String) {
        state.search = query.trim()
        state.libraryFilters = NativeLibraryFilters()
        showList("documents")
    }

    private fun openOverviewDocument(id: String) {
        state.detailReturn = "overview"
        showDocument(id)
    }

    private fun openSavedViews() {
        if (state.selectionMode || state.bulkBusy) return
        state.error = ""
        state.savedViewName = ""
        state.confirmDeleteView = null
        state.screen = "savedViews"
        loadSavedViews(previews = false)
    }

    private fun applySavedView(view: NativeSavedView) {
        val applied = view.toLibrary(state.libraryFilters.sort)
        state.search = applied.search
        state.libraryFilters = applied.filters
        val parts = mutableListOf(getString(R.string.saved_view_opened, view.name))
        if (NativeSavedViewGap.OTHER_PERSON_FILING in applied.gaps) parts += getString(R.string.saved_view_gap_shared_filing)
        if (NativeSavedViewGap.INVALID in applied.gaps) parts += getString(R.string.saved_view_gap_invalid)
        showList("documents")
        state.notice = parts.joinToString(" ")
    }

    private fun saveCurrentView() {
        if (state.savedViewBusy) return
        val body = nativeSavedViewPayload(state.savedViewName, state.appliedSearch, state.libraryFilters)
        if (body == null) {
            state.error = getString(R.string.saved_view_invalid)
            return
        }
        val account = accountGeneration
        state.savedViewBusy = true
        state.error = ""
        api.async({ NativeSavedView.fromJson(api.request("/api/saved-views", "POST", body)) }) { result ->
            if (account != accountGeneration) return@async
            state.savedViewBusy = false
            result.onSuccess { created ->
                state.savedViewName = ""
                state.notice = getString(R.string.saved_view_saved, created?.name ?: body.optString("name"))
                loadSavedViews(previews = false)
            }.onFailure { state.error = it.message?.ifBlank { null } ?: getString(R.string.saved_view_save_failed) }
        }
    }

    /** "Add collection" on the Overview: a new saved search pinned to the dashboard (the PWA's DashboardCollections). */
    private fun createCollection() {
        val draft = state.collectionDraft
        if (draft.busy) return
        val body = nativeCollectionPayload(draft.name, draft.query, draft.tagId)
        if (body == null) {
            draft.error = getString(R.string.collection_invalid)
            return
        }
        val account = accountGeneration
        draft.busy = true
        draft.error = ""
        api.async({ NativeSavedView.fromJson(api.request("/api/saved-views", "POST", body)) }) { result ->
            if (account != accountGeneration || state.collectionDraft !== draft) return@async
            draft.busy = false
            result.onSuccess { created ->
                state.notice = getString(R.string.collection_added, created?.name ?: body.optString("name"))
                state.collectionDraft = NativeCollectionDraft()
                loadSavedViews(previews = state.screen == "overview")
            }.onFailure { draft.error = it.message?.ifBlank { null } ?: getString(R.string.collection_save_failed) }
        }
    }

    private fun setSavedViewPinned(view: NativeSavedView, pinned: Boolean) {
        if (state.savedViewBusy || !view.owned) return
        val account = accountGeneration
        state.savedViewBusy = true
        state.error = ""
        api.async({ api.request(nativeSavedViewPath(view), "PATCH", JSONObject().put("dashboard_pinned", pinned)) }) { result ->
            if (account != accountGeneration) return@async
            state.savedViewBusy = false
            result.onSuccess {
                state.notice = getString(if (pinned) R.string.saved_view_pinned else R.string.saved_view_unpinned, view.name)
                loadSavedViews(previews = state.screen == "overview")
            }.onFailure { state.error = it.message?.ifBlank { null } ?: getString(R.string.saved_view_save_failed) }
        }
    }

    private fun deleteSavedView(view: NativeSavedView) {
        if (state.savedViewBusy || !view.owned) return
        val account = accountGeneration
        state.savedViewBusy = true
        state.error = ""
        api.async({ api.request(nativeSavedViewPath(view), "DELETE") }) { result ->
            if (account != accountGeneration) return@async
            state.savedViewBusy = false
            result.onSuccess {
                state.savedViews = state.savedViews.filter { it.id != view.id }
                state.notice = getString(R.string.saved_view_deleted, view.name)
                loadSavedViews(previews = false)
            }.onFailure { state.error = it.message?.ifBlank { null } ?: getString(R.string.saved_view_delete_failed) }
        }
    }

    private fun signOut() {
        invalidateAccountUi()
        state.accountName = ""
        state.pendingCount = 0
        state.screen = "loading"
        state.busy = true
        val usingToken = api.hasToken
        val device = api.hasDeviceCredential
        // A browser sign-in is ended on the server too (best effort); it is forgotten here either way.
        api.async({ if (device) api.request("/api/app-auth/token", "DELETE") else if (!usingToken) api.request("/api/session", "DELETE") }) { _ ->
            api.clearSession()
            state.password = ""
            state.code = ""
            state.screen = if (usingToken || device) "server" else "login"
            state.busy = false
        }
    }

    private fun changeServer() {
        invalidateAccountUi()
        api.clearSession()
        state.accountName = ""
        state.pendingCount = 0
        state.screen = "server"
        state.error = ""
    }

    private fun invalidateAccountUi() {
        qrReader.reset()
        accountGeneration += 1
        listGeneration += 1
        documentGeneration += 1
        clearPreview()
        clearPendingSave()
        state.documents = emptyList()
        state.document = null
        state.nextCursor = ""
        state.loadingMore = false
        state.offerUnassigned = 0
        state.confirmTrash = false
        state.search = ""
        state.appliedSearch = ""
        state.libraryFilters = NativeLibraryFilters()
        state.draftLibraryFilters = NativeLibraryFilters()
        state.filterError = ""
        libraryChoicesGeneration += 1
        clearSelection()
        state.bulkBusy = false
        state.libraryChoices = NativeLibraryChoices()
        state.libraryChoicesLoading = false
        state.libraryChoicesReady = false
        state.libraryChoicesError = ""
        state.libraryPicker = ""
        state.libraryPickerSearch = ""
        state.username = ""
        state.password = ""
        state.code = ""
        state.codeRequired = false
        state.setupKey = ""
        state.draftTitle = ""
        state.draftDate = ""
        state.draftActionStatus = "none"
        state.draftDueDate = ""
        state.draftActionNote = ""
        state.draftAsn = ""
        state.draftCorrespondentId = ""
        state.draftDocumentTypeId = ""
        state.draftTagIds = emptySet()
        state.correspondents = emptyList()
        state.documentTypes = emptyList()
        state.availableTags = emptyList()
        state.filingLoading = false
        state.filingReady = false
        state.filingError = ""
        state.filingCreateError = ""
        state.filingCreating = false
        state.filingPicker = ""
        state.filingSearch = ""
        state.notes = emptyList()
        state.notesNextOffset = null
        state.notesBusy = false
        state.noteSaving = false
        state.notesError = ""
        state.noteDraft = ""
        pages.closePreview(state.extras.pages)
        state.extras = NativeExtrasState()
        state.bundle = NativeBundleState()
        state.libraryWork = NativeLibraryWorkState()
        state.filing = NativeFilingState()
        state.security = NativeSecurityState()
        state.people = NativePeopleState()
        state.work = NativeWorkState()
        state.automation = NativeAutomationState()
        state.paper = NativePaperState()
        state.usingToken = false
        state.sessionOwner = false
        state.menuOpen = false
        overviewGeneration += 1
        savedViewsGeneration += 1
        previewsGeneration += 1
        state.detailReturn = "list"
        state.automatic = null
        state.automaticLoading = false
        state.automaticError = false
        state.overview = null
        state.overviewLoading = false
        state.overviewError = ""
        state.savedViews = emptyList()
        state.sharedSavedViews = emptyList()
        state.savedViewsLoading = false
        state.savedViewsError = ""
        state.sharedSavedViewsError = ""
        state.collectionPreviews = emptyMap()
        state.collectionDraft = NativeCollectionDraft()
        state.savedViewName = ""
        state.savedViewBusy = false
        state.confirmDeleteView = null
        state.notice = ""
        state.error = ""
    }

    override fun onDestroy() {
        review.close()
        clearPreview()
        pages.closePreview(state.extras.pages, deleteNow = true)
        // A restart keeps the download for the save location still being chosen (see onSaveInstanceState).
        if (!isChangingConfigurations) clearPendingSave()
        api.close()
        super.onDestroy()
    }
}

internal class NativeState {
    var screen by mutableStateOf("server")
    var server by mutableStateOf("")
    var username by mutableStateOf("")
    var accountName by mutableStateOf("")
    var password by mutableStateOf("")
    var token by mutableStateOf("")
    var code by mutableStateOf("")
    var setupKey by mutableStateOf("")
    var codeRequired by mutableStateOf(false)
    var view by mutableStateOf("documents")
    var search by mutableStateOf("")
    var appliedSearch by mutableStateOf("")
    var libraryFilters by mutableStateOf(NativeLibraryFilters())
    var draftLibraryFilters by mutableStateOf(NativeLibraryFilters())
    var filterError by mutableStateOf("")
    var libraryChoices by mutableStateOf(NativeLibraryChoices())
    var libraryChoicesLoading by mutableStateOf(false)
    var libraryChoicesReady by mutableStateOf(false)
    var libraryChoicesError by mutableStateOf("")
    var libraryPicker by mutableStateOf("")
    var libraryPickerSearch by mutableStateOf("")
    var selectionMode by mutableStateOf(false)
    var selectedIds by mutableStateOf<List<String>>(emptyList())
    var bulkBusy by mutableStateOf(false)
    var bulkStep by mutableStateOf("")
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var offerUnassigned by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var libraryTotal by mutableIntStateOf(0)
    var nextCursor by mutableStateOf("")
    var intakeBusy by mutableStateOf(false)
    var pendingCount by mutableIntStateOf(0)
    var documents by mutableStateOf<List<NativeDocument>>(emptyList())
    var document by mutableStateOf<NativeDocument?>(null)
    var previewBitmap by mutableStateOf<android.graphics.Bitmap?>(null)
    var previewPage by mutableIntStateOf(0)
    var previewPages by mutableIntStateOf(0)
    var previewBusy by mutableStateOf(false)
    var previewError by mutableStateOf("")
    var confirmTrash by mutableStateOf(false)
    var draftTitle by mutableStateOf("")
    var draftDate by mutableStateOf("")
    var draftActionStatus by mutableStateOf("none")
    var draftDueDate by mutableStateOf("")
    var draftActionNote by mutableStateOf("")
    var draftAsn by mutableStateOf("")
    var draftCorrespondentId by mutableStateOf("")
    var draftDocumentTypeId by mutableStateOf("")
    var draftTagIds by mutableStateOf<Set<String>>(emptySet())
    var correspondents by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var documentTypes by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var availableTags by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var filingLoading by mutableStateOf(false)
    var filingReady by mutableStateOf(false)
    var filingError by mutableStateOf("")
    var filingCreateError by mutableStateOf("")
    var filingCreating by mutableStateOf(false)
    var filingPicker by mutableStateOf("")
    var filingSearch by mutableStateOf("")
    var notes by mutableStateOf<List<NativeNote>>(emptyList())
    var notesNextOffset by mutableStateOf<Int?>(null)
    var notesBusy by mutableStateOf(false)
    var noteSaving by mutableStateOf(false)
    var notesError by mutableStateOf("")
    var noteDraft by mutableStateOf("")
    var detailTab by mutableStateOf("preview")
    var extras by mutableStateOf(NativeExtrasState())
    var detailReturn by mutableStateOf("list")
    var automatic by mutableStateOf<org.json.JSONObject?>(null)
    var automaticLoading by mutableStateOf(false)
    var automaticError by mutableStateOf(false)
    var overview by mutableStateOf<NativeOverview?>(null)
    var overviewLoading by mutableStateOf(false)
    var overviewError by mutableStateOf("")
    var savedViews by mutableStateOf<List<NativeSavedView>>(emptyList())
    var sharedSavedViews by mutableStateOf<List<NativeSavedView>>(emptyList())
    var savedViewsLoading by mutableStateOf(false)
    var savedViewsError by mutableStateOf("")
    var sharedSavedViewsError by mutableStateOf("")
    var collectionDraft by mutableStateOf(NativeCollectionDraft())
    var collectionPreviews by mutableStateOf<Map<String, Result<NativeCollectionPreview>>>(emptyMap())
    var savedViewName by mutableStateOf("")
    var savedViewBusy by mutableStateOf(false)
    var confirmDeleteView by mutableStateOf<NativeSavedView?>(null)
    var filing by mutableStateOf(NativeFilingState())
    var menuOpen by mutableStateOf(false)
    var theme by mutableStateOf(NativeThemePreference.SYSTEM)
    var language by mutableStateOf(NativeLanguagePreference.SYSTEM)
    var settingsReturn by mutableStateOf("list")
    var usingToken by mutableStateOf(false)
    var sessionOwner by mutableStateOf(false)
    var security by mutableStateOf(NativeSecurityState())
    var people by mutableStateOf(NativePeopleState())
    var work by mutableStateOf(NativeWorkState())
    var automation by mutableStateOf(NativeAutomationState())
    var paper by mutableStateOf(NativePaperState())
    var qr by mutableStateOf<NativeQrState?>(null)
    var pendingNotices by mutableIntStateOf(0)
    var bundle by mutableStateOf(NativeBundleState())
    var libraryWork by mutableStateOf(NativeLibraryWorkState())
}


@Composable
private fun NativeApp(
    state: NativeState,
    connect: () -> Unit,
    signIn: () -> Unit,
    setup: () -> Unit,
    showList: (String) -> Unit,
    loadMore: () -> Unit,
    showDocument: (String) -> Unit,
    backFromDocument: () -> Unit,
    loadPreviewPage: (Int) -> Unit,
    saveDocument: () -> Unit,
    saveOriginal: () -> Unit,
    saveArchive: () -> Unit,
    trashDocument: () -> Unit,
    restoreDocument: (NativeDocument) -> Unit,
    retryProcessing: () -> Unit,
    loadFilingOptions: (String) -> Unit,
    createFilingItem: (String, String, Set<String>) -> Unit,
    loadNotes: (Int) -> Unit,
    addNote: () -> Unit,
    openLibraryFilters: () -> Unit,
    retryLibraryChoices: () -> Unit,
    reloadList: (String) -> Unit,
    enterSelection: (NativeDocument?) -> Unit,
    toggleSelection: (NativeDocument) -> Unit,
    selectLoaded: () -> Unit,
    clearSelection: () -> Unit,
    openBulkActions: () -> Unit,
    runBulk: (NativeBulkAction) -> Unit,
    signOut: () -> Unit,
    changeServer: () -> Unit,
    bindUnassigned: () -> Unit,
    retryShared: () -> Unit,
    startScan: () -> Unit,
    pickFiles: () -> Unit,
    pickPhotos: () -> Unit,
    overviewActions: NativeOverviewActions,
    extras: NativeDocumentExtras,
    filing: NativeFilingManager,
    account: NativeAccountManager,
    settings: NativeSettingsActions,
    review: NativePhotoReview,
    qrReader: NativeQrReader,
    automation: NativeAutomationManager,
    emailDocument: NativeEmailDocumentActions,
    sharing: NativeSharingActions,
    pages: NativePagesActions,
    paper: NativePaperManager,
    copyActions: NativeCopyActions,
    libraryActions: NativeLibraryWork,
    exportSelected: () -> Unit,
    browserSignIn: () -> Unit,
) {
    val colors = nativeKairosColors(state.theme, isSystemInDarkTheme())
    LaunchedEffect(colors.dark) { settings.systemBars(colors.dark) }
    KairosTheme(colors) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(if (colors.dark) R.drawable.kairos_mark_dark else R.drawable.kairos_mark), contentDescription = null,
                        tint = Color.Unspecified, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.size(10.dp))
                    Text("Kairos", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        color = Tone.accent, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.native_preview), style = MaterialTheme.typography.labelSmall,
                        color = Tone.muted)
                }
                HorizontalDivider(color = colors.divider)
                if (state.error.isNotBlank()) {
                    Card(Modifier.fillMaxWidth().padding(16.dp), colors = CardDefaults.cardColors(containerColor = Tone.dangerContainer)) {
                        Text(state.error, Modifier.padding(16.dp), color = Tone.danger)
                    }
                }
                if (state.notice.isNotBlank()) {
                    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = Tone.successContainer)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(state.notice, Modifier.weight(1f), color = Tone.accent)
                            if (state.pendingCount > 0 || state.pendingNotices > 0)
                                TextButton(retryShared) { Text(stringResource(R.string.retry)) }
                        }
                    }
                }
                if (state.offerUnassigned > 0) AlertDialog(onDismissRequest = { state.offerUnassigned = 0 },
                    title = { Text(stringResource(R.string.share_bind_title)) },
                    text = { Text(LocalContext.current.resources.getQuantityString(R.plurals.share_bind_message,
                        state.offerUnassigned, state.offerUnassigned,
                        if (state.accountName.startsWith("token-")) stringResource(R.string.this_account) else state.accountName)) },
                    confirmButton = { TextButton(bindUnassigned) { Text(stringResource(R.string.share_bind_confirm)) } },
                    dismissButton = { TextButton({ state.offerUnassigned = 0 }) { Text(stringResource(R.string.later)) } })
                if (state.confirmTrash) AlertDialog(onDismissRequest = { state.confirmTrash = false },
                    title = { Text(stringResource(R.string.trash_confirm_title)) },
                    text = { Text(stringResource(R.string.trash_confirm_help)) },
                    confirmButton = { TextButton(trashDocument) { Text(stringResource(R.string.move_to_trash)) } },
                    dismissButton = { TextButton({ state.confirmTrash = false }) { Text(stringResource(R.string.cancel)) } })
                if (state.filingPicker.isNotBlank()) FilingPickerDialog(state, createFilingItem)
                if (state.libraryPicker.isNotBlank() && state.screen == "filters") LibraryChoiceDialog(state)
                if (state.bulkStep == "bundle" && state.screen == "list" && state.selectionMode)
                    BundleDialog(state.bundle, sharing, onDismiss = { state.bulkStep = "" })
                else if (state.bulkStep.isNotBlank() && state.screen == "list" && state.selectionMode) BulkActionDialog(
                    state.bulkStep, state.selectedIds.size, state.libraryChoices, state.libraryChoicesReady,
                    state.libraryChoicesError, state.selectedIds.map { id -> state.documents.firstOrNull { it.id == id }?.title.orEmpty() },
                    onStep = { step ->
                        if (step == "bundle") sharing.openBundle(state.selectedIds)
                        state.bulkStep = step
                    }, onRetryChoices = retryLibraryChoices,
                    onRun = runBulk, onExport = exportSelected, onDismiss = { state.bulkStep = "" })
                state.qr?.let { if (state.screen == "list" || state.screen == "detail") QrResultDialog(it, qrReader) }
                if (review.session != null) PhotoReviewScreen(review, Modifier.weight(1f))
                else when (state.screen) {
                    "server" -> EntryForm(stringResource(R.string.connect_title), stringResource(R.string.connect_help)) {
                        OutlinedTextField(state.server, { state.server = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.server_address)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { connect() }))
                        OutlinedTextField(state.token, { state.token = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.api_token_optional)) },
                            supportingText = { Text(stringResource(R.string.api_token_help)) },
                            visualTransformation = PasswordVisualTransformation(), singleLine = true)
                        Spacer(Modifier.height(20.dp))
                        Button(connect, Modifier.fillMaxWidth(), enabled = !state.busy) { Text(stringResource(R.string.connect)) }
                        BrowserSignInButton(state.busy, browserSignIn)
                        TextButton(settings.open) { Text(stringResource(R.string.settings_title)) }
                    }
                    "setup" -> EntryForm(stringResource(R.string.setup_title), state.server) {
                        OutlinedTextField(state.setupKey, { state.setupKey = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.setup_key)) }, singleLine = true)
                        OutlinedTextField(state.username, { state.username = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.username)) }, singleLine = true)
                        OutlinedTextField(state.password, { state.password = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.password)) }, visualTransformation = PasswordVisualTransformation())
                        Spacer(Modifier.height(16.dp))
                        Button(setup, Modifier.fillMaxWidth(), enabled = !state.busy) { Text(stringResource(R.string.create_owner)) }
                    }
                    "login" -> EntryForm(stringResource(R.string.sign_in), state.server) {
                        OutlinedTextField(state.username, { state.username = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.username)) }, singleLine = true)
                        OutlinedTextField(state.password, { state.password = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.password)) }, visualTransformation = PasswordVisualTransformation())
                        if (state.codeRequired) OutlinedTextField(state.code, { state.code = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.auth_code)) }, singleLine = true)
                        Spacer(Modifier.height(16.dp))
                        Button(signIn, Modifier.fillMaxWidth(), enabled = !state.busy) { Text(stringResource(R.string.sign_in)) }
                        BrowserSignInButton(state.busy, browserSignIn)
                        TextButton(changeServer) { Text(stringResource(R.string.change_server)) }
                        TextButton(settings.open) { Text(stringResource(R.string.settings_title)) }
                    }
                    "list" -> {
                        BackHandler(enabled = state.selectionMode) { if (!state.bulkBusy) clearSelection() }
                        val work = state.libraryWork
                        // With large text the header actions stack and everything above the list scrolls with it.
                        val fontScale = LocalDensity.current.fontScale
                        val largeText = fontScale >= NATIVE_LARGE_TEXT_SCALE
                        Column(Modifier.weight(1f)) {
                            if (state.selectionMode) LibrarySelectionBar(state.selectedIds.size,
                                state.documents.count { it.access == "owner" }, state.bulkBusy,
                                selectLoaded, openBulkActions, clearSelection)
                            else LibraryHeader(state, largeText, overviewActions.open, { reloadList(state.view) }) {
                                DropdownMenu(state.menuOpen, onDismissRequest = { state.menuOpen = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.filing_manage_title)) },
                                        onClick = { state.menuOpen = false; filing.open() })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.security_title)) },
                                        onClick = { state.menuOpen = false; account.openSecurity() })
                                    if (account.access.people) DropdownMenuItem(text = { Text(stringResource(R.string.people_title)) },
                                        onClick = { state.menuOpen = false; account.openPeople() })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.automation_title)) },
                                        onClick = { state.menuOpen = false; automation.open() })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.paper_archive_title)) },
                                        onClick = { state.menuOpen = false; paper.open() })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.work_title)) },
                                        onClick = { state.menuOpen = false; account.openWork() })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.settings_title)) },
                                        onClick = { state.menuOpen = false; settings.open() })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.sign_out)) },
                                        onClick = { state.menuOpen = false; signOut() })
                                }
                            }
                            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                item(key = "intake") {
                                    LibraryIntakeRow(state.intakeBusy, fontScale >= NATIVE_INTAKE_GRID_SCALE, startScan, pickFiles, pickPhotos) {
                                        ReadQrButton(qrReader::scan, it)
                                    }
                                }
                                item(key = "search") {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            OutlinedTextField(state.search, { state.search = it.take(200) }, Modifier.weight(1f),
                                                label = { Text(stringResource(if (state.view == "shared") R.string.shared_search
                                                    else R.string.search_documents)) }, singleLine = true,
                                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                keyboardActions = KeyboardActions(onSearch = { showList(state.view) }))
                                            TextButton({ showList(state.view) }, Modifier.heightIn(min = 48.dp)) {
                                                Text(stringResource(R.string.search))
                                            }
                                        }
                                        if (state.view == "documents") {
                                            if (nativeMeaningSearch(work.semanticAvailable, state.search, state.libraryFilters.sort))
                                                Text(stringResource(R.string.search_meaning_on), style = MaterialTheme.typography.bodySmall,
                                                    color = Tone.muted)
                                            SearchTips(work, state.search) { state.search = it }
                                        }
                                        if (state.search == state.appliedSearch && work.suggestion.isNotBlank() && !state.busy && state.documents.isEmpty())
                                            TextButton(libraryActions::useSuggestion, Modifier.heightIn(min = 48.dp)) {
                                                Text(stringResource(R.string.search_did_you_mean, work.suggestion))
                                            }
                                        if (state.view == "shared") SharedChipsRow(work, !state.busy, libraryActions::chooseChip)
                                    }
                                }
                                if (state.view == "documents") item(key = "filters") {
                                    LibraryFilterRow(state.libraryFilters != NativeLibraryFilters(), state.selectionMode,
                                        state.documents.any { it.access == "owner" }, openLibraryFilters,
                                        overviewActions.openSaved) { enterSelection(null) }
                                }
                                if (state.busy) item(key = "loading") { Text(stringResource(R.string.loading), Modifier.padding(24.dp)) }
                                else if (state.documents.isEmpty() && state.error.isBlank()) item(key = "empty") {
                                    Text(stringResource(
                                        if (state.appliedSearch.isNotBlank() || (state.view == "shared" && work.sharedChip != null) ||
                                            (state.view == "documents" && state.libraryFilters != NativeLibraryFilters()))
                                            R.string.no_matching_documents else R.string.no_documents), Modifier.padding(24.dp))
                                }
                                else {
                                if (state.view == "exceptions" && nativeResolvableCopies(state.documents).isNotEmpty() ||
                                    state.view == "exceptions" && work.confirmResolve)
                                    item(key = "resolve-copies") {
                                        ResolveCopiesBox(work, Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                            libraryActions::resolveAllCopies)
                                    }
                                if (state.view == "documents" && state.documents.isNotEmpty()) item(key = "total") {
                                    Text(androidx.compose.ui.res.pluralStringResource(R.plurals.overview_collection_count,
                                        state.libraryTotal, state.libraryTotal), Modifier.padding(horizontal = 20.dp), color = Tone.muted)
                                }
                                items(state.documents, key = { it.id }) { document ->
                                    val cardModifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                                    if (state.view == "trash") {
                                        Card(modifier = cardModifier, shape = RoundedCornerShape(18.dp),
                                            colors = CardDefaults.cardColors(containerColor = Tone.card)) {
                                            Column(Modifier.padding(18.dp)) {
                                                Text(document.title, fontWeight = FontWeight.SemiBold,
                                                    style = MaterialTheme.typography.titleMedium)
                                                if (document.trashedAt.isNotBlank()) Text(document.trashedAt.take(10),
                                                    style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                                                if (document.access == "owner") OutlinedButton({ restoreDocument(document) },
                                                    enabled = !state.busy) { Text(stringResource(R.string.restore_document)) }
                                            }
                                        }
                                    } else if (state.view == "documents" && document.access == "owner") {
                                        val selected = document.id in state.selectedIds
                                        val selectLabel = stringResource(R.string.bulk_select_document, document.title)
                                        val interaction = if (state.selectionMode) Modifier.toggleable(selected,
                                            enabled = !state.bulkBusy, role = Role.Checkbox) { toggleSelection(document) }
                                        else Modifier.combinedClickable(onLongClickLabel = selectLabel,
                                            onLongClick = { enterSelection(document) }) { showDocument(document.id) }
                                        Card(modifier = cardModifier, shape = RoundedCornerShape(18.dp),
                                            colors = CardDefaults.cardColors(containerColor =
                                                if (selected) Tone.selected else Tone.card)) {
                                            Row(interaction.fillMaxWidth().padding(18.dp),
                                                verticalAlignment = Alignment.CenterVertically) {
                                                if (state.selectionMode) Checkbox(checked = selected, onCheckedChange = null,
                                                    modifier = Modifier.padding(end = 12.dp))
                                                Column(Modifier.weight(1f)) {
                                                    val query = state.appliedSearch
                                                    Text(nativeSearchHit(document.title, query), fontWeight = FontWeight.SemiBold,
                                                        style = MaterialTheme.typography.titleMedium)
                                                    val details = listOfNotNull(document.correspondent?.name, document.documentType?.name,
                                                        document.date, document.originalName.takeIf { name ->
                                                            name != document.title && query.isNotBlank() && name.contains(query, ignoreCase = true)
                                                        }, document.tags.firstOrNull { query.isNotBlank() && it.name.contains(query, ignoreCase = true) }?.name)
                                                        .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                                                    if (details.isNotBlank()) Text(nativeSearchHit(details, query),
                                                        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                                                    if (document.snippet.isNotBlank()) Text(nativeSearchHit(document.snippet, query),
                                                        style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                                                }
                                            }
                                        }
                                    } else WorkDocumentCard(document, state.view, work, cardModifier,
                                        onOpen = { showDocument(document.id) },
                                        onRun = { libraryActions.run(document, it) },
                                        onCalendar = { libraryActions.addToCalendar(document) })
                                }
                                }
                                if (state.nextCursor.isNotEmpty() && !state.busy) item(key = "load-more") {
                                    TextButton(loadMore, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.loadingMore) {
                                        Text(stringResource(if (state.loadingMore) R.string.loading else R.string.load_more))
                                    }
                                }
                            }
                        }
                        LibraryNavigationBar(state.view, !state.bulkBusy, showList)
                    }
                    "filters" -> {
                        BackHandler { state.libraryPicker = ""; state.screen = "list" }
                        val invalidFilters = stringResource(R.string.library_filters_invalid)
                        val customMessages = NativeCustomFilterProblem.entries.associateWith { customFilterMessage(it) }
                        Column(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton({ state.screen = "list" }) { Text(stringResource(R.string.back)) }
                            Text(stringResource(R.string.library_filters), style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.library_sort), style = MaterialTheme.typography.titleMedium)
                            val sortChoices = listOf("" to R.string.library_sort_default,
                                "newest" to R.string.library_sort_newest,
                                "oldest" to R.string.library_sort_oldest,
                                "document_newest" to R.string.library_sort_date_newest,
                                "document_oldest" to R.string.library_sort_date_oldest,
                                "title_asc" to R.string.library_sort_title_asc,
                                "title_desc" to R.string.library_sort_title_desc)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            sortChoices.forEach { (value, label) ->
                                FilterChip(selected = state.draftLibraryFilters.sort == value,
                                    onClick = { state.draftLibraryFilters = state.draftLibraryFilters.copy(sort = value) },
                                    label = { Text(stringResource(label)) })
                            }
                            }
                            Text(stringResource(R.string.library_sort_selected,
                                stringResource(sortChoices.first { it.first == state.draftLibraryFilters.sort }.second)),
                                style = MaterialTheme.typography.bodySmall, color = Tone.accent)
                            Text(stringResource(R.string.library_date_range), style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(state.draftLibraryFilters.dateFrom,
                                { state.draftLibraryFilters = state.draftLibraryFilters.copy(dateFrom = it); state.filterError = "" },
                                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.library_date_from)) },
                                supportingText = { Text(stringResource(R.string.iso_date_hint)) }, singleLine = true)
                            OutlinedTextField(state.draftLibraryFilters.dateTo,
                                { state.draftLibraryFilters = state.draftLibraryFilters.copy(dateTo = it); state.filterError = "" },
                                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.library_date_to)) },
                                supportingText = { Text(stringResource(R.string.iso_date_hint)) }, singleLine = true)
                            Text(stringResource(R.string.library_paper_copy), style = MaterialTheme.typography.titleMedium)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("" to R.string.library_copy_any, "paper" to R.string.library_copy_paper,
                                    "virtual" to R.string.library_copy_digital,
                                    "missing" to R.string.library_copy_missing).forEach { (value, label) ->
                                    FilterChip(selected = state.draftLibraryFilters.copyStatus == value,
                                        onClick = { state.draftLibraryFilters = state.draftLibraryFilters.copy(copyStatus = value) },
                                        label = { Text(stringResource(label)) })
                                }
                            }
                            Text(stringResource(R.string.library_filing), style = MaterialTheme.typography.titleMedium)
                            if (state.libraryChoicesLoading) Text(stringResource(R.string.loading))
                            if (state.libraryChoicesError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(state.libraryChoicesError, Modifier.weight(1f), color = Tone.danger)
                                TextButton(retryLibraryChoices) { Text(stringResource(R.string.retry)) }
                            }
                            val choices = state.libraryChoices
                            val draft = state.draftLibraryFilters
                            listOf(Triple("correspondent", R.string.library_sender, choices.correspondents.firstOrNull { it.id == draft.correspondentId }),
                                Triple("type", R.string.library_type, choices.documentTypes.firstOrNull { it.id == draft.documentTypeId }),
                                Triple("tag", R.string.library_tag, choices.tags.firstOrNull { it.id == draft.tagId })
                            ).forEach { (kind, label, chosen) ->
                                val any = stringResource(R.string.library_copy_any)
                                OutlinedButton({ state.libraryPickerSearch = ""; state.libraryPicker = kind },
                                    Modifier.fillMaxWidth(), enabled = state.libraryChoicesReady) {
                                    Text(stringResource(R.string.library_choice_value, stringResource(label), chosen?.name ?: any),
                                        Modifier.weight(1f))
                                }
                            }
                            if (draft.tagId.isNotEmpty()) Text(stringResource(R.string.library_tag_includes_children),
                                style = MaterialTheme.typography.bodySmall, color = Tone.accent)
                            CustomFieldFilter(state)
                        }
                            if (state.filterError.isNotBlank()) Text(state.filterError,
                                Modifier.padding(horizontal = 24.dp), color = Tone.danger)
                            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ state.draftLibraryFilters = NativeLibraryFilters(); state.filterError = "" }) {
                                Text(stringResource(R.string.clear_filters))
                            }
                            Button({
                                val draft = state.draftLibraryFilters.normalized()
                                val custom = nativeCheckCustomFilter(draft,
                                    state.libraryChoices.customFields.firstOrNull { it.id == draft.customFieldId })
                                val selected = custom.filters
                                if (custom.problem != null) state.filterError = customMessages.getValue(custom.problem)
                                else if (selected == null || !selected.valid()) state.filterError = invalidFilters
                                else {
                                    state.libraryFilters = selected
                                    state.filterError = ""
                                    showList("documents")
                                }
                            }, Modifier.weight(1f)) { Text(stringResource(R.string.apply_filters)) }
                            }
                        }
                    }
                    "filing" -> FilingScreen(state, filing, onBack = {
                        state.filing.editing = null
                        state.filing.confirmDelete = null
                        state.screen = "list"
                    })
                    "security" -> SecurityScreen(state, account)
                    "people" -> PeopleScreen(state, account)
                    "work" -> WorkScreen(state, account)
                    "automation" -> AutomationScreen(state, automation)
                    "paper" -> PaperScreen(state, paper)
                    "settings" -> AppearanceScreen(state.theme, state.language, settings)
                    "overview" -> {
                        BackHandler { state.screen = "list" }
                        OverviewScreen(state, onAutomatic = overviewActions.automatic, onBack = { state.screen = "list" }, onRefresh = overviewActions.reload,
                            onOpenList = overviewActions.openList, onSearch = overviewActions.search,
                            onOpenCollection = overviewActions.apply, onOpenDocument = overviewActions.openDocument,
                            onManageSaved = overviewActions.openSaved, onCreateCollection = overviewActions.createCollection,
                            onPinCollection = { overviewActions.pin(it, true) })
                    }
                    "savedViews" -> {
                        BackHandler { state.confirmDeleteView = null; state.libraryWork.edit = null; state.screen = "list" }
                        SavedViewsScreen(state, onBack = { state.screen = "list" }, onRetry = overviewActions.reloadSaved,
                            onApply = overviewActions.apply, onSave = overviewActions.save, onPin = overviewActions.pin,
                            onDelete = overviewActions.delete, work = libraryActions)
                    }
                    "detail" -> {
                        BackHandler(onBack = backFromDocument)
                        key(state.detailTab) {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton(backFromDocument) { Text(stringResource(R.string.back)) }
                            state.document?.let { document ->
                                Text(document.title, style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.SemiBold)
                                Text(stringResource(R.string.document_status, document.status))
                                DocumentTabs(document, state.detailTab) { tab ->
                                    state.detailTab = tab
                                    extras.onTab(tab)
                                    sharing.onTab(tab)
                                    pages.onTab(tab)
                                }
                                if (state.detailTab == "preview") {
                                if (state.previewBusy) CircularProgressIndicator()
                                if (state.previewError.isNotBlank()) Text(state.previewError, color = Tone.danger)
                                state.previewBitmap?.let { bitmap ->
                                    Image(bitmap.asImageBitmap(),
                                        contentDescription = stringResource(R.string.document_page, state.previewPage + 1),
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
                                        contentScale = ContentScale.Fit)
                                }
                                if (state.previewPages > 1) Row(Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({ loadPreviewPage(state.previewPage - 1) },
                                        enabled = state.previewPage > 0 && !state.previewBusy) {
                                        Text(stringResource(R.string.previous_page))
                                    }
                                    Text(stringResource(R.string.page_count, state.previewPage + 1, state.previewPages))
                                    TextButton({ loadPreviewPage(state.previewPage + 1) },
                                        enabled = state.previewPage + 1 < state.previewPages && !state.previewBusy) {
                                        Text(stringResource(R.string.next_page))
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(saveOriginal, enabled = !state.busy) {
                                        Text(stringResource(R.string.save_original))
                                    }
                                    if (document.archiveAvailable) OutlinedButton(saveArchive, enabled = !state.busy) {
                                        Text(stringResource(R.string.save_archive))
                                    }
                                }
                                EmailDocumentSection(document, state.extras, emailDocument)
                                }
                                if (state.detailTab == "details") {
                                if (document.paymentNotices.isNotEmpty())
                                    PaymentNoticesSection(document, state.extras, qrReader)
                                if (document.access == "view") {
                                    Text(document.title, style = MaterialTheme.typography.titleLarge)
                                    if (document.date.isNotBlank()) Text(stringResource(R.string.document_date, document.date))
                                    if (document.actionNote.isNotBlank()) Text(document.actionNote)
                                } else {
                                    OutlinedTextField(state.draftTitle, { state.draftTitle = it }, Modifier.fillMaxWidth(),
                                        label = { Text(stringResource(R.string.title)) }, singleLine = true)
                                    OutlinedTextField(state.draftDate, { state.draftDate = it }, Modifier.fillMaxWidth(),
                                        label = { Text(stringResource(R.string.document_date_label)) },
                                        supportingText = { Text(stringResource(R.string.iso_date_hint)) }, singleLine = true)
                                    if (document.access == "owner") {
                                        Text(stringResource(R.string.filing), style = MaterialTheme.typography.titleMedium)
                                        if (state.filingLoading) Text(stringResource(R.string.loading))
                                        if (state.filingError.isNotBlank()) {
                                            Text(state.filingError, color = Tone.danger)
                                            TextButton({ loadFilingOptions(document.id) }) {
                                                Text(stringResource(R.string.retry))
                                            }
                                        }
                                        if (state.filingReady) {
                                            val sender = state.correspondents.firstOrNull { it.id == state.draftCorrespondentId }
                                                ?: document.correspondent?.takeIf { it.id == state.draftCorrespondentId }
                                            val type = state.documentTypes.firstOrNull { it.id == state.draftDocumentTypeId }
                                                ?: document.documentType?.takeIf { it.id == state.draftDocumentTypeId }
                                            OutlinedButton({ state.filingPicker = "correspondent"; state.filingSearch = "" },
                                                Modifier.fillMaxWidth()) {
                                                Text(stringResource(R.string.sender_value, sender?.name ?: stringResource(R.string.none)))
                                            }
                                            OutlinedButton({ state.filingPicker = "type"; state.filingSearch = "" },
                                                Modifier.fillMaxWidth()) {
                                                Text(stringResource(R.string.type_value, type?.name ?: stringResource(R.string.none)))
                                            }
                                            OutlinedButton({ state.filingPicker = "tags"; state.filingSearch = "" },
                                                Modifier.fillMaxWidth()) {
                                                Text(stringResource(R.string.tags_value, state.draftTagIds.size))
                                            }
                                        }
                                    }
                                    Text(stringResource(R.string.follow_up), style = MaterialTheme.typography.titleMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf("none" to R.string.no_follow_up, "open" to R.string.open_action,
                                            "done" to R.string.completed).forEach { (value, label) ->
                                            FilterChip(selected = state.draftActionStatus == value,
                                                onClick = { state.draftActionStatus = value },
                                                label = { Text(stringResource(label)) })
                                        }
                                    }
                                    OutlinedTextField(state.draftDueDate, { state.draftDueDate = it }, Modifier.fillMaxWidth(),
                                        label = { Text(stringResource(R.string.due_date)) },
                                        supportingText = { Text(stringResource(R.string.iso_date_hint)) }, singleLine = true)
                                    OutlinedTextField(state.draftActionNote, { state.draftActionNote = it }, Modifier.fillMaxWidth(),
                                        label = { Text(stringResource(R.string.action_note)) }, minLines = 2)
                                    if (document.access == "owner")
                                        OutlinedTextField(state.draftAsn, { value -> state.draftAsn = value.filter(Char::isDigit).take(9) },
                                            Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.asn_label)) },
                                            supportingText = { Text(stringResource(R.string.asn_hint)) }, singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                    Button(saveDocument, Modifier.fillMaxWidth(), enabled = !state.busy) {
                                        Text(stringResource(R.string.save))
                                    }
                                }
                                if (document.access == "owner") {
                                    if (document.status == "failed") OutlinedButton(retryProcessing,
                                        enabled = !state.busy) { Text(stringResource(R.string.retry_processing)) }
                                    if (document.status != "pending" && document.status != "processing")
                                        TextButton({ state.confirmTrash = true }, enabled = !state.busy) {
                                            Text(stringResource(R.string.move_to_trash))
                                        }
                                }
                                }
                                if (state.detailTab == "notes") {
                                if (document.access != "view") {
                                    OutlinedTextField(state.noteDraft, { if (it.length <= 2000) state.noteDraft = it },
                                        Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.new_note)) },
                                        minLines = 2)
                                    Button(addNote, enabled = !state.noteSaving && !state.notesBusy && state.noteDraft.trim().length in 1..2000) {
                                        Text(stringResource(R.string.add_note))
                                    }
                                }
                                if (state.notesError.isNotBlank()) {
                                    Text(state.notesError, color = Tone.danger)
                                    TextButton({ loadNotes(0) }, enabled = !state.notesBusy) { Text(stringResource(R.string.retry)) }
                                }
                                if (state.notesBusy) CircularProgressIndicator()
                                if (!state.notesBusy && state.notes.isEmpty() && state.notesError.isBlank())
                                    Text(stringResource(R.string.no_notes))
                                state.notes.forEach { note ->
                                    Card(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(note.body)
                                            Text("${note.author} · ${note.createdAt.take(16).replace('T', ' ')}",
                                                style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                                            NoteDeleteButton(note, state.extras, extras)
                                        }
                                    }
                                }
                                state.notesNextOffset?.let { offset ->
                                    TextButton({ loadNotes(offset) }, enabled = !state.notesBusy) {
                                        Text(stringResource(R.string.show_older_notes))
                                    }
                                }
                                NoteDeleteDialog(state.extras, extras)
                                }
                                if (state.detailTab == "fields" && document.access == "owner")
                                    CustomFieldsSection(state.extras, extras)
                                if (state.detailTab == "history") HistorySection(state.extras, extras)
                                if (state.detailTab == "paper" && document.access == "owner")
                                    PaperSection(document, state.availableTags, state.extras, extras, copyActions)
                                if (state.detailTab == "sharing") SharingSection(document, state.extras, sharing)
                                if (state.detailTab == "pages") PagesSection(document, state.extras, pages)
                                if (state.detailTab == "related") RelatedSection(document, state.extras, pages)
                            }
                        }
                        }
                    }
                    else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.loading))
                    }
                }
            }
        }
    }
}

@Composable
private fun FilingPickerDialog(state: NativeState, createFilingItem: (String, String, Set<String>) -> Unit) {
    val kind = state.filingPicker
    var selectedTags by remember { mutableStateOf(state.draftTagIds) }
    val choices = when (kind) {
        "correspondent" -> state.correspondents
        "type" -> state.documentTypes
        else -> state.availableTags
    }
    val title = when (kind) {
        "correspondent" -> stringResource(R.string.choose_sender)
        "type" -> stringResource(R.string.choose_type)
        else -> stringResource(R.string.choose_tags)
    }
    val filtered = choices.filter { it.name.contains(state.filingSearch.trim(), ignoreCase = true) }
    val newName = newFilingName(state.filingSearch, choices)
    fun close() { state.filingPicker = ""; state.filingSearch = ""; state.filingCreateError = "" }
    fun toggleTag(id: String) {
        selectedTags = if (id in selectedTags) selectedTags - id else selectedTags + id
    }
    AlertDialog(onDismissRequest = { if (!state.filingCreating) close() },
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(state.filingSearch, { state.filingSearch = it; state.filingCreateError = "" }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.search)) }, singleLine = true)
                if (newName != null) TextButton({ createFilingItem(kind, newName, selectedTags) },
                    enabled = !state.filingCreating) {
                    Text(stringResource(R.string.create_filing_named, newName))
                }
                if (state.filingCreating) CircularProgressIndicator()
                if (state.filingCreateError.isNotBlank()) Text(state.filingCreateError, color = Tone.danger)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    if (kind != "tags") item(key = "none") {
                        TextButton({
                            if (kind == "correspondent") state.draftCorrespondentId = ""
                            else state.draftDocumentTypeId = ""
                            close()
                        }, Modifier.fillMaxWidth(), enabled = !state.filingCreating) { Text(stringResource(R.string.none)) }
                    }
                    items(filtered, key = { it.id }) { item ->
                        if (kind == "tags") Row(Modifier.fillMaxWidth().clickable(enabled = !state.filingCreating) { toggleTag(item.id) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = item.id in selectedTags, onCheckedChange = { toggleTag(item.id) },
                                enabled = !state.filingCreating)
                            Text(item.name, Modifier.padding(8.dp))
                        } else TextButton({
                            if (kind == "correspondent") state.draftCorrespondentId = item.id
                            else state.draftDocumentTypeId = item.id
                            close()
                        }, Modifier.fillMaxWidth(), enabled = !state.filingCreating) { Text(item.name) }
                    }
                }
            }
        },
        confirmButton = { TextButton({ if (kind == "tags") state.draftTagIds = selectedTags; close() },
            enabled = !state.filingCreating) {
            Text(stringResource(R.string.done))
        } },
        dismissButton = { TextButton(::close, enabled = !state.filingCreating) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun LibraryChoiceDialog(state: NativeState) {
    val kind = state.libraryPicker
    val choices = when (kind) {
        "correspondent" -> state.libraryChoices.correspondents
        "type" -> state.libraryChoices.documentTypes
        "field" -> state.libraryChoices.customFields.map { NativeFilingItem(it.id, it.name) }
        else -> state.libraryChoices.tags
    }
    val selectedId = when (kind) {
        "correspondent" -> state.draftLibraryFilters.correspondentId
        "type" -> state.draftLibraryFilters.documentTypeId
        "field" -> state.draftLibraryFilters.customFieldId
        else -> state.draftLibraryFilters.tagId
    }
    val title = stringResource(when (kind) {
        "correspondent" -> R.string.library_filter_sender_title
        "type" -> R.string.library_filter_type_title
        "field" -> R.string.library_filter_field_title
        else -> R.string.library_filter_tag_title
    })
    val filtered = choices.filter { it.name.contains(state.libraryPickerSearch.trim(), ignoreCase = true) }
    fun choose(id: String) {
        state.draftLibraryFilters = when (kind) {
            "correspondent" -> state.draftLibraryFilters.copy(correspondentId = id)
            "type" -> state.draftLibraryFilters.copy(documentTypeId = id)
            "field" -> if (id == state.draftLibraryFilters.customFieldId) state.draftLibraryFilters
                else state.draftLibraryFilters.withCustomField(id)
            else -> state.draftLibraryFilters.copy(tagId = id)
        }
        state.filterError = ""
        state.libraryPicker = ""
        state.libraryPickerSearch = ""
    }
    AlertDialog(onDismissRequest = { state.libraryPicker = ""; state.libraryPickerSearch = "" },
        title = { Text(title) },
        text = {
            Column {
                if (choices.size > 6) OutlinedTextField(state.libraryPickerSearch, { state.libraryPickerSearch = it },
                    Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search)) }, singleLine = true)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    item(key = "any") { LibraryChoiceRow(stringResource(R.string.library_copy_any), selectedId.isEmpty()) { choose("") } }
                    items(filtered, key = { it.id }) { item -> LibraryChoiceRow(item.name, item.id == selectedId) { choose(item.id) } }
                    if (choices.isEmpty()) item(key = "empty") {
                        Text(stringResource(R.string.library_choices_empty), Modifier.padding(12.dp), color = Tone.muted)
                    }
                }
            }
        },
        confirmButton = { TextButton({ state.libraryPicker = ""; state.libraryPickerSearch = "" }) {
            Text(stringResource(R.string.cancel))
        } })
}

@Composable
private fun LibraryChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun EntryForm(title: String, hint: String, content: @Composable () -> Unit) {
    // Scrolls so Connect and Sign in stay reachable with large text (they fell below the screen at 2× font size).
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(hint, color = Tone.muted)
        Spacer(Modifier.height(16.dp))
        content()
    }
}

/** Overview and saved-view entry points, grouped so the root composable keeps a readable signature. */
internal class NativeOverviewActions(
    val open: () -> Unit,
    val reload: () -> Unit,
    val openList: (String) -> Unit,
    val search: (String) -> Unit,
    val apply: (NativeSavedView) -> Unit,
    val openDocument: (String) -> Unit,
    val openSaved: () -> Unit,
    val reloadSaved: () -> Unit,
    val save: () -> Unit,
    val pin: (NativeSavedView, Boolean) -> Unit,
    val delete: (NativeSavedView) -> Unit,
    val createCollection: () -> Unit,
    val automatic: (String, Int) -> Unit,
)

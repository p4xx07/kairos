package io.ripiano.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import org.json.JSONObject

/** Security screen state: password, two-step sign-in, and personal API tokens. Replaced on account change. */
internal class NativeSecurityState {
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var loadError by mutableStateOf("")
    var status by mutableStateOf(NativeSecurityStatus(false, 0))

    var passwordBusy by mutableStateOf(false)
    var currentPassword by mutableStateOf("")
    var newPassword by mutableStateOf("")
    var repeatPassword by mutableStateOf("")
    var passwordProblem by mutableStateOf<NativeAccountProblem?>(null)
    var passwordError by mutableStateOf("")
    var passwordNotice by mutableStateOf("")

    var twoFactorBusy by mutableStateOf(false)
    var twoFactorPassword by mutableStateOf("")
    var twoFactorCode by mutableStateOf("")
    var twoFactorProblem by mutableStateOf<NativeAccountProblem?>(null)
    var twoFactorError by mutableStateOf("")
    var twoFactorNotice by mutableStateOf("")
    var setup by mutableStateOf<NativeTwoFactorSetup?>(null)
    var recoveryCodes by mutableStateOf<List<String>>(emptyList())
    var confirmTurnOff by mutableStateOf(false)

    var tokens by mutableStateOf<List<NativeApiTokenInfo>>(emptyList())
    var tokenBusy by mutableStateOf(false)
    var tokenName by mutableStateOf("")
    var tokenDays by mutableIntStateOf(NATIVE_TOKEN_DEFAULT_DAYS)
    var tokenPassword by mutableStateOf("")
    var tokenProblem by mutableStateOf<NativeAccountProblem?>(null)
    var tokenError by mutableStateOf("")
    var createdToken by mutableStateOf("")
    var copied by mutableStateOf(false)
    var confirmRevoke by mutableStateOf<NativeApiTokenInfo?>(null)

    var devices by mutableStateOf<List<NativeDeviceInfo>>(emptyList())
    var deviceBusy by mutableStateOf(false)
    var deviceError by mutableStateOf("")
    var confirmDeviceRevoke by mutableStateOf<NativeDeviceInfo?>(null)

    /** Forget every secret typed or shown, e.g. when leaving the screen. */
    fun forgetSecrets() {
        currentPassword = ""; newPassword = ""; repeatPassword = ""
        twoFactorPassword = ""; twoFactorCode = ""; setup = null; recoveryCodes = emptyList()
        tokenPassword = ""; createdToken = ""; copied = false
        confirmTurnOff = false; confirmRevoke = null; confirmDeviceRevoke = null
        passwordNotice = ""; twoFactorNotice = ""
    }
}

/** People and groups screen state (admins only). */
internal class NativePeopleState {
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var data by mutableStateOf(NativePeople(emptyList(), emptyList(), false))
    var adminPassword by mutableStateOf("")
    var problem by mutableStateOf<NativeAccountProblem?>(null)

    var newUsername by mutableStateOf("")
    var newName by mutableStateOf("")
    var newPassword by mutableStateOf("")
    var newGroups by mutableStateOf<Set<Int>>(emptySet())
    var newGroupName by mutableStateOf("")

    var resetFor by mutableStateOf<NativePerson?>(null)
    var resetPassword by mutableStateOf("")
    var confirmActive by mutableStateOf<NativePerson?>(null)
    var renaming by mutableStateOf<NativeGroup?>(null)
    var renameText by mutableStateOf("")
    var confirmDeleteGroup by mutableStateOf<NativeGroup?>(null)
    var membersOf by mutableStateOf<NativePerson?>(null)

    fun forgetSecrets() {
        adminPassword = ""; newPassword = ""; resetPassword = ""; resetFor = null; confirmActive = null
    }
}

/** Backups and background jobs screen state. */
internal class NativeWorkState {
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var jobs by mutableStateOf<NativeJobs?>(null)
    var jobsError by mutableStateOf("")
    var backups by mutableStateOf<NativeBackups?>(null)
    var backupsError by mutableStateOf("")
    var browse by mutableStateOf<List<NativeBrowseRun>?>(null)
    var browseError by mutableStateOf("")
}

/**
 * Requests for Security, People and groups, and Backups and jobs. Each response checks that its state object is
 * still current; signing out or switching account replaces them, so a late answer never lands in another account.
 */
internal class NativeAccountManager(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    /** Forgets this phone's sign-in and returns to the server screen (after it was removed from the server). */
    private val signOutHere: () -> Unit = {},
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) = nativeAccountError(error, state.usingToken, text(fallback),
        text(R.string.account_sign_in_directly), text(R.string.account_forbidden))

    val access: NativeAccountAccess get() = nativeAccountAccess(state.usingToken, state.sessionOwner)

    private fun show(screen: String) {
        state.error = ""
        state.notice = ""
        state.menuOpen = false
        state.screen = screen
    }

    fun close() {
        state.security.forgetSecrets()
        state.people.forgetSecrets()
        state.screen = "list"
    }

    // ---- Security ----

    fun openSecurity() {
        show("security")
        val security = state.security
        if (access.security && !security.loaded && !security.loading) loadSecurity()
    }

    fun loadSecurity() {
        val security = state.security
        if (!access.security) return
        security.loading = true
        security.loadError = ""
        api.async({
            val status = NativeSecurityStatus.fromJson(api.request("/api/account/security"))
            Triple(status, NativeApiTokenInfo.list(api.request("/api/account/tokens")), NativeDeviceInfo.list(api.request("/api/account/devices")))
        }) { result ->
            if (state.security !== security) return@async
            security.loading = false
            result.onSuccess { (status, tokens, devices) ->
                security.status = status
                security.tokens = tokens
                security.devices = devices
                security.loaded = true
            }.onFailure { security.loadError = failure(it, R.string.security_load_failed) }
        }
    }

    fun changePassword() {
        val security = state.security
        if (security.passwordBusy) return
        security.passwordError = ""
        security.passwordNotice = ""
        val request = nativePasswordChangeRequest(security.currentPassword, security.newPassword, security.repeatPassword)
        security.passwordProblem = request.problem
        val body = request.body ?: return
        security.passwordBusy = true
        api.async({ api.request("/api/account/password", "POST", body) }) { result ->
            if (state.security !== security) return@async
            security.passwordBusy = false
            result.onSuccess {
                security.currentPassword = ""; security.newPassword = ""; security.repeatPassword = ""
                security.passwordNotice = text(R.string.password_changed)
                // A new password revokes every API token; reload the list so it shows that.
                loadTokens()
            }.onFailure { security.passwordError = failure(it, R.string.password_change_failed) }
        }
    }

    /** Runs one two-step sign-in request and applies the status it returns. */
    private fun twoFactor(path: String, body: JSONObject, done: (JSONObject) -> Unit) {
        val security = state.security
        if (security.twoFactorBusy) return
        security.twoFactorBusy = true
        security.twoFactorError = ""
        security.twoFactorNotice = ""
        api.async({ api.request(path, "POST", body) }) { result ->
            if (state.security !== security) return@async
            security.twoFactorBusy = false
            result.onSuccess(done).onFailure { security.twoFactorError = failure(it, R.string.two_factor_failed) }
        }
    }

    fun beginTwoFactor() {
        val security = state.security
        val request = nativeTwoFactorSetupRequest(security.twoFactorPassword)
        security.twoFactorProblem = request.problem
        val body = request.body ?: return
        twoFactor("/api/account/security/setup", body) { json ->
            val setup = NativeTwoFactorSetup.fromJson(json)
            if (setup == null) {
                security.twoFactorError = text(R.string.two_factor_failed)
                return@twoFactor
            }
            security.setup = setup
            security.twoFactorPassword = ""
            security.twoFactorCode = ""
            security.recoveryCodes = emptyList()
        }
    }

    fun cancelTwoFactorSetup() {
        val security = state.security
        if (security.twoFactorBusy) return
        security.setup = null
        security.twoFactorCode = ""
        security.twoFactorProblem = null
        security.twoFactorError = ""
    }

    fun confirmTwoFactor() {
        val security = state.security
        val request = nativeTwoFactorEnableRequest(security.twoFactorCode)
        security.twoFactorProblem = request.problem
        val body = request.body ?: return
        twoFactor("/api/account/security/enable", body) { json ->
            security.status = NativeSecurityStatus.fromJson(json)
            security.recoveryCodes = nativeRecoveryCodes(json)
            security.setup = null
            security.twoFactorCode = ""
            security.twoFactorNotice = text(R.string.two_factor_enabled)
        }
    }

    fun regenerateRecoveryCodes() = confirmed("/api/account/security/recovery-codes", R.string.recovery_codes_created)

    fun turnOffTwoFactor() {
        state.security.confirmTurnOff = false
        confirmed("/api/account/security/disable", R.string.two_factor_disabled)
    }

    private fun confirmed(path: String, notice: Int) {
        val security = state.security
        val request = nativeTwoFactorConfirmRequest(security.twoFactorPassword, security.twoFactorCode)
        security.twoFactorProblem = request.problem
        val body = request.body ?: return
        twoFactor(path, body) { json ->
            security.status = NativeSecurityStatus.fromJson(json)
            security.recoveryCodes = nativeRecoveryCodes(json)
            security.twoFactorPassword = ""
            security.twoFactorCode = ""
            security.twoFactorNotice = text(notice)
        }
    }

    /** Opens the otpauth:// link in an installed authenticator app, if there is one. */
    fun openAuthenticator() {
        val security = state.security
        val uri = security.setup?.uri?.takeIf(::nativeOtpauthUriValid) ?: return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()))
        } catch (_: ActivityNotFoundException) {
            security.twoFactorError = text(R.string.two_factor_no_app)
        } catch (_: SecurityException) {
            security.twoFactorError = text(R.string.two_factor_no_app)
        }
    }

    private fun loadTokens() {
        val security = state.security
        api.async({ NativeApiTokenInfo.list(api.request("/api/account/tokens")) }) { result ->
            if (state.security !== security) return@async
            result.onSuccess { security.tokens = it }
        }
    }

    fun createToken() {
        val security = state.security
        if (security.tokenBusy) return
        security.tokenError = ""
        val request = nativeTokenCreateRequest(security.tokenName, security.tokenDays, security.tokenPassword)
        security.tokenProblem = request.problem
        val body = request.body ?: return
        security.tokenBusy = true
        security.copied = false
        api.async({ api.request("/api/account/tokens", "POST", body) }) { result ->
            if (state.security !== security) return@async
            security.tokenBusy = false
            result.onSuccess { json ->
                security.createdToken = nativeCreatedToken(json).orEmpty()
                if (security.createdToken.isEmpty()) security.tokenError = text(R.string.token_create_failed)
                security.tokenName = ""
                security.tokenPassword = ""
                loadTokens()
            }.onFailure { security.tokenError = failure(it, R.string.token_create_failed) }
        }
    }

    fun copyToken() {
        val security = state.security
        val token = security.createdToken.ifEmpty { return }
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) {
            security.tokenError = text(R.string.token_copy_unavailable)
            return
        }
        val clip = ClipData.newPlainText(text(R.string.token_new), token)
        // Android 13+ hides sensitive clipboard content from the copy preview.
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        clipboard.setPrimaryClip(clip)
        security.copied = true
    }

    fun revokeToken() {
        val security = state.security
        val token = security.confirmRevoke ?: return
        security.confirmRevoke = null
        if (security.tokenBusy) return
        security.tokenBusy = true
        security.tokenError = ""
        api.async({ api.request(nativeTokenPath(token.id), "DELETE") }) { result ->
            if (state.security !== security) return@async
            security.tokenBusy = false
            result.onSuccess {
                if (security.createdToken.startsWith(token.prefix)) security.createdToken = ""
                security.tokens = security.tokens.filterNot { it.id == token.id }
                loadTokens()
            }.onFailure { security.tokenError = failure(it, R.string.token_revoke_failed) }
        }
    }

    /** Signs a phone out on the server. Signing out this phone also signs out here. */
    fun revokeDevice() {
        val security = state.security
        val device = security.confirmDeviceRevoke ?: return
        security.confirmDeviceRevoke = null
        if (security.deviceBusy) return
        security.deviceBusy = true
        security.deviceError = ""
        api.async({ api.request(nativeDevicePath(device.id), "DELETE") }) { result ->
            if (state.security !== security) return@async
            security.deviceBusy = false
            result.onSuccess {
                if (device.current) signOutHere() else security.devices = security.devices.filterNot { it.id == device.id }
            }.onFailure { security.deviceError = failure(it, R.string.device_revoke_failed) }
        }
    }

    // ---- People and groups ----

    fun openPeople() {
        if (!access.people) return
        show("people")
        val people = state.people
        if (!people.loaded && !people.loading) loadPeople()
    }

    fun loadPeople() {
        val people = state.people
        if (!access.people) return
        people.loading = true
        people.error = ""
        api.async({ NativePeople.fromJson(api.request("/api/people")) }) { result ->
            if (state.people !== people) return@async
            people.loading = false
            result.onSuccess { data ->
                people.data = data
                people.loaded = true
                if (!data.admin) people.error = text(R.string.account_forbidden)
            }.onFailure { people.error = failure(it, R.string.people_load_failed) }
        }
    }

    private fun peopleChange(path: String, method: String, body: JSONObject?, notice: String, done: () -> Unit = {}) {
        val people = state.people
        if (people.busy) return
        people.busy = true
        people.error = ""
        people.notice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (state.people !== people) return@async
            people.busy = false
            result.onSuccess {
                done()
                people.notice = notice
                loadPeople()
            }.onFailure { people.error = failure(it, R.string.people_save_failed) }
        }
    }

    private fun checked(request: NativeAccountRequest): JSONObject? {
        state.people.problem = request.problem
        return request.body
    }

    fun addPerson() {
        val people = state.people
        val body = checked(nativeAddPersonRequest(people.newUsername, people.newName, people.newPassword, people.newGroups,
            people.adminPassword, people.data.people)) ?: return
        val username = body.optString("username")
        peopleChange("/api/people", "POST", body, text(R.string.person_added, username)) {
            people.newUsername = ""; people.newName = ""; people.newPassword = ""; people.newGroups = emptySet()
        }
    }

    fun resetPassword() {
        val people = state.people
        val person = people.resetFor ?: return
        val body = checked(nativeResetPasswordRequest(people.resetPassword, people.adminPassword)) ?: return
        peopleChange(nativePersonPath(person.id), "PATCH", body, text(R.string.person_password_set, person.username)) {
            people.resetFor = null
            people.resetPassword = ""
        }
    }

    fun setActive() {
        val people = state.people
        val person = people.confirmActive ?: return
        val body = checked(nativeSetActiveRequest(!person.isActive, people.adminPassword)) ?: run {
            people.confirmActive = null
            return
        }
        people.confirmActive = null
        val notice = if (person.isActive) text(R.string.person_turned_off, person.username) else text(R.string.person_turned_on, person.username)
        peopleChange(nativePersonPath(person.id), "PATCH", body, notice)
    }

    fun setMembership(person: NativePerson, group: NativeGroup, member: Boolean) {
        val notice = if (member) text(R.string.person_joined, person.username, group.name)
            else text(R.string.person_left, person.username, group.name)
        peopleChange(nativePersonPath(person.id), "PATCH", nativeMembershipBody(person, group.id, member), notice) {
            // Keep the open membership dialog in step until the reload arrives.
            val updated = person.copy(groups = if (member) person.groups + group.id else person.groups - group.id)
            if (state.people.membersOf?.id == person.id) state.people.membersOf = updated
        }
    }

    fun addGroup() {
        val people = state.people
        val body = checked(nativeGroupRequest(people.newGroupName, people.data.groups)) ?: return
        peopleChange("/api/groups", "POST", body, text(R.string.group_created, body.optString("name"))) { people.newGroupName = "" }
    }

    fun renameGroup() {
        val people = state.people
        val group = people.renaming ?: return
        val request = nativeGroupRequest(people.renameText, people.data.groups, group)
        if (request.problem == NativeAccountProblem.UNCHANGED) { people.renaming = null; return }
        val body = checked(request) ?: return
        peopleChange(nativeGroupPath(group.id), "PATCH", body, text(R.string.group_renamed, body.optString("name"))) { people.renaming = null }
    }

    fun deleteGroup() {
        val people = state.people
        val group = people.confirmDeleteGroup ?: return
        people.confirmDeleteGroup = null
        peopleChange(nativeGroupPath(group.id), "DELETE", null, text(R.string.group_deleted, group.name))
    }

    // ---- Backups and jobs ----

    fun openWork() {
        show("work")
        val work = state.work
        if (!work.loading) loadWork()
    }

    fun loadWork() {
        val work = state.work
        val backups = access.backups
        work.loading = true
        work.error = ""
        api.async({
            val jobs = runCatching { NativeJobs.fromJson(api.request("/api/jobs")) }
            val runs = if (backups) runCatching { NativeBackups.fromJson(api.request("/api/backups")) } else null
            val browse = if (backups) runCatching { NativeBrowseRun.list(api.request("/api/browse-exports")) } else null
            Triple(jobs, runs, browse)
        }) { result ->
            if (state.work !== work) return@async
            work.loading = false
            work.loaded = true
            result.onSuccess { (jobs, runs, browse) ->
                browse?.onSuccess { work.browse = it; work.browseError = "" }
                    ?.onFailure { work.browseError = failure(it, R.string.browse_load_failed) }
                jobs.onSuccess { work.jobs = it; work.jobsError = "" }.onFailure { work.jobsError = failure(it, R.string.jobs_load_failed) }
                runs?.onSuccess { work.backups = it; work.backupsError = "" }
                    ?.onFailure { work.backupsError = failure(it, R.string.backups_load_failed) }
            }.onFailure { work.error = failure(it, R.string.jobs_load_failed) }
        }
    }

    private fun workAction(path: String, notice: String, fallback: Int) {
        val work = state.work
        if (work.busy) return
        work.busy = true
        work.error = ""
        work.notice = ""
        api.async({ api.request(path, "POST") }) { result ->
            if (state.work !== work) return@async
            work.busy = false
            result.onSuccess { work.notice = notice }.onFailure { work.error = failure(it, fallback) }
            loadWork()
        }
    }

    fun backUpNow() {
        if (!access.backups) return
        workAction("/api/backups", text(R.string.backup_started), R.string.backup_start_failed)
    }

    fun backupAction(run: NativeBackupRun, action: String) {
        if (!access.backups) return
        val notice = if (action == "retry") text(R.string.backup_retried) else text(R.string.backup_cancelled)
        workAction(nativeBackupActionPath(run.id, action), notice, R.string.job_action_failed)
    }

    fun buildBrowseCopy() {
        if (!access.backups || nativeBrowseActive(state.work.browse.orEmpty())) return
        workAction("/api/browse-exports", text(R.string.browse_started), R.string.browse_start_failed)
    }

    fun browseAction(run: NativeBrowseRun, action: String) {
        if (!access.backups) return
        if (action == "retry" && nativeBrowseActive(state.work.browse.orEmpty())) return
        val notice = if (action == "retry") text(R.string.browse_retried) else text(R.string.browse_cancelled)
        workAction(nativeBrowseActionPath(run.id, action), notice, R.string.job_action_failed)
    }

    fun retryDocument(id: String, title: String) =
        workAction(nativeDocumentJobPath(id, "retry"), text(R.string.job_queued_again, title), R.string.job_action_failed)

    fun cancelDocument(id: String, title: String) =
        workAction(nativeDocumentJobPath(id, "cancel-processing"), text(R.string.job_cancelled, title), R.string.job_action_failed)

    fun retryPurge(id: String) = workAction(nativePurgeRetryPath(id), text(R.string.job_purge_queued), R.string.job_action_failed)

    fun retryTraining() = workAction("/api/filing-model", text(R.string.job_learning_queued), R.string.job_action_failed)
}

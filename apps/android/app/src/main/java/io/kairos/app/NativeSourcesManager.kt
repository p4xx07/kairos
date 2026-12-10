package io.ripiano.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import org.json.JSONObject

/**
 * Sources, Agents, and Search and suggestions tabs of the Automation screen. Lives inside [NativeAutomationState],
 * so signing out or switching account replaces it and late answers are dropped.
 */
internal class NativeSourcesState {
    // Sources
    var sourcesLoading by mutableStateOf(false)
    var sourcesLoaded by mutableStateOf(false)
    var sourcesLoadError by mutableStateOf("")
    var sources by mutableStateOf(NativeSources(emptyList(), NativeSourceChoices.FILE_TYPES))
    var sourceBusy by mutableStateOf(false)
    var sourceError by mutableStateOf("")
    var sourceNotice by mutableStateOf("")
    var sourceDraft by mutableStateOf<NativeSourceDraft?>(null)
    var sourceProblem by mutableStateOf<NativeSourceProblem?>(null)
    var confirmDeleteSource by mutableStateOf<NativeSource?>(null)
    var preview by mutableStateOf<Pair<String, NativeSourcePreview>?>(null)
    var oauthOpened by mutableStateOf(false)
    var apps by mutableStateOf<NativeSourceApps?>(null)
    var appEdits by mutableStateOf<Map<String, Pair<String, String>>>(emptyMap())
    var appProblem by mutableStateOf<Pair<String, NativeSourceProblem>?>(null)
    var appNotice by mutableStateOf("")

    // Agents
    var agentsLoading by mutableStateOf(false)
    var agentsLoaded by mutableStateOf(false)
    var agentsLoadError by mutableStateOf("")
    var agents by mutableStateOf(NativeAgents(emptyList(), emptyMap()))
    var events by mutableStateOf<List<NativeAgentEvent>>(emptyList())
    var shownEvents by mutableIntStateOf(20)
    var agentBusy by mutableStateOf(false)
    var agentError by mutableStateOf("")
    var agentNotice by mutableStateOf("")
    var agentName by mutableStateOf("")
    var agentScopes by mutableStateOf(listOf("documents:search"))
    var agentTagId by mutableStateOf("")
    var agentDays by mutableStateOf(NativeAgentChoices.DEFAULT_DAYS.toString())
    var agentPassword by mutableStateOf("")
    var agentProblem by mutableStateOf<NativeSourceProblem?>(null)
    var newToken by mutableStateOf("")
    var copied by mutableStateOf(false)
    var confirmRevoke by mutableStateOf<NativeAgentGrant?>(null)
    var removing by mutableStateOf<NativeAgentGrant?>(null)
    var removePassword by mutableStateOf("")
    var removeProblem by mutableStateOf<NativeSourceProblem?>(null)
    var removeError by mutableStateOf("")
    var showInactive by mutableStateOf(false)

    // Search by meaning (admins) and learned suggestions (everyone)
    var semanticLoading by mutableStateOf(false)
    var semanticLoaded by mutableStateOf(false)
    var semanticError by mutableStateOf("")
    var semanticNotice by mutableStateOf("")
    var semantic by mutableStateOf<NativeSemanticStatus?>(null)
    var semanticDraft by mutableStateOf(NativeSemanticDraft())
    var semanticProblem by mutableStateOf<NativeSourceProblem?>(null)
    var semanticBusy by mutableStateOf(false)
    var learningLoading by mutableStateOf(false)
    var learningLoaded by mutableStateOf(false)
    var learning by mutableStateOf<NativeFilingModel?>(null)
    var learningBusy by mutableStateOf(false)
    var learningError by mutableStateOf("")
    var learningNotice by mutableStateOf("")
    var learningPolling = false

    /** Forget typed and shown secrets (source secrets, client secrets, passwords, the new token). */
    fun forgetSecrets() {
        sourceDraft = sourceDraft?.copy(secret = "")
        appEdits = appEdits.mapValues { (_, value) -> value.first to "" }
        agentPassword = ""
        removePassword = ""
        removing = null
        newToken = ""
        copied = false
    }
}

internal class NativeSourcesManager(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
) {
    private val main = Handler(Looper.getMainLooper())
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) = nativeAutomationError(error, state.usingToken, text(fallback),
        text(R.string.automation_sign_in_directly), text(R.string.account_forbidden))

    private val s: NativeSourcesState get() = state.automation.sources

    val words: NativeSourcesText get() = NativeSourcesText(context.resources)

    /** Where an MCP client connects with a new agent token. */
    val mcpUrl: String get() = nativeMcpUrl(api.origin)

    /** Admins (direct sign-in) can import from a server folder, set up sign-in apps, and change search by meaning. */
    val admin: Boolean get() = !state.usingToken && state.sessionOwner

    fun load(tab: String, force: Boolean = false) {
        val x = s
        when (tab) {
            "sources" -> if (!state.usingToken && (force || (!x.sourcesLoaded && !x.sourcesLoading))) loadSources()
            "agents" -> if (!state.usingToken && (force || (!x.agentsLoaded && !x.agentsLoading))) loadAgents()
            "ai" -> {
                if (admin && (force || (!x.semanticLoaded && !x.semanticLoading))) loadSemantic()
                if (force || (!x.learningLoaded && !x.learningLoading)) loadLearning()
            }
        }
    }

    // ---- Sources ----

    fun loadSources() {
        val x = s
        x.sourcesLoading = true
        x.sourcesLoadError = ""
        api.async({
            val sources = NativeSources.fromJson(api.request("/api/sources"))
            // Optional: only admins can change them, but everyone can see whether the cloud drives are set up.
            val apps = runCatching { NativeSourceApps.fromJson(api.request("/api/source-apps")) }.getOrNull()
            sources to apps
        }) { result ->
            if (s !== x) return@async
            x.sourcesLoading = false
            result.onSuccess { (sources, apps) ->
                x.sources = sources
                x.sourcesLoaded = true
                if (apps != null) {
                    x.apps = apps
                    x.appEdits = apps.providers.associate { it.provider to (x.appEdits[it.provider]?.first ?: it.clientId).let { id -> id to "" } }
                }
            }.onFailure { x.sourcesLoadError = failure(it, R.string.src_load_failed) }
        }
    }

    private fun sourceChange(path: String, method: String, body: JSONObject?, fallback: Int, done: (JSONObject) -> Unit) {
        val x = s
        if (x.sourceBusy) return
        x.sourceBusy = true
        x.sourceError = ""
        x.sourceNotice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (s !== x) return@async
            x.sourceBusy = false
            result.onSuccess(done).onFailure { x.sourceError = failure(it, fallback) }
        }
    }

    fun startSource() {
        val x = s
        x.sourceDraft = NativeSourceDraft.new(context.resources.configuration.locales[0].language)
        x.sourceProblem = null
        x.sourceError = ""
        x.sourceNotice = ""
        x.preview = null
    }

    fun editSource(source: NativeSource) {
        val x = s
        x.sourceDraft = NativeSourceDraft.from(source)
        x.sourceProblem = null
        x.sourceError = ""
        x.sourceNotice = ""
        x.preview = null
    }

    fun cancelSource() {
        val x = s
        if (x.sourceBusy) return
        x.sourceDraft = null
        x.sourceProblem = null
    }

    fun saveSource() {
        val x = s
        val draft = x.sourceDraft ?: return
        val request = nativeSourceRequest(draft, admin)
        x.sourceProblem = request.problem
        val body = request.body ?: return
        val path = if (draft.editing) nativeSourcePath(draft.id) else "/api/sources"
        sourceChange(path, if (draft.editing) "PATCH" else "POST", body, R.string.src_save_failed) { json ->
            x.sourceDraft = null
            x.sourceNotice = text(R.string.src_saved, NativeSource.fromJson(json)?.name ?: draft.name.trim())
            loadSources()
        }
    }

    fun toggleSource(source: NativeSource) {
        sourceChange(nativeSourcePath(source.id), "PATCH", JSONObject().put("enabled", !source.enabled), R.string.src_update_failed) {
            s.sourceNotice = text(if (source.enabled) R.string.automation_paused_notice else R.string.automation_resumed_notice, source.name)
            loadSources()
        }
    }

    fun deleteSource() {
        val x = s
        val source = x.confirmDeleteSource ?: return
        x.confirmDeleteSource = null
        if (source.builtin) return
        sourceChange(nativeSourcePath(source.id), "DELETE", null, R.string.src_remove_failed) {
            if (x.sourceDraft?.id == source.id) x.sourceDraft = null
            if (x.preview?.first == source.id) x.preview = null
            x.sourceNotice = text(R.string.src_removed, source.name)
            loadSources()
        }
    }

    fun previewSource(source: NativeSource) {
        val x = s
        x.preview = null
        sourceChange(nativeSourceActionPath(source.id, "preview"), "POST", null, R.string.src_preview_failed) { json ->
            val preview = NativeSourcePreview.fromJson(json)
            if (!preview.ok) x.sourceError = preview.error.ifBlank { text(R.string.src_preview_failed) }
            else x.preview = source.id to preview
        }
    }

    fun checkSource(source: NativeSource) {
        val x = s
        sourceChange(nativeSourceActionPath(source.id, "run"), "POST", null, R.string.src_check_failed) {
            x.sourceNotice = text(R.string.src_checking, source.name)
            loadSources()
            // As the PWA: look again a few seconds later, when the check has usually finished.
            main.postDelayed({ if (s === x && state.screen == "automation" && !x.sourcesLoading) loadSources() }, 4000)
        }
    }

    fun changeChat(source: NativeSource, chat: NativeSourceChat, allow: Boolean) {
        val x = s
        sourceChange(nativeSourceActionPath(source.id, "chats"), "POST", nativeSourceChatBody(chat, allow), R.string.src_chat_failed) {
            x.sourceNotice = text(if (allow) R.string.src_chat_allowed else R.string.src_chat_removed, chat.name)
            loadSources()
        }
    }

    /**
     * Cloud drive sign-in. The provider sends the browser back to the server's web callback, which needs a Ripiano
     * web session in that browser; it cannot return to the app, so the sign-in finishes in the web app.
     */
    fun connect(source: NativeSource) {
        val x = s
        sourceChange(nativeSourceActionPath(source.id, "connect"), "POST", null, R.string.src_connect_failed) { json ->
            val url = json.text("url")
            if (!nativeOAuthUrlSafe(url)) {
                x.sourceError = text(R.string.src_connect_failed)
                return@sourceChange
            }
            if (openBrowser(url)) x.oauthOpened = true else x.sourceError = text(R.string.mail_no_browser)
        }
    }

    fun openConsole(app: NativeSourceApp) {
        if (!nativeOAuthUrlSafe(app.console) || !openBrowser(app.console)) s.sourceError = text(R.string.mail_no_browser)
    }

    private fun openBrowser(url: String): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    fun saveApp(app: NativeSourceApp) {
        val x = s
        if (!admin) return
        val (clientId, secret) = x.appEdits[app.provider] ?: (app.clientId to "")
        val request = nativeSourceAppRequest(app, clientId, secret)
        x.appProblem = request.problem?.let { app.provider to it }
        x.appNotice = ""
        val body = request.body ?: return
        sourceChange("/api/source-apps", "PUT", body, R.string.src_app_save_failed) { json ->
            val apps = NativeSourceApps.fromJson(json)
            x.apps = apps
            x.appEdits = x.appEdits + (app.provider to ((apps.providers.firstOrNull { it.provider == app.provider }?.clientId ?: "") to ""))
            x.appNotice = text(if (clientId.isBlank()) R.string.src_app_removed else R.string.src_app_saved, app.label)
        }
    }

    // ---- Agents ----

    fun loadAgents() {
        val x = s
        x.agentsLoading = true
        x.agentsLoadError = ""
        api.async({
            val agents = NativeAgents.fromJson(api.request("/api/agents"))
            agents to NativeAgentEvent.list(api.request("/api/agents/events"))
        }) { result ->
            if (s !== x) return@async
            x.agentsLoading = false
            result.onSuccess { (agents, events) ->
                x.agents = agents
                x.events = events
                x.agentsLoaded = true
            }.onFailure { x.agentsLoadError = failure(it, R.string.agent_load_failed) }
        }
    }

    fun createAgent() {
        val x = s
        if (x.agentBusy) return
        x.agentError = ""
        x.agentNotice = ""
        val request = nativeAgentRequest(x.agentName, x.agentScopes, x.agentTagId, x.agentDays, x.agentPassword,
            nativeAgentScopeChoices(x.agents.scopes), x.agents.active().map { it.name })
        x.agentProblem = request.problem
        val body = request.body ?: return
        x.agentBusy = true
        x.newToken = ""
        api.async({ api.request("/api/agents", "POST", body) }) { result ->
            if (s !== x) return@async
            x.agentBusy = false
            x.agentPassword = ""
            result.onSuccess { json ->
                x.newToken = json.text("token")
                x.copied = false
                x.agentNotice = text(R.string.agent_created, json.text("name"))
                // The next agent starts from the safe defaults, not this one's permissions.
                x.agentName = ""
                x.agentScopes = listOf("documents:search")
                x.agentTagId = ""
                x.agentDays = NativeAgentChoices.DEFAULT_DAYS.toString()
                loadAgents()
            }.onFailure { x.agentError = failure(it, R.string.agent_create_failed) }
        }
    }

    fun copyToken() {
        val x = s
        val token = x.newToken.ifEmpty { return }
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) {
            x.agentError = text(R.string.token_copy_unavailable)
            return
        }
        val clip = ClipData.newPlainText(text(R.string.agent_new_token), token)
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        clipboard.setPrimaryClip(clip)
        x.copied = true
    }

    fun revokeAgent() {
        val x = s
        val grant = x.confirmRevoke ?: return
        x.confirmRevoke = null
        if (x.agentBusy) return
        x.agentBusy = true
        x.agentError = ""
        x.agentNotice = ""
        api.async({ api.request(nativeAgentPath(grant.id), "DELETE") }) { result ->
            if (s !== x) return@async
            x.agentBusy = false
            result.onSuccess {
                x.newToken = ""
                x.agentNotice = text(R.string.agent_revoked_notice, grant.name)
                loadAgents()
            }.onFailure { x.agentError = failure(it, R.string.agent_revoke_failed) }
        }
    }

    fun startRemove(grant: NativeAgentGrant) {
        val x = s
        x.removing = grant
        x.removePassword = ""
        x.removeProblem = null
        x.removeError = ""
    }

    fun cancelRemove() {
        val x = s
        if (x.agentBusy) return
        x.removing = null
        x.removePassword = ""
    }

    fun removeAgent() {
        val x = s
        val grant = x.removing ?: return
        if (x.agentBusy) return
        val request = nativeAgentForgetBody(x.removePassword)
        x.removeProblem = request.problem
        x.removeError = ""
        val body = request.body ?: return
        x.agentBusy = true
        api.async({ api.request(nativeAgentForgetPath(grant.id), "DELETE", body) }) { result ->
            if (s !== x) return@async
            x.agentBusy = false
            x.removePassword = ""
            result.onSuccess {
                x.removing = null
                x.agentNotice = text(R.string.agent_removed_notice, grant.name)
                loadAgents()
            }.onFailure { x.removeError = failure(it, R.string.agent_remove_failed) }
        }
    }

    // ---- Search by meaning ----

    fun loadSemantic() {
        val x = s
        if (!admin) return
        x.semanticLoading = true
        api.async({ NativeSemanticStatus.fromJson(api.request("/api/semantic-settings")) }) { result ->
            if (s !== x) return@async
            x.semanticLoading = false
            result.onSuccess { applySemantic(x, it); x.semanticLoaded = true }
                .onFailure { x.semanticError = failure(it, R.string.sem_load_failed) }
        }
    }

    private fun applySemantic(x: NativeSourcesState, status: NativeSemanticStatus) {
        x.semantic = status
        x.semanticDraft = NativeSemanticDraft.from(status)
    }

    fun saveSemantic() {
        val x = s
        if (x.semanticBusy || !admin) return
        val request = nativeSemanticRequest(x.semanticDraft)
        x.semanticProblem = request.problem
        x.semanticError = ""
        x.semanticNotice = ""
        val body = request.body ?: return
        val off = x.semanticDraft.mode == "off"
        x.semanticBusy = true
        api.async({ NativeSemanticStatus.fromJson(api.request("/api/semantic-settings", "PATCH", body)) }) { result ->
            if (s !== x) return@async
            x.semanticBusy = false
            result.onSuccess {
                applySemantic(x, it)
                x.semanticNotice = text(if (off) R.string.sem_saved_off else R.string.sem_saved_on)
            }.onFailure { x.semanticError = failure(it, R.string.sem_action_failed) }
        }
    }

    fun testSemantic() {
        val x = s
        if (x.semanticBusy || !admin) return
        x.semanticBusy = true
        x.semanticError = ""
        x.semanticNotice = ""
        api.async({ api.request("/api/semantic-settings/test", "POST") }) { result ->
            if (s !== x) return@async
            x.semanticBusy = false
            result.onSuccess {
                x.semanticNotice = text(R.string.sem_connection_works, it.text("model"))
                loadSemantic()
            }.onFailure { x.semanticError = failure(it, R.string.sem_action_failed) }
        }
    }

    // ---- Learned suggestions ----

    fun loadLearning() {
        val x = s
        x.learningLoading = true
        api.async({ NativeFilingModel.fromJson(api.request("/api/filing-model")) }) { result ->
            if (s !== x) return@async
            x.learningLoading = false
            result.onSuccess { applyLearning(x, it); x.learningLoaded = true }
                .onFailure { x.learningError = failure(it, R.string.learn_load_failed) }
        }
    }

    private fun applyLearning(x: NativeSourcesState, model: NativeFilingModel) {
        x.learning = model
        if (!model.running) x.learningNotice = ""
        if (model.running && !x.learningPolling) {
            x.learningPolling = true
            main.postDelayed({
                x.learningPolling = false
                if (s === x && state.screen == "automation" && state.automation.tab == "ai" && !x.learningLoading) loadLearning()
            }, 3000)
        }
    }

    fun learnNow() {
        val x = s
        if (x.learningBusy) return
        x.learningBusy = true
        x.learningError = ""
        x.learningNotice = ""
        api.async({ NativeFilingModel.fromJson(api.request("/api/filing-model", "POST")) }) { result ->
            if (s !== x) return@async
            x.learningBusy = false
            result.onSuccess { applyLearning(x, it); x.learningNotice = text(R.string.learn_started) }
                .onFailure { x.learningError = failure(it, R.string.learn_start_failed); loadLearning() }
        }
    }

    fun setAutoApply(enabled: Boolean) {
        val x = s
        if (x.learningBusy) return
        x.learningBusy = true
        x.learningError = ""
        api.async({ NativeFilingModel.fromJson(api.request("/api/filing-model", "PATCH", nativeAutoApplyBody(enabled))) }) { result ->
            if (s !== x) return@async
            x.learningBusy = false
            result.onSuccess { applyLearning(x, it) }.onFailure { x.learningError = failure(it, R.string.learn_auto_failed) }
        }
    }
}

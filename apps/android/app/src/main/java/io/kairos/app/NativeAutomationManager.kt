package io.ripiano.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import org.json.JSONObject

/** Workflows and Email screen state. Replaced on account change, so a late answer never lands in another account. */
internal class NativeAutomationState {
    var tab by mutableStateOf("workflows")

    // Choices the editors pick from. Storage paths, custom fields, and people are optional.
    var choicesLoaded by mutableStateOf(false)
    var tags by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var senders by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var types by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var paths by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var fields by mutableStateOf<List<NativeCustomField>>(emptyList())
    var people by mutableStateOf(NativePeople(emptyList(), emptyList(), false))
    var me by mutableStateOf("")

    // Workflows
    var flowsLoading by mutableStateOf(false)
    var flowsLoaded by mutableStateOf(false)
    var flowsLoadError by mutableStateOf("")
    var flows by mutableStateOf(NativeWorkflows(emptyList(), emptyList()))
    var flowBusy by mutableStateOf(false)
    var flowError by mutableStateOf("")
    var flowNotice by mutableStateOf("")
    var draft by mutableStateOf<NativeWorkflowDraft?>(null)
    var draftProblem by mutableStateOf<NativeAutomationProblem?>(null)
    var confirmDeleteFlow by mutableStateOf<NativeWorkflow?>(null)
    var onlyProblems by mutableStateOf(false)
    var runFor by mutableStateOf<NativeWorkflow?>(null)
    var runSearch by mutableStateOf("")
    var runResults by mutableStateOf<List<NativeDocument>>(emptyList())
    var runSearching by mutableStateOf(false)
    var runBusy by mutableStateOf(false)
    var runMessage by mutableStateOf("")
    var runError by mutableStateOf("")

    // Email
    var mailLoading by mutableStateOf(false)
    var mailLoaded by mutableStateOf(false)
    var mailLoadError by mutableStateOf("")
    var mail by mutableStateOf(NativeMailOverview(emptyList(), emptyList(), emptyList(), emptyList()))
    var mailBusy by mutableStateOf(false)
    var mailError by mutableStateOf("")
    var mailNotice by mutableStateOf("")
    var accountDraft by mutableStateOf<NativeMailAccountDraft?>(null)
    var accountProblem by mutableStateOf<NativeAutomationProblem?>(null)
    var ruleDraft by mutableStateOf<NativeMailRuleDraft?>(null)
    var ruleProblem by mutableStateOf<NativeAutomationProblem?>(null)
    var folders by mutableStateOf<Map<String, List<String>>>(emptyMap())
    var testResults by mutableStateOf<Map<String, String>>(emptyMap())
    var waiting by mutableStateOf<Map<String, String>>(emptyMap())
    var polls = 0
    var confirmDeleteAccount by mutableStateOf<NativeMailAccount?>(null)
    var confirmDeleteRule by mutableStateOf<NativeMailRule?>(null)
    var oauthOpened by mutableStateOf(false)

    // Sources, Agents, and Search and suggestions
    val sources = NativeSourcesState()

    /** Forget typed secrets (mailbox and PDF passwords, source secrets, agent tokens), e.g. when leaving the screen. */
    fun forgetSecrets() {
        accountDraft = accountDraft?.copy(password = "")
        draft = draft?.copy(pdfPasswordsText = "")
        sources.forgetSecrets()
    }
}

/**
 * Requests for Workflows and Email. Each response checks that [NativeState.automation] is still the object it
 * started with; signing out or switching account replaces it.
 */
internal class NativeAutomationManager(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    private val openDocument: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) = nativeAutomationError(error, state.usingToken, text(fallback),
        text(R.string.automation_sign_in_directly), text(R.string.account_forbidden))

    /** Personal API tokens cannot manage workflows, mail, sources, or agents; the screen explains instead of calling. */
    val allowed: Boolean get() = !state.usingToken

    /** Sources, Agents, and Search and suggestions. */
    val more = NativeSourcesManager(api, state, context)

    /** Tabs a personal API token can still use (learned suggestions are the person's own). */
    fun tabAllowed(tab: String) = allowed || tab == "ai"

    val words: NativeAutomationText get() = NativeAutomationText(context.resources)

    fun names(): NativeWorkflowNames {
        val a = state.automation
        return NativeWorkflowNames(
            items = (a.tags + a.senders + a.types + a.paths).associate { it.id to it.name },
            fields = a.fields.associateBy { it.id },
            people = a.people.people.associate { it.id to it.username },
            groups = a.people.groups.associate { it.id to it.name })
    }

    fun open() {
        state.error = ""
        state.notice = ""
        state.menuOpen = false
        state.screen = "automation"
        val a = state.automation
        more.load(a.tab)
        if (!allowed) return
        if (!a.choicesLoaded) loadChoices()
        if (a.tab == "workflows" && !a.flowsLoaded && !a.flowsLoading) loadWorkflows()
        if (a.tab == "mail" && !a.mailLoaded && !a.mailLoading) loadMail()
    }

    fun close() {
        state.automation.forgetSecrets()
        state.automation.runFor = null
        state.detailReturn = "list"
        state.screen = "list"
    }

    fun tab(value: String) {
        val a = state.automation
        a.tab = value
        more.load(value)
        if (!allowed) return
        if (value == "workflows" && !a.flowsLoaded && !a.flowsLoading) loadWorkflows()
        if (value == "mail" && !a.mailLoaded && !a.mailLoading) loadMail()
    }

    fun refresh() {
        val tab = state.automation.tab
        more.load(tab, force = true)
        if (!allowed) return
        loadChoices()
        when (tab) {
            "mail" -> loadMail()
            "workflows" -> loadWorkflows()
        }
    }

    fun openRunDocument(id: String) {
        if (id.isBlank()) return
        state.automation.runFor = null
        state.detailReturn = "automation"
        openDocument(id)
    }

    private fun loadChoices() {
        val a = state.automation
        api.async({
            val tags = NativeFilingItem.list(api.request("/api/tags"), "tags")
            val senders = NativeFilingItem.list(api.request("/api/correspondents"), "correspondents")
            val types = NativeFilingItem.list(api.request("/api/document-types"), "document_types")
            // Optional: the editors still work for the other actions if one of these cannot load.
            val paths = runCatching { NativeFilingItem.list(api.request("/api/storage-paths"), "storage_paths") }.getOrNull()
            val fields = runCatching { NativeCustomField.list(api.request("/api/custom-fields")) }.getOrNull()
            val people = runCatching { NativePeople.fromJson(api.request("/api/people")) }.getOrNull()
            val me = runCatching { api.request("/api/session").text("username") }.getOrNull()
            listOf(tags, senders, types, paths, fields, people, me)
        }) { result ->
            if (state.automation !== a) return@async
            result.onSuccess { parts ->
                @Suppress("UNCHECKED_CAST")
                fun items(index: Int) = (parts[index] as? List<NativeFilingItem>).orEmpty().sortedBy { it.name.lowercase() }
                a.tags = items(0)
                a.senders = items(1)
                a.types = items(2)
                a.paths = items(3)
                @Suppress("UNCHECKED_CAST")
                a.fields = (parts[4] as? List<NativeCustomField>).orEmpty().filter { it.supported }.sortedBy { it.name.lowercase() }
                (parts[5] as? NativePeople)?.let { a.people = it }
                a.me = parts[6] as? String ?: ""
                a.choicesLoaded = true
            }.onFailure {
                val message = failure(it, R.string.automation_choices_failed)
                when (a.tab) {
                    "mail" -> a.mailError = message
                    "sources" -> a.sources.sourceError = message
                    "agents" -> a.sources.agentError = message
                    else -> a.flowError = message
                }
            }
        }
    }

    // ---- Workflows ----

    fun loadWorkflows() {
        val a = state.automation
        a.flowsLoading = true
        a.flowsLoadError = ""
        api.async({ NativeWorkflows.fromJson(api.request("/api/workflows")) }) { result ->
            if (state.automation !== a) return@async
            a.flowsLoading = false
            result.onSuccess { a.flows = it; a.flowsLoaded = true }
                .onFailure { a.flowsLoadError = failure(it, R.string.wf_load_failed) }
        }
    }

    fun startWorkflow(draft: NativeWorkflowDraft) {
        val a = state.automation
        if (a.flowBusy) return
        a.flowError = ""
        a.flowNotice = ""
        a.draftProblem = null
        a.draft = draft
    }

    fun editWorkflow(flow: NativeWorkflow) = startWorkflow(NativeWorkflowDraft.from(flow))

    fun cancelWorkflow() {
        val a = state.automation
        if (a.flowBusy) return
        a.draft = null
        a.draftProblem = null
        a.flowError = ""
    }

    fun saveWorkflow() {
        val a = state.automation
        val draft = a.draft ?: return
        if (a.flowBusy) return
        a.flowError = ""
        a.flowNotice = ""
        val request = nativeWorkflowRequest(draft, a.fields.associate { it.id to it.kind })
        a.draftProblem = request.problem
        val body = request.body ?: return
        a.flowBusy = true
        val name = draft.flow.name.trim()
        val scheduled = draft.flow.trigger == "scheduled"
        api.async({
            if (draft.editing) api.request(nativeWorkflowPath(draft.flow.id), "PATCH", body) else api.request("/api/workflows", "POST", body)
        }) { result ->
            if (state.automation !== a) return@async
            a.flowBusy = false
            result.onSuccess {
                a.draft = null
                a.flowNotice = text(if (scheduled) R.string.wf_saved_scheduled else R.string.wf_saved, name)
                loadWorkflows()
            }.onFailure { a.flowError = failure(it, R.string.wf_save_failed) }
        }
    }

    fun toggleWorkflow(flow: NativeWorkflow) {
        flowChange(nativeWorkflowPath(flow.id), "PATCH", JSONObject().put("enabled", !flow.enabled),
            text(if (flow.enabled) R.string.automation_paused_notice else R.string.automation_resumed_notice, flow.name), R.string.wf_update_failed)
    }

    fun deleteWorkflow() {
        val flow = state.automation.confirmDeleteFlow ?: return
        state.automation.confirmDeleteFlow = null
        flowChange(nativeWorkflowPath(flow.id), "DELETE", null, text(R.string.wf_removed, flow.name), R.string.wf_remove_failed)
    }

    private fun flowChange(path: String, method: String, body: JSONObject?, notice: String, fallback: Int) {
        val a = state.automation
        if (a.flowBusy) return
        a.flowBusy = true
        a.flowError = ""
        a.flowNotice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (state.automation !== a) return@async
            a.flowBusy = false
            result.onSuccess { a.flowNotice = notice; loadWorkflows() }.onFailure { a.flowError = failure(it, fallback) }
        }
    }

    fun openRun(flow: NativeWorkflow) {
        val a = state.automation
        a.runFor = flow
        a.runSearch = ""
        a.runResults = emptyList()
        a.runMessage = ""
        a.runError = ""
        searchRunDocuments()
    }

    fun searchRunDocuments() {
        val a = state.automation
        val flow = a.runFor ?: return
        a.runSearching = true
        a.runError = ""
        val query = a.runSearch.trim()
        api.async({ NativePage.fromJson(api.request(nativeListPath("documents", query, "", NativeLibraryFilters()))) }) { result ->
            if (state.automation !== a || a.runFor != flow || a.runSearch.trim() != query) return@async
            a.runSearching = false
            // Workflows only run on the owner's own documents.
            result.onSuccess { page -> a.runResults = page.documents.filter { it.access == "owner" && it.trashedAt.isEmpty() }.take(20) }
                .onFailure { a.runError = failure(it, R.string.wf_run_search_failed) }
        }
    }

    fun runOn(document: NativeDocument) {
        val a = state.automation
        val flow = a.runFor ?: return
        if (a.runBusy) return
        a.runBusy = true
        a.runError = ""
        a.runMessage = ""
        api.async({
            NativeWorkflowRunResult.fromJson(api.request(nativeWorkflowRunPath(flow.id), "POST", JSONObject().put("document_id", document.id)))
        }) { result ->
            if (state.automation !== a || a.runFor != flow) return@async
            a.runBusy = false
            result.onSuccess { outcome ->
                val run = outcome.run
                a.runMessage = when {
                    !outcome.matched -> outcome.detail.ifBlank { text(R.string.wf_run_not_matched) }
                    run == null -> text(R.string.wf_run_applied_notice, document.title)
                    else -> listOf(words.runStatus(run.status), run.detail).filter { it.isNotBlank() }.joinToString(" · ")
                }
                loadWorkflows()
            }.onFailure { a.runError = failure(it, R.string.wf_run_failed) }
        }
    }

    // ---- Email ----

    fun loadMail() {
        val a = state.automation
        a.mailLoading = true
        a.mailLoadError = ""
        api.async({ NativeMailOverview.fromJson(api.request("/api/mail")) }) { result ->
            if (state.automation !== a) return@async
            a.mailLoading = false
            result.onSuccess { overview ->
                a.mail = overview
                a.mailLoaded = true
                val still = nativeMailStillWaiting(a.waiting, overview.accounts)
                if (still != a.waiting) a.waiting = still
                schedulePoll(a)
            }.onFailure { a.mailLoadError = failure(it, R.string.mail_load_failed) }
        }
    }

    /** While a check runs, refresh every two seconds; give up after a minute (the result shows on a later visit). */
    private fun schedulePoll(a: NativeAutomationState) {
        val checking = a.mail.accounts.any { it.checking } || a.waiting.isNotEmpty()
        if (!checking) { a.polls = 0; return }
        if (a.polls >= 30) {
            a.polls = 0
            if (a.waiting.isNotEmpty()) { a.waiting = emptyMap(); a.mailNotice = text(R.string.mail_check_queued) }
            return
        }
        a.polls += 1
        main.postDelayed({
            if (state.automation === a && state.screen == "automation" && a.tab == "mail" && !a.mailLoading) loadMail()
            else a.polls = 0
        }, 2000)
    }

    private fun mailChange(path: String, method: String, body: JSONObject?, fallback: Int, done: (JSONObject) -> Unit) {
        val a = state.automation
        if (a.mailBusy) return
        a.mailBusy = true
        a.mailError = ""
        a.mailNotice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (state.automation !== a) return@async
            a.mailBusy = false
            result.onSuccess(done).onFailure { a.mailError = failure(it, fallback) }
        }
    }

    fun startAccount() {
        val a = state.automation
        a.accountDraft = NativeMailAccountDraft()
        a.accountProblem = null
        a.ruleDraft = null
        a.mailError = ""
        a.mailNotice = ""
    }

    fun editAccount(account: NativeMailAccount) {
        if (account.auth != "password") return
        val a = state.automation
        a.accountDraft = NativeMailAccountDraft.from(account)
        a.accountProblem = null
        a.ruleDraft = null
        a.mailError = ""
        a.mailNotice = ""
    }

    fun cancelAccount() {
        val a = state.automation
        if (a.mailBusy) return
        a.accountDraft = null
        a.accountProblem = null
    }

    fun saveAccount() {
        val a = state.automation
        val draft = a.accountDraft ?: return
        val request = nativeMailAccountRequest(draft)
        a.accountProblem = request.problem
        val body = request.body ?: return
        val path = if (draft.editing) nativeMailAccountPath(draft.id) else "/api/mail/accounts"
        mailChange(path, if (draft.editing) "PATCH" else "POST", body, R.string.mail_save_mailbox_failed) { json ->
            a.accountDraft = null
            val saved = NativeMailAccount.fromJson(json)
            loadMail()
            // As the PWA: test the connection right after saving so the folders are known for rules.
            if (saved != null) testAccount(saved)
        }
    }

    fun testAccount(account: NativeMailAccount) {
        val a = state.automation
        if (a.mailBusy) return
        a.mailBusy = true
        a.mailError = ""
        a.mailNotice = ""
        api.async({ NativeMailTestResult.fromJson(api.request("/api/mail/accounts/${account.id}/test", "POST")) }) { result ->
            if (state.automation !== a) return@async
            a.mailBusy = false
            result.onSuccess { test ->
                if (test.ok) {
                    a.folders = a.folders + (account.id to test.folders)
                    a.testResults = a.testResults + (account.id to context.resources.getQuantityString(R.plurals.mail_connected_result,
                        test.folders.size, test.folders.size))
                    a.mailNotice = context.resources.getQuantityString(R.plurals.mail_connected_status, test.folders.size, account.name,
                        test.folders.size)
                } else {
                    val reason = test.error.ifBlank { text(R.string.mail_could_not_connect) }
                    a.testResults = a.testResults + (account.id to reason)
                    a.mailError = "${account.name}: $reason"
                }
            }.onFailure { a.mailError = failure(it, R.string.mail_test_failed) }
        }
    }

    fun checkAccount(account: NativeMailAccount) {
        val a = state.automation
        mailChange("/api/mail/accounts/${account.id}/check", "POST", null, R.string.mail_check_failed) {
            a.waiting = a.waiting + (account.id to account.lastCheckedAt)
            a.polls = 0
            a.mailNotice = text(R.string.mail_checking, account.name)
            loadMail()
        }
    }

    fun toggleAccount(account: NativeMailAccount) {
        val a = state.automation
        mailChange(nativeMailAccountPath(account.id), "PATCH", JSONObject().put("enabled", !account.enabled),
            R.string.mail_update_mailbox_failed) {
            a.mailNotice = text(if (account.enabled) R.string.mail_account_paused else R.string.mail_account_resumed, account.name)
            loadMail()
        }
    }

    fun deleteAccount() {
        val a = state.automation
        val account = a.confirmDeleteAccount ?: return
        a.confirmDeleteAccount = null
        mailChange(nativeMailAccountPath(account.id), "DELETE", null, R.string.mail_remove_failed) {
            if (a.accountDraft?.id == account.id) a.accountDraft = null
            if (a.ruleDraft?.rule?.accountId == account.id) a.ruleDraft = null
            a.mailNotice = text(R.string.mail_mailbox_removed)
            loadMail()
        }
    }

    fun startRule() {
        val a = state.automation
        val first = a.mail.accounts.singleOrNull()?.id.orEmpty()
        a.ruleDraft = NativeMailRuleDraft(NativeMailRule(accountId = first))
        a.ruleProblem = null
        a.accountDraft = null
        a.mailError = ""
        a.mailNotice = ""
    }

    fun editRule(rule: NativeMailRule) {
        val a = state.automation
        a.ruleDraft = NativeMailRuleDraft.from(rule)
        a.ruleProblem = null
        a.accountDraft = null
        a.mailError = ""
        a.mailNotice = ""
    }

    fun cancelRule() {
        val a = state.automation
        if (a.mailBusy) return
        a.ruleDraft = null
        a.ruleProblem = null
    }

    fun saveRule() {
        val a = state.automation
        val draft = a.ruleDraft ?: return
        val request = nativeMailRuleRequest(draft, a.mail.accounts.map { it.id }.toSet())
        a.ruleProblem = request.problem
        val body = request.body ?: return
        val name = draft.rule.name.trim()
        val path = if (draft.editing) nativeMailRulePath(draft.rule.id) else "/api/mail/rules"
        mailChange(path, if (draft.editing) "PATCH" else "POST", body, R.string.mail_save_rule_failed) {
            a.ruleDraft = null
            a.mailNotice = text(R.string.mail_rule_saved, name)
            loadMail()
        }
    }

    fun toggleRule(rule: NativeMailRule) {
        val a = state.automation
        mailChange(nativeMailRulePath(rule.id), "PATCH", JSONObject().put("enabled", !rule.enabled), R.string.mail_update_rule_failed) {
            a.mailNotice = text(if (rule.enabled) R.string.automation_paused_notice else R.string.automation_resumed_notice, rule.name)
            loadMail()
        }
    }

    fun deleteRule() {
        val a = state.automation
        val rule = a.confirmDeleteRule ?: return
        a.confirmDeleteRule = null
        mailChange(nativeMailRulePath(rule.id), "DELETE", null, R.string.mail_remove_failed) {
            if (a.ruleDraft?.rule?.id == rule.id) a.ruleDraft = null
            a.mailNotice = text(R.string.mail_rule_removed)
            loadMail()
        }
    }

    /**
     * Gmail or Outlook sign-in. The provider sends the browser back to the server's web callback, which needs a
     * Ripiano web session in that browser; it cannot return to the app, so the sign-in finishes in the web app.
     */
    fun startOAuth(provider: NativeOAuthProvider) {
        val a = state.automation
        mailChange(nativeMailOAuthStartPath(provider.id), "POST", null, R.string.mail_start_sign_in_failed) { json ->
            val url = json.text("url")
            if (!nativeOAuthUrlSafe(url)) {
                a.mailError = text(R.string.mail_start_sign_in_failed)
                return@mailChange
            }
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                a.oauthOpened = true
            } catch (_: ActivityNotFoundException) {
                a.mailError = text(R.string.mail_no_browser)
            }
        }
    }
}

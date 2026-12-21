package io.kairos.app

import android.content.res.Resources
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.net.URI
import java.time.LocalDate

// Workflows and email intake: models, request bodies, checks, and readable summaries.
// Everything here is pure (summaries take Resources) so it can be tested without a server.

// ---- Shared ----

/**
 * The message for a failed workflow or mail request. Personal API tokens cannot reach /api/workflows or /api/mail
 * (the server answers 403), so a 403 on a token sign-in is always the "sign in directly" explanation.
 */
internal fun nativeAutomationError(error: Throwable, usingToken: Boolean, fallback: String, signInDirectly: String, forbidden: String) =
    nativeAccountError(error, usingToken, fallback, signInDirectly, forbidden)

internal enum class NativeAutomationProblem {
    NAME, DAYS, ORDER, TEXT_LONG, TITLE, TITLE_PLACEHOLDER, WEBHOOK, EMAIL, FIELD_VALUE, TOO_MANY_FIELDS, TOO_MANY_SHARES,
    PASSWORDS, PASSWORDS_TRIGGER, TOO_MANY_TAGS,
    HOST, PORT, SECURITY, USERNAME, PASSWORD_REQUIRED, PASSWORD_LONG,
    MAILBOX, FOLDER, MAX_AGE, MOVE_TO, CHOICE,
}

/** A request body to send, or the [problem] that kept it from being sent. */
internal data class NativeAutomationRequest(val body: JSONObject?, val problem: NativeAutomationProblem?) {
    companion object {
        fun ok(body: JSONObject) = NativeAutomationRequest(body, null)
        fun bad(problem: NativeAutomationProblem) = NativeAutomationRequest(null, problem)
    }
}

private fun strings(array: JSONArray?): List<String> =
    (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf(String::isNotBlank) }

private fun objectList(array: JSONArray?): List<JSONObject> = (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it) }

private fun idOrEmpty(json: JSONObject, key: String) = json.text(key)

/** Parses a whole number typed into a field, or null. */
internal fun nativeWholeNumber(raw: String): Int? = raw.trim().takeIf { it.matches(Regex("-?\\d{1,6}")) }?.toInt()

// ---- Workflows ----

internal object NativeWorkflowChoices {
    val TRIGGERS = listOf("added", "updated", "scheduled")
    val DATE_FIELDS = listOf("created", "document_date", "action_due_date")
    /** Document.Source values, in the PWA's order. */
    val SOURCES = listOf("web", "android", "telegram", "folder", "email", "s3", "webdav", "gdrive", "onedrive", "dropbox", "agent")
    /** Kept in step with archive/storage_paths.py TITLE_PLACEHOLDERS. */
    val TITLE_PLACEHOLDERS = listOf("correspondent", "document_type", "date", "year", "month", "day", "added_date", "added_year",
        "added_month", "added_day", "original_filename", "title", "asn", "tag", "source")
    val SHARE_LEVELS = listOf("view", "edit")
    const val MAX_FIELD_VALUES = 20
    const val MAX_SHARES = 20
    const val MAX_PDF_PASSWORDS = 20
    const val MAX_TAGS = 50
}

/** A value a workflow writes into a custom field. Booleans travel as true/false; everything else as text. */
internal data class NativeWorkflowFieldValue(val fieldId: String, val value: String, val boolean: Boolean = false)

internal data class NativeWorkflowShare(val kind: String, val id: Int, val level: String)

internal data class NativeWorkflow(
    val id: String, val name: String, val enabled: Boolean = true, val order: Int = 0, val trigger: String = "added",
    val scheduleField: String = "created", val scheduleDays: Int = 30,
    val filterSources: List<String> = emptyList(), val filterFilename: String = "", val filterText: String = "",
    val filterTagId: String = "", val filterCorrespondentId: String = "", val filterDocumentTypeId: String = "",
    val addTagIds: List<String> = emptyList(), val removeTagIds: List<String> = emptyList(),
    val setCorrespondentId: String = "", val setDocumentTypeId: String = "", val setStoragePathId: String = "",
    val setNeedsAction: Boolean = false, val actionNote: String = "", val addNote: String = "",
    val webhookUrl: String = "", val emailTo: String = "", val emailAttach: Boolean = false,
    val titleTemplate: String = "", val setCustomFields: List<NativeWorkflowFieldValue> = emptyList(),
    val shareWith: List<NativeWorkflowShare> = emptyList(), val pdfPasswordCount: Int = 0,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeWorkflow? {
            val id = json.text("id")
            if (id.isBlank()) return null
            val fields = objectList(json.optJSONArray("set_custom_fields")).mapNotNull { entry ->
                val fieldId = entry.text("field_id").ifBlank { return@mapNotNull null }
                when (val value = entry.opt("value")) {
                    is Boolean -> NativeWorkflowFieldValue(fieldId, value.toString(), boolean = true)
                    null, JSONObject.NULL -> NativeWorkflowFieldValue(fieldId, "")
                    else -> NativeWorkflowFieldValue(fieldId, value.toString())
                }
            }
            val shares = objectList(json.optJSONArray("share_with")).mapNotNull { entry ->
                val kind = entry.text("kind")
                val target = entry.optInt("id", -1)
                if (kind !in setOf("person", "group") || target < 0) null
                else NativeWorkflowShare(kind, target, entry.text("level").takeIf { it in NativeWorkflowChoices.SHARE_LEVELS } ?: "view")
            }
            return NativeWorkflow(
                id = id, name = json.text("name"), enabled = json.optBoolean("enabled", true), order = json.optInt("order"),
                trigger = json.text("trigger").takeIf { it in NativeWorkflowChoices.TRIGGERS } ?: "added",
                scheduleField = json.text("schedule_field").takeIf { it in NativeWorkflowChoices.DATE_FIELDS } ?: "created",
                scheduleDays = json.optInt("schedule_days", 30),
                filterSources = strings(json.optJSONArray("filter_sources")), filterFilename = json.text("filter_filename"),
                filterText = json.text("filter_text"), filterTagId = idOrEmpty(json, "filter_tag_id"),
                filterCorrespondentId = idOrEmpty(json, "filter_correspondent_id"),
                filterDocumentTypeId = idOrEmpty(json, "filter_document_type_id"),
                addTagIds = strings(json.optJSONArray("add_tag_ids")), removeTagIds = strings(json.optJSONArray("remove_tag_ids")),
                setCorrespondentId = idOrEmpty(json, "set_correspondent_id"), setDocumentTypeId = idOrEmpty(json, "set_document_type_id"),
                setStoragePathId = idOrEmpty(json, "set_storage_path_id"),
                setNeedsAction = json.optBoolean("set_needs_action"), actionNote = json.text("action_note"), addNote = json.text("add_note"),
                webhookUrl = json.text("webhook_url"), emailTo = json.text("email_to"), emailAttach = json.optBoolean("email_attach"),
                titleTemplate = json.text("title_template"), setCustomFields = fields, shareWith = shares,
                pdfPasswordCount = json.optInt("pdf_password_count").coerceAtLeast(0),
            )
        }
    }
}

internal data class NativeWorkflowRun(
    val id: String, val workflow: String, val documentId: String, val documentTitle: String, val trigger: String,
    val status: String, val detail: String, val createdAt: String,
) {
    val failed: Boolean get() = status == "failed"

    companion object {
        fun fromJson(json: JSONObject): NativeWorkflowRun? {
            val id = json.text("id")
            if (id.isBlank()) return null
            val document = json.optJSONObject("document") ?: JSONObject()
            return NativeWorkflowRun(id, json.text("workflow"), document.text("id"), document.text("title"), json.text("trigger"),
                json.text("status").takeIf { it in setOf("applied", "failed", "skipped") } ?: "applied",
                json.text("detail"), json.text("created_at"))
        }
    }
}

/** GET /api/workflows. */
internal data class NativeWorkflows(val workflows: List<NativeWorkflow>, val runs: List<NativeWorkflowRun>) {
    val failures: Int get() = runs.count { it.failed }

    companion object {
        fun fromJson(json: JSONObject) = NativeWorkflows(
            objectList(json.optJSONArray("workflows")).mapNotNull(NativeWorkflow::fromJson),
            objectList(json.optJSONArray("runs")).mapNotNull(NativeWorkflowRun::fromJson))
    }
}

/** What the workflow editor holds. Numbers stay text while typing; passwords are write-only and never filled in. */
internal data class NativeWorkflowDraft(
    val flow: NativeWorkflow = NativeWorkflow(id = "", name = ""),
    val daysText: String = "30",
    val orderText: String = "0",
    val pdfPasswordsText: String = "",
    val clearPdfPasswords: Boolean = false,
) {
    val editing: Boolean get() = flow.id.isNotEmpty()

    /** The workflow as it would be saved, for the live summary. */
    fun preview(): NativeWorkflow = flow.copy(scheduleDays = nativeWholeNumber(daysText) ?: flow.scheduleDays,
        order = nativeWholeNumber(orderText) ?: flow.order,
        pdfPasswordCount = if (clearPdfPasswords) 0 else typedPasswords().size.takeIf { it > 0 } ?: flow.pdfPasswordCount)

    fun typedPasswords(): List<String> = pdfPasswordsText.split('\n').map { it.removeSuffix("\r") }.filter { it.isNotEmpty() }

    companion object {
        fun from(flow: NativeWorkflow) = NativeWorkflowDraft(flow, flow.scheduleDays.toString(), flow.order.toString())
    }
}

/** The PWA's starting recipes. [kind] picks the label and defaults; names and notes come from strings. */
internal enum class NativeWorkflowRecipe { TAG, REMINDER, NOTIFY, UNLOCK, TITLE }

internal fun nativeWorkflowRecipe(recipe: NativeWorkflowRecipe, name: String, note: String = ""): NativeWorkflowDraft {
    val base = NativeWorkflow(id = "", name = name)
    val flow = when (recipe) {
        NativeWorkflowRecipe.TAG, NativeWorkflowRecipe.UNLOCK -> base
        NativeWorkflowRecipe.REMINDER -> base.copy(trigger = "scheduled", scheduleField = "document_date", scheduleDays = 30,
            setNeedsAction = true, actionNote = note)
        NativeWorkflowRecipe.NOTIFY -> base.copy(webhookUrl = "https://")
        NativeWorkflowRecipe.TITLE -> base.copy(titleTemplate = "{correspondent} {document_type} {date}")
    }
    return NativeWorkflowDraft.from(flow)
}

private val placeholder = Regex("\\{([a-z_]+)\\}")
private val controlChars = Regex("[\\x00-\\x1f\\x7f]")
private val simpleEmail = Regex("[^@\\s,]+@[^@\\s,]+\\.[^@\\s,]+")

/** The server's validate_title_template, for a non-empty pattern. */
internal fun nativeTitleTemplateProblem(template: String): NativeAutomationProblem? {
    val value = template.trim()
    if (value.isEmpty()) return null
    if (value.length > 200 || controlChars.containsMatchIn(value)) return NativeAutomationProblem.TITLE
    if (placeholder.findAll(value).any { it.groupValues[1] !in NativeWorkflowChoices.TITLE_PLACEHOLDERS })
        return NativeAutomationProblem.TITLE_PLACEHOLDER
    return null
}

/** An http(s) address with a host and no user name or password, as the server requires. "https://" alone means none. */
internal fun nativeWebhookValid(raw: String): Boolean {
    val value = raw.trim()
    if (value.isEmpty() || value == "https://") return true
    if (value.length > 500) return false
    return try {
        val uri = URI(value)
        uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
    } catch (_: Exception) {
        false
    }
}

/** Every comma-separated address looks like an email address (the server checks them strictly). */
internal fun nativeEmailListValid(raw: String): Boolean =
    raw.length <= 500 && raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.all(simpleEmail::matches)

/** The server's normalize_value for one custom field kind. */
internal fun nativeFieldValueValid(kind: String, value: NativeWorkflowFieldValue): Boolean = when (kind) {
    "boolean" -> value.boolean || value.value in setOf("true", "false")
    "number" -> runCatching { BigDecimal(value.value.trim()) }.getOrNull()?.let { number ->
        val normalized = number.stripTrailingZeros()
        normalized.precision() - normalized.scale() <= 18 && normalized.scale() <= 6
    } ?: false
    "date" -> value.value.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && runCatching { LocalDate.parse(value.value) }.isSuccess
    else -> value.value.trim().length in 1..500
}

/**
 * POST /api/workflows or PATCH /api/workflows/<id>, checked like the server's _apply. [fieldKinds] maps custom
 * field ids to their kind. Saved PDF passwords are only replaced, kept, or cleared, never sent back.
 */
internal fun nativeWorkflowRequest(draft: NativeWorkflowDraft, fieldKinds: Map<String, String>): NativeAutomationRequest {
    val flow = draft.flow
    val name = flow.name.trim()
    if (name.isEmpty() || name.length > 100) return NativeAutomationRequest.bad(NativeAutomationProblem.NAME)
    if (flow.trigger !in NativeWorkflowChoices.TRIGGERS || flow.scheduleField !in NativeWorkflowChoices.DATE_FIELDS)
        return NativeAutomationRequest.bad(NativeAutomationProblem.CHOICE)
    // Days only matter for scheduled workflows; otherwise an unfinished number keeps the saved value.
    val days = nativeWholeNumber(draft.daysText) ?: if (flow.trigger == "scheduled") null else flow.scheduleDays
    if (days == null || days !in -3650..3650) return NativeAutomationRequest.bad(NativeAutomationProblem.DAYS)
    val order = nativeWholeNumber(draft.orderText)
    if (order == null || order !in 0..10000) return NativeAutomationRequest.bad(NativeAutomationProblem.ORDER)
    if (flow.filterSources.any { it !in NativeWorkflowChoices.SOURCES }) return NativeAutomationRequest.bad(NativeAutomationProblem.CHOICE)
    if (flow.filterText.trim().length > 200 || flow.filterFilename.trim().length > 200 || flow.actionNote.trim().length > 500 ||
        flow.addNote.trim().length > 2000) return NativeAutomationRequest.bad(NativeAutomationProblem.TEXT_LONG)
    nativeTitleTemplateProblem(flow.titleTemplate)?.let { return NativeAutomationRequest.bad(it) }
    if (!nativeWebhookValid(flow.webhookUrl)) return NativeAutomationRequest.bad(NativeAutomationProblem.WEBHOOK)
    if (!nativeEmailListValid(flow.emailTo.trim())) return NativeAutomationRequest.bad(NativeAutomationProblem.EMAIL)
    if (flow.addTagIds.size > NativeWorkflowChoices.MAX_TAGS || flow.removeTagIds.size > NativeWorkflowChoices.MAX_TAGS)
        return NativeAutomationRequest.bad(NativeAutomationProblem.TOO_MANY_TAGS)
    if (flow.setCustomFields.size > NativeWorkflowChoices.MAX_FIELD_VALUES)
        return NativeAutomationRequest.bad(NativeAutomationProblem.TOO_MANY_FIELDS)
    if (flow.setCustomFields.any { !nativeFieldValueValid(fieldKinds[it.fieldId] ?: "text", it) })
        return NativeAutomationRequest.bad(NativeAutomationProblem.FIELD_VALUE)
    if (flow.shareWith.size > NativeWorkflowChoices.MAX_SHARES) return NativeAutomationRequest.bad(NativeAutomationProblem.TOO_MANY_SHARES)

    val typed = draft.typedPasswords()
    if (typed.size > NativeWorkflowChoices.MAX_PDF_PASSWORDS || typed.any { it.length > 200 })
        return NativeAutomationRequest.bad(NativeAutomationProblem.PASSWORDS)
    if (typed.isNotEmpty() && !draft.clearPdfPasswords && flow.trigger != "added")
        return NativeAutomationRequest.bad(NativeAutomationProblem.PASSWORDS_TRIGGER)
    // As the PWA: other triggers or "forget" clear saved passwords; typed ones replace them; otherwise leave them alone.
    val passwords: List<String>? = when {
        flow.trigger != "added" || draft.clearPdfPasswords -> if (flow.pdfPasswordCount > 0 || draft.clearPdfPasswords) emptyList() else null
        typed.isNotEmpty() -> typed
        else -> null
    }

    fun id(value: String): Any = value.ifEmpty { JSONObject.NULL }
    val body = JSONObject()
        .put("name", name).put("enabled", flow.enabled).put("order", order).put("trigger", flow.trigger)
        .put("schedule_field", flow.scheduleField).put("schedule_days", days)
        .put("filter_sources", JSONArray(flow.filterSources.distinct()))
        .put("filter_filename", flow.filterFilename.trim()).put("filter_text", flow.filterText.trim())
        .put("filter_tag_id", id(flow.filterTagId)).put("filter_correspondent_id", id(flow.filterCorrespondentId))
        .put("filter_document_type_id", id(flow.filterDocumentTypeId))
        .put("add_tag_ids", JSONArray(flow.addTagIds.distinct())).put("remove_tag_ids", JSONArray(flow.removeTagIds.distinct()))
        .put("set_correspondent_id", id(flow.setCorrespondentId)).put("set_document_type_id", id(flow.setDocumentTypeId))
        .put("set_storage_path_id", id(flow.setStoragePathId))
        .put("set_needs_action", flow.setNeedsAction).put("action_note", flow.actionNote.trim())
        .put("add_note", flow.addNote.trim())
        .put("webhook_url", flow.webhookUrl.trim().let { if (it == "https://") "" else it })
        .put("email_to", flow.emailTo.trim()).put("email_attach", flow.emailAttach && flow.emailTo.isNotBlank())
        .put("title_template", flow.titleTemplate.trim())
        .put("set_custom_fields", JSONArray(flow.setCustomFields.map { entry ->
            val kind = fieldKinds[entry.fieldId]
            JSONObject().put("field_id", entry.fieldId).put("value",
                if (kind == "boolean" || entry.boolean) entry.value == "true" else entry.value.trim())
        }))
        .put("share_with", JSONArray(flow.shareWith.map { JSONObject().put("kind", it.kind).put("id", it.id).put("level", it.level) }))
    if (passwords != null) body.put("pdf_passwords", JSONArray(passwords))
    return NativeAutomationRequest.ok(body)
}

internal fun nativeWorkflowPath(id: String) = "/api/workflows/$id"

internal fun nativeWorkflowRunPath(id: String) = "/api/workflows/$id/run"

/** POST /api/workflows/<id>/run answers whether the document matched and, if so, the run it recorded. */
internal data class NativeWorkflowRunResult(val matched: Boolean, val detail: String, val run: NativeWorkflowRun?) {
    companion object {
        fun fromJson(json: JSONObject) = NativeWorkflowRunResult(json.optBoolean("matched"), json.text("detail"),
            json.optJSONObject("run")?.let(NativeWorkflowRun::fromJson))
    }
}

/** Names the summary uses for ids; a missing name reads as "…" like the PWA. */
internal data class NativeWorkflowNames(
    val items: Map<String, String> = emptyMap(),
    val fields: Map<String, NativeCustomField> = emptyMap(),
    val people: Map<Int, String> = emptyMap(),
    val groups: Map<Int, String> = emptyMap(),
) {
    fun item(id: String) = items[id] ?: "…"
}

/** Sentence-like summaries of workflows and mail rules, in the app's language. */
internal class NativeAutomationText(private val res: Resources) {
    private fun s(id: Int, vararg args: Any) = res.getString(id, *args)
    private fun p(id: Int, count: Int, vararg args: Any) = res.getQuantityString(id, count, *args)

    fun trigger(value: String) = when (value) {
        "updated" -> s(R.string.wf_trigger_updated)
        "scheduled" -> s(R.string.wf_trigger_scheduled)
        else -> s(R.string.wf_trigger_added)
    }

    fun dateField(value: String) = when (value) {
        "document_date" -> s(R.string.wf_date_document)
        "action_due_date" -> s(R.string.wf_date_due)
        else -> s(R.string.wf_date_created)
    }

    fun source(value: String) = when (value) {
        "web" -> s(R.string.wf_source_web)
        "android" -> s(R.string.wf_source_android)
        "telegram" -> "Telegram"
        "folder" -> s(R.string.wf_source_folder)
        "email" -> s(R.string.wf_source_email)
        "s3" -> s(R.string.wf_source_s3)
        "webdav" -> "WebDAV"
        "gdrive" -> "Google Drive"
        "onedrive" -> "OneDrive"
        "agent" -> s(R.string.agent_source)
        "dropbox" -> "Dropbox"
        else -> value
    }

    private fun sourceInSentence(value: String) = when (value) {
        "web" -> s(R.string.wf_from_web)
        "android" -> s(R.string.wf_from_android)
        "folder" -> s(R.string.wf_from_folder)
        "email" -> s(R.string.wf_from_email)
        "s3" -> s(R.string.wf_from_s3)
        else -> source(value)
    }

    private fun schedule(days: Int, field: String): String {
        val count = kotlin.math.abs(days)
        val before = days < 0
        val id = when (field) {
            "document_date" -> if (before) R.plurals.wf_when_before_document else R.plurals.wf_when_after_document
            "action_due_date" -> if (before) R.plurals.wf_when_before_due else R.plurals.wf_when_after_due
            else -> if (before) R.plurals.wf_when_before_created else R.plurals.wf_when_after_created
        }
        return p(id, count, count)
    }

    private fun fieldValue(entry: NativeWorkflowFieldValue, names: NativeWorkflowNames): String {
        val kind = names.fields[entry.fieldId]?.kind
        return if (entry.boolean || kind == "boolean") s(if (entry.value == "true") R.string.wf_yes else R.string.wf_no) else entry.value
    }

    /** "When a document is added, if it mentions “bill”: add Bills, set sender ACME." */
    fun workflow(flow: NativeWorkflow, names: NativeWorkflowNames): String {
        val whenText = if (flow.trigger == "scheduled") schedule(flow.scheduleDays, flow.scheduleField) else trigger(flow.trigger)
        val conditions = listOfNotNull(
            flow.filterSources.takeIf { it.isNotEmpty() }?.let { list ->
                s(R.string.wf_cond_from, list.joinToString(s(R.string.wf_join_or)) { sourceInSentence(it) })
            },
            flow.filterText.takeIf { it.isNotBlank() }?.let { s(R.string.wf_cond_mentions, it) },
            flow.filterFilename.takeIf { it.isNotBlank() }?.let { s(R.string.wf_cond_file, it) },
            flow.filterTagId.takeIf { it.isNotEmpty() }?.let { s(R.string.wf_cond_tagged, names.item(it)) },
            flow.filterCorrespondentId.takeIf { it.isNotEmpty() }?.let { s(R.string.wf_cond_sender, names.item(it)) },
            flow.filterDocumentTypeId.takeIf { it.isNotEmpty() }?.let { s(R.string.wf_cond_type, names.item(it)) },
        )
        val actions = listOfNotNull(
            flow.addTagIds.takeIf { it.isNotEmpty() }?.let { ids -> s(R.string.wf_act_add, ids.joinToString(", ") { names.item(it) }) },
            flow.removeTagIds.takeIf { it.isNotEmpty() }?.let { ids -> s(R.string.wf_act_remove, ids.joinToString(", ") { names.item(it) }) },
            flow.setCorrespondentId.takeIf { it.isNotEmpty() }?.let { s(R.string.wf_act_sender, names.item(it)) },
            flow.setDocumentTypeId.takeIf { it.isNotEmpty() }?.let { s(R.string.wf_act_type, names.item(it)) },
            flow.setStoragePathId.takeIf { it.isNotEmpty() }?.let { s(R.string.wf_act_path, names.item(it)) },
        ) + flow.setCustomFields.map { s(R.string.wf_act_field, names.fields[it.fieldId]?.name ?: "…", fieldValue(it, names)) } +
            listOfNotNull(
                flow.titleTemplate.takeIf { it.isNotBlank() }?.let { s(R.string.wf_act_title, it) },
                if (flow.setNeedsAction) s(R.string.wf_act_needs_action) else null,
                if (flow.addNote.isNotBlank()) s(R.string.wf_act_note) else null,
                flow.shareWith.takeIf { it.isNotEmpty() }?.let { shares ->
                    s(R.string.wf_act_share, shares.joinToString(", ") { share ->
                        val who = (if (share.kind == "person") names.people[share.id] else names.groups[share.id]) ?: "…"
                        s(if (share.level == "edit") R.string.wf_share_edit else R.string.wf_share_view, who)
                    })
                },
                if (flow.webhookUrl.isNotBlank() && flow.webhookUrl.trim() != "https://") s(R.string.wf_act_webhook) else null,
                flow.emailTo.takeIf { it.isNotBlank() }?.let { s(R.string.wf_act_email, it.trim()) },
                if (flow.pdfPasswordCount > 0) p(R.plurals.wf_act_unlock, flow.pdfPasswordCount, flow.pdfPasswordCount) else null,
            )
        val head = whenText.replaceFirstChar { it.uppercase() }
        val then = if (actions.isEmpty()) s(R.string.wf_nothing_yet) else actions.joinToString(", ")
        return if (conditions.isEmpty()) s(R.string.wf_summary, head, then)
        else s(R.string.wf_summary_if, head, conditions.joinToString(s(R.string.wf_join_and)), then)
    }

    fun runStatus(status: String) = s(when (status) {
        "failed" -> R.string.wf_run_problem
        "skipped" -> R.string.wf_run_skipped
        else -> R.string.wf_run_applied
    })

    // ---- Mail ----

    fun security(value: String) = when (value) {
        "starttls" -> "STARTTLS"
        "none" -> s(R.string.mail_security_none)
        else -> "SSL/TLS"
    }

    fun after(value: String) = s(when (value) {
        "flag" -> R.string.mail_after_flag
        "move" -> R.string.mail_after_move
        "nothing" -> R.string.mail_after_nothing
        else -> R.string.mail_after_read
    })

    fun consume(value: String) = s(when (value) {
        "message" -> R.string.mail_consume_message
        "both" -> R.string.mail_consume_both
        else -> R.string.mail_consume_attachments
    })

    fun provider(id: String) = if (id == "gmail") "Google" else "Microsoft"

    /** "you@example.com · imap.example.com:993" or "you@gmail.com · Signed in with Google". */
    fun accountLine(account: NativeMailAccount) = "${account.username} · " +
        if (account.auth == "oauth") s(R.string.mail_signed_in_with, provider(account.oauthProvider)) else "${account.host}:${account.port}"

    /** Last check, the error it reported, or that it has not run yet. */
    fun accountStatus(account: NativeMailAccount, waiting: Boolean, formatDate: (String) -> String) = when {
        account.checking || waiting -> s(R.string.mail_checking_now)
        account.lastError.isNotBlank() -> account.lastError
        account.lastCheckedAt.isNotBlank() -> p(R.plurals.mail_checked, account.lastImported, formatDate(account.lastCheckedAt), account.lastImported)
        else -> s(R.string.mail_not_checked)
    }

    fun ruleScope(rule: NativeMailRule, mailbox: String) = p(R.plurals.mail_rule_scope, rule.maxAgeDays, mailbox, rule.folder, rule.maxAgeDays)

    fun ruleFilters(rule: NativeMailRule): String = listOfNotNull(
        rule.filterFrom.takeIf { it.isNotBlank() }?.let { s(R.string.mail_filter_from, it) },
        rule.filterSubject.takeIf { it.isNotBlank() }?.let { s(R.string.mail_filter_subject, it) },
        rule.filterBody.takeIf { it.isNotBlank() }?.let { s(R.string.mail_filter_text, it) },
        rule.filterAttachment.takeIf { it.isNotBlank() }?.let { s(R.string.mail_filter_files, it) },
    ).joinToString(" · ").ifEmpty { s(R.string.mail_all_with_attachments) }

    fun ruleImports(rule: NativeMailRule): String {
        val what = s(when (rule.consume) {
            "message" -> R.string.mail_imports_message
            "both" -> R.string.mail_imports_both
            else -> R.string.mail_imports_attachments
        })
        val then = after(rule.after).lowercase(res.configuration.locales[0]) + if (rule.after == "move") " “${rule.moveTo}”" else ""
        return s(R.string.mail_imports_then, what, then)
    }

    fun processedResult(item: NativeProcessedMail) = when (item.status) {
        "imported" -> p(R.plurals.mail_documents_added, item.documents, item.documents)
        "no_match" -> item.detail.ifBlank { s(R.string.mail_nothing_to_import) }
        else -> item.detail.ifBlank { s(R.string.mail_skipped) }
    }
}

// ---- Mail ----

internal object NativeMailChoices {
    val SECURITY = listOf("ssl", "starttls", "none")
    val CONSUME = listOf("attachments", "message", "both")
    val AFTER = listOf("mark_read", "flag", "move", "nothing")
    val TITLE_FROM = listOf("subject", "filename")
    fun defaultPort(security: String) = if (security == "ssl") 993 else 143
}

internal data class NativeMailAccount(
    val id: String, val name: String, val host: String, val port: Int, val security: String, val username: String,
    val auth: String, val oauthProvider: String, val enabled: Boolean, val checking: Boolean, val lastCheckedAt: String,
    val lastError: String, val lastImported: Int,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeMailAccount? {
            val id = json.text("id")
            if (id.isBlank()) return null
            // Secrets are write-only: the server only says whether one is saved, and this model never keeps it.
            return NativeMailAccount(id, json.text("name"), json.text("host"), json.optInt("port", 993),
                json.text("security").takeIf { it in NativeMailChoices.SECURITY } ?: "ssl", json.text("username"),
                json.text("auth").ifBlank { "password" }, json.text("oauth_provider"), json.optBoolean("enabled", true),
                json.optBoolean("checking"), json.text("last_checked_at"), json.text("last_error"), json.optInt("last_imported").coerceAtLeast(0))
        }
    }
}

internal data class NativeMailRule(
    val id: String = "", val accountId: String = "", val name: String = "", val enabled: Boolean = true, val folder: String = "INBOX",
    val filterFrom: String = "", val filterSubject: String = "", val filterBody: String = "", val filterAttachment: String = "",
    val includeInline: Boolean = false, val consume: String = "attachments", val order: Int = 0, val maxAgeDays: Int = 30,
    val after: String = "mark_read", val moveTo: String = "", val titleFrom: String = "subject", val tagIds: List<String> = emptyList(),
    val correspondentId: String = "", val documentTypeId: String = "",
) {
    companion object {
        fun fromJson(json: JSONObject): NativeMailRule? {
            val id = json.text("id")
            if (id.isBlank()) return null
            return NativeMailRule(id, json.text("account_id"), json.text("name"), json.optBoolean("enabled", true), json.text("folder"),
                json.text("filter_from"), json.text("filter_subject"), json.text("filter_body"), json.text("filter_attachment"),
                json.optBoolean("include_inline"), json.text("consume").takeIf { it in NativeMailChoices.CONSUME } ?: "attachments",
                json.optInt("order"), json.optInt("max_age_days", 30),
                json.text("after").takeIf { it in NativeMailChoices.AFTER } ?: "mark_read", json.text("move_to"),
                json.text("title_from").takeIf { it in NativeMailChoices.TITLE_FROM } ?: "subject",
                strings(json.optJSONArray("tag_ids")), json.text("correspondent_id"), json.text("document_type_id"))
        }
    }
}

internal data class NativeProcessedMail(
    val id: Int, val rule: String, val account: String, val subject: String, val sender: String, val status: String,
    val detail: String, val documents: Int, val processedAt: String,
) {
    val failed: Boolean get() = status == "failed"

    companion object {
        fun fromJson(json: JSONObject) = NativeProcessedMail(json.optInt("id"), json.text("rule"), json.text("account"),
            json.text("subject"), json.text("sender"), json.text("status"), json.text("detail"),
            json.optInt("documents").coerceAtLeast(0), json.text("processed_at"))
    }
}

internal data class NativeOAuthProvider(val id: String, val label: String)

/** GET /api/mail. */
internal data class NativeMailOverview(
    val accounts: List<NativeMailAccount>, val rules: List<NativeMailRule>, val recent: List<NativeProcessedMail>,
    val oauthProviders: List<NativeOAuthProvider>,
) {
    companion object {
        fun fromJson(json: JSONObject) = NativeMailOverview(
            objectList(json.optJSONArray("accounts")).mapNotNull(NativeMailAccount::fromJson),
            objectList(json.optJSONArray("rules")).mapNotNull(NativeMailRule::fromJson),
            objectList(json.optJSONArray("recent")).map(NativeProcessedMail::fromJson),
            objectList(json.optJSONArray("oauth_providers")).mapNotNull { item ->
                val id = item.text("id")
                if (id.matches(Regex("[a-z0-9_-]{1,40}"))) NativeOAuthProvider(id, item.text("label").ifBlank { id }) else null
            })
    }
}

/** The IMAP mailbox form. The password field starts empty and is only sent when typed. */
internal data class NativeMailAccountDraft(
    val id: String = "", val name: String = "", val host: String = "", val portText: String = "993", val security: String = "ssl",
    val username: String = "", val password: String = "",
) {
    val editing: Boolean get() = id.isNotEmpty()

    companion object {
        fun from(account: NativeMailAccount) = NativeMailAccountDraft(account.id, account.name, account.host, account.port.toString(),
            account.security, account.username)
    }
}

private val hostPattern = Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]{0,253}[A-Za-z0-9])?$")
private val folderPattern = Regex("^[\\x20-\\x7e]{1,200}$")

/** POST /api/mail/accounts or PATCH /api/mail/accounts/<id>, checked like the server's _apply_account. */
internal fun nativeMailAccountRequest(draft: NativeMailAccountDraft): NativeAutomationRequest {
    val name = draft.name.trim()
    if (name.isEmpty() || name.length > 100) return NativeAutomationRequest.bad(NativeAutomationProblem.NAME)
    val host = draft.host.trim()
    if (host.isEmpty() || host.length > 255 || !hostPattern.matches(host)) return NativeAutomationRequest.bad(NativeAutomationProblem.HOST)
    val port = nativeWholeNumber(draft.portText)
    if (port == null || port !in 1..65535) return NativeAutomationRequest.bad(NativeAutomationProblem.PORT)
    if (draft.security !in NativeMailChoices.SECURITY) return NativeAutomationRequest.bad(NativeAutomationProblem.SECURITY)
    val username = draft.username.trim()
    if (username.isEmpty() || username.length > 255) return NativeAutomationRequest.bad(NativeAutomationProblem.USERNAME)
    if (draft.password.length > 500) return NativeAutomationRequest.bad(NativeAutomationProblem.PASSWORD_LONG)
    if (draft.password.isEmpty() && !draft.editing) return NativeAutomationRequest.bad(NativeAutomationProblem.PASSWORD_REQUIRED)
    val body = JSONObject().put("name", name).put("host", host).put("port", port).put("security", draft.security).put("username", username)
    if (draft.password.isNotEmpty()) body.put("password", draft.password)
    return NativeAutomationRequest.ok(body)
}

/** The mail rule form; numbers stay text while typing. */
internal data class NativeMailRuleDraft(
    val rule: NativeMailRule = NativeMailRule(),
    val orderText: String = "0",
    val maxAgeText: String = "30",
) {
    val editing: Boolean get() = rule.id.isNotEmpty()

    companion object {
        fun from(rule: NativeMailRule) = NativeMailRuleDraft(rule, rule.order.toString(), rule.maxAgeDays.toString())
    }
}

/** POST /api/mail/rules or PATCH /api/mail/rules/<id>, checked like the server's _apply_rule. */
internal fun nativeMailRuleRequest(draft: NativeMailRuleDraft, accountIds: Set<String>): NativeAutomationRequest {
    val rule = draft.rule
    if (rule.accountId.isEmpty() || rule.accountId !in accountIds) return NativeAutomationRequest.bad(NativeAutomationProblem.MAILBOX)
    val name = rule.name.trim()
    if (name.isEmpty() || name.length > 100) return NativeAutomationRequest.bad(NativeAutomationProblem.NAME)
    val folder = rule.folder.trim()
    if (!folderPattern.matches(folder)) return NativeAutomationRequest.bad(NativeAutomationProblem.FOLDER)
    val filters = listOf(rule.filterFrom, rule.filterSubject, rule.filterBody, rule.filterAttachment).map { it.trim() }
    if (filters.any { it.length > 200 }) return NativeAutomationRequest.bad(NativeAutomationProblem.TEXT_LONG)
    val age = nativeWholeNumber(draft.maxAgeText)
    if (age == null || age !in 1..3650) return NativeAutomationRequest.bad(NativeAutomationProblem.MAX_AGE)
    if (rule.after !in NativeMailChoices.AFTER || rule.consume !in NativeMailChoices.CONSUME || rule.titleFrom !in NativeMailChoices.TITLE_FROM)
        return NativeAutomationRequest.bad(NativeAutomationProblem.CHOICE)
    val moveTo = rule.moveTo.trim()
    if (moveTo.length > 200) return NativeAutomationRequest.bad(NativeAutomationProblem.TEXT_LONG)
    if (rule.after == "move" && !folderPattern.matches(moveTo)) return NativeAutomationRequest.bad(NativeAutomationProblem.MOVE_TO)
    val order = nativeWholeNumber(draft.orderText)
    if (order == null || order !in 0..10000) return NativeAutomationRequest.bad(NativeAutomationProblem.ORDER)
    if (rule.tagIds.size > NativeWorkflowChoices.MAX_TAGS) return NativeAutomationRequest.bad(NativeAutomationProblem.TOO_MANY_TAGS)
    val body = JSONObject().put("account_id", rule.accountId).put("name", name).put("enabled", rule.enabled).put("folder", folder)
        .put("filter_from", filters[0]).put("filter_subject", filters[1]).put("filter_body", filters[2]).put("filter_attachment", filters[3])
        .put("include_inline", rule.includeInline).put("consume", rule.consume).put("order", order).put("max_age_days", age)
        .put("after", rule.after).put("move_to", moveTo).put("title_from", rule.titleFrom)
        .put("tag_ids", JSONArray(rule.tagIds.distinct()))
        .put("correspondent_id", rule.correspondentId.ifEmpty { JSONObject.NULL })
        .put("document_type_id", rule.documentTypeId.ifEmpty { JSONObject.NULL })
    return NativeAutomationRequest.ok(body)
}

internal fun nativeMailAccountPath(id: String) = "/api/mail/accounts/$id"

internal fun nativeMailRulePath(id: String) = "/api/mail/rules/$id"

/** POST /api/mail/oauth/<provider>/start for a provider id the server listed. */
internal fun nativeMailOAuthStartPath(provider: String): String {
    require(provider.matches(Regex("[a-z0-9_-]{1,40}")))
    return "/api/mail/oauth/$provider/start"
}

/** Only an https sign-in page is opened in the browser. */
internal fun nativeOAuthUrlSafe(url: String): Boolean = try {
    val uri = URI(url)
    uri.scheme == "https" && !uri.host.isNullOrBlank()
} catch (_: Exception) {
    false
}

/** POST /api/mail/accounts/<id>/test: folders on success, or the server's reason. */
internal data class NativeMailTestResult(val ok: Boolean, val folders: List<String>, val error: String) {
    companion object {
        fun fromJson(json: JSONObject) = NativeMailTestResult(json.optBoolean("ok"), strings(json.optJSONArray("folders")).take(500),
            json.text("error"))
    }
}

/** Keeps polling after "Check now" until the account reports a new check (or stops checking). */
internal fun nativeMailStillWaiting(waiting: Map<String, String>, accounts: List<NativeMailAccount>): Map<String, String> =
    waiting.filter { (id, before) ->
        val account = accounts.firstOrNull { it.id == id } ?: return@filter false
        account.checking || account.lastCheckedAt == before
    }

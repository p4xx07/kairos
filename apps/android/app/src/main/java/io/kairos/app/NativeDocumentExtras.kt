package io.ripiano.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

// ---- Custom fields (owner only on the server: /api/documents/<id>/custom-fields) ----

/** One of the owner's custom fields with this document's value (null when not set). Booleans become "true"/"false". */
internal data class NativeCustomField(val id: String, val name: String, val kind: String, val value: String?) {
    val supported: Boolean get() = kind in KINDS

    companion object {
        val KINDS = listOf("text", "number", "date", "boolean")

        fun fromJson(json: JSONObject): NativeCustomField? {
            val id = json.text("id")
            val name = json.text("name")
            if (id.isBlank() || name.isBlank()) return null
            val raw = if (json.isNull("value")) null else json.opt("value")
            return NativeCustomField(id, name, json.text("kind"), raw?.toString())
        }

        fun list(json: JSONObject): List<NativeCustomField> = json.optJSONArray("fields")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
        } ?: emptyList()
    }
}

internal enum class NativeFieldProblem { EMPTY, TEXT_LENGTH, NUMBER, NUMBER_RANGE, DATE, BOOLEAN, UNSUPPORTED }

/** A checked draft: [value] is what goes into the request body, or [problem] says why it cannot be sent. */
internal data class NativeFieldCheck(val value: Any?, val problem: NativeFieldProblem?)

private val isoDate = Regex("\\d{4}-\\d{2}-\\d{2}")

/** Mirrors the server's normalize_value so mistakes are caught before a round trip. */
internal fun nativeCheckCustomField(kind: String, draft: String): NativeFieldCheck {
    val text = draft.trim()
    fun bad(problem: NativeFieldProblem) = NativeFieldCheck(null, problem)
    if (kind !in NativeCustomField.KINDS) return bad(NativeFieldProblem.UNSUPPORTED)
    if (text.isEmpty()) return bad(NativeFieldProblem.EMPTY)
    return when (kind) {
        "text" -> if (text.length > 500) bad(NativeFieldProblem.TEXT_LENGTH) else NativeFieldCheck(text, null)
        "number" -> {
            // A phone keyboard may offer a decimal comma; the server expects a dot.
            val typed = if ('.' !in text && text.count { it == ',' } == 1) text.replace(',', '.') else text
            val number = try { BigDecimal(typed) } catch (_: NumberFormatException) { return bad(NativeFieldProblem.NUMBER) }
            val normalized = number.stripTrailingZeros()
            val wholeDigits = normalized.precision() - normalized.scale()
            if (wholeDigits > 18 || normalized.scale() > 6) bad(NativeFieldProblem.NUMBER_RANGE)
            else NativeFieldCheck(typed, null)
        }
        "date" -> {
            val valid = isoDate.matches(text) && runCatching { LocalDate.parse(text) }.isSuccess
            if (valid) NativeFieldCheck(text, null) else bad(NativeFieldProblem.DATE)
        }
        else -> when (text) {
            "true" -> NativeFieldCheck(true, null)
            "false" -> NativeFieldCheck(false, null)
            else -> bad(NativeFieldProblem.BOOLEAN)
        }
    }
}

internal fun nativeCustomFieldPath(documentId: String, fieldId: String) = "/api/documents/$documentId/custom-fields/$fieldId"

/** PUT body: the checked value, or null to clear the field. */
internal fun nativeCustomFieldBody(check: NativeFieldCheck?): JSONObject =
    JSONObject().put("value", check?.value ?: JSONObject.NULL)

/** POST /api/custom-fields body, or null when the name or type is not acceptable. */
internal fun nativeNewFieldBody(name: String, kind: String): JSONObject? {
    val trimmed = name.trim()
    if (trimmed.length !in 1..100 || kind !in NativeCustomField.KINDS) return null
    return JSONObject().put("name", trimmed).put("kind", kind)
}

// ---- Notes ----

/**
 * The owner removes any note; someone with edit access removes only their own. A personal API token does not tell
 * the app its username, so token sessions only offer deletion on documents they own. The server decides in the end.
 */
internal fun nativeCanDeleteNote(access: String, author: String, username: String, usingToken: Boolean): Boolean =
    access == "owner" || (access == "edit" && !usingToken && username.isNotEmpty() && author == username)

// ---- History (/api/documents/<id>/history) ----

/** A change entry. [from]/[to] are null when empty; [list] marks list-valued fields such as tags. */
internal data class NativeHistoryChange(
    val field: String, val name: String, val kind: String,
    val from: List<String>?, val to: List<String>?, val list: Boolean,
) {
    companion object {
        private fun values(raw: Any?): List<String>? = when (raw) {
            null, JSONObject.NULL -> null
            is JSONArray -> (0 until raw.length()).mapNotNull { index -> raw.opt(index)?.takeIf { it != JSONObject.NULL }?.toString() }
            else -> listOf(raw.toString())
        }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }

        fun fromJson(json: JSONObject) = NativeHistoryChange(json.text("field"), json.text("name"), json.text("kind"),
            values(json.opt("from")), values(json.opt("to")), json.opt("from") is JSONArray || json.opt("to") is JSONArray)
    }
}

internal data class NativeHistoryEvent(
    val id: String, val createdAt: String, val action: String,
    val actorKind: String, val actorName: String, val actorUser: String,
    val changes: List<NativeHistoryChange>,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeHistoryEvent? {
            val id = json.text("id")
            if (id.isBlank()) return null
            val actor = json.optJSONObject("actor") ?: JSONObject()
            val array = json.optJSONArray("changes")
            val changes = (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it)?.let(NativeHistoryChange::fromJson) }
            return NativeHistoryEvent(id, json.text("created_at"), json.text("action"), actor.text("kind"),
                actor.text("name"), actor.text("user"), changes)
        }
    }
}

internal data class NativeHistoryPage(val events: List<NativeHistoryEvent>, val nextOffset: Int?) {
    companion object {
        fun fromJson(json: JSONObject): NativeHistoryPage {
            val array = json.optJSONArray("events")
            val events = (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it)?.let(NativeHistoryEvent::fromJson) }
            return NativeHistoryPage(events, if (json.isNull("next_offset") || !json.has("next_offset")) null else json.optInt("next_offset"))
        }
    }
}

/** Tag changes read as "+added, −removed", like the web app. */
internal fun nativeTagChange(from: List<String>?, to: List<String>?): String {
    val before = from.orEmpty()
    val after = to.orEmpty()
    return (after.filter { it !in before }.map { "+$it" } + before.filter { it !in after }.map { "−$it" }).joinToString(", ")
}

// ---- Paper copies (owner only: /api/documents/<id>/copies) ----

internal data class NativePaperCategory(val id: String, val prefix: String, val name: String) {
    companion object {
        fun list(json: JSONObject): List<NativePaperCategory> = json.optJSONArray("categories")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { NativePaperCategory(it.text("id"), it.text("prefix"), it.text("name")) }
                    ?.takeIf { it.prefix.isNotBlank() }
            }
        } ?: emptyList()
    }
}

private fun JSONObject.pathList(key: String): List<String> = optJSONArray(key)?.let { array ->
    (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
} ?: emptyList()

internal data class NativeLocation(
    val id: String, val path: List<String>,
    val name: String = path.lastOrNull().orEmpty(), val stickerCode: String = "", val parentId: String = "",
) {
    val label: String get() = path.joinToString(" / ")
    /** 0 for a top-level place, 1 for a shelf inside it, and so on. */
    val depth: Int get() = (path.size - 1).coerceAtLeast(0)

    companion object {
        fun fromJson(json: JSONObject): NativeLocation? {
            val id = json.text("id")
            if (id.isBlank()) return null
            val path = json.pathList("path")
            return NativeLocation(id, path, json.text("name").ifBlank { path.lastOrNull().orEmpty() }, json.text("sticker_code"),
                json.text("parent_id"))
        }

        /** Sorted by full path, as the web app lists them. */
        fun list(json: JSONObject): List<NativeLocation> = (json.optJSONArray("locations")?.let { array ->
            (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(::fromJson) }
        } ?: emptyList()).sortedBy { it.label.lowercase(Locale.ROOT) }
    }
}

internal data class NativePaperCopy(
    val id: String, val stickerCode: String, val categoryPrefix: String, val categoryName: String,
    val locationId: String, val locationPath: List<String>, val missingAt: String, val reservedAt: String,
    val documentId: String = "",
) {
    val reserved: Boolean get() = reservedAt.isNotBlank()
    val missing: Boolean get() = missingAt.isNotBlank()

    companion object {
        fun fromJson(json: JSONObject): NativePaperCopy? {
            val id = json.text("id")
            val code = json.text("sticker_code")
            if (id.isBlank() || code.isBlank()) return null
            return NativePaperCopy(id, code, json.text("category_prefix"), json.text("category_name"), json.text("location_id"),
                json.pathList("location_path"), json.text("missing_at"), json.text("reserved_at"), json.text("document_id"))
        }

        fun list(json: JSONObject): List<NativePaperCopy> = json.optJSONArray("copies")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
        } ?: emptyList()
    }
}

internal data class NativePaperSuggestion(val prefix: String, val tag: String = "", val ambiguous: Boolean = false)

private val topicAliases = mapOf(
    "health" to "MED", "salute" to "MED", "medicina" to "MED", "medico" to "MED", "referti" to "MED",
    "house" to "HOM", "casa" to "HOM", "abitazione" to "HOM",
    "finances" to "FIN", "taxes" to "FIN", "finanza" to "FIN", "finanze" to "FIN", "tasse" to "FIN", "fisco" to "FIN",
    "finanze e tasse" to "FIN",
    "vehicle" to "AUT", "vehicles" to "AUT", "car" to "AUT", "veicoli" to "AUT", "automobile" to "AUT",
    "identity" to "PER", "identita" to "PER", "personale" to "PER",
    "events" to "EVT", "travel" to "EVT", "eventi" to "EVT", "viaggi" to "EVT", "concerts" to "EVT", "concerti" to "EVT",
    "eventi e viaggi" to "EVT",
)

private fun topicKey(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "").trim().lowercase(Locale.ROOT)

/** Port of the web app's paperCategorySuggestion.ts: suggest only when one attached tag (or a parent) names one topic. */
internal fun nativePaperSuggestion(
    attached: List<NativeFilingItem>, copies: List<NativePaperCopy>,
    categories: List<NativePaperCategory>, available: List<NativeFilingItem>,
): NativePaperSuggestion {
    val prefixes = categories.map { it.prefix }.toSet()
    val existing = copies.firstOrNull()?.categoryPrefix.orEmpty()
    if (existing.isNotEmpty() && existing in prefixes) return NativePaperSuggestion(existing)
    val byId = available.associateBy { it.id }
    val byName = categories.groupBy({ topicKey(it.name) }, { it.prefix })
    val matches = linkedMapOf<String, String>()
    for (entry in attached) {
        var current: NativeFilingItem? = byId[entry.id] ?: NativeFilingItem(entry.id, entry.name)
        val visited = mutableSetOf<String>()
        while (current != null && visited.add(current.id)) {
            val name = topicKey(current.name)
            for (prefix in byName[name].orEmpty() + listOfNotNull(topicAliases[name])) {
                if (prefix != "VAR" && prefix in prefixes) matches[prefix] = current.name
            }
            current = current.parentId.takeIf { it.isNotEmpty() }?.let { byId[it] }
        }
    }
    if (matches.size == 1) return matches.entries.first().let { NativePaperSuggestion(it.key, it.value) }
    // Tags from two or more paper areas: propose Other and ask the person to choose.
    return NativePaperSuggestion("VAR", ambiguous = matches.size > 1)
}

/** The server's location path rule: 1–12 names of 1–100 characters separated by "/", at most 1200 characters. */
internal fun nativeLocationPathValid(value: String): Boolean {
    if (value.length > 1200) return false
    val parts = value.trim().trim('/').split('/').map { it.trim() }
    return parts.size in 1..12 && parts.all { it.length in 1..100 }
}

/** POST /api/documents/<id>/copies body for "Keep paper copy", or null when a typed path is not valid. */
internal fun nativeKeepCopyBody(categoryPrefix: String, locationId: String, typedPath: String): JSONObject? {
    val path = typedPath.trim()
    if (path.isNotEmpty() && !nativeLocationPathValid(path)) return null
    val body = JSONObject().put("category_prefix", categoryPrefix.ifBlank { "VAR" }).put("reserve_only", false)
    if (path.isNotEmpty()) body.put("location_id", JSONObject.NULL).put("location_path", path)
    else body.put("location_id", locationId.ifBlank { null } ?: JSONObject.NULL)
    return body
}

internal fun nativeCopyStatusBody(missing: Boolean): JSONObject = JSONObject().put("missing", missing)

/** A clear message for a failed request: the server's own wording, a 403 explanation, or the fallback. */
internal fun nativeRequestError(error: Throwable, fallback: String, forbidden: String): String {
    val api = error as? NativeApiException ?: return fallback
    val message = api.message?.takeIf { it.isNotBlank() }
    return if (api.status == 403) message ?: forbidden else message ?: fallback
}

// ---- State and requests ----

/** Per-document state for custom details, history, paper copies and note deletion. Replaced on every document open. */
internal class NativeExtrasState(val documentId: String = "") {
    var fields by mutableStateOf<List<NativeCustomField>>(emptyList())
    var fieldDrafts by mutableStateOf<Map<String, String>>(emptyMap())
    var fieldProblems by mutableStateOf<Map<String, NativeFieldProblem>>(emptyMap())
    var shownFieldIds by mutableStateOf<Set<String>>(emptySet())
    var fieldsLoaded by mutableStateOf(false)
    var fieldsLoading by mutableStateOf(false)
    var fieldsBusy by mutableStateOf(false)
    var fieldsError by mutableStateOf("")
    var fieldPickerOpen by mutableStateOf(false)
    var newFieldName by mutableStateOf("")
    var newFieldKind by mutableStateOf("text")
    var newFieldError by mutableStateOf("")

    var history by mutableStateOf<List<NativeHistoryEvent>>(emptyList())
    var historyNextOffset by mutableStateOf<Int?>(null)
    var historyLoaded by mutableStateOf(false)
    var historyLoading by mutableStateOf(false)
    var historyError by mutableStateOf("")

    var confirmDeleteNote by mutableStateOf<NativeNote?>(null)
    var noteDeleting by mutableStateOf(false)

    var copies by mutableStateOf<List<NativePaperCopy>>(emptyList())
    var categories by mutableStateOf<List<NativePaperCategory>>(emptyList())
    var locations by mutableStateOf<List<NativeLocation>>(emptyList())
    var paperLoaded by mutableStateOf(false)
    var paperLoading by mutableStateOf(false)
    var paperBusy by mutableStateOf(false)
    var paperError by mutableStateOf("")
    var paperFormOpen by mutableStateOf(false)
    var paperCategory by mutableStateOf("")
    var paperCategoryTouched by mutableStateOf(false)
    var paperLocationId by mutableStateOf("")
    var paperLocationPath by mutableStateOf("")
    var paperLocationPicker by mutableStateOf(false)

    var paymentBusy by mutableStateOf(false)
    var paymentError by mutableStateOf("")

    val email = NativeEmailDocState()
    val sharing = NativeSharingState()
    val pages = NativePagesState()
    val links = NativeLinksState()
    val copyActions = NativeCopyActionsState()
}

/**
 * Requests for the extra document sections. Each response checks that [NativeState.extras] is still the object it
 * started with; opening another document, going back, or switching account replaces it, so late answers are dropped.
 */
internal class NativeDocumentExtras(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    private val reloadNotes: () -> Unit,
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) =
        nativeRequestError(error, text(fallback), text(R.string.extras_forbidden))

    private fun ownerExtras(): NativeExtrasState? {
        val extras = state.extras
        val document = state.document ?: return null
        return extras.takeIf { document.id == it.documentId && document.access == "owner" }
    }

    fun onTab(tab: String) {
        val extras = state.extras
        when (tab) {
            "fields" -> if (!extras.fieldsLoaded && !extras.fieldsLoading) loadFields()
            "history" -> if (!extras.historyLoaded && !extras.historyLoading) loadHistory(0)
            "paper" -> if (!extras.paperLoaded && !extras.paperLoading) loadPaper()
        }
    }

    fun canDeleteNote(note: NativeNote): Boolean {
        val document = state.document ?: return false
        return nativeCanDeleteNote(document.access, note.author, state.accountName, api.hasToken)
    }

    // Custom details

    fun loadFields() {
        val extras = ownerExtras() ?: return
        extras.fieldsLoading = true
        extras.fieldsError = ""
        api.async({ NativeCustomField.list(api.request("/api/documents/${extras.documentId}/custom-fields")) }) { result ->
            if (state.extras !== extras) return@async
            extras.fieldsLoading = false
            result.onSuccess { fields ->
                extras.fields = fields
                extras.fieldDrafts = fields.associate { it.id to it.value.orEmpty() }
                extras.fieldProblems = emptyMap()
                extras.fieldsLoaded = true
            }.onFailure { extras.fieldsError = failure(it, R.string.custom_fields_load_failed) }
        }
    }

    fun setDraft(field: NativeCustomField, value: String) {
        val extras = state.extras
        extras.fieldDrafts = extras.fieldDrafts + (field.id to value)
        extras.fieldProblems = extras.fieldProblems - field.id
    }

    fun showField(field: NativeCustomField) {
        val extras = state.extras
        extras.shownFieldIds = extras.shownFieldIds + field.id
        extras.fieldPickerOpen = false
    }

    fun saveField(field: NativeCustomField, clear: Boolean) {
        val extras = ownerExtras() ?: return
        if (extras.fieldsBusy) return
        val check = if (clear) null else nativeCheckCustomField(field.kind, extras.fieldDrafts[field.id].orEmpty())
        if (check?.problem != null) {
            extras.fieldProblems = extras.fieldProblems + (field.id to check.problem)
            return
        }
        extras.fieldsBusy = true
        extras.fieldsError = ""
        state.error = ""
        api.async({ api.request(nativeCustomFieldPath(extras.documentId, field.id), "PUT", nativeCustomFieldBody(check)) }) { result ->
            if (state.extras !== extras) return@async
            extras.fieldsBusy = false
            result.onSuccess {
                state.notice = text(if (clear) R.string.custom_field_cleared else R.string.custom_field_saved, field.name)
                extras.shownFieldIds = extras.shownFieldIds - field.id
                loadFields()
                if (extras.historyLoaded) loadHistory(0)
            }.onFailure { extras.fieldsError = failure(it, R.string.custom_field_save_failed) }
        }
    }

    fun createField() {
        val extras = ownerExtras() ?: return
        if (extras.fieldsBusy) return
        val body = nativeNewFieldBody(extras.newFieldName, extras.newFieldKind)
        if (body == null) {
            extras.newFieldError = text(R.string.custom_field_invalid_name)
            return
        }
        extras.fieldsBusy = true
        extras.newFieldError = ""
        api.async({ NativeCustomField.fromJson(api.request("/api/custom-fields", "POST", body)) }) { result ->
            if (state.extras !== extras) return@async
            extras.fieldsBusy = false
            result.onSuccess { created ->
                extras.newFieldName = ""
                if (created != null) extras.shownFieldIds = extras.shownFieldIds + created.id
                state.notice = text(R.string.custom_field_created)
                loadFields()
            }.onFailure { extras.newFieldError = failure(it, R.string.custom_field_create_failed) }
        }
    }

    // History

    fun loadHistory(offset: Int) {
        val extras = state.extras
        if (extras.documentId.isEmpty() || state.document?.id != extras.documentId || offset < 0) return
        if (offset > 0 && (extras.historyLoading || extras.historyNextOffset != offset)) return
        extras.historyLoading = true
        extras.historyError = ""
        val suffix = if (offset > 0) "?offset=$offset" else ""
        api.async({ NativeHistoryPage.fromJson(api.request("/api/documents/${extras.documentId}/history$suffix")) }) { result ->
            if (state.extras !== extras) return@async
            extras.historyLoading = false
            result.onSuccess { page ->
                extras.history = if (offset == 0) page.events else (extras.history + page.events).distinctBy { it.id }
                extras.historyNextOffset = page.nextOffset
                extras.historyLoaded = true
            }.onFailure { extras.historyError = failure(it, R.string.history_load_failed) }
        }
    }

    // Notes

    fun deleteNote(note: NativeNote) {
        val extras = state.extras
        val document = state.document ?: return
        if (extras.noteDeleting || document.id != extras.documentId || !canDeleteNote(note)) return
        extras.noteDeleting = true
        state.notesError = ""
        api.async({ api.request("/api/documents/${document.id}/notes/${note.id}", "DELETE") }) { result ->
            if (state.extras !== extras) return@async
            extras.noteDeleting = false
            extras.confirmDeleteNote = null
            result.onSuccess {
                state.notes = state.notes.filter { it.id != note.id }
                state.notice = text(R.string.note_deleted)
                reloadNotes()
            }.onFailure { state.notesError = failure(it, R.string.note_delete_failed) }
        }
    }

    // Paper copies

    fun loadPaper() {
        val extras = ownerExtras() ?: return
        extras.paperLoading = true
        extras.paperError = ""
        api.async({
            Triple(NativePaperCopy.list(api.request("/api/documents/${extras.documentId}/copies")),
                NativePaperCategory.list(api.request("/api/paper-categories")),
                NativeLocation.list(api.request("/api/locations")))
        }) { result ->
            if (state.extras !== extras) return@async
            extras.paperLoading = false
            result.onSuccess { (copies, categories, locations) ->
                extras.copies = copies
                extras.categories = categories
                extras.locations = locations
                extras.paperLoaded = true
                if (extras.paperLocationId.isNotEmpty() && locations.none { it.id == extras.paperLocationId })
                    extras.paperLocationId = ""
            }.onFailure { extras.paperError = failure(it, R.string.paper_load_failed) }
        }
    }

    fun keepPaperCopy(categoryPrefix: String) {
        val extras = ownerExtras() ?: return
        if (extras.paperBusy || !extras.paperLoaded || extras.categories.isEmpty()) return
        val body = nativeKeepCopyBody(categoryPrefix, extras.paperLocationId, extras.paperLocationPath)
        if (body == null) {
            extras.paperError = text(R.string.paper_location_path_invalid)
            return
        }
        val usingReserved = extras.copies.any { it.reserved }
        extras.paperBusy = true
        extras.paperError = ""
        api.async({ NativePaperCopy.fromJson(api.request("/api/documents/${extras.documentId}/copies", "POST", body)) }) { result ->
            if (state.extras !== extras) return@async
            extras.paperBusy = false
            result.onSuccess { created ->
                val code = created?.stickerCode.orEmpty()
                val path = created?.locationPath.orEmpty().joinToString(" / ")
                state.notice = when {
                    usingReserved -> text(R.string.paper_reserved_used, code)
                    path.isNotEmpty() -> text(R.string.paper_created_at, code, path)
                    else -> text(R.string.paper_created, code)
                }
                extras.paperLocationId = ""
                extras.paperLocationPath = ""
                extras.paperFormOpen = false
                loadPaper()
            }.onFailure { extras.paperError = failure(it, R.string.paper_create_failed) }
        }
    }

    fun setMissing(copy: NativePaperCopy, missing: Boolean) {
        val extras = ownerExtras() ?: return
        if (extras.paperBusy || copy.reserved || copy.missing == missing) return
        extras.paperBusy = true
        extras.paperError = ""
        api.async({ api.request("/api/copies/${copy.id}/status", "PATCH", nativeCopyStatusBody(missing)) }) { result ->
            if (state.extras !== extras) return@async
            extras.paperBusy = false
            result.onSuccess {
                state.notice = text(if (missing) R.string.paper_marked_missing else R.string.paper_marked_found, copy.stickerCode)
                loadPaper()
            }.onFailure { extras.paperError = failure(it, R.string.paper_status_failed) }
        }
    }
}

package io.ripiano.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.CancellationException
import java.time.LocalDate
import java.time.ZoneOffset

// ---- Search by meaning (/api/semantic-search/available) ----

/**
 * Whether a Library search also finds documents with a similar meaning. Mirrors the server: meaning search is
 * available, the text has at least 3 characters and no field terms (tag:, sender:…), and the order is relevance
 * (the default order while searching).
 */
internal fun nativeMeaningSearch(available: Boolean, query: String, sort: String): Boolean =
    available && query.trim().length >= 3 && !Regex("\\b\\w+:").containsMatchIn(query) && (sort.isEmpty() || sort == "relevance")

// ---- Shared with me (/api/shared-filing → view=shared filters) ----

/** One shared filter: a saved search, tag, sender, or type someone shared. [params] go on the shared list request. */
internal data class NativeSharedChip(
    val key: String, val kind: String, val label: String, val owner: String, val params: List<Pair<String, String>>,
)

/** Chips in the PWA's order: saved searches, then tags, senders, and types. Entries without an id or name are left out. */
internal fun nativeSharedChips(json: JSONObject): List<NativeSharedChip> {
    fun items(key: String): List<JSONObject> = json.optJSONArray(key).objects().filter {
        nativeIsUuid(it.text("id")) && it.text("name").isNotBlank()
    }
    fun owner(item: JSONObject) = item.optJSONObject("owner")?.text("name").orEmpty()
    val views = items("saved_views").map { item ->
        val params = listOf("q" to "query", "tag_id" to "tag_id", "correspondent_id" to "correspondent_id",
            "document_type_id" to "document_type_id", "date_from" to "date_from", "date_to" to "date_to")
            .mapNotNull { (param, field) -> item.text(field).trim().takeIf { it.isNotEmpty() }?.let { param to it } }
        NativeSharedChip("v${item.text("id")}", "saved_view", item.text("name").trim(), owner(item), params)
    }
    fun simple(key: String, kind: String, param: String, prefix: String) = items(key).map { item ->
        NativeSharedChip("$prefix${item.text("id")}", kind, item.text("name").trim(), owner(item), listOf(param to item.text("id")))
    }
    return views + simple("tags", "tag", "tag_id", "t") + simple("correspondents", "correspondent", "correspondent_id", "c") +
        simple("document_types", "document_type", "document_type_id", "d")
}

/** The Shared with me list: the chip's filters plus the typed words (added to a shared search's own text, as in the PWA). */
internal fun nativeSharedListPath(search: String, cursor: String, chip: NativeSharedChip?): String {
    fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    val params = mutableListOf("view=shared")
    val chipQuery = chip?.params?.firstOrNull { it.first == "q" }?.second.orEmpty()
    val query = listOf(chipQuery, search.trim()).filter { it.isNotEmpty() }.joinToString(" ").take(200)
    if (query.isNotEmpty()) params += "q=${encode(query)}"
    chip?.params?.filter { it.first != "q" }?.forEach { (key, value) -> params += "$key=${encode(value)}" }
    if (cursor.isNotEmpty()) params += "cursor=${encode(cursor)}"
    return "/api/documents?${params.joinToString("&")}"
}

// ---- Inbox and Needs action item actions ----

internal enum class NativeWorkAction { RETRY_OCR, MARK_CHECKED, KEEP_BOTH, TRASH_COPY, MARK_DONE }

/** What the PWA offers on a row: Inbox (view "exceptions") or Needs action (view "actions"); owner documents only. */
internal fun nativeWorkActions(document: NativeDocument, view: String): List<NativeWorkAction> {
    if (document.access != "owner" || document.trashedAt.isNotBlank()) return emptyList()
    return when (view) {
        "exceptions" -> buildList {
            if (document.status == "failed") add(NativeWorkAction.RETRY_OCR)
            if (document.status != "failed" && document.openWarning) add(NativeWorkAction.MARK_CHECKED)
            if (document.openCopy) add(NativeWorkAction.KEEP_BOTH)
            if (document.openCopy && document.settled) add(NativeWorkAction.TRASH_COPY)
        }
        "actions" -> if (document.actionStatus == "open") listOf(NativeWorkAction.MARK_DONE) else emptyList()
        else -> emptyList()
    }
}

internal data class NativeWorkRequest(val path: String, val method: String, val body: JSONObject?)

internal fun nativeWorkRequest(action: NativeWorkAction, documentId: String): NativeWorkRequest {
    require(nativeIsUuid(documentId)) { "Invalid document" }
    val base = "/api/documents/$documentId"
    return when (action) {
        NativeWorkAction.RETRY_OCR -> NativeWorkRequest("$base/retry", "POST", null)
        NativeWorkAction.TRASH_COPY -> NativeWorkRequest("$base/trash", "POST", null)
        NativeWorkAction.MARK_CHECKED -> NativeWorkRequest(base, "PATCH", JSONObject().put("processing_warning_reviewed", true))
        NativeWorkAction.KEEP_BOTH -> NativeWorkRequest(base, "PATCH", JSONObject().put("duplicate_reviewed", true))
        NativeWorkAction.MARK_DONE -> NativeWorkRequest(base, "PATCH", JSONObject().put("action_status", "done"))
    }
}

// ---- Inbox: resolve all exact copies ----

/** One page of the Inbox (view "exceptions"), as the PWA pages it. */
internal fun nativeExceptionsPath(cursor: String): String =
    "/api/documents?view=exceptions" + if (cursor.isEmpty()) "" else "&cursor=${URLEncoder.encode(cursor, "UTF-8")}"

/**
 * "Resolve all exact copies": reads the Inbox pages and moves the resolvable copies to Trash in batches. [stillHere]
 * is checked before every request; once it is false nothing more is sent ([CancellationException]). Returns the count.
 */
internal fun nativeResolveAllCopies(request: (String, String, JSONObject?) -> JSONObject, stillHere: () -> Boolean): Int {
    val ids = mutableListOf<String>()
    var cursor = ""
    for (page in 0 until NATIVE_RESOLVE_MAX_PAGES) {
        if (!stillHere()) throw CancellationException("account changed")
        val result = NativePage.fromJson(request(nativeExceptionsPath(cursor), "GET", null))
        ids += nativeResolvableCopies(result.documents)
        cursor = result.nextCursor
        if (cursor.isEmpty()) break
    }
    nativeResolveBatches(ids).forEach {
        if (!stillHere()) throw CancellationException("account changed")
        request("/api/documents/bulk-trash", "POST", it)
    }
    return ids.distinct().size
}

/** The most Inbox pages read for "resolve all" (the PWA's limit). */
internal const val NATIVE_RESOLVE_MAX_PAGES = 50

/** Exact copies nobody reviewed that OCR has finished with: the ones "resolve all" moves to Trash. Owner documents only. */
internal fun nativeResolvableCopies(documents: List<NativeDocument>): List<String> = documents
    .filter { it.access == "owner" && it.trashedAt.isBlank() && it.openCopy && it.settled && nativeIsUuid(it.id) }
    .map { it.id }.distinct()

/**
 * The server and account a multi-request action started for. Each later request first checks [matches], so a
 * switch of account or server in the middle never reads or trashes the other account's documents.
 */
internal data class NativeAccountGuard(val origin: String, val account: String) {
    fun matches(origin: String, account: String): Boolean =
        this.origin.isNotEmpty() && this.account.isNotEmpty() && this.origin == origin && this.account == account
}

/** The bulk Trash requests for [ids], 100 documents each (the server's bulk limit, as in the PWA). */
internal fun nativeResolveBatches(ids: List<String>): List<JSONObject> = ids.distinct().chunked(100).map { chunk ->
    JSONObject().put("action", "trash").put("document_ids", JSONArray(chunk))
}

/** All-day calendar events use UTC midnight; null when [dueDate] is not a YYYY-MM-DD date. */
internal fun nativeAllDayStart(dueDate: String): Long? = if (!nativeIsIsoDate(dueDate)) null else
    LocalDate.parse(dueDate).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

// ---- Search tips ----

/** Field words the server understands; Italian names work too (mirrors search_syntax). */
internal val NATIVE_SEARCH_FIELDS = listOf("tag:", "sender:", "type:", "date:", "added:", "title:", "text:", "note:",
    "sticker:", "is:untagged", "is:tagged")

private fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

// ---- State ----

/** Rename, update, or share one saved search. [mode] is "rename", "update", or "share". */
internal class NativeSavedViewEdit(val view: NativeSavedView, val mode: String) {
    var name by mutableStateOf(view.name)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var grants by mutableStateOf<List<NativeAccessGrant>>(emptyList())
    var targets by mutableStateOf<List<NativeShareTarget>>(emptyList())
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var target by mutableStateOf("")
    var level by mutableStateOf("view")
    var confirmRemove by mutableStateOf<NativeAccessGrant?>(null)
}

/** Account-scoped Library extras; a new instance on account change drops every late answer. */
internal class NativeLibraryWorkState {
    var semanticChecked by mutableStateOf(false)
    var semanticAvailable by mutableStateOf(false)
    var suggestion by mutableStateOf("")
    var tipsOpen by mutableStateOf(false)
    var sharedChips by mutableStateOf<List<NativeSharedChip>>(emptyList())
    var sharedChipsLoaded by mutableStateOf(false)
    var sharedChip by mutableStateOf<NativeSharedChip?>(null)
    var busyId by mutableStateOf("")
    var confirmResolve by mutableStateOf(false)
    var resolving by mutableStateOf(false)
    var edit by mutableStateOf<NativeSavedViewEdit?>(null)
}

internal class NativeLibraryWork(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    private val showList: (String) -> Unit,
    private val reloadList: (String) -> Unit,
    private val reloadSavedViews: () -> Unit,
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) = nativeAccountError(error, api.hasToken, text(fallback),
        text(R.string.sharing_sign_in_directly), text(R.string.extras_forbidden))

    /** Asks once per account whether search by meaning is on. */
    fun checkSemantic() {
        val work = state.libraryWork
        if (work.semanticChecked) return
        work.semanticChecked = true
        api.async({ api.request("/api/semantic-search/available").optBoolean("enabled") }) { result ->
            if (state.libraryWork !== work) return@async
            work.semanticAvailable = result.getOrDefault(false)
        }
    }

    fun loadSharedChips() {
        val work = state.libraryWork
        api.async({ nativeSharedChips(api.request("/api/shared-filing")) }) { result ->
            if (state.libraryWork !== work) return@async
            work.sharedChipsLoaded = true
            // Without the list the shared view still works; it just has no filters to offer.
            work.sharedChips = result.getOrDefault(emptyList())
            if (work.sharedChip != null && work.sharedChips.none { it.key == work.sharedChip?.key }) {
                work.sharedChip = null
                if (state.view == "shared" && state.screen == "list") showList("shared")
            }
        }
    }

    fun chooseChip(chip: NativeSharedChip) {
        val work = state.libraryWork
        work.sharedChip = if (work.sharedChip?.key == chip.key) null else chip
        showList("shared")
    }

    fun useSuggestion() {
        val suggestion = state.libraryWork.suggestion
        if (suggestion.isBlank()) return
        state.search = suggestion
        showList(state.view)
    }

    fun run(document: NativeDocument, action: NativeWorkAction) {
        val work = state.libraryWork
        val view = state.view
        if (work.busyId.isNotEmpty() || action !in nativeWorkActions(document, view)) return
        val request = nativeWorkRequest(action, document.id)
        work.busyId = document.id
        state.error = ""
        state.notice = ""
        api.async({ api.request(request.path, request.method, request.body) }) { result ->
            if (state.libraryWork !== work) return@async
            work.busyId = ""
            result.onSuccess {
                state.notice = when (action) {
                    NativeWorkAction.RETRY_OCR -> text(R.string.daily_ocr_restarted)
                    NativeWorkAction.MARK_CHECKED -> text(R.string.daily_warning_checked, document.title)
                    NativeWorkAction.KEEP_BOTH -> text(R.string.daily_copy_kept)
                    NativeWorkAction.TRASH_COPY -> text(R.string.daily_copy_trashed, document.title)
                    NativeWorkAction.MARK_DONE -> text(R.string.daily_done, document.title)
                }
                if (state.screen == "list" && state.view == view) reloadList(view)
            }.onFailure { state.error = it.message?.ifBlank { null } ?: text(R.string.daily_action_failed) }
        }
    }

    /** Keeps every original and moves every exact copy in the Inbox (all pages) to Trash, as the PWA does. */
    fun resolveAllCopies() {
        val work = state.libraryWork
        if (work.resolving || work.busyId.isNotEmpty()) return
        work.resolving = true
        state.error = ""
        state.notice = ""
        val guard = NativeAccountGuard(api.origin, state.accountName)
        val identity = api.accountIdentity()
        // Checked before every request: the account generation (this work state) and the server and account names.
        // The requests are also bound to this exact server and credential, so a token swapped in meanwhile is refused.
        fun stillHere() = state.libraryWork === work && guard.matches(api.origin, state.accountName)
        api.async({ api.forAccount(identity) { nativeResolveAllCopies(api::request) { stillHere() } } }) { result ->
            if (!stillHere()) return@async
            work.resolving = false
            val error = result.exceptionOrNull()
            // Another account was connected meanwhile: stop quietly, nothing was sent with it.
            if (error is NativeAccountChangedException || error is CancellationException || api.accountIdentity() != identity) return@async
            result.onSuccess { count ->
                work.confirmResolve = false
                // Reload only on success: loading the list clears state.error, which would hide a failure.
                if (state.screen == "list" && state.view == "exceptions") reloadList("exceptions")
                state.notice = context.resources.getQuantityString(R.plurals.daily_copies_trashed, count, count)
            }.onFailure { state.error = failure(it, R.string.daily_resolve_failed) }
        }
    }

    /** Opens the calendar app with an all-day event on the due date; nothing is stored by Ripiano. */
    fun addToCalendar(document: NativeDocument) {
        val start = nativeAllDayStart(document.actionDueDate) ?: return
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, document.title)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 24L * 60 * 60 * 1000)
        if (document.actionNote.isNotBlank()) intent.putExtra(CalendarContract.Events.DESCRIPTION, document.actionNote.take(1000))
        try { context.startActivity(intent) } catch (_: ActivityNotFoundException) { state.error = text(R.string.daily_no_calendar) }
    }

    // ---- Saved search changes ----

    fun openEdit(view: NativeSavedView, mode: String) {
        if (mode == "share" && !view.owned) return
        if (mode == "update" && !view.owned) return
        if (mode == "rename" && !view.canRename) return
        val edit = NativeSavedViewEdit(view, mode)
        state.libraryWork.edit = edit
        if (mode == "share") loadGrants(edit)
    }

    fun closeEdit() { state.libraryWork.edit = null }

    private fun current(edit: NativeSavedViewEdit) = state.libraryWork.edit === edit

    fun rename() {
        val edit = state.libraryWork.edit ?: return
        if (edit.busy) return
        val (path, body) = nativeSavedViewRename(edit.view, edit.name) ?: run {
            edit.error = text(R.string.saved_view_invalid)
            return
        }
        edit.busy = true
        edit.error = ""
        api.async({ api.request(path, "PATCH", body) }) { result ->
            if (!current(edit)) return@async
            edit.busy = false
            result.onSuccess {
                state.notice = text(R.string.saved_view_renamed, edit.name.trim())
                closeEdit()
                reloadSavedViews()
            }.onFailure { edit.error = it.message?.ifBlank { null } ?: text(R.string.saved_view_save_failed) }
        }
    }

    fun update() {
        val edit = state.libraryWork.edit ?: return
        if (edit.busy) return
        val body = nativeSavedViewUpdate(edit.view, state.appliedSearch, state.libraryFilters) ?: run {
            edit.error = text(R.string.saved_view_invalid)
            return
        }
        edit.busy = true
        edit.error = ""
        api.async({ api.request(nativeSavedViewPath(edit.view), "PATCH", body) }) { result ->
            if (!current(edit)) return@async
            edit.busy = false
            result.onSuccess {
                state.notice = text(R.string.saved_view_updated, edit.view.name)
                closeEdit()
                reloadSavedViews()
            }.onFailure { edit.error = it.message?.ifBlank { null } ?: text(R.string.saved_view_save_failed) }
        }
    }

    fun loadGrants(edit: NativeSavedViewEdit) {
        if (api.hasToken) {
            // Tokens cannot reach /api/object-access or /api/people; say so instead of failing.
            edit.error = text(R.string.sharing_sign_in_directly)
            return
        }
        if (edit.loading) return
        edit.loading = true
        edit.error = ""
        api.async({
            NativeAccessGrant.list(api.request(nativeSavedViewAccessPath(edit.view))) to
                nativeShareTargets(api.request("/api/people"), state.accountName)
        }) { result ->
            if (!current(edit)) return@async
            edit.loading = false
            result.onSuccess { (grants, targets) ->
                edit.grants = grants
                edit.targets = targets
                edit.loaded = true
            }.onFailure { edit.error = failure(it, R.string.saved_view_share_load_failed) }
        }
    }

    private fun changeGrant(path: String, method: String, body: JSONObject?, notice: String) {
        val edit = state.libraryWork.edit ?: return
        if (edit.busy || api.hasToken) return
        edit.busy = true
        edit.error = ""
        edit.notice = ""
        api.async({
            api.request(path, method, body)
            NativeAccessGrant.list(api.request(nativeSavedViewAccessPath(edit.view)))
        }) { result ->
            if (!current(edit)) return@async
            edit.busy = false
            result.onSuccess { grants ->
                edit.grants = grants
                edit.target = ""
                edit.notice = notice
            }.onFailure { edit.error = failure(it, R.string.sharing_change_failed) }
        }
    }

    fun addGrant() {
        val edit = state.libraryWork.edit ?: return
        val target = edit.targets.firstOrNull { it.key == edit.target } ?: return
        val body = nativeGrantBody(target, edit.level) ?: return
        val notice = text(if (edit.level == "edit") R.string.saved_view_shared_edit else R.string.saved_view_shared_view, target.label)
        changeGrant(nativeSavedViewAccessPath(edit.view), "POST", body, notice)
    }

    fun setLevel(grant: NativeAccessGrant, level: String) {
        val edit = state.libraryWork.edit ?: return
        if (grant.level == level) return
        val body = nativeGrantLevelBody(level) ?: return
        val label = text(if (level == "edit") R.string.saved_view_level_edit else R.string.sharing_can_view)
        changeGrant(nativeSavedViewAccessPath(edit.view, grant.id), "PATCH", body, text(R.string.sharing_level_changed, grant.name, label))
    }

    fun removeGrant(grant: NativeAccessGrant) {
        val edit = state.libraryWork.edit ?: return
        edit.confirmRemove = null
        changeGrant(nativeSavedViewAccessPath(edit.view, grant.id), "DELETE", null, text(R.string.saved_view_unshared, grant.name))
    }
}

/** The example date in the search tips (outside the strings so the text keeps plain hyphens, as typed in a search). */
internal const val NATIVE_SEARCH_DATE_EXAMPLE = "2026-04-15"

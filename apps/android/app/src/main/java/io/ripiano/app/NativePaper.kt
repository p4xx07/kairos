package io.ripiano.app

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// ---- Validation and request bodies (mirroring services/api/archive/physical_views.py) ----

internal enum class NativePaperProblem { NAME, PATH, DUPLICATE, PARENT, PREFIX, PREFIX_TAKEN, CATEGORY_NAME, UNCHANGED, MISSING, RESERVED }

/** A checked request: [body] to send, or [problem] saying why it cannot be sent. */
internal data class NativePaperRequest(val body: JSONObject?, val problem: NativePaperProblem?) {
    companion object {
        fun ok(body: JSONObject) = NativePaperRequest(body, null)
        fun bad(problem: NativePaperProblem) = NativePaperRequest(null, problem)
    }
}

private fun sameName(a: String, b: String) = a.trim().lowercase(Locale.ROOT) == b.trim().lowercase(Locale.ROOT)

/** Locations in tree order: each place followed by what it contains, siblings by name. */
internal fun nativeLocationTree(locations: List<NativeLocation>): List<NativeLocation> {
    val comparator = Comparator<NativeLocation> { a, b ->
        for (i in 0 until minOf(a.path.size, b.path.size)) {
            val compared = a.path[i].lowercase(Locale.ROOT).compareTo(b.path[i].lowercase(Locale.ROOT))
            if (compared != 0) return@Comparator compared
        }
        a.path.size.compareTo(b.path.size)
    }
    return locations.sortedWith(comparator)
}

/** [id] and every location inside it; a broken or looping parent chain stops safely. */
internal fun nativeLocationBranch(locations: List<NativeLocation>, id: String): Set<String> {
    val children = locations.groupBy({ it.parentId }, { it.id })
    val result = mutableSetOf<String>()
    val pending = ArrayDeque(listOf(id))
    while (pending.isNotEmpty()) {
        val current = pending.removeFirst()
        if (result.add(current)) pending.addAll(children[current].orEmpty())
    }
    return result
}

/** Where a location may move: anywhere except itself or a place it contains. */
internal fun nativeLocationMoveTargets(locations: List<NativeLocation>, id: String): List<NativeLocation> {
    val branch = nativeLocationBranch(locations, id)
    return nativeLocationTree(locations).filter { it.id !in branch }
}

internal fun nativeLocationHasChildren(locations: List<NativeLocation>, id: String) = locations.any { it.parentId == id }

/**
 * POST /api/locations body. A name with "/" creates every missing level ({"path"}); a plain name must not already
 * exist inside the chosen parent ({"name"}). [parentId] empty means top level.
 */
internal fun nativeNewLocationRequest(raw: String, parentId: String, locations: List<NativeLocation>): NativePaperRequest {
    val text = raw.trim()
    val parent: Any = parentId.ifBlank { null } ?: JSONObject.NULL
    if (parentId.isNotBlank() && locations.none { it.id == parentId }) return NativePaperRequest.bad(NativePaperProblem.PARENT)
    if ('/' in text) {
        if (!nativeLocationPathValid(text)) return NativePaperRequest.bad(NativePaperProblem.PATH)
        return NativePaperRequest.ok(JSONObject().put("path", text).put("parent_id", parent))
    }
    if (text.length !in 1..100) return NativePaperRequest.bad(NativePaperProblem.NAME)
    if (locations.any { it.parentId == parentId && sameName(it.name, text) }) return NativePaperRequest.bad(NativePaperProblem.DUPLICATE)
    return NativePaperRequest.ok(JSONObject().put("name", text).put("parent_id", parent))
}

/** PATCH /api/locations/<id> body with only what changed: a new name, a new parent (null = top level), or both. */
internal fun nativeLocationPatchRequest(location: NativeLocation, rawName: String, parentId: String,
                                        locations: List<NativeLocation>): NativePaperRequest {
    val name = rawName.trim()
    if (name.length !in 1..100 || '/' in name) return NativePaperRequest.bad(NativePaperProblem.NAME)
    if (parentId.isNotBlank() && (locations.none { it.id == parentId } || parentId in nativeLocationBranch(locations, location.id)))
        return NativePaperRequest.bad(NativePaperProblem.PARENT)
    val body = JSONObject()
    if (name != location.name) body.put("name", name)
    if (parentId != location.parentId) body.put("parent_id", parentId.ifBlank { null } ?: JSONObject.NULL)
    if (body.length() == 0) return NativePaperRequest.bad(NativePaperProblem.UNCHANGED)
    if (locations.any { it.id != location.id && it.parentId == parentId && sameName(it.name, name) })
        return NativePaperRequest.bad(NativePaperProblem.DUPLICATE)
    return NativePaperRequest.ok(body)
}

internal fun nativeLocationPath(id: String) = "/api/locations/$id"

private val prefixPattern = Regex("[A-Z]{3,5}")

/** What the prefix box keeps while typing: uppercase letters only, at most five. */
internal fun nativeCategoryPrefixInput(value: String) = value.uppercase(Locale.ROOT).filter { it in 'A'..'Z' }.take(5)

/** POST /api/paper-categories body: a new 3–5 letter prefix (not ASN or TAG, not in use) and a name. */
internal fun nativeNewCategoryRequest(rawPrefix: String, rawName: String, categories: List<NativePaperCategory>): NativePaperRequest {
    val prefix = rawPrefix.trim()
    val name = rawName.trim()
    if (!prefixPattern.matches(prefix) || prefix in setOf("ASN", "TAG")) return NativePaperRequest.bad(NativePaperProblem.PREFIX)
    if (categories.any { it.prefix == prefix }) return NativePaperRequest.bad(NativePaperProblem.PREFIX_TAKEN)
    if (name.length !in 1..100) return NativePaperRequest.bad(NativePaperProblem.CATEGORY_NAME)
    return NativePaperRequest.ok(JSONObject().put("prefix", prefix).put("name", name))
}

/** PATCH /api/paper-categories/<id> body. Printed prefixes never change, so only the name is sent. */
internal fun nativeCategoryRenameRequest(category: NativePaperCategory, rawName: String): NativePaperRequest {
    val name = rawName.trim()
    if (name.length !in 1..100) return NativePaperRequest.bad(NativePaperProblem.CATEGORY_NAME)
    if (name == category.name) return NativePaperRequest.bad(NativePaperProblem.UNCHANGED)
    return NativePaperRequest.ok(JSONObject().put("name", name))
}

internal fun nativeCategoryPath(id: String) = "/api/paper-categories/$id"

/**
 * PATCH /api/copies/<id> body for moving a paper copy: a typed path (created as needed) or a chosen location, where
 * an empty [targetId] means "no location". The server refuses moving a missing copy or a reserved code.
 */
internal fun nativeMoveCopyRequest(copy: NativePaperCopy, targetId: String, typedPath: String): NativePaperRequest {
    if (copy.reserved) return NativePaperRequest.bad(NativePaperProblem.RESERVED)
    if (copy.missing) return NativePaperRequest.bad(NativePaperProblem.MISSING)
    val path = typedPath.trim()
    if (path.isNotEmpty()) {
        if (!nativeLocationPathValid(path)) return NativePaperRequest.bad(NativePaperProblem.PATH)
        return NativePaperRequest.ok(JSONObject().put("location_path", path))
    }
    if (targetId == copy.locationId) return NativePaperRequest.bad(NativePaperProblem.UNCHANGED)
    return NativePaperRequest.ok(JSONObject().put("location_id", targetId.ifBlank { null } ?: JSONObject.NULL))
}

internal fun nativeCopyPath(id: String) = "/api/copies/$id"

/** POST /api/copies/<id>/replace-label body: a new code in [prefix]; the old code keeps finding the copy. */
internal fun nativeReplaceLabelBody(prefix: String): JSONObject = JSONObject().put("category_prefix", prefix.ifBlank { "VAR" })

/** POST /api/documents/<id>/copies body that reserves a code without recording paper. */
internal fun nativeReserveCodeBody(prefix: String): JSONObject =
    JSONObject().put("category_prefix", prefix.ifBlank { "VAR" }).put("reserve_only", true).put("location_id", JSONObject.NULL)

// ---- Responses ----

/** One entry of /api/copies/<id>/history. */
internal data class NativeCopyMovement(val kind: String, val from: List<String>, val to: List<String>, val note: String,
                                       val at: String, val by: String) {
    companion object {
        private fun names(array: JSONArray?) = (0 until (array?.length() ?: 0)).map { array!!.optString(it) }.filter { it.isNotBlank() }

        fun list(json: JSONObject): List<NativeCopyMovement> = json.optJSONArray("movements")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let {
                    NativeCopyMovement(it.text("kind"), names(it.optJSONArray("from")), names(it.optJSONArray("to")),
                        it.text("note"), it.text("at"), it.text("by"))
                }
            }
        } ?: emptyList()
    }
}

/** A paper copy with the document it belongs to, as listed in the archive or a location. */
internal data class NativePaperEntry(val copy: NativePaperCopy, val documentId: String, val title: String)

private fun entries(array: JSONArray?): List<NativePaperEntry> = (0 until (array?.length() ?: 0)).mapNotNull { index ->
    val item = array?.optJSONObject(index) ?: return@mapNotNull null
    val copy = item.optJSONObject("copy")?.let(NativePaperCopy::fromJson) ?: return@mapNotNull null
    val document = item.optJSONObject("document") ?: JSONObject()
    val id = document.text("id").ifBlank { copy.documentId }
    if (id.isBlank()) null else NativePaperEntry(copy, id, document.text("title"))
}

/** /api/locations/lookup/<code>: what is stored in a location and the places inside it, in two paged lists. */
internal data class NativeLocationContents(
    val location: NativeLocation?, val present: List<NativePaperEntry>, val nextCursor: String,
    val missing: List<NativePaperEntry>, val missingNextCursor: String, val total: Int, val missingCount: Int,
) {
    /** Adds a following page of the present ([missingPage] false) or missing list. */
    fun plus(page: NativeLocationContents, missingPage: Boolean): NativeLocationContents = if (missingPage)
        copy(missing = (missing + page.missing).distinctBy { it.copy.id }, missingNextCursor = page.missingNextCursor)
    else copy(present = (present + page.present).distinctBy { it.copy.id }, nextCursor = page.nextCursor)

    companion object {
        fun fromJson(json: JSONObject): NativeLocationContents {
            val present = entries(json.optJSONArray("copies"))
            val missing = entries(json.optJSONArray("missing_copies"))
            return NativeLocationContents(json.optJSONObject("location")?.let(NativeLocation::fromJson), present,
                json.text("next_cursor"), missing, json.text("missing_next_cursor"),
                json.optInt("total", present.size), json.optInt("missing_count", missing.size))
        }
    }
}

private val pageCursor = Regex("(?:R-[A-Z0-9]{8}|[A-Z]{3,5}-[0-9]{5,})")

/** Lookup path for a location's contents; [cursor] continues the present list, or the missing list when [missing]. */
internal fun nativeLocationContentsPath(code: String, cursor: String = "", missing: Boolean = false): String {
    val base = "/api/locations/lookup/${Uri.encode(code)}"
    if (cursor.isEmpty()) return base
    require(pageCursor.matches(cursor)) { "Invalid page cursor" }
    return "$base?${if (missing) "missing_cursor" else "cursor"}=${Uri.encode(cursor)}"
}

/** Archive filters: a paper category prefix (empty = all), missing only, and a location (empty = anywhere). */
internal data class NativePaperFilter(val category: String = "", val missingOnly: Boolean = false, val locationId: String = "") {
    /** Whether a copy passes the category and status filters (the location is filtered by the server). */
    fun matches(copy: NativePaperCopy): Boolean = !copy.reserved && (category.isEmpty() || copy.categoryPrefix == category) &&
        (!missingOnly || copy.missing)
}

/**
 * The archive without a location filter: the Library's document list limited to documents with paper (or with a
 * missing copy), and to codes of one category through the `sticker:` search, so the server pages it. Each document
 * carries its copies.
 */
internal fun nativePaperArchivePath(filter: NativePaperFilter, cursor: String = ""): String {
    val params = mutableListOf("view=documents", "copy_status=${if (filter.missingOnly) "missing" else "paper"}")
    if (filter.category.isNotEmpty()) {
        require(prefixPattern.matches(filter.category)) { "Invalid category" }
        params += "q=${Uri.encode("sticker:${filter.category}-")}"
    }
    if (cursor.isNotEmpty()) params += "cursor=${Uri.encode(cursor)}"
    return "/api/documents?${params.joinToString("&")}"
}

/** One archive page: every paper copy on the listed documents that passes [filter], and the next cursor. */
internal data class NativePaperPage(val entries: List<NativePaperEntry>, val nextCursor: String) {
    companion object {
        fun fromJson(json: JSONObject, filter: NativePaperFilter): NativePaperPage {
            val documents = json.optJSONArray("documents")
            val result = mutableListOf<NativePaperEntry>()
            for (i in 0 until (documents?.length() ?: 0)) {
                val document = documents?.optJSONObject(i) ?: continue
                val id = document.text("id")
                if (id.isBlank()) continue
                val copies = NativePaperCopy.list(JSONObject().put("copies", document.optJSONArray("physical_copies") ?: JSONArray()))
                copies.filter(filter::matches).forEach { result += NativePaperEntry(it, id, document.text("title")) }
            }
            return NativePaperPage(result, json.text("next_cursor"))
        }
    }
}

// ---- State ----

/** Account-scoped state of the Paper archive screen. Replaced on account change, so late answers are dropped. */
internal class NativePaperState {
    var tab by mutableStateOf("archive")
    var locations by mutableStateOf<List<NativeLocation>>(emptyList())
    var categories by mutableStateOf<List<NativePaperCategory>>(emptyList())
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")

    var filter by mutableStateOf(NativePaperFilter())
    var filterPicker by mutableStateOf("")
    var archive by mutableStateOf<List<NativePaperEntry>>(emptyList())
    var archiveCursor by mutableStateOf("")
    var archiveContents by mutableStateOf<NativeLocationContents?>(null)
    var archiveLoaded by mutableStateOf(false)
    var archiveLoading by mutableStateOf(false)
    var archiveError by mutableStateOf("")
    var archiveGeneration = 0

    var newName by mutableStateOf("")
    var newParentId by mutableStateOf("")
    var newProblem by mutableStateOf<NativePaperProblem?>(null)
    var parentPicker by mutableStateOf(false)

    var editing by mutableStateOf<NativeLocation?>(null)
    var editName by mutableStateOf("")
    var editParentId by mutableStateOf("")
    var editProblem by mutableStateOf<NativePaperProblem?>(null)
    var editParentPicker by mutableStateOf(false)
    var confirmDelete by mutableStateOf<NativeLocation?>(null)

    var detail by mutableStateOf<NativeLocation?>(null)
    var detailContents by mutableStateOf<NativeLocationContents?>(null)
    var detailLoading by mutableStateOf(false)
    var detailError by mutableStateOf("")

    var newPrefix by mutableStateOf("")
    var newCategoryName by mutableStateOf("")
    var categoryProblem by mutableStateOf<NativePaperProblem?>(null)
    var renaming by mutableStateOf<NativePaperCategory?>(null)
    var renameName by mutableStateOf("")
    var renameProblem by mutableStateOf<NativePaperProblem?>(null)

    var label by mutableStateOf<NativeLabel?>(null)
}

/** Per-document state of the Paper tab's copy actions (move, history, replace label, label). */
internal class NativeCopyActionsState {
    var moving by mutableStateOf<NativePaperCopy?>(null)
    var moveTargetId by mutableStateOf("")
    var movePath by mutableStateOf("")
    var moveProblem by mutableStateOf<NativePaperProblem?>(null)
    var movePicker by mutableStateOf(false)

    var historyFor by mutableStateOf<NativePaperCopy?>(null)
    var history by mutableStateOf<List<NativeCopyMovement>>(emptyList())
    var historyLoading by mutableStateOf(false)
    var historyError by mutableStateOf("")

    var replacing by mutableStateOf<NativePaperCopy?>(null)
    var replacePrefix by mutableStateOf("")

    var label by mutableStateOf<NativeLabel?>(null)
}

// ---- Requests: Paper archive screen ----

/**
 * Requests for the Paper archive screen. Every response checks that [NativeState.paper] is still the object it
 * started with; signing out or switching account replaces it. The routes are the owner's own and also work with a
 * personal API token; a 403 shows the server's message.
 */
internal class NativePaperManager(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    private val openDocumentAt: (String, String) -> Unit,
    val labels: NativeLabelActions,
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) =
        nativeRequestError(error, text(fallback), text(R.string.extras_forbidden))

    fun open() {
        state.error = ""
        state.notice = ""
        state.menuOpen = false
        state.screen = "paper"
        val paper = state.paper
        if (!paper.loaded && !paper.loading) load()
        if (!paper.archiveLoaded && !paper.archiveLoading) loadArchive()
    }

    fun close() {
        val paper = state.paper
        paper.editing = null
        paper.confirmDelete = null
        paper.detail = null
        paper.label = null
        paper.renaming = null
        state.detailReturn = "list"
        state.screen = "list"
    }

    /** Back on this screen after a document opened from it: its copies may have moved or changed status. */
    fun returned() {
        val paper = state.paper
        load()
        loadArchive()
        paper.detail?.let { loadContents(it) }
    }

    fun tab(value: String) {
        val paper = state.paper
        if (paper.busy) return
        paper.tab = value
    }

    fun refresh() {
        load()
        loadArchive()
    }

    fun load() {
        val paper = state.paper
        paper.loading = true
        paper.error = ""
        api.async({
            NativeLocation.list(api.request("/api/locations")) to NativePaperCategory.list(api.request("/api/paper-categories"))
        }) { result ->
            if (state.paper !== paper) return@async
            paper.loading = false
            result.onSuccess { (locations, categories) ->
                paper.locations = nativeLocationTree(locations)
                paper.categories = categories
                paper.loaded = true
                if (paper.newParentId.isNotEmpty() && locations.none { it.id == paper.newParentId }) paper.newParentId = ""
                val filter = paper.filter
                if (filter.locationId.isNotEmpty() && locations.none { it.id == filter.locationId }) setFilter(filter.copy(locationId = ""))
                else if (filter.locationId.isNotEmpty() && !paper.archiveLoaded && !paper.archiveLoading) loadArchive()
                paper.detail?.let { shown -> paper.detail = locations.firstOrNull { it.id == shown.id } }
            }.onFailure { paper.error = failure(it, R.string.paper_places_load_failed) }
        }
    }

    // Archive

    fun setFilter(filter: NativePaperFilter) {
        val paper = state.paper
        paper.filterPicker = ""
        if (paper.filter == filter) return
        paper.filter = filter
        loadArchive()
    }

    /** First page, or with [more] the next page (of the missing list when [missingPage], for a location). */
    fun loadArchive(more: Boolean = false, missingPage: Boolean = false) {
        val paper = state.paper
        val filter = paper.filter
        if (more && paper.archiveLoading) return
        if (!more) paper.archiveGeneration += 1
        val generation = paper.archiveGeneration
        paper.archiveLoading = true
        paper.archiveError = ""
        val location = paper.locations.firstOrNull { it.id == filter.locationId }
        if (filter.locationId.isNotEmpty() && location == null) {
            // Locations are still loading; load() repeats this once they arrive or clears the stale filter.
            paper.archiveLoading = false
            return
        }
        if (location != null) {
            val current = paper.archiveContents
            val cursor = if (!more || current == null) "" else if (missingPage) current.missingNextCursor else current.nextCursor
            if (more && cursor.isEmpty()) { paper.archiveLoading = false; return }
            api.async({ NativeLocationContents.fromJson(api.request(nativeLocationContentsPath(location.stickerCode, cursor, more && missingPage))) }) { result ->
                if (state.paper !== paper || paper.archiveGeneration != generation) return@async
                paper.archiveLoading = false
                result.onSuccess { page ->
                    paper.archiveContents = if (more && current != null) current.plus(page, missingPage) else page
                    paper.archive = emptyList()
                    paper.archiveCursor = ""
                    paper.archiveLoaded = true
                }.onFailure { paper.archiveError = failure(it, R.string.paper_archive_load_failed) }
            }
            return
        }
        val cursor = if (more) paper.archiveCursor else ""
        if (more && cursor.isEmpty()) { paper.archiveLoading = false; return }
        api.async({ NativePaperPage.fromJson(api.request(nativePaperArchivePath(filter, cursor)), filter) }) { result ->
            if (state.paper !== paper || paper.archiveGeneration != generation) return@async
            paper.archiveLoading = false
            result.onSuccess { page ->
                paper.archive = if (more) (paper.archive + page.entries).distinctBy { it.copy.id } else page.entries
                paper.archiveCursor = page.nextCursor
                paper.archiveContents = null
                paper.archiveLoaded = true
            }.onFailure { paper.archiveError = failure(it, R.string.paper_archive_load_failed) }
        }
    }

    fun openDocument(entry: NativePaperEntry) {
        if (entry.documentId.isBlank()) return
        state.detailReturn = "paper"
        openDocumentAt(entry.documentId, "paper")
    }

    fun showCopyLabel(entry: NativePaperEntry) {
        state.paper.label = labels.copyLabel(entry.copy.stickerCode, entry.title, entry.copy.categoryName)
    }

    // Locations

    private fun change(path: String, method: String, body: JSONObject?, fallback: Int, done: (JSONObject) -> Unit) {
        val paper = state.paper
        if (paper.busy) return
        paper.busy = true
        paper.error = ""
        state.error = ""
        state.notice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (state.paper !== paper) return@async
            paper.busy = false
            result.onSuccess { json ->
                done(json)
                load()
            }.onFailure { paper.error = failure(it, fallback) }
        }
    }

    fun createLocation() {
        val paper = state.paper
        if (paper.busy || !paper.loaded) return
        val request = nativeNewLocationRequest(paper.newName, paper.newParentId, paper.locations)
        val body = request.body ?: run { paper.newProblem = request.problem; return }
        paper.newProblem = null
        val parent = paper.locations.firstOrNull { it.id == paper.newParentId }?.label.orEmpty()
        change("/api/locations", "POST", body, R.string.locations_create_failed) { json ->
            val created = NativeLocation.fromJson(json)
            paper.newName = ""
            paper.newParentId = ""
            state.notice = when {
                body.has("path") -> text(R.string.locations_added_path, created?.label.orEmpty())
                parent.isNotEmpty() -> text(R.string.locations_added_inside, created?.name.orEmpty(), parent)
                else -> text(R.string.locations_added_top, created?.name.orEmpty())
            }
        }
    }

    fun edit(location: NativeLocation) {
        val paper = state.paper
        if (paper.busy) return
        paper.editing = location
        paper.editName = location.name
        paper.editParentId = location.parentId.takeIf { parent -> paper.locations.any { it.id == parent } }.orEmpty()
        paper.editProblem = null
        paper.editParentPicker = false
    }

    fun saveEdit() {
        val paper = state.paper
        val location = paper.editing ?: return
        if (paper.busy) return
        val request = nativeLocationPatchRequest(location, paper.editName, paper.editParentId, paper.locations)
        if (request.problem == NativePaperProblem.UNCHANGED) { paper.editing = null; return }
        val body = request.body ?: run { paper.editProblem = request.problem; return }
        change(nativeLocationPath(location.id), "PATCH", body, R.string.locations_save_failed) { json ->
            paper.editing = null
            state.notice = text(R.string.locations_saved, NativeLocation.fromJson(json)?.label.orEmpty())
            if (paper.filter.locationId.isNotEmpty()) loadArchive()
        }
    }

    fun askDelete(location: NativeLocation) {
        val paper = state.paper
        if (paper.busy) return
        paper.editing = null
        if (nativeLocationHasChildren(paper.locations, location.id)) {
            paper.error = text(R.string.locations_delete_children, location.label)
            return
        }
        paper.confirmDelete = location
    }

    fun delete() {
        val paper = state.paper
        val location = paper.confirmDelete ?: return
        paper.confirmDelete = null
        change(nativeLocationPath(location.id), "DELETE", null, R.string.locations_delete_failed) {
            state.notice = text(R.string.locations_deleted, location.label)
            if (paper.detail?.id == location.id) closeDetail()
        }
    }

    fun showLocationLabel(location: NativeLocation) {
        if (location.stickerCode.isBlank()) return
        state.paper.label = labels.locationLabel(location)
    }

    // Location detail

    fun openDetail(location: NativeLocation) {
        val paper = state.paper
        paper.detail = location
        paper.detailContents = null
        loadContents(location)
    }

    fun closeDetail() {
        val paper = state.paper
        paper.detail = null
        paper.detailContents = null
        paper.detailError = ""
    }

    fun loadContents(location: NativeLocation, more: Boolean = false, missingPage: Boolean = false) {
        val paper = state.paper
        if (location.stickerCode.isBlank() || (more && paper.detailLoading)) return
        val current = paper.detailContents
        val cursor = if (!more || current == null) "" else if (missingPage) current.missingNextCursor else current.nextCursor
        if (more && cursor.isEmpty()) return
        paper.detailLoading = true
        paper.detailError = ""
        api.async({ NativeLocationContents.fromJson(api.request(nativeLocationContentsPath(location.stickerCode, cursor, missingPage))) }) { result ->
            if (state.paper !== paper || paper.detail?.id != location.id) return@async
            paper.detailLoading = false
            result.onSuccess { page ->
                paper.detailContents = if (more && current != null) current.plus(page, missingPage) else page
            }.onFailure { paper.detailError = failure(it, R.string.paper_archive_load_failed) }
        }
    }

    // Categories

    fun createCategory() {
        val paper = state.paper
        if (paper.busy || !paper.loaded) return
        val request = nativeNewCategoryRequest(paper.newPrefix, paper.newCategoryName, paper.categories)
        val body = request.body ?: run { paper.categoryProblem = request.problem; return }
        paper.categoryProblem = null
        change("/api/paper-categories", "POST", body, R.string.paper_category_save_failed) {
            paper.newPrefix = ""
            paper.newCategoryName = ""
            state.notice = text(R.string.paper_category_added, body.optString("prefix"))
        }
    }

    fun startRename(category: NativePaperCategory) {
        val paper = state.paper
        if (paper.busy) return
        paper.renaming = category
        paper.renameName = category.name
        paper.renameProblem = null
    }

    fun saveRename() {
        val paper = state.paper
        val category = paper.renaming ?: return
        if (paper.busy) return
        val request = nativeCategoryRenameRequest(category, paper.renameName)
        if (request.problem == NativePaperProblem.UNCHANGED) { paper.renaming = null; return }
        val body = request.body ?: run { paper.renameProblem = request.problem; return }
        change(nativeCategoryPath(category.id), "PATCH", body, R.string.paper_category_save_failed) {
            paper.renaming = null
            state.notice = text(R.string.paper_category_renamed, category.prefix)
        }
    }
}

// ---- Requests: copy actions on a document's Paper tab ----

/**
 * Move, history, replace label, reserve a code, and label for the open document's paper copies. Like
 * [NativeDocumentExtras], responses are dropped when [NativeState.extras] has been replaced meanwhile.
 */
internal class NativeCopyActions(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    private val reloadPaper: () -> Unit,
    val labels: NativeLabelActions,
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) =
        nativeRequestError(error, text(fallback), text(R.string.extras_forbidden))

    private fun ownerExtras(): NativeExtrasState? {
        val extras = state.extras
        val document = state.document ?: return null
        return extras.takeIf { document.id == it.documentId && document.access == "owner" && it.paperLoaded }
    }

    private fun send(path: String, method: String, body: JSONObject?, fallback: Int, done: (JSONObject) -> Unit) {
        val extras = ownerExtras() ?: return
        if (extras.paperBusy) return
        extras.paperBusy = true
        extras.paperError = ""
        state.notice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (state.extras !== extras) return@async
            extras.paperBusy = false
            result.onSuccess { json ->
                done(json)
                reloadPaper()
            }.onFailure { error ->
                extras.paperError = failure(error, fallback)
                // Refused because it changed meanwhile (marked missing elsewhere, removed): show it as it is now.
                if ((error as? NativeApiException)?.status in setOf(404, 409)) reloadPaper()
            }
        }
    }

    fun startMove(copy: NativePaperCopy) {
        val actions = state.extras.copyActions
        actions.moving = copy
        actions.moveTargetId = copy.locationId
        actions.movePath = ""
        actions.moveProblem = null
        actions.movePicker = false
    }

    fun move() {
        val actions = state.extras.copyActions
        val copy = actions.moving ?: return
        val request = nativeMoveCopyRequest(copy, actions.moveTargetId, actions.movePath)
        if (request.problem == NativePaperProblem.UNCHANGED) {
            actions.moving = null
            state.notice = text(R.string.paper_copy_already_there, copy.stickerCode)
            return
        }
        val body = request.body ?: run { actions.moveProblem = request.problem; return }
        send(nativeCopyPath(copy.id), "PATCH", body, R.string.paper_move_failed) { json ->
            actions.moving = null
            val moved = NativePaperCopy.fromJson(json)
            val path = moved?.locationPath.orEmpty().joinToString(" / ")
            state.notice = if (path.isNotEmpty()) text(R.string.paper_copy_moved_to, copy.stickerCode, path)
                else text(R.string.paper_copy_moved_nowhere, copy.stickerCode)
            if (actions.historyFor?.id == copy.id) loadHistory(copy)
        }
    }

    fun loadHistory(copy: NativePaperCopy) {
        val extras = ownerExtras() ?: return
        val actions = extras.copyActions
        actions.historyFor = copy
        actions.historyLoading = true
        actions.historyError = ""
        api.async({ NativeCopyMovement.list(api.request("/api/copies/${copy.id}/history")) }) { result ->
            if (state.extras !== extras || actions.historyFor?.id != copy.id) return@async
            actions.historyLoading = false
            result.onSuccess { actions.history = it }
                .onFailure { actions.historyError = failure(it, R.string.paper_history_failed) }
        }
    }

    fun startReplace(copy: NativePaperCopy) {
        val actions = state.extras.copyActions
        actions.replacing = copy
        actions.replacePrefix = copy.categoryPrefix.ifBlank { "VAR" }
    }

    fun replaceLabel() {
        val actions = state.extras.copyActions
        val copy = actions.replacing ?: return
        actions.replacing = null
        send("/api/copies/${copy.id}/replace-label", "POST", nativeReplaceLabelBody(actions.replacePrefix), R.string.paper_replace_failed) { json ->
            val previous = json.text("previous_code").ifBlank { copy.stickerCode }
            val current = json.optJSONObject("copy")?.text("sticker_code").orEmpty()
            state.notice = text(if (copy.reserved) R.string.paper_reserved_changed else R.string.paper_label_replaced, previous, current)
        }
    }

    fun reserveCode(prefix: String) {
        val extras = ownerExtras() ?: return
        if (extras.copies.isNotEmpty()) return
        send("/api/documents/${extras.documentId}/copies", "POST", nativeReserveCodeBody(prefix), R.string.paper_reserve_failed) { json ->
            state.notice = text(R.string.paper_code_reserved, json.text("sticker_code"))
            extras.paperFormOpen = false
        }
    }

    fun showLabel(copy: NativePaperCopy) {
        val document = state.document ?: return
        state.extras.copyActions.label = labels.copyLabel(copy.stickerCode, document.title, copy.categoryName)
    }
}

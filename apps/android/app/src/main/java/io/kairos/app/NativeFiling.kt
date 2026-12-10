package io.ripiano.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

// ---- Tags ----

/** One of the account's tags from /api/tags. */
internal data class NativeTag(
    val id: String, val name: String, val color: String = NATIVE_TAG_DEFAULT_COLOR, val description: String = "",
    val barcodeValue: String = "", val parentId: String = "",
) {
    companion object {
        fun fromJson(json: JSONObject): NativeTag? {
            val id = json.text("id")
            val name = json.text("name")
            if (id.isBlank() || name.isBlank()) return null
            val color = json.text("color").takeIf(::nativeTagColorValid) ?: NATIVE_TAG_DEFAULT_COLOR
            return NativeTag(id, name, color, json.text("description"), json.text("barcode_value"), json.text("parent_id"))
        }

        fun list(json: JSONObject): List<NativeTag> = json.optJSONArray("tags")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
        } ?: emptyList()
    }
}

/** A tag placed in the tree: [depth] 0 is top level, [path] is "Home › Utilities › Bills". */
internal data class NativeTagRow(val tag: NativeTag, val depth: Int, val path: String)

internal const val NATIVE_TAG_DEFAULT_COLOR = "#5d8b66"

/** A small palette that reads on both light and dark backgrounds. The first one is the PWA's default tag colour. */
internal val NATIVE_TAG_PALETTE = listOf("#5d8b66", "#2f7d6d", "#3f7cac", "#7a5ea8", "#b0546b", "#a34f44", "#c27c2c",
    "#8a7a3a", "#6b6f73")

private val tagColorPattern = Regex("#[0-9a-fA-F]{6}")

internal fun nativeTagColorValid(value: String) = tagColorPattern.matches(value)

/** The colour as ARGB, or null when it is not "#rrggbb". */
internal fun nativeTagArgb(value: String): Long? =
    if (nativeTagColorValid(value)) 0xFF000000L or value.substring(1).toLong(16) else null

/**
 * Tags in tree order: each parent followed by its children, siblings by name. A tag whose parent is missing becomes
 * top level; tags caught in a parent loop are listed last at top level so nothing disappears.
 */
internal fun nativeTagTree(tags: List<NativeTag>): List<NativeTagRow> {
    val ids = tags.map { it.id }.toSet()
    val children = tags.groupBy { if (it.parentId in ids && it.parentId != it.id) it.parentId else "" }
    val rows = mutableListOf<NativeTagRow>()
    val seen = mutableSetOf<String>()
    fun visit(tag: NativeTag, depth: Int, prefix: String) {
        if (!seen.add(tag.id)) return
        val path = if (prefix.isEmpty()) tag.name else "$prefix › ${tag.name}"
        rows += NativeTagRow(tag, depth, path)
        children[tag.id].orEmpty().sortedBy { it.name.lowercase() }.forEach { visit(it, depth + 1, path) }
    }
    children[""].orEmpty().sortedBy { it.name.lowercase() }.forEach { visit(it, 0, "") }
    tags.filter { it.id !in seen }.sortedBy { it.name.lowercase() }.forEach { visit(it, 0, "") }
    return rows
}

/** [rootId] and every tag nested below it. */
internal fun nativeTagBranch(tags: List<NativeTag>, rootId: String): Set<String> {
    val branch = mutableSetOf(rootId)
    var grew = true
    while (grew) {
        grew = false
        tags.forEach { if (it.parentId in branch && branch.add(it.id)) grew = true }
    }
    return branch
}

/** Where [tagId] may move: any tag outside its own branch (the server refuses a tag inside itself). */
internal fun nativeTagMoveTargets(tags: List<NativeTag>, tagId: String): List<NativeTagRow> {
    val branch = nativeTagBranch(tags, tagId)
    return nativeTagTree(tags).filter { it.tag.id !in branch }
}

internal enum class NativeFilingProblem { NAME, PATH, DUPLICATE, COLOR, PARENT, TEMPLATE, PLACEHOLDER, DEPTH, UNCHANGED }

/** A checked request: [body] to send, or [problem] explaining why it was not sent. */
internal data class NativeFilingRequest(val body: JSONObject?, val problem: NativeFilingProblem?) {
    companion object {
        fun ok(body: JSONObject) = NativeFilingRequest(body, null)
        fun bad(problem: NativeFilingProblem) = NativeFilingRequest(null, problem)
    }
}

private fun sameName(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)

/** Parts of "Home / Utilities / Bills", or null when the server would refuse the path (1–12 names of 1–100 chars). */
internal fun nativeTagPathParts(raw: String): List<String>? {
    if (raw.length > 1200) return null
    val parts = raw.trim().trim('/').split('/').map { it.trim() }
    return parts.takeIf { list -> list.size in 1..12 && list.all { it.length in 1..100 } }
}

/** POST /api/tags, as the PWA sends it: a "/" in the name creates the missing groups along the path. */
internal fun nativeNewTagRequest(raw: String, parentId: String, color: String, tags: List<NativeTag>): NativeFilingRequest {
    val body = JSONObject()
    val name: String
    if ('/' in raw) {
        val parts = nativeTagPathParts(raw) ?: return NativeFilingRequest.bad(NativeFilingProblem.PATH)
        name = parts.last()
        body.put("path", parts.joinToString("/"))
    } else {
        name = raw.trim()
        if (name.length !in 1..100) return NativeFilingRequest.bad(NativeFilingProblem.NAME)
        body.put("name", name)
    }
    if (tags.any { sameName(it.name, name) }) return NativeFilingRequest.bad(NativeFilingProblem.DUPLICATE)
    if (!nativeTagColorValid(color)) return NativeFilingRequest.bad(NativeFilingProblem.COLOR)
    if (parentId.isNotEmpty() && tags.none { it.id == parentId }) return NativeFilingRequest.bad(NativeFilingProblem.PARENT)
    body.put("parent_id", parentId.ifEmpty { JSONObject.NULL })
    body.put("color", color)
    return NativeFilingRequest.ok(body)
}

/** PATCH /api/tags/<id> with only what changed: name, colour, and/or parent ("" moves it to the top level). */
internal fun nativeTagPatchRequest(
    tag: NativeTag, name: String, color: String, parentId: String, tags: List<NativeTag>,
): NativeFilingRequest {
    val body = JSONObject()
    val trimmed = name.trim()
    if (trimmed != tag.name) {
        if (trimmed.length !in 1..100) return NativeFilingRequest.bad(NativeFilingProblem.NAME)
        if (tags.any { it.id != tag.id && sameName(it.name, trimmed) }) return NativeFilingRequest.bad(NativeFilingProblem.DUPLICATE)
        body.put("name", trimmed)
    }
    if (!color.equals(tag.color, ignoreCase = true)) {
        if (!nativeTagColorValid(color)) return NativeFilingRequest.bad(NativeFilingProblem.COLOR)
        body.put("color", color.lowercase())
    }
    if (parentId != tag.parentId) {
        if (parentId.isNotEmpty() && (tags.none { it.id == parentId } || parentId in nativeTagBranch(tags, tag.id)))
            return NativeFilingRequest.bad(NativeFilingProblem.PARENT)
        body.put("parent_id", parentId.ifEmpty { JSONObject.NULL })
    }
    return if (body.length() == 0) NativeFilingRequest.bad(NativeFilingProblem.UNCHANGED) else NativeFilingRequest.ok(body)
}

internal fun nativeTagPath(id: String) = "/api/tags/$id"

// ---- Senders and document types ----

internal enum class NativeVocabulary(val path: String, val key: String) {
    CORRESPONDENTS("/api/correspondents", "correspondents"),
    DOCUMENT_TYPES("/api/document-types", "document_types");

    fun itemPath(id: String) = "$path/$id"
}

/** POST or PATCH body for a sender or document type: 1–100 characters, not already used (ignoring case). */
internal fun nativeVocabularyRequest(raw: String, existing: List<NativeFilingItem>, exceptId: String = ""): NativeFilingRequest {
    val name = raw.trim()
    if (name.length !in 1..100) return NativeFilingRequest.bad(NativeFilingProblem.NAME)
    val current = existing.firstOrNull { it.id == exceptId }
    if (current != null && current.name == name) return NativeFilingRequest.bad(NativeFilingProblem.UNCHANGED)
    if (existing.any { it.id != exceptId && sameName(it.name, name) }) return NativeFilingRequest.bad(NativeFilingProblem.DUPLICATE)
    return NativeFilingRequest.ok(JSONObject().put("name", name))
}

// ---- Custom field definitions ----

internal fun nativeFieldDefinitionPath(id: String) = "/api/custom-fields/$id"

/** POST /api/custom-fields: a name of 1–100 characters not used by another field, and a supported type. */
internal fun nativeNewFieldRequest(raw: String, kind: String, fields: List<NativeCustomField>): NativeFilingRequest {
    val body = nativeNewFieldBody(raw, kind) ?: return NativeFilingRequest.bad(NativeFilingProblem.NAME)
    if (fields.any { sameName(it.name, raw) }) return NativeFilingRequest.bad(NativeFilingProblem.DUPLICATE)
    return NativeFilingRequest.ok(body)
}

/** PATCH /api/custom-fields/<id>: only the name can change here (type changes stay in the web app). */
internal fun nativeRenameFieldRequest(raw: String, field: NativeCustomField, fields: List<NativeCustomField>): NativeFilingRequest {
    val name = raw.trim()
    if (name.length !in 1..100) return NativeFilingRequest.bad(NativeFilingProblem.NAME)
    if (name == field.name) return NativeFilingRequest.bad(NativeFilingProblem.UNCHANGED)
    if (fields.any { it.id != field.id && sameName(it.name, name) }) return NativeFilingRequest.bad(NativeFilingProblem.DUPLICATE)
    return NativeFilingRequest.ok(JSONObject().put("name", name))
}

// ---- Storage paths ----

internal data class NativeStoragePath(val id: String, val name: String, val template: String, val documents: Int)

internal data class NativeStoragePaths(val paths: List<NativeStoragePath>, val placeholders: List<String>) {
    companion object {
        fun fromJson(json: JSONObject): NativeStoragePaths {
            val array = json.optJSONArray("storage_paths")
            val paths = (0 until (array?.length() ?: 0)).mapNotNull { index ->
                val item = array?.optJSONObject(index) ?: return@mapNotNull null
                val id = item.text("id")
                val name = item.text("name")
                if (id.isBlank() || name.isBlank()) null
                else NativeStoragePath(id, name, item.text("template"), item.optInt("documents").coerceAtLeast(0))
            }.sortedBy { it.name.lowercase() }
            val names = json.optJSONArray("placeholders")
            val placeholders = (0 until (names?.length() ?: 0)).mapNotNull { names?.optString(it)?.takeIf(String::isNotBlank) }
            return NativeStoragePaths(paths, placeholders)
        }
    }
}

internal const val NATIVE_STORAGE_TEMPLATE_DEFAULT = "{correspondent}/{year}"
private val placeholderPattern = Regex("\\{([a-z_]+)\\}")

/** POST /api/storage-paths, checked like the server's validate_template (placeholders only when the list is known). */
internal fun nativeStoragePathRequest(
    rawName: String, rawTemplate: String, placeholders: List<String>, existing: List<NativeStoragePath>,
): NativeFilingRequest {
    val name = rawName.trim()
    if (name.length !in 1..100) return NativeFilingRequest.bad(NativeFilingProblem.NAME)
    if (existing.any { sameName(it.name, name) }) return NativeFilingRequest.bad(NativeFilingProblem.DUPLICATE)
    val template = rawTemplate.trim()
    if (template.isEmpty() || template.length > 200 || template.startsWith("/") || '\\' in template)
        return NativeFilingRequest.bad(NativeFilingProblem.TEMPLATE)
    val parts = template.trim('/').split('/')
    if (parts.any { it.isEmpty() || it == "." || it == ".." }) return NativeFilingRequest.bad(NativeFilingProblem.TEMPLATE)
    if (placeholders.isNotEmpty() && placeholderPattern.findAll(template).any { it.groupValues[1] !in placeholders })
        return NativeFilingRequest.bad(NativeFilingProblem.PLACEHOLDER)
    if (parts.size > 6) return NativeFilingRequest.bad(NativeFilingProblem.DEPTH)
    return NativeFilingRequest.ok(JSONObject().put("name", name).put("template", template))
}

internal fun nativeStoragePathPath(id: String) = "/api/storage-paths/$id"

// ---- State and requests ----

/** What the Tags & filing screen edits. [kind] is "tag", "sender", "type", "field", or "path". */
internal data class NativeFilingTarget(val kind: String, val id: String, val name: String)

/** Account-scoped state of the Tags & filing screen. Replaced on account change, so late answers are dropped. */
internal class NativeFilingState {
    var section by mutableStateOf("tags")
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var tags by mutableStateOf<List<NativeTag>>(emptyList())
    var correspondents by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var documentTypes by mutableStateOf<List<NativeFilingItem>>(emptyList())
    var fields by mutableStateOf<List<NativeCustomField>>(emptyList())
    var storagePaths by mutableStateOf(NativeStoragePaths(emptyList(), emptyList()))
    var storagePathsError by mutableStateOf("")

    var newName by mutableStateOf("")
    var newParentId by mutableStateOf("")
    var newColor by mutableStateOf(NATIVE_TAG_DEFAULT_COLOR)
    var newKind by mutableStateOf("text")
    var newTemplate by mutableStateOf(NATIVE_STORAGE_TEMPLATE_DEFAULT)
    var formProblem by mutableStateOf<NativeFilingProblem?>(null)
    var parentPicker by mutableStateOf(false)

    var editing by mutableStateOf<NativeFilingTarget?>(null)
    var editName by mutableStateOf("")
    var editColor by mutableStateOf(NATIVE_TAG_DEFAULT_COLOR)
    var editParentId by mutableStateOf("")
    var editProblem by mutableStateOf<NativeFilingProblem?>(null)
    var editParentPicker by mutableStateOf(false)
    var confirmDelete by mutableStateOf<NativeFilingTarget?>(null)
    /** Matching phrases for tags, senders, and types; empty when they could not be loaded ([rulesError]). */
    var rules by mutableStateOf<List<NativeMatchRule>>(emptyList())
    var rulesError by mutableStateOf("")
    var detail by mutableStateOf<NativeFilingDetail?>(null)
    var newKeywords by mutableStateOf("")
    var newBarcode by mutableStateOf("")
    var newExtrasProblem by mutableStateOf(false)

    fun resetForm() {
        newName = ""
        newKeywords = ""
        newBarcode = ""
        newExtrasProblem = false
        newParentId = ""
        newColor = NATIVE_TAG_DEFAULT_COLOR
        newKind = "text"
        newTemplate = NATIVE_STORAGE_TEMPLATE_DEFAULT
        formProblem = null
        parentPicker = false
    }
}

/**
 * Requests for Tags & filing. Every response checks that [NativeState.filing] is still the object it started with;
 * signing out or switching account replaces it. Changes also clear the Library's cached choices so they reload.
 */
internal class NativeFilingManager(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) =
        nativeRequestError(error, text(fallback), text(R.string.filing_manage_forbidden))

    /** Matching phrases, tag barcodes, and sharing for one item; each change reloads the screen. */
    val rules by lazy { NativeFilingRulesActions(api, state, context) { load() } }

    fun open() {
        state.error = ""
        state.notice = ""
        state.screen = "filing"
        if (!state.filing.loaded && !state.filing.loading) load()
    }

    fun section(value: String) {
        val filing = state.filing
        if (filing.busy || filing.section == value) return
        filing.section = value
        filing.resetForm()
    }

    fun load() {
        val filing = state.filing
        filing.loading = true
        filing.error = ""
        api.async({
            val tags = NativeTag.list(api.request("/api/tags"))
            val senders = NativeFilingItem.list(api.request(NativeVocabulary.CORRESPONDENTS.path), NativeVocabulary.CORRESPONDENTS.key)
            val types = NativeFilingItem.list(api.request(NativeVocabulary.DOCUMENT_TYPES.path), NativeVocabulary.DOCUMENT_TYPES.key)
            val fields = NativeCustomField.list(api.request("/api/custom-fields"))
            val paths = runCatching { NativeStoragePaths.fromJson(api.request("/api/storage-paths")) }
            val rules = runCatching {
                NativeMatchRule.list(api.request("/api/rules")) +
                    NativeMatchRule.list(api.request("/api/filing-rules?kind=correspondent")) +
                    NativeMatchRule.list(api.request("/api/filing-rules?kind=document_type"))
            }
            FilingData(tags, senders, types, fields, paths, rules)
        }) { result ->
            if (state.filing !== filing) return@async
            filing.loading = false
            result.onSuccess { data ->
                filing.tags = data.tags
                filing.correspondents = data.senders.sortedBy { it.name.lowercase() }
                filing.documentTypes = data.types.sortedBy { it.name.lowercase() }
                filing.fields = data.fields.sortedBy { it.name.lowercase() }
                data.paths.onSuccess { filing.storagePaths = it; filing.storagePathsError = "" }
                    .onFailure { filing.storagePathsError = failure(it, R.string.storage_paths_load_failed) }
                data.rules.onSuccess { filing.rules = it; filing.rulesError = "" }
                    .onFailure { filing.rulesError = failure(it, R.string.filing_phrases_load_failed) }
                if (filing.newParentId.isNotEmpty() && data.tags.none { it.id == filing.newParentId }) filing.newParentId = ""
                filing.loaded = true
            }.onFailure { filing.error = failure(it, R.string.filing_manage_load_failed) }
        }
    }

    private class FilingData(
        val tags: List<NativeTag>, val senders: List<NativeFilingItem>, val types: List<NativeFilingItem>,
        val fields: List<NativeCustomField>, val paths: Result<NativeStoragePaths>, val rules: Result<List<NativeMatchRule>>,
    )

    /** Runs one change, then reloads everything and marks the Library's cached choices stale. */
    private fun change(path: String, method: String, body: JSONObject?, fallback: Int, done: (JSONObject) -> Unit) {
        val filing = state.filing
        if (filing.busy) return
        filing.busy = true
        filing.error = ""
        state.error = ""
        state.notice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (state.filing !== filing) return@async
            filing.busy = false
            result.onSuccess { json ->
                state.libraryChoicesReady = false
                state.filingReady = false
                done(json)
                load()
            }.onFailure { filing.error = failure(it, fallback) }
        }
    }

    // Creating

    fun create() {
        val filing = state.filing
        if (filing.busy || !filing.loaded) return
        val name = filing.newName.trim()
        val request = when (filing.section) {
            "tags" -> nativeNewTagRequest(filing.newName, filing.newParentId, filing.newColor, filing.tags)
            "senders" -> nativeVocabularyRequest(filing.newName, filing.correspondents)
            "types" -> nativeVocabularyRequest(filing.newName, filing.documentTypes)
            "fields" -> nativeNewFieldRequest(filing.newName, filing.newKind, filing.fields)
            "paths" -> nativeStoragePathRequest(filing.newName, filing.newTemplate, filing.storagePaths.placeholders,
                filing.storagePaths.paths)
            else -> return
        }
        val body = request.body?.let { if (filing.section == "tags") nativeWithTagExtras(it, filing.newKeywords, filing.newBarcode) else it }
        if (request.body != null && body == null) {
            filing.newExtrasProblem = true
            return
        }
        if (body == null) {
            filing.formProblem = request.problem
            return
        }
        filing.formProblem = null
        filing.newExtrasProblem = false
        val (path, fallback) = when (filing.section) {
            "tags" -> "/api/tags" to R.string.tag_create_failed
            "senders" -> NativeVocabulary.CORRESPONDENTS.path to R.string.filing_create_failed
            "types" -> NativeVocabulary.DOCUMENT_TYPES.path to R.string.filing_create_failed
            "fields" -> "/api/custom-fields" to R.string.custom_field_create_failed
            else -> "/api/storage-paths" to R.string.storage_path_create_failed
        }
        val section = filing.section
        change(path, "POST", body, fallback) { json ->
            filing.resetForm()
            state.notice = when (section) {
                "tags" -> text(R.string.tag_created, if (body.has("path")) body.optString("path").replace("/", " › ") else name)
                "paths" -> json.text("example").takeIf { it.isNotBlank() }?.let { text(R.string.storage_path_created_example, it) }
                    ?: text(R.string.storage_path_created, name)
                else -> text(R.string.filing_item_created, name)
            }
        }
    }

    fun addStarterTags() {
        val filing = state.filing
        change("/api/tags/starter", "POST", null, R.string.starter_tags_failed) { json ->
            val added = json.optInt("added")
            state.notice = if (added > 0) context.resources.getQuantityString(R.plurals.starter_tags_added, added, added)
                else text(R.string.starter_tags_present)
            filing.tags = NativeTag.list(json).ifEmpty { filing.tags }
        }
    }

    // Editing

    fun edit(target: NativeFilingTarget) {
        val filing = state.filing
        if (filing.busy) return
        filing.editing = target
        filing.editName = target.name
        filing.editProblem = null
        filing.editParentPicker = false
        val tag = filing.tags.firstOrNull { it.id == target.id }
        filing.editColor = tag?.color ?: NATIVE_TAG_DEFAULT_COLOR
        filing.editParentId = tag?.parentId?.takeIf { parent -> filing.tags.any { it.id == parent } }.orEmpty()
    }

    fun closeEdit() {
        val filing = state.filing
        filing.editing = null
        filing.editParentPicker = false
        filing.editProblem = null
    }

    fun saveEdit() {
        val filing = state.filing
        val target = filing.editing ?: return
        if (filing.busy) return
        val request = when (target.kind) {
            "tag" -> filing.tags.firstOrNull { it.id == target.id }?.let { tag ->
                nativeTagPatchRequest(tag, filing.editName, filing.editColor, filing.editParentId, filing.tags)
            }
            "sender" -> nativeVocabularyRequest(filing.editName, filing.correspondents, target.id)
            "type" -> nativeVocabularyRequest(filing.editName, filing.documentTypes, target.id)
            "field" -> filing.fields.firstOrNull { it.id == target.id }?.let { field ->
                nativeRenameFieldRequest(filing.editName, field, filing.fields)
            }
            else -> null
        } ?: return closeEdit()
        if (request.problem == NativeFilingProblem.UNCHANGED) return closeEdit()
        val body = request.body
        if (body == null) {
            filing.editProblem = request.problem
            return
        }
        val path = when (target.kind) {
            "tag" -> nativeTagPath(target.id)
            "sender" -> NativeVocabulary.CORRESPONDENTS.itemPath(target.id)
            "type" -> NativeVocabulary.DOCUMENT_TYPES.itemPath(target.id)
            else -> nativeFieldDefinitionPath(target.id)
        }
        val fallback = if (target.kind == "tag") R.string.tag_save_failed else R.string.filing_save_failed
        change(path, "PATCH", body, fallback) {
            closeEdit()
            state.notice = text(R.string.filing_item_saved, body.optString("name", target.name).ifBlank { target.name })
        }
    }

    // Deleting

    fun askDelete(target: NativeFilingTarget) {
        val filing = state.filing
        if (filing.busy) return
        filing.editing = null
        filing.confirmDelete = target
    }

    fun delete() {
        val filing = state.filing
        val target = filing.confirmDelete ?: return
        val path = when (target.kind) {
            "tag" -> nativeTagPath(target.id)
            "sender" -> NativeVocabulary.CORRESPONDENTS.itemPath(target.id)
            "type" -> NativeVocabulary.DOCUMENT_TYPES.itemPath(target.id)
            "field" -> nativeFieldDefinitionPath(target.id)
            "path" -> nativeStoragePathPath(target.id)
            else -> return
        }
        filing.confirmDelete = null
        change(path, "DELETE", null, R.string.filing_delete_failed) {
            // A Library filter on a deleted item would no longer match anything the server knows.
            val filters = state.libraryFilters
            state.libraryFilters = when (target.kind) {
                "tag" -> if (filters.tagId == target.id) filters.copy(tagId = "") else filters
                "sender" -> if (filters.correspondentId == target.id) filters.copy(correspondentId = "") else filters
                "type" -> if (filters.documentTypeId == target.id) filters.copy(documentTypeId = "") else filters
                else -> filters
            }
            state.notice = text(R.string.filing_item_deleted, target.name)
        }
    }
}

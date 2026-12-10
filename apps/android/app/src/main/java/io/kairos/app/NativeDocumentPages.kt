package io.ripiano.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

// ---- Versions (/api/documents/<id>/versions) ----

/** One stored file of the document. The current file has an empty [id]; older ones can be saved or made current. */
internal data class NativeVersion(
    val id: String, val number: Int, val note: String, val originalName: String, val size: Long, val createdAt: String,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeVersion? {
            val number = json.optInt("number")
            if (number <= 0) return null
            return NativeVersion(json.text("id"), number, json.text("note"), json.text("original_name"), json.optLong("size"),
                json.text("created_at"))
        }
    }
}

internal data class NativeVersions(val current: NativeVersion?, val older: List<NativeVersion>) {
    companion object {
        fun fromJson(json: JSONObject): NativeVersions {
            val current = json.optJSONObject("current")?.let(NativeVersion::fromJson)?.copy(id = "")
            val array = json.optJSONArray("versions")
            val older = (0 until (array?.length() ?: 0)).mapNotNull { index ->
                array?.optJSONObject(index)?.let(NativeVersion::fromJson)?.takeIf { it.id.isNotBlank() }
            }
            return NativeVersions(current, older)
        }
    }
}

/** The PWA's size label: one decimal in MB above 1 MB, otherwise whole KB (at least 1). */
internal fun nativeFileSize(bytes: Long): String =
    if (bytes > 1024 * 1024) String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0)
    else "${maxOf(1L, Math.round(bytes / 1024.0))} KB"

/** Restore and page edits send the version the owner was looking at, so a change made elsewhere is caught (409 stale). */
internal fun nativeExpectedVersionBody(versionNumber: Int?): JSONObject =
    JSONObject().apply { if (versionNumber != null && versionNumber > 0) put("version_number", versionNumber) }

internal fun nativeVersionDownloadPath(documentId: String, versionId: String) =
    "/api/documents/$documentId/versions/$versionId/download"

/** The file name offered when saving an older version, matching the server's "v<number>-<name>". */
internal fun nativeVersionFileName(version: NativeVersion): String =
    "v${version.number}-" + nativeMultipartName(version.originalName.ifBlank { "document" })

/** What the server answers after a version change: the document and how many active share links it revoked. */
internal data class NativeVersionSummary(val id: String, val title: String, val revokedShares: Int) {
    companion object {
        fun fromJson(json: JSONObject) = NativeVersionSummary(json.text("id"), json.text("title"), json.optInt("revoked_shares"))

        fun list(json: JSONObject): List<NativeVersionSummary> = json.optJSONArray("documents")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson)?.takeIf { item -> item.id.isNotBlank() } }
        } ?: emptyList()
    }
}

/** Types the PWA lets the owner pick as a new version. */
internal val NATIVE_VERSION_TYPES = arrayOf(
    "application/pdf", "image/jpeg", "image/png", "message/rfc822", "application/vnd.ms-outlook",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
    "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
    "application/vnd.oasis.opendocument.presentation", "application/rtf", "text/rtf",
)

// ---- Use an existing document as a new version (/versions/from-document) ----

internal fun nativeFromDocumentPath(documentId: String): String {
    require(nativeIsUuid(documentId)) { "Invalid document" }
    return "/api/documents/$documentId/versions/from-document"
}

/**
 * Documents that can become this one's new file, as in the PWA: the owner's own ready documents, not this one,
 * not split into parts, not in Trash.
 */
internal fun nativeVersionSources(results: List<NativeDocument>, documentId: String): List<NativeDocument> = results.filter {
    it.id != documentId && it.access == "owner" && it.status == "ready" && !it.isSplitSource && it.trashedAt.isBlank() &&
        nativeIsUuid(it.id)
}

/** The PWA's body: the source, the source version the owner chose (409 source_stale if it changed), and this document's version. */
internal fun nativeFromDocumentBody(source: NativeDocument, currentVersion: Int?): JSONObject? {
    if (!nativeIsUuid(source.id)) return null
    return JSONObject().put("source_document_id", source.id).apply {
        if (source.versionNumber > 0) put("source_version_number", source.versionNumber)
        if (currentVersion != null && currentVersion > 0) put("version_number", currentVersion)
    }
}

// ---- Preview an older version in the app ----

/** File types the native previewer draws (PDF pages and photos). */
internal val NATIVE_PREVIEW_TYPES = setOf("application/pdf", "image/jpeg", "image/png")

/** Whether an older version can be shown in the app; other files (office, email) can only be saved. Decided by its name. */
internal fun nativeVersionPreviewable(version: NativeVersion): Boolean =
    version.id.isNotBlank() && version.originalName.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("pdf", "jpg", "jpeg", "png")

/** The page to show after a step of [offset]; null when it would leave the document. */
internal fun nativeStepPage(current: Int, offset: Int, count: Int): Int? = (current + offset).takeIf { it in 0 until count }

/** An older file shown in the app. The private download is kept while it is open and deleted on close. */
internal class NativeVersionPreview(val version: NativeVersion) {
    var bitmap by mutableStateOf<ImageBitmap?>(null)
    var page by mutableIntStateOf(0)
    var pageCount by mutableIntStateOf(0)
    var busy by mutableStateOf(true)
    var error by mutableStateOf("")
    @Volatile var download: NativeDownload? = null
    @Volatile var closed = false
}

// ---- Pages (/api/documents/<id>/pages, /split) ----

internal data class NativePageInfo(val count: Int, val source: String, val signed: Boolean, val versionNumber: Int) {
    companion object {
        fun fromJson(json: JSONObject) = NativePageInfo(json.optInt("count").coerceAtLeast(0), json.text("source"),
            json.optBoolean("signed"), json.optInt("version_number"))
    }
}

/** One page as the owner arranges it: [index] is the 0-based page in the current file. */
internal data class NativePageItem(val index: Int, val rotation: Int = 0, val removed: Boolean = false)

internal fun nativeInitialPages(count: Int): List<NativePageItem> = (0 until count).map { NativePageItem(it) }

/** Turns a page a quarter left or right; rotation stays 0, 90, 180 or 270. */
internal fun nativeRotatePage(item: NativePageItem, clockwise: Boolean) =
    item.copy(rotation = (item.rotation + if (clockwise) 90 else 270) % 360)

/** Swaps the page at [position] with its neighbour; out-of-range moves change nothing. */
internal fun nativeMovePage(pages: List<NativePageItem>, position: Int, offset: Int): List<NativePageItem> {
    val target = position + offset
    if (position !in pages.indices || target !in pages.indices) return pages
    return pages.toMutableList().also { list -> list[position] = pages[target].also { list[target] = pages[position] } }
}

internal fun nativePagesChanged(pages: List<NativePageItem>): Boolean =
    pages.withIndex().any { (position, item) -> item.removed || item.rotation != 0 || item.index != position }

/** Rotations of kept pages, keyed by the original page index (as the server expects). */
internal fun nativePageRotations(pages: List<NativePageItem>): JSONObject = JSONObject().apply {
    pages.filter { it.rotation != 0 && !it.removed }.forEach { put(it.index.toString(), it.rotation) }
}

/**
 * Groups of kept pages for "split into documents": a new group starts after each position in [splitAfter]
 * (positions in the arranged list, as in the PWA). Removed pages are left out; empty groups are dropped.
 */
internal fun nativeSplitGroups(pages: List<NativePageItem>, splitAfter: Set<Int>): List<List<Int>> {
    val groups = mutableListOf(mutableListOf<Int>())
    pages.forEachIndexed { position, item ->
        if (!item.removed) groups.last().add(item.index)
        if (position in splitAfter && groups.last().isNotEmpty()) groups.add(mutableListOf())
    }
    return groups.filter { it.isNotEmpty() }
}

/** POST /pages body, or null when nothing changed or no page is kept. A signed PDF needs [acceptSignatureLoss]. */
internal fun nativeEditPagesBody(pages: List<NativePageItem>, acceptSignatureLoss: Boolean, versionNumber: Int?): JSONObject? {
    val kept = pages.filter { !it.removed }
    if (kept.isEmpty() || !nativePagesChanged(pages)) return null
    return nativeExpectedVersionBody(versionNumber).put("order", JSONArray(kept.map { it.index }))
        .put("rotate", nativePageRotations(pages)).put("accept_signature_loss", acceptSignatureLoss)
}

/** POST /split body, or null with fewer than two groups (the server needs 2–100). */
internal fun nativeSplitBody(pages: List<NativePageItem>, splitAfter: Set<Int>): JSONObject? {
    val groups = nativeSplitGroups(pages, splitAfter)
    if (groups.size !in 2..100) return null
    return JSONObject().put("groups", JSONArray(groups.map { JSONArray(it) })).put("rotate", nativePageRotations(pages))
}

internal fun nativePagePreviewPath(documentId: String, index: Int, versionNumber: Int) =
    "/api/documents/$documentId/pages/${index + 1}.png?v=$versionNumber"

/** How many page cards are shown at first and added by "Show more pages" (each loads a thumbnail). */
internal const val NATIVE_PAGES_STEP = 12

// ---- Related documents (/api/documents/<id>/links) ----

internal data class NativeRelated(val id: String, val title: String, val createdAt: String) {
    companion object {
        fun list(json: JSONObject): List<NativeRelated> = json.optJSONArray("links")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { NativeRelated(it.text("id"), it.text("title"), it.text("created_at")) }
                    ?.takeIf { it.id.isNotBlank() }
            }
        } ?: emptyList()
    }
}

/** POST /links body, or null when the target is this document or not a document id. */
internal fun nativeLinkBody(documentId: String, targetId: String): JSONObject? =
    if (!nativeIsUuid(targetId) || targetId.equals(documentId, ignoreCase = true)) null
    else JSONObject().put("document_id", targetId)

/** Search results that can still be linked: not this document, not already linked, at most ten (as the PWA shows). */
internal fun nativeLinkCandidates(results: List<NativeDocument>, documentId: String, links: List<NativeRelated>): List<NativeDocument> =
    results.filter { item -> item.id != documentId && links.none { it.id == item.id } }.take(10)

internal fun nativeLinksPath(documentId: String, targetId: String = "") =
    "/api/documents/$documentId/links" + if (targetId.isNotEmpty()) "/$targetId" else ""

// ---- State ----

/** Pages and versions tab state. Part of [NativeExtrasState], so it is replaced whenever another document opens. */
internal class NativePagesState {
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var versions by mutableStateOf<NativeVersions?>(null)
    var info by mutableStateOf<NativePageInfo?>(null)
    var pages by mutableStateOf<List<NativePageItem>>(emptyList())
    var splitAfter by mutableStateOf<Set<Int>>(emptySet())
    var acceptSignature by mutableStateOf(false)
    var shown by mutableIntStateOf(NATIVE_PAGES_STEP)
    var thumbnails by mutableStateOf<Map<Int, ImageBitmap>>(emptyMap())
    var thumbnailFailed by mutableStateOf<Set<Int>>(emptySet())
    val thumbnailsRequested = mutableSetOf<Int>()
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var created by mutableStateOf<List<NativeVersionSummary>>(emptyList())
    var confirmRestore by mutableStateOf<NativeVersion?>(null)
    var sourceQuery by mutableStateOf("")
    var sourceResults by mutableStateOf<List<NativeDocument>>(emptyList())
    var sourceSearched by mutableStateOf(false)
    var sourceHasMore by mutableStateOf(false)
    var sourceSearching by mutableStateOf(false)
    var sourceError by mutableStateOf("")
    var sourceChoice by mutableStateOf<NativeDocument?>(null)
    var preview by mutableStateOf<NativeVersionPreview?>(null)
}

internal class NativeLinksState {
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var links by mutableStateOf<List<NativeRelated>>(emptyList())
    var query by mutableStateOf("")
    var results by mutableStateOf<List<NativeDocument>>(emptyList())
    var searched by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var confirmUnlink by mutableStateOf<NativeRelated?>(null)
}

/** Activity hooks the pages tab needs: the file picker, saving a download, and opening or refreshing a document. */
internal class NativePagesHooks(
    val pickVersionFile: () -> Unit,
    val saveDownload: (fetch: () -> NativeDownload, fileName: String) -> Unit,
    val openDocument: (String) -> Unit,
    val refreshDocument: () -> Unit,
)

// ---- Requests ----

/** Requests for versions, page tools, merge, and related documents. Answers for a replaced document are dropped. */
internal class NativePagesActions(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    private val hooks: NativePagesHooks,
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) = nativeRequestError(error, text(fallback), text(R.string.extras_forbidden))

    private fun current(): Pair<NativeExtrasState, NativeDocument>? {
        val extras = state.extras
        val document = state.document ?: return null
        return (extras to document).takeIf {
            document.id == extras.documentId && document.access == "owner" && document.trashedAt.isBlank()
        }
    }

    /** Page tools need a finished document; uploading or restoring also works for a failed one (as in the PWA). */
    fun ready(document: NativeDocument) = document.status == "ready"
    fun editable(document: NativeDocument) = document.status == "ready" || document.status == "failed"

    private fun sharesNote(summary: NativeVersionSummary?): String = summary?.revokedShares?.takeIf { it > 0 }?.let {
        " " + context.resources.getQuantityString(R.plurals.pages_shares_revoked, it, it)
    } ?: ""

    fun onTab(tab: String) {
        val extras = state.extras
        if (tab == "pages" && !extras.pages.loaded && !extras.pages.loading) load()
        if (tab == "related" && !extras.links.loaded && !extras.links.loading) loadLinks()
    }

    fun load(includePages: Boolean = true) {
        val (extras, document) = current() ?: return
        val pages = extras.pages
        if (pages.loading) return
        pages.loading = true
        pages.error = ""
        val withPages = includePages && ready(document) && !document.isSplitSource
        api.async({
            val versions = NativeVersions.fromJson(api.request("/api/documents/${document.id}/versions"))
            val info = if (withPages) NativePageInfo.fromJson(api.request("/api/documents/${document.id}/pages")) else null
            versions to info
        }) { result ->
            if (state.extras !== extras) return@async
            pages.loading = false
            result.onSuccess { (versions, info) ->
                pages.versions = versions
                resetPages(pages, info)
                pages.loaded = true
            }.onFailure { pages.error = failure(it, R.string.pages_load_failed) }
        }
    }

    private fun resetPages(pages: NativePagesState, info: NativePageInfo?) {
        pages.info = info
        pages.pages = nativeInitialPages(info?.count ?: 0)
        pages.splitAfter = emptySet()
        pages.acceptSignature = false
        pages.shown = NATIVE_PAGES_STEP
        pages.thumbnails = emptyMap()
        pages.thumbnailFailed = emptySet()
        pages.thumbnailsRequested.clear()
    }

    /** Loads one page thumbnail (a small PNG the server renders), downsampled to keep memory low. */
    fun thumbnail(index: Int) {
        val (extras, document) = current() ?: return
        val pages = extras.pages
        val info = pages.info ?: return
        if (!pages.thumbnailsRequested.add(index)) return
        api.async({
            val download = api.download(nativePagePreviewPath(document.id, index, info.versionNumber), "image/png",
                setOf("image/png"), 8L * 1024 * 1024)
            try {
                val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(download.file.path, options)?.asImageBitmap() ?: error("Preview unavailable")
            } finally { download.file.delete() }
        }) { result ->
            if (state.extras !== extras || pages.info !== info) return@async
            result.onSuccess { pages.thumbnails = pages.thumbnails + (index to it) }
                .onFailure { pages.thumbnailFailed = pages.thumbnailFailed + index }
        }
    }

    fun rotate(position: Int, clockwise: Boolean) = edit { pages ->
        pages.pages = pages.pages.mapIndexed { index, item -> if (index == position) nativeRotatePage(item, clockwise) else item }
    }

    fun toggleRemoved(position: Int) = edit { pages ->
        pages.pages = pages.pages.mapIndexed { index, item -> if (index == position) item.copy(removed = !item.removed) else item }
    }

    fun move(position: Int, offset: Int) = edit { pages ->
        val item = pages.pages.getOrNull(position) ?: return@edit
        val moved = nativeMovePage(pages.pages, position, offset)
        if (moved === pages.pages) return@edit
        pages.pages = moved
        pages.splitAfter = emptySet()
        pages.notice = text(if (offset < 0) R.string.pages_moved_earlier else R.string.pages_moved_later, item.index + 1)
    }

    fun toggleSplit(position: Int) = edit { pages ->
        pages.splitAfter = if (position in pages.splitAfter) pages.splitAfter - position else pages.splitAfter + position
    }

    fun undo() = edit { pages -> resetPages(pages, pages.info) }

    private inline fun edit(change: (NativePagesState) -> Unit) {
        val pages = current()?.first?.pages ?: return
        if (pages.busy) return
        pages.notice = ""
        change(pages)
    }

    private fun run(request: () -> JSONObject, after: (NativeExtrasState, JSONObject) -> String) {
        val (extras, _) = current() ?: return
        val pages = extras.pages
        if (pages.busy) return
        pages.busy = true
        pages.error = ""
        pages.notice = ""
        api.async(request) { result ->
            if (state.extras !== extras) return@async
            pages.busy = false
            result.onSuccess { json -> pages.notice = after(extras, json) }.onFailure { error ->
                pages.error = failure(error, R.string.pages_failed)
                if ((error as? NativeApiException)?.code == "stale") {
                    hooks.refreshDocument()
                    load()
                }
            }
        }
    }

    /** After a new current file: the document reprocesses, so page tools wait until it is ready again. */
    private fun afterVersionChange(extras: NativeExtrasState) {
        resetPages(extras.pages, null)
        hooks.refreshDocument()
        load(includePages = false)
    }

    fun saveVersion() {
        val (extras, document) = current() ?: return
        val pages = extras.pages
        val info = pages.info ?: return
        if (info.signed && !pages.acceptSignature) return
        val body = nativeEditPagesBody(pages.pages, pages.acceptSignature, info.versionNumber) ?: return
        run({ api.request("/api/documents/${document.id}/pages", "POST", body) }) { owner, json ->
            afterVersionChange(owner)
            text(R.string.pages_saved_version) + sharesNote(NativeVersionSummary.fromJson(json))
        }
    }

    fun split() {
        val (extras, document) = current() ?: return
        val body = nativeSplitBody(extras.pages.pages, extras.pages.splitAfter) ?: return
        run({ api.request("/api/documents/${document.id}/split", "POST", body) }) { owner, json ->
            val created = NativeVersionSummary.list(json)
            owner.pages.created = created
            owner.pages.splitAfter = emptySet()
            context.resources.getQuantityString(R.plurals.pages_split_done, created.size, created.size)
        }
    }

    fun restore(version: NativeVersion) {
        val (extras, document) = current() ?: return
        extras.pages.confirmRestore = null
        if (!editable(document) || version.id.isBlank()) return
        val body = nativeExpectedVersionBody(extras.pages.versions?.current?.number)
        run({ api.request("/api/documents/${document.id}/versions/${version.id}/restore", "POST", body) }) { owner, json ->
            afterVersionChange(owner)
            text(R.string.pages_restored, version.number) + sharesNote(NativeVersionSummary.fromJson(json))
        }
    }

    fun saveOlder(version: NativeVersion) {
        val (_, document) = current() ?: return
        if (version.id.isBlank()) return
        val path = nativeVersionDownloadPath(document.id, version.id)
        hooks.saveDownload({ api.download(path, "*/*", null) }, nativeVersionFileName(version))
    }

    fun pickVersion() {
        val (extras, document) = current() ?: return
        if (extras.pages.busy || !editable(document)) return
        hooks.pickVersionFile()
    }

    /** Called with the file the owner picked; the server checks type and size. */
    fun uploadVersion(uri: Uri) {
        val (extras, document) = current() ?: return
        if (!editable(document)) return
        val resolver = context.contentResolver
        val expected = extras.pages.versions?.current?.number
        run({
            // The provider may be slow (a cloud file): its name, size and type are read off the main thread.
            var name = "document"
            var length = -1L
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                        if (!cursor.isNull(1)) length = cursor.getLong(1)
                    }
                }
            }
            val mime = runCatching { resolver.getType(uri) }.getOrNull() ?: "application/octet-stream"
            api.uploadVersion(UUID.fromString(document.id), name, mime, length, expected) {
                resolver.openInputStream(uri) ?: error("Could not read the file")
            }
        }) { owner, json ->
            afterVersionChange(owner)
            text(R.string.pages_uploaded) + sharesNote(NativeVersionSummary.fromJson(json))
        }
    }

    fun openCreated(id: String) = hooks.openDocument(id)

    // Use an existing document as a new version

    fun searchSources() {
        val (extras, document) = current() ?: return
        val pages = extras.pages
        val query = pages.sourceQuery.trim()
        if (query.length < 2 || pages.sourceSearching) return
        pages.sourceSearching = true
        pages.sourceError = ""
        pages.sourceSearched = false
        pages.sourceChoice = null
        api.async({ NativePage.fromJson(api.request(nativeListPath("documents", query, "", NativeLibraryFilters()))) }) { result ->
            if (state.extras !== extras || pages.sourceQuery.trim() != query) {
                if (state.extras === extras) pages.sourceSearching = false
                return@async
            }
            pages.sourceSearching = false
            result.onSuccess { page ->
                pages.sourceResults = nativeVersionSources(page.documents, document.id)
                pages.sourceHasMore = page.nextCursor.isNotEmpty()
                pages.sourceSearched = true
            }.onFailure {
                pages.sourceResults = emptyList()
                pages.sourceError = failure(it, R.string.versions_source_search_failed)
            }
        }
    }

    fun useExisting() {
        val (extras, document) = current() ?: return
        val pages = extras.pages
        val chosen = pages.sourceChoice ?: return
        if (!editable(document) || pages.busy) return
        val body = nativeFromDocumentBody(chosen, pages.versions?.current?.number) ?: return
        pages.busy = true
        pages.error = ""
        pages.notice = ""
        api.async({ api.request(nativeFromDocumentPath(document.id), "POST", body) }) { result ->
            if (state.extras !== extras) return@async
            pages.busy = false
            result.onSuccess { json ->
                pages.sourceChoice = null
                pages.sourceQuery = ""
                pages.sourceResults = emptyList()
                pages.sourceSearched = false
                afterVersionChange(extras)
                pages.notice = text(R.string.versions_used_existing, chosen.title) + sharesNote(NativeVersionSummary.fromJson(json))
            }.onFailure { error ->
                pages.error = failure(error, R.string.pages_failed)
                when ((error as? NativeApiException)?.code) {
                    // The source changed after it was chosen: choose again from fresh results.
                    "source_stale" -> {
                        pages.sourceChoice = null
                        hooks.refreshDocument()
                        load()
                        searchSources()
                    }
                    "stale" -> {
                        hooks.refreshDocument()
                        load()
                    }
                }
            }
        }
    }

    // Preview an older version

    fun previewVersion(version: NativeVersion) {
        val (extras, document) = current() ?: return
        val pages = extras.pages
        if (!nativeVersionPreviewable(version)) return
        closePreview()
        val preview = NativeVersionPreview(version)
        pages.preview = preview
        val path = nativeVersionDownloadPath(document.id, version.id)
        api.async({
            val download = api.download(path, NATIVE_PREVIEW_TYPES.joinToString(","), NATIVE_PREVIEW_TYPES)
            if (preview.closed) {
                download.file.delete()
                error("closed")
            }
            preview.download = download
            NativePreviewer.render(download, 0)
        }) { result ->
            if (state.extras !== extras || pages.preview !== preview) {
                preview.download?.file?.delete()
                return@async
            }
            preview.busy = false
            result.onSuccess { rendered ->
                preview.bitmap = rendered.bitmap.asImageBitmap()
                preview.pageCount = rendered.pageCount
                preview.page = 0
            }.onFailure { preview.error = failure(it, R.string.versions_preview_failed) }
        }
    }

    fun previewStep(offset: Int) {
        val preview = state.extras.pages.preview ?: return
        val download = preview.download ?: return
        if (preview.busy) return
        val target = nativeStepPage(preview.page, offset, preview.pageCount) ?: return
        preview.busy = true
        api.async({ NativePreviewer.render(download, target) }) { result ->
            if (state.extras.pages.preview !== preview) return@async
            preview.busy = false
            result.onSuccess { rendered ->
                preview.bitmap = rendered.bitmap.asImageBitmap()
                preview.page = target
            }.onFailure { preview.error = text(R.string.versions_preview_failed) }
        }
    }

    /**
     * Closes the preview and deletes its private copy (also called when the document or account changes). [deleteNow]
     * deletes it on the calling thread, for when the app closes and the background executor is shutting down.
     */
    fun closePreview(pages: NativePagesState = state.extras.pages, deleteNow: Boolean = false) {
        val preview = pages.preview ?: return
        preview.closed = true
        pages.preview = null
        preview.bitmap = null
        val download = preview.download
        preview.download = null
        if (download == null) return
        if (deleteNow) download.file.delete() else api.async({ download.file.delete() }) { }
    }

    // Related documents

    fun loadLinks() {
        val (extras, document) = current() ?: return
        val links = extras.links
        if (links.loading) return
        links.loading = true
        links.error = ""
        api.async({ NativeRelated.list(api.request(nativeLinksPath(document.id))) }) { result ->
            if (state.extras !== extras) return@async
            links.loading = false
            result.onSuccess { links.links = it; links.loaded = true }.onFailure { links.error = failure(it, R.string.related_load_failed) }
        }
    }

    fun searchLinks() {
        val (extras, _) = current() ?: return
        val links = extras.links
        val query = links.query.trim()
        if (query.length < 2 || links.busy) return
        links.busy = true
        links.error = ""
        links.searched = false
        api.async({ NativePage.fromJson(api.request(nativeListPath("documents", query, "", NativeLibraryFilters()))).documents }) { result ->
            if (state.extras !== extras) return@async
            links.busy = false
            result.onSuccess { links.results = it; links.searched = true }
                .onFailure { links.error = failure(it, R.string.related_search_failed) }
        }
    }

    fun link(target: NativeDocument) {
        val (extras, document) = current() ?: return
        val links = extras.links
        val body = nativeLinkBody(document.id, target.id) ?: return
        if (links.busy) return
        links.busy = true
        links.error = ""
        links.notice = ""
        api.async({
            api.request(nativeLinksPath(document.id), "POST", body)
            NativeRelated.list(api.request(nativeLinksPath(document.id)))
        }) { result ->
            if (state.extras !== extras) return@async
            links.busy = false
            result.onSuccess {
                links.links = it
                links.results = emptyList()
                links.query = ""
                links.searched = false
                links.notice = text(R.string.related_linked, target.title)
            }.onFailure { links.error = failure(it, R.string.related_link_failed) }
        }
    }

    fun unlink(target: NativeRelated) {
        val (extras, document) = current() ?: return
        val links = extras.links
        links.confirmUnlink = null
        if (links.busy) return
        links.busy = true
        links.error = ""
        links.notice = ""
        api.async({ api.request(nativeLinksPath(document.id, target.id), "DELETE") }) { result ->
            if (state.extras !== extras) return@async
            links.busy = false
            result.onSuccess {
                links.links = links.links.filter { it.id != target.id }
                links.notice = text(R.string.related_unlinked, target.title)
            }.onFailure { links.error = failure(it, R.string.related_unlink_failed) }
        }
    }
}

package io.ripiano.app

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
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

// ---- People and groups with access (/api/documents/<id>/access) ----

/** Someone who can open the document: a person (by account) or a group. [level] is "view" or "edit". */
internal data class NativeAccessGrant(
    val id: String, val level: String, val kind: String, val targetId: Int, val name: String, val active: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeAccessGrant? {
            val target = json.optJSONObject("target") ?: return null
            val id = json.text("id")
            val level = json.text("level")
            val kind = target.text("kind")
            if (id.isBlank() || level !in NATIVE_ACCESS_LEVELS || kind !in setOf("person", "group")) return null
            return NativeAccessGrant(id, level, kind, target.optInt("id"), target.text("name"), target.optBoolean("active", true))
        }

        fun list(json: JSONObject): List<NativeAccessGrant> = json.optJSONArray("grants").objects().mapNotNull(::fromJson)
    }
}

internal val NATIVE_ACCESS_LEVELS = listOf("view", "edit")

/** A person or group the owner can share with. [key] is "person:<id>" or "group:<id>", as in the PWA chooser. */
internal data class NativeShareTarget(val kind: String, val id: Int, val label: String) {
    val key: String get() = "$kind:$id"
}

/**
 * People and groups from /api/people that can receive a grant: the owner and turned-off accounts are left out, as
 * in the PWA. People come first (by username, as the server sorts them), then groups.
 */
internal fun nativeShareTargets(json: JSONObject, ownerName: String): List<NativeShareTarget> {
    val people = json.optJSONArray("people").objects().mapNotNull { person ->
        val id = person.optInt("id")
        val username = person.text("username")
        if (id <= 0 || username.isBlank() || username == ownerName || (person.has("is_active") && !person.optBoolean("is_active"))) null
        else {
            val name = person.text("name")
            NativeShareTarget("person", id, if (name.isNotBlank()) "$name ($username)" else username)
        }
    }
    val groups = json.optJSONArray("groups").objects().mapNotNull { group ->
        val id = group.optInt("id")
        val name = group.text("name")
        if (id <= 0 || name.isBlank()) null else NativeShareTarget("group", id, name)
    }
    return people + groups
}

/** POST body for a new grant, or null when the target or level is not acceptable. */
internal fun nativeGrantBody(target: NativeShareTarget?, level: String): JSONObject? {
    if (target == null || target.id <= 0 || level !in NATIVE_ACCESS_LEVELS) return null
    val key = when (target.kind) { "person" -> "user_id"; "group" -> "group_id"; else -> return null }
    return JSONObject().put(key, target.id).put("level", level)
}

internal fun nativeGrantLevelBody(level: String): JSONObject? = level.takeIf { it in NATIVE_ACCESS_LEVELS }?.let {
    JSONObject().put("level", it)
}

internal fun nativeAccessPath(documentId: String, grantId: String = "") =
    "/api/documents/$documentId/access" + if (grantId.isNotEmpty()) "/$grantId" else ""

// ---- Public share links (/api/documents/<id>/shares) ----

/** One expiring public link. The link itself is shown only once, when it is created. */
internal data class NativeShareLink(
    val id: String, val createdAt: String, val expiresAt: String, val revokedAt: String, val revokedReason: String, val active: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeShareLink? {
            val id = json.text("id")
            if (id.isBlank()) return null
            return NativeShareLink(id, json.text("created_at"), json.text("expires_at"), json.text("revoked_at"),
                json.text("revoked_reason"), json.optBoolean("active"))
        }

        fun list(json: JSONObject): List<NativeShareLink> = json.optJSONArray("shares").objects().mapNotNull(::fromJson)
    }
}

/** Expiry choices the PWA offers: document links 1/7/30 days, bundles 1/3/7/14/30 days. The server accepts 1–30. */
internal val NATIVE_LINK_DAYS = listOf(1, 7, 30)
internal val NATIVE_BUNDLE_DAYS = listOf(1, 3, 7, 14, 30)

internal fun nativeShareLinkBody(days: Int): JSONObject? = days.takeIf { it in 1..30 }?.let {
    JSONObject().put("expires_in_days", it)
}

internal fun nativeSharesPath(documentId: String, shareId: String = "") =
    "/api/documents/$documentId/shares" + if (shareId.isNotEmpty()) "/$shareId" else ""

/**
 * The URL of a newly created link or bundle, only when it is an http(s) address of a Ripiano public download.
 * Anything else is not offered to the clipboard or the share sheet.
 */
internal fun nativeCreatedLinkUrl(json: JSONObject, kind: String): String? {
    val url = json.text("url").trim()
    val prefix = if (kind == "bundle") "/api/share-bundles/" else "/api/share-links/"
    val match = Regex("^https?://[^\\s/?#]+(/[^\\s?#]*)?$").matchEntire(url) ?: return null
    val path = match.groupValues[1]
    val token = path.substringAfterLast('/')
    return url.takeIf { path.endsWith(prefix + token) && Regex("[A-Za-z0-9_-]{43}").matches(token) }
}

// ---- Bundles: several documents as one link (/api/share-bundles) ----

internal data class NativeBundle(
    val id: String, val title: String, val documentTitles: List<String>, val expiresAt: String, val revokedAt: String,
    val revokedReason: String, val downloads: Int, val active: Boolean, val status: String,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeBundle? {
            val id = json.text("id")
            if (id.isBlank()) return null
            val titles = json.optJSONArray("documents").objects().map { it.text("title") }.filter { it.isNotBlank() }
            return NativeBundle(id, json.text("title"), titles, json.text("expires_at"), json.text("revoked_at"),
                json.text("revoked_reason"), json.optInt("downloads"), json.optBoolean("active"), json.text("status"))
        }

        fun list(json: JSONObject): List<NativeBundle> = json.optJSONArray("bundles").objects().mapNotNull(::fromJson)
    }
}

internal const val NATIVE_BUNDLE_LIMIT = 50

/** POST /api/share-bundles body, or null for an empty, oversized, duplicate, or malformed selection, title, or expiry. */
internal fun nativeBundleBody(ids: List<String>, title: String, days: Int): JSONObject? {
    if (ids.size !in 1..NATIVE_BUNDLE_LIMIT || ids.distinct().size != ids.size || !ids.all(::nativeIsUuid)) return null
    if (days !in 1..30 || title.trim().length > 200) return null
    return JSONObject().put("document_ids", JSONArray(ids)).put("title", title.trim()).put("expires_in_days", days)
}

internal fun nativeIsUuid(value: String) = try {
    UUID.fromString(value).toString().equals(value, ignoreCase = true)
} catch (_: IllegalArgumentException) {
    false
}

/** Revoked bundles Ripiano ended by itself that would otherwise still be live: shown so the owner can decide again. */
internal fun nativeSelfRevokedBundles(bundles: List<NativeBundle>, now: Instant): List<NativeBundle> = bundles.filter { bundle ->
    val expires = runCatching { OffsetDateTime.parse(bundle.expiresAt).toInstant() }.getOrNull()
    bundle.revokedAt.isNotBlank() && bundle.revokedReason.isNotBlank() && expires != null && expires.isAfter(now)
}.take(10)

private fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

// ---- State ----

/** Sharing tab state. Part of [NativeExtrasState], so it is replaced whenever another document opens. */
internal class NativeSharingState {
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var grants by mutableStateOf<List<NativeAccessGrant>>(emptyList())
    var targets by mutableStateOf<List<NativeShareTarget>>(emptyList())
    var targetsLoaded by mutableStateOf(false)
    var target by mutableStateOf("")
    var level by mutableStateOf("view")
    var grantBusy by mutableStateOf(false)
    var grantError by mutableStateOf("")
    var grantNotice by mutableStateOf("")
    var confirmRemove by mutableStateOf<NativeAccessGrant?>(null)

    var links by mutableStateOf<List<NativeShareLink>>(emptyList())
    var linksLoaded by mutableStateOf(false)
    var days by mutableIntStateOf(7)
    var createdUrl by mutableStateOf("")
    var createdId by mutableStateOf("")
    var linkBusy by mutableStateOf(false)
    var linkError by mutableStateOf("")
    var linkNotice by mutableStateOf("")
    var confirmRevoke by mutableStateOf<NativeShareLink?>(null)
}

/** "Share as one link" from a Library selection. Replaced each time the dialog opens and on account changes. */
internal class NativeBundleState(val ids: List<String> = emptyList()) {
    var title by mutableStateOf("")
    var days by mutableIntStateOf(7)
    var bundles by mutableStateOf<List<NativeBundle>?>(null)
    var url by mutableStateOf("")
    var copied by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var polls = 0
}

// ---- Requests ----

/**
 * Requests for document sharing, public links, and bundles. Every answer checks that the per-document state (or the
 * bundle state) is still the object it started with, so a late answer never lands in another document or account.
 */
internal class NativeSharingActions(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
) {
    private val main = Handler(Looper.getMainLooper())
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun failure(error: Throwable, fallback: Int) = nativeAccountError(error, api.hasToken, text(fallback),
        text(R.string.sharing_sign_in_directly), text(R.string.extras_forbidden))

    /** Personal API tokens can read who has access and the link list, but cannot change them or list people. */
    val canChange: Boolean get() = !api.hasToken

    private fun current(): Pair<NativeExtrasState, NativeDocument>? {
        val extras = state.extras
        val document = state.document ?: return null
        return (extras to document).takeIf {
            document.id == extras.documentId && document.access == "owner" && document.trashedAt.isBlank()
        }
    }

    fun onTab(tab: String) {
        val sharing = state.extras.sharing
        if (tab == "sharing" && !sharing.loaded && !sharing.loading) load()
    }

    fun load() {
        val (extras, document) = current() ?: return
        val sharing = extras.sharing
        if (sharing.loading) return
        sharing.loading = true
        sharing.grantError = ""
        sharing.linkError = ""
        val withPeople = canChange
        api.async({
            val grants = NativeAccessGrant.list(api.request(nativeAccessPath(document.id)))
            val links = NativeShareLink.list(api.request(nativeSharesPath(document.id)))
            val targets = if (withPeople) nativeShareTargets(api.request("/api/people"), state.accountName) else emptyList()
            Triple(grants, links, targets)
        }) { result ->
            if (state.extras !== extras) return@async
            sharing.loading = false
            result.onSuccess { (grants, links, targets) ->
                sharing.grants = grants
                sharing.links = links
                sharing.targets = targets
                sharing.targetsLoaded = withPeople
                sharing.linksLoaded = true
                sharing.loaded = true
            }.onFailure { sharing.grantError = failure(it, R.string.sharing_load_failed) }
        }
    }

    private fun reloadGrants(extras: NativeExtrasState, documentId: String, notice: String) {
        val sharing = extras.sharing
        api.async({ NativeAccessGrant.list(api.request(nativeAccessPath(documentId))) }) { result ->
            if (state.extras !== extras) return@async
            sharing.grantBusy = false
            result.onSuccess { sharing.grants = it; sharing.grantNotice = notice }
                .onFailure { sharing.grantError = failure(it, R.string.sharing_load_failed) }
        }
    }

    private fun changeGrant(path: String, method: String, body: JSONObject?, notice: String, after: (NativeExtrasState) -> Unit = {}) {
        val (extras, document) = current() ?: return
        val sharing = extras.sharing
        if (sharing.grantBusy || !canChange) return
        sharing.grantBusy = true
        sharing.grantError = ""
        sharing.grantNotice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (state.extras !== extras) return@async
            result.onSuccess {
                after(extras)
                reloadGrants(extras, document.id, notice)
            }.onFailure {
                sharing.grantBusy = false
                sharing.grantError = failure(it, R.string.sharing_change_failed)
            }
        }
    }

    fun addGrant() {
        val (extras, document) = current() ?: return
        val sharing = extras.sharing
        val target = sharing.targets.firstOrNull { it.key == sharing.target }
        val body = nativeGrantBody(target, sharing.level) ?: return
        target ?: return
        val notice = when {
            target.kind == "group" && sharing.level == "edit" -> text(R.string.sharing_group_can_edit, target.label)
            target.kind == "group" -> text(R.string.sharing_group_can_view, target.label)
            sharing.level == "edit" -> text(R.string.sharing_person_can_edit, target.label)
            else -> text(R.string.sharing_person_can_view, target.label)
        }
        changeGrant(nativeAccessPath(document.id), "POST", body, notice) { it.sharing.target = "" }
    }

    fun setLevel(grant: NativeAccessGrant, level: String) {
        val (_, document) = current() ?: return
        if (grant.level == level) return
        val body = nativeGrantLevelBody(level) ?: return
        val label = text(if (level == "edit") R.string.sharing_can_edit else R.string.sharing_can_view)
        changeGrant(nativeAccessPath(document.id, grant.id), "PATCH", body, text(R.string.sharing_level_changed, grant.name, label))
    }

    fun removeGrant(grant: NativeAccessGrant) {
        val (extras, document) = current() ?: return
        extras.sharing.confirmRemove = null
        changeGrant(nativeAccessPath(document.id, grant.id), "DELETE", null, text(R.string.sharing_removed, grant.name))
    }

    // Public links

    private fun reloadLinks(extras: NativeExtrasState, documentId: String, notice: String) {
        val sharing = extras.sharing
        api.async({ NativeShareLink.list(api.request(nativeSharesPath(documentId))) }) { result ->
            if (state.extras !== extras) return@async
            sharing.linkBusy = false
            result.onSuccess { sharing.links = it; sharing.linkNotice = notice }
                .onFailure { sharing.linkError = failure(it, R.string.links_load_failed) }
        }
    }

    fun createLink() {
        val (extras, document) = current() ?: return
        val sharing = extras.sharing
        if (sharing.linkBusy || !canChange) return
        val body = nativeShareLinkBody(sharing.days) ?: return
        sharing.linkBusy = true
        sharing.linkError = ""
        sharing.linkNotice = ""
        api.async({ api.request(nativeSharesPath(document.id), "POST", body) }) { result ->
            if (state.extras !== extras) return@async
            result.onSuccess { json ->
                val url = nativeCreatedLinkUrl(json, "link")
                sharing.createdUrl = url.orEmpty()
                sharing.createdId = json.text("id")
                reloadLinks(extras, document.id, text(if (url == null) R.string.links_created_hidden else R.string.links_created))
            }.onFailure {
                sharing.linkBusy = false
                sharing.linkError = failure(it, R.string.links_create_failed)
            }
        }
    }

    fun revokeLink(link: NativeShareLink) {
        val (extras, document) = current() ?: return
        val sharing = extras.sharing
        sharing.confirmRevoke = null
        if (sharing.linkBusy || !canChange) return
        sharing.linkBusy = true
        sharing.linkError = ""
        sharing.linkNotice = ""
        api.async({ api.request(nativeSharesPath(document.id, link.id), "DELETE") }) { result ->
            if (state.extras !== extras) return@async
            result.onSuccess {
                if (sharing.createdId == link.id) { sharing.createdUrl = ""; sharing.createdId = "" }
                reloadLinks(extras, document.id, text(R.string.links_revoked))
            }.onFailure {
                sharing.linkBusy = false
                sharing.linkError = failure(it, R.string.links_revoke_failed)
            }
        }
    }

    /** Copies a public link; marked sensitive so Android 13+ hides it in the clipboard preview. */
    fun copy(url: String, onDone: (Boolean) -> Unit) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null || url.isBlank()) { onDone(false); return }
        val clip = ClipData.newPlainText(text(R.string.links_new), url)
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        clipboard.setPrimaryClip(clip)
        onDone(true)
    }

    /** Opens the Android share sheet with the link as plain text. */
    fun share(url: String): Boolean {
        if (url.isBlank()) return false
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        return try {
            context.startActivity(Intent.createChooser(send, text(R.string.links_share)))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun copyCreated() {
        val sharing = current()?.first?.sharing ?: return
        copy(sharing.createdUrl) { ok ->
            if (ok) sharing.linkNotice = text(R.string.links_copied) else sharing.linkError = text(R.string.links_copy_failed)
        }
    }

    fun shareCreated() {
        val sharing = current()?.first?.sharing ?: return
        if (!share(sharing.createdUrl)) sharing.linkError = text(R.string.links_share_failed)
    }

    // Bundles (Library selection)

    fun openBundle(ids: List<String>) {
        val bundle = NativeBundleState(ids)
        state.bundle = bundle
        if (canChange) loadBundles(bundle)
    }

    fun loadBundles(bundle: NativeBundleState = state.bundle) {
        api.async({ NativeBundle.list(api.request("/api/share-bundles")) }) { result ->
            if (state.bundle !== bundle) return@async
            result.onSuccess { list ->
                bundle.bundles = list
                scheduleBundlePoll(bundle)
            }.onFailure { bundle.error = failure(it, R.string.bundle_load_failed) }
        }
    }

    /** While a bundle is being prepared, look again every two seconds for up to a minute, as the PWA does. */
    private fun scheduleBundlePoll(bundle: NativeBundleState) {
        if (bundle.bundles?.any { it.active && it.status == "building" } != true || bundle.polls >= 30) return
        bundle.polls += 1
        main.postDelayed({ if (state.bundle === bundle && state.bulkStep == "bundle") loadBundles(bundle) }, 2000)
    }

    fun createBundle() {
        val bundle = state.bundle
        if (bundle.busy || !canChange) return
        val body = nativeBundleBody(bundle.ids, bundle.title, bundle.days) ?: run {
            bundle.error = text(R.string.bundle_too_many)
            return
        }
        bundle.busy = true
        bundle.error = ""
        bundle.copied = false
        api.async({ api.request("/api/share-bundles", "POST", body) }) { result ->
            if (state.bundle !== bundle) return@async
            bundle.busy = false
            result.onSuccess { json ->
                bundle.url = nativeCreatedLinkUrl(json, "bundle").orEmpty()
                bundle.title = ""
                bundle.polls = 0
                loadBundles(bundle)
            }.onFailure { bundle.error = failure(it, R.string.bundle_create_failed) }
        }
    }

    fun revokeBundle(item: NativeBundle) {
        val bundle = state.bundle
        if (bundle.busy || !canChange) return
        bundle.busy = true
        bundle.error = ""
        api.async({ api.request("/api/share-bundles/${item.id}", "DELETE") }) { result ->
            if (state.bundle !== bundle) return@async
            bundle.busy = false
            result.onSuccess { loadBundles(bundle) }.onFailure { bundle.error = failure(it, R.string.bundle_revoke_failed) }
        }
    }

    fun copyBundle() {
        val bundle = state.bundle
        copy(bundle.url) { ok -> if (ok) bundle.copied = true else bundle.error = text(R.string.links_copy_failed) }
    }

    fun shareBundle() {
        val bundle = state.bundle
        if (!share(bundle.url)) bundle.error = text(R.string.links_share_failed)
    }
}

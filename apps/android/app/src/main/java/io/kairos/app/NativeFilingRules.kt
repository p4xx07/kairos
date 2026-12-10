package io.ripiano.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

// ---- Matching phrases (/api/rules for tags, /api/filing-rules for senders and types) ----

/** How a phrase matches, in the PWA's order (the server's MATCH_MODES). */
internal val NATIVE_MATCH_MODES = listOf("phrase", "any", "all", "fuzzy", "regex")

/** One matching phrase for a tag, sender, or document type. [targetId] is the tag, sender, or type it files to. */
internal data class NativeMatchRule(val id: String, val targetId: String, val pattern: String, val match: String) {
    companion object {
        /** Tag rules carry `tag_id`; sender and type rules carry `target_id`. Unknown modes read as "phrase". */
        fun list(json: JSONObject): List<NativeMatchRule> {
            val array = json.optJSONArray("rules") ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.text("id")
                val target = item.text("tag_id").ifBlank { item.text("target_id") }
                val pattern = item.text("pattern").trim()
                if (!nativeIsUuid(id) || !nativeIsUuid(target) || pattern.isEmpty()) null
                else NativeMatchRule(id, target, pattern, item.text("match").takeIf { it in NATIVE_MATCH_MODES } ?: "phrase")
            }
        }
    }
}

/** The filing kind a rule or share belongs to: "tag", "sender", or "type" (the filing screen's kinds). */
internal fun nativeFilingShareKind(kind: String): String? = when (kind) {
    "tag" -> "tag"
    "sender" -> "correspondent"
    "type" -> "document_type"
    else -> null
}

/**
 * The request that adds a matching phrase, as the PWA sends it (field "either"), or null when the phrase is empty or
 * longer than 200 characters, the mode is unknown, or the target is not an id.
 */
internal fun nativeRuleRequest(kind: String, targetId: String, pattern: String, match: String): Pair<String, JSONObject>? {
    val text = pattern.trim()
    if (text.isEmpty() || text.length > 200 || match !in NATIVE_MATCH_MODES || !nativeIsUuid(targetId)) return null
    return when (kind) {
        "tag" -> "/api/rules" to JSONObject().put("tag_id", targetId).put("pattern", text).put("field", "either").put("match", match)
        "sender", "type" -> "/api/filing-rules" to JSONObject().put("kind", nativeFilingShareKind(kind)).put("target_id", targetId)
            .put("pattern", text).put("field", "either").put("match", match)
        else -> null
    }
}

internal fun nativeRuleDeletePath(kind: String, ruleId: String): String? {
    if (!nativeIsUuid(ruleId)) return null
    return when (kind) {
        "tag" -> "/api/rules/$ruleId"
        "sender", "type" -> "/api/filing-rules/$ruleId"
        else -> null
    }
}

// ---- Tag barcodes and matching phrases on a new tag ----

internal enum class NativeBarcodeProblem { LENGTH, CHARACTERS, RESERVED }

/**
 * Mirrors the server's `_tag_barcode_value` with its default settings: printable ASCII up to 100 characters, and not
 * the separator sheet code, an archive-number code, or a "TAG:" code. Empty clears the barcode.
 */
internal fun nativeBarcodeProblem(raw: String): NativeBarcodeProblem? {
    val value = raw.trim()
    if (value.length > 100) return NativeBarcodeProblem.LENGTH
    if (value.any { it.code !in 0x20..0x7e }) return NativeBarcodeProblem.CHARACTERS
    if (value.isEmpty()) return null
    if (value.equals(NATIVE_BARCODE_SEPARATOR, ignoreCase = true) ||
        Regex("${Regex.escape(NATIVE_BARCODE_ASN_PREFIX)}\\s*0*\\d{1,9}", RegexOption.IGNORE_CASE).matches(value) ||
        value.startsWith(NATIVE_BARCODE_TAG_PREFIX, ignoreCase = true)) return NativeBarcodeProblem.RESERVED
    return null
}

/** The server's default barcode words (RIPIANO_BARCODE_SEPARATOR, _ASN_PREFIX, _TAG_PREFIX). */
internal const val NATIVE_BARCODE_SEPARATOR = "PATCHT"
internal const val NATIVE_BARCODE_ASN_PREFIX = "ASN"
internal const val NATIVE_BARCODE_TAG_PREFIX = "TAG:"

internal fun nativeBarcodeBody(raw: String): JSONObject? =
    if (nativeBarcodeProblem(raw) != null) null else JSONObject().put("barcode_value", raw.trim())

/** "invoice, electricity" → up to 20 phrases (the server's limit); null when one is longer than 200 characters or there are too many. */
internal fun nativeTagKeywords(raw: String): List<String>? {
    val values = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (values.size > 20 || values.any { it.length > 200 }) return null
    return values
}

/** Adds the optional matching phrases and barcode to a new tag's body (as the PWA's create form does). */
internal fun nativeWithTagExtras(body: JSONObject, keywords: String, barcode: String): JSONObject? {
    val phrases = nativeTagKeywords(keywords) ?: return null
    if (nativeBarcodeProblem(barcode) != null) return null
    if (phrases.isNotEmpty()) body.put("keywords", JSONArray(phrases))
    if (barcode.isNotBlank()) body.put("barcode_value", barcode.trim())
    return body
}

// ---- Sharing a tag, sender, or type (/api/object-access/<kind>/<id>) ----

internal fun nativeObjectAccessPath(kind: String, objectId: String, grantId: String = ""): String? {
    val shareKind = nativeFilingShareKind(kind) ?: return null
    if (!nativeIsUuid(objectId) || (grantId.isNotEmpty() && !nativeIsUuid(grantId))) return null
    return "/api/object-access/$shareKind/$objectId" + if (grantId.isNotEmpty()) "/$grantId" else ""
}

// ---- State ----

/** The phrases (and for a tag, barcode) dialog, or the share dialog, for one tag, sender, or type. */
internal class NativeFilingDetail(val target: NativeFilingTarget, val mode: String) {
    var pattern by mutableStateOf("")
    var match by mutableStateOf("phrase")
    var barcode by mutableStateOf("")
    var barcodeProblem by mutableStateOf<NativeBarcodeProblem?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var grants by mutableStateOf<List<NativeAccessGrant>>(emptyList())
    var targets by mutableStateOf<List<NativeShareTarget>>(emptyList())
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var shareTarget by mutableStateOf("")
    var level by mutableStateOf("view")
    var confirmRemove by mutableStateOf<NativeAccessGrant?>(null)
}

// ---- Requests ----

/** Matching phrases, tag barcodes, and sharing on the Tags & filing screen. Answers for a closed dialog are dropped. */
internal class NativeFilingRulesActions(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
    private val reload: () -> Unit,
) {
    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun current(detail: NativeFilingDetail) = state.filing.detail === detail

    fun open(target: NativeFilingTarget, mode: String) {
        val filing = state.filing
        if (filing.busy || nativeFilingShareKind(target.kind) == null) return
        val detail = NativeFilingDetail(target, mode)
        if (target.kind == "tag") detail.barcode = filing.tags.firstOrNull { it.id == target.id }?.barcodeValue.orEmpty()
        filing.editing = null
        filing.detail = detail
        if (mode == "share") loadGrants(detail)
    }

    fun close() {
        val detail = state.filing.detail ?: return
        if (!detail.busy) state.filing.detail = null
    }

    private fun change(detail: NativeFilingDetail, path: String, method: String, body: JSONObject?, fallback: Int, notice: String,
                       after: () -> Unit = {}) {
        if (detail.busy) return
        detail.busy = true
        detail.error = ""
        detail.notice = ""
        api.async({ api.request(path, method, body) }) { result ->
            if (!current(detail)) return@async
            detail.busy = false
            result.onSuccess {
                detail.notice = notice
                after()
                reload()
            }.onFailure { detail.error = nativeRequestError(it, text(fallback), text(R.string.filing_manage_forbidden)) }
        }
    }

    fun addRule() {
        val detail = state.filing.detail ?: return
        val (path, body) = nativeRuleRequest(detail.target.kind, detail.target.id, detail.pattern, detail.match) ?: run {
            detail.error = text(R.string.filing_phrase_invalid)
            return
        }
        change(detail, path, "POST", body, R.string.filing_phrase_add_failed, text(R.string.filing_phrase_added)) {
            detail.pattern = ""
            detail.match = "phrase"
        }
    }

    fun removeRule(rule: NativeMatchRule) {
        val detail = state.filing.detail ?: return
        val path = nativeRuleDeletePath(detail.target.kind, rule.id) ?: return
        change(detail, path, "DELETE", null, R.string.filing_phrase_remove_failed, text(R.string.filing_phrase_removed)) {
            state.filing.rules = state.filing.rules.filter { it.id != rule.id }
        }
    }

    fun saveBarcode() {
        val detail = state.filing.detail ?: return
        if (detail.target.kind != "tag") return
        val problem = nativeBarcodeProblem(detail.barcode)
        detail.barcodeProblem = problem
        val body = nativeBarcodeBody(detail.barcode) ?: return
        val value = detail.barcode.trim()
        change(detail, nativeTagPath(detail.target.id), "PATCH", body, R.string.tag_barcode_failed,
            if (value.isEmpty()) text(R.string.tag_barcode_cleared) else text(R.string.tag_barcode_saved, value))
    }

    // Sharing

    fun loadGrants(detail: NativeFilingDetail) {
        if (api.hasToken) {
            // Tokens cannot reach /api/object-access or /api/people; say so instead of failing.
            detail.error = text(R.string.sharing_sign_in_directly)
            return
        }
        val path = nativeObjectAccessPath(detail.target.kind, detail.target.id) ?: return
        if (detail.loading) return
        detail.loading = true
        detail.error = ""
        api.async({
            NativeAccessGrant.list(api.request(path)) to nativeShareTargets(api.request("/api/people"), state.accountName)
        }) { result ->
            if (!current(detail)) return@async
            detail.loading = false
            result.onSuccess { (grants, targets) ->
                detail.grants = grants
                detail.targets = targets
                detail.loaded = true
            }.onFailure {
                detail.error = nativeAccountError(it, api.hasToken, text(R.string.filing_share_load_failed),
                    text(R.string.sharing_sign_in_directly), text(R.string.extras_forbidden))
            }
        }
    }

    private fun changeGrant(path: String, method: String, body: JSONObject?, notice: String) {
        val detail = state.filing.detail ?: return
        val listPath = nativeObjectAccessPath(detail.target.kind, detail.target.id) ?: return
        if (detail.busy || api.hasToken) return
        detail.busy = true
        detail.error = ""
        detail.notice = ""
        api.async({
            api.request(path, method, body)
            NativeAccessGrant.list(api.request(listPath))
        }) { result ->
            if (!current(detail)) return@async
            detail.busy = false
            result.onSuccess { grants ->
                detail.grants = grants
                detail.shareTarget = ""
                detail.notice = notice
            }.onFailure {
                detail.error = nativeAccountError(it, api.hasToken, text(R.string.sharing_change_failed),
                    text(R.string.sharing_sign_in_directly), text(R.string.extras_forbidden))
            }
        }
    }

    fun addGrant() {
        val detail = state.filing.detail ?: return
        val target = detail.targets.firstOrNull { it.key == detail.shareTarget } ?: return
        val body = nativeGrantBody(target, detail.level) ?: return
        val path = nativeObjectAccessPath(detail.target.kind, detail.target.id) ?: return
        val notice = text(if (detail.level == "edit") R.string.filing_shared_edit else R.string.filing_shared_view, target.label)
        changeGrant(path, "POST", body, notice)
    }

    fun setLevel(grant: NativeAccessGrant, level: String) {
        val detail = state.filing.detail ?: return
        if (grant.level == level) return
        val body = nativeGrantLevelBody(level) ?: return
        val path = nativeObjectAccessPath(detail.target.kind, detail.target.id, grant.id) ?: return
        val label = text(if (level == "edit") R.string.filing_level_edit else R.string.sharing_can_view)
        changeGrant(path, "PATCH", body, text(R.string.sharing_level_changed, grant.name, label))
    }

    fun removeGrant(grant: NativeAccessGrant) {
        val detail = state.filing.detail ?: return
        detail.confirmRemove = null
        val path = nativeObjectAccessPath(detail.target.kind, detail.target.id, grant.id) ?: return
        changeGrant(path, "DELETE", null, text(R.string.filing_unshared, grant.name))
    }
}

package io.kairos.app

import android.content.res.Resources
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Locale

// Sources, agents, search by meaning, learned suggestions, and emailing one document: models, request bodies,
// checks, and readable descriptions. Everything here is pure (descriptions take Resources) so it can be tested
// without a server.

// ---- Shared ----

internal enum class NativeSourceProblem {
    NAME, KIND, FOLDER_OWNER, ENDPOINT, BUCKET, REGION, USERNAME, SECRET, SECRET_LONG, BOT_TOKEN, PATH, PATTERNS,
    MAX_SIZE, DATE, PROCESSED, PROCESSED_INSIDE, RETENTION, POLL, TOO_MANY_TAGS,
    CLIENT_ID, CLIENT_SECRET,
    SCOPES, DAYS, PASSWORD, NAME_TAKEN,
    OLLAMA_URL, MODEL,
    RECIPIENTS, ADDRESS, MESSAGE_LONG, SEARCHABLE,
}

/** A request body to send, or the [problem] that kept it from being sent ([detail] names a bad value). */
internal data class NativeSourcesRequest(val body: JSONObject?, val problem: NativeSourceProblem?, val detail: String = "") {
    companion object {
        fun ok(body: JSONObject) = NativeSourcesRequest(body, null)
        fun bad(problem: NativeSourceProblem, detail: String = "") = NativeSourcesRequest(null, problem, detail)
    }
}

private fun objectsOf(array: JSONArray?): List<JSONObject> = (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it) }

private fun texts(array: JSONArray?): List<String> =
    (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf(String::isNotBlank) }

private fun optDouble(json: JSONObject, key: String): Double? =
    if (!json.has(key) || json.isNull(key)) null else json.optDouble(key).takeIf { !it.isNaN() }

private fun optInt(json: JSONObject, key: String): Int? = if (!json.has(key) || json.isNull(key)) null else json.optInt(key)

/** A server id as one path segment. Ids are UUIDs; encoding keeps anything else from changing the path. */
private fun segment(id: String): String = URLEncoder.encode(id, "UTF-8")

/** A whole number typed into a field, or null. */
private fun whole(raw: String): Int? = nativeWholeNumber(raw)

// ---- Sources ----

internal object NativeSourceChoices {
    val KINDS = listOf("s3", "webdav", "folder", "gdrive", "onedrive", "dropbox", "telegram")
    val CLOUD = setOf("gdrive", "onedrive", "dropbox")
    val CREDENTIALS = setOf("s3", "webdav")
    val AFTER = listOf("keep", "move", "delete")
    val ADDRESSING = listOf("path", "virtual")
    val FILE_TYPES = listOf("email", "image", "office", "pdf")
    const val MAX_TAGS = 20
    const val MAX_SIZE_MB = 25
    const val TELEGRAM_MAX_SIZE_MB = 20
}

internal fun nativeCloudLabel(kind: String) = when (kind) {
    "gdrive" -> "Google Drive"
    "onedrive" -> "OneDrive"
    "dropbox" -> "Dropbox"
    else -> ""
}

internal data class NativeSourceChat(val id: Long, val name: String) {
    companion object {
        fun list(array: JSONArray?): List<NativeSourceChat> = objectsOf(array).mapNotNull { json ->
            if (!json.has("id")) null else NativeSourceChat(json.optLong("id"), json.text("name").ifBlank { json.optLong("id").toString() })
        }
    }
}

internal data class NativeSourceStatus(
    val running: Boolean = false, val lastCheckedAt: String = "", val lastError: String = "", val lastImported: Int = 0,
    val totalImported: Int = 0,
)

internal data class NativeSource(
    val id: String, val name: String, val builtin: Boolean = false, val kind: String = "s3", val connected: Boolean? = null,
    val enabled: Boolean = true, val allowedChats: List<NativeSourceChat> = emptyList(),
    val pendingChats: List<NativeSourceChat> = emptyList(), val replyLanguage: String = "en",
    val endpoint: String = "", val region: String = "us-east-1", val bucket: String = "", val addressing: String = "path",
    val username: String = "", val hasSecret: Boolean = false, val path: String = "", val recursive: Boolean = true,
    val includePatterns: String = "", val excludePatterns: String = "", val fileTypes: List<String> = emptyList(),
    val maxSizeMb: Int = 25, val modifiedAfter: String = "", val after: String = "move", val processedPath: String = "processed/",
    val retentionDays: Int = 30, val tagIds: List<String> = emptyList(), val correspondentId: String = "",
    val documentTypeId: String = "", val pollMinutes: Int = 15, val status: NativeSourceStatus = NativeSourceStatus(),
) {
    val cloud: Boolean get() = kind in NativeSourceChoices.CLOUD

    companion object {
        fun fromJson(json: JSONObject): NativeSource? {
            val id = json.text("id")
            if (id.isBlank()) return null
            val status = json.optJSONObject("status") ?: JSONObject()
            return NativeSource(
                id = id, name = json.text("name"), builtin = json.optBoolean("builtin"),
                kind = json.text("kind").takeIf { it in NativeSourceChoices.KINDS } ?: "s3",
                connected = if (json.isNull("connected") || !json.has("connected")) null else json.optBoolean("connected"),
                enabled = json.optBoolean("enabled", true), allowedChats = NativeSourceChat.list(json.optJSONArray("allowed_chats")),
                pendingChats = NativeSourceChat.list(json.optJSONArray("pending_chats")),
                replyLanguage = json.text("reply_language").takeIf { it == "it" } ?: "en",
                endpoint = json.text("endpoint"), region = json.text("region"), bucket = json.text("bucket"),
                addressing = json.text("addressing").takeIf { it in NativeSourceChoices.ADDRESSING } ?: "path",
                username = json.text("username"), hasSecret = json.optBoolean("has_secret"), path = json.text("path"),
                recursive = json.optBoolean("recursive", true), includePatterns = json.text("include_patterns"),
                excludePatterns = json.text("exclude_patterns"), fileTypes = texts(json.optJSONArray("file_types")),
                maxSizeMb = json.optInt("max_size_mb", 25), modifiedAfter = json.text("modified_after"),
                after = json.text("after").takeIf { it in NativeSourceChoices.AFTER } ?: "move",
                processedPath = json.text("processed_path"), retentionDays = json.optInt("retention_days", 30),
                tagIds = texts(json.optJSONArray("tag_ids")), correspondentId = json.text("correspondent_id"),
                documentTypeId = json.text("document_type_id"), pollMinutes = json.optInt("poll_minutes", 15),
                status = NativeSourceStatus(status.optBoolean("running"), status.text("last_checked_at"), status.text("last_error"),
                    status.optInt("last_imported"), status.optInt("total_imported")),
            )
        }
    }
}

/** GET /api/sources: the person's sources and the file types the server can import. */
internal data class NativeSources(val sources: List<NativeSource>, val fileTypes: List<String>) {
    companion object {
        fun fromJson(json: JSONObject) = NativeSources(objectsOf(json.optJSONArray("sources")).mapNotNull(NativeSource::fromJson),
            texts(json.optJSONArray("file_types")).ifEmpty { NativeSourceChoices.FILE_TYPES })
    }
}

/** What a source card says under its name. */
internal enum class NativeSourceState { NOT_CONNECTED, CHECKING, PROBLEM, CHECKED, NOT_CHECKED }

internal fun nativeSourceState(source: NativeSource) = when {
    source.connected == false -> NativeSourceState.NOT_CONNECTED
    source.status.running -> NativeSourceState.CHECKING
    source.status.lastError.isNotBlank() -> NativeSourceState.PROBLEM
    source.status.lastCheckedAt.isNotBlank() -> NativeSourceState.CHECKED
    else -> NativeSourceState.NOT_CHECKED
}

/** The source editor. Numbers stay text while typing; the secret is write-only and never filled in. */
internal data class NativeSourceDraft(
    val id: String = "", val builtin: Boolean = false, val hasSecret: Boolean = false,
    val name: String = "", val kind: String = "s3", val enabled: Boolean = true,
    val endpoint: String = "", val region: String = "us-east-1", val bucket: String = "", val addressing: String = "path",
    val username: String = "", val secret: String = "",
    val path: String = "", val recursive: Boolean = true, val includePatterns: String = "", val excludePatterns: String = "",
    val fileTypes: List<String> = emptyList(), val maxSizeText: String = "25", val modifiedAfter: String = "",
    val after: String = "move", val processedPath: String = "processed/", val retentionText: String = "30",
    val tagIds: List<String> = emptyList(), val correspondentId: String = "", val documentTypeId: String = "",
    val pollText: String = "15", val replyLanguage: String = "en",
) {
    val editing: Boolean get() = id.isNotEmpty()

    /** As the PWA: Telegram keeps files (nothing to move in a chat) and caps size at 20 MB; others default to moving. */
    fun withKind(value: String): NativeSourceDraft {
        val telegram = value == "telegram"
        val size = whole(maxSizeText)
        return copy(kind = value,
            maxSizeText = if (telegram && size != null && size > NativeSourceChoices.TELEGRAM_MAX_SIZE_MB) "20" else maxSizeText,
            after = if (telegram) "keep" else if (after == "keep") "move" else after)
    }

    companion object {
        fun new(language: String) = NativeSourceDraft(replyLanguage = if (language == "it") "it" else "en")

        fun from(source: NativeSource) = NativeSourceDraft(
            id = source.id, builtin = source.builtin, hasSecret = source.hasSecret, name = source.name, kind = source.kind,
            enabled = source.enabled, endpoint = source.endpoint, region = source.region, bucket = source.bucket,
            addressing = source.addressing, username = source.username, path = source.path, recursive = source.recursive,
            includePatterns = source.includePatterns, excludePatterns = source.excludePatterns, fileTypes = source.fileTypes,
            maxSizeText = (if (source.kind == "telegram") minOf(source.maxSizeMb, 20) else source.maxSizeMb).toString(),
            modifiedAfter = source.modifiedAfter, after = source.after, processedPath = source.processedPath,
            retentionText = source.retentionDays.toString(), tagIds = source.tagIds, correspondentId = source.correspondentId,
            documentTypeId = source.documentTypeId, pollText = source.pollMinutes.toString(), replyLanguage = source.replyLanguage)
    }
}

private val telegramToken = Regex("\\d{5,15}:[A-Za-z0-9_-]{30,60}")

/**
 * The server's source checks (source_views._apply), so a mistake is explained before sending. [owner] is whether
 * this sign-in is an admin: only admins may import from a folder on the server.
 */
internal fun nativeSourceRequest(draft: NativeSourceDraft, owner: Boolean): NativeSourcesRequest {
    val name = draft.name.trim()
    if (name.isEmpty() || name.length > 100) return NativeSourcesRequest.bad(NativeSourceProblem.NAME)
    val kind = draft.kind
    if (kind !in NativeSourceChoices.KINDS) return NativeSourcesRequest.bad(NativeSourceProblem.KIND)
    val s3 = kind == "s3"
    val folder = kind == "folder"
    val telegram = kind == "telegram"
    val cloud = kind in NativeSourceChoices.CLOUD
    val credentials = kind in NativeSourceChoices.CREDENTIALS
    if (folder && !owner && !draft.builtin) return NativeSourcesRequest.bad(NativeSourceProblem.FOLDER_OWNER)
    val endpoint = draft.endpoint.trim().trimEnd('/')
    if (draft.endpoint.trim().length > 300 || (credentials && endpoint.isEmpty())) return NativeSourcesRequest.bad(NativeSourceProblem.ENDPOINT)
    if (draft.region.trim().length > 50) return NativeSourcesRequest.bad(NativeSourceProblem.REGION)
    val bucket = draft.bucket.trim()
    if (bucket.length > 100 || (s3 && bucket.isEmpty())) return NativeSourcesRequest.bad(NativeSourceProblem.BUCKET)
    val username = draft.username.trim()
    if (username.length > 200 || (credentials && username.isEmpty())) return NativeSourcesRequest.bad(NativeSourceProblem.USERNAME)
    val takesSecret = !folder && !cloud
    val secret = if (credentials) draft.secret else draft.secret.trim()
    if (takesSecret) {
        if (secret.length > 500) return NativeSourcesRequest.bad(NativeSourceProblem.SECRET_LONG)
        if (secret.isEmpty() && !draft.hasSecret)
            return NativeSourcesRequest.bad(if (telegram) NativeSourceProblem.BOT_TOKEN else NativeSourceProblem.SECRET)
        if (telegram && secret.isNotEmpty() && !telegramToken.matches(secret)) return NativeSourcesRequest.bad(NativeSourceProblem.BOT_TOKEN)
    }
    val path = draft.path.trim().trimStart('/')
    if (draft.path.trim().length > 500) return NativeSourcesRequest.bad(NativeSourceProblem.PATH)
    if (draft.includePatterns.trim().length > 500 || draft.excludePatterns.trim().length > 500)
        return NativeSourcesRequest.bad(NativeSourceProblem.PATTERNS)
    val maxSize = whole(draft.maxSizeText)
    val sizeLimit = if (telegram) NativeSourceChoices.TELEGRAM_MAX_SIZE_MB else NativeSourceChoices.MAX_SIZE_MB
    if (maxSize == null || maxSize !in 1..sizeLimit) return NativeSourcesRequest.bad(NativeSourceProblem.MAX_SIZE)
    val date = draft.modifiedAfter.trim()
    if (date.isNotEmpty() && runCatching { LocalDate.parse(date) }.isFailure) return NativeSourcesRequest.bad(NativeSourceProblem.DATE)
    val after = if (telegram) "keep" else draft.after
    if (after !in NativeSourceChoices.AFTER) return NativeSourcesRequest.bad(NativeSourceProblem.KIND)
    val processed = draft.processedPath.trim().trimStart('/')
    if (draft.processedPath.trim().length > 500) return NativeSourcesRequest.bad(NativeSourceProblem.PROCESSED)
    if (after == "move") {
        if (processed.isEmpty()) return NativeSourcesRequest.bad(NativeSourceProblem.PROCESSED)
        val root = if (path.isNotEmpty()) path.trimEnd('/') + "/" else ""
        if (root.isNotEmpty() && root.startsWith(processed.trimEnd('/') + "/")) return NativeSourcesRequest.bad(NativeSourceProblem.PROCESSED_INSIDE)
    }
    val retention = whole(draft.retentionText)
    if (retention == null || retention !in 0..3650) return NativeSourcesRequest.bad(NativeSourceProblem.RETENTION)
    val poll = whole(draft.pollText)
    if (poll == null || poll !in (if (folder) 1 else 5)..1440) return NativeSourcesRequest.bad(NativeSourceProblem.POLL)
    if (draft.tagIds.distinct().size > NativeSourceChoices.MAX_TAGS) return NativeSourcesRequest.bad(NativeSourceProblem.TOO_MANY_TAGS)
    val body = JSONObject()
        .put("name", name).put("kind", kind).put("enabled", draft.enabled)
        .put("endpoint", endpoint).put("region", draft.region.trim()).put("bucket", bucket)
        .put("addressing", draft.addressing.takeIf { it in NativeSourceChoices.ADDRESSING } ?: "path")
        .put("username", username).put("path", path).put("recursive", if (telegram) false else draft.recursive)
        .put("include_patterns", draft.includePatterns.trim()).put("exclude_patterns", draft.excludePatterns.trim())
        .put("file_types", JSONArray(draft.fileTypes.distinct().sorted())).put("max_size_mb", maxSize)
        .put("modified_after", date.ifEmpty { null } ?: JSONObject.NULL).put("after", after).put("processed_path", processed)
        .put("retention_days", retention).put("tag_ids", JSONArray(draft.tagIds.distinct()))
        .put("correspondent_id", draft.correspondentId.ifEmpty { null } ?: JSONObject.NULL)
        .put("document_type_id", draft.documentTypeId.ifEmpty { null } ?: JSONObject.NULL)
        .put("poll_minutes", poll).put("reply_language", if (draft.replyLanguage == "it") "it" else "en")
    if (takesSecret && secret.isNotEmpty()) body.put("secret", secret)
    return NativeSourcesRequest.ok(body)
}

internal fun nativeSourcePath(id: String) = "/api/sources/${segment(id)}"
internal fun nativeSourceActionPath(id: String, action: String) = "/api/sources/${segment(id)}/$action"

/** POST /api/sources/<id>/chats: allow a waiting Telegram chat or remove one. */
internal fun nativeSourceChatBody(chat: NativeSourceChat, allow: Boolean): JSONObject =
    JSONObject().put(if (allow) "allow" else "remove", chat.id)

internal data class NativeSourceFile(val path: String, val size: Long, val modified: String)

/** POST /api/sources/<id>/preview: what the next check would import, or the Telegram bot it reaches. */
internal data class NativeSourcePreview(
    val ok: Boolean, val matching: List<NativeSourceFile>, val skipped: Map<String, Int>, val alreadyImported: Int,
    val bot: String?, val error: String,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeSourcePreview {
            val skipped = json.optJSONObject("skipped")?.let { map -> map.keys().asSequence().associateWith { map.optInt(it) } }.orEmpty()
            return NativeSourcePreview(json.optBoolean("ok"),
                objectsOf(json.optJSONArray("matching")).map { NativeSourceFile(it.text("path"), it.optLong("size"), it.text("modified")) }
                    .filter { it.path.isNotBlank() },
                skipped.filterValues { it > 0 }, json.optInt("already_imported"),
                if (json.has("bot") && !json.isNull("bot")) json.optString("bot") else null, json.text("error"))
        }
    }
}

/** File sizes as the PWA shows them: MB with one decimal from 1 MB, otherwise whole KB (at least 1). */
internal fun nativeSourceSize(bytes: Long): String = if (bytes >= 1024L * 1024L)
    String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0) else "${maxOf(1L, Math.round(bytes / 1024.0))} KB"

/** The OAuth apps (Google, Microsoft, Dropbox) an admin registers once for cloud drive sources. */
internal data class NativeSourceApp(
    val provider: String, val label: String, val console: String, val clientId: String, val configured: Boolean,
    val fromEnvironment: Boolean,
)

internal data class NativeSourceApps(val redirectUri: String, val providers: List<NativeSourceApp>) {
    companion object {
        fun fromJson(json: JSONObject) = NativeSourceApps(json.text("redirect_uri"), objectsOf(json.optJSONArray("providers")).mapNotNull {
            val provider = it.text("provider").ifBlank { return@mapNotNull null }
            NativeSourceApp(provider, it.text("label").ifBlank { provider }, it.text("console"), it.text("client_id"),
                it.optBoolean("configured"), it.optBoolean("from_environment"))
        })
    }
}

/**
 * PUT /api/source-apps. An empty client ID removes the app. The secret is write-only: sent only when typed, and
 * required when no app is saved yet (the server knows; an admin sees the saved client ID).
 */
internal fun nativeSourceAppRequest(app: NativeSourceApp, clientId: String, clientSecret: String): NativeSourcesRequest {
    val id = clientId.trim()
    if (id.length > 300) return NativeSourcesRequest.bad(NativeSourceProblem.CLIENT_ID)
    if (clientSecret.length > 500) return NativeSourcesRequest.bad(NativeSourceProblem.CLIENT_SECRET)
    if (id.isNotEmpty() && clientSecret.isBlank() && app.clientId.isBlank()) return NativeSourcesRequest.bad(NativeSourceProblem.CLIENT_SECRET)
    val body = JSONObject().put("provider", app.provider).put("client_id", id)
    if (id.isNotEmpty() && clientSecret.isNotBlank()) body.put("client_secret", clientSecret.trim())
    return NativeSourcesRequest.ok(body)
}

// ---- Agents (MCP access) ----

internal object NativeAgentChoices {
    /** Kept in step with archive/agent_views.py SCOPES. */
    val SCOPES = listOf("documents:search", "documents:text", "documents:tag", "documents:filing",
        "documents:upload", "documents:details", "documents:edit", "documents:tasks", "filing:create", "documents:process")
    const val DEFAULT_DAYS = 30
}

internal data class NativeAgentGrant(
    val id: String, val name: String, val scopes: List<String>, val filterTagId: String, val filterTagName: String,
    val expiresAt: String, val revokedAt: String, val revokedReason: String, val lastUsedAt: String, val createdAt: String,
) {
    /** Revoked, or past its expiry: the token no longer works. */
    fun inactive(now: OffsetDateTime = OffsetDateTime.now()): Boolean {
        if (revokedAt.isNotBlank()) return true
        val expires = runCatching { OffsetDateTime.parse(expiresAt) }.getOrNull() ?: return false
        return expires.isBefore(now)
    }

    companion object {
        fun fromJson(json: JSONObject): NativeAgentGrant? {
            val id = json.text("id").ifBlank { return null }
            return NativeAgentGrant(id, json.text("name"), texts(json.optJSONArray("scopes")), json.text("filter_tag_id"),
                json.text("filter_tag_name"), json.text("expires_at"), json.text("revoked_at"), json.text("revoked_reason"),
                json.text("last_used_at"), json.text("created_at"))
        }
    }
}

internal data class NativeAgentEvent(val agent: String, val action: String, val documentTitle: String, val outcome: String, val at: String) {
    companion object {
        /** GET /api/agents/events, newest first. */
        fun list(json: JSONObject): List<NativeAgentEvent> = objectsOf(json.optJSONArray("events")).map {
            NativeAgentEvent(it.text("agent"), it.text("action"), it.text("document_title"), it.text("outcome"), it.text("at"))
        }.sortedByDescending { it.at }
    }
}

/** GET /api/agents. [scopes] are the server's descriptions, for a permission this app does not know yet. */
internal data class NativeAgents(val grants: List<NativeAgentGrant>, val scopes: Map<String, String>) {
    fun active(now: OffsetDateTime = OffsetDateTime.now()) = grants.filterNot { it.inactive(now) }
    fun inactive(now: OffsetDateTime = OffsetDateTime.now()) = grants.filter { it.inactive(now) }

    companion object {
        fun fromJson(json: JSONObject): NativeAgents {
            val scopes = json.optJSONObject("scopes")?.let { map -> map.keys().asSequence().associateWith { map.text(it) } }.orEmpty()
            return NativeAgents(objectsOf(json.optJSONArray("grants")).mapNotNull(NativeAgentGrant::fromJson), scopes)
        }
    }
}

/** The permissions offered when creating an agent: the known ones in order, then any new ones the server lists. */
internal fun nativeAgentScopeChoices(server: Map<String, String>): List<String> =
    NativeAgentChoices.SCOPES + server.keys.filter { it !in NativeAgentChoices.SCOPES }.sorted()

/** POST /api/agents, confirmed with the person's password. The token comes back once in the answer. */
internal fun nativeAgentRequest(name: String, scopes: List<String>, filterTagId: String, daysText: String, password: String,
                                known: Collection<String>, activeNames: Collection<String>): NativeSourcesRequest {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || trimmed.length > 100) return NativeSourcesRequest.bad(NativeSourceProblem.NAME)
    if (activeNames.any { it.trim().equals(trimmed, ignoreCase = true) }) return NativeSourcesRequest.bad(NativeSourceProblem.NAME_TAKEN)
    if (scopes.isEmpty() || scopes.size != scopes.toSet().size || scopes.any { it !in known })
        return NativeSourcesRequest.bad(NativeSourceProblem.SCOPES)
    val days = whole(daysText)
    if (days == null || days !in 1..365) return NativeSourcesRequest.bad(NativeSourceProblem.DAYS)
    if (password.isEmpty()) return NativeSourcesRequest.bad(NativeSourceProblem.PASSWORD)
    return NativeSourcesRequest.ok(JSONObject().put("name", trimmed).put("scopes", JSONArray(scopes))
        .put("filter_tag_id", filterTagId.ifEmpty { null } ?: JSONObject.NULL).put("expires_in_days", days).put("password", password))
}

internal fun nativeAgentPath(id: String) = "/api/agents/${segment(id)}"

/** DELETE with ?forget=1 removes a revoked or expired agent and its activity log; it needs the password. */
internal fun nativeAgentForgetPath(id: String) = "${nativeAgentPath(id)}?forget=1"

internal fun nativeAgentForgetBody(password: String): NativeSourcesRequest =
    if (password.isEmpty()) NativeSourcesRequest.bad(NativeSourceProblem.PASSWORD) else NativeSourcesRequest.ok(JSONObject().put("password", password))

/** Where an MCP client connects, shown next to a new agent token. */
internal fun nativeMcpUrl(origin: String) = origin.trimEnd('/') + "/mcp"

// ---- Search by meaning (admin) ----

internal object NativeSemanticChoices {
    val MODES = listOf("off", "ollama", "nas")
}

internal data class NativeSemanticStatus(
    val mode: String, val ollamaUrl: String, val modelName: String, val keepLoaded: Boolean, val effectiveModel: String,
    val defaultOllama: String, val defaultNas: String, val databaseSupported: Boolean, val storageReady: Boolean,
    val total: Int, val waiting: Int?, val indexed: Int?, val lastError: String, val lastErrorAt: String,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeSemanticStatus {
            val defaults = json.optJSONObject("defaults") ?: JSONObject()
            val documents = json.optJSONObject("documents") ?: JSONObject()
            return NativeSemanticStatus(json.text("mode").takeIf { it in NativeSemanticChoices.MODES } ?: "off",
                json.text("ollama_url"), json.text("model_name"), json.optBoolean("keep_loaded"), json.text("effective_model"),
                defaults.text("ollama"), defaults.text("nas"), json.optBoolean("database_supported"), json.optBoolean("storage_ready"),
                documents.optInt("total"), optInt(documents, "waiting"), optInt(documents, "indexed"), json.text("last_error"),
                json.text("last_error_at"))
        }
    }
}

internal data class NativeSemanticDraft(val mode: String = "off", val url: String = "", val model: String = "", val keep: Boolean = false) {
    companion object {
        fun from(status: NativeSemanticStatus) = NativeSemanticDraft(status.mode, status.ollamaUrl, status.modelName, status.keepLoaded)
    }
}

/** An Ollama address as the server accepts it: http(s), a host, no user name or password, no path. */
internal fun nativeOllamaUrlOk(raw: String): Boolean {
    val url = raw.trim().trimEnd('/')
    if (url.isEmpty()) return true
    return try {
        val uri = URI(url)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") && uri.rawQuery == null && uri.rawFragment == null
    } catch (_: Exception) {
        false
    }
}

/** PATCH /api/semantic-settings (semantic_views._validated). */
internal fun nativeSemanticRequest(draft: NativeSemanticDraft): NativeSourcesRequest {
    if (draft.mode !in NativeSemanticChoices.MODES) return NativeSourcesRequest.bad(NativeSourceProblem.KIND)
    val url = draft.url.trim().trimEnd('/')
    if (draft.url.length > 300 || !nativeOllamaUrlOk(url) || (draft.mode == "ollama" && url.isEmpty()))
        return NativeSourcesRequest.bad(NativeSourceProblem.OLLAMA_URL)
    if (draft.model.trim().length > 200) return NativeSourcesRequest.bad(NativeSourceProblem.MODEL)
    return NativeSourcesRequest.ok(JSONObject().put("mode", draft.mode).put("ollama_url", url).put("model_name", draft.model.trim())
        .put("keep_loaded", draft.keep))
}

// ---- Learned suggestions (local classifier) ----

internal data class NativeLearnedKind(
    val examples: Int, val ready: Boolean, val precision: Double?, val coverage: Double?, val autoPrecision: Double?,
    val autoTested: Int?,
)

internal object NativeLearnedKinds {
    val ALL = listOf("correspondents", "document_types", "tags")
}

/** GET/POST/PATCH /api/filing-model: the person's own learned filing model. */
internal data class NativeFilingModel(
    val status: String, val trainedAt: String, val examples: Int, val threshold: Double, val autoApply: Boolean,
    val autoThreshold: Double, val autoMinPrecision: Double, val autoMinTested: Int, val error: String,
    val metrics: Map<String, NativeLearnedKind>,
) {
    val running: Boolean get() = status == "queued" || status == "training"

    companion object {
        fun fromJson(json: JSONObject): NativeFilingModel {
            val metrics = json.optJSONObject("metrics") ?: JSONObject()
            return NativeFilingModel(json.text("status").ifBlank { "none" }, json.text("trained_at"), json.optInt("examples"),
                json.optDouble("threshold", 0.6).takeIf { !it.isNaN() } ?: 0.6, json.optBoolean("auto_apply"),
                json.optDouble("auto_threshold", 0.9).takeIf { !it.isNaN() } ?: 0.9,
                json.optDouble("auto_min_precision", 0.95).takeIf { !it.isNaN() } ?: 0.95, json.optInt("auto_min_tested", 20),
                json.text("error"),
                NativeLearnedKinds.ALL.mapNotNull { kind ->
                    val item = metrics.optJSONObject(kind) ?: return@mapNotNull null
                    kind to NativeLearnedKind(item.optInt("examples"), item.optBoolean("ready"), optDouble(item, "precision"),
                        optDouble(item, "coverage"), optDouble(item, "auto_precision"), optInt(item, "auto_tested_suggestions"))
                }.toMap())
        }
    }
}

/** How far one kind has come, as LearningPanel describes it. */
internal enum class NativeLearnedState { NOT_LEARNED, NEEDS_EXAMPLES, NOT_CONFIDENT, LEARNED }

internal fun nativeLearnedState(kind: NativeLearnedKind?) = when {
    kind == null -> NativeLearnedState.NOT_LEARNED
    !kind.ready -> NativeLearnedState.NEEDS_EXAMPLES
    kind.precision == null || kind.coverage == null || kind.coverage == 0.0 -> NativeLearnedState.NOT_CONFIDENT
    else -> NativeLearnedState.LEARNED
}

/** Whether one kind meets the automatic-filing bar; [remaining] is how many more test suggestions it needs. */
internal enum class NativeAutoReadiness { NEED_EXAMPLES, NEED_RELEARN, NEED_TESTS, NEED_QUALITY, READY }

internal fun nativeAutoReadiness(kind: NativeLearnedKind?, minPrecision: Double, minTested: Int): Pair<NativeAutoReadiness, Int> = when {
    kind == null || !kind.ready -> NativeAutoReadiness.NEED_EXAMPLES to 0
    kind.autoTested == null -> NativeAutoReadiness.NEED_RELEARN to 0
    kind.autoTested < minTested -> NativeAutoReadiness.NEED_TESTS to (minTested - kind.autoTested)
    kind.autoPrecision == null || kind.autoPrecision < minPrecision -> NativeAutoReadiness.NEED_QUALITY to 0
    else -> NativeAutoReadiness.READY to 0
}

internal fun nativeAutoApplyBody(enabled: Boolean): JSONObject = JSONObject().put("auto_apply", enabled)

internal fun nativePercent(value: Double?): Int = Math.round((value ?: 0.0) * 100).toInt()

// ---- Email one document ----

internal data class NativeEmailSend(val id: String, val recipients: String, val status: String, val detail: String, val createdAt: String)

/** GET /api/documents/<id>/email: whether sending is on, the sender address, and recent sends. */
internal data class NativeDocumentEmail(val configured: Boolean, val fromEmail: String, val sends: List<NativeEmailSend>) {
    val queued: Boolean get() = sends.any { it.status == "queued" }

    companion object {
        fun fromJson(json: JSONObject) = NativeDocumentEmail(json.optBoolean("configured"), json.text("from_email"),
            objectsOf(json.optJSONArray("sends")).mapNotNull {
                val id = it.text("id").ifBlank { return@mapNotNull null }
                NativeEmailSend(id, it.text("recipients"), it.text("status").takeIf { s -> s in setOf("queued", "sent", "failed") } ?: "queued",
                    it.text("detail"), it.text("created_at"))
            })
    }
}

private val emailAddress = Regex("[^@\\s,\"<>]+@[^@\\s,\"<>]+\\.[^@\\s,\"<>]+")

internal fun nativeDocumentEmailPath(documentId: String) = "/api/documents/${segment(documentId)}/email"

/** POST /api/documents/<id>/email (bundle_views.document_email): 1–10 addresses, a short message, which file. */
internal fun nativeDocumentEmailRequest(to: String, message: String, attachment: String, searchableReady: Boolean): NativeSourcesRequest {
    if (to.length > 1000) return NativeSourcesRequest.bad(NativeSourceProblem.RECIPIENTS)
    val recipients = to.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (recipients.size !in 1..10) return NativeSourcesRequest.bad(NativeSourceProblem.RECIPIENTS)
    recipients.firstOrNull { !emailAddress.matches(it) }?.let { return NativeSourcesRequest.bad(NativeSourceProblem.ADDRESS, it) }
    if (message.length > 2000) return NativeSourcesRequest.bad(NativeSourceProblem.MESSAGE_LONG)
    if (attachment !in setOf("original", "searchable")) return NativeSourcesRequest.bad(NativeSourceProblem.KIND)
    if (attachment == "searchable" && !searchableReady) return NativeSourcesRequest.bad(NativeSourceProblem.SEARCHABLE)
    return NativeSourcesRequest.ok(JSONObject().put("to", to).put("message", message).put("attachment", attachment))
}

// ---- Readable text ----

/** Descriptions for source cards, agent activity, and learned suggestions. */
internal class NativeSourcesText(private val res: Resources) {
    private fun s(id: Int, vararg args: Any) = res.getString(id, *args)
    private fun p(id: Int, count: Int, vararg args: Any) = res.getQuantityString(id, count, *args)

    private fun every(minutes: Int) = p(R.plurals.src_checked_every, minutes, minutes)

    /** The PWA's one-line summary of a source. */
    fun source(source: NativeSource): String {
        if (source.kind == "telegram") {
            val chats = source.allowedChats.size
            return s(R.string.src_describe_telegram, if (chats > 0) p(R.plurals.src_allowed_chats, chats, chats) else s(R.string.src_no_chat_yet))
        }
        if (source.builtin) {
            val after = when (source.after) {
                "delete" -> s(R.string.src_builtin_removed)
                "move" -> s(R.string.src_builtin_moved, source.processedPath)
                else -> s(R.string.src_builtin_left)
            }
            return s(R.string.src_describe_builtin, if (source.recursive) s(R.string.src_subfolders_too) else "", after, every(source.pollMinutes))
        }
        val where = when {
            source.cloud -> "${nativeCloudLabel(source.kind)} /${source.path}"
            source.kind == "folder" -> s(R.string.src_mounted_folder, source.path)
            source.kind == "webdav" -> "${runCatching { URI(source.endpoint).host }.getOrNull() ?: source.endpoint}/${source.path}"
            else -> "${source.bucket}/${source.path}"
        }
        val after = when (source.after) {
            "move" -> s(R.string.src_then_moved, source.processedPath) +
                if (source.retentionDays > 0) p(R.plurals.src_deleted_after, source.retentionDays, source.retentionDays) else ""
            "delete" -> s(R.string.src_then_deleted)
            else -> s(R.string.src_left_in_place)
        }
        return s(R.string.src_describe_external, where,
            s(if (source.recursive) R.string.src_including_subfolders else R.string.src_this_folder_only),
            if (source.includePatterns.isNotBlank()) s(R.string.src_names_like, source.includePatterns) else "", after, every(source.pollMinutes))
    }

    fun status(source: NativeSource, time: (String) -> String): String = when (nativeSourceState(source)) {
        NativeSourceState.NOT_CONNECTED -> s(R.string.src_not_connected)
        NativeSourceState.CHECKING -> s(R.string.src_checking_now)
        NativeSourceState.PROBLEM -> s(R.string.src_problem, source.status.lastError)
        NativeSourceState.CHECKED -> s(R.string.src_last_checked, time(source.status.lastCheckedAt), source.status.lastImported,
            source.status.totalImported)
        NativeSourceState.NOT_CHECKED -> s(R.string.src_not_checked)
    }

    fun kind(kind: String) = when (kind) {
        "s3" -> s(R.string.src_kind_s3)
        "webdav" -> s(R.string.src_kind_webdav)
        "folder" -> s(R.string.src_kind_folder)
        "telegram" -> s(R.string.src_kind_telegram)
        else -> nativeCloudLabel(kind)
    }

    fun fileType(value: String) = when (value) {
        "pdf" -> "PDF"
        "image" -> s(R.string.src_type_image)
        "office" -> s(R.string.src_type_office)
        "email" -> s(R.string.src_type_email)
        else -> value
    }

    fun after(value: String) = when (value) {
        "keep" -> s(R.string.src_after_keep)
        "delete" -> s(R.string.src_after_delete)
        else -> s(R.string.src_after_move)
    }

    fun scope(scope: String, server: Map<String, String>) = when (scope) {
        "documents:search" -> s(R.string.agent_scope_search)
        "documents:text" -> s(R.string.agent_scope_text)
        "documents:tag" -> s(R.string.agent_scope_tag)
        "documents:filing" -> s(R.string.agent_scope_filing)
        "documents:upload" -> s(R.string.agent_scope_upload)
        "documents:details" -> s(R.string.agent_scope_details)
        "documents:edit" -> s(R.string.agent_scope_edit)
        "documents:tasks" -> s(R.string.agent_scope_tasks)
        "filing:create" -> s(R.string.agent_scope_create)
        "documents:process" -> s(R.string.agent_scope_process)
        else -> server[scope]?.takeIf { it.isNotBlank() } ?: scope
    }

    fun grantState(grant: NativeAgentGrant, date: (String) -> String): String = when {
        grant.revokedAt.isNotBlank() -> when (grant.revokedReason) {
            "password_changed" -> s(R.string.agent_revoked_password)
            "account_off" -> s(R.string.agent_revoked_account_off)
            else -> s(R.string.agent_revoked)
        }
        grant.inactive() -> s(R.string.agent_expired, date(grant.expiresAt))
        else -> s(R.string.agent_active, date(grant.expiresAt))
    }

    fun tool(action: String) = when (action) {
        "upload_document" -> s(R.string.agent_tool_upload)
        "receive_upload_chunk" -> s(R.string.agent_tool_receive_chunk)
        "get_document" -> s(R.string.agent_tool_details)
        "update_document_details" -> s(R.string.agent_tool_edit)
        "set_document_follow_up" -> s(R.string.agent_tool_tasks)
        "add_document_note" -> s(R.string.agent_tool_note)
        "list_custom_fields" -> s(R.string.agent_tool_fields)
        "create_filing_option" -> s(R.string.agent_tool_create)
        "retry_document_processing" -> s(R.string.agent_tool_process)
        "search_documents" -> s(R.string.agent_tool_search)
        "get_document_text" -> s(R.string.agent_tool_text)
        "semantic_search" -> s(R.string.agent_tool_semantic)
        "list_tags" -> s(R.string.agent_tool_list_tags)
        "change_document_tags" -> s(R.string.agent_tool_change_tags)
        "list_filing_options" -> s(R.string.agent_tool_list_filing)
        "set_document_filing" -> s(R.string.agent_tool_set_filing)
        else -> s(R.string.agent_tool_unknown, action.replace('_', ' '))
    }

    fun outcome(value: String) = when (value) {
        "ok" -> s(R.string.agent_outcome_ok)
        "denied" -> s(R.string.agent_outcome_denied)
        "error" -> s(R.string.agent_outcome_error)
        else -> value
    }

    fun learnedKind(kind: String) = when (kind) {
        "correspondents" -> s(R.string.learn_kind_senders)
        "document_types" -> s(R.string.learn_kind_types)
        else -> s(R.string.learn_kind_tags)
    }

    fun learned(kind: String, metrics: NativeLearnedKind?): String = when (nativeLearnedState(metrics)) {
        NativeLearnedState.NOT_LEARNED -> s(R.string.learn_not_learned)
        NativeLearnedState.NEEDS_EXAMPLES -> s(when (kind) {
            "correspondents" -> R.string.learn_needs_senders
            "document_types" -> R.string.learn_needs_types
            else -> R.string.learn_needs_tags
        })
        NativeLearnedState.NOT_CONFIDENT -> (metrics?.examples ?: 0).let { p(R.plurals.learn_not_confident, it, it) }
        NativeLearnedState.LEARNED -> (metrics?.examples ?: 0).let {
            p(R.plurals.learn_learned, it, it, nativePercent(metrics?.precision), nativePercent(metrics?.coverage))
        }
    }

    fun auto(metrics: NativeLearnedKind?, model: NativeFilingModel): String {
        val (state, remaining) = nativeAutoReadiness(metrics, model.autoMinPrecision, model.autoMinTested)
        return when (state) {
            NativeAutoReadiness.NEED_EXAMPLES -> s(R.string.learn_auto_need_examples)
            NativeAutoReadiness.NEED_RELEARN -> s(R.string.learn_auto_need_relearn)
            NativeAutoReadiness.NEED_TESTS -> p(R.plurals.learn_auto_need_tests, remaining, remaining)
            NativeAutoReadiness.NEED_QUALITY -> s(R.string.learn_auto_need_quality)
            NativeAutoReadiness.READY -> s(R.string.learn_auto_ready)
        }
    }

    fun emailStatus(send: NativeEmailSend) = when (send.status) {
        "sent" -> s(R.string.email_doc_sent_to, send.recipients)
        "failed" -> s(R.string.email_doc_not_sent_to, send.recipients)
        else -> s(R.string.email_doc_sending_to, send.recipients)
    }
}

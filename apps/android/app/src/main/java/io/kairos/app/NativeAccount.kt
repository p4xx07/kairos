package io.kairos.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// Account security, people and groups, backups, and background jobs: models, request bodies, and checks.
// Everything here is pure so it can be tested without a server.

// ---- Who may see what ----

/**
 * What this sign-in may manage. A personal API token cannot reach account, people, or backup routes (the server
 * answers 403), so those screens explain that instead of calling them. People and backups are for admins only.
 */
internal data class NativeAccountAccess(val security: Boolean, val people: Boolean, val backups: Boolean)

internal fun nativeAccountAccess(usingToken: Boolean, owner: Boolean) =
    NativeAccountAccess(security = !usingToken, people = !usingToken && owner, backups = !usingToken && owner)

/** True when GET /api/session says this is a signed-in admin. */
internal fun nativeSessionOwner(json: JSONObject) = json.optBoolean("authenticated") && json.optBoolean("owner")

/**
 * The message for a failed account request. A 403 on a token sign-in is always the "sign in directly" explanation:
 * the server's own wording talks about API tokens, which is less useful on a phone.
 */
internal fun nativeAccountError(error: Throwable, usingToken: Boolean, fallback: String, signInDirectly: String, forbidden: String): String {
    val api = error as? NativeApiException ?: return fallback
    if (api.status == 403 && usingToken) return signInDirectly
    return nativeRequestError(error, fallback, forbidden)
}

// ---- Checked requests ----

internal enum class NativeAccountProblem {
    PASSWORD_MISSING, PASSWORD_SHORT, PASSWORD_LONG, MISMATCH, CODE, TOKEN_NAME, EXPIRY, USERNAME, USERNAME_CHARS,
    PERSON_NAME, GROUP_NAME, GROUP_TAKEN, UNCHANGED,
}

/** A request body to send, or the [problem] that kept it from being sent. */
internal data class NativeAccountRequest(val body: JSONObject?, val problem: NativeAccountProblem?) {
    companion object {
        fun ok(body: JSONObject) = NativeAccountRequest(body, null)
        fun bad(problem: NativeAccountProblem) = NativeAccountRequest(null, problem)
    }
}

/** The server's length rules (password_rules.py). It also refuses common, guessable, or username-like passwords. */
internal const val NATIVE_PASSWORD_MIN = 12
internal const val NATIVE_PASSWORD_MAX = 128

private fun passwordLengthProblem(password: String): NativeAccountProblem? = when {
    password.length < NATIVE_PASSWORD_MIN -> NativeAccountProblem.PASSWORD_SHORT
    password.length > NATIVE_PASSWORD_MAX -> NativeAccountProblem.PASSWORD_LONG
    else -> null
}

/** POST /api/account/password. Other devices are signed out; this one stays signed in. */
internal fun nativePasswordChangeRequest(current: String, next: String, repeat: String): NativeAccountRequest {
    if (current.isEmpty()) return NativeAccountRequest.bad(NativeAccountProblem.PASSWORD_MISSING)
    passwordLengthProblem(next)?.let { return NativeAccountRequest.bad(it) }
    if (next != repeat) return NativeAccountRequest.bad(NativeAccountProblem.MISMATCH)
    return NativeAccountRequest.ok(JSONObject().put("current_password", current).put("new_password", next))
}

/** POST /api/account/security/setup: the password confirms it is you before a new secret is made. */
internal fun nativeTwoFactorSetupRequest(password: String): NativeAccountRequest =
    if (password.isEmpty()) NativeAccountRequest.bad(NativeAccountProblem.PASSWORD_MISSING)
    else NativeAccountRequest.ok(JSONObject().put("password", password))

/** POST /api/account/security/enable: the newest six-digit code from the authenticator app (spaces are ignored). */
internal fun nativeTwoFactorEnableRequest(code: String): NativeAccountRequest {
    val digits = code.filterNot { it.isWhitespace() }
    if (digits.length != 6 || !digits.all { it in '0'..'9' }) return NativeAccountRequest.bad(NativeAccountProblem.CODE)
    return NativeAccountRequest.ok(JSONObject().put("code", digits))
}

/** POST …/disable or …/recovery-codes: password plus an authenticator or recovery code. */
internal fun nativeTwoFactorConfirmRequest(password: String, code: String): NativeAccountRequest {
    if (password.isEmpty()) return NativeAccountRequest.bad(NativeAccountProblem.PASSWORD_MISSING)
    val trimmed = code.trim()
    if (trimmed.isEmpty() || trimmed.length > 32) return NativeAccountRequest.bad(NativeAccountProblem.CODE)
    return NativeAccountRequest.ok(JSONObject().put("password", password).put("code", trimmed))
}

// ---- Two-step sign-in ----

internal data class NativeSecurityStatus(val twoFactor: Boolean, val recoveryRemaining: Int) {
    companion object {
        fun fromJson(json: JSONObject) = NativeSecurityStatus(json.optBoolean("two_factor"),
            json.optInt("recovery_remaining").coerceAtLeast(0))
    }
}

/** Single-use recovery codes from enable or regenerate; shown once. */
internal fun nativeRecoveryCodes(json: JSONObject): List<String> = json.optJSONArray("recovery_codes")?.let { array ->
    (0 until array.length()).mapNotNull { index -> array.optString(index).trim().takeIf { it.isNotEmpty() && it.length <= 64 } }
} ?: emptyList()

/** One horizontal run of dark QR modules: [length] modules starting at column [x] of row [y]. */
internal data class NativeQrRun(val x: Int, val y: Int, val length: Int)

/** A QR code as a square of [size] modules (quiet zone included). */
internal data class NativeQrCode(val size: Int, val runs: List<NativeQrRun>)

private val svgPathTag = Regex("<path\\b([^>]*)>")
private val svgAttribute = Regex("\\b([a-z-]+)=\"([^\"]*)\"")
private val svgPathToken = Regex("[A-Za-z]|-?[0-9]*\\.?[0-9]+")

/**
 * Reads the QR code the server draws (segno's inline SVG: one stroked path of "M x y.5 h n m dx dy" runs, scaled)
 * without an SVG library. Returns null for anything else, and the screen then shows the key and link only.
 */
internal fun nativeQrFromSvg(svg: String): NativeQrCode? {
    if (svg.length > 200_000) return null
    val paths = svgPathTag.findAll(svg).map { tag -> svgAttribute.findAll(tag.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] } }
    val data = paths.firstOrNull { it.containsKey("stroke") && it.containsKey("d") }?.get("d") ?: return null
    val tokens = svgPathToken.findAll(data).map { it.value }.toList()
    var x = 0.0
    var y = 0.0
    var index = 0
    val runs = mutableListOf<NativeQrRun>()
    fun number(): Double? = tokens.getOrNull(index)?.toDoubleOrNull()?.also { index += 1 }
    var command = ""
    while (index < tokens.size) {
        val token = tokens[index]
        if (token.first().isLetter()) { command = token; index += 1 }
        when (command) {
            "M", "m" -> {
                val dx = number() ?: return null
                val dy = number() ?: return null
                if (command == "M") { x = dx; y = dy } else { x += dx; y += dy }
            }
            "h", "H" -> {
                val value = number() ?: return null
                val end = if (command == "h") x + value else value
                val start = minOf(x, end)
                val length = kotlin.math.abs(end - x)
                val row = kotlin.math.floor(y)
                if (length < 0.5 || start < 0 || row < 0 || start != kotlin.math.floor(start)) return null
                runs += NativeQrRun(start.toInt(), row.toInt(), Math.round(length).toInt())
                x = end
            }
            else -> return null
        }
    }
    if (runs.isEmpty()) return null
    val extent = runs.maxOf { maxOf(it.x + it.length, it.y + 1) }
    val attributes = svgAttribute.findAll(svg.substringBefore("<path")).associate { it.groupValues[1] to it.groupValues[2] }
    val scale = Regex("scale\\(([0-9.]+)\\)").find(svg)?.groupValues?.get(1)?.toDoubleOrNull()
    val width = attributes["width"]?.toDoubleOrNull()
    val declared = if (scale != null && scale > 0 && width != null) Math.round(width / scale).toInt() else 0
    val size = if (declared >= extent) declared else extent + 4
    if (size !in 21..250) return null
    return NativeQrCode(size, runs)
}

private val base32 = Regex("[A-Z2-7]{16,128}")

/** The authenticator secret and link from POST /api/account/security/setup. */
internal data class NativeTwoFactorSetup(val secret: String, val uri: String, val qr: NativeQrCode?) {
    /** The secret in groups of four, easier to type into an authenticator app. */
    val groupedSecret: String get() = secret.chunked(4).joinToString(" ")

    companion object {
        fun fromJson(json: JSONObject): NativeTwoFactorSetup? {
            val secret = json.text("secret").trim()
            if (!base32.matches(secret)) return null
            val uri = json.text("uri").trim().takeIf { nativeOtpauthUriValid(it) }.orEmpty()
            return NativeTwoFactorSetup(secret, uri, nativeQrFromSvg(json.text("qr_svg")))
        }
    }
}

/** Only a TOTP link is handed to another app; anything else is not opened. */
internal fun nativeOtpauthUriValid(uri: String) = uri.startsWith("otpauth://totp/") && uri.length <= 2000 &&
    uri.none { it.isWhitespace() || it.code < 32 }

// ---- Personal API tokens ----

internal val NATIVE_TOKEN_EXPIRY_DAYS = listOf(7, 30, 90, 180, 365)
internal const val NATIVE_TOKEN_DEFAULT_DAYS = 90

internal data class NativeApiTokenInfo(
    val id: String, val name: String, val prefix: String, val createdAt: String, val expiresAt: String,
    val lastUsedAt: String, val active: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeApiTokenInfo? {
            val id = json.text("id")
            if (!isAccountUuid(id)) return null
            return NativeApiTokenInfo(id, json.text("name").ifBlank { json.text("prefix") }, json.text("prefix"),
                json.text("created_at"), json.text("expires_at"), json.text("last_used_at"), json.optBoolean("active", true))
        }

        fun list(json: JSONObject): List<NativeApiTokenInfo> = objects(json.optJSONArray("tokens")).mapNotNull(::fromJson)
    }
}

/** POST /api/account/tokens: a name (1–100 characters), 1–365 days, and the password. */
internal fun nativeTokenCreateRequest(name: String, days: Int, password: String): NativeAccountRequest {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || trimmed.length > 100) return NativeAccountRequest.bad(NativeAccountProblem.TOKEN_NAME)
    if (days !in 1..365) return NativeAccountRequest.bad(NativeAccountProblem.EXPIRY)
    if (password.isEmpty()) return NativeAccountRequest.bad(NativeAccountProblem.PASSWORD_MISSING)
    return NativeAccountRequest.ok(JSONObject().put("name", trimmed).put("expires_in_days", days).put("password", password))
}

/** The new token from the create response (shown once), or null when it does not look like one. */
internal fun nativeCreatedToken(json: JSONObject): String? = json.text("token").takeIf { token ->
    nativeHasPrefix(token, NATIVE_TOKEN_PREFIXES) && token.length in 30..99 && token.drop(4).all { it.isLetterOrDigit() || it == '-' || it == '_' }
}

internal fun nativeTokenPath(id: String): String {
    require(isAccountUuid(id)) { "Invalid token id" }
    return "/api/account/tokens/$id"
}

// ---- People and groups ----

internal data class NativePerson(
    val id: Int, val username: String, val name: String, val isActive: Boolean, val isAdmin: Boolean,
    val lastLogin: String, val groups: Set<Int>,
) {
    val label: String get() = name.ifBlank { username }

    companion object {
        fun fromJson(json: JSONObject): NativePerson? {
            val id = json.optInt("id", -1)
            val username = json.text("username")
            if (id < 0 || username.isBlank()) return null
            return NativePerson(id, username, json.text("name"), json.optBoolean("is_active", true), json.optBoolean("is_admin"),
                json.text("last_login"), ints(json.optJSONArray("groups")))
        }
    }
}

internal data class NativeGroup(val id: Int, val name: String, val memberIds: Set<Int>) {
    companion object {
        fun fromJson(json: JSONObject): NativeGroup? {
            val id = json.optInt("id", -1)
            val name = json.text("name")
            if (id < 0 || name.isBlank()) return null
            return NativeGroup(id, name, ints(json.optJSONArray("member_ids")))
        }
    }
}

/** GET /api/people. [admin] false means this sign-in only sees names (for sharing) and cannot manage anyone. */
internal data class NativePeople(val people: List<NativePerson>, val groups: List<NativeGroup>, val admin: Boolean) {
    companion object {
        fun fromJson(json: JSONObject) = NativePeople(objects(json.optJSONArray("people")).mapNotNull(NativePerson::fromJson),
            objects(json.optJSONArray("groups")).mapNotNull(NativeGroup::fromJson), json.optBoolean("admin"))
    }
}

private val usernamePattern = Regex("[\\w.@+-]+")

/** POST /api/people, confirmed with the admin's own password. */
internal fun nativeAddPersonRequest(
    username: String, name: String, password: String, groupIds: Set<Int>, adminPassword: String, people: List<NativePerson>,
): NativeAccountRequest {
    val user = username.trim()
    if (user.isEmpty() || user.length > 150) return NativeAccountRequest.bad(NativeAccountProblem.USERNAME)
    if (!usernamePattern.matches(user)) return NativeAccountRequest.bad(NativeAccountProblem.USERNAME_CHARS)
    if (people.any { it.username.equals(user, ignoreCase = true) }) return NativeAccountRequest.bad(NativeAccountProblem.USERNAME)
    if (name.trim().length > 150) return NativeAccountRequest.bad(NativeAccountProblem.PERSON_NAME)
    passwordLengthProblem(password)?.let { return NativeAccountRequest.bad(it) }
    if (adminPassword.isEmpty()) return NativeAccountRequest.bad(NativeAccountProblem.PASSWORD_MISSING)
    return NativeAccountRequest.ok(JSONObject().put("username", user).put("name", name.trim()).put("password", password)
        .put("groups", JSONArray(groupIds.sorted())).put("current_password", adminPassword))
}

/** PATCH /api/people/<id> with a new password for someone else. */
internal fun nativeResetPasswordRequest(password: String, adminPassword: String): NativeAccountRequest {
    passwordLengthProblem(password)?.let { return NativeAccountRequest.bad(it) }
    if (adminPassword.isEmpty()) return NativeAccountRequest.bad(NativeAccountProblem.PASSWORD_MISSING)
    return NativeAccountRequest.ok(JSONObject().put("password", password).put("current_password", adminPassword))
}

/** PATCH /api/people/<id> turning the account on or off. */
internal fun nativeSetActiveRequest(active: Boolean, adminPassword: String): NativeAccountRequest =
    if (adminPassword.isEmpty()) NativeAccountRequest.bad(NativeAccountProblem.PASSWORD_MISSING)
    else NativeAccountRequest.ok(JSONObject().put("is_active", active).put("current_password", adminPassword))

/** PATCH /api/people/<id> with the person's full group list after joining or leaving [groupId]. */
internal fun nativeMembershipBody(person: NativePerson, groupId: Int, member: Boolean): JSONObject {
    val groups = if (member) person.groups + groupId else person.groups - groupId
    return JSONObject().put("groups", JSONArray(groups.sorted()))
}

/** POST /api/groups, or PATCH /api/groups/<id> when [renaming] is given. */
internal fun nativeGroupRequest(name: String, groups: List<NativeGroup>, renaming: NativeGroup? = null): NativeAccountRequest {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || trimmed.length > 150) return NativeAccountRequest.bad(NativeAccountProblem.GROUP_NAME)
    if (renaming != null && trimmed == renaming.name) return NativeAccountRequest.bad(NativeAccountProblem.UNCHANGED)
    if (groups.any { it.id != renaming?.id && it.name.equals(trimmed, ignoreCase = true) })
        return NativeAccountRequest.bad(NativeAccountProblem.GROUP_TAKEN)
    return NativeAccountRequest.ok(JSONObject().put("name", trimmed))
}

internal fun nativePersonPath(id: Int): String { require(id >= 0); return "/api/people/$id" }
internal fun nativeGroupPath(id: Int): String { require(id >= 0); return "/api/groups/$id" }

/** The server refuses resetting your own password (use Security) or another admin's. */
internal fun nativeCanResetPassword(person: NativePerson, currentUsername: String) =
    !person.username.equals(currentUsername, ignoreCase = true) && !person.isAdmin

/** You cannot turn your own account off. */
internal fun nativeCanToggleAccount(person: NativePerson, currentUsername: String) =
    !person.username.equals(currentUsername, ignoreCase = true)

// ---- Backups ----

internal data class NativeBackupRun(
    val id: String, val status: String, val trigger: String, val snapshotName: String, val error: String,
    val createdAt: String, val canCancel: Boolean, val canRetry: Boolean, val retryOf: String,
) {
    companion object {
        fun fromJson(json: JSONObject): NativeBackupRun? {
            val id = json.text("id")
            if (!isAccountUuid(id)) return null
            return NativeBackupRun(id, json.text("status"), json.text("trigger"), json.text("snapshot_name"), json.text("error"),
                json.text("created_at"), json.optBoolean("can_cancel"), json.optBoolean("can_retry"), json.text("retry_of"))
        }
    }
}

internal data class NativeBackups(val schedule: String, val runs: List<NativeBackupRun>) {
    /** The newest backup that finished. */
    val lastComplete: NativeBackupRun? get() = runs.filter { it.status == "complete" }.maxByOrNull { it.createdAt }

    /** A queued or running backup; "Back up now" waits for it. */
    val active: NativeBackupRun? get() = runs.firstOrNull { it.status == "pending" || it.status == "running" }

    companion object {
        fun fromJson(json: JSONObject) = NativeBackups(json.text("schedule"),
            objects(json.optJSONArray("runs")).mapNotNull(NativeBackupRun::fromJson))
    }
}

internal fun nativeBackupActionPath(id: String, action: String): String {
    require(isAccountUuid(id) && action in setOf("cancel", "retry")) { "Invalid backup action" }
    return "/api/backups/$id/$action"
}

// ---- Browse copies (/api/browse-exports, admins) ----

/** A readable copy of the archive, grouped by year and tag, built in a folder on the server. */
internal data class NativeBrowseRun(
    val id: String, val status: String, val documentCount: Int, val folder: String, val error: String, val createdAt: String,
    val canCancel: Boolean, val canRetry: Boolean,
) {
    companion object {
        fun list(json: JSONObject): List<NativeBrowseRun> = objects(json.optJSONArray("runs")).mapNotNull { item ->
            val id = item.text("id")
            if (!isAccountUuid(id)) null
            else NativeBrowseRun(id, item.text("status"), item.optInt("document_count").coerceAtLeast(0),
                if (item.isNull("folder")) "" else item.text("folder"), item.text("error"), item.text("created_at"),
                item.optBoolean("can_cancel"), item.optBoolean("can_retry"))
        }
    }
}

/** Only one browse copy runs at a time; "Build browse copy" and Retry wait for it (as in the PWA). */
internal fun nativeBrowseActive(runs: List<NativeBrowseRun>): Boolean = runs.any { it.status == "pending" || it.status == "running" }

internal fun nativeBrowseActionPath(id: String, action: String): String {
    require(isAccountUuid(id) && action in setOf("cancel", "retry")) { "Invalid browse copy action" }
    return "/api/browse-exports/$id/$action"
}

// ---- Background jobs ----

internal data class NativeWaitingJob(
    val id: String, val title: String, val state: String, val since: String, val canCancel: Boolean, val canRetry: Boolean,
)

internal data class NativeFailedJob(val id: String, val title: String, val error: String, val at: String)
internal data class NativePurgeJob(val id: String, val status: String, val error: String, val at: String, val canRetry: Boolean)
internal data class NativeTrainingJob(val status: String, val error: String, val at: String, val canRetry: Boolean)
internal data class NativeWorkflowFailure(val workflow: String, val documentTitle: String, val detail: String, val at: String)

/** GET /api/jobs: this person's background work that is waiting or needs attention. */
internal data class NativeJobs(
    val problem: String, val waitingTotal: Int, val waiting: List<NativeWaitingJob>, val failedTotal: Int,
    val failed: List<NativeFailedJob>, val purges: List<NativePurgeJob>, val training: NativeTrainingJob?,
    val workflowFailures: List<NativeWorkflowFailure>,
) {
    val empty: Boolean get() = waiting.isEmpty() && failed.isEmpty() && purges.isEmpty() && training == null && workflowFailures.isEmpty()

    companion object {
        fun fromJson(json: JSONObject): NativeJobs {
            val waiting = json.optJSONObject("documents_waiting") ?: JSONObject()
            val failed = json.optJSONObject("documents_failed") ?: JSONObject()
            return NativeJobs(
                json.optJSONObject("processing")?.text("problem").orEmpty(),
                waiting.optInt("total"),
                objects(waiting.optJSONArray("items")).mapNotNull { item ->
                    item.text("id").takeIf(::isAccountUuid)?.let { id ->
                        NativeWaitingJob(id, item.text("title"), item.text("state").ifBlank { item.text("status") }, item.text("since"),
                            item.optBoolean("can_cancel"), item.optBoolean("can_retry"))
                    }
                },
                failed.optInt("total"),
                objects(failed.optJSONArray("items")).mapNotNull { item ->
                    item.text("id").takeIf(::isAccountUuid)?.let { NativeFailedJob(it, item.text("title"), item.text("error"), item.text("at")) }
                },
                objects(json.optJSONArray("purges")).mapNotNull { item ->
                    item.text("id").takeIf(::isAccountUuid)?.let {
                        NativePurgeJob(it, item.text("status"), item.text("error"), item.text("at"), item.optBoolean("can_retry"))
                    }
                },
                json.optJSONObject("training")?.let {
                    NativeTrainingJob(it.text("status"), it.text("error"), it.text("at"), it.optBoolean("can_retry"))
                },
                objects(json.optJSONArray("workflow_failures")).map { item ->
                    NativeWorkflowFailure(item.text("workflow"), item.optJSONObject("document")?.text("title").orEmpty(),
                        item.text("detail"), item.text("at"))
                },
            )
        }
    }
}

/** Retry or cancel text recognition for one of your documents. */
internal fun nativeDocumentJobPath(id: String, action: String): String {
    require(isAccountUuid(id) && action in setOf("retry", "cancel-processing")) { "Invalid job action" }
    return "/api/documents/$id/$action"
}

internal fun nativePurgeRetryPath(id: String): String {
    require(isAccountUuid(id)) { "Invalid job id" }
    return "/api/purge-jobs/$id/retry"
}

/** "2026-12-09T10:15:00+01:00" → "2026-12-09 10:15" for compact lists. */
internal fun nativeShortTime(value: String): String = if (value.length >= 16 && value[10] == 'T')
    value.take(16).replace('T', ' ') else value.take(10)

// ---- Helpers ----

private fun objects(array: JSONArray?): List<JSONObject> =
    (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it) }

private fun ints(array: JSONArray?): Set<Int> = (0 until (array?.length() ?: 0)).mapNotNull { index ->
    array?.opt(index).let { value -> if (value is Int && value >= 0) value else null }
}.toSet()

private fun isAccountUuid(value: String) = try {
    UUID.fromString(value).toString().equals(value, ignoreCase = true)
} catch (_: IllegalArgumentException) {
    false
}

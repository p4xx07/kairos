package io.kairos.app

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

// "Sign in with the browser" (docs/DECISIONS.md D16): an authorization code with PKCE (RFC 7636, RFC 8252).
// The system browser (never a WebView) shows Kairos's page, where the person, signed in there, allows this phone.
// Kairos sends the browser back to io.kairos.app:/auth with a single-use code; the app trades it, with the
// verifier only it knows, for a device credential `kaid_…` sent as `Authorization: Token kaid_…`.
// Everything here is pure so it can be tested without a server.

internal const val NATIVE_APP_AUTH_CLIENT_ID = "kairos-android"
internal const val NATIVE_APP_AUTH_REDIRECT = "io.kairos.app:/auth"
internal const val NATIVE_APP_AUTH_SCHEME = "io.kairos.app"
/** How long a started browser sign-in waits for the browser to come back. The server's code lasts 120 s. */
/** Personal API tokens start with kai_; a server not yet updated to Kairos issues rip_ tokens. */
internal val NATIVE_TOKEN_PREFIXES = listOf("kai_", "rip_")  // legacy name: rip_ tokens keep working
/** Phones signed in through the browser get kaid_ credentials; a server not yet updated to Kairos issues ripd_. */
internal val NATIVE_DEVICE_PREFIXES = listOf("kaid_", "ripd_")  // legacy name: ripd_ credentials keep working

/** True when [value] starts with one of [prefixes]. */
internal fun nativeHasPrefix(value: String, prefixes: List<String>): Boolean = prefixes.any { value.startsWith(it) }

internal const val NATIVE_APP_AUTH_PENDING_MS = 10 * 60 * 1000L

private const val BASE64_URL = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

private fun randomText(random: SecureRandom, bytes: Int): String =
    Base64.encodeToString(ByteArray(bytes).also(random::nextBytes), BASE64_URL)

/** A PKCE code verifier: 64 random bytes as base64url, 86 characters from the RFC 7636 unreserved set. */
internal fun nativePkceVerifier(random: SecureRandom = SecureRandom()): String = randomText(random, 64)

/** The S256 challenge: base64url(SHA-256(verifier)) without padding. */
internal fun nativePkceChallenge(verifier: String): String =
    Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)), BASE64_URL)

/** One browser sign-in in progress, kept (encrypted) until the browser comes back, even if Android stops the app. */
internal data class NativePendingAuthorization(val origin: String, val state: String, val verifier: String, val startedAt: Long) {
    val challenge: String get() = nativePkceChallenge(verifier)

    fun expired(now: Long): Boolean = now < startedAt || now - startedAt > NATIVE_APP_AUTH_PENDING_MS

    fun toJson(): JSONObject = JSONObject().put("origin", origin).put("state", state).put("verifier", verifier).put("started_at", startedAt)

    companion object {
        fun start(origin: String, now: Long, random: SecureRandom = SecureRandom()) =
            NativePendingAuthorization(origin, randomText(random, 32), nativePkceVerifier(random), now)

        fun fromJson(json: JSONObject): NativePendingAuthorization? {
            val origin = Origin.serverOrigin(json.optString("origin")) ?: return null
            val state = json.optString("state")
            val verifier = json.optString("verifier")
            if (state.length < 16 || verifier.length !in 43..128) return null
            return NativePendingAuthorization(origin, state, verifier, json.optLong("started_at"))
        }
    }
}

/** The phone's name on the server's page and in Signed-in devices, e.g. "Google Pixel 9a". */
internal fun nativeDeviceName(manufacturer: String?, model: String?): String {
    val maker = manufacturer.orEmpty().trim()
    val product = model.orEmpty().trim()
    val name = if (maker.isNotEmpty() && !product.startsWith(maker, ignoreCase = true))
        "${maker.replaceFirstChar { it.uppercaseChar() }} $product" else product
    return name.filter { !it.isISOControl() }.trim().take(100).ifEmpty { "Android" }
}

private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

/** The address the system browser opens: Kairos's page that asks the signed-in person to allow this phone. */
internal fun nativeAuthorizeUrl(pending: NativePendingAuthorization, deviceName: String): String =
    pending.origin + "/api/app-auth/authorize?" + listOf(
        "response_type" to "code", "client_id" to NATIVE_APP_AUTH_CLIENT_ID, "redirect_uri" to NATIVE_APP_AUTH_REDIRECT,
        "code_challenge" to pending.challenge, "code_challenge_method" to "S256", "state" to pending.state,
        "device_name" to deviceName,
    ).joinToString("&") { (name, value) -> "$name=${encode(value)}" }

internal sealed class NativeAppAuthRedirect {
    data class Code(val code: String) : NativeAppAuthRedirect()
    /** The person chose Cancel on the page. */
    object Denied : NativeAppAuthRedirect()
    /** It carries this phone's state but no usable code. Nothing is sent to the server. */
    object Invalid : NativeAppAuthRedirect()
    /**
     * Not a reply to this phone's sign-in: wrong address, or a missing, repeated or different state. Any app can send
     * io.kairos.app:/auth, so such a reply must not end the sign-in that is waiting for the real one.
     */
    object Unexpected : NativeAppAuthRedirect()
}

/** Reads io.kairos.app:/auth?code=…&state=… and accepts it only with the state this phone sent. */
internal fun nativeParseAppAuthRedirect(address: String, expectedState: String): NativeAppAuthRedirect {
    val uri = try { URI(address) } catch (_: Exception) { return NativeAppAuthRedirect.Unexpected }
    if (uri.scheme != NATIVE_APP_AUTH_SCHEME || uri.rawPath != "/auth" || uri.rawAuthority != null) return NativeAppAuthRedirect.Unexpected
    val query = (uri.rawQuery ?: "").split("&").filter { it.isNotEmpty() }.mapNotNull { part ->
        val name = part.substringBefore('=')
        val value = part.substringAfter('=', "")
        try { URLDecoder.decode(name, "UTF-8") to URLDecoder.decode(value, "UTF-8") } catch (_: Exception) { null }
    }
    fun single(name: String): String? = query.filter { it.first == name }.map { it.second }.singleOrNull()
    val state = single("state") ?: return NativeAppAuthRedirect.Unexpected
    if (expectedState.isEmpty() || !MessageDigest.isEqual(state.toByteArray(), expectedState.toByteArray())) return NativeAppAuthRedirect.Unexpected
    if (single("error") == "access_denied") return NativeAppAuthRedirect.Denied
    val code = single("code") ?: return NativeAppAuthRedirect.Invalid
    if (code.length !in 20..100 || !code.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return NativeAppAuthRedirect.Invalid
    return NativeAppAuthRedirect.Code(code)
}

/** What to do with a reply that reached io.kairos.app:/auth, given the sign-in waiting on this phone (if any). */
internal sealed class NativeAppAuthReply {
    /** Whether the waiting sign-in (state and verifier) is removed now. */
    abstract val removesPending: Boolean

    /** No sign-in is waiting, or it took too long. An expired one is removed. */
    data class Expired(override val removesPending: Boolean) : NativeAppAuthReply()
    /** Not for the waiting sign-in (a forged or stale reply): the waiting sign-in stays as it is. */
    object Ignored : NativeAppAuthReply() { override val removesPending = false }
    /** The reply to the waiting sign-in: it is used once, so it is removed. */
    data class Matched(val redirect: NativeAppAuthRedirect) : NativeAppAuthReply() { override val removesPending = true }
}

/**
 * Looks at the waiting sign-in without using it up: only a reply with its state (or its expiry) removes it, so a
 * forged io.kairos.app:/auth link from another app cannot cancel a sign-in in progress.
 */
internal fun nativeReceiveAppAuthReply(address: String, pending: NativePendingAuthorization?, now: Long): NativeAppAuthReply {
    if (pending == null) return NativeAppAuthReply.Expired(removesPending = false)
    if (pending.expired(now)) return NativeAppAuthReply.Expired(removesPending = true)
    return when (val redirect = nativeParseAppAuthRedirect(address, pending.state)) {
        NativeAppAuthRedirect.Unexpected -> NativeAppAuthReply.Ignored
        else -> NativeAppAuthReply.Matched(redirect)
    }
}

/** POST /api/app-auth/token: the code and the verifier. */
internal fun nativeAppAuthExchangeBody(code: String, verifier: String): JSONObject = JSONObject()
    .put("grant_type", "authorization_code").put("code", code).put("code_verifier", verifier)
    .put("client_id", NATIVE_APP_AUTH_CLIENT_ID).put("redirect_uri", NATIVE_APP_AUTH_REDIRECT)

/** The answer to the exchange: the device credential and who it signs in. */
internal data class NativeAppAuthGrant(val token: String, val username: String, val owner: Boolean) {
    companion object {
        fun fromJson(json: JSONObject): NativeAppAuthGrant? {
            val token = json.optString("token")
            val username = json.optString("username")
            if (nativeCredentialKind(token) != NativeCredentialKind.DEVICE || username.isBlank()) return null
            return NativeAppAuthGrant(token, username, json.optBoolean("owner"))
        }
    }
}

internal enum class NativeCredentialKind { TOKEN, DEVICE }

/**
 * What a stored header credential is: a personal API token `kai_…` (limited: no privileged routes) or a phone signed
 * in through the browser `kaid_…` (acts like a direct sign-in). Null when it is neither.
 */
internal fun nativeCredentialKind(value: String): NativeCredentialKind? {
    val kind = when {
        nativeHasPrefix(value, NATIVE_DEVICE_PREFIXES) -> NativeCredentialKind.DEVICE
        nativeHasPrefix(value, NATIVE_TOKEN_PREFIXES) -> NativeCredentialKind.TOKEN
        else -> return null
    }
    val rest = value.substringAfter('_')
    if (value.length !in 30..99 || !rest.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
    return kind
}

/** A phone in Security → Signed-in devices. */
internal data class NativeDeviceInfo(
    val id: String, val name: String, val createdAt: String, val expiresAt: String, val lastUsedAt: String, val current: Boolean,
) {
    companion object {
        private val UUID_PATTERN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        fun fromJson(json: JSONObject): NativeDeviceInfo? {
            val id = json.optString("id")
            if (!UUID_PATTERN.matches(id)) return null
            fun text(name: String) = if (json.isNull(name)) "" else json.optString(name)
            return NativeDeviceInfo(id, text("name").ifBlank { text("prefix") }, text("created_at"), text("expires_at"),
                text("last_used_at"), json.optBoolean("current"))
        }

        fun list(json: JSONObject): List<NativeDeviceInfo> {
            val items = json.optJSONArray("devices") ?: return emptyList()
            return (0 until items.length()).mapNotNull { items.optJSONObject(it)?.let(::fromJson) }
        }
    }
}

internal fun nativeDevicePath(id: String): String {
    require(Regex("[0-9a-fA-F-]{36}").matches(id))
    return "/api/account/devices/$id"
}

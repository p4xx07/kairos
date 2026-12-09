package io.ripiano.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** HTTP and session state for native screens. */
internal class NativeApi(context: Context) {
    private val cacheDir = context.cacheDir
    private val preferences = context.getSharedPreferences("native_session", Context.MODE_PRIVATE)
    private val cookies = linkedMapOf<String, String>()
    private var token = ""
    private val executor = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    var origin: String = ""
        private set

    init {
        setOrigin(preferences.getString("origin", "") ?: "")
    }

    fun setOrigin(value: String) {
        val validated = Origin.serverOrigin(value) ?: ""
        if (validated == origin) return
        origin = validated
        cookies.clear()
        token = ""
        val storedOrigin = preferences.getString("origin", "")
        if (storedOrigin == validated && validated.isNotEmpty()) {
            try {
                val json = JSONObject(decrypt(preferences.getString("cookies", "") ?: ""))
                json.keys().forEach { name -> cookies[name] = json.getString(name) }
            } catch (_: Exception) {
                preferences.edit().remove("cookies").apply()
            }
            try { token = decrypt(preferences.getString("token", "") ?: "") }
            catch (_: Exception) { preferences.edit().remove("token").apply() }
        } else {
            preferences.edit().putString("origin", validated).remove("cookies").remove("token").apply()
        }
    }

    /** A personal API token (`rip_…`): the server keeps privileged routes from it, so those screens explain instead. */
    val hasToken: Boolean get() = nativeCredentialKind(token) == NativeCredentialKind.TOKEN

    /** Signed in through the browser (`ripd_…`, D16): works like a direct sign-in. */
    val hasDeviceCredential: Boolean get() = nativeCredentialKind(token) == NativeCredentialKind.DEVICE

    /** Either credential: sent as `Authorization: Token …`, never as a cookie. */
    private val hasCredential: Boolean get() = token.isNotEmpty()

    fun setToken(value: String) {
        require(nativeCredentialKind(value) != null)
        token = value
        cookies.clear()
        preferences.edit().putString("token", encrypt(value)).remove("cookies").apply()
    }

    fun tokenAccountKey(): String {
        check(hasToken)
        val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
        return "token-" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun clearSession() {
        cookies.clear()
        token = ""
        preferences.edit().remove("cookies").remove("token").apply()
    }

    /** Keeps a started browser sign-in (with its PKCE verifier) encrypted until the browser comes back. */
    fun savePendingAuthorization(pending: NativePendingAuthorization) {
        preferences.edit { putString("app_auth_pending", encrypt(pending.toJson().toString())) }
    }

    /** The started browser sign-in, left in place: only a reply with its state (or its expiry) removes it. */
    fun peekPendingAuthorization(): NativePendingAuthorization? {
        val stored = preferences.getString("app_auth_pending", "") ?: ""
        if (stored.isEmpty()) return null
        val pending = try { NativePendingAuthorization.fromJson(JSONObject(decrypt(stored))) } catch (_: Exception) { null }
        if (pending == null) clearPendingAuthorization() // unreadable (e.g. a new key): nothing to wait for
        return pending
    }

    fun clearPendingAuthorization() {
        preferences.edit { remove("app_auth_pending") }
    }

    /** The started browser sign-in, removed as it is read. */
    fun takePendingAuthorization(): NativePendingAuthorization? = peekPendingAuthorization().also { clearPendingAuthorization() }

    fun close() { executor.shutdown() }

    fun <T> async(block: () -> T, done: (Result<T>) -> Unit) {
        executor.execute {
            val result = runCatching(block)
            main.post { done(result) }
        }
    }

    fun request(path: String, method: String = "GET", body: JSONObject? = null): JSONObject =
        requestWithStatus(path, method, body).second

    /** Like [request], also returning the success status (e.g. 201 created vs 200 already there). */
    fun requestWithStatus(path: String, method: String = "GET", body: JSONObject? = null,
                          headers: Map<String, String> = emptyMap()): Pair<Int, JSONObject> {
        check(origin.isNotEmpty()) { "Connect to a server first" }
        require(path.startsWith("/") && !path.startsWith("//"))
        val connection = (URL(origin + path).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            requestMethod = method
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Language", java.util.Locale.getDefault().language)
            if (hasCredential) setRequestProperty("Authorization", "Token $token")
            if (cookies.isNotEmpty()) setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            if (method != "GET") {
                setRequestProperty("Origin", origin)
                cookies["csrftoken"]?.let { setRequestProperty("X-CSRFToken", it) }
            }
            if (body != null) {
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            collectCookies(connection)
            if (status in 300..399) throw NativeApiException("Sign-in gateway needs native authorization", status)
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val result = try { JSONObject(text) } catch (_: Exception) {
                throw NativeApiException("Server did not return a Ripiano response", status)
            }
            if (status !in 200..299) throw NativeApiException(result.optString("error", "Request failed"), status,
                result.optBoolean("two_factor_required"), result.optString("code"))
            return status to result
        } finally {
            connection.disconnect()
        }
    }

    fun upload(file: File) {
        check(origin.isNotEmpty()) { "Connect to a server first" }
        val name = file.name.substringAfter("__", "shared-document.pdf")
        val scanId = file.name.substringBefore("__")
        UUID.fromString(scanId)
        val mime = when (file.extension.lowercase()) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> throw IllegalArgumentException("Unsupported shared file")
        }
        val boundary = "Ripiano" + UUID.randomUUID().toString().replace("-", "")
        val opening = ("--$boundary\r\nContent-Disposition: form-data; name=\"document\"; filename=\"$name\"\r\n" +
            "Content-Type: $mime\r\n\r\n").toByteArray(Charsets.UTF_8)
        val closing = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val connection = (URL("$origin/api/documents").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 90_000
            requestMethod = "POST"
            doOutput = true
            setFixedLengthStreamingMode(opening.size.toLong() + file.length() + closing.size)
            setRequestProperty("Origin", origin)
            if (hasCredential) setRequestProperty("Authorization", "Token $token")
            setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            cookies["csrftoken"]?.let { setRequestProperty("X-CSRFToken", it) }
            setRequestProperty("X-Ripiano-Scan-ID", scanId)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { output ->
                output.write(opening)
                FileInputStream(file).use { it.copyTo(output, 64 * 1024) }
                output.write(closing)
            }
            val status = connection.responseCode
            collectCookies(connection)
            if (status !in 200..299) {
                val response = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                val error = runCatching { JSONObject(response).optString("error") }.getOrNull()
                throw NativeApiException(error?.ifBlank { "Upload failed" } ?: "Upload failed", status)
            }
            val response = connection.inputStream.bufferedReader().use { it.readText() }
            val documentId = runCatching { JSONObject(response).getString("id") }.getOrNull()
            if (documentId == null || runCatching { UUID.fromString(documentId) }.isFailure)
                throw NativeApiException("Server did not confirm the document", status)
        } finally {
            connection.disconnect()
        }
    }

    fun downloadDocument(id: UUID, archive: Boolean): NativeDownload =
        download("/api/documents/$id/${if (archive) "archive" else "original"}",
            "application/pdf,image/jpeg,image/png,application/json", setOf("application/pdf", "image/jpeg", "image/png"))

    /**
     * Downloads an authenticated file into the private cache. [allowed] limits the content types (null accepts any
     * type except a JSON error body); files over [maxBytes] are refused.
     */
    fun download(path: String, accept: String, allowed: Set<String>?, maxBytes: Long = 100L * 1024 * 1024): NativeDownload {
        check(origin.isNotEmpty()) { "Connect to a server first" }
        require(path.startsWith("/api/") && !path.startsWith("//"))
        val connection = (URL(origin + path).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 60_000
            requestMethod = "GET"
            setRequestProperty("Accept", accept)
            if (hasCredential) setRequestProperty("Authorization", "Token $token")
            if (cookies.isNotEmpty()) setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }
        try {
            val status = connection.responseCode
            collectCookies(connection)
            if (status in 300..399) throw NativeApiException("Sign-in gateway needs native authorization", status)
            if (status !in 200..299) {
                val response = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                val message = runCatching { JSONObject(response).optString("error") }.getOrNull()
                throw NativeApiException(message?.ifBlank { "Download failed" } ?: "Download failed", status)
            }
            val mime = connection.contentType?.substringBefore(';')?.trim()?.lowercase() ?: ""
            if (if (allowed == null) mime == "application/json" else mime !in allowed)
                throw NativeApiException("Server did not return a supported document", status)
            val file = File.createTempFile("native-download-", ".tmp", cacheDir)
            try {
                connection.inputStream.use { input ->
                    FileOutputStream(file).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > maxBytes) throw NativeApiException("Document is too large to preview", status)
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
                if (file.length() == 0L) throw NativeApiException("Document is empty", status)
                return NativeDownload(file, mime.ifBlank { "application/octet-stream" })
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        } finally { connection.disconnect() }
    }

    /** Uploads a new version of a document (multipart field "file"), streaming from [open]. */
    fun uploadVersion(documentId: UUID, name: String, mime: String, length: Long, versionNumber: Int?,
                      open: () -> InputStream): JSONObject {
        check(origin.isNotEmpty()) { "Connect to a server first" }
        val boundary = "Ripiano" + UUID.randomUUID().toString().replace("-", "")
        val safeName = nativeMultipartName(name)
        val safeMime = mime.takeIf { Regex("[a-z0-9.+-]+/[a-z0-9.+-]+").matches(it) } ?: "application/octet-stream"
        val version = versionNumber?.let { "--$boundary\r\nContent-Disposition: form-data; name=\"version_number\"\r\n\r\n$it\r\n" } ?: ""
        val opening = (version + "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n" +
            "Content-Type: $safeMime\r\n\r\n").toByteArray(Charsets.UTF_8)
        val closing = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val connection = (URL("$origin/api/documents/$documentId/versions").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 120_000
            requestMethod = "POST"
            doOutput = true
            if (length >= 0) setFixedLengthStreamingMode(opening.size.toLong() + length + closing.size)
            else setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Origin", origin)
            if (hasCredential) setRequestProperty("Authorization", "Token $token")
            if (cookies.isNotEmpty()) setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            cookies["csrftoken"]?.let { setRequestProperty("X-CSRFToken", it) }
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Language", java.util.Locale.getDefault().language)
        }
        try {
            connection.outputStream.use { output ->
                output.write(opening)
                open().use { it.copyTo(output, 64 * 1024) }
                output.write(closing)
            }
            val status = connection.responseCode
            collectCookies(connection)
            if (status in 300..399) throw NativeApiException("Sign-in gateway needs native authorization", status)
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val result = try { JSONObject(text) } catch (_: Exception) {
                throw NativeApiException("Server did not return a Ripiano response", status)
            }
            if (status !in 200..299) throw NativeApiException(result.optString("error", "Upload failed"), status,
                code = result.optString("code"))
            return result
        } finally {
            connection.disconnect()
        }
    }

    private fun collectCookies(connection: HttpURLConnection) {
        connection.headerFields.entries.filter { it.key?.equals("Set-Cookie", ignoreCase = true) == true }
            .flatMap { it.value ?: emptyList() }.forEach { header ->
                val first = header.substringBefore(';')
                val name = first.substringBefore('=', "")
                if (name == "csrftoken" || name == "sessionid") {
                    cookies[name] = first.substringAfter('=', "")
                }
            }
        if (cookies.isNotEmpty()) {
            val json = JSONObject()
            cookies.forEach { (name, value) -> json.put(name, value) }
            preferences.edit().putString("cookies", encrypt(json.toString())).apply()
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("ripiano_native_session", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("ripiano_native_session",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val data = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        return String(cipher.doFinal(data.copyOfRange(12, data.size)), Charsets.UTF_8)
    }
}

/** [code] is the server's machine-readable reason when it sends one (for example "stale" or "signed"). */
internal class NativeApiException(message: String, val status: Int, val twoFactorRequired: Boolean = false, val code: String = "") :
    Exception(message)

/** A file name that is safe inside a multipart Content-Disposition header. */
internal fun nativeMultipartName(name: String): String =
    name.replace(Regex("[\\r\\n\"\\\\/]+"), "_").trim().take(150).ifBlank { "document" }

internal data class NativeDownload(val file: File, val mime: String)

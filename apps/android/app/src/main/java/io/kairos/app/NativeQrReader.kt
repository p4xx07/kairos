package io.ripiano.app

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.NumberFormat
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import java.util.Locale

// ---- pagoPA payment notices (a port of services/api/archive/pagopa.py) ----

internal data class NativePagoPaNotice(val noticeCode: String, val creditorFiscalCode: String, val amountCents: Long?)

internal object NativePagoPa {
    const val DEFAULT_TITLE = "Avviso pagoPA"
    private const val MAX_AMOUNT_DIGITS = 11

    private fun String.asciiDigits() = isNotEmpty() && all { it in '0'..'9' }

    /** The notice in a QR text (`PAGOPA|002|<18 digits>|<11 digits>|<cents>`), or null when it is anything else. */
    fun parse(payload: Any?): NativePagoPaNotice? {
        if (payload !is String || payload.codePointCount(0, payload.length) > 200) return null
        val parts = payload.trim().split("|").map { it.trim() }.toMutableList()
        if (parts.size == 4) parts.add("") // a notice without an amount
        if (parts.size != 5 || parts[0].uppercase(Locale.ROOT) != "PAGOPA" || parts[1] != "002") return null
        val (notice, creditor, amount) = Triple(parts[2], parts[3], parts[4])
        if (!notice.asciiDigits() || notice.length != 18) return null
        if (!creditor.asciiDigits() || creditor.length != 11) return null
        if (amount.isNotEmpty() && !(amount.asciiDigits() && amount.length <= MAX_AMOUNT_DIGITS)) return null
        val cents = if (amount.isEmpty()) 0L else amount.toLong()
        return NativePagoPaNotice(notice, creditor, cents.takeIf { it > 0 })
    }

    /** 18 digits grouped 4-4-4-4-2, as printed on notices. */
    fun groupNoticeCode(code: String): String = code.chunked(4).joinToString(" ")

    /** A euro amount in the given locale: "€82.00" in English, "82,00 €" in Italian. */
    fun formatAmount(cents: Long, locale: Locale): String = NumberFormat.getCurrencyInstance(locale).apply {
        currency = Currency.getInstance("EUR")
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }.format(cents / 100.0)

    /** The amount without currency or grouping, for pasting into a banking app: "1234.56" / "1234,56". */
    fun plainAmount(cents: Long, locale: Locale): String = NumberFormat.getNumberInstance(locale).apply {
        isGroupingUsed = false
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }.format(cents / 100.0)
}

/** A notice recorded on a document (`payment_notices` in the document JSON). */
internal data class NativePaymentNotice(
    val id: String, val noticeCode: String, val creditorFiscalCode: String, val amountCents: Long?,
    val source: String, val paidAt: String, val createdAt: String,
) {
    val paid: Boolean get() = paidAt.isNotEmpty()

    companion object {
        fun fromJson(json: JSONObject): NativePaymentNotice? {
            val id = json.text("id").ifEmpty { return null }
            val code = json.text("notice_code").ifEmpty { return null }
            val amount = if (json.isNull("amount_cents") || !json.has("amount_cents")) null
                else json.optLong("amount_cents").takeIf { it > 0 }
            return NativePaymentNotice(id, code, json.text("creditor_fiscal_code"), amount, json.text("source"),
                json.text("paid_at"), json.text("created_at"))
        }

        fun list(json: JSONObject): List<NativePaymentNotice> = json.optJSONArray("payment_notices")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
        } ?: emptyList()
    }
}

/** "Paid on" date in the reader's locale and time zone; the raw date part when the server value is unexpected. */
internal fun nativePaidDate(paidAt: String, locale: Locale, zone: ZoneId = ZoneId.systemDefault()): String = try {
    OffsetDateTime.parse(paidAt).atZoneSameInstant(zone).toLocalDate()
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
} catch (_: Exception) {
    paidAt.take(10)
}

internal fun nativeMarkPaidPath(documentId: String, noticeId: String) =
    "/api/documents/${Uri.encode(documentId)}/payment-notices/${Uri.encode(noticeId)}/paid"

internal fun nativeMarkPaidBody(paid: Boolean): JSONObject = JSONObject().put("paid", paid)

/** The create request body, or null when the title is too long. A blank title lets the server use its default. */
internal fun nativePaymentNoticeBody(payload: String, title: String): JSONObject? {
    val trimmed = title.trim()
    if (trimmed.length > 300) return null
    val body = JSONObject().put("payload", payload)
    if (trimmed.isNotEmpty()) body.put("title", trimmed)
    return body
}

internal const val NATIVE_PAYMENT_NOTICES_PATH = "/api/payment-notices"
internal val NATIVE_CLIENT_HEADER = mapOf("X-Ripiano-Client" to "android")

internal enum class NativeNoticeOutcome { CREATED, EXISTING, IN_TRASH, INVALID, QUEUE, FAILED }

/** What a create answer means: 201 new, 200 already there, 409 in Trash, 400 invalid; no answer is kept for later. */
internal fun nativeNoticeOutcome(result: Result<Pair<Int, JSONObject>>): NativeNoticeOutcome {
    result.getOrNull()?.let { (status, _) -> return if (status == 201) NativeNoticeOutcome.CREATED else NativeNoticeOutcome.EXISTING }
    return when (val error = result.exceptionOrNull()) {
        is NativeApiException -> when {
            error.status == 409 -> NativeNoticeOutcome.IN_TRASH
            error.status == 400 -> NativeNoticeOutcome.INVALID
            error.status in 300..399 || error.status == 401 || error.status == 408 || error.status == 429 ||
                error.status >= 500 -> NativeNoticeOutcome.QUEUE
            else -> NativeNoticeOutcome.FAILED
        }
        is IOException -> NativeNoticeOutcome.QUEUE
        else -> NativeNoticeOutcome.FAILED
    }
}

// ---- What a scanned code is ----

internal sealed class NativeScannedCode {
    data class PagoPa(val notice: NativePagoPaNotice, val payload: String) : NativeScannedCode()
    data class Sticker(val code: String) : NativeScannedCode()
    data class Location(val code: String) : NativeScannedCode()
    data class Other(val text: String) : NativeScannedCode()
}

private val PAPER_CODE = Regex("R-[A-Z0-9]{8}|[A-Z]{3,5}-[0-9]{5,18}")
private val LOCATION_CODE = Regex("L-[A-Z0-9]{8}")
private val LABEL_ADDRESS = Regex("^https?://[^\\s]*[?&#](sticker|location)=([^&#\\s]+)", RegexOption.IGNORE_CASE)
private val LABEL_CODE = Regex("[A-Z0-9-]{3,40}")

/**
 * A Ripiano paper label: the address its QR holds (`https://<any host>/?sticker=MED-00042` or `/?location=L-…`, as
 * the PWA's stickerCodeFrom accepts) or a bare printed code. Null for anything else.
 */
internal fun nativeLabelFrom(raw: String): NativeScannedCode? {
    val text = raw.trim()
    val match = LABEL_ADDRESS.find(text)
    if (match != null) {
        val code = runCatching { Uri.decode(match.groupValues[2]) }.getOrDefault(match.groupValues[2]).trim().uppercase(Locale.ROOT)
        if (!LABEL_CODE.matches(code)) return null
        return if (match.groupValues[1].equals("location", ignoreCase = true) || code.startsWith("L-"))
            NativeScannedCode.Location(code) else NativeScannedCode.Sticker(code)
    }
    val code = text.uppercase(Locale.ROOT)
    return when {
        LOCATION_CODE.matches(code) -> NativeScannedCode.Location(code)
        PAPER_CODE.matches(code) -> NativeScannedCode.Sticker(code)
        else -> null
    }
}

internal fun nativeScannedCode(raw: String): NativeScannedCode {
    NativePagoPa.parse(raw)?.let { return NativeScannedCode.PagoPa(it, raw.trim()) }
    return nativeLabelFrom(raw) ?: NativeScannedCode.Other(raw)
}

internal fun nativeStickerPath(code: String) = "/api/stickers/${Uri.encode(code)}"
internal fun nativeLocationLookupPath(code: String) = "/api/locations/lookup/${Uri.encode(code)}"

internal data class NativeLabelDocument(val id: String, val title: String, val stickerCode: String)

internal data class NativeLocationLookup(val name: String, val total: Int, val documents: List<NativeLabelDocument>) {
    companion object {
        fun fromJson(json: JSONObject): NativeLocationLookup {
            val location = json.optJSONObject("location") ?: JSONObject()
            val copies = json.optJSONArray("copies")
            val documents = (0 until (copies?.length() ?: 0)).mapNotNull { index ->
                val item = copies?.optJSONObject(index) ?: return@mapNotNull null
                val document = item.optJSONObject("document") ?: return@mapNotNull null
                val id = document.text("id").ifEmpty { return@mapNotNull null }
                NativeLabelDocument(id, document.text("title"), item.optJSONObject("copy")?.text("sticker_code").orEmpty())
            }
            return NativeLocationLookup(location.text("name"), json.optInt("total", documents.size), documents)
        }
    }
}

/** The document a paper sticker belongs to, from GET /api/stickers/<code>. */
internal fun nativeStickerDocument(json: JSONObject): NativeLabelDocument? {
    val document = json.optJSONObject("document") ?: return null
    val id = document.text("id").ifEmpty { return null }
    return NativeLabelDocument(id, document.text("title"), json.optJSONObject("copy")?.text("sticker_code").orEmpty())
}

// ---- Notices waiting for the server ----

internal data class NativeQueuedNotice(val file: File, val payload: String, val title: String)

/**
 * pagoPA QR texts read while the server was unreachable, kept in private storage per server and account (like
 * [SharedImport]): one account's queue is never sent with another account. One file per notice code.
 */
internal class NativeNoticeQueue(private val root: File) {
    private fun directory(origin: String, account: String): File {
        require(origin.isNotEmpty() && account.isNotEmpty())
        return File(root, "pending-pagopa/${fingerprint(origin)}/${fingerprint(account)}")
    }

    fun enqueue(origin: String, account: String, payload: String, title: String): File {
        val notice = NativePagoPa.parse(payload) ?: throw IllegalArgumentException("Not a pagoPA notice")
        val directory = directory(origin, account)
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Cannot create the notice queue")
        val target = File(directory, "${notice.noticeCode}.json")
        val partial = File(directory, "${notice.noticeCode}.json.part")
        val body = JSONObject().put("payload", payload).put("title", title.trim())
        FileOutputStream(partial).use { output ->
            output.write(body.toString().toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        if (!partial.renameTo(target)) {
            partial.delete()
            throw IOException("Cannot keep the notice")
        }
        return target
    }

    fun pending(origin: String, account: String): List<NativeQueuedNotice> {
        if (origin.isEmpty() || account.isEmpty()) return emptyList()
        val files = directory(origin, account).listFiles { file -> file.isFile && QUEUED_NAME.matches(file.name) }
            ?: return emptyList()
        return files.sortedBy { it.lastModified() }.mapNotNull { file ->
            val json = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
            val payload = json?.text("payload").orEmpty()
            if (NativePagoPa.parse(payload) == null) { file.delete(); null }
            else NativeQueuedNotice(file, payload, json?.text("title").orEmpty())
        }
    }

    fun count(origin: String, account: String): Int = pending(origin, account).size

    private fun fingerprint(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private companion object { val QUEUED_NAME = Regex("[0-9]{18}\\.json") }
}

// ---- Screen state and requests ----

/** The open "Read QR" result. Replaced for every scan and cleared on account changes, so late answers are dropped. */
internal class NativeQrState(val code: NativeScannedCode) {
    var title by mutableStateOf(NativePagoPa.DEFAULT_TITLE)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var location by mutableStateOf<NativeLocationLookup?>(null)
}

internal class NativeQrReader(
    private val activity: ComponentActivity,
    private val api: NativeApi,
    private val state: NativeState,
    private val queue: NativeNoticeQueue,
    private val openDocument: (id: String, tab: String) -> Unit,
    private val reloadList: () -> Unit,
) {
    private var epoch = 0
    private var retrying = false
    private fun text(id: Int, vararg args: Any): String = activity.getString(id, *args)
    private val locale: Locale get() = activity.resources.configuration.locales[0] ?: Locale.getDefault()

    /** Opens Google's code scanner (Play services draws the camera screen; Ripiano needs no camera permission). */
    fun scan() {
        val started = epoch
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX)
            .enableAutoZoom()
            .build()
        state.error = ""
        try {
            GmsBarcodeScanning.getClient(activity, options).startScan()
                .addOnSuccessListener { barcode ->
                    if (started != epoch) return@addOnSuccessListener
                    val raw = barcode.rawValue ?: barcode.displayValue
                    if (raw.isNullOrBlank()) state.error = text(R.string.qr_unreadable) else handle(raw)
                }
                .addOnFailureListener { error ->
                    if (started == epoch) state.error = error.message?.takeIf { it.isNotBlank() } ?: text(R.string.qr_unavailable)
                }
        } catch (error: Exception) {
            state.error = error.message?.takeIf { it.isNotBlank() } ?: text(R.string.qr_unavailable)
        }
    }

    fun handle(raw: String) {
        val qr = NativeQrState(nativeScannedCode(raw))
        state.qr = qr
        when (val code = qr.code) {
            is NativeScannedCode.Sticker -> lookupSticker(qr, code.code)
            is NativeScannedCode.Location -> lookupLocation(qr, code.code)
            else -> Unit
        }
    }

    fun dismiss() {
        state.qr = null
    }

    private fun lookupSticker(qr: NativeQrState, code: String) {
        qr.busy = true
        qr.error = ""
        api.async({ nativeStickerDocument(api.request(nativeStickerPath(code))) }) { result ->
            if (state.qr !== qr) return@async
            qr.busy = false
            result.onSuccess { document ->
                if (document == null) { qr.error = text(R.string.qr_sticker_not_found, code); return@onSuccess }
                state.qr = null
                state.notice = text(R.string.qr_sticker_found, document.stickerCode.ifEmpty { code }, document.title)
                openDocument(document.id, "paper")
            }.onFailure { error ->
                qr.error = if ((error as? NativeApiException)?.status == 404) text(R.string.qr_sticker_not_found, code)
                    else nativeRequestError(error, text(R.string.qr_lookup_failed), text(R.string.extras_forbidden))
            }
        }
    }

    private fun lookupLocation(qr: NativeQrState, code: String) {
        qr.busy = true
        qr.error = ""
        api.async({ NativeLocationLookup.fromJson(api.request(nativeLocationLookupPath(code))) }) { result ->
            if (state.qr !== qr) return@async
            qr.busy = false
            result.onSuccess { qr.location = it }.onFailure { error ->
                qr.error = if ((error as? NativeApiException)?.status == 404) text(R.string.qr_location_not_found, code)
                    else nativeRequestError(error, text(R.string.qr_lookup_failed), text(R.string.extras_forbidden))
            }
        }
    }

    fun openLabelDocument(document: NativeLabelDocument) {
        state.qr = null
        openDocument(document.id, "paper")
    }

    /** Create on the pagoPA sheet: a document made from the QR text alone. */
    fun create() {
        val qr = state.qr ?: return
        val code = qr.code as? NativeScannedCode.PagoPa ?: return
        if (qr.busy) return
        val body = nativePaymentNoticeBody(code.payload, qr.title)
        if (body == null) { qr.error = text(R.string.qr_title_too_long); return }
        val origin = api.origin
        val account = state.accountName
        if (origin.isEmpty() || account.isEmpty()) return
        val started = epoch
        val title = qr.title
        qr.busy = true
        qr.error = ""
        api.async({ api.requestWithStatus(NATIVE_PAYMENT_NOTICES_PATH, "POST", body, NATIVE_CLIENT_HEADER) }) { result ->
            if (started != epoch || api.origin != origin || state.accountName != account) return@async
            val current = state.qr === qr
            qr.busy = false
            when (nativeNoticeOutcome(result)) {
                NativeNoticeOutcome.CREATED, NativeNoticeOutcome.EXISTING -> {
                    val (status, json) = result.getOrThrow()
                    if (current) state.qr = null
                    state.notice = text(if (status == 201) R.string.qr_notice_created else R.string.qr_notice_existing)
                    json.text("id").takeIf { it.isNotEmpty() }?.let { openDocument(it, "details") }
                }
                NativeNoticeOutcome.IN_TRASH -> qr.error = text(R.string.qr_notice_in_trash)
                NativeNoticeOutcome.INVALID -> qr.error = text(R.string.qr_notice_invalid)
                NativeNoticeOutcome.QUEUE -> api.async({ queue.enqueue(origin, account, code.payload, title) }) { kept ->
                    if (started != epoch) return@async
                    kept.onSuccess {
                        if (state.qr === qr) state.qr = null
                        state.notice = text(R.string.qr_notice_queued)
                        refreshPending()
                    }.onFailure { qr.error = text(R.string.qr_notice_failed) }
                }
                NativeNoticeOutcome.FAILED -> qr.error = nativeRequestError(result.exceptionOrNull() ?: IOException(),
                    text(R.string.qr_notice_failed), text(R.string.extras_forbidden))
            }
        }
    }

    fun refreshPending() {
        val origin = api.origin
        val account = state.accountName
        val started = epoch
        api.async({ queue.count(origin, account) }) { result ->
            if (started == epoch && api.origin == origin && state.accountName == account)
                state.pendingNotices = result.getOrDefault(0)
        }
    }

    /** Sends notices kept while offline, for the signed-in account only; stops at the first unreachable answer. */
    fun retry() {
        val origin = api.origin
        val account = state.accountName
        if (origin.isEmpty() || account.isEmpty() || retrying) return
        val identity = api.accountIdentity()
        if (identity.isEmpty()) return
        val started = epoch
        retrying = true
        // Bound to this account: a server or token connected meanwhile stops the loop before anything is sent with it,
        // and this account's notices stay queued.
        api.async({ api.forAccount(identity) {
            var added = 0
            val dropped = mutableListOf<NativeNoticeOutcome>()
            var refused: Throwable? = null
            for (item in queue.pending(origin, account)) {
                if (!api.stillSameAccount()) break
                val body = nativePaymentNoticeBody(item.payload, item.title) ?: JSONObject().put("payload", item.payload)
                val answer = runCatching { api.requestWithStatus(NATIVE_PAYMENT_NOTICES_PATH, "POST", body, NATIVE_CLIENT_HEADER) }
                if (answer.exceptionOrNull() is NativeAccountChangedException) break
                val outcome = nativeNoticeOutcome(answer)
                if (outcome == NativeNoticeOutcome.QUEUE) break
                // Any other refusal (e.g. 403) keeps the notice so nothing is lost; the message says why.
                if (outcome == NativeNoticeOutcome.FAILED) { refused = answer.exceptionOrNull(); break }
                item.file.delete()
                if (outcome == NativeNoticeOutcome.CREATED || outcome == NativeNoticeOutcome.EXISTING) added += 1
                else dropped += outcome
            }
            Triple(added, dropped, refused)
        } }) { result ->
            if (started != epoch) return@async
            retrying = false
            if (api.origin != origin || state.accountName != account || api.accountIdentity() != identity) return@async
            refreshPending()
            result.onSuccess { (added, dropped, refused) ->
                if (added > 0) {
                    state.notice = activity.resources.getQuantityString(R.plurals.qr_notices_sent, added, added)
                    if (state.screen == "list") reloadList()
                }
                when {
                    refused != null -> state.error = nativeRequestError(refused, text(R.string.qr_notice_failed),
                        text(R.string.extras_forbidden))
                    NativeNoticeOutcome.IN_TRASH in dropped -> state.error = text(R.string.qr_notice_in_trash)
                    dropped.isNotEmpty() -> state.error = text(R.string.qr_notice_dropped)
                }
            }
        }
    }

    fun copy(value: String, label: String) {
        val clipboard = activity.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) { state.error = text(R.string.qr_copy_unavailable); return }
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        state.notice = text(R.string.qr_copied, label)
    }

    fun amountText(cents: Long?): String = cents?.let { NativePagoPa.formatAmount(it, locale) } ?: text(R.string.qr_amount_unknown)
    fun plainAmount(cents: Long): String = NativePagoPa.plainAmount(cents, locale)
    fun paidDate(notice: NativePaymentNotice): String = nativePaidDate(notice.paidAt, locale)

    /** Mark paid / Undo on a document's notice. Not offered on view-only shares (the server refuses them too). */
    fun markPaid(notice: NativePaymentNotice, paid: Boolean) {
        val document = state.document ?: return
        val extras = state.extras
        if (document.access == "view" || extras.documentId != document.id || extras.paymentBusy) return
        extras.paymentBusy = true
        extras.paymentError = ""
        api.async({ NativeDocument.fromJson(api.request(nativeMarkPaidPath(document.id, notice.id), "POST", nativeMarkPaidBody(paid))) }) { result ->
            if (state.extras !== extras) return@async
            extras.paymentBusy = false
            result.onSuccess { updated ->
                val previous = state.document ?: return@onSuccess
                if (previous.id != updated.id) return@onSuccess
                // The follow-up may have closed or reopened; keep any change the person is still typing.
                if (state.draftActionStatus == previous.actionStatus) state.draftActionStatus = updated.actionStatus
                state.document = updated
                state.notice = text(if (paid) R.string.qr_marked_paid else R.string.qr_marked_unpaid)
            }.onFailure { extras.paymentError = nativeRequestError(it, text(R.string.qr_mark_paid_failed), text(R.string.extras_forbidden)) }
        }
    }

    /** Account switch or sign-out: forget the open result and drop any late answer. */
    fun reset() {
        epoch += 1
        retrying = false
        state.qr = null
        state.pendingNotices = 0
    }
}

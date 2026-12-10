package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NativeQrReaderTest {
    private val code = "302000000000012345"
    private val creditor = "80012345678"
    private val payload = "PAGOPA|002|$code|$creditor|8200"

    // ---- parser: the same cases as services/api/archive/test_pagopa.py ----

    @Test
    fun parsesAValidNotice() {
        assertEquals(NativePagoPaNotice(code, creditor, 8200), NativePagoPa.parse(payload))
    }

    @Test
    fun parserToleratesCaseAndSpaces() {
        assertEquals(8200L, NativePagoPa.parse("  pagopa | 002 |$code | $creditor|8200 \n")?.amountCents)
        assertEquals(code, NativePagoPa.parse("PagoPA|002|$code|$creditor|8200")?.noticeCode)
    }

    @Test
    fun missingOrZeroAmountIsUnknown() {
        listOf("", "0", "000").forEach { amount ->
            val notice = NativePagoPa.parse("PAGOPA|002|$code|$creditor|$amount")
            assertTrue(amount, notice != null)
            assertNull(amount, notice?.amountCents)
        }
        assertNull(NativePagoPa.parse("PAGOPA|002|$code|$creditor")!!.amountCents)
    }

    @Test
    fun parserRejectsAnythingElse() {
        listOf(
            "PAGOPA|002|${code.dropLast(1)}|$creditor|8200",
            "PAGOPA|002|${code}9|$creditor|8200",
            "PAGOPA|002|$code|${creditor.dropLast(1)}|8200",
            "PAGOPA|002|$code|${creditor}1|8200",
            "PAGOPA|002|30200000000001234A|$creditor|8200",
            "PAGOPA|002|$code|8001234567X|8200",
            "PAGOPA|002|$code|$creditor|82.00",
            "PAGOPA|002|$code|$creditor|-8200",
            "PAGOPA|002|$code|$creditor|123456789012",
            "PAGOPA|002|$code|$creditor|8200|extra",
            "PAGOPA|001|$code|$creditor|8200",
            "BOLLETTINO|002|$code|$creditor|8200",
            "PAGOPA|002|${"٣".repeat(18)}|$creditor|8200",
            "PAGOPA",
            "",
            "x".repeat(300),
        ).forEach { assertNull(it, NativePagoPa.parse(it)) }
        assertNull(NativePagoPa.parse(null))
        assertNull(NativePagoPa.parse(42))
    }

    @Test
    fun largestAmountIsAccepted() {
        assertEquals(99_999_999_999L, NativePagoPa.parse("PAGOPA|002|$code|$creditor|99999999999")?.amountCents)
    }

    // ---- formatting ----

    @Test
    fun groupsTheNoticeCode444442() {
        assertEquals("3020 0000 0000 0123 45", NativePagoPa.groupNoticeCode(code))
    }

    @Test
    fun formatsAmountsInTheDeviceLocale() {
        assertEquals("€82.00", NativePagoPa.formatAmount(8200, Locale.US))
        assertEquals("€1,234.56", NativePagoPa.formatAmount(123456, Locale.UK))
        val italian = NativePagoPa.formatAmount(123456, Locale.ITALY).replace(' ', ' ').replace(' ', ' ')
        assertEquals("1.234,56 €", italian)
        assertEquals("1234,56", NativePagoPa.plainAmount(123456, Locale.ITALY))
        assertEquals("82.00", NativePagoPa.plainAmount(8200, Locale.US))
    }

    @Test
    fun paidDateUsesTheLocaleAndFallsBack() {
        val utc = ZoneId.of("UTC")
        assertTrue(nativePaidDate("2026-12-09T10:00:00+00:00", Locale.US, utc).contains("2026"))
        assertTrue(nativePaidDate("2026-12-09T10:00:00+00:00", Locale.ITALY, utc).contains("dic"))
        assertEquals("2026-12-09", nativePaidDate("2026-12-09 nonsense", Locale.US, utc))
    }

    // ---- what a scanned code is ----

    @Test
    fun recognisesPagoPaFirst() {
        val result = nativeScannedCode("  $payload\n")
        assertTrue(result is NativeScannedCode.PagoPa)
        assertEquals(payload, (result as NativeScannedCode.PagoPa).payload)
    }

    @Test
    fun recognisesRipianoStickerAddresses() {
        assertEquals(NativeScannedCode.Sticker("MED-00042"), nativeLabelFrom("https://archive.example/?sticker=med-00042"))
        assertEquals(NativeScannedCode.Sticker("R-ABCD1234"), nativeLabelFrom("http://192.168.1.5:8080/ripiano/?x=1&sticker=R-ABCD1234#top"))
        assertEquals(NativeScannedCode.Location("L-ABCD2345"), nativeLabelFrom("https://archive.example/?location=L-ABCD2345"))
        assertEquals(NativeScannedCode.Location("L-ABCD2345"), nativeLabelFrom("https://archive.example/?sticker=L-ABCD2345"))
        assertEquals(NativeScannedCode.Sticker("MED-00042"), nativeLabelFrom("https://archive.example/?sticker=MED%2D00042"))
    }

    @Test
    fun recognisesBarePrintedCodes() {
        assertEquals(NativeScannedCode.Sticker("R-ABCD1234"), nativeLabelFrom(" r-abcd1234 "))
        assertEquals(NativeScannedCode.Sticker("MED-00042"), nativeLabelFrom("MED-00042"))
        assertEquals(NativeScannedCode.Location("L-ABCD2345"), nativeLabelFrom("l-abcd2345"))
    }

    @Test
    fun otherTextIsNotALabel() {
        listOf("https://example.com/", "https://example.com/?stickers=MED-00042", "hello world", "MED-42",
            "ftp://x/?sticker=MED-00042", "https://x/?sticker=<script>", "WIFI:S:home;T:WPA;P:secret;;")
            .forEach { assertNull(it, nativeLabelFrom(it)) }
        assertEquals(NativeScannedCode.Other("hello"), nativeScannedCode("hello"))
    }

    @Test
    fun lookupPathsAreEncoded() {
        assertEquals("/api/stickers/MED-00042", nativeStickerPath("MED-00042"))
        assertEquals("/api/locations/lookup/L-ABCD2345", nativeLocationLookupPath("L-ABCD2345"))
        assertEquals("/api/documents/d1/payment-notices/n1/paid", nativeMarkPaidPath("d1", "n1"))
    }

    // ---- requests ----

    @Test
    fun createBodyCarriesPayloadAndTrimmedTitle() {
        val body = nativePaymentNoticeBody(payload, "  Tari 2026 ")!!
        assertEquals(payload, body.getString("payload"))
        assertEquals("Tari 2026", body.getString("title"))
        assertFalse(nativePaymentNoticeBody(payload, "   ")!!.has("title"))
        assertNull(nativePaymentNoticeBody(payload, "x".repeat(301)))
        assertEquals("android", NATIVE_CLIENT_HEADER["X-Ripiano-Client"])
        assertEquals("/api/payment-notices", NATIVE_PAYMENT_NOTICES_PATH)
    }

    @Test
    fun markPaidBody() {
        assertEquals(true, nativeMarkPaidBody(true).getBoolean("paid"))
        assertEquals(false, nativeMarkPaidBody(false).getBoolean("paid"))
    }

    @Test
    fun createAnswersMapToOutcomes() {
        val doc = JSONObject().put("id", "d1")
        assertEquals(NativeNoticeOutcome.CREATED, nativeNoticeOutcome(Result.success(201 to doc)))
        assertEquals(NativeNoticeOutcome.EXISTING, nativeNoticeOutcome(Result.success(200 to doc)))
        fun failed(status: Int) = nativeNoticeOutcome(Result.failure(NativeApiException("x", status)))
        assertEquals(NativeNoticeOutcome.IN_TRASH, failed(409))
        assertEquals(NativeNoticeOutcome.INVALID, failed(400))
        assertEquals(NativeNoticeOutcome.FAILED, failed(403))
        assertEquals(NativeNoticeOutcome.QUEUE, failed(502))
        assertEquals(NativeNoticeOutcome.QUEUE, failed(401))
        assertEquals(NativeNoticeOutcome.QUEUE, failed(302))
        assertEquals(NativeNoticeOutcome.QUEUE, nativeNoticeOutcome(Result.failure(IOException("offline"))))
        assertEquals(NativeNoticeOutcome.FAILED, nativeNoticeOutcome(Result.failure(IllegalStateException("no server"))))
    }

    // ---- responses ----

    @Test
    fun parsesPaymentNoticesOnADocument() {
        val json = JSONObject().put("id", "d1").put("title", "Tari").put("access", "edit").put("payment_notices", JSONArray()
            .put(JSONObject().put("id", "n1").put("notice_code", code).put("creditor_fiscal_code", creditor)
                .put("amount_cents", 8200).put("source", "manual_qr").put("paid_at", JSONObject.NULL)
                .put("created_at", "2026-12-09T10:00:00+00:00"))
            .put(JSONObject().put("id", "n2").put("notice_code", "302000000000012346").put("creditor_fiscal_code", creditor)
                .put("amount_cents", JSONObject.NULL).put("source", "barcode").put("paid_at", "2026-12-10T08:00:00+00:00")
                .put("created_at", "2026-12-09T10:00:00+00:00"))
            .put(JSONObject().put("notice_code", code)))
        val document = NativeDocument.fromJson(json)
        assertEquals(2, document.paymentNotices.size)
        val (first, second) = document.paymentNotices
        assertEquals(NativePaymentNotice("n1", code, creditor, 8200, "manual_qr", "", "2026-12-09T10:00:00+00:00"), first)
        assertFalse(first.paid)
        assertNull(second.amountCents)
        assertTrue(second.paid)
        assertTrue(NativeDocument.fromJson(JSONObject().put("id", "d2")).paymentNotices.isEmpty())
    }

    @Test
    fun parsesStickerAndLocationLookups() {
        val sticker = JSONObject().put("copy", JSONObject().put("sticker_code", "MED-00042"))
            .put("document", JSONObject().put("id", "d1").put("title", "Tari"))
        assertEquals(NativeLabelDocument("d1", "Tari", "MED-00042"), nativeStickerDocument(sticker))
        assertNull(nativeStickerDocument(JSONObject()))
        val location = JSONObject().put("location", JSONObject().put("name", "Box 1")).put("total", 3)
            .put("copies", JSONArray().put(sticker).put(JSONObject()))
        val lookup = NativeLocationLookup.fromJson(location)
        assertEquals("Box 1", lookup.name)
        assertEquals(3, lookup.total)
        assertEquals(listOf(NativeLabelDocument("d1", "Tari", "MED-00042")), lookup.documents)
    }

    // ---- offline queue ----

    private fun queueRoot() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "notice-queue-${UUID.randomUUID()}").apply { mkdirs() }

    @Test
    fun queueKeepsEachAccountSeparate() {
        val root = queueRoot()
        val queue = NativeNoticeQueue(root)
        queue.enqueue("https://one.example", "alice", payload, " Tari ")
        assertEquals(1, queue.count("https://one.example", "alice"))
        assertEquals(0, queue.count("https://one.example", "bob"))
        assertEquals(0, queue.count("https://two.example", "alice"))
        assertEquals(0, queue.count("", "alice"))
        assertEquals(0, queue.count("https://one.example", ""))
        val item = queue.pending("https://one.example", "alice").single()
        assertEquals(payload, item.payload)
        assertEquals("Tari", item.title)
        root.deleteRecursively()
    }

    @Test
    fun queueKeepsOneEntryPerNoticeAndDropsBrokenFiles() {
        val root = queueRoot()
        val queue = NativeNoticeQueue(root)
        val file = queue.enqueue("https://one.example", "alice", payload, "A")
        queue.enqueue("https://one.example", "alice", payload.lowercase(), "B")
        assertEquals("B", queue.pending("https://one.example", "alice").single().title)
        file.writeText("{\"payload\":\"nope\"}")
        assertTrue(queue.pending("https://one.example", "alice").isEmpty())
        assertFalse(file.exists())
        try {
            queue.enqueue("https://one.example", "alice", "not a notice", "")
            throw AssertionError("expected a refusal")
        } catch (_: IllegalArgumentException) {
        }
        root.deleteRecursively()
    }
}

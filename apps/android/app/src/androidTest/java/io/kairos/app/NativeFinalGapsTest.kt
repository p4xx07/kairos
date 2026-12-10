package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeFinalGapsTest {
    // Obviously fake identifiers.
    private val doc1 = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    private val doc2 = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
    private val doc3 = "cccccccc-cccc-4ccc-8ccc-cccccccccccc"
    private val tag = "22222222-2222-4222-8222-222222222222"
    private val rule = "44444444-4444-4444-8444-444444444444"
    private val grant = "66666666-6666-4666-8666-666666666666"

    private fun document(
        id: String = doc1, status: String = "ready", access: String = "owner", copy: Boolean = true,
        reviewed: Boolean = false, trashed: String = "", splitSource: Boolean = false, version: Int = 2,
    ) = NativeDocument(id, "Example bill", status, "", "", access, "v1", "none", "", "", false, trashed,
        isSplitSource = splitSource, versionNumber = version, duplicateOf = copy, duplicateReviewed = reviewed)

    // ---- Inbox: resolve all exact copies ----

    @Test fun exceptionsPathPagesWithAnEncodedCursor() {
        assertEquals("/api/documents?view=exceptions", nativeExceptionsPath(""))
        assertEquals("/api/documents?view=exceptions&cursor=a%2Bb%3D", nativeExceptionsPath("a+b="))
    }

    @Test fun onlySettledUnreviewedOwnCopiesAreResolved() {
        val docs = listOf(
            document(doc1),
            document(doc2, status = "processing"),
            document(doc3, reviewed = true),
            document("dddddddd-dddd-4ddd-8ddd-dddddddddddd", access = "edit"),
            document("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee", copy = false),
            document("ffffffff-ffff-4fff-8fff-ffffffffffff", trashed = "2026-12-01T10:00:00Z"),
            document(doc1),
        )
        assertEquals(listOf(doc1), nativeResolvableCopies(docs))
        assertTrue(nativeResolvableCopies(listOf(document(doc2, status = "pending"))).isEmpty())
    }

    @Test fun resolveBatchesHoldAtMostOneHundredDocuments() {
        val ids = (0 until 250).map { String.format("%08x-aaaa-4aaa-8aaa-aaaaaaaaaaaa", it) }
        val batches = nativeResolveBatches(ids + ids.take(3))
        assertEquals(3, batches.size)
        assertEquals(listOf(100, 100, 50), batches.map { it.getJSONArray("document_ids").length() })
        batches.forEach { assertEquals("trash", it.getString("action")) }
        assertTrue(nativeResolveBatches(emptyList()).isEmpty())
    }

    @Test fun accountGuardStopsWhenTheServerOrAccountChanges() {
        val guard = NativeAccountGuard("https://ripiano.example", "anna")
        assertTrue(guard.matches("https://ripiano.example", "anna"))
        assertFalse(guard.matches("https://ripiano.example", "bruno"))
        assertFalse(guard.matches("https://other.example", "anna"))
        assertFalse(guard.matches("", ""))
        assertFalse(NativeAccountGuard("", "").matches("", ""))
    }

    // ---- Overview collections ----

    @Test fun collectionPayloadIsAPinnedSavedSearch() {
        val body = nativeCollectionPayload("  Bills ", " TARI OR bollo ", tag)!!
        assertEquals("Bills", body.getString("name"))
        assertEquals("TARI OR bollo", body.getString("query"))
        assertEquals(tag, body.getString("tag_id"))
        assertTrue(body.getBoolean("dashboard_pinned"))
        val noTag = nativeCollectionPayload("Bills", "", "")!!
        assertTrue(noTag.isNull("tag_id"))
        assertEquals("", noTag.getString("query"))
    }

    @Test fun collectionPayloadRefusesBadInput() {
        assertNull(nativeCollectionPayload("  ", "", ""))
        assertNull(nativeCollectionPayload("x".repeat(101), "", ""))
        assertNull(nativeCollectionPayload("Bills", "q".repeat(201), ""))
        assertNull(nativeCollectionPayload("Bills", "", "not-a-tag"))
    }

    @Test fun collectionsStopAtSixAndOfferOwnUnpinnedViews() {
        val pinned = (1..6).map { NativeSavedView("0000000$it-0000-4000-8000-000000000000", "View $it", dashboardPinned = true) }
        assertFalse(nativeCanAddCollection(pinned))
        assertTrue(nativeCanAddCollection(pinned.drop(1)))
        val shared = NativeSavedView(doc1, "Shared", owned = false)
        val own = NativeSavedView(doc2, "Own")
        assertEquals(listOf(own), nativePinnableViews(pinned + shared + own))
        // A pinned view someone shared does not take a place on this person's dashboard.
        assertTrue(nativeCanAddCollection(pinned.drop(1) + shared.copy(dashboardPinned = true)))
    }

    // ---- Versions ----

    @Test fun versionSourcesAreOtherOwnReadyDocuments() {
        val results = listOf(document(doc1), document(doc2), document(doc3, status = "processing"),
            document("dddddddd-dddd-4ddd-8ddd-dddddddddddd", access = "edit"),
            document("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee", splitSource = true))
        assertEquals(listOf(doc2), nativeVersionSources(results, doc1).map { it.id })
    }

    @Test fun fromDocumentBodyCarriesBothVersions() {
        val body = nativeFromDocumentBody(document(doc2, version = 3), 5)!!
        assertEquals(doc2, body.getString("source_document_id"))
        assertEquals(3, body.getInt("source_version_number"))
        assertEquals(5, body.getInt("version_number"))
        val bare = nativeFromDocumentBody(document(doc2, version = 0), null)!!
        assertFalse(bare.has("source_version_number"))
        assertFalse(bare.has("version_number"))
        assertNull(nativeFromDocumentBody(document("bad"), 1))
        assertEquals("/api/documents/$doc1/versions/from-document", nativeFromDocumentPath(doc1))
        assertThrows(IllegalArgumentException::class.java) { nativeFromDocumentPath("../x") }
    }

    @Test fun documentListReadsTheOriginalName() {
        val json = JSONObject().put("id", doc1).put("title", "Bill").put("original_name", "bill.pdf").put("version_number", 2)
        val parsed = NativeDocument.fromJson(json)
        assertEquals("bill.pdf", parsed.originalName)
        assertEquals(2, parsed.versionNumber)
    }

    @Test fun onlyPdfAndPhotoVersionsArePreviewed() {
        fun version(name: String, id: String = doc1) = NativeVersion(id, 1, "", name, 10, "")
        assertTrue(nativeVersionPreviewable(version("scan.PDF")))
        assertTrue(nativeVersionPreviewable(version("photo.jpeg")))
        assertTrue(nativeVersionPreviewable(version("photo.png")))
        assertFalse(nativeVersionPreviewable(version("letter.docx")))
        assertFalse(nativeVersionPreviewable(version("mail.eml")))
        assertFalse(nativeVersionPreviewable(version("noextension")))
        assertFalse(nativeVersionPreviewable(version("scan.pdf", id = "")))
        assertEquals(setOf("application/pdf", "image/jpeg", "image/png"), NATIVE_PREVIEW_TYPES)
    }

    @Test fun previewStepsStayInsideTheDocument() {
        assertEquals(1, nativeStepPage(0, 1, 3))
        assertEquals(2, nativeStepPage(1, 1, 3))
        assertNull(nativeStepPage(2, 1, 3))
        assertNull(nativeStepPage(0, -1, 3))
        assertNull(nativeStepPage(0, 1, 1))
    }

    // ---- Matching phrases, barcodes, sharing ----

    @Test fun rulesParseForTagsAndFilingTargets() {
        val json = JSONObject().put("rules", JSONArray()
            .put(JSONObject().put("id", rule).put("tag_id", tag).put("pattern", " fattura ").put("match", "any"))
            .put(JSONObject().put("id", doc2).put("target_id", doc3).put("pattern", "Enel").put("match", "strange"))
            .put(JSONObject().put("id", "bad").put("tag_id", tag).put("pattern", "x"))
            .put(JSONObject().put("id", doc1).put("tag_id", tag).put("pattern", "  ")))
        val rules = NativeMatchRule.list(json)
        assertEquals(listOf(NativeMatchRule(rule, tag, "fattura", "any"), NativeMatchRule(doc2, doc3, "Enel", "phrase")), rules)
        assertTrue(NativeMatchRule.list(JSONObject()).isEmpty())
    }

    @Test fun ruleRequestsMatchThePwa() {
        val (tagPath, tagBody) = nativeRuleRequest("tag", tag, " luce ", "fuzzy")!!
        assertEquals("/api/rules", tagPath)
        assertEquals(tag, tagBody.getString("tag_id"))
        assertEquals("luce", tagBody.getString("pattern"))
        assertEquals("either", tagBody.getString("field"))
        assertEquals("fuzzy", tagBody.getString("match"))
        val (senderPath, senderBody) = nativeRuleRequest("sender", doc1, "Enel", "phrase")!!
        assertEquals("/api/filing-rules", senderPath)
        assertEquals("correspondent", senderBody.getString("kind"))
        assertEquals(doc1, senderBody.getString("target_id"))
        assertEquals("document_type", nativeRuleRequest("type", doc1, "Bolletta", "all")!!.second.getString("kind"))
        assertNull(nativeRuleRequest("tag", tag, "  ", "phrase"))
        assertNull(nativeRuleRequest("tag", tag, "x".repeat(201), "phrase"))
        assertNull(nativeRuleRequest("tag", tag, "x", "wild"))
        assertNull(nativeRuleRequest("tag", "bad", "x", "phrase"))
        assertNull(nativeRuleRequest("field", tag, "x", "phrase"))
        assertEquals("/api/rules/$rule", nativeRuleDeletePath("tag", rule))
        assertEquals("/api/filing-rules/$rule", nativeRuleDeletePath("type", rule))
        assertNull(nativeRuleDeletePath("tag", "../x"))
    }

    @Test fun barcodesFollowTheServerRules() {
        assertNull(nativeBarcodeProblem(""))
        assertNull(nativeBarcodeProblem(" ARCHIVE-BILLS "))
        assertEquals(NativeBarcodeProblem.LENGTH, nativeBarcodeProblem("A".repeat(101)))
        assertEquals(NativeBarcodeProblem.CHARACTERS, nativeBarcodeProblem("CITTÀ"))
        assertEquals(NativeBarcodeProblem.CHARACTERS, nativeBarcodeProblem("A\tB"))
        assertEquals(NativeBarcodeProblem.RESERVED, nativeBarcodeProblem("patcht"))
        assertEquals(NativeBarcodeProblem.RESERVED, nativeBarcodeProblem("ASN 000123"))
        assertEquals(NativeBarcodeProblem.RESERVED, nativeBarcodeProblem("tag:Bills"))
        assertNull(nativeBarcodeProblem("ASNX12"))
        assertEquals("ARCHIVE-BILLS", nativeBarcodeBody(" ARCHIVE-BILLS ")!!.getString("barcode_value"))
        assertEquals("", nativeBarcodeBody("")!!.getString("barcode_value"))
        assertNull(nativeBarcodeBody("TAG:x"))
    }

    @Test fun newTagExtrasAddPhrasesAndBarcode() {
        assertEquals(listOf("invoice", "electricity"), nativeTagKeywords(" invoice, ,electricity "))
        assertNull(nativeTagKeywords((1..21).joinToString(",") { "w$it" }))
        assertNull(nativeTagKeywords("x".repeat(201)))
        val body = nativeWithTagExtras(JSONObject().put("name", "Bills"), "fattura, luce", "BILLS")!!
        assertEquals(2, body.getJSONArray("keywords").length())
        assertEquals("BILLS", body.getString("barcode_value"))
        val plain = nativeWithTagExtras(JSONObject().put("name", "Bills"), "", "")!!
        assertFalse(plain.has("keywords"))
        assertFalse(plain.has("barcode_value"))
        assertNull(nativeWithTagExtras(JSONObject(), "", "PATCHT"))
    }

    @Test fun objectAccessPathsUseTheServerKinds() {
        assertEquals("/api/object-access/tag/$tag", nativeObjectAccessPath("tag", tag))
        assertEquals("/api/object-access/correspondent/$doc1/$grant", nativeObjectAccessPath("sender", doc1, grant))
        assertEquals("/api/object-access/document_type/$doc1", nativeObjectAccessPath("type", doc1))
        assertNull(nativeObjectAccessPath("field", doc1))
        assertNull(nativeObjectAccessPath("tag", "bad"))
        assertNull(nativeObjectAccessPath("tag", tag, "bad"))
    }

    // ---- Browse copies ----

    @Test fun browseRunsParseAndOneRunsAtATime() {
        val json = JSONObject().put("runs", JSONArray()
            .put(JSONObject().put("id", doc1).put("status", "complete").put("document_count", 12)
                .put("folder", "browse/owners/1/complete/2026").put("created_at", "2026-12-01T10:00:00Z"))
            .put(JSONObject().put("id", doc2).put("status", "failed").put("folder", JSONObject.NULL).put("error", "No space")
                .put("can_retry", true))
            .put(JSONObject().put("id", "bad").put("status", "pending")))
        val runs = NativeBrowseRun.list(json)
        assertEquals(2, runs.size)
        assertEquals(12, runs[0].documentCount)
        assertEquals("browse/owners/1/complete/2026", runs[0].folder)
        assertEquals("", runs[1].folder)
        assertTrue(runs[1].canRetry)
        assertFalse(nativeBrowseActive(runs))
        assertTrue(nativeBrowseActive(runs + runs[0].copy(status = "running")))
        assertEquals("/api/browse-exports/$doc1/retry", nativeBrowseActionPath(doc1, "retry"))
        assertThrows(IllegalArgumentException::class.java) { nativeBrowseActionPath(doc1, "delete") }
    }
}

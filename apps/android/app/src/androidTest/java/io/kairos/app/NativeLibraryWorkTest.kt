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
class NativeLibraryWorkTest {
    // Obviously fake identifiers.
    private val viewId = "11111111-1111-4111-8111-111111111111"
    private val tag = "22222222-2222-4222-8222-222222222222"
    private val sender = "33333333-3333-4333-8333-333333333333"
    private val field = "55555555-5555-4555-8555-555555555555"
    private val doc1 = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    private val doc2 = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"

    private fun definition(kind: String) = NativeCustomField(field, "Example amount", kind, null)
    private fun filters(value: String = "", min: String = "", max: String = "") =
        NativeLibraryFilters(customFieldId = field, customValue = value, customMin = min, customMax = max)

    private fun document(
        status: String = "ready", access: String = "owner", actionStatus: String = "none", due: String = "",
        warning: String = "", warningReviewed: Boolean = false, copy: Boolean = false, copyReviewed: Boolean = false,
    ) = NativeDocument(doc1, "Example bill", status, "", "", access, "v1", actionStatus, due, "", false,
        processingWarning = warning, warningReviewed = warningReviewed, duplicateOf = copy, duplicateReviewed = copyReviewed)

    // ---- Custom-field filters ----

    @Test fun customFieldFilterGoesOnTheLibraryRequestAndStaysWithPaging() {
        val path = nativeListPath("documents", "", "c2", filters(min = "10", max = "20.5"))
        assertEquals("/api/documents?view=documents&custom_field_id=$field&custom_min=10&custom_max=20.5&cursor=c2", path)
        val text = nativeListPath("documents", "", "", filters(value = "acqua e luce"))
        assertTrue(text, text.endsWith("&custom_field_id=$field&custom_value=acqua+e+luce"))
        assertEquals("/api/documents?view=actions", nativeListPath("actions", "", "", filters(value = "x")))
    }

    @Test fun customFieldShapeIsCheckedWithoutTheType() {
        assertTrue(filters(value = "1").valid())
        assertTrue(filters(min = "1").valid())
        assertFalse("value and range", filters(value = "1", min = "2").valid())
        assertFalse("value without field", NativeLibraryFilters(customValue = "1").valid())
        assertFalse("not a UUID", NativeLibraryFilters(customFieldId = "../x").valid())
        assertFalse("too long", filters(value = "x".repeat(501)).valid())
    }

    @Test fun choosingAValueOrRangeReplacesTheOtherAsInThePwa() {
        val withValue = filters(min = "1", max = "2").withCustomValue("5")
        assertEquals(listOf("5", "", ""), listOf(withValue.customValue, withValue.customMin, withValue.customMax))
        val withRange = withValue.withCustomRange("3", "")
        assertEquals(listOf("", "3", ""), listOf(withRange.customValue, withRange.customMin, withRange.customMax))
        val other = withRange.withCustomField(tag)
        assertEquals(listOf(tag, "", "", ""), listOf(other.customFieldId, other.customValue, other.customMin, other.customMax))
    }

    @Test fun customFilterRulesFollowTheFieldType() {
        fun problem(kind: String, f: NativeLibraryFilters) = nativeCheckCustomFilter(f, definition(kind)).problem
        assertNull(problem("boolean", filters(value = "yes")))
        assertEquals(NativeCustomFilterProblem.VALUE, problem("boolean", filters(value = "maybe")))
        assertEquals(NativeCustomFilterProblem.RANGE_KIND, problem("boolean", filters(min = "1")))
        assertNull(problem("text", filters(value = "luce")))
        assertEquals(NativeCustomFilterProblem.RANGE_KIND, problem("text", filters(max = "z")))
        assertEquals(NativeCustomFilterProblem.VALUE, problem("number", filters(value = "twelve")))
        assertEquals(NativeCustomFilterProblem.RANGE_ORDER, problem("number", filters(min = "20", max = "3")))
        assertEquals(NativeCustomFilterProblem.VALUE, problem("date", filters(value = "2026-02-30")))
        assertEquals(NativeCustomFilterProblem.RANGE_ORDER, problem("date", filters(min = "2026-12-01", max = "2026-01-01")))
        assertEquals(NativeCustomFilterProblem.EXACT_AND_RANGE, problem("date", filters(value = "2026-01-01", min = "2026-01-01")))
        assertEquals(NativeCustomFilterProblem.FIELD_MISSING, nativeCheckCustomFilter(filters(value = "1"), null).problem)
        assertEquals(NativeCustomFilterProblem.VALUE, problem("colour", filters(value = "red")))
    }

    @Test fun numberFiltersAcceptADecimalCommaAndSendADot() {
        val checked = nativeCheckCustomFilter(filters(min = " 12,5 ", max = "100"), definition("number"))
        assertNull(checked.problem)
        assertEquals("12.5", checked.filters!!.customMin)
        assertEquals("100", checked.filters!!.customMax)
        val none = nativeCheckCustomFilter(NativeLibraryFilters(sort = "oldest"), null)
        assertEquals(NativeLibraryFilters(sort = "oldest"), none.filters)
    }

    @Test fun aDeletedCustomFieldIsDroppedFromTheFilters() {
        val choices = NativeLibraryChoices(customFields = listOf(definition("number")))
        assertEquals(filters(min = "1"), filters(min = "1").keepKnown(choices))
        assertEquals(NativeLibraryFilters(), filters(min = "1").keepKnown(NativeLibraryChoices()))
    }

    // ---- Saved search changes ----

    @Test fun sharedViewsCarryTheirAccessLevel() {
        val json = JSONObject().put("saved_views", JSONArray()
            .put(JSONObject().put("id", viewId).put("name", "Example").put("level", "edit")
                .put("owner", JSONObject().put("id", 2).put("name", "Example Owner")))
            .put(JSONObject().put("id", tag).put("name", "Odd").put("level", "admin")))
        val views = NativeSavedView.list(json, "saved_views", owned = false)
        assertEquals("edit", views[0].level)
        assertTrue(views[0].canRename)
        assertEquals("", views[1].level)
        assertFalse(views[1].canRename)
        assertTrue(NativeSavedView(viewId, "Mine").canRename)
    }

    @Test fun renameUsesTheRightRouteForOwnAndSharedViews() {
        val (own, body) = nativeSavedViewRename(NativeSavedView(viewId, "Old"), "  New name ")!!
        assertEquals("/api/saved-views/$viewId", own)
        assertEquals("New name", body.getString("name"))
        assertEquals(1, body.length())
        val shared = nativeSavedViewRename(NativeSavedView(viewId, "Old", owned = false, level = "edit"), "New")!!
        assertEquals("/api/shared-filing/saved_view/$viewId", shared.first)
        assertNull(nativeSavedViewRename(NativeSavedView(viewId, "Old", owned = false, level = "view"), "New"))
        assertNull(nativeSavedViewRename(NativeSavedView(viewId, "Old"), " "))
        assertNull(nativeSavedViewRename(NativeSavedView(viewId, "Old"), "x".repeat(101)))
    }

    @Test fun updateReplacesTheFiltersButKeepsNameAndPin() {
        val view = NativeSavedView(viewId, "Bills", dashboardPinned = true)
        val body = nativeSavedViewUpdate(view, " TARI ", NativeLibraryFilters(sort = "oldest", tagId = tag,
            customFieldId = field, customValue = "yes"))!!
        assertFalse(body.has("name"))
        assertFalse(body.has("dashboard_pinned"))
        assertFalse(body.has("sort"))
        assertEquals("TARI", body.getString("query"))
        assertEquals(tag, body.getString("tag_id"))
        assertTrue("cleared filters are sent as cleared", body.isNull("correspondent_id"))
        assertEquals(field, body.getString("custom_field_id"))
        assertEquals("yes", body.getString("custom_value"))
        assertNull(nativeSavedViewUpdate(view.copy(owned = false, level = "edit"), "", NativeLibraryFilters()))
        assertNull(nativeSavedViewUpdate(view, "", NativeLibraryFilters(dateFrom = "2026-02-01", dateTo = "2026-01-01")))
    }

    @Test fun onlyOwnViewsCanBeShared() {
        val view = NativeSavedView(viewId, "Bills")
        assertEquals("/api/object-access/saved_view/$viewId", nativeSavedViewAccessPath(view))
        assertEquals("/api/object-access/saved_view/$viewId/$tag", nativeSavedViewAccessPath(view, tag))
        assertThrows(IllegalArgumentException::class.java) { nativeSavedViewAccessPath(view.copy(owned = false)) }
        assertThrows(IllegalArgumentException::class.java) { nativeSavedViewAccessPath(view, "../1") }
        val grant = nativeGrantBody(NativeShareTarget("group", 3, "Example group"), "edit")!!
        assertEquals(3, grant.getInt("group_id"))
        assertEquals("edit", grant.getString("level"))
    }

    // ---- Bulk actions ----

    @Test fun bulkDateSetsOrClearsWithAValidDate() {
        val set = nativeBulkRequest(NativeBulkAction.SetDate("2026-04-15"), listOf(doc1, doc2))
        assertEquals("/api/documents/bulk-date", set.path)
        assertEquals("2026-04-15", set.body.getString("document_date"))
        val clear = nativeBulkRequest(NativeBulkAction.SetDate(null), listOf(doc1))
        assertTrue(clear.body.has("document_date"))
        assertTrue(clear.body.isNull("document_date"))
        for (bad in listOf("2026-02-30", "15/04/2026", "2026-4-15", "")) {
            assertThrows(bad, IllegalArgumentException::class.java) { nativeBulkRequest(NativeBulkAction.SetDate(bad), listOf(doc1)) }
        }
    }

    @Test fun learnedFilingAndRebuildUseThePwaRoutes() {
        val learned = nativeBulkRequest(NativeBulkAction.LearnedFiling, listOf(doc1))
        assertEquals("/api/documents/bulk-learned-filing", learned.path)
        assertEquals(listOf("document_ids"), learned.body.keys().asSequence().toList())
        val rebuild = nativeBulkRequest(NativeBulkAction.RebuildPdf, listOf(doc1))
        assertEquals("/api/documents/bulk-reprocess", rebuild.path)
        assertEquals("rebuild", rebuild.body.getString("mode"))
    }

    @Test fun learnedAndRebuildResultsKeepUnchangedDocumentsSelected() {
        val learned = NativeBulkResult.fromJson(NativeBulkAction.LearnedFiling, JSONObject()
            .put("updated", 1).put("assignments", 3).put("skipped", 1).put("skipped_ids", JSONArray().put(doc2)))
        assertEquals(1, learned.count)
        assertEquals(3, learned.assignments)
        assertEquals(listOf(doc2), learned.remainingSelection(listOf(doc1, doc2)))
        val rebuild = NativeBulkResult.fromJson(NativeBulkAction.RebuildPdf, JSONObject()
            .put("scheduled", 2).put("skipped", 0).put("skipped_ids", JSONArray()))
        assertEquals(2, rebuild.count)
        assertTrue(rebuild.remainingSelection(listOf(doc1, doc2)).isEmpty())
        val date = NativeBulkResult.fromJson(NativeBulkAction.SetDate(null), JSONObject().put("updated", 2))
        assertEquals(2, date.count)
    }

    @Test fun exportAllowsOneToTwentyDistinctDocuments() {
        assertEquals("/api/documents/export?document_ids=$doc1&document_ids=$doc2", nativeExportPath(listOf(doc1, doc2)))
        val twenty = (1..20).map { "00000000-0000-4000-8000-%012d".format(it) }
        assertTrue(nativeExportPath(twenty).startsWith("/api/documents/export?"))
        assertThrows(IllegalArgumentException::class.java) { nativeExportPath(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { nativeExportPath(twenty + doc1) }
        assertThrows(IllegalArgumentException::class.java) { nativeExportPath(listOf(doc1, doc1)) }
        assertThrows(IllegalArgumentException::class.java) { nativeExportPath(listOf("x&admin=1")) }
    }

    // ---- Search ----

    @Test fun meaningSearchMirrorsTheServerConditions() {
        assertTrue(nativeMeaningSearch(true, "electricity bill", ""))
        assertTrue(nativeMeaningSearch(true, "tax", "relevance"))
        assertFalse("off on the server", nativeMeaningSearch(false, "electricity bill", ""))
        assertFalse("too short", nativeMeaningSearch(true, " ab ", ""))
        assertFalse("field terms", nativeMeaningSearch(true, "tag:tax bills", ""))
        assertFalse("another order", nativeMeaningSearch(true, "electricity", "newest"))
    }

    @Test fun pageReadsASpellingSuggestion() {
        assertEquals("electricity", NativePage.fromJson(JSONObject("""{"documents":[],"suggestion":"electricity"}""")).suggestion)
        assertEquals("", NativePage.fromJson(JSONObject("""{"documents":[],"suggestion":null}""")).suggestion)
    }

    // ---- Shared with me ----

    @Test fun sharedChipsCoverSavedSearchesTagsSendersAndTypes() {
        val owner = JSONObject().put("id", 2).put("name", "Example Owner")
        val json = JSONObject()
            .put("saved_views", JSONArray().put(JSONObject().put("id", viewId).put("name", "Utilities").put("owner", owner)
                .put("query", "luce").put("tag_id", tag).put("correspondent_id", JSONObject.NULL).put("date_from", "2026-01-01")))
            .put("tags", JSONArray().put(JSONObject().put("id", tag).put("name", "Home").put("owner", owner))
                .put(JSONObject().put("id", "bad").put("name", "Broken")))
            .put("correspondents", JSONArray().put(JSONObject().put("id", sender).put("name", "Example Power Co").put("owner", owner)))
            .put("document_types", JSONArray())
        val chips = nativeSharedChips(json)
        assertEquals(listOf("saved_view", "tag", "correspondent"), chips.map { it.kind })
        assertEquals(listOf("q" to "luce", "tag_id" to tag, "date_from" to "2026-01-01"), chips[0].params)
        assertEquals("Example Owner", chips[1].owner)
        assertTrue(nativeSharedChips(JSONObject()).isEmpty())
    }

    @Test fun sharedListCombinesTheChipWithTypedWords() {
        val chip = NativeSharedChip("v1", "saved_view", "Utilities", "Example Owner", listOf("q" to "luce", "tag_id" to tag))
        assertEquals("/api/documents?view=shared&q=luce+march&tag_id=$tag&cursor=c2", nativeSharedListPath(" march ", "c2", chip))
        assertEquals("/api/documents?view=shared&q=luce&tag_id=$tag", nativeSharedListPath("", "", chip))
        assertEquals("/api/documents?view=shared&correspondent_id=$sender",
            nativeSharedListPath("", "", NativeSharedChip("c", "correspondent", "X", "Y", listOf("correspondent_id" to sender))))
        assertEquals("/api/documents?view=shared&q=rent", nativeSharedListPath("rent", "", null))
    }

    // ---- Inbox and Needs action ----

    @Test fun documentReadsInboxAndSharedDetails() {
        val json = JSONObject("""{"id":"$doc1","title":"Scan","status":"ready","access":"edit","shared_by":"example-owner",
            "processing_warning":"damaged_pdf","warning":"Partly readable","processing_warning_reviewed_at":null,
            "duplicate_of":{"id":"$doc2","title":"Original"},"duplicate_reviewed_at":null,"error":""}""")
        val document = NativeDocument.fromJson(json)
        assertTrue(document.openWarning)
        assertTrue(document.openCopy)
        assertEquals("Original", document.duplicateOfTitle)
        assertEquals("example-owner", document.sharedBy)
        assertEquals("Partly readable", document.warning)
        val reviewed = NativeDocument.fromJson(json.put("processing_warning_reviewed_at", "2026-12-01T10:00:00Z")
            .put("duplicate_reviewed_at", "2026-12-01T10:00:00Z"))
        assertFalse(reviewed.openWarning)
        assertFalse(reviewed.openCopy)
    }

    @Test fun inboxOffersThePwaActionsForEachProblem() {
        assertEquals(listOf(NativeWorkAction.RETRY_OCR), nativeWorkActions(document(status = "failed"), "exceptions"))
        assertEquals(listOf(NativeWorkAction.MARK_CHECKED), nativeWorkActions(document(warning = "damaged_pdf"), "exceptions"))
        assertTrue(nativeWorkActions(document(warning = "damaged_pdf", warningReviewed = true), "exceptions").isEmpty())
        assertEquals(listOf(NativeWorkAction.KEEP_BOTH, NativeWorkAction.TRASH_COPY), nativeWorkActions(document(copy = true), "exceptions"))
        assertEquals("a copy still in OCR cannot be trashed yet", listOf(NativeWorkAction.KEEP_BOTH),
            nativeWorkActions(document(status = "processing", copy = true), "exceptions"))
        assertTrue(nativeWorkActions(document(copy = true, copyReviewed = true), "exceptions").isEmpty())
        assertTrue("never on someone else's document", nativeWorkActions(document(status = "failed", access = "edit"), "exceptions").isEmpty())
    }

    @Test fun needsActionOffersDoneForOpenItems() {
        assertEquals(listOf(NativeWorkAction.MARK_DONE), nativeWorkActions(document(actionStatus = "open"), "actions"))
        assertTrue(nativeWorkActions(document(actionStatus = "done"), "actions").isEmpty())
        assertTrue(nativeWorkActions(document(actionStatus = "open"), "documents").isEmpty())
    }

    @Test fun itemRequestsMatchThePwa() {
        assertEquals(NativeWorkRequest("/api/documents/$doc1/retry", "POST", null).path,
            nativeWorkRequest(NativeWorkAction.RETRY_OCR, doc1).path)
        assertEquals("/api/documents/$doc1/trash", nativeWorkRequest(NativeWorkAction.TRASH_COPY, doc1).path)
        val done = nativeWorkRequest(NativeWorkAction.MARK_DONE, doc1)
        assertEquals("PATCH", done.method)
        assertEquals("done", done.body!!.getString("action_status"))
        assertTrue(nativeWorkRequest(NativeWorkAction.KEEP_BOTH, doc1).body!!.getBoolean("duplicate_reviewed"))
        assertTrue(nativeWorkRequest(NativeWorkAction.MARK_CHECKED, doc1).body!!.getBoolean("processing_warning_reviewed"))
        assertThrows(IllegalArgumentException::class.java) { nativeWorkRequest(NativeWorkAction.MARK_DONE, "../x") }
    }

    @Test fun calendarEventsStartAtUtcMidnight() {
        assertEquals(1_776_211_200_000L, nativeAllDayStart("2026-04-15"))
        assertNull(nativeAllDayStart(""))
        assertNull(nativeAllDayStart("2026-02-30"))
    }
}

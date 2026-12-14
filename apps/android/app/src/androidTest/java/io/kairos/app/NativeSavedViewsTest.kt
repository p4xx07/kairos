package io.kairos.app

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
class NativeSavedViewsTest {
    private val viewId = "11111111-1111-1111-1111-111111111111"
    private val tag = "22222222-2222-2222-2222-222222222222"
    private val sender = "33333333-3333-3333-3333-333333333333"
    private val type = "44444444-4444-4444-4444-444444444444"
    private val field = "55555555-5555-5555-5555-555555555555"

    private fun json(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
        put("id", viewId); put("name", "Bills")
        pairs.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
    }

    @Test fun parsesOwnAndSharedViews() {
        val own = NativeSavedView.list(JSONObject().put("views", JSONArray()
            .put(json("query" to "TARI", "dashboard_pinned" to true, "tag_id" to tag, "date_from" to "2026-01-01",
                "custom_field_id" to null))
            .put(JSONObject().put("id", "not-a-uuid").put("name", "Broken"))
            .put(JSONObject().put("id", viewId).put("name", "  "))), "views", owned = true)
        assertEquals(1, own.size)
        val view = own.single()
        assertEquals("TARI", view.query)
        assertTrue(view.dashboardPinned)
        assertEquals(tag, view.tagId)
        assertEquals("", view.customFieldId)
        assertFalse(view.usesCustomField)
        val shared = NativeSavedView.list(JSONObject().put("saved_views", JSONArray()
            .put(json("level" to "view", "owner" to JSONObject().put("id", 2).put("name", "Anna")))), "saved_views", owned = false)
        assertFalse(shared.single().owned)
        assertEquals("Anna", shared.single().ownerName)
        assertTrue(NativeSavedView.list(JSONObject(), "views", owned = true).isEmpty())
    }

    @Test fun ownViewMapsEverySupportedFilterAndKeepsSort() {
        val view = NativeSavedView.fromJson(json("query" to " bollo ", "tag_id" to tag, "correspondent_id" to sender,
            "document_type_id" to type, "copy_status" to "paper", "date_from" to "2026-01-01", "date_to" to "2026-06-30"))!!
        val applied = view.toLibrary("title_asc")
        assertEquals("bollo", applied.search)
        assertEquals(NativeLibraryFilters("title_asc", "2026-01-01", "2026-06-30", "paper", sender, type, tag), applied.filters)
        assertTrue(applied.gaps.isEmpty())
        assertTrue(applied.filters.valid())
    }

    @Test fun customFieldFiltersNowApplyToTheLibrary() {
        val view = NativeSavedView.fromJson(json("custom_field_id" to field, "custom_value" to " 42 ", "tag_id" to tag))!!
        assertTrue(view.usesCustomField)
        val applied = view.toLibrary()
        assertTrue(applied.gaps.isEmpty())
        assertEquals(field, applied.filters.customFieldId)
        assertEquals("42", applied.filters.customValue)
        assertEquals(tag, applied.filters.tagId)
        val range = NativeSavedView(viewId, "Range", customFieldId = field, customMin = "10", customMax = "20").toLibrary()
        assertEquals(listOf("10", "20"), listOf(range.filters.customMin, range.filters.customMax))
        // An exact value together with a range, or a value without a field, is not something the server stores; leave it out.
        val broken = NativeSavedView(viewId, "Broken", customFieldId = field, customValue = "1", customMin = "2").toLibrary()
        assertEquals(setOf(NativeSavedViewGap.INVALID), broken.gaps)
        assertEquals("", broken.filters.customFieldId)
        assertEquals(setOf(NativeSavedViewGap.INVALID), NativeSavedView(viewId, "Orphan", customValue = "1").toLibrary().gaps)
        // Someone else's custom field belongs to them.
        val shared = view.copy(owned = false).toLibrary()
        assertEquals(setOf(NativeSavedViewGap.OTHER_PERSON_FILING), shared.gaps)
        assertEquals(NativeLibraryFilters(), shared.filters)
    }

    @Test fun sharedViewLeavesOutTheOwnersFilingButKeepsTextAndDates() {
        val view = NativeSavedView.fromJson(json("query" to "rent", "tag_id" to tag, "correspondent_id" to sender,
            "date_to" to "2026-12-31", "copy_status" to "virtual"), owned = false)!!
        val applied = view.toLibrary()
        assertEquals(setOf(NativeSavedViewGap.OTHER_PERSON_FILING), applied.gaps)
        assertEquals(NativeLibraryFilters(dateTo = "2026-12-31", copyStatus = "virtual"), applied.filters)
        assertEquals("rent", applied.search)
    }

    @Test fun invalidStoredValuesAreDroppedAndReported() {
        val applied = NativeSavedView(viewId, "Odd", tagId = "nope", copyStatus = "lost",
            dateFrom = "2026-05-01", dateTo = "2026-01-01").toLibrary("bogus")
        assertEquals(setOf(NativeSavedViewGap.INVALID), applied.gaps)
        assertEquals(NativeLibraryFilters(), applied.filters)
        assertEquals(setOf(NativeSavedViewGap.INVALID), NativeSavedView(viewId, "Bad", dateFrom = "yesterday").toLibrary().gaps)
    }

    @Test fun collectionPathKeepsCustomFieldsForOwnViewsOnly() {
        val own = NativeSavedView(viewId, "Big bills", query = "luce", customFieldId = field, customMin = "100", tagId = tag)
        val path = nativeCollectionPath(own)
        assertTrue(path, path.startsWith("/api/documents?view=documents&q=luce&sort=newest"))
        assertTrue(path, path.contains("tag_id=$tag"))
        assertTrue(path, path.endsWith("&custom_field_id=$field&custom_min=100&preview=collection"))
        val shared = nativeCollectionPath(own.copy(owned = false))
        assertFalse(shared, shared.contains("custom_field_id") || shared.contains("tag_id"))
    }

    @Test fun payloadSavesCurrentFiltersWithoutSort() {
        val body = nativeSavedViewPayload("  Bills ", " TARI ", NativeLibraryFilters("oldest", " 2026-01-01 ", "", "missing", sender, "", tag))!!
        assertEquals("Bills", body.getString("name"))
        assertEquals("TARI", body.getString("query"))
        assertEquals("missing", body.getString("copy_status"))
        assertEquals(tag, body.getString("tag_id"))
        assertEquals(sender, body.getString("correspondent_id"))
        assertTrue(body.isNull("document_type_id"))
        assertEquals("2026-01-01", body.getString("date_from"))
        assertTrue(body.isNull("date_to"))
        assertFalse(body.has("sort"))
        assertFalse("pinning is a separate choice", body.has("dashboard_pinned"))
        assertTrue(body.isNull("custom_field_id"))
        assertEquals("", body.getString("custom_value"))
        val custom = nativeSavedViewPayload("Big", "", NativeLibraryFilters(customFieldId = field, customMin = " 100 "))!!
        assertEquals(field, custom.getString("custom_field_id"))
        assertEquals("100", custom.getString("custom_min"))
        assertEquals("", custom.getString("custom_max"))
    }

    @Test fun payloadRejectsBadNamesSearchesAndFilters() {
        assertNull(nativeSavedViewPayload("  ", "", NativeLibraryFilters()))
        assertNull(nativeSavedViewPayload("x".repeat(101), "", NativeLibraryFilters()))
        assertNull(nativeSavedViewPayload("Ok", "q".repeat(201), NativeLibraryFilters()))
        assertNull(nativeSavedViewPayload("Ok", "", NativeLibraryFilters(dateFrom = "2026-02-01", dateTo = "2026-01-01")))
        assertTrue(nativeSavedViewPayload("Ok", "", NativeLibraryFilters()) != null)
    }

    @Test fun onlyOwnViewsHaveAChangeRoute() {
        assertEquals("/api/saved-views/$viewId", nativeSavedViewPath(NativeSavedView(viewId, "Mine")))
        assertThrows(IllegalArgumentException::class.java) { nativeSavedViewPath(NativeSavedView(viewId, "Theirs", owned = false)) }
        assertThrows(IllegalArgumentException::class.java) { nativeSavedViewPath(NativeSavedView("../x", "Bad")) }
    }

    @Test fun savedViewRoundTripsThroughLibraryAndPayload() {
        val filters = NativeLibraryFilters("", "2026-01-01", "2026-03-31", "paper", sender, type, tag, field, "", "5", "9.5")
        val body = nativeSavedViewPayload("Q1", "acqua", filters)!!.put("id", viewId)
        val applied = NativeSavedView.fromJson(body)!!.toLibrary()
        assertEquals(filters, applied.filters)
        assertEquals("acqua", applied.search)
    }
}

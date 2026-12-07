package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeDocumentTest {
    @Test fun patchSendsOnlyChangedFieldsAndKeepsServerVersion() {
        val source = JSONObject().put("id", "document-id").put("title", "Existing")
            .put("document_date", JSONObject.NULL).put("action_status", "none")
            .put("action_due_date", JSONObject.NULL).put("action_note", "")
            .put("access", "owner").put("edit_version", "v1-token")
        val document = NativeDocument.fromJson(source)
        assertEquals("", document.date)
        val unchanged = document.patch(NativeDocumentDraft("Existing", "", "none", "", ""))
        assertEquals(1, unchanged.length())
        val changed = document.patch(NativeDocumentDraft("Renamed", "", "open", "", ""))
        assertEquals("v1-token", changed.getString("base_version"))
        assertEquals("Renamed", changed.getString("title"))
        assertEquals("open", changed.getString("action_status"))
        assertFalse(changed.has("document_date"))
        assertFalse(changed.has("action_note"))
    }

    @Test fun viewOnlyDocumentCannotBuildAnEditRequest() {
        val document = NativeDocument.fromJson(JSONObject().put("id", "document-id")
            .put("title", "Read only").put("access", "view").put("edit_version", "v1-token"))
        var blocked = false
        try {
            document.patch(NativeDocumentDraft("Changed", "", "none", "", ""))
        } catch (_: IllegalArgumentException) {
            blocked = true
        }
        assertTrue(blocked)
    }

    @Test fun pageCursorAndDocumentsAppendWithoutDuplicates() {
        val first = NativePage.fromJson(JSONObject().put("documents", JSONArray()
            .put(JSONObject().put("id", "one").put("title", "First")))
            .put("next_cursor", "signed-cursor"))
        val second = NativePage.fromJson(JSONObject().put("documents", JSONArray()
            .put(JSONObject().put("id", "one").put("title", "First again"))
            .put(JSONObject().put("id", "two").put("title", "Second")))
            .put("next_cursor", JSONObject.NULL))
        assertEquals("signed-cursor", first.nextCursor)
        assertEquals("", second.nextCursor)
        assertEquals(listOf("one", "two"), appendNativePage(first.documents, second).map { it.id })
    }

    @Test fun trashStateComesFromTheServer() {
        val active = NativeDocument.fromJson(JSONObject().put("id", "one").put("trashed_at", JSONObject.NULL))
        val trashed = NativeDocument.fromJson(JSONObject().put("id", "two")
            .put("trashed_at", "2026-12-07T18:00:00+00:00"))
        assertEquals("", active.trashedAt)
        assertTrue(trashed.trashedAt.isNotBlank())
    }

    @Test fun filingPatchSendsChosenIdsWithoutOverwritingOtherFields() {
        val source = JSONObject().put("id", "document-id").put("title", "Existing")
            .put("access", "owner").put("edit_version", "v1-token")
            .put("correspondent", JSONObject().put("id", "sender-1").put("name", "Old sender"))
            .put("document_type", JSONObject.NULL)
            .put("tags", JSONArray().put(JSONObject().put("id", "tag-1").put("name", "Keep")))
        val document = NativeDocument.fromJson(source)
        val draft = NativeDocumentDraft("Existing", "", "", "", "",
            correspondentId = "sender-2", documentTypeId = "type-1", tagIds = setOf("tag-1", "tag-2"))
        val patch = document.patch(draft)
        assertEquals("sender-2", patch.getString("correspondent_id"))
        assertEquals("type-1", patch.getString("document_type_id"))
        assertEquals(setOf("tag-1", "tag-2"), (0 until patch.getJSONArray("tags").length())
            .map { patch.getJSONArray("tags").getString(it) }.toSet())
        assertFalse(patch.has("title"))
    }

    @Test fun sharedEditDoesNotChangeOwnerFiling() {
        val document = NativeDocument.fromJson(JSONObject().put("id", "document-id")
            .put("title", "Existing").put("access", "edit").put("edit_version", "v1-token"))
        val patch = document.patch(NativeDocumentDraft("New title", "", "", "", "",
            correspondentId = "sender-2", tagIds = setOf("tag-1")))
        assertEquals("New title", patch.getString("title"))
        assertFalse(patch.has("correspondent_id"))
        assertFalse(patch.has("tags"))
    }

    @Test fun filingCanBeClearedWithoutChangingTitle() {
        val source = JSONObject().put("id", "document-id").put("title", "Existing")
            .put("access", "owner").put("edit_version", "v1-token")
            .put("correspondent", JSONObject().put("id", "sender-1").put("name", "Sender"))
            .put("document_type", JSONObject().put("id", "type-1").put("name", "Type"))
            .put("tags", JSONArray().put(JSONObject().put("id", "tag-1").put("name", "Tag")))
        val patch = NativeDocument.fromJson(source).patch(NativeDocumentDraft("Existing", "", "", "", "",
            correspondentId = "", documentTypeId = "", tagIds = emptySet()))
        assertEquals("", patch.getString("correspondent_id"))
        assertEquals("", patch.getString("document_type_id"))
        assertEquals(0, patch.getJSONArray("tags").length())
        assertFalse(patch.has("title"))
    }

    @Test fun newFilingNameTrimsAndRejectsDuplicateOrOversizeChoice() {
        val existing = listOf(NativeFilingItem("id-1", "Electricity"))
        assertEquals("Water", newFilingName("  Water  ", existing))
        assertEquals(null, newFilingName("electricity", existing))
        assertEquals(null, newFilingName("   ", existing))
        assertEquals(null, newFilingName("x".repeat(101), existing))
    }

    @Test fun notePageParsesBodyAndNextOffset() {
        val page = NativeNotePage.fromJson(JSONObject("""{
            "notes": [{"id":"n1","body":"Call insurer","author":"ada","created_at":"2026-12-07T10:00:00Z"}],
            "next_offset":50
        }"""))
        assertEquals(1, page.notes.size)
        assertEquals("Call insurer", page.notes.single().body)
        assertEquals("ada", page.notes.single().author)
        assertEquals(50, page.nextOffset)
        assertEquals(null, NativeNotePage.fromJson(JSONObject("""{"notes":[],"next_offset":null}""")).nextOffset)
    }

    @Test fun libraryFiltersKeepCursorBoundToTheSameSearch() {
        val filters = NativeLibraryFilters("title_asc", "2026-01-01", "2026-12-31", "paper")
        assertTrue(filters.valid())
        assertEquals("/api/documents?view=documents&q=power+bill&sort=title_asc&date_from=2026-01-01&date_to=2026-12-31&copy_status=paper&cursor=next%2Fpage",
            nativeListPath("documents", "power bill", "next/page", filters))
        assertEquals("/api/documents?view=exceptions&q=power+bill&cursor=next%2Fpage",
            nativeListPath("exceptions", "power bill", "next/page", filters))
    }

    @Test fun libraryRejectsInvalidOrReversedDates() {
        assertFalse(NativeLibraryFilters(dateFrom = "2026-02-30").valid())
        assertFalse(NativeLibraryFilters(dateFrom = "2026-12-01", dateTo = "2026-01-01").valid())
        assertTrue(NativeLibraryFilters(dateFrom = " 2026-01-01 ", dateTo = "2026-12-31").valid())
        assertFalse(NativeLibraryFilters(copyStatus = "unknown").valid())
    }
}

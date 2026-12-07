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
}

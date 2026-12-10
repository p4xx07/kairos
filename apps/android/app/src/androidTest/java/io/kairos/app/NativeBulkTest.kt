package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NativeBulkTest {
    private fun document(id: String = UUID.randomUUID().toString(), access: String = "owner", trashedAt: String = "") =
        NativeDocument(id, "Title", "ready", "", "", access, "v1", "none", "", "", false, trashedAt)

    private fun ids(body: JSONObject): List<String> {
        val array = body.getJSONArray("document_ids")
        return (0 until array.length()).map { array.getString(it) }
    }

    @Test fun toggleAddsAndRemovesOwnedDocumentsOnly() {
        val owned = document()
        val shared = document(access = "edit")
        val trashed = document(trashedAt = "2026-12-01T10:00:00Z")
        val selected = nativeToggleSelection(emptyList(), owned)
        assertEquals(listOf(owned.id), selected)
        assertEquals(selected, nativeToggleSelection(selected, shared))
        assertEquals(selected, nativeToggleSelection(selected, trashed))
        assertEquals(emptyList<String>(), nativeToggleSelection(selected, owned))
    }

    @Test fun toggleStopsAtTheServerLimitButStillDeselects() {
        val full = (1..NATIVE_BULK_LIMIT).map { UUID.randomUUID().toString() }
        val extra = document()
        assertEquals(full, nativeToggleSelection(full, extra))
        val first = document(id = full.first())
        assertEquals(full.drop(1), nativeToggleSelection(full, first))
    }

    @Test fun selectLoadedKeepsOrderSkipsOthersAndCapsAtLimit() {
        val owned = (1..120).map { document() }
        val mixed = listOf(document(access = "view")) + owned + listOf(owned.first())
        val selected = nativeSelectLoaded(mixed)
        assertEquals(NATIVE_BULK_LIMIT, selected.size)
        assertEquals(owned.take(NATIVE_BULK_LIMIT).map { it.id }, selected)
        assertEquals(emptyList<String>(), nativeSelectLoaded(listOf(document(access = "edit"))))
    }

    @Test fun tagRequestsMatchTheBulkTagsContract() {
        val id = UUID.randomUUID().toString()
        val tag = NativeFilingItem(UUID.randomUUID().toString(), "Tax")
        val add = nativeBulkRequest(NativeBulkAction.AddTag(tag), listOf(id))
        assertEquals("/api/documents/bulk-tags", add.path)
        assertEquals("add", add.body.getString("action"))
        assertEquals(tag.id, add.body.getString("tag_id"))
        assertEquals(listOf(id), ids(add.body))
        val remove = nativeBulkRequest(NativeBulkAction.RemoveTag(tag), listOf(id))
        assertEquals("remove", remove.body.getString("action"))
        assertEquals(3, remove.body.length())
    }

    @Test fun filingRequestsSetOrClearWithExplicitNull() {
        val id = UUID.randomUUID().toString()
        val sender = NativeFilingItem(UUID.randomUUID().toString(), "Bank")
        val set = nativeBulkRequest(NativeBulkAction.SetSender(sender), listOf(id))
        assertEquals("/api/documents/bulk-filing", set.path)
        assertEquals("correspondent", set.body.getString("field"))
        assertEquals(sender.id, set.body.getString("value_id"))
        val clear = nativeBulkRequest(NativeBulkAction.SetType(null), listOf(id))
        assertEquals("document_type", clear.body.getString("field"))
        assertTrue(clear.body.has("value_id"))
        assertTrue(clear.body.isNull("value_id"))
        assertTrue(clear.body.toString().contains("\"value_id\":null"))
    }

    @Test fun trashAndRetryRequests() {
        val selected = listOf(UUID.randomUUID().toString(), UUID.randomUUID().toString())
        val trash = nativeBulkRequest(NativeBulkAction.Trash, selected)
        assertEquals("/api/documents/bulk-trash", trash.path)
        assertEquals("trash", trash.body.getString("action"))
        assertEquals(selected, ids(trash.body))
        val retry = nativeBulkRequest(NativeBulkAction.RetryOcr, selected)
        assertEquals("/api/documents/bulk-reprocess", retry.path)
        assertEquals("retry", retry.body.getString("mode"))
    }

    @Test fun invalidSelectionsAreRefusedBeforeAnyRequest() {
        val id = UUID.randomUUID().toString()
        fun refused(block: () -> Unit) = try { block(); false } catch (_: IllegalArgumentException) { true }
        assertTrue(refused { nativeBulkRequest(NativeBulkAction.Trash, emptyList()) })
        assertTrue(refused { nativeBulkRequest(NativeBulkAction.Trash, listOf(id, id)) })
        assertTrue(refused { nativeBulkRequest(NativeBulkAction.Trash, listOf("not-a-uuid")) })
        assertTrue(refused { nativeBulkRequest(NativeBulkAction.Trash, (0..NATIVE_BULK_LIMIT).map { UUID.randomUUID().toString() }) })
        assertTrue(refused { nativeBulkRequest(NativeBulkAction.AddTag(NativeFilingItem("bad", "Tag")), listOf(id)) })
        assertTrue(refused { nativeBulkRequest(NativeBulkAction.SetSender(NativeFilingItem("", "None")), listOf(id)) })
        assertFalse(refused { nativeBulkRequest(NativeBulkAction.Trash, listOf(id.uppercase())) })
    }

    @Test fun resultsParseCountsAndRetryKeepsOnlySkippedSelected() {
        val a = UUID.randomUUID().toString()
        val b = UUID.randomUUID().toString()
        val updated = NativeBulkResult.fromJson(NativeBulkAction.Trash, JSONObject().put("updated", 2).put("action", "trash"))
        assertEquals(2, updated.count)
        assertEquals(emptyList<String>(), updated.remainingSelection(listOf(a, b)))
        val retry = NativeBulkResult.fromJson(NativeBulkAction.RetryOcr, JSONObject().put("scheduled", 1)
            .put("skipped", 1).put("skipped_ids", JSONArray(listOf(b, "someone-else"))))
        assertEquals(1, retry.count)
        assertEquals(1, retry.skipped)
        assertEquals(listOf(b), retry.remainingSelection(listOf(a, b)))
        val none = NativeBulkResult.fromJson(NativeBulkAction.RetryOcr, JSONObject())
        assertEquals(0, none.count)
        assertEquals(emptyList<String>(), none.remainingSelection(listOf(a)))
    }
}

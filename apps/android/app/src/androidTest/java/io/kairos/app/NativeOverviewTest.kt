package io.kairos.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class NativeOverviewTest {
    private fun overviewJson(documents: JSONObject = JSONObject(), health: JSONObject = JSONObject()) = JSONObject()
        .put("documents", documents)
        .put("monthly", JSONArray().put(JSONObject().put("month", "2026-11").put("count", 3))
            .put(JSONObject().put("month", "2026-12").put("count", 0)))
        .put("by_type", JSONArray().put(JSONObject().put("name", "Bill").put("count", 4)).put(JSONObject().put("count", 1)))
        .put("by_source", JSONObject().put("web", 2).put("android", 5).put("email", 2))
        .put("top_tags", JSONArray())
        .put("health", health)

    @Test fun recentLinksAreOptionalAndLimitedToFive() {
        assertTrue(NativeOverview.fromJson(overviewJson()).recent.isEmpty())
        val rows = JSONArray()
        repeat(7) { rows.put(JSONObject().put("id", "doc-$it").put("title", "Lease $it")) }
        val recent = NativeOverview.fromJson(overviewJson().put("recent", rows)).recent
        assertEquals(5, recent.size)
        assertEquals("doc-0", recent.first().id)
        assertEquals("Lease 4", recent.last().title)
    }

    @Test fun parsesTotalsChartsAndHealth() {
        val documents = JSONObject().put("total", 12).put("bytes", 3L * 1024 * 1024 * 1024).put("needs_action", 2)
            .put("overdue", 1).put("waiting", 4).put("pending", 1).put("processing", 2).put("failed", 1)
            .put("warnings", 0).put("duplicates", 3).put("untagged", 5)
        val health = JSONObject().put("backup", JSONObject().put("status", "complete").put("at", "2026-12-01T03:00:00Z"))
            .put("mailboxes", JSONObject().put("total", 2).put("with_errors", 1))
            .put("workflows", JSONObject().put("enabled", 3).put("failed_last_week", 0))
            .put("queues", JSONObject().put("celery", 0).put("maintenance", 0))
            .put("processing", JSONObject().put("problem", "worker_not_running"))
            .put("maintenance_worker", JSONObject().put("running", false))
        val overview = NativeOverview.fromJson(overviewJson(documents, health))
        assertEquals(12, overview.total)
        assertEquals(3, overview.inProgress)
        assertEquals(listOf("2026-11", "2026-12"), overview.monthly.map { it.name })
        assertEquals("unnamed rows are skipped", listOf(NativeCount("Bill", 4)), overview.byType)
        assertEquals(listOf("android", "email", "web"), overview.bySource.map { it.name })
        assertEquals("complete", overview.backupStatus)
        assertTrue(overview.archiveOwner)
        assertTrue(overview.maintenanceDown)
        assertEquals("worker_not_running", overview.processingProblem)
        assertEquals(listOf("failed" to "exceptions", "overdue" to "actions", "duplicates" to "exceptions", "mailboxes" to null),
            overview.attention().map { it.kind to it.view })
        assertTrue(overview.needsLook)
    }

    @Test fun calmOverviewForAnotherPersonAndOlderServer() {
        val overview = NativeOverview.fromJson(overviewJson(JSONObject().put("total", 1).put("waiting", 2),
            JSONObject().put("backup", JSONObject.NULL).put("queues", JSONObject.NULL).put("maintenance_worker", JSONObject.NULL)))
        assertEquals("without pending/processing the old waiting count is used", 2, overview.inProgress)
        assertNull(overview.pending)
        assertFalse(overview.archiveOwner)
        assertFalse(overview.maintenanceDown)
        assertEquals("", overview.backupStatus)
        assertTrue(overview.attention().isEmpty())
        assertFalse(overview.needsLook)
    }

    @Test fun emptyOrMalformedResponseGivesZeros() {
        val overview = NativeOverview.fromJson(JSONObject().put("documents", JSONObject().put("total", -4)))
        assertEquals(0, overview.total)
        assertTrue(overview.monthly.isEmpty())
        assertTrue(overview.bySource.isEmpty())
    }

    @Test fun collectionPreviewKeepsTotalAndFirstThree() {
        val documents = JSONArray()
        repeat(5) { documents.put(JSONObject().put("id", "00000000-0000-0000-0000-00000000000$it").put("title", "Doc $it")) }
        val preview = NativeCollectionPreview.fromJson(JSONObject().put("documents", documents)
            .put("counts", JSONObject().put("total", 42)))
        assertEquals(42, preview.total)
        assertEquals(42, NativePage.fromJson(JSONObject().put("documents", documents)
            .put("counts", JSONObject().put("total", 42))).total)
        assertEquals(documents.length(), NativePage.fromJson(JSONObject().put("documents", documents)).total)
        assertEquals(listOf("Doc 0", "Doc 1", "Doc 2"), preview.documents.map { it.title })
        assertEquals("missing counts fall back to the page", 0,
            NativeCollectionPreview.fromJson(JSONObject().put("documents", JSONArray())).total)
    }

    @Test fun sizesAndMonthLabels() {
        assertEquals("1.5 GB", nativeSize(1536L * 1024 * 1024, Locale.ROOT))
        assertEquals("20 MB", nativeSize(20L * 1024 * 1024, Locale.ROOT))
        assertEquals("2 KB", nativeSize(2048, Locale.ROOT))
        assertEquals("0 KB", nativeSize(0, Locale.ROOT))
        assertEquals("Mar", nativeMonthLabel("2026-03", Locale.ENGLISH))
        assertEquals("garbage", nativeMonthLabel("garbage", Locale.ENGLISH))
    }
}

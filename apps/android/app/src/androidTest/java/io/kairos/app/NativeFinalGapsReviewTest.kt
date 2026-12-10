package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CancellationException

/** Fixes from the independent review of the final Android gaps (2026-12-10). */
@RunWith(AndroidJUnit4::class)
class NativeFinalGapsReviewTest {
    // Obviously fake identifiers.
    private val doc1 = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    private val doc2 = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
    private val doc3 = "cccccccc-cccc-4ccc-8ccc-cccccccccccc"

    private fun copy(id: String, access: String = "owner") = JSONObject().put("id", id).put("title", "Example bill")
        .put("status", "ready").put("access", access).put("duplicate_of", JSONObject().put("title", "Original"))

    private fun page(cursor: String, vararg documents: JSONObject) =
        JSONObject().put("documents", JSONArray(documents.toList())).put("next_cursor", cursor)

    // ---- Resolve all exact copies ----

    @Test fun resolveAllReadsEveryPageThenTrashesOwnCopies() {
        val sent = mutableListOf<Pair<String, String>>()
        val count = nativeResolveAllCopies({ path, method, body ->
            sent += method to path
            when {
                method == "POST" -> {
                    assertEquals(JSONArray(listOf(doc1, doc3)).toString(), body!!.getJSONArray("document_ids").toString())
                    JSONObject()
                }
                path.contains("cursor=") -> page("", copy(doc3), copy(doc1))
                else -> page("next", copy(doc1), copy(doc2, access = "edit"))
            }
        }) { true }
        assertEquals(2, count)
        assertEquals(listOf("GET" to nativeExceptionsPath(""), "GET" to nativeExceptionsPath("next"),
            "POST" to "/api/documents/bulk-trash"), sent)
    }

    @Test fun resolveAllSendsNothingMoreOnceTheAccountChanged() {
        val sent = mutableListOf<String>()
        var checks = 0
        assertThrows(CancellationException::class.java) {
            // Still here for the first page only: the trash request is never sent.
            nativeResolveAllCopies({ path, method, _ -> sent += "$method $path"; page("", copy(doc1)) }) { checks++ == 0 }
        }
        assertEquals(listOf("GET ${nativeExceptionsPath("")}"), sent)
        assertThrows(CancellationException::class.java) {
            nativeResolveAllCopies({ _, _, _ -> error("must not be sent") }) { false }
        }
    }

    @Test fun resolveAllRequestsAreRefusedForAnotherAccount() {
        val api = NativeApi(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            api.clearSession()
            api.setOrigin("https://native-a.example")
            api.setToken("rip_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
            val identity = api.accountIdentity()
            api.setToken("rip_bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
            // Bound to the first token: the request is refused before anything goes to the server.
            assertThrows(NativeAccountChangedException::class.java) {
                api.forAccount(identity) { nativeResolveAllCopies(api::request) { true } }
            }
        } finally {
            api.clearSession()
            api.setOrigin("")
            api.close()
        }
    }

    // ---- Save location ----

    @Test fun pickedSaveLocationIsUsedOnlyForTheSameAccount() {
        assertEquals(NativeSaveOutcome.SAVE, nativeSaveOutcome(true, true, true, "id-a", "id-a"))
        assertEquals(NativeSaveOutcome.CANCELLED, nativeSaveOutcome(false, false, true, "id-a", "id-a"))
        assertEquals(NativeSaveOutcome.CANCELLED, nativeSaveOutcome(true, false, true, "id-a", "id-a"))
        assertEquals(NativeSaveOutcome.CANCELLED, nativeSaveOutcome(false, true, false, "", ""))
        // Refused: the empty file the picker created is removed.
        assertEquals(NativeSaveOutcome.REFUSED, nativeSaveOutcome(true, true, true, "id-a", "id-b"))
        assertEquals(NativeSaveOutcome.REFUSED, nativeSaveOutcome(true, true, true, "", ""))
        assertEquals(NativeSaveOutcome.REFUSED, nativeSaveOutcome(true, true, false, "id-a", "id-a"))
    }

    // ---- Stale private downloads ----

    @Test fun staleDownloadsAreSweptExceptTheRestoredOne() {
        val cache = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "sweep-test").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val stale = File.createTempFile("native-download-", ".tmp", cache).apply { setLastModified(now - 120_000) }
        val restored = File.createTempFile("native-download-", ".tmp", cache).apply { setLastModified(now - 120_000) }
        val fresh = File.createTempFile("native-download-", ".tmp", cache)
        val other = File.createTempFile("other-", ".tmp", cache).apply { setLastModified(now - 120_000) }
        val nested = File(cache, "sub").apply { mkdirs() }
        val deeper = File.createTempFile("native-download-", ".tmp", nested).apply { setLastModified(now - 120_000) }
        try {
            assertEquals(1, nativeSweepStaleDownloads(cache, restored, 60_000L, now))
            assertFalse(stale.exists())
            assertTrue(restored.exists())
            assertTrue(fresh.exists())   // may still be written
            assertTrue(other.exists())
            assertTrue(deeper.exists())
            assertEquals(2, nativeSweepStaleDownloads(cache, null, 0L, now + 1_000))
            assertFalse(restored.exists())
            assertFalse(fresh.exists())
            assertEquals(0, nativeSweepStaleDownloads(File(cache, "missing"), null, 0L))
        } finally {
            listOf(stale, restored, fresh, other, deeper, nested, cache).forEach { it.delete() }
        }
    }
}

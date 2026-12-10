package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeDocumentPagesTest {
    private val doc = "11111111-1111-1111-1111-111111111111"
    private val other = "22222222-2222-2222-2222-222222222222"

    private fun document(id: String, title: String = "Doc", access: String = "owner") =
        NativeDocument(id, title, "ready", "", "", access, "1", "none", "", "", false)

    // ---- ASN ----

    @Test fun asnCheckMirrorsServer() {
        assertEquals(NativeAsnCheck(true, null), nativeAsnCheck("  "))
        assertEquals(NativeAsnCheck(true, 42L), nativeAsnCheck(" 42 "))
        assertEquals(NativeAsnCheck(true, 999_999_999L), nativeAsnCheck("999999999"))
        assertFalse(nativeAsnCheck("0").valid)
        assertFalse(nativeAsnCheck("1234567890").valid)
        assertFalse(nativeAsnCheck("12a").valid)
        assertFalse(nativeAsnCheck("-5").valid)
    }

    @Test fun asnIsParsedAndPatchedOnlyForTheOwner() {
        val json = JSONObject().put("id", doc).put("title", "T").put("access", "owner").put("edit_version", "v1")
            .put("asn", 17).put("is_split_source", true).put("version_number", 3)
        val parsed = NativeDocument.fromJson(json)
        assertEquals(17L, parsed.asn)
        assertTrue(parsed.isSplitSource)
        assertEquals(3, parsed.versionNumber)
        assertNull(NativeDocument.fromJson(json.put("asn", JSONObject.NULL)).asn)

        val owner = document(doc).copy(asn = 17)
        fun draft(asn: String?) = NativeDocumentDraft("Doc", "", "none", "", "", asn = asn)
        assertFalse(owner.patch(draft("17")).has("asn"))
        assertEquals(18L, owner.patch(draft("18")).getLong("asn"))
        assertTrue(owner.patch(draft("")).isNull("asn"))
        assertFalse(owner.patch(draft(null)).has("asn"))
        assertTrue(runCatching { owner.patch(draft("0")) }.isFailure)
        assertFalse(document(doc, access = "edit").patch(draft("5")).has("asn"))
    }

    // ---- Versions ----

    @Test fun parsesVersions() {
        val versions = NativeVersions.fromJson(JSONObject()
            .put("current", JSONObject().put("number", 3).put("note", "Edited pages: rotated 1 page").put("original_name", "scan.pdf")
                .put("size", 2_500_000).put("created_at", "2026-12-09T10:00:00+00:00"))
            .put("versions", JSONArray()
                .put(JSONObject().put("id", "v2").put("number", 2).put("note", "Uploaded new version").put("original_name", "scan.pdf")
                    .put("size", 900).put("created_at", "2026-12-08T10:00:00+00:00"))
                .put(JSONObject().put("id", "").put("number", 1))
                .put(JSONObject().put("id", "v0").put("number", 0))))
        assertEquals(3, versions.current!!.number)
        assertEquals("", versions.current!!.id)
        assertEquals(listOf("v2"), versions.older.map { it.id })
        assertNull(NativeVersions.fromJson(JSONObject()).current)
    }

    @Test fun sizesAndNamesMatchThePwa() {
        assertEquals("2.4 MB", nativeFileSize(2_500_000))
        assertEquals("1 KB", nativeFileSize(100))
        assertEquals("98 KB", nativeFileSize(100_000))
        assertEquals("1024 KB", nativeFileSize(1024 * 1024))
        val version = NativeVersion("v2", 2, "", "My \"scan\"/a.pdf", 1, "")
        assertEquals("v2-My _scan_a.pdf", nativeVersionFileName(version))
        assertEquals("v1-document", nativeVersionFileName(version.copy(number = 1, originalName = "")))
        assertEquals("/api/documents/$doc/versions/v2/download", nativeVersionDownloadPath(doc, "v2"))
        assertEquals("a_b_c", nativeMultipartName("a\r\nb\"c"))
    }

    @Test fun expectedVersionAndSummaries() {
        assertEquals(4, nativeExpectedVersionBody(4).getInt("version_number"))
        assertEquals(0, nativeExpectedVersionBody(null).length())
        assertEquals(0, nativeExpectedVersionBody(0).length())
        val summary = NativeVersionSummary.fromJson(JSONObject().put("id", doc).put("title", "T").put("revoked_shares", 2))
        assertEquals(2, summary.revokedShares)
        val created = NativeVersionSummary.list(JSONObject().put("documents", JSONArray()
            .put(JSONObject().put("id", doc).put("title", "T (1/2)")).put(JSONObject().put("id", other).put("title", "T (2/2)"))
            .put(JSONObject().put("title", "no id"))))
        assertEquals(listOf("T (1/2)", "T (2/2)"), created.map { it.title })
        assertTrue(NATIVE_VERSION_TYPES.contains("application/pdf"))
    }

    // ---- Pages ----

    @Test fun parsesPageInfo() {
        val info = NativePageInfo.fromJson(JSONObject().put("count", 4).put("source", "searchable").put("signed", true).put("version_number", 2))
        assertEquals(NativePageInfo(4, "searchable", true, 2), info)
        assertEquals(0, NativePageInfo.fromJson(JSONObject().put("count", -1)).count)
        assertEquals("/api/documents/$doc/pages/3.png?v=2", nativePagePreviewPath(doc, 2, 2))
    }

    @Test fun rotateMoveAndChange() {
        val pages = nativeInitialPages(3)
        assertFalse(nativePagesChanged(pages))
        assertEquals(90, nativeRotatePage(pages[0], true).rotation)
        assertEquals(270, nativeRotatePage(pages[0], false).rotation)
        assertEquals(0, nativeRotatePage(NativePageItem(0, 270), true).rotation)
        val moved = nativeMovePage(pages, 0, 1)
        assertEquals(listOf(1, 0, 2), moved.map { it.index })
        assertTrue(nativePagesChanged(moved))
        assertSame(pages, nativeMovePage(pages, 0, -1))
        assertSame(pages, nativeMovePage(pages, 2, 1))
        assertTrue(nativePagesChanged(pages.mapIndexed { i, p -> if (i == 1) p.copy(removed = true) else p }))
    }

    @Test fun editBodyKeepsOrderRotationsAndConsent() {
        val pages = listOf(NativePageItem(2, 90), NativePageItem(0), NativePageItem(1, 180, removed = true))
        val body = nativeEditPagesBody(pages, true, 5)!!
        assertEquals(JSONArray(listOf(2, 0)).toString(), body.getJSONArray("order").toString())
        assertEquals(90, body.getJSONObject("rotate").getInt("2"))
        assertFalse(body.getJSONObject("rotate").has("1"))
        assertTrue(body.getBoolean("accept_signature_loss"))
        assertEquals(5, body.getInt("version_number"))
        assertNull(nativeEditPagesBody(nativeInitialPages(3), false, 5))
        assertNull(nativeEditPagesBody(nativeInitialPages(2).map { it.copy(removed = true) }, false, 5))
    }

    @Test fun splitGroupsFollowTheArrangedPages() {
        val pages = listOf(NativePageItem(0), NativePageItem(1, removed = true), NativePageItem(2), NativePageItem(3, 90))
        assertEquals(listOf(listOf(0, 2, 3)), nativeSplitGroups(pages, emptySet()))
        assertEquals(listOf(listOf(0), listOf(2, 3)), nativeSplitGroups(pages, setOf(0)))
        // A split after a removed page does not create an empty group.
        assertEquals(listOf(listOf(0), listOf(2), listOf(3)), nativeSplitGroups(pages, setOf(0, 1, 2)))
        assertNull(nativeSplitBody(pages, emptySet()))
        val body = nativeSplitBody(pages, setOf(2))!!
        assertEquals("[[0,2],[3]]", body.getJSONArray("groups").toString())
        assertEquals(90, body.getJSONObject("rotate").getInt("3"))
    }

    // ---- Related documents ----

    @Test fun relatedDocumentsParseAndCandidates() {
        val links = NativeRelated.list(JSONObject().put("links", JSONArray()
            .put(JSONObject().put("id", other).put("title", "Receipt").put("created_at", "2026-12-09T10:00:00+00:00"))
            .put(JSONObject().put("id", "").put("title", "broken"))))
        assertEquals(listOf("Receipt"), links.map { it.title })
        val third = "33333333-3333-3333-3333-333333333333"
        val results = listOf(document(doc), document(other), document(third, "Contract")) +
            (4..20).map { document("00000000-0000-0000-0000-%012d".format(it)) }
        val candidates = nativeLinkCandidates(results, doc, links)
        assertEquals(third, candidates.first().id)
        assertEquals(10, candidates.size)
        assertTrue(candidates.none { it.id == doc || it.id == other })
    }

    @Test fun linkBodiesRefuseSelfAndBadIds() {
        assertEquals(other, nativeLinkBody(doc, other)!!.getString("document_id"))
        assertNull(nativeLinkBody(doc, doc))
        assertNull(nativeLinkBody(doc, doc.uppercase()))
        assertNull(nativeLinkBody(doc, "../x"))
        assertEquals("/api/documents/$doc/links/$other", nativeLinksPath(doc, other))
    }
}

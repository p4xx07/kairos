package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativePaperTest {
    private val home = NativeLocation("home", listOf("Home"), "Home", "L-HOME0001", "")
    private val shelf = NativeLocation("shelf", listOf("Home", "Shelf"), "Shelf", "L-SHELF001", "home")
    private val box = NativeLocation("box", listOf("Home", "Shelf", "Box"), "Box", "L-BOX00001", "shelf")
    private val office = NativeLocation("office", listOf("office"), "office", "L-OFFICE01", "")
    private val all = listOf(box, office, shelf, home)

    private fun copy(id: String = "c1", code: String = "MED-00001", prefix: String = "MED", location: String = "box",
                     missing: String = "", reserved: String = "") =
        NativePaperCopy(id, code, prefix, "Medical", location, listOf("Home", "Shelf", "Box"), missing, reserved, "d1")

    // ---- Locations ----

    @Test fun parsesLocationsWithCodesAndParents() {
        val locations = NativeLocation.list(JSONObject().put("locations", JSONArray()
            .put(JSONObject().put("id", "b").put("name", "Box").put("sticker_code", "L-ABCD2345").put("parent_id", "a")
                .put("path", JSONArray().put("Home").put("Box")).put("description", ""))
            .put(JSONObject().put("id", "a").put("name", "Home").put("sticker_code", "L-WXYZ6789").put("parent_id", JSONObject.NULL)
                .put("path", JSONArray().put("Home")))
            .put(JSONObject().put("id", "").put("name", "Broken"))))
        assertEquals(listOf("a", "b"), locations.map { it.id })
        assertEquals("", locations[0].parentId)
        assertEquals("a", locations[1].parentId)
        assertEquals("L-ABCD2345", locations[1].stickerCode)
        assertEquals(1, locations[1].depth)
        assertEquals("Home / Box", locations[1].label)
    }

    @Test fun ordersLocationsAsATree() {
        val tree = nativeLocationTree(all + NativeLocation("home2", listOf("Home Office"), "Home Office", "", ""))
        assertEquals(listOf("home", "shelf", "box", "home2", "office"), tree.map { it.id })
    }

    @Test fun findsABranchAndItsMoveTargets() {
        assertEquals(setOf("shelf", "box"), nativeLocationBranch(all, "shelf"))
        assertEquals(listOf("home", "office"), nativeLocationMoveTargets(all, "shelf").map { it.id })
        // A looping parent chain stops.
        val loop = listOf(NativeLocation("x", listOf("X"), "X", "", "y"), NativeLocation("y", listOf("Y"), "Y", "", "x"))
        assertEquals(setOf("x", "y"), nativeLocationBranch(loop, "x"))
        assertTrue(nativeLocationHasChildren(all, "home"))
        assertFalse(nativeLocationHasChildren(all, "box"))
    }

    @Test fun buildsNewLocationRequests() {
        val plain = nativeNewLocationRequest("  Drawer ", "shelf", all)
        assertEquals("Drawer", plain.body!!.getString("name"))
        assertEquals("shelf", plain.body!!.getString("parent_id"))
        val top = nativeNewLocationRequest("Garage", "", all)
        assertTrue(top.body!!.isNull("parent_id"))
        val path = nativeNewLocationRequest("Attic / Top / Box 3", "", all)
        assertEquals("Attic / Top / Box 3", path.body!!.getString("path"))
        assertFalse(path.body!!.has("name"))
        assertEquals(NativePaperProblem.DUPLICATE, nativeNewLocationRequest("shelf", "home", all).problem)
        assertEquals(NativePaperProblem.NAME, nativeNewLocationRequest("   ", "", all).problem)
        assertEquals(NativePaperProblem.NAME, nativeNewLocationRequest("x".repeat(101), "", all).problem)
        assertEquals(NativePaperProblem.PATH, nativeNewLocationRequest("A // B", "", all).problem)
        assertEquals(NativePaperProblem.PATH, nativeNewLocationRequest((1..13).joinToString("/") { "L$it" }, "", all).problem)
        assertEquals(NativePaperProblem.PARENT, nativeNewLocationRequest("Drawer", "gone", all).problem)
    }

    @Test fun buildsLocationPatchesWithOnlyWhatChanged() {
        assertEquals(NativePaperProblem.UNCHANGED, nativeLocationPatchRequest(box, " Box ", "shelf", all).problem)
        val renamed = nativeLocationPatchRequest(box, "Blue box", "shelf", all).body!!
        assertEquals("Blue box", renamed.getString("name"))
        assertFalse(renamed.has("parent_id"))
        val moved = nativeLocationPatchRequest(box, "Box", "office", all).body!!
        assertEquals("office", moved.getString("parent_id"))
        assertFalse(moved.has("name"))
        val toTop = nativeLocationPatchRequest(box, "Box", "", all).body!!
        assertTrue(toTop.isNull("parent_id"))
        assertEquals(NativePaperProblem.PARENT, nativeLocationPatchRequest(shelf, "Shelf", "box", all).problem)
        assertEquals(NativePaperProblem.PARENT, nativeLocationPatchRequest(shelf, "Shelf", "shelf", all).problem)
        assertEquals(NativePaperProblem.DUPLICATE, nativeLocationPatchRequest(box, "OFFICE", "", all).problem)
        assertEquals(NativePaperProblem.NAME, nativeLocationPatchRequest(box, "A/B", "shelf", all).problem)
        assertEquals("/api/locations/box", nativeLocationPath("box"))
    }

    // ---- Categories ----

    @Test fun validatesNewPaperCategories() {
        val categories = listOf(NativePaperCategory("c1", "MED", "Medical"))
        val ok = nativeNewCategoryRequest("EDU", " Education ", categories).body!!
        assertEquals("EDU", ok.getString("prefix"))
        assertEquals("Education", ok.getString("name"))
        assertEquals(NativePaperProblem.PREFIX, nativeNewCategoryRequest("ED", "Education", categories).problem)
        assertEquals(NativePaperProblem.PREFIX, nativeNewCategoryRequest("EDUCAT", "Education", categories).problem)
        assertEquals(NativePaperProblem.PREFIX, nativeNewCategoryRequest("edu", "Education", categories).problem)
        assertEquals(NativePaperProblem.PREFIX, nativeNewCategoryRequest("ASN", "Archive", categories).problem)
        assertEquals(NativePaperProblem.PREFIX, nativeNewCategoryRequest("TAG", "Tags", categories).problem)
        assertEquals(NativePaperProblem.PREFIX_TAKEN, nativeNewCategoryRequest("MED", "Health", categories).problem)
        assertEquals(NativePaperProblem.CATEGORY_NAME, nativeNewCategoryRequest("EDU", " ", categories).problem)
        assertEquals("EDUC", nativeCategoryPrefixInput("ed-u c"))
        assertEquals("ABCDE", nativeCategoryPrefixInput("abcdefg"))
    }

    @Test fun renamesACategoryWithoutTouchingItsPrefix() {
        val category = NativePaperCategory("c1", "MED", "Medical")
        val body = nativeCategoryRenameRequest(category, " Health ").body!!
        assertEquals("Health", body.getString("name"))
        assertFalse(body.has("prefix"))
        assertEquals(NativePaperProblem.UNCHANGED, nativeCategoryRenameRequest(category, "Medical").problem)
        assertEquals(NativePaperProblem.CATEGORY_NAME, nativeCategoryRenameRequest(category, "").problem)
        assertEquals("/api/paper-categories/c1", nativeCategoryPath("c1"))
    }

    // ---- Copy actions ----

    @Test fun buildsMoveRequests() {
        val toOffice = nativeMoveCopyRequest(copy(), "office", "").body!!
        assertEquals("office", toOffice.getString("location_id"))
        assertTrue(nativeMoveCopyRequest(copy(), "", "").body!!.isNull("location_id"))
        val typed = nativeMoveCopyRequest(copy(), "office", " Cellar / Crate ").body!!
        assertEquals("Cellar / Crate", typed.getString("location_path"))
        assertFalse(typed.has("location_id"))
        assertEquals(NativePaperProblem.UNCHANGED, nativeMoveCopyRequest(copy(), "box", "").problem)
        assertEquals(NativePaperProblem.PATH, nativeMoveCopyRequest(copy(), "", "/").problem)
        assertEquals(NativePaperProblem.MISSING, nativeMoveCopyRequest(copy(missing = "2026-12-01T10:00:00+00:00"), "office", "").problem)
        assertEquals(NativePaperProblem.RESERVED, nativeMoveCopyRequest(copy(reserved = "2026-12-01T10:00:00+00:00"), "office", "").problem)
        assertEquals("/api/copies/c1", nativeCopyPath("c1"))
    }

    @Test fun buildsReplaceAndReserveBodies() {
        assertEquals("FIN", nativeReplaceLabelBody("FIN").getString("category_prefix"))
        assertEquals("VAR", nativeReplaceLabelBody("").getString("category_prefix"))
        val reserve = nativeReserveCodeBody("MED")
        assertEquals("MED", reserve.getString("category_prefix"))
        assertTrue(reserve.getBoolean("reserve_only"))
        assertTrue(reserve.isNull("location_id"))
        assertFalse(reserve.has("location_path"))
    }

    @Test fun parsesMovementHistory() {
        val moves = NativeCopyMovement.list(JSONObject().put("movements", JSONArray()
            .put(JSONObject().put("kind", "move").put("from", JSONArray().put("Home")).put("to", JSONArray().put("Home").put("Box"))
                .put("note", "").put("at", "2026-12-09T10:15:00+01:00").put("by", "owner"))
            .put(JSONObject().put("kind", "created").put("from", JSONArray()).put("to", JSONArray()).put("note", "Sticker created")
                .put("at", "2026-12-01T09:00:00+01:00").put("by", "owner"))))
        assertEquals(2, moves.size)
        assertEquals(listOf("Home", "Box"), moves[0].to)
        assertEquals(listOf("Home"), moves[0].from)
        assertEquals("owner", moves[0].by)
        assertEquals(emptyList<String>(), moves[1].to)
        assertEquals("Sticker created", moves[1].note)
        assertEquals(emptyList<NativeCopyMovement>(), NativeCopyMovement.list(JSONObject()))
    }

    private fun copyJson(id: String, code: String, prefix: String, missing: Boolean = false, reserved: Boolean = false) = JSONObject()
        .put("id", id).put("document_id", "d1").put("sticker_code", code).put("category_prefix", prefix).put("category_name", "Medical")
        .put("location_id", "box").put("location_path", JSONArray().put("Home").put("Box"))
        .put("missing_at", if (missing) "2026-12-01T10:00:00+00:00" else JSONObject.NULL)
        .put("reserved_at", if (reserved) "2026-12-01T10:00:00+00:00" else JSONObject.NULL)

    @Test fun parsesLocationContentsAndAddsPages() {
        val first = NativeLocationContents.fromJson(JSONObject()
            .put("location", JSONObject().put("id", "box").put("name", "Box").put("sticker_code", "L-BOX00001")
                .put("parent_id", "shelf").put("path", JSONArray().put("Home").put("Box")))
            .put("copies", JSONArray().put(JSONObject().put("copy", copyJson("c1", "MED-00001", "MED"))
                .put("document", JSONObject().put("id", "d1").put("title", "Blood test"))))
            .put("next_cursor", "MED-00001")
            .put("missing_copies", JSONArray().put(JSONObject().put("copy", copyJson("c2", "FIN-00002", "FIN", missing = true))
                .put("document", JSONObject().put("id", "d2").put("title", "Tax return"))))
            .put("missing_next_cursor", JSONObject.NULL).put("total", 51).put("missing_count", 1))
        assertEquals("Box", first.location!!.name)
        assertEquals("Blood test", first.present.single().title)
        assertEquals("MED-00001", first.nextCursor)
        assertEquals("", first.missingNextCursor)
        assertEquals(51, first.total)
        assertTrue(first.missing.single().copy.missing)
        val second = NativeLocationContents.fromJson(JSONObject()
            .put("copies", JSONArray().put(JSONObject().put("copy", copyJson("c3", "MED-00003", "MED"))
                .put("document", JSONObject().put("id", "d3").put("title", "X-ray"))))
            .put("next_cursor", JSONObject.NULL))
        val merged = first.plus(second, missingPage = false)
        assertEquals(listOf("c1", "c3"), merged.present.map { it.copy.id })
        assertEquals("", merged.nextCursor)
        assertEquals(1, merged.missing.size)
    }

    @Test fun buildsLocationContentsPaths() {
        assertEquals("/api/locations/lookup/L-BOX00001", nativeLocationContentsPath("L-BOX00001"))
        assertEquals("/api/locations/lookup/L-BOX00001?cursor=MED-00042", nativeLocationContentsPath("L-BOX00001", "MED-00042"))
        assertEquals("/api/locations/lookup/L-BOX00001?missing_cursor=R-ABCD2345",
            nativeLocationContentsPath("L-BOX00001", "R-ABCD2345", missing = true))
        val refused = runCatching { nativeLocationContentsPath("L-BOX00001", "MED-1&x=y") }
        assertTrue(refused.isFailure)
    }

    @Test fun buildsArchivePaths() {
        assertEquals("/api/documents?view=documents&copy_status=paper", nativePaperArchivePath(NativePaperFilter()))
        assertEquals("/api/documents?view=documents&copy_status=missing&q=sticker%3AMED-&cursor=abc%3D",
            nativePaperArchivePath(NativePaperFilter(category = "MED", missingOnly = true), "abc="))
        assertTrue(runCatching { nativePaperArchivePath(NativePaperFilter(category = "med&x")) }.isFailure)
    }

    @Test fun listsArchiveCopiesThatPassTheFilter() {
        val json = JSONObject().put("documents", JSONArray()
            .put(JSONObject().put("id", "d1").put("title", "Blood test").put("physical_copies", JSONArray()
                .put(copyJson("c1", "MED-00001", "MED"))
                .put(copyJson("c2", "FIN-00002", "FIN", missing = true))
                .put(copyJson("c3", "MED-00003", "MED", reserved = true))))
            .put(JSONObject().put("id", "d2").put("title", "Lease")))
            .put("next_cursor", "next-page")
        val all = NativePaperPage.fromJson(json, NativePaperFilter())
        assertEquals(listOf("c1", "c2"), all.entries.map { it.copy.id })
        assertEquals("Blood test", all.entries[0].title)
        assertEquals("d1", all.entries[0].documentId)
        assertEquals("next-page", all.nextCursor)
        assertEquals(listOf("c1"), NativePaperPage.fromJson(json, NativePaperFilter(category = "MED")).entries.map { it.copy.id })
        assertEquals(listOf("c2"), NativePaperPage.fromJson(json, NativePaperFilter(missingOnly = true)).entries.map { it.copy.id })
        assertEquals("", NativePaperPage.fromJson(JSONObject(), NativePaperFilter()).nextCursor)
    }

    // ---- Labels ----

    @Test fun buildsLabelAddresses() {
        assertEquals("https://paper.example.test/?sticker=MED-00042",
            nativeLabelAddress("https://paper.example.test/", "MED-00042", location = false))
        assertEquals("https://paper.example.test/?location=L-ABCD2345",
            nativeLabelAddress("https://paper.example.test", "L-ABCD2345", location = true))
        assertEquals("MED-00042", nativeLabelAddress("", "MED-00042", location = false))
        assertEquals("MED-00042", nativeLabelAddress("https://" + "a".repeat(250) + ".test", "MED-00042", location = false))
    }

    @Test fun shortensLabelPathsLikeTheServer() {
        assertEquals("", nativeLabelPath(emptyList()))
        assertEquals("Home / Shelf / Box", nativeLabelPath(listOf("Home", "Shelf", "Box")))
        val long = listOf("A very long building name here", "Second floor storage room", "Shelf", "Box 7")
        assertEquals("… / Second floor storage room / Shelf / Box 7", nativeLabelPath(long))
        assertEquals("…" + "x".repeat(59), nativeLabelPath(listOf("x".repeat(80))))
    }

    @Test fun fitsTheCodeFontLikeTheServer() {
        assertEquals(12.0, nativeCodeFontPt("MED-00042"), 0.0)
        assertEquals(9.9, nativeCodeFontPt("EVTWW-1234567"), 0.0)
        assertEquals(9.8, nativeCodeFontPt("MED-0000042000"), 0.0)
        assertEquals(9.5, nativeCodeFontPt("L-WWWWWWWW"), 0.0)
    }

    @Test fun drawsALabelBitmapAndPdf() {
        val label = NativeLabel("MED-00042", "Blood test", "ripiano · Medical", emptyList(),
            "https://paper.example.test/?sticker=MED-00042")
        val bitmap = nativeLabelBitmap(label)
        assertEquals(827, bitmap.width)
        assertEquals(472, bitmap.height)
        assertEquals(Tone.labelPaper, bitmap.getPixel(bitmap.width - 2, bitmap.height - 2))
        // The QR's top-left finder module is dark ink.
        val modules = NativeQrEncoder.encode(label.address)!!.size + 4
        val module = 3f / 25.4f * 300f + (30f / 25.4f * 300f) / modules * 2.5f
        assertEquals(Tone.labelInk, bitmap.getPixel(module.toInt(), module.toInt()))
        bitmap.recycle()
        val pdf = java.io.ByteArrayOutputStream()
        nativeWriteLabelPdf(label, NativeLabelSize.A4, pdf)
        assertTrue(String(pdf.toByteArray().copyOfRange(0, 5), Charsets.US_ASCII).startsWith("%PDF-"))
        assertEquals("ripiano-label-med-00042", label.fileName)
    }
}

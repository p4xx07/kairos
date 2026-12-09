package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class NativeDocumentExtrasTest {
    private val doc = "11111111-1111-1111-1111-111111111111"
    private val fieldId = "22222222-2222-2222-2222-222222222222"

    // ---- Custom fields ----

    @Test fun parsesCustomFieldsWithTypedValues() {
        val fields = NativeCustomField.list(JSONObject().put("fields", JSONArray()
            .put(JSONObject().put("id", fieldId).put("name", "Policy").put("kind", "text").put("value", "AB-1"))
            .put(JSONObject().put("id", "f2").put("name", "Paid").put("kind", "boolean").put("value", false))
            .put(JSONObject().put("id", "f3").put("name", "Amount").put("kind", "number").put("value", JSONObject.NULL))
            .put(JSONObject().put("id", "f4").put("name", "Rating").put("kind", "stars").put("value", "5"))
            .put(JSONObject().put("id", "").put("name", "Broken").put("kind", "text"))))
        assertEquals(4, fields.size)
        assertEquals("AB-1", fields[0].value)
        assertEquals("false", fields[1].value)
        assertNull(fields[2].value)
        assertFalse(fields[3].supported)
        assertTrue(NativeCustomField.list(JSONObject()).isEmpty())
    }

    @Test fun textValidationMatchesServer() {
        assertEquals("Hello", nativeCheckCustomField("text", "  Hello ").value)
        assertEquals(NativeFieldProblem.EMPTY, nativeCheckCustomField("text", "   ").problem)
        assertEquals(NativeFieldProblem.TEXT_LENGTH, nativeCheckCustomField("text", "x".repeat(501)).problem)
        assertNull(nativeCheckCustomField("text", "x".repeat(500)).problem)
    }

    @Test fun numberValidationMatchesServer() {
        assertEquals("12.50", nativeCheckCustomField("number", "12.50").value)
        assertEquals("12.5", nativeCheckCustomField("number", "12,5").value)
        assertEquals("-3", nativeCheckCustomField("number", " -3 ").value)
        assertEquals("1e3", nativeCheckCustomField("number", "1e3").value)
        assertEquals(NativeFieldProblem.NUMBER, nativeCheckCustomField("number", "twelve").problem)
        assertEquals(NativeFieldProblem.NUMBER, nativeCheckCustomField("number", "NaN").problem)
        assertEquals(NativeFieldProblem.NUMBER, nativeCheckCustomField("number", "1,000.5").problem)
        assertNull(nativeCheckCustomField("number", "123456789012345678").problem)
        assertEquals(NativeFieldProblem.NUMBER_RANGE, nativeCheckCustomField("number", "1234567890123456789").problem)
        assertNull(nativeCheckCustomField("number", "0.123456").problem)
        assertNull(nativeCheckCustomField("number", "0.1234560000").problem)
        assertEquals(NativeFieldProblem.NUMBER_RANGE, nativeCheckCustomField("number", "0.1234567").problem)
        assertNull(nativeCheckCustomField("number", "0").problem)
    }

    @Test fun dateAndBooleanValidation() {
        assertEquals("2026-02-28", nativeCheckCustomField("date", "2026-02-28").value)
        assertEquals(NativeFieldProblem.DATE, nativeCheckCustomField("date", "2026-02-30").problem)
        assertEquals(NativeFieldProblem.DATE, nativeCheckCustomField("date", "28/02/2026").problem)
        assertEquals(NativeFieldProblem.DATE, nativeCheckCustomField("date", "2026-2-28").problem)
        assertEquals(true, nativeCheckCustomField("boolean", "true").value)
        assertEquals(false, nativeCheckCustomField("boolean", "false").value)
        assertEquals(NativeFieldProblem.BOOLEAN, nativeCheckCustomField("boolean", "maybe").problem)
        assertEquals(NativeFieldProblem.UNSUPPORTED, nativeCheckCustomField("stars", "5").problem)
    }

    @Test fun customFieldRequestBodies() {
        assertEquals("/api/documents/$doc/custom-fields/$fieldId", nativeCustomFieldPath(doc, fieldId))
        val bool = nativeCustomFieldBody(nativeCheckCustomField("boolean", "true"))
        assertEquals(true, bool.get("value"))
        val text = nativeCustomFieldBody(nativeCheckCustomField("text", " Note "))
        assertEquals("Note", text.get("value"))
        val cleared = nativeCustomFieldBody(null)
        assertTrue(cleared.has("value") && cleared.isNull("value"))
        assertEquals("""{"name":"Policy","kind":"date"}""", nativeNewFieldBody("  Policy ", "date").toString())
        assertNull(nativeNewFieldBody(" ", "text"))
        assertNull(nativeNewFieldBody("x".repeat(101), "text"))
        assertNull(nativeNewFieldBody("Policy", "stars"))
    }

    // ---- Notes ----

    @Test fun noteDeletionFollowsServerRules() {
        assertTrue(nativeCanDeleteNote("owner", "anna", "paolo", usingToken = false))
        assertTrue(nativeCanDeleteNote("owner", "anna", "token-abc", usingToken = true))
        assertTrue(nativeCanDeleteNote("edit", "paolo", "paolo", usingToken = false))
        assertFalse(nativeCanDeleteNote("edit", "anna", "paolo", usingToken = false))
        assertFalse(nativeCanDeleteNote("edit", "paolo", "paolo", usingToken = true))
        assertFalse(nativeCanDeleteNote("view", "paolo", "paolo", usingToken = false))
        assertFalse(nativeCanDeleteNote("edit", "", "", usingToken = false))
    }

    // ---- History ----

    @Test fun parsesHistoryEventsAndChanges() {
        val page = NativeHistoryPage.fromJson(JSONObject().put("next_offset", 50).put("events", JSONArray()
            .put(JSONObject().put("id", "e1").put("created_at", "2026-12-01T10:20:30+00:00").put("action", "updated")
                .put("actor", JSONObject().put("kind", "user").put("name", "").put("user", "anna"))
                .put("changes", JSONArray()
                    .put(JSONObject().put("field", "title").put("from", "Old").put("to", "New"))
                    .put(JSONObject().put("field", "tags").put("from", JSONArray().put("Home")).put("to", JSONArray().put("Home").put("Tax")))
                    .put(JSONObject().put("field", "custom_field").put("name", "Policy").put("from", JSONObject.NULL).put("to", "A1"))
                    .put(JSONObject().put("field", "document_date").put("from", "").put("to", "2026-01-02"))))
            .put(JSONObject().put("id", "e2").put("action", "created").put("actor", JSONObject().put("kind", "agent").put("name", "Claude")))
            .put(JSONObject().put("action", "created"))))
        assertEquals(50, page.nextOffset)
        assertEquals(2, page.events.size)
        val first = page.events[0]
        assertEquals("anna", first.actorUser)
        assertEquals(listOf("Old"), first.changes[0].from)
        assertFalse(first.changes[0].list)
        assertTrue(first.changes[1].list)
        assertEquals("Policy", first.changes[2].name)
        assertNull(first.changes[2].from)
        assertNull(first.changes[3].from)
        assertEquals("agent", page.events[1].actorKind)
        assertTrue(page.events[1].changes.isEmpty())
        assertNull(NativeHistoryPage.fromJson(JSONObject().put("events", JSONArray()).put("next_offset", JSONObject.NULL)).nextOffset)
    }

    @Test fun tagChangesReadAsAddedAndRemoved() {
        assertEquals("+Tax, −Car", nativeTagChange(listOf("Home", "Car"), listOf("Home", "Tax")))
        assertEquals("+Home", nativeTagChange(null, listOf("Home")))
        assertEquals("−Home", nativeTagChange(listOf("Home"), null))
        assertEquals("", nativeTagChange(listOf("A"), listOf("A")))
    }

    // ---- Paper copies ----

    private val categories = listOf(
        NativePaperCategory("c1", "MED", "Health"), NativePaperCategory("c2", "FIN", "Finances and taxes"),
        NativePaperCategory("c3", "HOM", "House"), NativePaperCategory("c4", "VAR", "Other"))

    private fun copy(prefix: String = "MED", reserved: String = "", missing: String = "") =
        NativePaperCopy("p1", "$prefix-00001", prefix, "", "", emptyList(), missing, reserved)

    @Test fun parsesCopiesCategoriesAndLocations() {
        val copies = NativePaperCopy.list(JSONObject().put("copies", JSONArray()
            .put(JSONObject().put("id", "p1").put("sticker_code", "MED-00001").put("category_prefix", "MED")
                .put("category_name", "Health").put("location_id", "l1").put("location_path", JSONArray().put("Home").put("Shelf"))
                .put("missing_at", JSONObject.NULL).put("reserved_at", JSONObject.NULL))
            .put(JSONObject().put("id", "p2").put("sticker_code", "VAR-00002").put("location_id", JSONObject.NULL)
                .put("location_path", JSONArray()).put("missing_at", "2026-12-01T00:00:00Z").put("reserved_at", JSONObject.NULL))
            .put(JSONObject().put("id", "p3").put("sticker_code", "")))
        )
        assertEquals(2, copies.size)
        assertEquals(listOf("Home", "Shelf"), copies[0].locationPath)
        assertFalse(copies[0].missing)
        assertTrue(copies[1].missing)
        assertEquals("", copies[1].locationId)
        val parsedCategories = NativePaperCategory.list(JSONObject().put("categories", JSONArray()
            .put(JSONObject().put("id", "c1").put("prefix", "MED").put("name", "Health"))
            .put(JSONObject().put("id", "c2").put("prefix", "").put("name", "Broken"))))
        assertEquals(listOf("MED"), parsedCategories.map { it.prefix })
        val locations = NativeLocation.list(JSONObject().put("locations", JSONArray()
            .put(JSONObject().put("id", "l2").put("path", JSONArray().put("Office").put("Drawer")))
            .put(JSONObject().put("id", "l1").put("path", JSONArray().put("home").put("Shelf")))))
        assertEquals(listOf("home / Shelf", "Office / Drawer"), locations.map { it.label })
    }

    @Test fun paperSuggestionFollowsTagsLikeTheWebApp() {
        val health = NativeFilingItem("t1", "Salute")
        val bills = NativeFilingItem("t2", "Bollette", parentId = "t3")
        val house = NativeFilingItem("t3", "Casa")
        val tax = NativeFilingItem("t4", "Finances and taxes")
        val available = listOf(health, bills, house, tax)
        assertEquals(NativePaperSuggestion("MED", "Salute"),
            nativePaperSuggestion(listOf(health), emptyList(), categories, available))
        // A child tag inherits its parent's topic.
        assertEquals(NativePaperSuggestion("HOM", "Casa"),
            nativePaperSuggestion(listOf(NativeFilingItem("t2", "Bollette")), emptyList(), categories, available))
        // Category names match too, without accents or case.
        assertEquals("FIN", nativePaperSuggestion(listOf(tax), emptyList(), categories, available).prefix)
        assertEquals("MED", nativePaperSuggestion(listOf(NativeFilingItem("x", "MÉDICO")), emptyList(), categories, emptyList()).prefix)
        assertEquals(NativePaperSuggestion("VAR", ambiguous = true),
            nativePaperSuggestion(listOf(health, house), emptyList(), categories, available))
        assertEquals(NativePaperSuggestion("VAR"), nativePaperSuggestion(emptyList(), emptyList(), categories, available))
        // An existing copy keeps its topic.
        assertEquals(NativePaperSuggestion("FIN"), nativePaperSuggestion(listOf(health), listOf(copy("FIN")), categories, available))
        // An alias whose category does not exist is ignored.
        assertEquals(NativePaperSuggestion("VAR"),
            nativePaperSuggestion(listOf(NativeFilingItem("x", "car")), emptyList(), categories, emptyList()))
    }

    @Test fun locationPathRulesMatchServer() {
        assertTrue(nativeLocationPathValid("Home / Shelf / Box"))
        assertTrue(nativeLocationPathValid("/Home/"))
        assertFalse(nativeLocationPathValid(""))
        assertFalse(nativeLocationPathValid("Home // Box"))
        assertFalse(nativeLocationPathValid((1..13).joinToString("/") { "L$it" }))
        assertTrue(nativeLocationPathValid((1..12).joinToString("/") { "L$it" }))
        assertFalse(nativeLocationPathValid("x".repeat(101)))
        assertFalse(nativeLocationPathValid("a/".repeat(601)))
    }

    @Test fun keepCopyAndStatusBodies() {
        val chosen = nativeKeepCopyBody("MED", "l1", "")!!
        assertEquals("MED", chosen.getString("category_prefix"))
        assertEquals("l1", chosen.getString("location_id"))
        assertFalse(chosen.has("location_path"))
        assertFalse(chosen.getBoolean("reserve_only"))
        val typed = nativeKeepCopyBody("FIN", "l1", " Home / Box ")!!
        assertTrue(typed.isNull("location_id"))
        assertEquals("Home / Box", typed.getString("location_path"))
        val none = nativeKeepCopyBody("", "", "")!!
        assertEquals("VAR", none.getString("category_prefix"))
        assertTrue(none.has("location_id") && none.isNull("location_id"))
        assertNull(nativeKeepCopyBody("MED", "", "Home//Box"))
        assertEquals("""{"missing":true}""", nativeCopyStatusBody(true).toString())
        assertEquals("""{"missing":false}""", nativeCopyStatusBody(false).toString())
    }

    @Test fun requestErrorsAreClear() {
        val token = NativeApiException("API tokens cannot manage sign-in, security, agent access, or public links", 403)
        assertEquals(token.message, nativeRequestError(token, "Failed", "Not allowed"))
        assertEquals("Not allowed", nativeRequestError(NativeApiException("", 403), "Failed", "Not allowed"))
        assertEquals("Use YYYY-MM-DD", nativeRequestError(NativeApiException("Use YYYY-MM-DD", 400), "Failed", "Not allowed"))
        assertEquals("Failed", nativeRequestError(NativeApiException("", 500), "Failed", "Not allowed"))
        assertEquals("Failed", nativeRequestError(IOException("socket"), "Failed", "Not allowed"))
    }
}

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

@RunWith(AndroidJUnit4::class)
class NativeFilingTest {
    private val home = NativeTag("a", "Home", "#5d8b66")
    private val bills = NativeTag("b", "Bills", "#3f7cac", parentId = "a")
    private val water = NativeTag("c", "Water", parentId = "b")
    private val health = NativeTag("d", "health")
    private val tags = listOf(water, health, bills, home)

    @Test fun parsesTagsAndDropsBrokenRows() {
        val json = JSONObject().put("tags", JSONArray()
            .put(JSONObject().put("id", "a").put("name", "Home").put("color", "#123abc").put("parent_id", JSONObject.NULL)
                .put("description", "House").put("barcode_value", "HOME"))
            .put(JSONObject().put("id", "b").put("name", "Bills").put("color", "red").put("parent_id", "a"))
            .put(JSONObject().put("id", "").put("name", "Nameless")))
        val parsed = NativeTag.list(json)
        assertEquals(listOf("a", "b"), parsed.map { it.id })
        assertEquals("", parsed[0].parentId)
        assertEquals("#123abc", parsed[0].color)
        assertEquals("HOME", parsed[0].barcodeValue)
        assertEquals(NATIVE_TAG_DEFAULT_COLOR, parsed[1].color)
        assertEquals("a", parsed[1].parentId)
    }

    @Test fun buildsTreeInParentOrderWithDepthAndPath() {
        val rows = nativeTagTree(tags)
        assertEquals(listOf("health", "Home", "Bills", "Water"), rows.map { it.tag.name })
        assertEquals(listOf(0, 0, 1, 2), rows.map { it.depth })
        assertEquals("Home › Bills › Water", rows.last().path)
    }

    @Test fun treeKeepsOrphansAndLoopsVisible() {
        val orphan = NativeTag("x", "Orphan", parentId = "missing")
        val loopA = NativeTag("l1", "Loop A", parentId = "l2")
        val loopB = NativeTag("l2", "Loop B", parentId = "l1")
        val self = NativeTag("s", "Self", parentId = "s")
        val rows = nativeTagTree(listOf(orphan, loopA, loopB, self))
        assertEquals(4, rows.size)
        assertEquals(setOf("x", "l1", "l2", "s"), rows.map { it.tag.id }.toSet())
        assertEquals(0, rows.first { it.tag.id == "x" }.depth)
        assertEquals(0, rows.first { it.tag.id == "s" }.depth)
    }

    @Test fun moveTargetsExcludeTheTagsOwnBranch() {
        assertEquals(setOf("a", "b", "c"), nativeTagBranch(tags, "a"))
        assertEquals(listOf("d"), nativeTagMoveTargets(tags, "a").map { it.tag.id })
        assertEquals(listOf("d", "a"), nativeTagMoveTargets(tags, "b").map { it.tag.id })
        assertEquals(listOf("d", "a", "b"), nativeTagMoveTargets(tags, "c").map { it.tag.id })
    }

    @Test fun newTagRequestMatchesThePwaPayload() {
        val simple = nativeNewTagRequest("  Insurance ", "a", "#7a5ea8", tags)
        assertNull(simple.problem)
        assertEquals("Insurance", simple.body!!.getString("name"))
        assertFalse(simple.body!!.has("path"))
        assertEquals("a", simple.body!!.getString("parent_id"))
        assertEquals("#7a5ea8", simple.body!!.getString("color"))

        val top = nativeNewTagRequest("Car", "", NATIVE_TAG_DEFAULT_COLOR, tags).body!!
        assertTrue(top.isNull("parent_id"))

        val path = nativeNewTagRequest(" Home / Utilities / Gas ", "", NATIVE_TAG_DEFAULT_COLOR, tags).body!!
        assertEquals("Home/Utilities/Gas", path.getString("path"))
        assertFalse(path.has("name"))
    }

    @Test fun newTagRequestRejectsWhatTheServerRefuses() {
        assertEquals(NativeFilingProblem.NAME, nativeNewTagRequest("   ", "", NATIVE_TAG_DEFAULT_COLOR, tags).problem)
        assertEquals(NativeFilingProblem.NAME, nativeNewTagRequest("x".repeat(101), "", NATIVE_TAG_DEFAULT_COLOR, tags).problem)
        assertEquals(NativeFilingProblem.DUPLICATE, nativeNewTagRequest("HEALTH", "", NATIVE_TAG_DEFAULT_COLOR, tags).problem)
        assertEquals(NativeFilingProblem.DUPLICATE, nativeNewTagRequest("Car / bills", "", NATIVE_TAG_DEFAULT_COLOR, tags).problem)
        assertEquals(NativeFilingProblem.PATH, nativeNewTagRequest("Home // Gas", "", NATIVE_TAG_DEFAULT_COLOR, tags).problem)
        assertEquals(NativeFilingProblem.PATH,
            nativeNewTagRequest((1..13).joinToString("/") { "t$it" }, "", NATIVE_TAG_DEFAULT_COLOR, tags).problem)
        assertEquals(NativeFilingProblem.COLOR, nativeNewTagRequest("Car", "", "green", tags).problem)
        assertEquals(NativeFilingProblem.PARENT, nativeNewTagRequest("Car", "zzz", NATIVE_TAG_DEFAULT_COLOR, tags).problem)
    }

    @Test fun tagPatchSendsOnlyChanges() {
        val rename = nativeTagPatchRequest(bills, " Utility bills ", bills.color, "a", tags).body!!
        assertEquals(listOf("name"), rename.keys().asSequence().toList())
        assertEquals("Utility bills", rename.getString("name"))

        val recolour = nativeTagPatchRequest(bills, "Bills", "#A34F44", "a", tags).body!!
        assertEquals(listOf("color"), recolour.keys().asSequence().toList())
        assertEquals("#a34f44", recolour.getString("color"))

        val toTop = nativeTagPatchRequest(bills, "Bills", bills.color, "", tags).body!!
        assertTrue(toTop.isNull("parent_id"))
        val moved = nativeTagPatchRequest(water, "Water", water.color, "d", tags).body!!
        assertEquals("d", moved.getString("parent_id"))

        assertEquals(NativeFilingProblem.UNCHANGED, nativeTagPatchRequest(bills, "Bills", "#3F7CAC", "a", tags).problem)
    }

    @Test fun tagPatchRejectsLoopsDuplicatesAndBadNames() {
        assertEquals(NativeFilingProblem.PARENT, nativeTagPatchRequest(home, "Home", home.color, "c", tags).problem)
        assertEquals(NativeFilingProblem.PARENT, nativeTagPatchRequest(home, "Home", home.color, "a", tags).problem)
        assertEquals(NativeFilingProblem.PARENT, nativeTagPatchRequest(home, "Home", home.color, "gone", tags).problem)
        assertEquals(NativeFilingProblem.DUPLICATE, nativeTagPatchRequest(home, "Health", home.color, "", tags).problem)
        assertEquals(NativeFilingProblem.NAME, nativeTagPatchRequest(home, " ", home.color, "", tags).problem)
        assertEquals(NativeFilingProblem.COLOR, nativeTagPatchRequest(home, "Home", "#12", "", tags).problem)
        // Changing only the case of its own name is allowed.
        assertEquals("HOME", nativeTagPatchRequest(home, "HOME", home.color, "", tags).body!!.getString("name"))
    }

    @Test fun paletteColoursAreValidAndDistinct() {
        assertTrue(NATIVE_TAG_PALETTE.all(::nativeTagColorValid))
        assertEquals(NATIVE_TAG_PALETTE.size, NATIVE_TAG_PALETTE.map { it.lowercase() }.toSet().size)
        assertEquals(NATIVE_TAG_DEFAULT_COLOR, NATIVE_TAG_PALETTE.first())
        assertEquals(0xFF5D8B66, nativeTagArgb("#5d8b66"))
        assertNull(nativeTagArgb("5d8b66"))
        assertEquals("/api/tags/a", nativeTagPath("a"))
    }

    @Test fun vocabularyRequestsAndPaths() {
        val senders = listOf(NativeFilingItem("1", "City office"), NativeFilingItem("2", "Bank"))
        assertEquals("Utility", nativeVocabularyRequest(" Utility ", senders).body!!.getString("name"))
        assertEquals(NativeFilingProblem.DUPLICATE, nativeVocabularyRequest("bank", senders).problem)
        assertEquals(NativeFilingProblem.NAME, nativeVocabularyRequest("", senders).problem)
        assertEquals(NativeFilingProblem.NAME, nativeVocabularyRequest("x".repeat(101), senders).problem)
        assertEquals("BANK", nativeVocabularyRequest("BANK", senders, exceptId = "2").body!!.getString("name"))
        assertEquals(NativeFilingProblem.UNCHANGED, nativeVocabularyRequest(" Bank ", senders, exceptId = "2").problem)
        assertEquals(NativeFilingProblem.DUPLICATE, nativeVocabularyRequest("City office", senders, exceptId = "2").problem)
        assertEquals("/api/correspondents/1", NativeVocabulary.CORRESPONDENTS.itemPath("1"))
        assertEquals("/api/document-types/9", NativeVocabulary.DOCUMENT_TYPES.itemPath("9"))
        assertEquals("document_types", NativeVocabulary.DOCUMENT_TYPES.key)
    }

    @Test fun customFieldDefinitionRequests() {
        val fields = listOf(NativeCustomField("f1", "Policy number", "text", null), NativeCustomField("f2", "Amount", "number", null))
        val created = nativeNewFieldRequest(" Due ", "date", fields).body!!
        assertEquals("Due", created.getString("name"))
        assertEquals("date", created.getString("kind"))
        assertEquals(NativeFilingProblem.DUPLICATE, nativeNewFieldRequest("amount", "number", fields).problem)
        assertEquals(NativeFilingProblem.NAME, nativeNewFieldRequest("Colour", "select", fields).problem)
        assertEquals(NativeFilingProblem.NAME, nativeNewFieldRequest(" ", "text", fields).problem)

        val renamed = nativeRenameFieldRequest("Policy no.", fields[0], fields).body!!
        assertEquals(listOf("name"), renamed.keys().asSequence().toList())
        assertEquals(NativeFilingProblem.UNCHANGED, nativeRenameFieldRequest(" Policy number ", fields[0], fields).problem)
        assertEquals(NativeFilingProblem.DUPLICATE, nativeRenameFieldRequest("AMOUNT", fields[0], fields).problem)
        assertEquals("/api/custom-fields/f1", nativeFieldDefinitionPath("f1"))
    }

    @Test fun parsesStoragePaths() {
        val json = JSONObject()
            .put("storage_paths", JSONArray()
                .put(JSONObject().put("id", "p2").put("name", "Taxes").put("template", "{year}").put("documents", 3))
                .put(JSONObject().put("id", "p1").put("name", "bills").put("template", "{correspondent}/{year}").put("documents", JSONObject.NULL))
                .put(JSONObject().put("id", "").put("name", "broken")))
            .put("placeholders", JSONArray().put("correspondent").put("year"))
        val parsed = NativeStoragePaths.fromJson(json)
        assertEquals(listOf("p1", "p2"), parsed.paths.map { it.id })
        assertEquals(0, parsed.paths[0].documents)
        assertEquals(3, parsed.paths[1].documents)
        assertEquals(listOf("correspondent", "year"), parsed.placeholders)
    }

    @Test fun storagePathRequestMirrorsTemplateValidation() {
        val known = listOf("correspondent", "year", "month")
        val existing = listOf(NativeStoragePath("p1", "Bills", "{year}", 0))
        val ok = nativeStoragePathRequest(" By sender ", " {correspondent}/{year} ", known, existing).body!!
        assertEquals("By sender", ok.getString("name"))
        assertEquals("{correspondent}/{year}", ok.getString("template"))
        assertEquals(NativeFilingProblem.NAME, nativeStoragePathRequest(" ", "{year}", known, existing).problem)
        assertEquals(NativeFilingProblem.DUPLICATE, nativeStoragePathRequest("bills", "{year}", known, existing).problem)
        assertEquals(NativeFilingProblem.TEMPLATE, nativeStoragePathRequest("A", "/{year}", known, existing).problem)
        assertEquals(NativeFilingProblem.TEMPLATE, nativeStoragePathRequest("A", "{year}//x", known, existing).problem)
        assertEquals(NativeFilingProblem.TEMPLATE, nativeStoragePathRequest("A", "a/../b", known, existing).problem)
        assertEquals(NativeFilingProblem.TEMPLATE, nativeStoragePathRequest("A", "a\\b", known, existing).problem)
        assertEquals(NativeFilingProblem.TEMPLATE, nativeStoragePathRequest("A", "", known, existing).problem)
        assertEquals(NativeFilingProblem.PLACEHOLDER, nativeStoragePathRequest("A", "{colour}", known, existing).problem)
        assertEquals(NativeFilingProblem.DEPTH, nativeStoragePathRequest("A", "a/b/c/d/e/f/g", known, existing).problem)
        // Without the server's placeholder list the server decides.
        assertNull(nativeStoragePathRequest("A", "{colour}", emptyList(), existing).problem)
        assertEquals("/api/storage-paths/p1", nativeStoragePathPath("p1"))
    }
}

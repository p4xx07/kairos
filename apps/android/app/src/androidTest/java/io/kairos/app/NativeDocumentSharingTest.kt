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
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class NativeDocumentSharingTest {
    private val doc = "11111111-1111-1111-1111-111111111111"
    private val other = "22222222-2222-2222-2222-222222222222"
    // Obviously fake public-link token: 43 URL-safe characters, as the server's token_urlsafe(32) produces.
    private val fakeToken = "A".repeat(43)

    @Test fun parsesGrantsAndSkipsMalformedOnes() {
        val grants = NativeAccessGrant.list(JSONObject().put("grants", JSONArray()
            .put(JSONObject().put("id", "g1").put("level", "edit")
                .put("target", JSONObject().put("kind", "person").put("id", 4).put("name", "anna").put("active", false)))
            .put(JSONObject().put("id", "g2").put("level", "view")
                .put("target", JSONObject().put("kind", "group").put("id", 2).put("name", "Family").put("active", true)))
            .put(JSONObject().put("id", "g3").put("level", "owner").put("target", JSONObject().put("kind", "person").put("id", 5)))
            .put(JSONObject().put("id", "g4").put("level", "view"))))
        assertEquals(2, grants.size)
        assertEquals(NativeAccessGrant("g1", "edit", "person", 4, "anna", false), grants[0])
        assertEquals("group", grants[1].kind)
        assertTrue(NativeAccessGrant.list(JSONObject()).isEmpty())
    }

    @Test fun shareTargetsLeaveOutOwnerAndTurnedOffPeople() {
        val json = JSONObject()
            .put("people", JSONArray()
                .put(JSONObject().put("id", 1).put("username", "owner").put("name", ""))
                .put(JSONObject().put("id", 2).put("username", "anna").put("name", "Anna Rossi"))
                .put(JSONObject().put("id", 3).put("username", "bruno").put("name", "").put("is_active", false))
                .put(JSONObject().put("id", 4).put("username", "carla").put("name", "").put("is_active", true)))
            .put("groups", JSONArray().put(JSONObject().put("id", 7).put("name", "Family")).put(JSONObject().put("id", 0).put("name", "Bad")))
        val targets = nativeShareTargets(json, "owner")
        assertEquals(listOf("person:2", "person:4", "group:7"), targets.map { it.key })
        assertEquals("Anna Rossi (anna)", targets[0].label)
        assertEquals("carla", targets[1].label)
    }

    @Test fun grantBodiesMatchTheServerContract() {
        val person = nativeGrantBody(NativeShareTarget("person", 2, "anna"), "edit")!!
        assertEquals(2, person.getInt("user_id"))
        assertEquals("edit", person.getString("level"))
        assertFalse(person.has("group_id"))
        val group = nativeGrantBody(NativeShareTarget("group", 7, "Family"), "view")!!
        assertEquals(7, group.getInt("group_id"))
        assertFalse(group.has("user_id"))
        assertNull(nativeGrantBody(null, "view"))
        assertNull(nativeGrantBody(NativeShareTarget("person", 2, "anna"), "owner"))
        assertNull(nativeGrantBody(NativeShareTarget("robot", 2, "x"), "view"))
        assertNull(nativeGrantBody(NativeShareTarget("person", 0, "x"), "view"))
        assertEquals("view", nativeGrantLevelBody("view")!!.getString("level"))
        assertNull(nativeGrantLevelBody("admin"))
        assertEquals("/api/documents/$doc/access", nativeAccessPath(doc))
        assertEquals("/api/documents/$doc/access/g1", nativeAccessPath(doc, "g1"))
    }

    @Test fun parsesShareLinksAndBuildsExpiry() {
        val links = NativeShareLink.list(JSONObject().put("shares", JSONArray()
            .put(JSONObject().put("id", "s1").put("created_at", "2026-12-01T10:00:00+00:00").put("expires_at", "2026-12-08T10:00:00+00:00")
                .put("revoked_at", JSONObject.NULL).put("revoked_reason", JSONObject.NULL).put("active", true))
            .put(JSONObject().put("id", "s2").put("expires_at", "2026-12-08T10:00:00+00:00").put("revoked_at", "2026-12-02T10:00:00+00:00")
                .put("revoked_reason", "password_changed").put("active", false))
            .put(JSONObject().put("id", ""))))
        assertEquals(2, links.size)
        assertTrue(links[0].active)
        assertEquals("", links[0].revokedAt)
        assertEquals("password_changed", links[1].revokedReason)
        assertEquals(7, nativeShareLinkBody(7)!!.getInt("expires_in_days"))
        assertNull(nativeShareLinkBody(0))
        assertNull(nativeShareLinkBody(31))
        assertEquals(listOf(1, 7, 30), NATIVE_LINK_DAYS)
        assertEquals("/api/documents/$doc/shares/s1", nativeSharesPath(doc, "s1"))
    }

    @Test fun onlyRipianoPublicLinksAreOffered() {
        fun url(value: String) = JSONObject().put("url", value)
        assertEquals("https://files.example.test/api/share-links/$fakeToken",
            nativeCreatedLinkUrl(url("https://files.example.test/api/share-links/$fakeToken"), "link"))
        assertEquals("https://example.test/ripiano/api/share-bundles/$fakeToken",
            nativeCreatedLinkUrl(url("https://example.test/ripiano/api/share-bundles/$fakeToken"), "bundle"))
        assertNull(nativeCreatedLinkUrl(url("https://example.test/api/share-bundles/$fakeToken"), "link"))
        assertNull(nativeCreatedLinkUrl(url("javascript:alert(1)"), "link"))
        assertNull(nativeCreatedLinkUrl(url("https://example.test/api/share-links/short"), "link"))
        assertNull(nativeCreatedLinkUrl(url("https://example.test/api/share-links/$fakeToken?next=x"), "link"))
        assertNull(nativeCreatedLinkUrl(JSONObject(), "link"))
    }

    @Test fun bundleBodiesAreChecked() {
        val body = nativeBundleBody(listOf(doc, other), "  For the accountant ", 14)!!
        assertEquals(2, body.getJSONArray("document_ids").length())
        assertEquals("For the accountant", body.getString("title"))
        assertEquals(14, body.getInt("expires_in_days"))
        assertNull(nativeBundleBody(emptyList(), "", 7))
        assertNull(nativeBundleBody(listOf(doc, doc), "", 7))
        assertNull(nativeBundleBody(listOf("not-a-uuid"), "", 7))
        assertNull(nativeBundleBody(listOf(doc), "x".repeat(201), 7))
        assertNull(nativeBundleBody(listOf(doc), "", 31))
        val fifty = (1..51).map { "00000000-0000-0000-0000-%012d".format(it) }
        assertTrue(nativeBundleBody(fifty.take(50), "", 7) != null)
        assertNull(nativeBundleBody(fifty, "", 7))
    }

    @Test fun parsesBundlesAndFindsSelfRevokedOnes() {
        val bundles = NativeBundle.list(JSONObject().put("bundles", JSONArray()
            .put(JSONObject().put("id", "b1").put("title", "Taxes").put("documents", JSONArray()
                .put(JSONObject().put("id", doc).put("title", "Invoice"))).put("expires_at", "2026-12-20T10:00:00+00:00")
                .put("revoked_at", JSONObject.NULL).put("downloads", 3).put("active", true).put("status", "building"))
            .put(JSONObject().put("id", "b2").put("title", "Old").put("expires_at", "2026-12-20T10:00:00+00:00")
                .put("revoked_at", "2026-12-05T10:00:00+00:00").put("revoked_reason", "account_off").put("active", false))
            .put(JSONObject().put("id", "b3").put("title", "Expired").put("expires_at", "2026-12-01T10:00:00+00:00")
                .put("revoked_at", "2026-11-30T10:00:00+00:00").put("revoked_reason", "password_changed"))
            .put(JSONObject().put("id", "b4").put("title", "By hand").put("expires_at", "2026-12-20T10:00:00+00:00")
                .put("revoked_at", "2026-12-05T10:00:00+00:00").put("revoked_reason", JSONObject.NULL))))
        assertEquals(4, bundles.size)
        assertEquals(listOf("Invoice"), bundles[0].documentTitles)
        assertEquals(3, bundles[0].downloads)
        assertEquals("building", bundles[0].status)
        assertEquals(listOf("b2"), nativeSelfRevokedBundles(bundles, Instant.parse("2026-12-09T10:00:00Z")).map { it.id })
    }

    @Test fun tokenForbiddenAnswerSaysToSignInDirectly() {
        val forbidden = NativeApiException("API tokens cannot manage sign-in, security, agent access, or public links", 403)
        assertEquals("Sign in", nativeAccountError(forbidden, true, "Failed", "Sign in", "Not allowed"))
        assertEquals(forbidden.message, nativeAccountError(forbidden, false, "Failed", "Sign in", "Not allowed"))
        assertEquals("Failed", nativeAccountError(NativeApiException("", 500), true, "Failed", "Sign in", "Not allowed"))
    }

    @Test fun ownerOnlyTabsAreHiddenForShares() {
        assertEquals(NATIVE_MAIN_TABS, nativeDocumentTabs("view"))
        assertEquals(NATIVE_MAIN_TABS, nativeDocumentTabs("edit"))
        val owner = nativeDocumentTabs("owner")
        assertTrue(owner.containsAll(listOf("sharing", "pages", "related", "fields", "paper")))
        assertTrue(NATIVE_MAIN_TABS.size <= 6)
        assertTrue(NATIVE_MAIN_TABS.none { it in NATIVE_OWNER_TABS })
        assertEquals(NATIVE_OWNER_TABS, NATIVE_MORE_TABS.toSet())
    }

    @Test fun mergeIsASelectionOrderedBulkRequest() {
        val request = nativeBulkRequest(NativeBulkAction.Merge, listOf(other, doc))
        assertEquals("/api/documents/merge", request.path)
        assertEquals(other, request.body.getJSONArray("document_ids").getString(0))
        assertEquals(1, request.body.length())
        val one = runCatching { nativeBulkRequest(NativeBulkAction.Merge, listOf(doc)) }
        assertTrue(one.isFailure)
        val many = (1..51).map { "00000000-0000-0000-0000-%012d".format(it) }
        assertTrue(runCatching { nativeBulkRequest(NativeBulkAction.Merge, many) }.isFailure)
        val result = NativeBulkResult.fromJson(NativeBulkAction.Merge, JSONObject().put("id", doc).put("title", "Merged: A + B"))
        assertEquals("Merged: A + B", result.title)
        assertTrue(result.remainingSelection(listOf(doc, other)).isEmpty())
    }
}

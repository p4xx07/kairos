package io.kairos.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeAccountTest {
    private val id1 = "11111111-1111-1111-1111-111111111111"
    private val id2 = "22222222-2222-2222-2222-222222222222"
    private val strong = "a-long-river-stone-7"

    // ---- Role gating ----

    @Test fun tokenSignInCannotManageAnyPrivilegedArea() {
        assertEquals(NativeAccountAccess(security = false, people = false, backups = false), nativeAccountAccess(usingToken = true, owner = true))
        assertEquals(NativeAccountAccess(security = false, people = false, backups = false), nativeAccountAccess(usingToken = true, owner = false))
    }

    @Test fun directSignInManagesSecurityAndAdminsAlsoPeopleAndBackups() {
        assertEquals(NativeAccountAccess(security = true, people = false, backups = false), nativeAccountAccess(usingToken = false, owner = false))
        assertEquals(NativeAccountAccess(security = true, people = true, backups = true), nativeAccountAccess(usingToken = false, owner = true))
    }

    @Test fun sessionOwnerNeedsAuthenticatedAdmin() {
        assertTrue(nativeSessionOwner(JSONObject().put("authenticated", true).put("owner", true)))
        assertFalse(nativeSessionOwner(JSONObject().put("authenticated", true).put("owner", false)))
        assertFalse(nativeSessionOwner(JSONObject().put("authenticated", false).put("owner", true)))
        assertFalse(nativeSessionOwner(JSONObject()))
    }

    @Test fun tokenRefusalBecomesSignInDirectlyMessage() {
        val refused = NativeApiException("API tokens cannot manage sign-in", 403)
        assertEquals("direct", nativeAccountError(refused, true, "fallback", "direct", "forbidden"))
        assertEquals("API tokens cannot manage sign-in", nativeAccountError(refused, false, "fallback", "direct", "forbidden"))
        assertEquals("forbidden", nativeAccountError(NativeApiException("", 403), false, "fallback", "direct", "forbidden"))
        assertEquals("Your password is not correct",
            nativeAccountError(NativeApiException("Your password is not correct", 400), true, "fallback", "direct", "forbidden"))
        assertEquals("fallback", nativeAccountError(IllegalStateException("boom"), false, "fallback", "direct", "forbidden"))
    }

    @Test fun resetAndToggleRulesFollowTheServer() {
        val me = NativePerson(1, "anna", "", true, true, "", emptySet())
        val otherAdmin = NativePerson(2, "bea", "", true, true, "", emptySet())
        val member = NativePerson(3, "carlo", "", true, false, "", emptySet())
        assertFalse(nativeCanResetPassword(me, "anna"))
        assertFalse(nativeCanResetPassword(otherAdmin, "anna"))
        assertTrue(nativeCanResetPassword(member, "anna"))
        assertFalse(nativeCanToggleAccount(me, "ANNA"))
        assertTrue(nativeCanToggleAccount(otherAdmin, "anna"))
    }

    // ---- Password and two-step sign-in ----

    @Test fun passwordChangeChecksLengthAndRepeat() {
        assertEquals(NativeAccountProblem.PASSWORD_MISSING, nativePasswordChangeRequest("", strong, strong).problem)
        assertEquals(NativeAccountProblem.PASSWORD_SHORT, nativePasswordChangeRequest("old", "short-pass", "short-pass").problem)
        assertEquals(NativeAccountProblem.PASSWORD_LONG, nativePasswordChangeRequest("old", "x".repeat(129), "x".repeat(129)).problem)
        assertEquals(NativeAccountProblem.MISMATCH, nativePasswordChangeRequest("old", strong, strong + "!").problem)
        val body = nativePasswordChangeRequest("old secret", strong, strong).body!!
        assertEquals("old secret", body.getString("current_password"))
        assertEquals(strong, body.getString("new_password"))
        assertEquals(2, body.length())
    }

    @Test fun twoFactorRequestsMatchTheServer() {
        assertEquals(NativeAccountProblem.PASSWORD_MISSING, nativeTwoFactorSetupRequest("").problem)
        assertEquals("pw", nativeTwoFactorSetupRequest("pw").body!!.getString("password"))
        assertEquals("123456", nativeTwoFactorEnableRequest(" 123 456 ").body!!.getString("code"))
        assertEquals(NativeAccountProblem.CODE, nativeTwoFactorEnableRequest("12345").problem)
        assertEquals(NativeAccountProblem.CODE, nativeTwoFactorEnableRequest("12345a").problem)
        val confirm = nativeTwoFactorConfirmRequest("pw", " abcde12345-abcde12345 ").body!!
        assertEquals("abcde12345-abcde12345", confirm.getString("code"))
        assertEquals("pw", confirm.getString("password"))
        assertEquals(NativeAccountProblem.CODE, nativeTwoFactorConfirmRequest("pw", "  ").problem)
        assertEquals(NativeAccountProblem.CODE, nativeTwoFactorConfirmRequest("pw", "1".repeat(33)).problem)
        assertEquals(NativeAccountProblem.PASSWORD_MISSING, nativeTwoFactorConfirmRequest("", "123456").problem)
    }

    @Test fun parsesStatusAndRecoveryCodes() {
        val json = JSONObject().put("two_factor", true).put("recovery_remaining", 9)
            .put("recovery_codes", JSONArray().put("aaaaa-bbbbb").put("").put("ccccc-ddddd"))
        assertEquals(NativeSecurityStatus(true, 9), NativeSecurityStatus.fromJson(json))
        assertEquals(listOf("aaaaa-bbbbb", "ccccc-ddddd"), nativeRecoveryCodes(json))
        assertEquals(emptyList<String>(), nativeRecoveryCodes(JSONObject()))
    }

    @Test fun parsesSetupSecretLinkAndQr() {
        val svg = "<svg width=\"100\" height=\"100\" class=\"segno\"><g transform=\"scale(4)\"><path fill=\"#fff\" d=\"M0 0h25v25h-25z\"/>" +
            "<path class=\"qrline\" stroke=\"#1f2a24\" d=\"M4 4.5h7m1 0h2m-10 1h1\"/></g></svg>"
        val setup = NativeTwoFactorSetup.fromJson(JSONObject().put("secret", "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP")  // ggignore: public example TOTP key from authenticator docs, not a credential
            .put("uri", "otpauth://totp/Kairos:anna?secret=JBSWY3DPEHPK3PXP&issuer=Kairos").put("qr_svg", svg))!!  // ggignore: public example TOTP key from authenticator docs, not a credential
        assertEquals("JBSW Y3DP EHPK 3PXP JBSW Y3DP EHPK 3PXP", setup.groupedSecret)
        assertTrue(setup.uri.startsWith("otpauth://totp/"))
        val qr = setup.qr!!
        assertEquals(25, qr.size)
        assertEquals(listOf(NativeQrRun(4, 4, 7), NativeQrRun(12, 4, 2), NativeQrRun(4, 5, 1)), qr.runs)
    }

    @Test fun setupRefusesBadSecretAndOddLinks() {
        assertNull(NativeTwoFactorSetup.fromJson(JSONObject().put("secret", "not base32!")))
        val noLink = NativeTwoFactorSetup.fromJson(JSONObject().put("secret", "JBSWY3DPEHPK3PXP").put("uri", "https://evil.example"))!!  // ggignore: public example TOTP key from authenticator docs, not a credential
        assertEquals("", noLink.uri)
        assertNull(noLink.qr)
        assertFalse(nativeOtpauthUriValid("otpauth://hotp/x"))
        assertFalse(nativeOtpauthUriValid("otpauth://totp/a b"))
        assertTrue(nativeOtpauthUriValid("otpauth://totp/Kairos:anna?secret=ABC"))  // ggignore: public example TOTP key from authenticator docs, not a credential
    }

    @Test fun qrParserRejectsUnknownDrawing() {
        assertNull(nativeQrFromSvg(""))
        assertNull(nativeQrFromSvg("<svg><path stroke=\"#000\" d=\"M0 0 L5 5\"/></svg>"))
        assertNull(nativeQrFromSvg("<svg><path fill=\"#000\" d=\"M0 0h5\"/></svg>"))
        // No declared size: the drawing plus a four-module quiet zone, never smaller than a QR code.
        val runs = (0 until 21).joinToString("") { row -> "M0 $row.5h21" }
        assertEquals(25, nativeQrFromSvg("<svg><path stroke=\"#000\" d=\"$runs\"/></svg>")!!.size)
    }

    // ---- Tokens ----

    @Test fun tokenCreateChecksNameExpiryAndPassword() {
        assertEquals(NativeAccountProblem.TOKEN_NAME, nativeTokenCreateRequest("  ", 90, "pw").problem)
        assertEquals(NativeAccountProblem.TOKEN_NAME, nativeTokenCreateRequest("x".repeat(101), 90, "pw").problem)
        assertEquals(NativeAccountProblem.EXPIRY, nativeTokenCreateRequest("Script", 0, "pw").problem)
        assertEquals(NativeAccountProblem.EXPIRY, nativeTokenCreateRequest("Script", 366, "pw").problem)
        assertEquals(NativeAccountProblem.PASSWORD_MISSING, nativeTokenCreateRequest("Script", 90, "").problem)
        val body = nativeTokenCreateRequest(" Backup script ", 30, "pw").body!!
        assertEquals("Backup script", body.getString("name"))
        assertEquals(30, body.getInt("expires_in_days"))
        assertEquals("pw", body.getString("password"))
        assertTrue(NATIVE_TOKEN_EXPIRY_DAYS.all { it in 1..365 } && NATIVE_TOKEN_DEFAULT_DAYS in NATIVE_TOKEN_EXPIRY_DAYS)
    }

    @Test fun parsesTokensAndCreatedToken() {
        val list = NativeApiTokenInfo.list(JSONObject().put("tokens", JSONArray()
            .put(JSONObject().put("id", id1).put("name", "Script").put("prefix", "kai_abcdef").put("created_at", "2026-12-01T10:00:00+00:00")
                .put("expires_at", "2027-03-01T10:00:00+00:00").put("last_used_at", JSONObject.NULL).put("active", true))
            .put(JSONObject().put("id", "nope").put("name", "Broken"))))
        assertEquals(1, list.size)
        assertEquals("", list[0].lastUsedAt)
        assertTrue(list[0].active)
        val token = "kai_" + "a".repeat(43)
        assertEquals(token, nativeCreatedToken(JSONObject().put("token", token)))
        assertNull(nativeCreatedToken(JSONObject().put("token", "abc")))
        val older = "rip_" + "b".repeat(43)  // legacy name: a token from a server not yet updated to Kairos
        assertEquals(older, nativeCreatedToken(JSONObject().put("token", older)))
        assertNull(nativeCreatedToken(JSONObject()))
        assertEquals("/api/account/tokens/$id1", nativeTokenPath(id1))
        assertThrows { nativeTokenPath("../people") }
    }

    // ---- People and groups ----

    private val peopleJson = JSONObject()
        .put("people", JSONArray()
            .put(JSONObject().put("id", 1).put("username", "anna").put("name", "Anna Rossi").put("is_active", true).put("is_admin", true)
                .put("last_login", "2026-12-08T09:00:00+00:00").put("groups", JSONArray().put(5)))
            .put(JSONObject().put("id", 2).put("username", "bea").put("name", "").put("is_active", false).put("is_admin", false)
                .put("last_login", JSONObject.NULL).put("groups", JSONArray()))
            .put(JSONObject().put("username", "nobody")))
        .put("groups", JSONArray().put(JSONObject().put("id", 5).put("name", "Family").put("member_ids", JSONArray().put(1))))
        .put("admin", true)

    @Test fun parsesPeopleAndGroups() {
        val data = NativePeople.fromJson(peopleJson)
        assertTrue(data.admin)
        assertEquals(listOf("anna", "bea"), data.people.map { it.username })
        assertEquals("Anna Rossi", data.people[0].label)
        assertEquals("bea", data.people[1].label)
        assertFalse(data.people[1].isActive)
        assertEquals(setOf(5), data.people[0].groups)
        assertEquals(NativeGroup(5, "Family", setOf(1)), data.groups.single())
        assertFalse(NativePeople.fromJson(JSONObject().put("people", JSONArray())).admin)
    }

    @Test fun addPersonChecksUsernamePasswordAndAdminPassword() {
        val people = NativePeople.fromJson(peopleJson).people
        assertEquals(NativeAccountProblem.USERNAME, nativeAddPersonRequest(" ", "", strong, emptySet(), "pw", people).problem)
        assertEquals(NativeAccountProblem.USERNAME_CHARS, nativeAddPersonRequest("carlo rossi", "", strong, emptySet(), "pw", people).problem)
        assertEquals(NativeAccountProblem.USERNAME, nativeAddPersonRequest("ANNA", "", strong, emptySet(), "pw", people).problem)
        assertEquals(NativeAccountProblem.PERSON_NAME, nativeAddPersonRequest("carlo", "x".repeat(151), strong, emptySet(), "pw", people).problem)
        assertEquals(NativeAccountProblem.PASSWORD_SHORT, nativeAddPersonRequest("carlo", "", "short", emptySet(), "pw", people).problem)
        assertEquals(NativeAccountProblem.PASSWORD_MISSING, nativeAddPersonRequest("carlo", "", strong, emptySet(), "", people).problem)
        val body = nativeAddPersonRequest(" carlo.b@home ", " Carlo ", strong, setOf(7, 5), "admin pw", people).body!!
        assertEquals("carlo.b@home", body.getString("username"))
        assertEquals("Carlo", body.getString("name"))
        assertEquals(strong, body.getString("password"))
        assertEquals("[5,7]", body.getJSONArray("groups").toString())
        assertEquals("admin pw", body.getString("current_password"))
    }

    @Test fun resetActiveAndMembershipBodies() {
        assertEquals(NativeAccountProblem.PASSWORD_SHORT, nativeResetPasswordRequest("short", "pw").problem)
        assertEquals(NativeAccountProblem.PASSWORD_MISSING, nativeResetPasswordRequest(strong, "").problem)
        val reset = nativeResetPasswordRequest(strong, "pw").body!!
        assertEquals(strong, reset.getString("password"))
        assertEquals("pw", reset.getString("current_password"))
        assertEquals(NativeAccountProblem.PASSWORD_MISSING, nativeSetActiveRequest(false, "").problem)
        val off = nativeSetActiveRequest(false, "pw").body!!
        assertFalse(off.getBoolean("is_active"))
        assertEquals("pw", off.getString("current_password"))
        val person = NativePerson(2, "bea", "", true, false, "", setOf(3))
        assertEquals("[3,5]", nativeMembershipBody(person, 5, true).getJSONArray("groups").toString())
        assertEquals("[]", nativeMembershipBody(person, 3, false).getJSONArray("groups").toString())
        assertEquals(1, nativeMembershipBody(person, 3, false).length())
    }

    @Test fun groupNamesAreCheckedForCreateAndRename() {
        val family = NativeGroup(5, "Family", emptySet())
        val work = NativeGroup(6, "Work", emptySet())
        val groups = listOf(family, work)
        assertEquals(NativeAccountProblem.GROUP_NAME, nativeGroupRequest(" ", groups).problem)
        assertEquals(NativeAccountProblem.GROUP_NAME, nativeGroupRequest("x".repeat(151), groups).problem)
        assertEquals(NativeAccountProblem.GROUP_TAKEN, nativeGroupRequest("family", groups).problem)
        assertEquals("Friends", nativeGroupRequest(" Friends ", groups).body!!.getString("name"))
        assertEquals(NativeAccountProblem.UNCHANGED, nativeGroupRequest("Family", groups, family).problem)
        assertEquals("FAMILY", nativeGroupRequest("FAMILY", groups, family).body!!.getString("name"))
        assertEquals(NativeAccountProblem.GROUP_TAKEN, nativeGroupRequest("work", groups, family).problem)
        assertEquals("/api/groups/5", nativeGroupPath(5))
        assertEquals("/api/people/2", nativePersonPath(2))
    }

    // ---- Backups and jobs ----

    @Test fun parsesBackupsWithLastCompleteAndActiveRun() {
        val backups = NativeBackups.fromJson(JSONObject().put("schedule", "02:30 Europe/Rome").put("runs", JSONArray()
            .put(JSONObject().put("id", id1).put("status", "pending").put("trigger", "manual").put("created_at", "2026-12-09T10:00:00+00:00")
                .put("can_cancel", true).put("can_retry", false).put("retry_of", JSONObject.NULL))
            .put(JSONObject().put("id", id2).put("status", "complete").put("trigger", "schedule").put("snapshot_name", "2026-12-08")
                .put("created_at", "2026-12-08T02:30:00+00:00"))
            .put(JSONObject().put("id", "bad").put("status", "complete"))))
        assertEquals("02:30 Europe/Rome", backups.schedule)
        assertEquals(2, backups.runs.size)
        assertEquals(id2, backups.lastComplete!!.id)
        assertEquals(id1, backups.active!!.id)
        assertTrue(backups.runs[0].canCancel)
        assertEquals("", backups.runs[0].retryOf)
        assertNull(NativeBackups(  "", emptyList()).lastComplete)
        assertEquals("/api/backups/$id1/retry", nativeBackupActionPath(id1, "retry"))
        assertThrows { nativeBackupActionPath(id1, "restore") }
        assertThrows { nativeBackupActionPath("x", "cancel") }
    }

    @Test fun parsesJobs() {
        val jobs = NativeJobs.fromJson(JSONObject()
            .put("processing", JSONObject().put("problem", "worker_not_running"))
            .put("documents_waiting", JSONObject().put("total", 30).put("items", JSONArray()
                .put(JSONObject().put("id", id1).put("title", "Bill").put("status", "processing").put("state", "stalled")
                    .put("since", "2026-12-09T08:00:00+00:00").put("can_cancel", true).put("can_retry", true))))
            .put("documents_failed", JSONObject().put("total", 1).put("items", JSONArray()
                .put(JSONObject().put("id", id2).put("title", "Scan").put("error", "Unreadable").put("at", JSONObject.NULL))))
            .put("purges", JSONArray().put(JSONObject().put("id", id1).put("status", "failed").put("error", "disk").put("can_retry", true)))
            .put("training", JSONObject().put("status", "failed").put("error", "x").put("can_retry", true))
            .put("workflow_failures", JSONArray().put(JSONObject().put("workflow", "Hook").put("document", JSONObject().put("title", "Bill"))
                .put("detail", "timeout"))))
        assertEquals("worker_not_running", jobs.problem)
        assertEquals(30, jobs.waitingTotal)
        assertEquals("stalled", jobs.waiting.single().state)
        assertTrue(jobs.waiting.single().canRetry)
        assertEquals("Unreadable", jobs.failed.single().error)
        assertEquals("", jobs.failed.single().at)
        assertTrue(jobs.purges.single().canRetry)
        assertTrue(jobs.training!!.canRetry)
        assertEquals("Bill", jobs.workflowFailures.single().documentTitle)
        assertFalse(jobs.empty)
        val empty = NativeJobs.fromJson(JSONObject().put("training", JSONObject.NULL))
        assertTrue(empty.empty)
        assertNull(empty.training)
        assertNotNull(empty.waiting)
    }

    @Test fun jobPathsAreChecked() {
        assertEquals("/api/documents/$id1/retry", nativeDocumentJobPath(id1, "retry"))
        assertEquals("/api/documents/$id1/cancel-processing", nativeDocumentJobPath(id1, "cancel-processing"))
        assertEquals("/api/purge-jobs/$id2/retry", nativePurgeRetryPath(id2))
        assertThrows { nativeDocumentJobPath(id1, "trash") }
        assertThrows { nativePurgeRetryPath("1") }
        assertEquals("2026-12-09 10:15", nativeShortTime("2026-12-09T10:15:00+01:00"))
        assertEquals("2026-12-09", nativeShortTime("2026-12-09"))
        assertEquals("", nativeShortTime(""))
    }

    private fun assertThrows(block: () -> Unit) {
        val failed = try { block(); false } catch (_: IllegalArgumentException) { true }
        assertTrue("expected IllegalArgumentException", failed)
    }
}

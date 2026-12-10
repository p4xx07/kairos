package io.kairos.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URI
import java.net.URLDecoder

@RunWith(AndroidJUnit4::class)
class NativeAppAuthTest {
    private val unreserved = Regex("[A-Za-z0-9._~-]+")

    @Test fun verifierIsLongRandomAndUnreserved() {
        val first = nativePkceVerifier()
        val second = nativePkceVerifier()
        assertTrue(first.length in 43..128)
        assertEquals(86, first.length)
        assertTrue(unreserved.matches(first))
        assertNotEquals(first, second)
    }

    @Test fun challengeIsS256FromTheRfcExample() {
        // RFC 7636 appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", nativePkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val challenge = nativePkceChallenge(nativePkceVerifier())
        assertEquals(43, challenge.length)
        assertTrue(Regex("[A-Za-z0-9_-]{43}").matches(challenge))
    }

    @Test fun authorizeUrlCarriesEveryField() {
        val pending = NativePendingAuthorization.start("https://kairos.example", 1_000L)
        assertTrue(pending.state.length >= 16 && unreserved.matches(pending.state))
        val address = nativeAuthorizeUrl(pending, "Google Pixel 9a & co")
        val uri = URI(address)
        assertEquals("https", uri.scheme)
        assertEquals("kairos.example", uri.host)
        assertEquals("/api/app-auth/authorize", uri.path)
        val query = uri.rawQuery.split("&").associate { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to URLDecoder.decode(part.substringAfter('='), "UTF-8")
        }
        assertEquals(mapOf(
            "response_type" to "code", "client_id" to "kairos-android", "redirect_uri" to "io.kairos.app:/auth",
            "code_challenge" to nativePkceChallenge(pending.verifier), "code_challenge_method" to "S256", "state" to pending.state,
            "device_name" to "Google Pixel 9a & co",
        ), query)
        assertFalse(address.contains(pending.verifier)) // the verifier never leaves the phone before the exchange
    }

    @Test fun redirectNeedsTheSameState() {
        val state = "abcdefghijklmnopqrstuvwxyz012345"
        val code = "c0de_-" + "x".repeat(30)
        assertEquals(NativeAppAuthRedirect.Code(code), nativeParseAppAuthRedirect("io.kairos.app:/auth?code=$code&state=$state", state))
        assertEquals(NativeAppAuthRedirect.Code(code), nativeParseAppAuthRedirect("io.kairos.app:/auth?state=$state&code=$code", state))
        assertEquals(NativeAppAuthRedirect.Denied, nativeParseAppAuthRedirect("io.kairos.app:/auth?error=access_denied&state=$state", state))
        // Not a reply to this phone's sign-in.
        for (address in listOf(
            "io.kairos.app:/auth?code=$code&state=other-state-value-0000",
            "io.kairos.app:/auth?code=$code",
            "io.kairos.app:/auth?code=$code&state=$state&state=$state",
            "io.kairos.app:/other?code=$code&state=$state",
            "io.kairos.app://auth?code=$code&state=$state",
            "https://kairos.example/auth?code=$code&state=$state",
            "not a uri at all",
        )) assertEquals(address, NativeAppAuthRedirect.Unexpected, nativeParseAppAuthRedirect(address, state))
        assertEquals(NativeAppAuthRedirect.Unexpected, nativeParseAppAuthRedirect("io.kairos.app:/auth?code=$code&state=", ""))
        // This phone's state, but no usable code.
        for (address in listOf(
            "io.kairos.app:/auth?code=$code&code=$code&state=$state",
            "io.kairos.app:/auth?code=short&state=$state",
            "io.kairos.app:/auth?code=${"bad%20code".repeat(4)}&state=$state",
            "io.kairos.app:/auth?state=$state",
        )) assertEquals(address, NativeAppAuthRedirect.Invalid, nativeParseAppAuthRedirect(address, state))
    }

    @Test fun forgedReplyLeavesTheWaitingSignInAlone() {
        val now = 1_800_000_000_000L
        val pending = NativePendingAuthorization("https://native-test.example", "abcdefghijklmnopqrstuvwxyz012345", "v".repeat(43), now)
        val code = "c0de_-" + "x".repeat(30)
        for (forged in listOf(
            "io.kairos.app:/auth?state=x&code=$code",
            "io.kairos.app:/auth?code=$code",
            "io.kairos.app:/auth?error=access_denied&state=someone-else-0000",
            "io.kairos.app:/elsewhere?state=${pending.state}&code=$code",
        )) {
            val reply = nativeReceiveAppAuthReply(forged, pending, now + 1000)
            assertEquals(forged, NativeAppAuthReply.Ignored, reply)
            assertFalse(forged, reply.removesPending)
        }
        val real = nativeReceiveAppAuthReply("io.kairos.app:/auth?state=${pending.state}&code=$code", pending, now + 2000)
        assertEquals(NativeAppAuthReply.Matched(NativeAppAuthRedirect.Code(code)), real)
        assertTrue(real.removesPending)
        val denied = nativeReceiveAppAuthReply("io.kairos.app:/auth?error=access_denied&state=${pending.state}", pending, now)
        assertEquals(NativeAppAuthReply.Matched(NativeAppAuthRedirect.Denied), denied)
        assertTrue(denied.removesPending)
        val broken = nativeReceiveAppAuthReply("io.kairos.app:/auth?state=${pending.state}", pending, now)
        assertEquals(NativeAppAuthReply.Matched(NativeAppAuthRedirect.Invalid), broken)
        assertTrue(broken.removesPending)
        // Expired: removed whatever the reply says. Nothing waiting: nothing to remove.
        val late = now + NATIVE_APP_AUTH_PENDING_MS + 1
        assertEquals(NativeAppAuthReply.Expired(removesPending = true), nativeReceiveAppAuthReply("io.kairos.app:/auth?state=x&code=$code", pending, late))
        assertEquals(NativeAppAuthReply.Expired(removesPending = false), nativeReceiveAppAuthReply("io.kairos.app:/auth?state=${pending.state}&code=$code", null, now))
    }

    @Test fun peekKeepsTheWaitingSignInUntilItIsUsed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val api = NativeApi(context)
        try {
            val now = System.currentTimeMillis()
            val pending = NativePendingAuthorization.start("https://native-test.example", now)
            api.savePendingAuthorization(pending)
            // A forged reply arrives first: the activity peeks, sees it is not ours, and keeps the sign-in.
            val forged = nativeReceiveAppAuthReply("io.kairos.app:/auth?state=x&code=${"y".repeat(30)}", api.peekPendingAuthorization(), now)
            if (forged.removesPending) api.clearPendingAuthorization()
            assertEquals(pending, api.peekPendingAuthorization())
            assertEquals(pending, NativeApi(context).let { other -> try { other.peekPendingAuthorization() } finally { other.close() } })
            // Then the real reply: matched, removed, and a second delivery finds nothing.
            val real = nativeReceiveAppAuthReply("io.kairos.app:/auth?state=${pending.state}&code=${"z".repeat(30)}", api.peekPendingAuthorization(), now)
            if (real.removesPending) api.clearPendingAuthorization()
            assertEquals(NativeAppAuthReply.Matched(NativeAppAuthRedirect.Code("z".repeat(30))), real)
            assertNull(api.peekPendingAuthorization())
            // Unreadable stored data is dropped instead of waiting forever.
            context.getSharedPreferences("native_session", 0).edit().putString("app_auth_pending", "not encrypted").commit()
            assertNull(api.peekPendingAuthorization())
            assertEquals("", context.getSharedPreferences("native_session", 0).getString("app_auth_pending", "") ?: "")
        } finally {
            api.clearPendingAuthorization()
            api.close()
        }
    }

    @Test fun exchangeBodyAndGrant() {
        val body = nativeAppAuthExchangeBody("the-code-1234567890ab", "v".repeat(86))
        assertEquals("authorization_code", body.getString("grant_type"))
        assertEquals("the-code-1234567890ab", body.getString("code"))
        assertEquals("v".repeat(86), body.getString("code_verifier"))
        assertEquals("kairos-android", body.getString("client_id"))
        assertEquals("io.kairos.app:/auth", body.getString("redirect_uri"))
        val token = "kaid_" + "a".repeat(43)
        assertEquals(NativeAppAuthGrant(token, "owner", true),
            NativeAppAuthGrant.fromJson(JSONObject().put("token", token).put("username", "owner").put("owner", true)))
        assertNull(NativeAppAuthGrant.fromJson(JSONObject().put("token", "kai_" + "a".repeat(43)).put("username", "owner")))
        assertNull(NativeAppAuthGrant.fromJson(JSONObject().put("token", token)))
    }

    @Test fun credentialKinds() {
        assertEquals(NativeCredentialKind.DEVICE, nativeCredentialKind("kaid_" + "a".repeat(43)))
        assertEquals(NativeCredentialKind.TOKEN, nativeCredentialKind("kai_" + "a".repeat(43)))
        assertNull(nativeCredentialKind("kaid_short"))
        assertNull(nativeCredentialKind("kaid_" + "a b".repeat(15)))
        assertNull(nativeCredentialKind("Bearer " + "a".repeat(43)))
        assertNull(nativeCredentialKind(""))
    }

    @Test fun credentialsFromAServerNotYetUpdatedToKairosStillWork() {
        assertEquals(NativeCredentialKind.DEVICE, nativeCredentialKind("ripd_" + "a".repeat(43)))  // legacy name: ripd_
        assertEquals(NativeCredentialKind.TOKEN, nativeCredentialKind("rip_" + "a".repeat(43)))  // legacy name: rip_
        assertNull(nativeCredentialKind("ripx_" + "a".repeat(43)))
        assertTrue(nativeHasPrefix("kaid_abc", NATIVE_DEVICE_PREFIXES))
        assertFalse(nativeHasPrefix("kai_abc", NATIVE_DEVICE_PREFIXES))
    }

    @Test fun pendingAuthorizationExpiresAndRejectsBadJson() {
        val pending = NativePendingAuthorization.start("https://kairos.example", 5_000L)
        assertFalse(pending.expired(5_000L + NATIVE_APP_AUTH_PENDING_MS))
        assertTrue(pending.expired(5_001L + NATIVE_APP_AUTH_PENDING_MS))
        assertTrue(pending.expired(4_999L))
        assertEquals(pending, NativePendingAuthorization.fromJson(pending.toJson()))
        assertNull(NativePendingAuthorization.fromJson(pending.toJson().put("origin", "http://kairos.example")))
        assertNull(NativePendingAuthorization.fromJson(pending.toJson().put("verifier", "short")))
        assertNull(NativePendingAuthorization.fromJson(pending.toJson().put("state", "")))
    }

    @Test fun deviceNames() {
        assertEquals("Google Pixel 9a", nativeDeviceName("Google", "Pixel 9a"))
        assertEquals("Samsung SM-S911B", nativeDeviceName("samsung", "SM-S911B"))
        assertEquals("OnePlus 12", nativeDeviceName("OnePlus", "OnePlus 12"))
        assertEquals("Android", nativeDeviceName("", ""))
        assertEquals("Android", nativeDeviceName(null, null))
        assertEquals(100, nativeDeviceName("Maker", "x".repeat(200)).length)
        assertEquals("Maker Model", nativeDeviceName("Maker", "Model\n"))
    }

    @Test fun signedInDevicesParse() {
        val json = JSONObject("""{"devices": [
            {"id": "11111111-2222-3333-4444-555555555555", "name": "Pixel 9a", "prefix": "kaid_abcde", "created_at": "2026-12-09T10:00:00+00:00",
             "expires_at": "2027-03-09T10:00:00+00:00", "last_used_at": null, "current": true},
            {"id": "not-a-uuid", "name": "Bad"},
            {"id": "11111111-2222-3333-4444-666666666666", "name": "", "prefix": "kaid_fghij", "created_at": "2026-12-01T10:00:00+00:00",
             "expires_at": "2027-03-01T10:00:00+00:00", "last_used_at": "2026-12-08T10:00:00+00:00", "current": false}
        ]}""")
        val devices = NativeDeviceInfo.list(json)
        assertEquals(2, devices.size)
        assertEquals("Pixel 9a", devices[0].name)
        assertTrue(devices[0].current)
        assertEquals("", devices[0].lastUsedAt)
        assertEquals("kaid_fghij", devices[1].name)
        assertEquals("/api/account/devices/11111111-2222-3333-4444-555555555555", nativeDevicePath(devices[0].id))
        assertTrue(NativeDeviceInfo.list(JSONObject()).isEmpty())
    }

    @Test fun deviceCredentialSignInHasFullAccess() {
        // A browser sign-in is not "token mode": security, people (for admins), backups, automation, and sharing open.
        assertEquals(NativeAccountAccess(security = true, people = true, backups = true), nativeAccountAccess(usingToken = false, owner = true))
        assertEquals(NativeAccountAccess(security = true, people = false, backups = false), nativeAccountAccess(usingToken = false, owner = false))
        assertEquals(NativeAccountAccess(security = false, people = false, backups = false), nativeAccountAccess(usingToken = true, owner = true))
        assertTrue(nativeCanDeleteNote("edit", "owner", "owner", usingToken = false))
    }

    @Test fun deviceCredentialIsEncryptedRestoredAndNotTokenMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val credential = "kaid_0123456789abcdefghijklmnopqrstuvwxyzABCDEFG"
        val first = NativeApi(context)
        try {
            first.clearSession()
            first.setOrigin("https://native-test.example")
            first.setToken(credential)
            assertTrue(first.hasDeviceCredential)
            assertFalse(first.hasToken) // full access, not the limited personal-token mode
            val stored = context.getSharedPreferences("native_session", 0).getString("token", "") ?: ""
            assertFalse(stored.contains(credential))
            val second = NativeApi(context)
            try {
                assertTrue(second.hasDeviceCredential)
                second.clearSession()
                assertFalse(second.hasDeviceCredential)
            } finally { second.close() }
        } finally {
            first.clearSession()
            first.setOrigin("")
            first.close()
        }
    }

    @Test fun pendingAuthorizationIsEncryptedAndTakenOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val api = NativeApi(context)
        try {
            val pending = NativePendingAuthorization.start("https://native-test.example", System.currentTimeMillis())
            api.savePendingAuthorization(pending)
            val stored = context.getSharedPreferences("native_session", 0).getString("app_auth_pending", "") ?: ""
            assertFalse(stored.contains(pending.verifier))
            assertFalse(stored.contains(pending.state))
            assertEquals(pending, NativeApi(context).let { other -> try { other.takePendingAuthorization() } finally { other.close() } })
            assertNull(api.takePendingAuthorization())
        } finally {
            api.takePendingAuthorization()
            api.close()
        }
    }
}

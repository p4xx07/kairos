package io.ripiano.app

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
        val pending = NativePendingAuthorization.start("https://ripiano.example", 1_000L)
        assertTrue(pending.state.length >= 16 && unreserved.matches(pending.state))
        val address = nativeAuthorizeUrl(pending, "Google Pixel 9a & co")
        val uri = URI(address)
        assertEquals("https", uri.scheme)
        assertEquals("ripiano.example", uri.host)
        assertEquals("/api/app-auth/authorize", uri.path)
        val query = uri.rawQuery.split("&").associate { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to URLDecoder.decode(part.substringAfter('='), "UTF-8")
        }
        assertEquals(mapOf(
            "response_type" to "code", "client_id" to "ripiano-android", "redirect_uri" to "io.ripiano.app:/auth",
            "code_challenge" to nativePkceChallenge(pending.verifier), "code_challenge_method" to "S256", "state" to pending.state,
            "device_name" to "Google Pixel 9a & co",
        ), query)
        assertFalse(address.contains(pending.verifier)) // the verifier never leaves the phone before the exchange
    }

    @Test fun redirectNeedsTheSameState() {
        val state = "abcdefghijklmnopqrstuvwxyz012345"
        val code = "c0de_-" + "x".repeat(30)
        assertEquals(NativeAppAuthRedirect.Code(code), nativeParseAppAuthRedirect("io.ripiano.app:/auth?code=$code&state=$state", state))
        assertEquals(NativeAppAuthRedirect.Code(code), nativeParseAppAuthRedirect("io.ripiano.app:/auth?state=$state&code=$code", state))
        assertEquals(NativeAppAuthRedirect.Denied, nativeParseAppAuthRedirect("io.ripiano.app:/auth?error=access_denied&state=$state", state))
        for (address in listOf(
            "io.ripiano.app:/auth?code=$code&state=other-state-value-0000",
            "io.ripiano.app:/auth?code=$code",
            "io.ripiano.app:/auth?code=$code&state=$state&state=$state",
            "io.ripiano.app:/auth?code=$code&code=$code&state=$state",
            "io.ripiano.app:/other?code=$code&state=$state",
            "io.ripiano.app://auth?code=$code&state=$state",
            "https://ripiano.example/auth?code=$code&state=$state",
            "io.ripiano.app:/auth?code=short&state=$state",
            "io.ripiano.app:/auth?code=${"bad%20code".repeat(4)}&state=$state",
            "io.ripiano.app:/auth?state=$state",
            "not a uri at all",
        )) assertEquals(address, NativeAppAuthRedirect.Invalid, nativeParseAppAuthRedirect(address, state))
        assertEquals(NativeAppAuthRedirect.Invalid, nativeParseAppAuthRedirect("io.ripiano.app:/auth?code=$code&state=", ""))
    }

    @Test fun exchangeBodyAndGrant() {
        val body = nativeAppAuthExchangeBody("the-code-1234567890ab", "v".repeat(86))
        assertEquals("authorization_code", body.getString("grant_type"))
        assertEquals("the-code-1234567890ab", body.getString("code"))
        assertEquals("v".repeat(86), body.getString("code_verifier"))
        assertEquals("ripiano-android", body.getString("client_id"))
        assertEquals("io.ripiano.app:/auth", body.getString("redirect_uri"))
        val token = "ripd_" + "a".repeat(43)
        assertEquals(NativeAppAuthGrant(token, "owner", true),
            NativeAppAuthGrant.fromJson(JSONObject().put("token", token).put("username", "owner").put("owner", true)))
        assertNull(NativeAppAuthGrant.fromJson(JSONObject().put("token", "rip_" + "a".repeat(43)).put("username", "owner")))
        assertNull(NativeAppAuthGrant.fromJson(JSONObject().put("token", token)))
    }

    @Test fun credentialKinds() {
        assertEquals(NativeCredentialKind.DEVICE, nativeCredentialKind("ripd_" + "a".repeat(43)))
        assertEquals(NativeCredentialKind.TOKEN, nativeCredentialKind("rip_" + "a".repeat(43)))
        assertNull(nativeCredentialKind("ripd_short"))
        assertNull(nativeCredentialKind("ripd_" + "a b".repeat(15)))
        assertNull(nativeCredentialKind("Bearer " + "a".repeat(43)))
        assertNull(nativeCredentialKind(""))
    }

    @Test fun pendingAuthorizationExpiresAndRejectsBadJson() {
        val pending = NativePendingAuthorization.start("https://ripiano.example", 5_000L)
        assertFalse(pending.expired(5_000L + NATIVE_APP_AUTH_PENDING_MS))
        assertTrue(pending.expired(5_001L + NATIVE_APP_AUTH_PENDING_MS))
        assertTrue(pending.expired(4_999L))
        assertEquals(pending, NativePendingAuthorization.fromJson(pending.toJson()))
        assertNull(NativePendingAuthorization.fromJson(pending.toJson().put("origin", "http://ripiano.example")))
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
            {"id": "11111111-2222-3333-4444-555555555555", "name": "Pixel 9a", "prefix": "ripd_abcde", "created_at": "2026-12-09T10:00:00+00:00",
             "expires_at": "2027-03-09T10:00:00+00:00", "last_used_at": null, "current": true},
            {"id": "not-a-uuid", "name": "Bad"},
            {"id": "11111111-2222-3333-4444-666666666666", "name": "", "prefix": "ripd_fghij", "created_at": "2026-12-01T10:00:00+00:00",
             "expires_at": "2027-03-01T10:00:00+00:00", "last_used_at": "2026-12-08T10:00:00+00:00", "current": false}
        ]}""")
        val devices = NativeDeviceInfo.list(json)
        assertEquals(2, devices.size)
        assertEquals("Pixel 9a", devices[0].name)
        assertTrue(devices[0].current)
        assertEquals("", devices[0].lastUsedAt)
        assertEquals("ripd_fghij", devices[1].name)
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
        val credential = "ripd_0123456789abcdefghijklmnopqrstuvwxyzABCDEFG"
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

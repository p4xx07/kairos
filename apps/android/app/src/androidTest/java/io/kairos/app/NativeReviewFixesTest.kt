package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Fixes from the independent review of 2026-12-10 (account-bound queues, restart-safe save, secure window). */
@RunWith(AndroidJUnit4::class)
class NativeReviewFixesTest {
    // Obviously fake credentials and servers.
    private val tokenA = "rip_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val tokenB = "rip_bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    private val serverA = "https://native-a.example"
    private val serverB = "https://native-b.example"

    private fun <T> withApi(block: (NativeApi) -> T): T {
        val api = NativeApi(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            api.clearSession()
            return block(api)
        } finally {
            api.clearSession()
            api.setOrigin("")
            api.close()
        }
    }

    @Test fun identityNamesServerAndCredentialWithoutRevealingIt() {
        assertEquals("", nativeAccountIdentity("", tokenA, ""))
        assertEquals("", nativeAccountIdentity(serverA, "", ""))
        val a = nativeAccountIdentity(serverA, tokenA, "")
        assertTrue(a.startsWith("$serverA#"))
        assertFalse(a.contains(tokenA.drop(4)))
        assertNotEquals(a, nativeAccountIdentity(serverA, tokenB, ""))
        assertNotEquals(a, nativeAccountIdentity(serverB, tokenA, ""))
        assertEquals(a, nativeAccountIdentity(serverA, tokenA, "session-ignored-with-a-token"))
        val session = nativeAccountIdentity(serverA, "", "s1")
        assertTrue(session.isNotEmpty())
        assertNotEquals(session, nativeAccountIdentity(serverA, "", "s2"))
        assertNotEquals(session, a)
    }

    @Test fun queuedWorkRefusesOnceAnotherTokenIsConnected() = withApi { api ->
        api.setOrigin(serverA)
        api.setToken(tokenA)
        val queuedFor = api.accountIdentity()
        assertTrue(queuedFor.isNotEmpty())
        api.forAccount(queuedFor) { assertTrue(api.stillSameAccount()) }
        // Another token is connected (connect() does this on the main thread while the queue runs).
        api.setToken(tokenB)
        api.forAccount(queuedFor) {
            assertFalse(api.stillSameAccount())
            // Refused before anything is sent: no network is needed for this test.
            assertThrows(NativeAccountChangedException::class.java) {
                api.requestWithStatus(NATIVE_PAYMENT_NOTICES_PATH, "POST", org.json.JSONObject())
            }
            assertThrows(NativeAccountChangedException::class.java) {
                api.download("/api/documents", "application/json", null)
            }
        }
        // Outside a bound task requests are not affected by the check.
        assertTrue(api.stillSameAccount())
    }

    @Test fun queuedWorkRefusesAfterServerChangeOrSignOut() = withApi { api ->
        api.setOrigin(serverA)
        api.setToken(tokenA)
        val queuedFor = api.accountIdentity()
        api.setOrigin(serverB)
        api.setToken(tokenA)
        api.forAccount(queuedFor) { assertFalse(api.stillSameAccount()) }
        api.setOrigin(serverA)
        api.clearSession()
        assertEquals("", api.accountIdentity())
        api.forAccount(queuedFor) {
            assertFalse(api.stillSameAccount())
            assertThrows(NativeAccountChangedException::class.java) { api.request("/api/session") }
        }
        // A task started with nothing signed in never sends.
        api.forAccount("") { assertFalse(api.stillSameAccount()) }
    }

    @Test fun identitySurvivesARestartOfTheApp() = withApi { api ->
        api.setOrigin(serverA)
        api.setToken(tokenA)
        val second = NativeApi(InstrumentationRegistry.getInstrumentation().targetContext)
        try { assertEquals(api.accountIdentity(), second.accountIdentity()) } finally { second.close() }
    }

    @Test fun onlyPrivateDownloadsAreRestoredForSaving() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val download = File.createTempFile("native-download-", ".tmp", cache)
        val other = File.createTempFile("other-", ".tmp", cache)
        val nested = File(cache, "sub").apply { mkdirs() }
        val deeper = File.createTempFile("native-download-", ".tmp", nested)
        try {
            assertTrue(nativeIsPendingSaveFile(download, cache))
            assertFalse(nativeIsPendingSaveFile(other, cache))
            assertFalse(nativeIsPendingSaveFile(deeper, cache))
            assertFalse(nativeIsPendingSaveFile(File(cache, "sub/../native-download-missing.tmp"), cache))
            assertFalse(nativeIsPendingSaveFile(File("/data/local/tmp/native-download-x.tmp"), cache))
        } finally {
            download.delete(); other.delete(); deeper.delete(); nested.delete()
        }
    }

    @Test fun windowStaysSecureWhileAnySecretIsShown() {
        val count = NativeSecureCount()
        assertTrue(count.acquire())   // first secret: secure the window
        assertFalse(count.acquire())  // a second one at the same time
        assertFalse(count.release())  // one still shown
        assertTrue(count.release())   // the last went away: clear the flag
        assertFalse(count.release())  // an extra release never goes negative
        assertEquals(0, count.shown)
        assertTrue(count.acquire())
    }
}

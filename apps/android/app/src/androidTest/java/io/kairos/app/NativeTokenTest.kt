package io.ripiano.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeTokenTest {
    @Test fun tokenIsEncryptedRestoredAndRevokedLocally() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val token = "rip_0123456789abcdefghijklmnopqrstuvwxyzABCDEFG"
        val first = NativeApi(context)
        try {
            first.clearSession()
            first.setOrigin("https://native-test.example")
            first.setToken(token)
            assertTrue(first.hasToken)
            val accountKey = first.tokenAccountKey()
            val stored = context.getSharedPreferences("native_session", 0).getString("token", "") ?: ""
            assertFalse(stored.contains(token))
            val second = NativeApi(context)
            try {
                assertTrue(second.hasToken)
                assertEquals(accountKey, second.tokenAccountKey())
                second.clearSession()
                assertFalse(second.hasToken)
            } finally { second.close() }
        } finally {
            first.clearSession()
            first.setOrigin("")
            first.close()
        }
    }
}

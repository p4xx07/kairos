package io.ripiano.app

import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NativeSaveTest {
    @Test fun savesExactBytesAndClearsPrivateDownload() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0, 1, 2, 3)
        val privateFile = File(context.cacheDir, "save-${UUID.randomUUID()}.pdf")
        privateFile.writeBytes(bytes)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ripiano-test-${UUID.randomUUID()}.pdf")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create test download")
        try {
            assertTrue(NativeSave.copyToUri(NativeDownload(privateFile, "application/pdf"), resolver, uri) > 0)
            val saved = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Could not read test download")
            assertArrayEquals(bytes, saved)
            assertFalse(privateFile.exists())
        } finally {
            resolver.delete(uri, null, null)
            privateFile.delete()
        }
    }
}

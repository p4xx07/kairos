package io.ripiano.app

import android.content.Intent
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SharedImportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun isolatedStorage(): Pair<SharedImport, File> {
        val root = File(context.cacheDir, "share-test-${UUID.randomUUID()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(context) { override fun getFilesDir() = root }
        return SharedImport(isolated) to root
    }

    private fun image(name: String, color: Int): File {
        val file = File(context.cacheDir, name)
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    @Test fun multipleImagesBecomeOneOrderedPdfAndStayWithOneAccount() {
        val red = image("red-${UUID.randomUUID()}.png", Color.RED)
        val blue = image("blue-${UUID.randomUUID()}.png", Color.BLUE)
        val origin = "https://${UUID.randomUUID()}.example"
        val (import, storage) = isolatedStorage()
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/png"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(Uri.fromFile(red), Uri.fromFile(blue)))
        }
        val pdf = import.receive(intent, origin, "alice")
        try {
            assertEquals("pdf", pdf.extension)
            assertEquals(1, import.pending(origin, "alice").size)
            assertTrue(import.pending(origin, "bob").isEmpty())
            ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    assertEquals(2, renderer.pageCount)
                    listOf(Color.RED, Color.BLUE).forEachIndexed { index, expected ->
                        renderer.openPage(index).use { page ->
                            val bitmap = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            assertEquals(expected, bitmap.getPixel(297, 421))
                            bitmap.recycle()
                        }
                    }
                }
            }
        } finally { storage.deleteRecursively(); red.delete(); blue.delete() }
    }

    @Test fun singlePdfIsCopiedAndUnassignedShareNeedsExplicitAccountBinding() {
        val source = File(context.cacheDir, "document-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(100, 100, 1).create())
            document.finishPage(page)
            FileOutputStream(source).use { document.writeTo(it) }
        } finally { document.close() }
        val origin = "https://${UUID.randomUUID()}.example"
        val (import, storage) = isolatedStorage()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, Uri.fromFile(source))
        }
        val queued = import.receive(intent, "", "")
        try {
            assertArrayEquals(source.readBytes(), queued.readBytes())
            assertEquals(1, import.pending("", "").size)
            import.assignServer(origin)
            assertTrue(import.pending(origin, "alice").isEmpty())
            assertEquals(1, import.pending(origin, "").size)
            import.bindToAccount(origin, "alice")
            assertEquals(1, import.pending(origin, "alice").size)
            assertTrue(import.pending(origin, "bob").isEmpty())
        } finally { storage.deleteRecursively(); source.delete() }
    }

    @Test fun filePickerKeepsPdfsSeparateWhilePhotoPickerCombinesImages() {
        val firstPdf = File(context.cacheDir, "first-${UUID.randomUUID()}.pdf")
        val secondPdf = File(context.cacheDir, "second-${UUID.randomUUID()}.pdf")
        listOf(firstPdf, secondPdf).forEachIndexed { index, file ->
            val document = PdfDocument()
            try {
                val page = document.startPage(PdfDocument.PageInfo.Builder(100 + index, 100, 1).create())
                document.finishPage(page)
                FileOutputStream(file).use(document::writeTo)
            } finally { document.close() }
        }
        val red = image("selected-red-${UUID.randomUUID()}.png", Color.RED)
        val blue = image("selected-blue-${UUID.randomUUID()}.png", Color.BLUE)
        val (import, storage) = isolatedStorage()
        val origin = "https://${UUID.randomUUID()}.example"
        try {
            val selectedPdfs = import.receiveSelected(listOf(Uri.fromFile(firstPdf), Uri.fromFile(secondPdf)),
                "application/pdf", origin, "alice")
            assertEquals(2, selectedPdfs.size)
            assertArrayEquals(firstPdf.readBytes(), selectedPdfs[0].readBytes())
            assertArrayEquals(secondPdf.readBytes(), selectedPdfs[1].readBytes())
            val selectedPhotos = import.receiveSelected(listOf(Uri.fromFile(red), Uri.fromFile(blue)),
                "image/*", origin, "alice")
            assertEquals(1, selectedPhotos.size)
            ParcelFileDescriptor.open(selectedPhotos.single(), ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { assertEquals(2, it.pageCount) }
            }
            assertEquals(3, import.pending(origin, "alice").size)
        } finally {
            storage.deleteRecursively()
            listOf(firstPdf, secondPdf, red, blue).forEach(File::delete)
        }
    }
}

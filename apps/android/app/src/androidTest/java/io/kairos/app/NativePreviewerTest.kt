package io.ripiano.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NativePreviewerTest {
    private val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    @Test fun pdfPagesRenderInOrder() {
        val file = File(cache, "preview-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        try {
            listOf(Color.RED, Color.BLUE).forEachIndexed { index, color ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(100, 140, index + 1).create())
                page.canvas.drawColor(color)
                document.finishPage(page)
            }
            FileOutputStream(file).use(document::writeTo)
        } finally { document.close() }
        try {
            val first = NativePreviewer.render(NativeDownload(file, "application/pdf"), 0)
            val second = NativePreviewer.render(NativeDownload(file, "application/pdf"), 1)
            assertEquals(2, first.pageCount)
            assertEquals(2, second.pageCount)
            assertEquals(Color.RED, first.bitmap.getPixel(first.bitmap.width / 2, first.bitmap.height / 2))
            assertEquals(Color.BLUE, second.bitmap.getPixel(second.bitmap.width / 2, second.bitmap.height / 2))
            first.bitmap.recycle()
            second.bitmap.recycle()
        } finally { file.delete() }
    }

    @Test fun pngRendersAsOnePage() {
        val file = File(cache, "preview-${UUID.randomUUID()}.png")
        val bitmap = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.GREEN)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        try {
            val rendered = NativePreviewer.render(NativeDownload(file, "image/png"), 0)
            assertEquals(1, rendered.pageCount)
            assertEquals(Color.GREEN, rendered.bitmap.getPixel(40, 30))
            rendered.bitmap.recycle()
        } finally { file.delete() }
    }
}

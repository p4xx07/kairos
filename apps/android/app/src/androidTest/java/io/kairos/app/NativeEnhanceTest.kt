package io.ripiano.app

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class NativeEnhanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** A white page rotated by [degrees] around the centre of a dark 800×600 photo. */
    private fun rotatedPage(degrees: Double): Pair<Bitmap, List<Pt>> {
        val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(40, 38, 45))
        val radians = Math.toRadians(degrees)
        val corners = listOf(-210.0 to -270.0, 210.0 to -270.0, 210.0 to 270.0, -210.0 to 270.0)
            .map { (x, y) -> Pt((400 + x * cos(radians) - y * sin(radians)).toFloat(), (300 + x * sin(radians) + y * cos(radians)).toFloat()) }
        // The page is taller than the photo; use a smaller one so it fits: scale by 0.9.
        val fitted = corners.map { Pt(400 + (it.x - 400) * 0.9f, 300 + (it.y - 300) * 0.9f) }
        val path = Path().apply {
            moveTo(fitted[0].x, fitted[0].y); fitted.drop(1).forEach { lineTo(it.x, it.y) }; close()
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(235, 232, 225) })
        // Dense dark "text" lines leave holes in the bright region; they must not confuse detection.
        val ink = Paint().apply { color = Color.rgb(30, 30, 30); strokeWidth = 12f }
        for (line in 0 until 11) canvas.drawLine(300f, 150f + line * 30f, 500f, 150f + line * 30f, ink)
        return bitmap to fitted
    }

    @Test fun detectsARotatedWhitePageOnADarkBackground() {
        for (degrees in listOf(0.0, 12.0, -18.0)) {
            val (bitmap, expected) = rotatedPage(degrees)
            val quad = PageDetector.detect(bitmap)
            assertNotNull("no page found at $degrees°", quad)
            // Expected corners in clockwise order from the top-left one.
            quad!!.points.zip(expected).forEach { (found, truth) ->
                assertTrue("corner $found vs $truth at $degrees°", hypot(found.x - truth.x, found.y - truth.y) < 8f)
            }
            bitmap.recycle()
        }
    }

    @Test fun keepsTheWholeImageWhenThereIsNoPage() {
        val uniform = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 200, 200)) }
        assertNull(PageDetector.detect(uniform))
        val tiny = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
            Canvas(this).drawRect(10f, 10f, 80f, 60f, Paint().apply { color = Color.WHITE })
        }
        assertNull("a small bright patch is not a page", PageDetector.detect(tiny))
        val full = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        assertNull("a page that already fills the frame needs no crop", PageDetector.detect(full))
    }

    @Test fun homographyMapsTheQuadCornersOntoTheRectangle() {
        val quad = PageQuad(Pt(112f, 80f), Pt(690f, 130f), Pt(640f, 560f), Pt(90f, 500f))
        val (width, height) = PhotoEnhancer.outputSize(quad, 10_000)
        assertEquals(580f, width.toFloat(), 1f)
        assertEquals(433f, height.toFloat(), 1f)
        val matrix = PhotoEnhancer.perspectiveMatrix(quad, width, height)
        val points = quad.points.flatMap { listOf(it.x, it.y) }.toFloatArray()
        matrix.mapPoints(points)
        val expected = floatArrayOf(0f, 0f, width.toFloat(), 0f, width.toFloat(), height.toFloat(), 0f, height.toFloat())
        expected.indices.forEach { assertEquals(expected[it], points[it], 0.5f) }
        val (cappedW, cappedH) = PhotoEnhancer.outputSize(quad, 300)
        assertEquals(300, maxOf(cappedW, cappedH))
    }

    @Test fun warpStraightensThePageAndDropsTheBackground() {
        val (bitmap, corners) = rotatedPage(15.0)
        val quad = PageQuad(corners[0], corners[1], corners[2], corners[3])
        val page = PhotoEnhancer.warp(bitmap, quad, 1000)
        // Inset samples near every corner are paper, not the dark background.
        listOf(6 to 6, page.width - 7 to 6, page.width - 7 to page.height - 7, 6 to page.height - 7).forEach { (x, y) ->
            assertTrue("($x,$y) should be paper", Color.red(page.getPixel(x, y)) > 200)
        }
        assertTrue(page.height > page.width)
    }

    private fun gradientPage(): Bitmap {
        val w = 640; val h = 480
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val paper = 240 - x * 150 / w // lit from the left, in shadow on the right
            Color.rgb(paper, paper, paper)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        val ink = Paint().apply { color = Color.BLACK; strokeWidth = 6f }
        val canvas = Canvas(bitmap)
        for (line in 0 until 8) canvas.drawLine(40f, 60f + line * 45f, 600f, 60f + line * 45f, ink)
        // Ink in the shadow is still darker than paper nearby, but lighter than paper on the lit side.
        ink.color = Color.rgb(60, 60, 60)
        canvas.drawLine(500f, 440f, 620f, 440f, ink)
        return bitmap
    }

    @Test fun adaptiveThresholdGivesBlackTextOnWhiteDespiteUnevenLight() {
        val page = gradientPage()
        val result = PhotoEnhancer.apply(page, PhotoFilter.BLACK_WHITE)
        val px = { x: Int, y: Int -> result.getPixel(x, y) }
        assertEquals(Color.BLACK, px(100, 60))
        assertEquals(Color.BLACK, px(580, 195)) // a text line in the shadow
        assertEquals(Color.BLACK, px(560, 440))
        assertEquals(Color.WHITE, px(100, 30)) // lit paper
        assertEquals(Color.WHITE, px(600, 30)) // shaded paper
        assertEquals(Color.WHITE, px(320, 85))
        // A global threshold would turn the shaded paper black; most pixels must stay white.
        val pixels = IntArray(result.width * result.height)
        result.getPixels(pixels, 0, result.width, 0, 0, result.width, result.height)
        assertTrue(pixels.count { it == Color.WHITE } > pixels.size * 0.85)
    }

    @Test fun enhancedAndGrayscaleMakePaperWhite() {
        val page = gradientPage()
        val enhanced = PhotoEnhancer.apply(page, PhotoFilter.ENHANCED)
        assertTrue(Color.red(enhanced.getPixel(600, 30)) > 235)
        assertTrue(Color.red(enhanced.getPixel(100, 30)) > 235)
        assertTrue(Color.red(enhanced.getPixel(100, 60)) < 60)
        val gray = PhotoEnhancer.apply(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(200, 40, 40)) }, PhotoFilter.GRAYSCALE)
        val c = gray.getPixel(5, 5)
        assertTrue(Color.red(c) == Color.green(c) && Color.green(c) == Color.blue(c))
        assertTrue(PhotoEnhancer.apply(page, PhotoFilter.ORIGINAL) === page)
    }

    @Test fun filterPreferenceParsing() {
        assertEquals(PhotoFilter.BLACK_WHITE, PhotoFilter.parse("bw"))
        assertEquals(PhotoFilter.GRAYSCALE, PhotoFilter.parse(" Grayscale "))
        assertEquals(PhotoFilter.ORIGINAL, PhotoFilter.parse("original"))
        assertEquals(PhotoFilter.ENHANCED, PhotoFilter.parse(null))
        assertEquals(PhotoFilter.ENHANCED, PhotoFilter.parse("sepia"))
        PhotoFilter.entries.forEach { assertEquals(it, PhotoFilter.parse(it.value)) }
        val store = PhotoEnhanceStore(context)
        val (oldFilter, oldCrop) = store.filter to store.autoCrop
        try {
            store.filter = PhotoFilter.GRAYSCALE; store.autoCrop = false
            assertEquals(PhotoFilter.GRAYSCALE, PhotoEnhanceStore(context).filter)
            assertFalse(PhotoEnhanceStore(context).autoCrop)
        } finally { store.filter = oldFilter; store.autoCrop = oldCrop }
    }

    @Test fun monochromePdfIsSmallAndRenders() {
        val page = PhotoEnhancer.apply(gradientPage(), PhotoFilter.BLACK_WHITE)
        val bytes = ByteArrayOutputStream().also { out ->
            ImagePdfWriter(out).apply { addPage(page, monochrome = true); addPage(gradientPage(), monochrome = false); finish() }
        }.toByteArray()
        assertTrue("monochrome page should be compact: ${bytes.size}", bytes.size < 80_000)
        val file = File(context.cacheDir, "mono-${UUID.randomUUID()}.pdf").apply { writeBytes(bytes) }
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    assertEquals(2, renderer.pageCount)
                    renderer.openPage(0).use { pdfPage ->
                        assertEquals(842, pdfPage.width)
                        val rendered = Bitmap.createBitmap(pdfPage.width, pdfPage.height, Bitmap.Config.ARGB_8888)
                        rendered.eraseColor(Color.RED)
                        pdfPage.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        assertTrue(Color.red(rendered.getPixel(130, 40)) > 200 && Color.green(rendered.getPixel(130, 40)) > 200)
                        assertTrue(Color.red(rendered.getPixel(130, 79)) < 80)
                    }
                }
            }
        } finally { file.delete() }
    }

    private fun isolatedStorage(): Pair<SharedImport, File> {
        val root = File(context.cacheDir, "review-test-${UUID.randomUUID()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(context) { override fun getFilesDir() = root }
        return SharedImport(isolated) to root
    }

    private fun photo(): Uri {
        val file = File(context.cacheDir, "photo-${UUID.randomUUID()}.jpg")
        val (bitmap, _) = rotatedPage(10.0)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return Uri.fromFile(file)
    }

    @Test fun reviewIsStagedDurablyAndQueuesOneDocumentOnlyOnSend() {
        val (import, storage) = isolatedStorage()
        val origin = "https://${UUID.randomUUID()}.example"
        try {
            val session = import.stageReview(listOf(photo(), photo()), "image/jpeg", origin, "alice")
            assertTrue(import.pending(origin, "alice").isEmpty())
            // A recreated activity finds the same session again.
            assertEquals(listOf(session.id), import.reviewSessions().map { it.id })
            val quads = session.pages.indices.map { index ->
                val preview = import.reviewPreview(session, index, PageDetector.DETECT_SIDE)
                PageDetector.detect(preview)?.scaled(1f / preview.width, 1f / preview.height)
            }
            assertTrue(quads.all { it != null })
            val progress = mutableListOf<Int>()
            val queued = import.finishReview(session, PhotoFilter.BLACK_WHITE, true, quads, { false }) { progress += it }
            assertEquals(listOf(1, 2), progress)
            assertEquals("${session.id}__shared-images.pdf", queued.name)
            assertEquals(listOf(queued), import.pending(origin, "alice"))
            assertTrue(import.reviewSessions().isEmpty())
            ParcelFileDescriptor.open(queued, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { assertEquals(2, it.pageCount) }
            }
        } finally { storage.deleteRecursively() }
    }

    @Test fun cancellingASendLeavesNothingQueued() {
        val (import, storage) = isolatedStorage()
        val origin = "https://${UUID.randomUUID()}.example"
        try {
            val session = import.stageReview(listOf(photo()), "image/jpeg", origin, "alice")
            var thrown = false
            try {
                import.finishReview(session, PhotoFilter.ENHANCED, false, listOf(null), { true }) {}
            } catch (_: CancellationException) { thrown = true }
            assertTrue(thrown)
            assertTrue(import.pending(origin, "alice").isEmpty())
            import.cancelReview(session)
            assertTrue(import.reviewSessions().isEmpty())
            assertFalse(session.dir.exists())
        } finally { storage.deleteRecursively() }
    }

    @Test fun originalSinglePhotoIsQueuedUnchanged() {
        val (import, storage) = isolatedStorage()
        val origin = "https://${UUID.randomUUID()}.example"
        try {
            val uri = photo()
            val session = import.stageReview(listOf(uri), "image/jpeg", origin, "")
            val queued = import.finishReview(session, PhotoFilter.ORIGINAL, false, listOf(null), { false }) {}
            assertEquals("jpg", queued.extension)
            assertTrue(File(uri.path!!).readBytes().contentEquals(queued.readBytes()))
        } finally { storage.deleteRecursively() }
    }
}

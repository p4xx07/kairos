package io.ripiano.app

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.max

/**
 * Minimal streaming PDF writer for image pages. Colour and grey pages are embedded as JPEG (DCTDecode); black and
 * white pages as 1-bit Flate images, which keeps a text page to tens of kilobytes. Each page is written as soon
 * as it is added, so only one page image is in memory at a time.
 */
internal class ImagePdfWriter(output: OutputStream) {
    private val out = CountingStream(output)
    private val offsets = mutableMapOf<Int, Long>()
    private val pageIds = mutableListOf<Int>()
    private var nextId = 3 // 1 = catalog, 2 = page tree

    init { out.write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1)) }

    /** Adds [bitmap] as one page whose long side is [longSidePoints] (A4 height by default). */
    fun addPage(bitmap: Bitmap, monochrome: Boolean, jpegQuality: Int = 82, longSidePoints: Float = 842f) {
        val w = bitmap.width
        val h = bitmap.height
        val scale = longSidePoints / max(w, h)
        val pageW = w * scale
        val pageH = h * scale
        val image: ByteArray
        val dictionary: String
        if (monochrome) {
            image = packMonochrome(bitmap)
            dictionary = "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceGray " +
                "/BitsPerComponent 1 /Filter /FlateDecode"
        } else {
            image = ByteArrayOutputStream().use { bytes ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, bytes)) { "Could not encode page" }
                bytes.toByteArray()
            }
            dictionary = "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceRGB " +
                "/BitsPerComponent 8 /Filter /DCTDecode"
        }
        val imageId = nextId++
        val contentId = nextId++
        val pageId = nextId++
        writeStream(imageId, dictionary, image)
        val content = "q ${number(pageW)} 0 0 ${number(pageH)} 0 0 cm /Im0 Do Q\n".toByteArray(Charsets.ISO_8859_1)
        writeStream(contentId, "", content)
        writeObject(pageId, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${number(pageW)} ${number(pageH)}] " +
            "/Resources << /XObject << /Im0 $imageId 0 R >> >> /Contents $contentId 0 R >>")
        pageIds += pageId
    }

    /** Writes the page tree, catalog, cross-reference table and trailer. The caller closes the stream. */
    fun finish() {
        check(pageIds.isNotEmpty()) { "A PDF needs at least one page" }
        writeObject(2, "<< /Type /Pages /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] /Count ${pageIds.size} >>")
        writeObject(1, "<< /Type /Catalog /Pages 2 0 R >>")
        val xref = out.count
        val builder = StringBuilder("xref\n0 $nextId\n0000000000 65535 f \n")
        for (id in 1 until nextId) builder.append("%010d 00000 n \n".format(offsets.getValue(id)))
        builder.append("trailer\n<< /Size $nextId /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.write(builder.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun writeObject(id: Int, body: String) {
        offsets[id] = out.count
        out.write("$id 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    private fun writeStream(id: Int, dictionary: String, data: ByteArray) {
        offsets[id] = out.count
        out.write("$id 0 obj\n<< $dictionary /Length ${data.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
        out.write(data)
        out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    private fun number(value: Float): String = "%.2f".format(java.util.Locale.ROOT, value)

    private class CountingStream(private val target: OutputStream) : OutputStream() {
        var count = 0L
            private set
        override fun write(b: Int) { target.write(b); count += 1 }
        override fun write(b: ByteArray, off: Int, len: Int) { target.write(b, off, len); count += len }
        override fun flush() = target.flush()
    }

    companion object {
        /** Rows of 1-bit pixels, MSB first, 1 = white (DeviceGray), then deflated. */
        fun packMonochrome(bitmap: Bitmap): ByteArray {
            val w = bitmap.width
            val rowBytes = (w + 7) / 8
            val row = IntArray(w)
            val packed = ByteArray(rowBytes)
            val bytes = ByteArrayOutputStream()
            DeflaterOutputStream(bytes, Deflater(Deflater.BEST_COMPRESSION)).use { deflated ->
                for (y in 0 until bitmap.height) {
                    bitmap.getPixels(row, 0, w, 0, y, w, 1)
                    packed.fill(0)
                    for (x in 0 until w) {
                        val c = row[x]
                        val light = (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) >= 384
                        if (light) packed[x shr 3] = (packed[x shr 3].toInt() or (0x80 ushr (x and 7))).toByte()
                    }
                    deflated.write(packed)
                }
            }
            return bytes.toByteArray()
        }
    }
}

package io.ripiano.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale

// ---- What a label shows ----

/**
 * A printable sticker, drawn on the phone because the server's label route returns an HTML page. Same content as
 * the web label: brand line, heading (document title or location name), code, location path, and a QR code that
 * holds `<server>/?sticker=CODE` or `<server>/?location=CODE` (the QR reader accepts any host).
 */
internal data class NativeLabel(val code: String, val heading: String, val brand: String, val path: List<String>, val address: String) {
    val fileName: String get() = "ripiano-label-" + code.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9-]"), "")
}

/** The address the label's QR holds; falls back to the bare code when the server address is unusable or too long. */
internal fun nativeLabelAddress(origin: String, code: String, location: Boolean): String {
    val base = origin.trim().trimEnd('/')
    if (!base.startsWith("https://") && !base.startsWith("http://")) return code
    val address = "$base/?${if (location) "location" else "sticker"}=${Uri.encode(code)}"
    return if (NativeQrEncoder.versionFor(address) != null) address else code
}

/** Port of the server's label_path: keep the innermost names readable, dropping outer locations first. */
internal fun nativeLabelPath(names: List<String>, limit: Int = 60): String {
    if (names.isEmpty()) return ""
    val kept = mutableListOf(names.last())
    for (name in names.dropLast(1).reversed()) {
        if ((listOf(name) + kept).joinToString(" / ").length + 4 > limit) break
        kept.add(0, name)
    }
    var text = kept.joinToString(" / ")
    if (text.length > limit) {
        text = text.takeLast(limit - 1)
        return "…$text"
    }
    return (if (kept.size < names.size) "… / " else "") + text
}

// Arial/Helvetica Bold advance widths (1/1000 em), as on the server, so a code never wraps.
private val codeWidths: Map<Char, Int> = buildMap {
    put('-', 333)
    "0123456789".forEach { put(it, 556) }
    val letters = intArrayOf(722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611,
        722, 667, 944, 667, 667, 611)
    ('A'..'Z').forEachIndexed { index, char -> put(char, letters[index]) }
}

/** Font size in points for the code so it fits a [widthMm] column (the server's code_font_pt). */
internal fun nativeCodeFontPt(code: String, widthMm: Double = 29.0, maxPt: Double = 12.0): Double {
    val ems = code.uppercase(Locale.ROOT).sumOf { codeWidths[it] ?: 944 } / 1000.0 + 0.02 * code.length
    if (ems == 0.0) return maxPt
    return Math.round(minOf(maxPt, widthMm / (ems * 0.3528)) * 10) / 10.0
}

internal enum class NativeLabelSize(val widthMm: Float, val heightMm: Float) {
    /** One 70 × 40 mm sticker, like the web label. */
    STICKER(70f, 40f),
    /** The same sticker at true size on an A4 sheet, with a light outline to cut along. */
    A4(210f, 297f),
}

private const val MM = 72f / 25.4f // points per millimetre
private const val LABEL_W = 70f
private const val LABEL_H = 40f

// ---- Drawing ----

/** Draws the 70 × 40 mm label with its top-left corner at ([leftMm], [topMm]); the canvas is in points. */
internal fun nativeDrawLabel(canvas: Canvas, label: NativeLabel, leftMm: Float, topMm: Float, outline: Boolean) {
    canvas.withTranslation(leftMm * MM, topMm * MM) { drawLabelAtOrigin(this, label, outline) }
}

private fun drawLabelAtOrigin(canvas: Canvas, label: NativeLabel, outline: Boolean) {
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Tone.labelInk; style = Paint.Style.FILL }
    canvas.drawRect(0f, 0f, LABEL_W * MM, LABEL_H * MM, Paint().apply { color = Tone.labelPaper })
    if (outline) canvas.drawRect(0f, 0f, LABEL_W * MM, LABEL_H * MM,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Tone.labelCut; style = Paint.Style.STROKE; strokeWidth = 0.5f })
    // QR: 30 mm square with a two-module quiet zone, as the server draws it.
    val qr = NativeQrEncoder.encode(label.address)
    if (qr != null) {
        val cell = 30f * MM / (qr.size + 4)
        val origin = 3f * MM + 2 * cell
        for (r in 0 until qr.size) for (c in 0 until qr.size) {
            // Slight overlap avoids hairline gaps between modules in some PDF viewers.
            if (qr.dark(r, c)) canvas.drawRect(origin + c * cell, origin + r * cell, origin + (c + 1) * cell + 0.05f,
                origin + (r + 1) * cell + 0.05f, ink)
        }
    }
    val columnLeft = 36f * MM
    val columnWidth = (31f * MM).toInt()
    var y = 3f * MM
    fun block(text: String, sizePt: Float, bold: Boolean, maxLines: Int, spacingAfter: Float) {
        if (text.isBlank()) return
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Tone.labelInk
            textSize = sizePt
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, columnWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false).build()
        canvas.withTranslation(columnLeft, y) { layout.draw(this) }
        y += layout.height + spacingAfter
    }
    block(label.brand, 7f, true, 1, 1f * MM)
    block(label.heading.take(120), 10f, true, 3, 0.5f * MM)
    block(label.code, nativeCodeFontPt(label.code).toFloat(), true, 1, 1.5f * MM)
    block(nativeLabelPath(label.path), 7f, false, 3, 0f)
}

/** Writes a one-page PDF: the sticker alone, or the sticker on an A4 sheet. */
internal fun nativeWriteLabelPdf(label: NativeLabel, size: NativeLabelSize, output: OutputStream) {
    val document = PdfDocument()
    try {
        val info = PdfDocument.PageInfo.Builder(Math.round(size.widthMm * MM), Math.round(size.heightMm * MM), 1).create()
        val page = document.startPage(info)
        if (size == NativeLabelSize.A4) nativeDrawLabel(page.canvas, label, 15f, 15f, outline = true)
        else nativeDrawLabel(page.canvas, label, 0f, 0f, outline = false)
        document.finishPage(page)
        document.writeTo(output)
    } finally {
        document.close()
    }
}

/** The sticker as a 300 dpi PNG image. */
internal fun nativeLabelBitmap(label: NativeLabel, dpi: Int = 300): Bitmap {
    val scale = dpi / 72f
    val bitmap = createBitmap(Math.round(LABEL_W * MM * scale), Math.round(LABEL_H * MM * scale))
    val canvas = Canvas(bitmap)
    canvas.scale(scale, scale)
    nativeDrawLabel(canvas, label, 0f, 0f, outline = false)
    return bitmap
}

/** Print attributes the system dialog starts from: a 70 × 40 mm sticker without margins, or A4. */
internal fun nativeLabelPrintAttributes(size: NativeLabelSize): PrintAttributes = PrintAttributes.Builder()
    .setMediaSize(if (size == NativeLabelSize.A4) PrintAttributes.MediaSize.ISO_A4
        else PrintAttributes.MediaSize("ripiano_label_70x40", "70 × 40 mm", 2756, 1575))
    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
    .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
    .build()

private class LabelPrintAdapter(private val label: NativeLabel, private val size: NativeLabelSize) : PrintDocumentAdapter() {
    override fun onLayout(oldAttributes: PrintAttributes?, newAttributes: PrintAttributes?, cancellationSignal: CancellationSignal?,
                          callback: LayoutResultCallback, extras: Bundle?) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        val info = PrintDocumentInfo.Builder("${label.fileName}.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(1).build()
        callback.onLayoutFinished(info, oldAttributes != newAttributes)
    }

    override fun onWrite(pages: Array<out PageRange>?, destination: ParcelFileDescriptor, cancellationSignal: CancellationSignal?,
                         callback: WriteResultCallback) {
        try {
            FileOutputStream(destination.fileDescriptor).use { nativeWriteLabelPdf(label, size, it) }
            if (cancellationSignal?.isCanceled == true) callback.onWriteCancelled()
            else callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (error: Exception) {
            callback.onWriteFailed(error.message)
        }
    }
}

// ---- Printing, saving and sharing ----

/** The label dialog's actions, wired in the activity (printing needs an Activity context). */
internal class NativeLabelActions(
    private val activity: Activity,
    private val api: NativeApi,
    private val state: NativeState,
    private val saveDownload: (fetch: () -> NativeDownload, fileName: String) -> Unit,
) {
    fun print(label: NativeLabel, size: NativeLabelSize) {
        val manager = activity.getSystemService(PrintManager::class.java)
        try {
            manager.print(activity.getString(R.string.label_print_job, label.code), LabelPrintAdapter(label, size),
                nativeLabelPrintAttributes(size))
        } catch (_: Exception) {
            state.error = activity.getString(R.string.label_print_failed)
        }
    }

    fun save(label: NativeLabel, png: Boolean) {
        val cache = activity.cacheDir
        saveDownload({
            val file = File(cache, "label-${System.nanoTime()}.${if (png) "png" else "pdf"}")
            FileOutputStream(file).use { output ->
                if (png) {
                    val bitmap = nativeLabelBitmap(label)
                    try { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) } finally { bitmap.recycle() }
                } else nativeWriteLabelPdf(label, NativeLabelSize.STICKER, output)
            }
            NativeDownload(file, if (png) "image/png" else "application/pdf")
        }, label.fileName)
    }

    fun shareCode(label: NativeLabel) {
        val text = if (label.address != label.code) "${label.code}\n${label.address}" else label.code
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.label_share_code))) }
        catch (_: Exception) { state.error = activity.getString(R.string.label_share_failed) }
    }

    fun copyLabel(code: String, heading: String, category: String): NativeLabel = NativeLabel(code, heading,
        "ripiano" + if (category.isNotBlank()) " · $category" else "", emptyList(), nativeLabelAddress(api.origin, code, location = false))

    fun locationLabel(location: NativeLocation): NativeLabel = NativeLabel(location.stickerCode, location.name,
        "ripiano · " + activity.getString(R.string.label_location_brand), location.path,
        nativeLabelAddress(api.origin, location.stickerCode, location = true))
}

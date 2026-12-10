package io.ripiano.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// "Enhance" for photos received via Share or the Photos picker: page detection, perspective correction and
// scanner-style filters, all in plain Kotlin on Bitmap/IntArray (no OpenCV, no new dependency).

/** Look of a reviewed photo page. [value] is what SharedPreferences stores. */
internal enum class PhotoFilter(val value: String) {
    ORIGINAL("original"), ENHANCED("enhanced"), GRAYSCALE("grayscale"), BLACK_WHITE("bw");

    companion object {
        val DEFAULT = ENHANCED
        fun parse(raw: String?): PhotoFilter = entries.firstOrNull { it.value == raw?.trim()?.lowercase() } ?: DEFAULT
    }
}

/** The last filter and auto-crop choice, reused as the default for the next review. */
internal class PhotoEnhanceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var filter: PhotoFilter
        get() = PhotoFilter.parse(prefs.getString(KEY_FILTER, null))
        set(value) { prefs.edit { putString(KEY_FILTER, value.value) } }

    var autoCrop: Boolean
        get() = prefs.getBoolean(KEY_CROP, true)
        set(value) { prefs.edit { putBoolean(KEY_CROP, value) } }

    private companion object {
        const val FILE = "ripiano.photo_enhance"
        const val KEY_FILTER = "filter"
        const val KEY_CROP = "auto_crop"
    }
}

internal data class Pt(val x: Float, val y: Float)

/** A page outline in pixel (or normalised) coordinates, clockwise from the top-left corner. */
internal data class PageQuad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    val points: List<Pt> get() = listOf(tl, tr, br, bl)
    fun scaled(sx: Float, sy: Float) = PageQuad(Pt(tl.x * sx, tl.y * sy), Pt(tr.x * sx, tr.y * sy),
        Pt(br.x * sx, br.y * sy), Pt(bl.x * sx, bl.y * sy))
    fun area(): Float = polygonArea(points)
}

private fun polygonArea(points: List<Pt>): Float {
    var sum = 0f
    for (i in points.indices) {
        val a = points[i]
        val b = points[(i + 1) % points.size]
        sum += a.x * b.y - b.x * a.y
    }
    return abs(sum) / 2f
}

private fun cross(o: Pt, a: Pt, b: Pt): Float = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

internal object PageDetector {
    /** Long side of the copy used for detection. */
    const val DETECT_SIDE = 800

    /** Finds the page outline on a small bitmap (≤ [DETECT_SIDE]); null keeps the whole photo. */
    fun detect(bitmap: Bitmap): PageQuad? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return detect(pixels, w, h)
    }

    /**
     * Grayscale → 5×5 box blur → Otsu threshold → largest bright connected region → convex hull → the
     * largest-area quadrilateral on that hull. Rejected (null) unless it covers ≥ 20% of the image, is convex,
     * has roughly right angles, fills the region's convex outline, and is not already the whole frame.
     */
    fun detect(pixels: IntArray, w: Int, h: Int): PageQuad? {
        if (w < 16 || h < 16) return null
        val gray = luminance(pixels)
        val blurred = boxBlur(gray, w, h, 2)
        val threshold = otsu(blurred)
        val total = w * h
        val labels = IntArray(total)
        val queue = IntArray(total)
        var bestLabel = 0
        var bestArea = 0
        var label = 0
        for (start in 0 until total) {
            if (labels[start] != 0 || blurred[start] <= threshold) continue
            label += 1
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = label
            while (head < tail) {
                val index = queue[head++]
                val x = index % w
                val y = index / w
                if (x > 0) tail = visit(index - 1, label, threshold, blurred, labels, queue, tail)
                if (x < w - 1) tail = visit(index + 1, label, threshold, blurred, labels, queue, tail)
                if (y > 0) tail = visit(index - w, label, threshold, blurred, labels, queue, tail)
                if (y < h - 1) tail = visit(index + w, label, threshold, blurred, labels, queue, tail)
            }
            if (tail > bestArea) { bestArea = tail; bestLabel = label }
        }
        if (bestArea < total * 0.2f) return null
        // Row extremes of the region, as pixel-edge coordinates, are enough to build its convex hull.
        val edge = ArrayList<Pt>(h * 4)
        for (y in 0 until h) {
            var left = -1
            var right = -1
            val row = y * w
            for (x in 0 until w) if (labels[row + x] == bestLabel) { if (left < 0) left = x; right = x }
            if (left < 0) continue
            edge += Pt(left.toFloat(), y.toFloat()); edge += Pt(left.toFloat(), y + 1f)
            edge += Pt(right + 1f, y.toFloat()); edge += Pt(right + 1f, y + 1f)
        }
        val hull = convexHull(edge)
        if (hull.size < 4) return null
        val quad = largestQuad(hull) ?: return null
        val area = quad.area()
        if (area < total * 0.2f) return null
        // The quad must account for nearly all of the region's outline (text lines are holes, so compare with
        // the hull rather than the pixel count), and the region must not be a sparse tangle of bright bits.
        val hullArea = polygonArea(hull)
        if (area / hullArea < 0.9f || bestArea / hullArea < 0.5f) return null
        if (!isConvex(quad) || !anglesReasonable(quad)) return null
        val margin = max(w, h) * 0.015f
        val frame = listOf(Pt(0f, 0f), Pt(w.toFloat(), 0f), Pt(w.toFloat(), h.toFloat()), Pt(0f, h.toFloat()))
        if (quad.points.zip(frame).all { (p, f) -> hypot(p.x - f.x, p.y - f.y) <= margin }) return null
        return quad
    }

    private fun visit(index: Int, label: Int, threshold: Int, gray: IntArray, labels: IntArray, queue: IntArray, tail: Int): Int {
        if (labels[index] != 0 || gray[index] <= threshold) return tail
        labels[index] = label
        queue[tail] = index
        return tail + 1
    }

    /** Andrew's monotone chain; returns the hull counter-clockwise in screen coordinates without repeats. */
    fun convexHull(input: List<Pt>): List<Pt> {
        val points = input.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        if (points.size < 3) return points
        val lower = ArrayList<Pt>()
        for (p in points) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0) lower.removeAt(lower.size - 1)
            lower += p
        }
        val upper = ArrayList<Pt>()
        for (p in points.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0) upper.removeAt(upper.size - 1)
            upper += p
        }
        lower.removeAt(lower.size - 1)
        upper.removeAt(upper.size - 1)
        return lower + upper
    }

    /** Starts from the extreme points of x+y and x−y, then moves each corner along the hull to grow the area. */
    private fun largestQuad(hull: List<Pt>): PageQuad? {
        val corners = arrayOf(
            hull.minBy { it.x + it.y }, hull.maxBy { it.x - it.y },
            hull.maxBy { it.x + it.y }, hull.minBy { it.x - it.y })
        repeat(4) {
            for (i in 0..3) {
                var best = corners[i]
                var bestArea = polygonArea(corners.toList())
                for (candidate in hull) {
                    corners[i] = candidate
                    val area = polygonArea(corners.toList())
                    if (area > bestArea && isConvex(PageQuad(corners[0], corners[1], corners[2], corners[3]))) {
                        bestArea = area; best = candidate
                    }
                }
                corners[i] = best
            }
        }
        if (corners.toSet().size < 4) return null
        return PageQuad(corners[0], corners[1], corners[2], corners[3])
    }

    fun isConvex(quad: PageQuad): Boolean {
        val p = quad.points
        var sign = 0
        for (i in 0..3) {
            val c = cross(p[i], p[(i + 1) % 4], p[(i + 2) % 4])
            if (c == 0f) return false
            val s = if (c > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    private fun anglesReasonable(quad: PageQuad): Boolean {
        val p = quad.points
        for (i in 0..3) {
            val prev = p[(i + 3) % 4]
            val cur = p[i]
            val next = p[(i + 1) % 4]
            val ax = prev.x - cur.x; val ay = prev.y - cur.y
            val bx = next.x - cur.x; val by = next.y - cur.y
            val length = sqrt(ax * ax + ay * ay) * sqrt(bx * bx + by * by)
            if (length == 0f) return false
            val degrees = Math.toDegrees(acos(((ax * bx + ay * by) / length).coerceIn(-1f, 1f).toDouble()))
            if (degrees !in 45.0..135.0) return false
        }
        return true
    }

    fun otsu(gray: IntArray): Int {
        val histogram = IntArray(256)
        gray.forEach { histogram[it]++ }
        val total = gray.size.toDouble()
        var sumAll = 0.0
        for (i in 0..255) sumAll += i * histogram[i].toDouble()
        var sumBack = 0.0
        var weightBack = 0.0
        var best = 0.0
        var threshold = 127
        for (t in 0..255) {
            weightBack += histogram[t]
            if (weightBack == 0.0) continue
            val weightFore = total - weightBack
            if (weightFore == 0.0) break
            sumBack += t * histogram[t].toDouble()
            val meanBack = sumBack / weightBack
            val meanFore = (sumAll - sumBack) / weightFore
            val between = weightBack * weightFore * (meanBack - meanFore) * (meanBack - meanFore)
            if (between > best) { best = between; threshold = t }
        }
        return threshold
    }
}

/** Luma (0–255) per pixel. */
internal fun luminance(pixels: IntArray): IntArray = IntArray(pixels.size) { i ->
    val c = pixels[i]
    (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
}

/**
 * Summed-area table with one extra row and column. Int arithmetic wraps on very large images, but a window sum
 * (a − b − c + d) is still exact as long as the true window sum fits in an Int, which it always does here.
 */
internal fun integralImage(values: IntArray, w: Int, h: Int): IntArray {
    val stride = w + 1
    val sums = IntArray(stride * (h + 1))
    for (y in 0 until h) {
        var row = 0
        for (x in 0 until w) {
            row += values[y * w + x]
            sums[(y + 1) * stride + x + 1] = sums[y * stride + x + 1] + row
        }
    }
    return sums
}

private fun boxBlur(gray: IntArray, w: Int, h: Int, radius: Int): IntArray {
    val sums = integralImage(gray, w, h)
    val stride = w + 1
    return IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val x0 = max(0, x - radius); val x1 = min(w, x + radius + 1)
        val y0 = max(0, y - radius); val y1 = min(h, y + radius + 1)
        val sum = sums[y1 * stride + x1] - sums[y0 * stride + x1] - sums[y1 * stride + x0] + sums[y0 * stride + x0]
        sum / ((x1 - x0) * (y1 - y0))
    }
}

/**
 * Bradley adaptive threshold: a pixel is ink (true) when it is more than [percent]% darker than the mean of the
 * [window]×[window] square around it. Handles uneven lighting that a global threshold cannot.
 */
internal fun adaptiveThreshold(gray: IntArray, w: Int, h: Int, window: Int = max(8, w / 16), percent: Int = 15): BooleanArray {
    val sums = integralImage(gray, w, h)
    val stride = w + 1
    val half = window / 2
    val ink = BooleanArray(w * h)
    for (y in 0 until h) {
        val y0 = max(0, y - half); val y1 = min(h, y + half + 1)
        for (x in 0 until w) {
            val x0 = max(0, x - half); val x1 = min(w, x + half + 1)
            val count = (x1 - x0) * (y1 - y0)
            val sum = sums[y1 * stride + x1] - sums[y0 * stride + x1] - sums[y1 * stride + x0] + sums[y0 * stride + x0]
            ink[y * w + x] = gray[y * w + x].toLong() * count * 100 <= sum.toLong() * (100 - percent)
        }
    }
    return ink
}

internal object PhotoEnhancer {
    /** Pages are processed and stored at most this long (A4 at 300 dpi) to keep memory and PDF size bounded. */
    const val PAGE_MAX_SIDE = 2480

    /** Output size from the quad's edge lengths, capped at [maxSide] on the long side. */
    fun outputSize(quad: PageQuad, maxSide: Int): Pair<Int, Int> {
        fun length(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
        val width = max(length(quad.tl, quad.tr), length(quad.bl, quad.br))
        val height = max(length(quad.tl, quad.bl), length(quad.tr, quad.br))
        val scale = min(1f, maxSide / max(width, height))
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /** Homography (from the four point pairs) that maps [quad] onto the rectangle 0,0 – [width],[height]. */
    fun perspectiveMatrix(quad: PageQuad, width: Int, height: Int): Matrix {
        val src = floatArrayOf(quad.tl.x, quad.tl.y, quad.tr.x, quad.tr.y, quad.br.x, quad.br.y, quad.bl.x, quad.bl.y)
        val w = width.toFloat(); val h = height.toFloat()
        val dst = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
        return Matrix().apply { check(setPolyToPoly(src, 0, dst, 0, 4)) { "Page outline is degenerate" } }
    }

    /** Straightens the page [quad] (in [source] pixels) into a rectangle with bilinear sampling. */
    fun warp(source: Bitmap, quad: PageQuad, maxSide: Int): Bitmap {
        val (width, height) = outputSize(quad, maxSide)
        val output = createBitmap(width, height)
        val canvas = Canvas(output)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, perspectiveMatrix(quad, width, height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return output
    }

    /** Scales [bitmap] down so its long side is at most [maxSide]; returns it unchanged if already small. */
    fun fit(bitmap: Bitmap, maxSide: Int): Bitmap {
        val long = max(bitmap.width, bitmap.height)
        if (long <= maxSide) return bitmap
        val scale = maxSide.toFloat() / long
        return bitmap.scale(max(1, (bitmap.width * scale).roundToInt()),
            max(1, (bitmap.height * scale).roundToInt()))
    }

    /** Crops (when [quad] is given, in normalised 0–1 coordinates), caps the size and applies [filter]. */
    fun process(source: Bitmap, quad: PageQuad?, filter: PhotoFilter, maxSide: Int): Bitmap {
        val shaped = if (quad != null) warp(source, quad.scaled(source.width.toFloat(), source.height.toFloat()), maxSide)
            else fit(source, maxSide)
        val filtered = apply(shaped, filter)
        if (filtered !== shaped && shaped !== source) shaped.recycle()
        return filtered
    }

    /** Returns [bitmap] for [PhotoFilter.ORIGINAL], otherwise a new filtered bitmap. */
    fun apply(bitmap: Bitmap, filter: PhotoFilter): Bitmap {
        if (filter == PhotoFilter.ORIGINAL) return bitmap
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        when (filter) {
            PhotoFilter.ENHANCED -> enhance(bitmap, pixels, w, h)
            PhotoFilter.GRAYSCALE -> {
                val gray = luminance(pixels)
                val (low, high) = percentiles(gray, 0.01f, 0.99f)
                for (i in pixels.indices) { val v = stretch(gray[i], low, high); pixels[i] = Color.rgb(v, v, v) }
            }
            PhotoFilter.BLACK_WHITE -> {
                val ink = adaptiveThreshold(luminance(pixels), w, h)
                for (i in pixels.indices) pixels[i] = if (ink[i]) Color.BLACK else Color.WHITE
            }
            PhotoFilter.ORIGINAL -> Unit
        }
        val output = createBitmap(w, h)
        output.setPixels(pixels, 0, w, 0, 0, w, h)
        return output
    }

    /**
     * Divides every channel by a smooth estimate of the paper colour (a tiny copy with ink removed by a max
     * filter, scaled back up), so shadows and colour casts become white paper; then deepens the darks.
     */
    private fun enhance(bitmap: Bitmap, pixels: IntArray, w: Int, h: Int) {
        val sw = max(1, w / 24); val sh = max(1, h / 24)
        val small = bitmap.scale(sw, sh)
        val tiny = IntArray(sw * sh)
        small.getPixels(tiny, 0, sw, 0, 0, sw, sh)
        val lifted = IntArray(tiny.size)
        for (y in 0 until sh) for (x in 0 until sw) {
            var r = 0; var g = 0; var b = 0
            for (dy in -1..1) for (dx in -1..1) {
                val c = tiny[(y + dy).coerceIn(0, sh - 1) * sw + (x + dx).coerceIn(0, sw - 1)]
                r = max(r, (c shr 16) and 0xFF); g = max(g, (c shr 8) and 0xFF); b = max(b, c and 0xFF)
            }
            lifted[y * sw + x] = Color.rgb(r, g, b)
        }
        small.setPixels(lifted, 0, sw, 0, 0, sw, sh)
        val background = small.scale(w, h)
        if (small !== bitmap) small.recycle()
        val row = IntArray(w)
        for (y in 0 until h) {
            background.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val i = y * w + x
                val c = pixels[i]; val bg = row[x]
                pixels[i] = Color.rgb(
                    normalise((c shr 16) and 0xFF, (bg shr 16) and 0xFF),
                    normalise((c shr 8) and 0xFF, (bg shr 8) and 0xFF),
                    normalise(c and 0xFF, bg and 0xFF))
            }
        }
        background.recycle()
    }

    private fun normalise(value: Int, paper: Int): Int {
        val flat = value * 255 / max(paper, 32)
        return ((flat - 30) * 255 / 200).coerceIn(0, 255)
    }

    private fun stretch(value: Int, low: Int, high: Int): Int =
        if (high <= low) value else ((value - low) * 255 / (high - low)).coerceIn(0, 255)

    private fun percentiles(gray: IntArray, lowFraction: Float, highFraction: Float): Pair<Int, Int> {
        val histogram = IntArray(256)
        gray.forEach { histogram[it]++ }
        val lowCount = (gray.size * lowFraction).toInt()
        val highCount = (gray.size * highFraction).toInt()
        var seen = 0
        var low = 0
        var high = 255
        var lowFound = false
        for (i in 0..255) {
            seen += histogram[i]
            if (!lowFound && seen > lowCount) { low = i; lowFound = true }
            if (seen >= highCount) { high = i; break }
        }
        return low to high
    }
}

package io.kairos.app

/**
 * A QR code symbol: [size]×[size] modules, `true` = dark. [version] is 1–10 and [mask] 0–7.
 * Rows come first: `dark(row, column)`.
 */
internal class NativeQrMatrix(val version: Int, val mask: Int, private val modules: Array<BooleanArray>) {
    val size: Int get() = modules.size
    fun dark(row: Int, column: Int): Boolean = modules[row][column]

    /** One string per row, "1" dark and "0" light, for tests and debugging. */
    fun rows(): List<String> = modules.map { row -> row.joinToString("") { if (it) "1" else "0" } }
}

/**
 * Minimal QR code encoder for printed Kairos labels: byte mode (UTF-8), error correction level M, versions 1–10
 * (up to 213 bytes, plenty for a label address). Follows ISO/IEC 18004; the instrumented tests compare matrices
 * with the server's generator (segno) for the same text, version and mask.
 */
internal object NativeQrEncoder {
    const val MAX_VERSION = 10

    // Level M, versions 1–10: EC codewords per block, then (blocks, data codewords) for group 1 and group 2.
    private val EC_PER_BLOCK = intArrayOf(10, 16, 26, 18, 24, 16, 18, 22, 22, 26)
    private val GROUP1 = arrayOf(1 to 16, 1 to 28, 1 to 44, 2 to 32, 2 to 43, 4 to 27, 4 to 31, 2 to 38, 3 to 36, 4 to 43)
    private val GROUP2 = arrayOf(0 to 0, 0 to 0, 0 to 0, 0 to 0, 0 to 0, 0 to 0, 0 to 0, 2 to 39, 2 to 37, 1 to 44)
    private val ALIGNMENT = arrayOf(
        intArrayOf(), intArrayOf(6, 18), intArrayOf(6, 22), intArrayOf(6, 26), intArrayOf(6, 30), intArrayOf(6, 34),
        intArrayOf(6, 22, 38), intArrayOf(6, 24, 42), intArrayOf(6, 26, 46), intArrayOf(6, 28, 50),
    )

    /** Data codewords available at level M for [version]. */
    fun dataCapacity(version: Int): Int {
        val (b1, d1) = GROUP1[version - 1]
        val (b2, d2) = GROUP2[version - 1]
        return b1 * d1 + b2 * d2
    }

    /** Largest UTF-8 payload in bytes that fits [version] in byte mode. */
    fun byteCapacity(version: Int): Int = (dataCapacity(version) * 8 - 4 - countBits(version)) / 8

    private fun countBits(version: Int) = if (version < 10) 8 else 16

    /** Smallest version that holds [text], or null when it is longer than version 10 allows. */
    fun versionFor(text: String): Int? {
        val length = text.toByteArray(Charsets.UTF_8).size
        return (1..MAX_VERSION).firstOrNull { byteCapacity(it) >= length }
    }

    /**
     * Encodes [text]. [version] 0 picks the smallest that fits; [mask] -1 picks the mask with the lowest penalty.
     * Returns null when the text does not fit the chosen (or any) version.
     */
    fun encode(text: String, version: Int = 0, mask: Int = -1): NativeQrMatrix? {
        require(version in 0..MAX_VERSION && mask in -1..7)
        val bytes = text.toByteArray(Charsets.UTF_8)
        val chosen = if (version == 0) versionFor(text) ?: return null else version
        if (bytes.size > byteCapacity(chosen)) return null
        val codewords = addErrorCorrection(dataCodewords(bytes, chosen), chosen)
        val base = Builder(chosen)
        base.drawFunctionPatterns()
        base.drawCodewords(codewords)
        if (mask >= 0) return base.finish(mask)
        return (0..7).map { base.finish(it) }.minBy { penalty(it) }
    }

    // ---- Data ----

    internal fun dataCodewords(bytes: ByteArray, version: Int): IntArray {
        val capacity = dataCapacity(version)
        val bits = ArrayList<Boolean>(capacity * 8)
        fun put(value: Int, count: Int) { for (i in count - 1 downTo 0) bits.add((value ushr i) and 1 == 1) }
        put(0b0100, 4)
        put(bytes.size, countBits(version))
        bytes.forEach { put(it.toInt() and 0xFF, 8) }
        put(0, minOf(4, capacity * 8 - bits.size))
        while (bits.size % 8 != 0) bits.add(false)
        val result = IntArray(capacity)
        for (i in 0 until bits.size / 8) {
            var value = 0
            for (j in 0 until 8) value = (value shl 1) or (if (bits[i * 8 + j]) 1 else 0)
            result[i] = value
        }
        var pad = 0xEC
        for (i in bits.size / 8 until capacity) {
            result[i] = pad
            pad = if (pad == 0xEC) 0x11 else 0xEC
        }
        return result
    }

    internal fun addErrorCorrection(data: IntArray, version: Int): IntArray {
        val ec = EC_PER_BLOCK[version - 1]
        val (b1, d1) = GROUP1[version - 1]
        val (b2, d2) = GROUP2[version - 1]
        val divisor = rsDivisor(ec)
        val blocks = ArrayList<IntArray>()
        val parity = ArrayList<IntArray>()
        var offset = 0
        repeat(b1 + b2) { index ->
            val length = if (index < b1) d1 else d2
            val block = data.copyOfRange(offset, offset + length)
            offset += length
            blocks.add(block)
            parity.add(rsRemainder(block, divisor))
        }
        val result = ArrayList<Int>()
        for (i in 0 until maxOf(d1, d2)) blocks.forEach { if (i < it.size) result.add(it[i]) }
        for (i in 0 until ec) parity.forEach { result.add(it[i]) }
        return result.toIntArray()
    }

    private fun gfMultiply(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    private fun rsDivisor(degree: Int): IntArray {
        val result = IntArray(degree)
        result[degree - 1] = 1
        var root = 1
        repeat(degree) {
            for (j in 0 until degree) {
                result[j] = gfMultiply(result[j], root)
                if (j + 1 < degree) result[j] = result[j] xor result[j + 1]
            }
            root = gfMultiply(root, 0x02)
        }
        return result
    }

    private fun rsRemainder(data: IntArray, divisor: IntArray): IntArray {
        val result = IntArray(divisor.size)
        for (b in data) {
            val factor = b xor result[0]
            System.arraycopy(result, 1, result, 0, result.size - 1)
            result[result.size - 1] = 0
            for (i in divisor.indices) result[i] = result[i] xor gfMultiply(divisor[i], factor)
        }
        return result
    }

    // ---- Matrix ----

    private class Builder(val version: Int) {
        val size = version * 4 + 17
        val modules = Array(size) { BooleanArray(size) }
        val function = Array(size) { BooleanArray(size) }

        fun set(row: Int, column: Int, dark: Boolean) {
            modules[row][column] = dark
            function[row][column] = true
        }

        fun drawFunctionPatterns() {
            for (i in 0 until size) {
                set(6, i, i % 2 == 0)
                set(i, 6, i % 2 == 0)
            }
            finder(3, 3)
            finder(3, size - 4)
            finder(size - 4, 3)
            val positions = ALIGNMENT[version - 1]
            for (r in positions.indices) for (c in positions.indices) {
                val corner = (r == 0 && c == 0) || (r == 0 && c == positions.size - 1) || (r == positions.size - 1 && c == 0)
                if (!corner) alignment(positions[r], positions[c])
            }
            drawFormat(0) // reserves the format areas; the real bits are drawn with the chosen mask
            drawVersion()
        }

        private fun finder(row: Int, column: Int) {
            for (dr in -4..4) for (dc in -4..4) {
                val r = row + dr
                val c = column + dc
                if (r !in 0 until size || c !in 0 until size) continue
                val distance = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                set(r, c, distance != 2 && distance != 4)
            }
        }

        private fun alignment(row: Int, column: Int) {
            for (dr in -2..2) for (dc in -2..2) set(row + dr, column + dc, maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1)
        }

        /** Format bits for level M (00) and [mask]; positions as in ISO/IEC 18004 figure 25 (x = column, y = row). */
        fun drawFormat(mask: Int) {
            val data = mask // level M's two bits are 00
            var rem = data
            repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
            val bits = ((data shl 10) or rem) xor 0x5412
            fun bit(i: Int) = (bits ushr i) and 1 == 1
            for (i in 0..5) set(i, 8, bit(i))
            set(7, 8, bit(6))
            set(8, 8, bit(7))
            set(8, 7, bit(8))
            for (i in 9..14) set(8, 14 - i, bit(i))
            for (i in 0..7) set(8, size - 1 - i, bit(i))
            for (i in 8..14) set(size - 15 + i, 8, bit(i))
            set(size - 8, 8, true) // the dark module
        }

        private fun drawVersion() {
            if (version < 7) return
            var rem = version
            repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
            val bits = (version shl 12) or rem
            for (i in 0 until 18) {
                val dark = (bits ushr i) and 1 == 1
                val a = size - 11 + i % 3
                val b = i / 3
                set(b, a, dark)
                set(a, b, dark)
            }
        }

        fun drawCodewords(codewords: IntArray) {
            var i = 0
            val total = codewords.size * 8
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!function[y][x] && i < total) {
                        modules[y][x] = (codewords[i ushr 3] ushr (7 - (i and 7))) and 1 == 1
                        i++
                    }
                }
                right -= 2
            }
        }

        fun finish(mask: Int): NativeQrMatrix {
            val copy = Builder(version)
            for (r in 0 until size) {
                modules[r].copyInto(copy.modules[r])
                function[r].copyInto(copy.function[r])
            }
            for (y in 0 until size) for (x in 0 until size) {
                if (copy.function[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> x * y % 2 + x * y % 3 == 0
                    6 -> (x * y % 2 + x * y % 3) % 2 == 0
                    else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                }
                if (invert) copy.modules[y][x] = !copy.modules[y][x]
            }
            copy.drawFormat(mask)
            return NativeQrMatrix(version, mask, copy.modules)
        }
    }

    // ---- Mask penalty (ISO/IEC 18004 section 7.8.3) ----

    internal fun penalty(matrix: NativeQrMatrix): Int {
        val n = matrix.size
        var score = 0
        fun line(get: (Int) -> Boolean) {
            var run = 1
            for (i in 1 until n) {
                if (get(i) == get(i - 1)) run++ else {
                    if (run >= 5) score += run - 2
                    run = 1
                }
            }
            if (run >= 5) score += run - 2
            // Finder-like 1:1:3:1:1, counted as the server's generator (segno) counts it: 40 points once per run that
            // touches the symbol's edge or has four light modules on either side; the search then resumes after it.
            val pattern = booleanArrayOf(true, false, true, true, true, false, true)
            var start = 0
            while (start <= n - 7) {
                if ((0 until 7).any { get(start + it) != pattern[it] }) { start++; continue }
                val end = start + 7
                val lightBefore = (maxOf(start - 4, 0) until start).none { get(it) }
                val lightAfter = (end until minOf(end + 4, n)).none { get(it) }
                if (start == 0 || start == n - 7 || lightBefore || lightAfter) {
                    score += 40
                    start = end
                } else start += 4
            }
        }
        for (r in 0 until n) line { matrix.dark(r, it) }
        for (c in 0 until n) line { matrix.dark(it, c) }
        for (r in 0 until n - 1) for (c in 0 until n - 1) {
            val d = matrix.dark(r, c)
            if (d == matrix.dark(r, c + 1) && d == matrix.dark(r + 1, c) && d == matrix.dark(r + 1, c + 1)) score += 3
        }
        var dark = 0
        for (r in 0 until n) for (c in 0 until n) if (matrix.dark(r, c)) dark++
        val percent = dark * 100 / (n * n)
        score += kotlin.math.abs(percent - 50) / 5 * 10
        return score
    }
}

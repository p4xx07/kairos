package io.kairos.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/**
 * Reference matrices come from segno 1.6.6 (the server's label generator) with
 * `segno.make_qr(text, error="m", boost_error=False, mode="byte", version=…, mask=…)`, joined row by row with "\n".
 * segno adds a whole zero byte after the terminator when the bit stream is already byte-aligned (ISO/IEC 18004
 * 7.4.10 adds none), so the references were made with its `encoder.write_padding_bits` patched to the standard
 * rule; everything else (layout, Reed-Solomon, masks, mask choice) is segno's own.
 */
@RunWith(AndroidJUnit4::class)
class NativeQrEncoderTest {
    private fun sha(matrix: NativeQrMatrix): String = MessageDigest.getInstance("SHA-256")
        .digest(matrix.rows().joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }

    private val sticker = "https://kairos.example/?sticker=MED-00042"

    @Test fun matchesTheServerForAVersionOneSymbol() {
        val matrix = NativeQrEncoder.encode("L-TEST0001", version = 1, mask = 3)!!
        assertEquals(listOf(
            "111111101011001111111", "100000101100001000001", "101110100110101011101", "101110101000101011101",
            "101110100000001011101", "100000100000001000001", "111111101010101111111", "000000001000000000000",
            "101101110100001001011", "010010010100100011001", "001101111010101000001", "001110010100110011010",
            "100011101101011101111", "000000001110001110001", "111111101110010010000", "100000101001100101101",
            "101110100111010101000", "101110101010010111010", "101110101001010001100", "100000100011101110001",
            "111111101111110011000"), matrix.rows())
    }

    @Test fun matchesTheServerForALabelAddressWithAChosenMask() {
        val matrix = NativeQrEncoder.encode(sticker, mask = 5)!!
        assertEquals(3, matrix.version)
        assertEquals(29, matrix.size)
        assertEquals("76ebcbedbec5b3cfeef4f331206a5913bbcff6046d53de48cc5f67c6e7b30dbe", sha(matrix))
    }

    @Test fun picksTheSameMaskAsTheServer() {
        val matrix = NativeQrEncoder.encode(sticker)!!
        assertEquals(1, matrix.mask)
        assertEquals("0ef34ce0ce463c252abde3e8509d0dcdedb8ed52e4ea87c9fc247c3b914b3731", sha(matrix))
        // Finder-like runs are scored once each, as segno scores them.
        val other = NativeQrEncoder.encode("https://paper.example.test/?sticker=MED-00042")!!
        assertEquals(2, other.mask)
        assertEquals("819aa9b606610dc8f2f884dcb7b75ec2a16960083ebce2fb41163a60f1a99633", sha(other))
    }

    @Test fun matchesTheServerWithVersionInformation() {
        val text = "https://paper.example.test/?location=L-ABCD2345&x=" + "y".repeat(80)
        val matrix = NativeQrEncoder.encode(text)!!
        assertEquals(8, matrix.version)
        assertEquals(2, matrix.mask)
        assertEquals("14488ab9044e9bd5072d49884e2b58e44e1d8cfb3f7fbcda1e993c03baef9a1d", sha(matrix))
    }

    @Test fun matchesTheServerAtVersionTenWithASixteenBitLength() {
        val text = "https://paper.example.test/?sticker=FIN-00007&pad=" + "z".repeat(150)
        val matrix = NativeQrEncoder.encode(text, mask = 2)!!
        assertEquals(10, matrix.version)
        assertEquals("39781f5272fcf46b3aef70bd5a7f1d64981d8380dc9b79068f9358f22a19115c", sha(matrix))
    }

    @Test fun choosesTheSmallestVersionAndRefusesTooLongText() {
        assertEquals(14, NativeQrEncoder.byteCapacity(1))
        assertEquals(213, NativeQrEncoder.byteCapacity(10))
        assertEquals(1, NativeQrEncoder.versionFor("A".repeat(14)))
        assertEquals(2, NativeQrEncoder.versionFor("A".repeat(15)))
        assertEquals(10, NativeQrEncoder.versionFor("A".repeat(213)))
        assertNull(NativeQrEncoder.versionFor("A".repeat(214)))
        assertNull(NativeQrEncoder.encode("A".repeat(214)))
        assertNull(NativeQrEncoder.encode("A".repeat(15), version = 1))
        // UTF-8 bytes count, not characters.
        assertEquals(2, NativeQrEncoder.versionFor("è".repeat(8)))
    }

    @Test fun padsDataWithTheStandardBytes() {
        val data = NativeQrEncoder.dataCodewords("A".toByteArray(), 1)
        assertEquals(16, data.size)
        assertEquals(0x40, data[0]) // byte mode, length high nibble
        assertEquals(0x14, data[1]) // length 1, then "A" (0x41)
        assertEquals(0x10, data[2])
        assertEquals(0xEC, data[3])
        assertEquals(0x11, data[4])
    }

    @Test fun everySymbolHasFindersAndTimingPatterns() {
        for (version in 1..NativeQrEncoder.MAX_VERSION) {
            val matrix = NativeQrEncoder.encode("R-ABCD2345", version = version)
            assertNotNull(matrix)
            val m = matrix!!
            assertEquals(version * 4 + 17, m.size)
            for (corner in listOf(0 to 0, 0 to m.size - 7, m.size - 7 to 0)) {
                assertTrue(m.dark(corner.first, corner.second))
                assertTrue(m.dark(corner.first + 3, corner.second + 3))
            }
            for (i in 8 until m.size - 8) assertEquals(i % 2 == 0, m.dark(6, i))
            assertTrue(m.dark(m.size - 8, 8)) // the dark module
        }
    }
}

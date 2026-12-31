/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CobsTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // A real introduction from an Instinct 2S, taken from Gadgetbridge's CobsCoDecTest.
    private val plain = hex("2C00A0139600310F684C1BCA840508020B496E7374696E637420325308496E7374696E6374023253000004B8")
    private val encoded = hex("00022C04A0139623310F684C1BCA840508020B496E7374696E637420325308496E7374696E6374023253010304B800")

    @Test
    fun `matches a recorded message`() {
        assertArrayEquals(encoded, CobsEncoder.encode(plain))
        assertArrayEquals(plain, CobsDecoder().receive(encoded).single())
    }

    @Test
    fun `reads a recorded message`() {
        val message = GfdiMessage.parse(plain)
        assertEquals(MessageType.DEVICE_INFORMATION, message.type)
        val reader = message.reader()
        reader.bytes(12)
        assertEquals("Instinct 2S", reader.string())
        assertArrayEquals(plain, message.toBytes())
    }

    @Test
    fun `decodes split and joined packets`() {
        val decoder = CobsDecoder()
        assertEquals(1, encoded.map { decoder.receive(byteArrayOf(it)).size }.sum())
        assertEquals(2, decoder.receive(encoded + encoded).size)
    }

    @Test
    fun `round trips awkward lengths and zeros`() {
        for (size in listOf(1, 2, 253, 254, 255, 508, 509, 1000)) {
            for (zeroEvery in listOf(0, 1, 7, 254, 255)) {
                val data = ByteArray(size) { if (zeroEvery != 0 && it % zeroEvery == zeroEvery - 1) 0 else (it % 255 + 1).toByte() }
                val framed = CobsEncoder.encode(data)
                assertTrue(framed.drop(1).dropLast(1).none { it.toInt() == 0 })
                assertArrayEquals("size $size, zero every $zeroEvery", data, CobsDecoder().receive(framed).single())
            }
        }
    }
}

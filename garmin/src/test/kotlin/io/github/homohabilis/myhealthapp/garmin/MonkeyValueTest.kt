/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MonkeyValueTest {
    private fun hex(text: String) = text.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `writes the documented form`() {
        // {"a": [1, "b"]}: the list's own values come after everything on the level above.
        val expected = hex("ABCDABCD 00000008 0002 61 00 0002 62 00  DA7ADA7A 00000019 0B 00000001 03 00000000 05 00000002 01 00000001 03 00000004")
        assertArrayEquals(expected, MonkeyValue.encode(mapOf("a" to listOf(1, "b"))))
        assertArrayEquals(hex("DA7ADA7A 00000001 00"), MonkeyValue.encode(null))
    }

    @Test
    fun `reads back what it wrote`() {
        val value = mapOf(
            "v" to 1, "add" to listOf(listOf(1_798_767_308, 0, "Crème", null), emptyList<Any>()), "nested" to mapOf("x" to listOf(mapOf("y" to true))),
            "f" to 1.5f, "d" to 2.25, "l" to 5_000_000_000L,
        )
        assertEquals(value, MonkeyValue.decode(MonkeyValue.encode(value)))
    }

    @Test
    fun `turns down damaged values`() {
        val good = MonkeyValue.encode(mapOf("a" to listOf(1, "b")))
        for (size in 0 until good.size) assertThrows(ProtocolException::class.java) { MonkeyValue.decode(good.copyOf(size)) }
        for (bad in listOf("7B2276", "DA7ADA7A 00000005 05 7FFFFFFF", "DA7ADA7A 00000005 03 00000009", "DA7ADA7A 00000001 55")) {
            assertThrows(ProtocolException::class.java) { MonkeyValue.decode(hex(bad)) }
        }
    }
}

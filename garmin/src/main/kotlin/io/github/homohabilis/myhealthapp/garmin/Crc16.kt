/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

/** CRC-16 used by both the Bluetooth messages and FIT files. */
object Crc16 {
    private val TABLE = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    )

    fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size - offset, initial: Int = 0): Int {
        var crc = initial
        for (i in offset until offset + length) {
            val b = data[i].toInt()
            crc = ((crc shr 4) and 0x0FFF) xor TABLE[crc and 15] xor TABLE[b and 15]
            crc = ((crc shr 4) and 0x0FFF) xor TABLE[crc and 15] xor TABLE[(b shr 4) and 15]
        }
        return crc
    }
}

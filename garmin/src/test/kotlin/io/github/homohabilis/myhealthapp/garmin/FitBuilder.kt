/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

/** Writes small FIT files for tests. Each field is a number, a FIT base type and a value. */
class FitBuilder {
    private val data = Writer()

    fun record(message: Int, vararg fields: Triple<Int, Int, Long>) = apply {
        data.u8(0x40).u8(0).u8(0).u16(message).u8(fields.size)
        for ((number, type, _) in fields) data.u8(number).u8(width(type)).u8(type)
        data.u8(0)
        for ((_, type, value) in fields) when (width(type)) {
            1 -> data.u8(value.toInt())
            2 -> data.u16(value.toInt())
            else -> data.u32(value)
        }
    }

    fun raw(bytes: ByteArray) = apply { data.bytes(bytes) }

    fun build(): ByteArray {
        val body = data.toByteArray()
        val header = Writer().u8(14).u8(16).u16(2117).u32(body.size.toLong()).bytes(".FIT".toByteArray()).toByteArray()
        val start = Writer().bytes(header).u16(Crc16.compute(header)).bytes(body).toByteArray()
        return Writer().bytes(start).u16(Crc16.compute(start)).toByteArray()
    }

    private fun width(type: Int) = when (type) {
        ENUM, UINT8, SINT8 -> 1
        UINT16, SINT16 -> 2
        else -> 4
    }

    companion object {
        const val ENUM = 0x00
        const val SINT8 = 0x01
        const val UINT8 = 0x02
        const val SINT16 = 0x83
        const val UINT16 = 0x84
        const val UINT32 = 0x86
    }
}

/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ProtocolException(message: String) : Exception(message)

/** Message numbers of Garmin's device interface (GFDI) that this app uses. */
object MessageType {
    const val RESPONSE = 5000
    const val DOWNLOAD_REQUEST = 5002
    const val UPLOAD_REQUEST = 5003
    const val FILE_TRANSFER_DATA = 5004
    const val CREATE_FILE = 5005
    const val DEVICE_INFORMATION = 5024
    const val DEVICE_SETTINGS = 5026
    const val SYSTEM_EVENT = 5030
    const val SUPPORTED_FILE_TYPES = 5031
    const val NOTIFICATION_SUBSCRIPTION = 5036
    const val PROTOBUF_REQUEST = 5043
    const val PROTOBUF_RESPONSE = 5044
    const val CONFIGURATION = 5050
    const val CURRENT_TIME_REQUEST = 5052
    const val AUTH_NEGOTIATION = 5101
}

object Status {
    const val ACK = 0
    const val NAK = 1
    const val UNSUPPORTED = 2
}

object SystemEvent {
    const val SYNC_COMPLETE = 0
    const val PAIR_COMPLETE = 4
    const val SYNC_READY = 8
    const val TIME_UPDATED = 16
}

class GfdiMessage(val type: Int, val payload: ByteArray) {
    fun reader() = Reader(payload)

    /** Adds the length, message type and checksum around the payload. */
    fun toBytes(): ByteArray = Writer()
        .u16(payload.size + 6)
        .u16(type)
        .bytes(payload)
        .let { it.u16(Crc16.compute(it.toByteArray())) }
        .toByteArray()

    companion object {
        fun parse(raw: ByteArray): GfdiMessage {
            if (raw.size < 6) throw ProtocolException("Message too short (${raw.size} bytes)")
            val reader = Reader(raw)
            val length = reader.u16()
            if (length != raw.size) throw ProtocolException("Message length $length, received ${raw.size}")
            val expected = Reader(raw, raw.size - 2).u16()
            if (Crc16.compute(raw, 0, raw.size - 2) != expected) throw ProtocolException("Message checksum mismatch")
            return GfdiMessage(typeOf(reader.u16()), raw.copyOfRange(4, raw.size - 2))
        }

        /**
         * Once introduced, newer watches number their messages: the high bit is set, the low byte is the message
         * type minus 5000, and the bits between them count up. Answers name the plain type, as in Gadgetbridge.
         */
        private fun typeOf(field: Int) = if (field and 0x8000 != 0) MessageType.RESPONSE + (field and 0xFF) else field

        fun response(to: Int, status: Int, extra: Writer.() -> Unit = {}) =
            GfdiMessage(MessageType.RESPONSE, Writer().u16(to).u8(status).apply(extra).toByteArray())
    }
}

class Writer {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v) }
    fun u16(v: Int) = apply { u8(v); u8(v shr 8) }
    fun u32(v: Long) = apply { u16(v.toInt()); u16((v shr 16).toInt()) }
    fun u64(v: Long) = apply { u32(v); u32(v shr 32) }
    fun bytes(v: ByteArray) = apply { out.write(v, 0, v.size) }
    fun string(v: String) = apply {
        // The length is a single byte, so long phone names are cut.
        var text = v
        while (text.toByteArray().size > 60) text = text.dropLast(1)
        val encoded = text.toByteArray()
        u8(encoded.size)
        bytes(encoded)
    }
    fun toByteArray(): ByteArray = out.toByteArray()
}

class Reader(data: ByteArray, offset: Int = 0) {
    private val buffer = ByteBuffer.wrap(data, offset, data.size - offset).order(ByteOrder.LITTLE_ENDIAN)
    val remaining get() = buffer.remaining()
    private fun need(n: Int) {
        if (n < 0 || n > remaining) throw ProtocolException("Message ended early")
    }
    fun u8(): Int { need(1); return buffer.get().toInt() and 0xFF }
    fun u16(): Int { need(2); return buffer.short.toInt() and 0xFFFF }
    fun u32(): Long { need(4); return buffer.int.toLong() and 0xFFFFFFFFL }
    fun u64(): Long { need(8); return buffer.long }
    fun bytes(n: Int): ByteArray { need(n); return ByteArray(n).also(buffer::get) }
    fun string(): String = String(bytes(u8()))
}

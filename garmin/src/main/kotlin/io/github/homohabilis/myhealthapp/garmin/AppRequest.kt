/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.io.ByteArrayOutputStream

/** Just enough of the protobuf format for the web requests of watch apps. */
private class ProtoWriter {
    private val out = ByteArrayOutputStream()
    private fun varint(value: Long) {
        var rest = value
        while (rest and 0x7F.inv() != 0L) {
            out.write((rest.toInt() and 0x7F) or 0x80)
            rest = rest ushr 7
        }
        out.write(rest.toInt())
    }
    fun number(field: Int, value: Int) = apply { varint(field * 8L); varint(value.toLong()) }
    fun bytes(field: Int, value: ByteArray) = apply { varint(field * 8L + 2); varint(value.size.toLong()); out.write(value, 0, value.size) }
    fun toByteArray(): ByteArray = out.toByteArray()
}

/** The last value of each field. Numbers are Long, everything else is bytes. */
private fun protoFields(data: ByteArray): Map<Int, Any> {
    val reader = Reader(data)
    fun varint(): Long {
        var result = 0L
        for (shift in 0..63 step 7) {
            val byte = reader.u8()
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return result
        }
        throw ProtocolException("Number too long")
    }
    val fields = HashMap<Int, Any>()
    while (reader.remaining > 0) {
        val tag = varint()
        fields[(tag ushr 3).toInt()] = when (val type = (tag and 7).toInt()) {
            0 -> varint()
            1 -> reader.u64()
            2 -> reader.bytes(varint().coerceIn(-1, Int.MAX_VALUE.toLong()).toInt())
            5 -> reader.u32()
            else -> throw ProtocolException("Unknown protobuf type $type")
        }
    }
    return fields
}

/** A web request that an app on the watch makes through the phone. */
class AppRequest private constructor(val url: String, val body: ByteArray, val wantsCompression: Boolean, private val maxLength: Long) {
    /** The bytes to send back. Without a [value], the watch app is told that the service is unavailable. */
    fun answer(value: Any?): ByteArray {
        val content = value?.let(MonkeyValue::encode)
        val response = ProtoWriter()
        if (content != null && maxLength > 0 && content.size > maxLength) {
            response.number(1, TOO_LARGE)
        } else {
            response.number(1, OK).number(2, if (content != null) 200 else 503)
            if (content != null) response.bytes(3, content)
            response.number(6, JSON)
        }
        return ProtoWriter().bytes(HTTP_SERVICE, ProtoWriter().bytes(RESPONSE, response.toByteArray()).toByteArray()).toByteArray()
    }

    companion object {
        private const val HTTP_SERVICE = 2
        private const val REQUEST = 1
        private const val RESPONSE = 2
        private const val OK = 100
        private const val TOO_LARGE = 402
        private const val JSON = 0

        /** Whether a message that starts like this can be a web request, which decides about keeping its first part. */
        fun mayStart(data: ByteArray) = data.isNotEmpty() && data[0].toInt() == HTTP_SERVICE * 8 + 2

        /** Returns null for everything that is not a web request of a watch app, such as the watch's own requests. */
        fun parse(data: ByteArray): AppRequest? {
            val service = protoFields(data)[HTTP_SERVICE] as? ByteArray ?: return null
            val request = protoFields(service)[REQUEST] as? ByteArray ?: return null
            val fields = protoFields(request)
            val url = fields[1] as? ByteArray ?: return null
            return AppRequest(String(url), fields[4] as? ByteArray ?: ByteArray(0), fields[7] == 1L, fields[5] as? Long ?: 0)
        }
    }
}

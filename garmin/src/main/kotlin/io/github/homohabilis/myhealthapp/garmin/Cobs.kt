/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.io.ByteArrayOutputStream

/**
 * Consistent Overhead Byte Stuffing as Garmin uses it: every frame has a zero byte before and after it,
 * and no zero byte inside. Frames may arrive split over many packets, or several in one packet.
 */
class CobsDecoder(private val maxFrameSize: Int = 128 * 1024) {
    private val pending = ByteArrayOutputStream()

    fun reset() = pending.reset()

    /** Adds received bytes and returns every message they complete. Damaged frames are dropped. */
    fun receive(bytes: ByteArray): List<ByteArray> {
        val messages = mutableListOf<ByteArray>()
        for (b in bytes) {
            if (b.toInt() != 0) {
                pending.write(b.toInt())
                if (pending.size() > maxFrameSize) pending.reset()
            } else if (pending.size() > 0) {
                decodeFrame(pending.toByteArray())?.let(messages::add)
                pending.reset()
            }
        }
        return messages
    }

    private fun decodeFrame(frame: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(frame.size)
        var pos = 0
        while (pos < frame.size) {
            val code = frame[pos++].toInt() and 0xFF
            val length = code - 1
            if (pos + length > frame.size) return null
            out.write(frame, pos, length)
            pos += length
            if (code != 0xFF && pos < frame.size) out.write(0)
        }
        return out.toByteArray()
    }
}

object CobsEncoder {
    private const val MAX_BLOCK = 0xFE

    fun encode(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size + data.size / MAX_BLOCK + 3)
        out.write(0)
        var start = 0
        while (true) {
            var end = start
            while (end < data.size && data[end].toInt() != 0) end++
            while (end - start >= MAX_BLOCK) {
                out.write(0xFF)
                out.write(data, start, MAX_BLOCK)
                start += MAX_BLOCK
            }
            out.write(end - start + 1)
            out.write(data, start, end - start)
            if (end >= data.size) break
            start = end + 1
        }
        out.write(0)
        return out.toByteArray()
    }
}

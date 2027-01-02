/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One decoded FIT record. Fields keep Garmin's numbers; missing values are left out. */
class FitRecord(val message: Int, private val fields: Map<Int, Any>) {
    fun long(field: Int): Long? = when (val value = fields[field]) {
        is Long -> value
        is List<*> -> value.firstOrNull() as? Long
        else -> null
    }

    fun int(field: Int): Int? = long(field)?.toInt()
    fun scaled(field: Int, scale: Double): Double? = long(field)?.let { it / scale }
    fun string(field: Int): String? = fields[field] as? String

    /** Garmin seconds. Filled in from the running time for records with a compressed timestamp. */
    val timestamp: Long? get() = long(TIMESTAMP)

    companion object {
        const val TIMESTAMP = 253
    }
}

/** Reads Garmin's FIT format, including records this app does not know. */
object FitFile {
    private const val MAGIC = 0x5449462EL // ".FIT"

    private class Field(val number: Int, val size: Int, val baseType: Int)
    private class Definition(val message: Int, val order: ByteOrder, val fields: List<Field>, val developerBytes: Int)

    fun isIntact(content: ByteArray): Boolean = try {
        parse(content)
        true
    } catch (e: ProtocolException) {
        false
    }

    /** [only] names the messages that matter. Others are left out, which is much faster for long activities. */
    fun parse(content: ByteArray, only: Set<Int>? = null): List<FitRecord> {
        val records = mutableListOf<FitRecord>()
        var start = 0
        // Several FIT files may be joined into one.
        do start = parseOne(content, start, records, only) while (start < content.size)
        return records
    }

    private fun parseOne(content: ByteArray, start: Int, records: MutableList<FitRecord>, only: Set<Int>?): Int {
        val header = Reader(content, start)
        val headerSize = header.u8()
        if (headerSize < 12) throw ProtocolException("FIT header too short")
        header.bytes(3) // versions
        val dataSize = header.u32()
        if (header.u32() != MAGIC) throw ProtocolException("Not a FIT file")
        val dataStart = start + headerSize
        val end = dataStart + dataSize
        if (end + 2 > content.size) throw ProtocolException("FIT file is cut short")
        val crc = Reader(content, end.toInt()).u16()
        val fromData = Crc16.compute(content, dataStart, dataSize.toInt())
        // The FIT standard covers the header too. A correct header checksum makes both results equal.
        if (crc != fromData && crc != Crc16.compute(content, start, (end - start).toInt())) {
            throw ProtocolException("FIT checksum mismatch")
        }
        parseRecords(ByteBuffer.wrap(content, dataStart, dataSize.toInt()), records, only)
        return end.toInt() + 2
    }

    private fun parseRecords(buffer: ByteBuffer, records: MutableList<FitRecord>, only: Set<Int>?) {
        val definitions = arrayOfNulls<Definition>(16)
        var clock: Long? = null
        try {
            while (buffer.hasRemaining()) {
                val head = buffer.get().toInt() and 0xFF
                if (head and 0x80 == 0 && head and 0x40 != 0) {
                    definitions[head and 0xF] = parseDefinition(buffer, head and 0x20 != 0)
                    continue
                }
                val compressed = head and 0x80 != 0
                val definition = definitions[if (compressed) (head shr 5) and 3 else head and 0xF]
                    ?: throw ProtocolException("FIT record without a definition")
                val fields = HashMap<Int, Any>()
                val wanted = only == null || definition.message in only
                for (field in definition.fields) {
                    if (!wanted && field.number != FitRecord.TIMESTAMP) buffer.position(buffer.position() + field.size)
                    else decode(buffer, field, definition.order)?.let { fields[field.number] = it }
                }
                buffer.position(buffer.position() + definition.developerBytes)
                if (compressed) {
                    val last = clock ?: throw ProtocolException("FIT record without a time reference")
                    val offset = (head and 0x1F).toLong()
                    val time = (last and 0x1FL.inv()) + offset + if (offset < (last and 0x1F)) 0x20 else 0
                    fields[FitRecord.TIMESTAMP] = time
                }
                val record = FitRecord(definition.message, fields)
                record.timestamp?.let { clock = it }
                if (wanted) records += record
            }
        } catch (e: java.nio.BufferUnderflowException) {
            throw ProtocolException("FIT record is cut short")
        } catch (e: IllegalArgumentException) {
            throw ProtocolException("FIT record is cut short")
        }
    }

    private fun parseDefinition(buffer: ByteBuffer, hasDeveloperFields: Boolean): Definition {
        buffer.get()
        val order = if (buffer.get().toInt() == 1) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        val message = buffer.order(order).short.toInt() and 0xFFFF
        fun byte() = buffer.get().toInt() and 0xFF
        val fields = List(byte()) { Field(byte(), byte(), byte()) }
        var developerBytes = 0
        if (hasDeveloperFields) repeat(byte()) {
            byte()
            developerBytes += byte()
            byte()
        }
        return Definition(message, order, fields, developerBytes)
    }

    private fun decode(buffer: ByteBuffer, field: Field, order: ByteOrder): Any? {
        val raw = ByteArray(field.size).also(buffer::get)
        val type = field.baseType and 0x1F
        if (type == 7) return String(raw.takeWhile { it.toInt() != 0 }.toByteArray()).ifEmpty { null }
        val width = when (type) {
            0, 1, 2, 10, 13 -> 1
            3, 4, 11 -> 2
            5, 6, 12, 8 -> 4
            else -> 8
        }
        if (raw.isEmpty() || raw.size % width != 0) return null
        val values = ByteBuffer.wrap(raw).order(order)
        val decoded = List(raw.size / width) { number(values, type) }
        return if (decoded.size == 1) decoded[0] else decoded
    }

    /** Null stands for FIT's "invalid" marker, which means that the watch had no value. */
    private fun number(b: ByteBuffer, type: Int): Any? {
        fun long(value: Long, invalid: Long) = value.takeIf { it != invalid }
        return when (type) {
            0, 2, 13 -> long(b.get().toLong() and 0xFF, 0xFF)
            10 -> long(b.get().toLong() and 0xFF, 0)
            1 -> long(b.get().toLong(), 0x7F)
            3 -> long(b.short.toLong(), 0x7FFF)
            4 -> long(b.short.toLong() and 0xFFFF, 0xFFFF)
            11 -> long(b.short.toLong() and 0xFFFF, 0)
            5 -> long(b.int.toLong(), 0x7FFFFFFF)
            6 -> long(b.int.toLong() and 0xFFFFFFFFL, 0xFFFFFFFFL)
            12 -> long(b.int.toLong() and 0xFFFFFFFFL, 0)
            8 -> b.float.toDouble().takeUnless { it.isNaN() }
            9 -> b.double.takeUnless { it.isNaN() }
            14 -> long(b.long, Long.MAX_VALUE)
            15 -> long(b.long, -1)
            else -> long(b.long, 0)
        }
    }
}

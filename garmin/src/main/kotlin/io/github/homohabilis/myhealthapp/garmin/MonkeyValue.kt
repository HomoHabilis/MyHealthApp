/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

/**
 * The form in which watch apps send and receive values, as documented by Gadgetbridge under "Garmin blob": a
 * table of texts, then the values level by level. Lists, maps, texts, numbers, booleans and null are supported.
 */
object MonkeyValue {
    private const val TEXTS = 0xABCDABCD.toInt()
    private const val VALUES = 0xDA7ADA7A.toInt()
    private const val MAX_VALUES = 20_000

    fun encode(value: Any?): ByteArray {
        val places = HashMap<String, Int>()
        val table = ByteArrayOutputStream()
        val tableWriter = DataOutputStream(table)
        val values = ByteArrayOutputStream()
        val out = DataOutputStream(values)

        fun place(text: String) = places.getOrPut(text) {
            val at = tableWriter.size()
            val bytes = text.toByteArray()
            require(bytes.size < Short.MAX_VALUE) { "Text too long" }
            tableWriter.writeShort(bytes.size + 1)
            tableWriter.write(bytes)
            tableWriter.writeByte(0)
            at
        }

        val queue = ArrayDeque<Any?>()
        queue.addLast(value)
        while (queue.isNotEmpty()) {
            when (val next = queue.removeFirst()) {
                null -> out.writeByte(0)
                is Int -> { out.writeByte(1); out.writeInt(next) }
                is Float -> { out.writeByte(2); out.writeFloat(next) }
                is String -> { out.writeByte(3); out.writeInt(place(next)) }
                is List<*> -> { out.writeByte(5); out.writeInt(next.size); queue.addAll(next) }
                is Boolean -> { out.writeByte(9); out.writeBoolean(next) }
                is Map<*, *> -> { out.writeByte(11); out.writeInt(next.size); next.forEach { (key, item) -> queue.addLast(key); queue.addLast(item) } }
                is Long -> { out.writeByte(14); out.writeLong(next) }
                is Double -> { out.writeByte(15); out.writeDouble(next) }
                else -> throw IllegalArgumentException("Cannot send a ${next.javaClass.simpleName}")
            }
        }
        val result = ByteBuffer.allocate((if (table.size() > 0) 8 + table.size() else 0) + 8 + values.size())
        if (table.size() > 0) result.putInt(TEXTS).putInt(table.size()).put(table.toByteArray())
        return result.putInt(VALUES).putInt(values.size()).put(values.toByteArray()).array()
    }

    private class Holder(val isMap: Boolean, val count: Int) {
        val items = ArrayList<Any?>()
        fun build(): Any {
            fun plain(item: Any?) = if (item is Holder) item.build() else item
            return if (isMap) items.chunked(2).associate { (key, value) -> plain(key) to plain(value) } else items.map(::plain)
        }
    }

    fun decode(data: ByteArray): Any? {
        try {
            val buffer = ByteBuffer.wrap(data)
            var mark = buffer.int
            var table = ByteArray(0)
            if (mark == TEXTS) {
                val size = buffer.int
                if (size !in 0..buffer.remaining()) throw ProtocolException("Text table too long")
                table = ByteArray(size).also(buffer::get)
                mark = buffer.int
            }
            if (mark != VALUES) throw ProtocolException("Not a watch app value")
            buffer.int // size

            var total = 0
            val queue = ArrayDeque<Holder>()
            fun read(): Any? {
                if (++total > MAX_VALUES) throw ProtocolException("Too many values")
                return when (val type = buffer.get().toInt()) {
                    0 -> null
                    1 -> buffer.int
                    2 -> buffer.float
                    3 -> text(table, buffer.int)
                    5, 11 -> Holder(type == 11, buffer.int).also {
                        if (it.count !in 0..MAX_VALUES) throw ProtocolException("Impossible size ${it.count}")
                        queue += it
                    }
                    9 -> buffer.get() > 0
                    14 -> buffer.long
                    15 -> buffer.double
                    19 -> String(Character.toChars(buffer.int))
                    else -> throw ProtocolException("Unknown value type $type")
                }
            }
            val root = read()
            while (queue.isNotEmpty()) {
                val holder = queue.removeFirst()
                repeat(if (holder.isMap) holder.count * 2 else holder.count) { holder.items.add(read()) }
            }
            return if (root is Holder) root.build() else root
        } catch (e: RuntimeException) { // ended early, or a position outside the data
            throw ProtocolException("Damaged watch app value")
        }
    }

    private fun text(table: ByteArray, at: Int): String {
        val buffer = ByteBuffer.wrap(table, at, table.size - at)
        val bytes = ByteArray(buffer.short - 1).also(buffer::get)
        return String(bytes)
    }
}

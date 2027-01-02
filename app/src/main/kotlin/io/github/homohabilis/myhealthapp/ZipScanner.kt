/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Finds the files in a ZIP stream from their own headers, and goes on with the next one after a damaged one. Java's
 * ZipInputStream gives up on the whole archive for much less: an uncompressed file whose size comes after it, sizes in
 * the long format for large archives, or a name that starts with a slash.
 *
 * ZIP files that are stored without compression are not reported themselves, but the files inside them are.
 */
class ZipScanner(private val input: InputStream) {
    /** Something is wrong with one file. The message never holds its name, because it goes into the log. */
    class DamagedException(message: String) : IOException(message)

    /** [oddity] says what Java's ZipInputStream or Android's check of names would refuse here, if anything. */
    class Entry(val name: String, val content: InputStream, val oddity: String? = null) {
        /** Known once the content was read to its end. False if it is not what was packed. */
        val intact get() = (content as? Inflated)?.intact ?: true
    }

    private val buffer = ByteArray(64 * 1024)
    private var position = 0
    private var limit = 0
    private var ended = false

    /** How many bytes of the archive were looked at. */
    var bytes = 0L
        private set

    /** How many files next() gave. */
    var files = 0
        private set
    private var current: InputStream? = null

    /** How often each [Entry.oddity] came up, also in folders and inner archives that are not reported. */
    val oddities = sortedMapOf<String, Int>()

    /** What the stream itself reported, as opposed to one damaged file. Nothing can be read after it. */
    var failure: IOException? = null
        private set

    /** The list of files that ends every archive. Without it, the archive was cut off. */
    var complete = false
        private set

    /** The next file, or null at the end. Skip or read the one before first, or finish() does it. */
    fun next(): Entry? {
        finish()
        while (find()) {
            val kind = u16(2)
            if (kind == DIRECTORY || kind == END) complete = true
            if (kind != FILE || !ensure(HEADER)) {
                position += 2
                continue
            }
            val flags = u16(6)
            val method = u16(8)
            val crc = u32(14)
            val packed = u32(18)
            val size = u32(22)
            val nameLength = u16(26)
            val extraLength = u16(28)
            // These four bytes can also turn up by chance.
            if (u16(4) and 0xFF > 63 || nameLength !in 1..MAX_NAME || !ensure(HEADER + nameLength)) {
                position += 2
                continue
            }
            val name = String(buffer, position + HEADER, nameLength)
            position += HEADER + nameLength
            val extra = ByteArray(extraLength)
            for (i in extra.indices) extra[i] = (if (ensure(1)) buffer[position++] else break)
            complete = false
            val oddity = when {
                method == STORED && flags and SIZE_FOLLOWS != 0 -> "uncompressed, with its size after it"
                packed == LONG_SIZE || size == LONG_SIZE -> "size in the long format"
                name.startsWith('/') || ".." in name.split('/') -> "unusual path"
                else -> null
            }
            if (oddity != null) oddities.merge(oddity, 1, Int::plus)
            if (name.endsWith('/')) continue
            val content = when {
                flags and 1 != 0 -> Broken("An encrypted file")
                method == DEFLATED -> Inflated(crc.takeIf { flags and SIZE_FOLLOWS == 0 })
                method != STORED -> Broken("Compression method $method")
                name.endsWith(".zip", ignoreCase = true) -> continue
                flags and SIZE_FOLLOWS != 0 && packed == 0L -> Searched()
                packed == LONG_SIZE -> Counted(longSize(extra, if (size == LONG_SIZE) 8 else 0) ?: continue)
                else -> Counted(packed)
            }
            current = content
            files++
            return Entry(name, content, oddity)
        }
        return null
    }

    /** Skips what is left of the last file. Throws if that file is damaged. */
    fun finish() {
        val content = current ?: return
        current = null
        val rest = ByteArray(8192)
        while (content.read(rest) >= 0) Unit
    }

    /** After a damaged file: continue at the next header instead of looking at the rest of this one. */
    fun giveUp() {
        current = null
    }

    /** Moves to the next "PK". False at the end. */
    private fun find(): Boolean {
        while (ensure(4)) {
            while (position + 4 <= limit) {
                if (buffer[position] == 'P'.code.toByte() && buffer[position + 1] == 'K'.code.toByte()) return true
                position++
            }
        }
        return false
    }

    private fun u16(at: Int) = (buffer[position + at].toInt() and 0xFF) or ((buffer[position + at + 1].toInt() and 0xFF) shl 8)
    private fun u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

    /** Sizes of 4 GB and more are in an extra field. */
    private fun longSize(extra: ByteArray, skip: Int): Long? {
        fun byte(at: Int) = extra[at].toLong() and 0xFF
        var at = 0
        while (at + 4 <= extra.size) {
            val length = (byte(at + 2) or (byte(at + 3) shl 8)).toInt()
            if (byte(at) == 1L && byte(at + 1) == 0L && length >= skip + 8 && at + 4 + skip + 8 <= extra.size) {
                return (0..7).fold(0L) { sum, i -> sum or (byte(at + 4 + skip + i) shl (8 * i)) }.takeIf { it >= 0 }
            }
            at += 4 + length
        }
        return null
    }

    /** Makes [count] bytes available from [position] on. False if the stream ends before. */
    private fun ensure(count: Int): Boolean {
        while (limit - position < count) {
            if (ended) return false
            if (position > 0) {
                buffer.copyInto(buffer, 0, position, limit)
                limit -= position
                position = 0
            }
            val read = try {
                input.read(buffer, limit, buffer.size - limit)
            } catch (e: IOException) {
                failure = e
                throw e
            }
            if (read < 0) ended = true else {
                limit += read
                bytes += read
            }
        }
        return true
    }

    private fun cutOff(): Nothing = throw DamagedException("The archive ends inside a file")

    private abstract class Content : InputStream() {
        private val one = ByteArray(1)
        override fun read() = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    private class Broken(private val problem: String) : Content() {
        override fun read(target: ByteArray, offset: Int, length: Int): Int = throw DamagedException(problem)
    }

    /** [expected] is the checksum of the content, or null if it comes after it. */
    private inner class Inflated(private val expected: Long?) : Content() {
        private val crc = CRC32()
        var intact = true
            private set
        private val inflater = Inflater(true)
        private var over = false

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (over) return -1
            if (length == 0) return 0
            try {
                while (true) {
                    if (inflater.needsInput()) {
                        if (!ensure(1)) cutOff()
                        inflater.setInput(buffer, position, limit - position)
                    }
                    val count = inflater.inflate(target, offset, length)
                    // The bytes that the inflater did not need belong to the next file.
                    position = limit - inflater.remaining
                    if (count > 0) {
                        crc.update(target, offset, count)
                        return count
                    }
                    if (inflater.finished()) {
                        end()
                        val follows = expected == null && ensure(8) && u16(0) == MARK && u16(2) == SIZE
                        val packedCrc = expected ?: if (follows) u32(4) else crc.value
                        intact = packedCrc == crc.value
                        return -1
                    }
                    if (inflater.needsDictionary()) throw DamagedException("Cannot unpack a file")
                }
            } catch (e: DataFormatException) {
                end()
                throw DamagedException("Cannot unpack a file")
            } catch (e: IOException) {
                end()
                throw e
            }
        }

        private fun end() {
            over = true
            inflater.end()
        }
    }

    private inner class Counted(private var left: Long) : Content() {
        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (left == 0L) return -1
            if (length == 0) return 0
            if (!ensure(1)) cutOff()
            val count = minOf(length.toLong(), left, (limit - position).toLong()).toInt()
            buffer.copyInto(target, offset, position, position + count)
            position += count
            left -= count
            return count
        }
    }

    /** An uncompressed file of unknown size. It ends where a record follows that has exactly the size read so far. */
    private inner class Searched : Content() {
        private val content by lazy(::search)

        override fun read(target: ByteArray, offset: Int, length: Int) = content.read(target, offset, length)

        private fun search(): InputStream {
            val bytes = ByteArrayOutputStream()
            while (true) {
                if (!ensure(1)) cutOff()
                if (buffer[position] == 'P'.code.toByte() && ensure(SIZE_RECORD) && u16(0) == MARK && u16(2) == SIZE && u32(8) == bytes.size().toLong()) {
                    val crc = CRC32().apply { update(bytes.toByteArray()) }
                    if (crc.value == u32(4)) return bytes.toByteArray().inputStream()
                }
                if (bytes.size() >= MAX_SEARCH) throw DamagedException("No end found for an uncompressed file")
                bytes.write(buffer[position++].toInt())
            }
        }
    }

    private companion object {
        const val MARK = 0x4B50 // "PK"
        const val FILE = 0x0403
        const val DIRECTORY = 0x0201
        const val END = 0x0605
        const val SIZE = 0x0807
        const val HEADER = 30
        const val SIZE_RECORD = 12
        const val STORED = 0
        const val DEFLATED = 8
        const val SIZE_FOLLOWS = 8
        const val LONG_SIZE = 0xFFFFFFFFL
        const val MAX_NAME = 4096
        const val MAX_SEARCH = 64 * 1024 * 1024
    }
}

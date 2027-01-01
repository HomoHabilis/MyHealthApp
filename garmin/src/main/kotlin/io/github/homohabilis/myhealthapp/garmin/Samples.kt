/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp.garmin

/** Measurements by time in little memory: years of heart rate are millions of values. */
internal class Samples {
    /** The time, then the value in the low byte. */
    private var packed = LongArray(1024)
    private var size = 0
    private var sorted = true

    /** [value] must be between 0 and 255. */
    fun add(time: Long, value: Int) {
        if (size == packed.size) packed = packed.copyOf(size + size / 2)
        packed[size++] = (time shl 8) or (value.toLong() and 0xFF)
        sorted = false
    }

    /** In order of time, and once per time. [from] and [to] are both included. */
    fun forEach(from: Long = 0, to: Long = Long.MAX_VALUE shr 8, action: (Long, Int) -> Unit) {
        if (!sorted) packed.sort(0, size)
        sorted = true
        val found = packed.binarySearch(from shl 8, 0, size)
        var i = if (found < 0) -found - 1 else found
        while (i < size && packed[i] shr 8 <= to) {
            val time = packed[i] shr 8
            if (i + 1 == size || packed[i + 1] shr 8 != time) action(time, (packed[i] and 0xFF).toInt())
            i++
        }
    }
}

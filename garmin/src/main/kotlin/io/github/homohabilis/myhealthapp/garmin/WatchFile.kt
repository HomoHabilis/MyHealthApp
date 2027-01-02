/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.time.Instant

/** Garmin counts seconds from 1989-12-31T00:00:00Z. */
object GarminTime {
    const val EPOCH = 631065600L
    fun toInstant(garminSeconds: Long): Instant = Instant.ofEpochSecond(garminSeconds + EPOCH)
    fun fromEpochSeconds(epochSeconds: Long): Long = epochSeconds - EPOCH
}

enum class FileType(val dataType: Int, val subType: Int) {
    ACTIVITY(128, 4),
    MONITOR(128, 32),
    METRICS(128, 44),
    SLEEP(128, 49),
    HRV_STATUS(128, 68),
    ;

    companion object {
        /** For files outside the watch, which say what they are in their first record. */
        fun of(records: List<FitRecord>): FileType? {
            val type = records.firstOrNull { it.message == 0 }?.int(0)
            return entries.firstOrNull { it.subType == type }
        }

        fun of(dataType: Int, subType: Int) = entries.firstOrNull { it.dataType == dataType && it.subType == subType }
    }
}

data class WatchFile(val index: Int, val type: FileType, val size: Long, val garminDate: Long) {
    /** A file that is still growing on the watch keeps its [key] while [size] changes. */
    val key get() = "${type.name}_${garminDate}_$index"

    companion object {
        const val ENTRY_SIZE = 16

        fun parseDirectory(data: ByteArray): List<WatchFile> {
            if (data.size % ENTRY_SIZE != 0) throw ProtocolException("Directory has ${data.size} bytes")
            val reader = Reader(data)
            return buildList {
                while (reader.remaining > 0) {
                    val index = reader.u16()
                    val type = FileType.of(reader.u8(), reader.u8())
                    reader.bytes(4) // file number, specific flags, file flags
                    val size = reader.u32()
                    val date = reader.u32()
                    if (type != null) add(WatchFile(index, type, size, date))
                }
            }
        }
    }
}

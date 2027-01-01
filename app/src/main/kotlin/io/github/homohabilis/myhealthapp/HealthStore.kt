/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.FileType
import io.github.homohabilis.myhealthapp.garmin.FitFile
import io.github.homohabilis.myhealthapp.garmin.HealthData
import io.github.homohabilis.myhealthapp.garmin.HealthDataCodec
import io.github.homohabilis.myhealthapp.garmin.HealthReader
import io.github.homohabilis.myhealthapp.garmin.WatchFile
import java.time.ZoneId

/** Keeps the original files from the watch, each one encrypted, and the imported history in one more encrypted file. */
class HealthStore(private val folder: SealedFolder, private val history: SealedFolder) {
    /** Unreadable files count as missing, so that the next sync downloads them again. */
    fun has(file: WatchFile): Boolean = folder.has(file.key, file.size)

    fun save(file: WatchFile, content: ByteArray) = folder.write(file.key, content)

    /** Works only after the person unlocked the phone or the app. */
    fun load(): HealthData {
        val reader = HealthReader(ZoneId.systemDefault())
        folder.readAll { name, content ->
            val type = FileType.entries.firstOrNull { name.startsWith("${it.name}_") }
            if (type != null && type != FileType.METRICS) reader.add(type, FitFile.parse(content)) // metrics are not used yet
        }
        return loadHistory()?.let { reader.read().filledFrom(it) } ?: reader.read()
    }

    /** What was imported from Garmin, or null. Works only after the person unlocked the phone or the app. */
    fun loadHistory(): HealthData? {
        var data: HealthData? = null
        history.readAll { _, content -> data = HealthDataCodec.decode(content) }
        return data
    }

    /** Adds to what was imported before. */
    fun saveHistory(data: HealthData) {
        val joined = loadHistory()?.let(data::filledFrom) ?: data
        history.write("garmin", HealthDataCodec.encode(joined))
    }
}

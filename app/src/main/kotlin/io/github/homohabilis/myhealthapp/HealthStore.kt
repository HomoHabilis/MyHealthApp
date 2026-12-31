/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.FileType
import io.github.homohabilis.myhealthapp.garmin.FitFile
import io.github.homohabilis.myhealthapp.garmin.HealthData
import io.github.homohabilis.myhealthapp.garmin.HealthReader
import io.github.homohabilis.myhealthapp.garmin.WatchFile
import java.time.ZoneId

/** Keeps the original files from the watch, each one encrypted. */
class HealthStore(private val folder: SealedFolder) {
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
        return reader.read()
    }
}

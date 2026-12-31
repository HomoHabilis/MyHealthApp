/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.FileType
import io.github.homohabilis.myhealthapp.garmin.FitFile
import io.github.homohabilis.myhealthapp.garmin.HealthData
import io.github.homohabilis.myhealthapp.garmin.HealthReader
import io.github.homohabilis.myhealthapp.garmin.WatchFile
import java.io.File
import java.io.IOException
import java.time.ZoneId

/** Keeps the original files from the watch, each one encrypted. */
class HealthStore(private val directory: File, private val vault: Vault) {
    init {
        directory.mkdirs()
    }

    fun has(file: WatchFile): Boolean {
        val stored = File(directory, file.key)
        return stored.exists() && vault.plainSize(stored.length()) == file.size
    }

    fun save(file: WatchFile, content: ByteArray) {
        val temporary = File(directory, "${file.key}$TEMPORARY")
        temporary.writeBytes(vault.seal(file.key, content))
        if (!temporary.renameTo(File(directory, file.key))) throw IOException("Could not store ${file.type}")
    }

    /** Works only while the phone is unlocked. */
    fun load(): HealthData {
        val reader = HealthReader(ZoneId.systemDefault())
        for (file in directory.listFiles().orEmpty().sortedBy { it.name }) {
            if (file.name.endsWith(TEMPORARY)) continue
            val type = FileType.entries.firstOrNull { file.name.startsWith("${it.name}_") } ?: continue
            if (type == FileType.METRICS) continue // not used yet
            reader.add(type, FitFile.parse(vault.open(file.name, file.readBytes())))
        }
        return reader.read()
    }

    private companion object {
        const val TEMPORARY = ".tmp"
    }
}

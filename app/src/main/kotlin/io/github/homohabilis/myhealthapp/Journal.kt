/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

/** Keeps every manual entry in its own encrypted file, so that a failed write can never damage another entry. */
class Journal(private val directory: File, private val vault: Vault) {
    init {
        directory.mkdirs()
    }

    fun add(value: Entry.Value) = save(Entry(UUID.randomUUID().toString(), Instant.now(), value))

    fun save(entry: Entry) {
        val temporary = File(directory, "${entry.id}$TEMPORARY")
        temporary.writeBytes(vault.seal(entry.id, entry.encode()))
        if (!temporary.renameTo(File(directory, entry.id))) throw IOException("Could not store the entry")
    }

    fun delete(entry: Entry) {
        if (!File(directory, entry.id).delete()) throw IOException("Could not delete the entry")
    }

    /** Newest first. Works only while the phone is unlocked. */
    fun load(): List<Entry> = directory.listFiles().orEmpty()
        .filterNot { it.name.endsWith(TEMPORARY) }
        .map { Entry.decode(it.name, vault.open(it.name, it.readBytes())) }
        .sortedByDescending { it.time }

    private companion object {
        const val TEMPORARY = ".tmp"
    }
}

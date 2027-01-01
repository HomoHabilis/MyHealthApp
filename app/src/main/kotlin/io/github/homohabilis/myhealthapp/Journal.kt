/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import java.time.Instant
import java.util.UUID

/** Keeps every manual entry in its own encrypted file, so that a failed write can never damage another entry. */
class Journal(private val folder: SealedFolder) {
    /** Entries that are stored but could not be read the last time. */
    val waiting get() = folder.unreadable.size

    fun add(value: Entry.Value) = save(Entry(UUID.randomUUID().toString(), Instant.now(), value))

    fun save(entry: Entry) = folder.write(entry.id, entry.encode())

    fun delete(id: String) = folder.delete(id)

    fun holds(id: String) = folder.holds(id)

    /** Newest first. Works only after the person unlocked the phone or the app. */
    fun load(): List<Entry> {
        val entries = mutableListOf<Entry>()
        folder.readAll { name, content -> entries += Entry.decode(name, content) }
        return entries.sortedByDescending { it.time }
    }
}

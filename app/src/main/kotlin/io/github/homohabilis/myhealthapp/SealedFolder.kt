/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import java.io.IOException

/** A folder of encrypted files. One unreadable file never hides the others. */
class SealedFolder(private val directory: File, private val vault: Vault, private val log: (String) -> Unit) {
    /** Names that could not be read the last time. */
    @Volatile
    var unreadable: Set<String> = emptySet()
        private set

    init {
        directory.mkdirs()
    }

    fun write(name: String, content: ByteArray) {
        val temporary = File(directory, "$name$TEMPORARY")
        temporary.writeBytes(vault.seal(name, content))
        if (!temporary.renameTo(File(directory, name))) throw IOException("Could not store a file")
    }

    fun delete(name: String) {
        if (!File(directory, name).delete()) throw IOException("Could not delete a file")
    }

    fun holds(name: String) = File(directory, name).exists()

    /** Whether a readable copy of this size is here. */
    fun has(name: String, size: Long): Boolean {
        val file = File(directory, name)
        if (name in unreadable || !file.exists() || vault.plainSize(file.length()) != size) return false
        return !vault.isOld(file.inputStream().use { it.readNBytes(HEADER) })
    }

    /** Passes every readable file to [use]. Throws [UserNotAuthenticatedException] when the person has to unlock first. */
    fun readAll(use: (String, ByteArray) -> Unit) {
        val failed = mutableSetOf<String>()
        for (file in directory.listFiles().orEmpty().filterNot { it.name.endsWith(TEMPORARY) }.sortedBy { it.name }) {
            val sealed = file.readBytes()
            val old = vault.isOld(sealed)
            val content = try {
                vault.open(file.name, sealed)
            } catch (e: Exception) {
                // For the old key, unlocking the app does not help, so it must not ask for it.
                if (e is UserNotAuthenticatedException && !old) throw e
                log("Skipped a stored file (${if (old) "old" else "new"} key): ${e.javaClass.simpleName}")
                failed += file.name
                continue
            }
            if (old) write(file.name, content)
            use(file.name, content)
        }
        unreadable = failed
    }

    private companion object {
        const val TEMPORARY = ".tmp"
        const val HEADER = 6
    }
}

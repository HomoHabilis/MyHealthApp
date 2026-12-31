/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts health data so that it can be read only while the phone is unlocked.
 *
 * The phone's secure hardware holds a private key that works only on an unlocked phone. Data is encrypted with
 * a random AES key, which is itself locked with the matching public key. Writing therefore also works while the
 * phone is locked, and reading does not.
 */
class Vault(private val context: Context) {
    class NoScreenLockException : GeneralSecurityException("The phone has no screen lock")

    private var writeKey: Pair<SecretKey, ByteArray>? = null
    private val readKeys = HashMap<ByteBuffer, SecretKey>()

    /** Forgets the keys held in memory. */
    @Synchronized
    fun forgetKeys() {
        writeKey = null
        readKeys.clear()
    }

    /** [name] is bound to the content, so encrypted files cannot be swapped unnoticed. */
    @Synchronized
    fun seal(name: String, plain: ByteArray): ByteArray {
        val (key, locked) = writeKey ?: newWriteKey().also { writeKey = it }
        val nonce = ByteArray(NONCE_SIZE).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_SIZE * 8, nonce))
        cipher.updateAAD(name.toByteArray())
        val sealed = cipher.doFinal(plain)
        return ByteBuffer.allocate(HEADER_SIZE + locked.size + NONCE_SIZE + sealed.size)
            .putInt(MAGIC).putShort(locked.size.toShort()).put(locked).put(nonce).put(sealed).array()
    }

    @Synchronized
    fun open(name: String, sealed: ByteArray): ByteArray {
        val buffer = ByteBuffer.wrap(sealed)
        if (sealed.size < HEADER_SIZE || buffer.int != MAGIC) throw GeneralSecurityException("Unknown file format")
        val lockedSize = buffer.short.toInt()
        if (lockedSize < 0 || buffer.remaining() < lockedSize + NONCE_SIZE + TAG_SIZE) throw GeneralSecurityException("File is cut short")
        val locked = ByteArray(lockedSize).also(buffer::get)
        val key = readKeys.getOrPut(ByteBuffer.wrap(locked)) { unlock(locked) }
        val nonce = ByteArray(NONCE_SIZE).also(buffer::get)
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE * 8, nonce))
        cipher.updateAAD(name.toByteArray())
        return cipher.doFinal(sealed, buffer.position(), buffer.remaining())
    }

    /** Size of the original data, which can be told without unlocking it. */
    fun plainSize(sealedSize: Long): Long = sealedSize - HEADER_SIZE - KEY_BITS / 8 - NONCE_SIZE - TAG_SIZE

    private fun newWriteKey(): Pair<SecretKey, ByteArray> {
        val raw = ByteArray(32).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance(RSA)
        cipher.init(Cipher.ENCRYPT_MODE, publicKey(), OAEP)
        return SecretKeySpec(raw, "AES") to cipher.doFinal(raw)
    }

    private fun unlock(locked: ByteArray): SecretKey {
        val privateKey = keyStore().getKey(ALIAS, null) ?: throw GeneralSecurityException("The encryption key is gone")
        val cipher = Cipher.getInstance(RSA)
        cipher.init(Cipher.DECRYPT_MODE, privateKey, OAEP)
        return SecretKeySpec(cipher.doFinal(locked), "AES")
    }

    private fun publicKey(): PublicKey {
        val stored = keyStore().getCertificate(ALIAS)?.publicKey ?: createKeyPair()
        // A plain copy keeps the encryption out of the key store, which would refuse it while locked.
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(stored.encoded))
    }

    private fun createKeyPair(): PublicKey {
        if (!context.getSystemService(KeyguardManager::class.java)!!.isDeviceSecure) throw NoScreenLockException()
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setUnlockedDeviceRequired(true)
            .build()
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER)
            .apply { initialize(spec) }
            .generateKeyPair().public
    }

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "health-data-v1"
        const val KEY_BITS = 3072
        const val AES = "AES/GCM/NoPadding"
        const val RSA = "RSA/ECB/OAEPPadding"
        const val MAGIC = 0x4D484131 // "MHA1"
        const val HEADER_SIZE = 6
        const val NONCE_SIZE = 12
        const val TAG_SIZE = 16

        // The key store supports SHA-1 for the mask function on every version, and it is safe in that role.
        val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
    }
}

package dev.apkcontainer.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.apkcontainer.packager.SigningIdentity
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Holds the per-installation key used to sign generated host APKs.
 *
 * apksig needs an exportable-style software key, so the RSA key lives in a PKCS#12 file in
 * no-backup storage. That file's random password is itself encrypted with an AES-GCM key that
 * never leaves the Android Keystore.
 */
class SigningKeyStore(context: Context) {
    private val dir = File(context.noBackupFilesDir, "signing").apply { mkdirs() }
    private val p12 = File(dir, "host-signing.p12")
    private val sealedPassword = File(dir, "host-signing.pw")
    @Volatile private var cached: SigningIdentity? = null

    @Synchronized
    fun identity(): SigningIdentity {
        cached?.let { return it }
        val id = if (p12.exists() && sealedPassword.exists()) {
            SigningIdentity.loadFrom(p12, unseal(sealedPassword.readBytes()))
        } else {
            val pw = CharArray(32) { ALPHABET[random.nextInt(ALPHABET.length)] }
            val fresh = SigningIdentity.generate()
            SigningIdentity.saveTo(p12, pw, fresh)
            sealedPassword.writeBytes(seal(pw))
            fresh
        }
        cached = id
        return id
    }

    fun exists() = p12.exists()

    /** Generates a new key. Host APKs signed with the old key can then no longer be updated in place. */
    @Synchronized
    fun reset() {
        cached = null; p12.delete(); sealedPassword.delete()
    }

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun seal(pw: CharArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrappingKey()) }
        val ct = c.doFinal(String(pw).toByteArray())
        return byteArrayOf(c.iv.size.toByte()) + c.iv + ct
    }

    private fun unseal(blob: ByteArray): CharArray {
        val ivLen = blob[0].toInt()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, blob, 1, ivLen))
        return String(c.doFinal(blob, 1 + ivLen, blob.size - 1 - ivLen)).toCharArray()
    }

    private companion object {
        const val ALIAS = "apkcontainer-p12-wrap"
        const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val random = SecureRandom()
    }
}

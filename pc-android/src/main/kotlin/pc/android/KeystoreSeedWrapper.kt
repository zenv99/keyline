package pc.android

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import pc.identity.SeedWrapper
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Wraps the identity seed and Nostr secret with a non-exportable AES-256-GCM key in Android Keystore.
 * StrongBox (secure element, e.g. Titan M on Pixel/GrapheneOS) is requested first; if the device has none,
 * the key is created in the TEE instead. The raw seed is never written to disk unwrapped.
 * Format: 0x01 || 12-byte IV || ciphertext+tag. AAD = "pc-seed-v1".
 */
class KeystoreSeedWrapper(context: Context, private val alias: String = "pc-seed-wrap-v1", preferStrongBox: Boolean = true) : SeedWrapper {
    private val marker = File(context.noBackupFilesDir, "$alias.strongbox")
    private val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val key: SecretKey
    override val strongBox: Boolean
    override val hardwareBacked: Boolean

    init {
        if (!ks.containsAlias(alias)) {
            val sb = preferStrongBox && Build.VERSION.SDK_INT >= 28 && tryGenerate(true)
            if (!sb) check(tryGenerate(false)) { "Keystore key generation failed" }
            marker.writeText(if (sb) "1" else "0")
        }
        key = (ks.getEntry(alias, null) as KeyStore.SecretKeyEntry).secretKey
        val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= 31) {
            strongBox = info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
            hardwareBacked = info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX || info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT
        } else {
            @Suppress("DEPRECATION") val hw = info.isInsideSecureHardware
            hardwareBacked = hw; strongBox = hw && marker.exists() && marker.readText() == "1"
        }
    }

    private fun tryGenerate(sb: Boolean): Boolean = try {
        val b = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true)
        if (Build.VERSION.SDK_INT >= 28 && sb) b.setIsStrongBoxBacked(true)
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(b.build()) }.generateKey(); true
    } catch (e: Exception) {
        if (Build.VERSION.SDK_INT >= 28 && e is StrongBoxUnavailableException) false
        else if (sb) false else throw e
    }

    override fun wrap(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key); c.updateAAD(AAD)
        val ct = c.doFinal(plain); val iv = c.iv; require(iv.size == 12)
        return byteArrayOf(1) + iv + ct
    }
    override fun unwrap(wrapped: ByteArray): ByteArray {
        require(wrapped.size > 13 && wrapped[0] == 1.toByte()) { "bad wrapped key" }
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped, 1, 12)); c.updateAAD(AAD)
        return c.doFinal(wrapped, 13, wrapped.size - 13)
    }
    /** Destroys the Keystore key: every wrapped seed becomes unreadable (used by "delete identity"). */
    fun destroy() { ks.deleteEntry(alias); marker.delete() }

    companion object { private val AAD = "pc-seed-v1".toByteArray() }
}

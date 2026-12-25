package pc.android

import android.content.Context
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * Test only: Robolectric has no AndroidKeyStore, so screens that open the encrypted stores
 * (My Number, bridges) crash there. This stands in for KeystoreSeedWrapper with a software AES key.
 * Same format as KeystoreSeedWrapper: 0x01 || 12-byte IV || ciphertext+tag, AAD "pc-seed-v1".
 */
@Implements(KeystoreSeedWrapper::class)
class ShadowKeystoreSeedWrapper {
    companion object {
        private val keys = HashMap<String, javax.crypto.SecretKey>()
        private val AAD = "pc-seed-v1".toByteArray()
    }
    private var alias = ""

    @Implementation
    protected fun __constructor__(context: Context, alias: String, preferStrongBox: Boolean) { this.alias = alias }

    private fun key(): javax.crypto.SecretKey = synchronized(keys) {
        keys.getOrPut(alias) { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
    }

    @Implementation
    protected fun wrap(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); c.updateAAD(AAD)
        return byteArrayOf(1) + c.iv + c.doFinal(plain)
    }

    @Implementation
    protected fun unwrap(w: ByteArray): ByteArray {
        require(w.size > 13 && w[0] == 1.toByte()) { "bad wrapped key" }
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, w, 1, 12)); c.updateAAD(AAD)
        return c.doFinal(w, 13, w.size - 13)
    }

    @Implementation
    protected fun destroy() { synchronized(keys) { keys.remove(alias) } }
}

package pc.android.phonelink

import pc.identity.SeedWrapper
import java.io.File

/**
 * Phone Link entitlement on this phone. Same storage as the Plus key: Keystore-wrapped, in noBackupFilesDir, so it
 * stays out of backups, device transfer and KeyLine export. It lives in its own file, never in AppSettings or the
 * chat database, so app updates leave it in place. Every read re-checks the signature and the end date.
 */
class PhoneLinkStore(private val dir: File, private val wrapper: SeedWrapper, private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
                     private val masterPublicKey: ByteArray? = null /* tests only; null = built-in key */) {
    private fun verify(t: String) = if (masterPublicKey == null) PhoneLinkLicense.verify(t, clock()) else PhoneLinkLicense.verify(t, clock(), masterPublicKey)
    private val file get() = File(dir, FILE)

    /** Verifies and, if valid, saves. Nothing is saved unless the key is Valid. */
    fun unlock(pasted: String): PhoneLinkLicense.Result {
        val r = verify(pasted)
        if (r is PhoneLinkLicense.Result.Valid) {
            dir.mkdirs(); val tmp = File(dir, "$FILE.tmp")
            tmp.writeBytes(wrapper.wrap(pasted.filterNot { it.isWhitespace() }.toByteArray(Charsets.US_ASCII))); check(tmp.renameTo(file))
        }
        return r
    }

    fun current(): PhoneLinkLicense.Result? {
        if (!file.exists()) return null
        val token = runCatching { String(wrapper.unwrap(file.readBytes()), Charsets.US_ASCII) }.getOrNull() ?: return null
        return verify(token).takeIf { it !is PhoneLinkLicense.Result.Invalid }
    }

    val isActive: Boolean get() = current() is PhoneLinkLicense.Result.Valid

    fun remove() { file.delete() }

    companion object { const val FILE = "phonelink.v1" }
}

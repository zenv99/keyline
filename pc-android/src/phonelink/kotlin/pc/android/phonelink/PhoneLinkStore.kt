package pc.android.phonelink

import pc.identity.SeedWrapper
import java.io.File

/**
 * Phone Link unlock on this phone: the signed unlock code the user entered (owner, Dec 16, 2026: unlock codes).
 * The code itself is stored, so every read checks its signature and end date again with the built-in public key.
 * Stored Keystore-wrapped in noBackupFilesDir, so it stays out of backups, device transfer and KeyLine export.
 * It lives in its own file, never in AppSettings or the chat database, so app updates leave it in place.
 */
class PhoneLinkStore(
    private val dir: File,
    private val wrapper: SeedWrapper,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val publicKey: ByteArray = PhoneLinkLicense.PUBLIC_KEY,
) {
    private val file get() = File(dir, FILE)

    /** Checks [code]. If valid, saves it (a code that ends earlier than the current one never shortens a running unlock). */
    fun unlock(code: String): PhoneLinkLicense.Result {
        val r = PhoneLinkLicense.verify(code, clock(), publicKey)
        if (r !is PhoneLinkLicense.Result.Valid) return r
        val cur = current() as? PhoneLinkLicense.Result.Valid
        if (cur == null || r.license.endsAt >= cur.license.endsAt) {
            dir.mkdirs(); val tmp = File(dir, "$FILE.tmp")
            tmp.writeBytes(wrapper.wrap((PREFIX + code.filterNot { it.isWhitespace() }).toByteArray(Charsets.US_ASCII))); check(tmp.renameTo(file))
        }
        return current() ?: r
    }

    fun current(): PhoneLinkLicense.Result? {
        if (!file.exists()) return null
        val s = runCatching { String(wrapper.unwrap(file.readBytes()), Charsets.US_ASCII) }.getOrNull() ?: return null
        // Old honor-system record ("PLH1|...") is not a signed code: stays locked until a code is entered. Nothing else is touched.
        if (!s.startsWith(PREFIX)) return null
        return PhoneLinkLicense.verify(s.removePrefix(PREFIX), clock(), publicKey)
    }

    val isActive: Boolean get() = current() is PhoneLinkLicense.Result.Valid

    fun remove() { file.delete() }

    companion object { const val FILE = "phonelink.v1"; private const val PREFIX = "PLC1|" }
}

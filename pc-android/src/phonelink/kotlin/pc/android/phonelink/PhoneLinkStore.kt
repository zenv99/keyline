package pc.android.phonelink

import pc.android.phonelink.jmp.VaultFileStore
import pc.identity.SeedWrapper
import java.io.File
import java.util.concurrent.ExecutorService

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
    asyncWrites: Boolean = false,
    executor: ExecutorService? = null,
) {
    private val store = VaultFileStore(dir, wrapper, asyncWrites = asyncWrites, sharedExecutor = executor)

    /** Checks [code]. If valid, saves it (a code that ends earlier than the current one never shortens a running unlock). */
    fun unlock(code: String): PhoneLinkLicense.Result {
        val r = PhoneLinkLicense.verify(code, clock(), publicKey)
        if (r !is PhoneLinkLicense.Result.Valid) return r
        val cur = current() as? PhoneLinkLicense.Result.Valid
        if (cur == null || r.license.endsAt >= cur.license.endsAt) {
            store.writeAsync(FILE, (PREFIX + code.filterNot { it.isWhitespace() }).toByteArray(Charsets.US_ASCII), guardUnreadable = false)
        }
        return current() ?: r
    }

    fun current(): PhoneLinkLicense.Result? {
        val bytes = store.read(FILE) ?: return null
        val s = String(bytes, Charsets.US_ASCII)
        // Old honor-system record ("PLH1|...") is not a signed code: stays locked until a code is entered. Nothing else is touched.
        if (!s.startsWith(PREFIX)) return null
        return PhoneLinkLicense.verify(s.removePrefix(PREFIX), clock(), publicKey)
    }

    val isActive: Boolean get() = current() is PhoneLinkLicense.Result.Valid

    fun remove() { store.deleteSync(FILE) }

    companion object { const val FILE = "phonelink.v1"; private const val PREFIX = "PLC1|" }
}

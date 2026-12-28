package pc.android.home

import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * KeyLine 2.2.47: checks a backup password before anything on this phone is stopped or deleted.
 *
 * The chat database inside a KeyLine backup is a SQLCipher 4 database locked with the backup password. Its first page
 * ends with an HMAC-SHA512 that only the right password can reproduce. This reads that page and checks the HMAC with
 * the standard JCA primitives (PBKDF2-HMAC-SHA512 and HMAC-SHA512). It never opens or changes the live databases.
 * SQLCipher 4 defaults: page 4096, 16-byte salt, PBKDF2 256000 rounds, AES-256-CBC, HMAC-SHA512, reserve 80.
 */
object KeylineBackupPasswordCheck {
    enum class Result { OK, WRONG_PASSWORD, NOT_A_BACKUP }

    private const val PAGE = 4096
    private const val SALT = 16
    private const val IV = 16
    private const val HMAC = 64
    private const val RESERVE = IV + HMAC
    private const val KDF_ITER = 256000
    private const val FAST_ITER = 2

    fun check(archive: File, passphrase: CharArray): Result {
        // 2.2.49 (HOSS): read the first page straight from the local entry (stored or deflate, Zip64 supported),
        // without java.util.zip.ZipFile, so restore does not depend on ZipFile reading the core archive.
        val db = try {
            val names = KeylineFullBackup.rawEntries(archive).map { it.name }
            val name = if ("simplex_v1_chat.db" in names) "simplex_v1_chat.db" else if ("simplex_v1_agent.db" in names) "simplex_v1_agent.db" else return Result.NOT_A_BACKUP
            KeylineFullBackup.rawRead(archive, name, PAGE) ?: return Result.NOT_A_BACKUP
        } catch (e: Exception) { return Result.NOT_A_BACKUP }
        if (db.size < PAGE) return Result.NOT_A_BACKUP
        // A plain SQLite file has no password to check.
        if (String(db, 0, 15, Charsets.US_ASCII) == "SQLite format 3") return Result.OK
        return if (pageHmacMatches(db, passphrase)) Result.OK else Result.WRONG_PASSWORD
    }

    internal fun pageHmacMatches(page: ByteArray, passphrase: CharArray): Boolean {
        val salt = page.copyOfRange(0, SALT)
        val pw = String(passphrase).toByteArray(Charsets.UTF_8)
        val key = pbkdf2(pw, salt, KDF_ITER)
        pw.fill(0)
        val hmacSalt = ByteArray(SALT) { (salt[it].toInt() xor 0x3a).toByte() }
        val hmacKey = pbkdf2(key, hmacSalt, FAST_ITER)
        key.fill(0)
        return try {
            val mac = Mac.getInstance("HmacSHA512")
            mac.init(SecretKeySpec(hmacKey, "HmacSHA512"))
            mac.update(page, SALT, PAGE - RESERVE - SALT + IV)
            mac.update(byteArrayOf(1, 0, 0, 0))
            val want = mac.doFinal()
            val got = page.copyOfRange(PAGE - HMAC, PAGE)
            java.security.MessageDigest.isEqual(want, got)
        } finally { hmacKey.fill(0) }
    }

    private fun pbkdf2(secret: ByteArray, salt: ByteArray, iter: Int): ByteArray {
        // PBKDF2 with raw bytes: SQLCipher uses the passphrase bytes directly. JCA encodes chars as UTF-8 only for
        // PBKDF2WithHmacSHA512 in some providers, so use Bouncy Castle's byte-exact generator instead.
        val gen = org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator(org.bouncycastle.crypto.digests.SHA512Digest())
        gen.init(secret, salt, iter)
        val out = (gen.generateDerivedMacParameters(256) as org.bouncycastle.crypto.params.KeyParameter).key
        return out
    }
}

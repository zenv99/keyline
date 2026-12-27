package pc.identity

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

/** What a backup restores (spec m3 §4). Keyline 1.3.7 adds the claimed @username (payload v2; v1 files still decode). */
class BackupPayload(val identitySeed: ByteArray, val nostrSecret: ByteArray, val seqLast: Long, val createdAt: Long,
                    val previousIdentities: List<ByteArray> = emptyList(), val username: String? = null) {
    fun encode(): ByteArray = CanonicalWriter(if (username == null) V1 else V2).bytes(identitySeed).bytes(nostrSecret).u64(seqLast).u64(createdAt)
        .u8(previousIdentities.size).also { w -> previousIdentities.forEach { w.bytes(it) } }.also { w -> if (username != null) w.str(username) }.toByteArray()
    fun wipe() { identitySeed.fill(0); nostrSecret.fill(0) }
    companion object {
        private const val V1 = "pc-backup-payload-v1"; private const val V2 = "pc-backup-payload-v2"
        fun decode(b: ByteArray): BackupPayload = try {
            CanonicalReader(b, V2).run { BackupPayload(bytes(), bytes(), u64(), u64(), List(u8()) { bytes() }, str()).also { end() } }
        } catch (e: MalformedException) {
            CanonicalReader(b, V1).run { BackupPayload(bytes(), bytes(), u64(), u64(), List(u8()) { bytes() }).also { end() } }
        }
    }
}

/**
 * Encrypted backup file: header || ChaCha20-Poly1305 ciphertext.
 * header = "pcbak1" magic, Argon2id parameters, 16-byte random salt, 12-byte random nonce. The header is the AEAD
 * associated data, so changing parameters is detected. Key = Argon2id(passphrase, salt, m=64 MiB, t=3, p=1, 32 B).
 * Both primitives from Bouncy Castle; a fresh salt per backup gives a fresh key, so nonce reuse can't happen.
 */
object BackupCodec {
    private val MAGIC = "pcbak1".toByteArray(Charsets.US_ASCII)
    const val MEM_KIB = 64 * 1024; const val ITER = 3; const val PAR = 1
    const val MIN_PASSPHRASE = 8   // Dec 19, 2026: backup password minimum is 8 characters (was 12)

    fun encrypt(passphrase: CharArray, p: BackupPayload): ByteArray {
        require(passphrase.size >= MIN_PASSPHRASE) { "passphrase must be at least $MIN_PASSPHRASE characters" }
        val salt = Crypto.random(16); val nonce = Crypto.random(12)
        val header = CanonicalWriter("pcbak1").bytes(MAGIC).u64(MEM_KIB.toLong()).u64(ITER.toLong()).u64(PAR.toLong()).bytes(salt).bytes(nonce).toByteArray()
        val key = derive(passphrase, salt, MEM_KIB, ITER, PAR)
        try { return CanonicalWriter("pcbak1-file").bytes(header).bytes(aead(true, key, nonce, header, p.encode())).toByteArray() } finally { key.fill(0) }
    }

    /** Throws BackupException on wrong passphrase or any tampering. */
    fun decrypt(passphrase: CharArray, file: ByteArray): BackupPayload {
        val (header, ct) = try { CanonicalReader(file, "pcbak1-file").run { bytes() to bytes().also { end() } } } catch (e: Exception) { throw BackupException("not a backup file") }
        val r = try { CanonicalReader(header, "pcbak1") } catch (e: Exception) { throw BackupException("bad header") }
        if (!r.bytes().contentEquals(MAGIC)) throw BackupException("bad magic")
        val mem = r.u64(); val it = r.u64(); val par = r.u64(); val salt = r.bytes(); val nonce = r.bytes(); r.end()
        // refuse absurd parameters (DoS) and weakened ones (downgrade)
        if (mem !in MEM_KIB.toLong()..(1024L * 1024) || it !in ITER.toLong()..10 || par !in 1L..4 || salt.size != 16 || nonce.size != 12) throw BackupException("unsupported parameters")
        val key = derive(passphrase, salt, mem.toInt(), it.toInt(), par.toInt())
        try { return BackupPayload.decode(aead(false, key, nonce, header, ct)) }
        catch (e: org.bouncycastle.crypto.InvalidCipherTextException) { throw BackupException("wrong passphrase or damaged backup") }
        finally { key.fill(0) }
    }

    private fun derive(pass: CharArray, salt: ByteArray, mem: Int, it: Int, par: Int): ByteArray {
        val pw = String(pass).toByteArray(Charsets.UTF_8)
        try { return Crypto.argon2id(pw, salt, mem, it, par, 32) } finally { pw.fill(0) }
    }
    private fun aead(enc: Boolean, key: ByteArray, nonce: ByteArray, ad: ByteArray, input: ByteArray): ByteArray {
        val c = ChaCha20Poly1305(); c.init(enc, AEADParameters(KeyParameter(key), 128, nonce, ad))
        val out = ByteArray(c.getOutputSize(input.size)); var n = c.processBytes(input, 0, input.size, out, 0); n += c.doFinal(out, n)
        return out.copyOf(n)
    }
}
class BackupException(msg: String) : Exception(msg)

/** Platform hook: on Android this wraps the seed with an Android Keystore key (pc-android KeystoreSeedWrapper). */
interface SeedWrapper { fun wrap(plain: ByteArray): ByteArray; fun unwrap(wrapped: ByteArray): ByteArray; val hardwareBacked: Boolean; val strongBox: Boolean }

/**
 * KeyLine 2.2.47 complete backup: arbitrary bytes sealed with the same established backup format as [BackupCodec]
 * (Argon2id m=64 MiB t=3 p=1, ChaCha20-Poly1305, fresh salt and nonce, header as associated data). Only the magic and
 * domain differ ("pcklb1"), so an identity blob and a data blob can never be swapped. No new cryptography.
 */
object BackupBytesCodec {
    private val MAGIC = "pcklb1".toByteArray(Charsets.US_ASCII)
    private const val DOMAIN = "pcklb1"

    fun encrypt(passphrase: CharArray, plain: ByteArray): ByteArray {
        require(passphrase.size >= BackupCodec.MIN_PASSPHRASE) { "passphrase must be at least ${BackupCodec.MIN_PASSPHRASE} characters" }
        val salt = Crypto.random(16); val nonce = Crypto.random(12)
        val header = CanonicalWriter(DOMAIN).bytes(MAGIC).u64(BackupCodec.MEM_KIB.toLong()).u64(BackupCodec.ITER.toLong()).u64(BackupCodec.PAR.toLong()).bytes(salt).bytes(nonce).toByteArray()
        val key = derive(passphrase, salt)
        try { return CanonicalWriter("$DOMAIN-file").bytes(header).bytes(aead(true, key, nonce, header, plain)).toByteArray() } finally { key.fill(0) }
    }

    /** Throws BackupException on a wrong passphrase or any tampering. */
    fun decrypt(passphrase: CharArray, file: ByteArray): ByteArray {
        val (header, ct) = try { CanonicalReader(file, "$DOMAIN-file").run { bytes() to bytes().also { end() } } } catch (e: Exception) { throw BackupException("not a backup file") }
        val r = try { CanonicalReader(header, DOMAIN) } catch (e: Exception) { throw BackupException("bad header") }
        if (!r.bytes().contentEquals(MAGIC)) throw BackupException("bad magic")
        val mem = r.u64(); val it = r.u64(); val par = r.u64(); val salt = r.bytes(); val nonce = r.bytes(); r.end()
        if (mem !in BackupCodec.MEM_KIB.toLong()..(1024L * 1024) || it !in BackupCodec.ITER.toLong()..10 || par !in 1L..4 || salt.size != 16 || nonce.size != 12) throw BackupException("unsupported parameters")
        val key = derive(passphrase, salt)
        try { return aead(false, key, nonce, header, ct) }
        catch (e: org.bouncycastle.crypto.InvalidCipherTextException) { throw BackupException("wrong passphrase or damaged backup") }
        finally { key.fill(0) }
    }

    private fun derive(pass: CharArray, salt: ByteArray): ByteArray {
        val pw = String(pass).toByteArray(Charsets.UTF_8)
        try { return Crypto.argon2id(pw, salt, BackupCodec.MEM_KIB, BackupCodec.ITER, BackupCodec.PAR, 32) } finally { pw.fill(0) }
    }
    private fun aead(enc: Boolean, key: ByteArray, nonce: ByteArray, ad: ByteArray, input: ByteArray): ByteArray {
        val c = ChaCha20Poly1305(); c.init(enc, AEADParameters(KeyParameter(key), 128, nonce, ad))
        val out = ByteArray(c.getOutputSize(input.size)); var n = c.processBytes(input, 0, input.size, out, 0); n += c.doFinal(out, n)
        return out.copyOf(n)
    }
}

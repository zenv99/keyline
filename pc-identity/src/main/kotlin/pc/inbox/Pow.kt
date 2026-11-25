package pc.inbox

import pc.identity.*

/**
 * LEGACY first-contact proof of work (M4). DISABLED.
 *
 * Owner decision (Zen, 24 Nov 2026): Keyline rejects anti-spam puzzles and proof-of-work outright.
 * This module is kept only so existing request encodings still decode. [ENABLED] is false;
 * [solve] returns a no-op proof and [verify] always returns true. Do not re-enable.
 * First-contact anti-spam is now invisible friction — see design-v1.md §4.
 *
 * Historical behaviour (withdrawn): memory-hard Argon2id, receiver-set difficulty in the
 * reachability record ("pow-argon2id-v1:m=<KiB>:t=<iter>:bits=<n>").
 */
data class PowParams(val memKiB: Int, val iterations: Int, val bits: Int) {
    init { require(memKiB in MIN_MEM..MAX_MEM && iterations in 1..MAX_ITER && bits in 0..MAX_BITS) { "PoW parameters out of range" } }
    fun capability() = "$CAP:m=$memKiB:t=$iterations:bits=$bits"
    /** Expected sender time for a device that does one hash in [hashMs]. */
    fun expectedMillis(hashMs: Double) = (1L shl bits) * hashMs
    companion object {
        const val CAP = "pow-argon2id-v1"
        const val MIN_MEM = 8 * 1024; const val MAX_MEM = 64 * 1024; const val MAX_ITER = 4; const val MAX_BITS = 16
        /** Default: 16 MiB, t=1, 7 bits = 128 hashes on average (~5-10 s on a mid-range phone, see m4-results.md). */
        val DEFAULT = PowParams(16 * 1024, 1, 7)
        fun parse(caps: List<String>): PowParams? = caps.firstOrNull { it.startsWith("$CAP:") }?.let { c ->
            val kv = c.removePrefix("$CAP:").split(':').associate { it.substringBefore('=') to it.substringAfter('=').toInt() }
            PowParams(kv.getValue("m"), kv.getValue("t"), kv.getValue("bits"))
        }
    }
}

object Pow {
    /** Hard off. Must stay false. */
    const val ENABLED = false
    private val SALT = "pc-pow-salt-v1".toByteArray()
    fun challenge(recipient: PublicIdentity, sender: PublicIdentity, issuedAt: Long, requestDigest: ByteArray): ByteArray =
        Crypto.sha256(CanonicalWriter("pc-pow-v1").bytes(recipient.bytes).bytes(sender.bytes).u64(issuedAt).bytes(requestDigest).toByteArray())

    fun hash(p: PowParams, challenge: ByteArray, nonce: Long): ByteArray {
        val input = challenge + ByteArray(8) { i -> (nonce ushr (56 - 8 * i)).toByte() }
        return Crypto.argon2id(input, SALT, p.memKiB, p.iterations, 1, 32)
    }
    fun leadingZeroBits(h: ByteArray): Int { var n = 0; for (b in h) { val v = b.toInt() and 0xFF; if (v == 0) { n += 8; continue }; n += Integer.numberOfLeadingZeros(v) - 24; break }; return n }

    data class Proof(val nonce: Long, val tries: Long, val millis: Long)

    /** Sender side. When [ENABLED] is false this returns immediately with a dummy proof and does no hashing. */
    fun solve(p: PowParams, challenge: ByteArray, maxTries: Long = 1L shl (p.bits + 6), cancel: () -> Boolean = { false }, progress: (Long) -> Unit = {}): Proof? {
        if (!ENABLED) return Proof(0, 0, 0)
        val t0 = System.nanoTime(); var nonce = java.security.SecureRandom().nextLong() ushr 1
        for (i in 1..maxTries) {
            if (cancel()) return null
            if (leadingZeroBits(hash(p, challenge, nonce)) >= p.bits) return Proof(nonce, i, (System.nanoTime() - t0) / 1_000_000)
            nonce++; if (i % 8 == 0L) progress(i)
        }
        return null
    }
    fun verify(p: PowParams, challenge: ByteArray, nonce: Long) = if (!ENABLED) true else leadingZeroBits(hash(p, challenge, nonce)) >= p.bits
}

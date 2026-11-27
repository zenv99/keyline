package pc.identity

/**
 * Key rotation (spec m3 §5): "key-move" statement signed by BOTH the old key (authorises the move) and the new key
 * (proves possession). statement = canonical("pc-keymove-v1", old, new, seq, createdAt, reason).
 * Contacts who had verified the old key see "key rotated, signed by their old key" and must re-verify for Secure:
 * a stolen old key could also sign a move, so a signed move alone never restores `verified`.
 */
class KeyMove(val old: PublicIdentity, val new: PublicIdentity, val seq: Long, val createdAt: Long, val reason: String,
              val oldSig: ByteArray, val newSig: ByteArray) {
    fun statement() = statement(old, new, seq, createdAt, reason)
    fun encode(): ByteArray = CanonicalWriter("pc-keymove-env-v1").bytes(statement()).bytes(oldSig).bytes(newSig).toByteArray()
    fun verify(now: Long): Verdict = when {
        old == new -> Verdict.MALFORMED
        !old.verify(statement(), oldSig) || !new.verify(statement(), newSig) -> Verdict.BAD_SIGNATURE
        createdAt > now + Time.MAX_SKEW -> Verdict.NOT_YET_VALID
        else -> Verdict.VALID // a move doesn't expire; it is permanent history
    }
    companion object {
        val REASONS = setOf("scheduled", "device-change", "suspected-compromise")
        fun statement(o: PublicIdentity, n: PublicIdentity, seq: Long, t: Long, reason: String): ByteArray =
            CanonicalWriter("pc-keymove-v1").bytes(o.bytes).bytes(n.bytes).u64(seq).u64(t).str(reason).toByteArray()
        fun decode(b: ByteArray): KeyMove = CanonicalReader(b, "pc-keymove-env-v1").run {
            val st = bytes(); val os = bytes(); val ns = bytes(); end()
            CanonicalReader(st, "pc-keymove-v1").run { KeyMove(PublicIdentity(bytes()), PublicIdentity(bytes()), u64(), u64(), str(), os, ns).also { end() } }
        }
        /** Generates a new identity and the cross-signed move. Caller then republishes record, binding and heartbeat under the new key. */
        fun rotate(old: IdentityKeyPair, counter: SeqCounter, now: Long, reason: String = "scheduled"): Pair<IdentityKeyPair, KeyMove> {
            require(reason in REASONS)
            val nk = IdentityKeyPair.generate(); val seq = counter.next(now)
            val st = statement(old.publicKey, nk.publicKey, seq, now, reason)
            return nk to KeyMove(old.publicKey, nk.publicKey, seq, now, reason, old.sign(st), nk.sign(st))
        }
    }
}

/** Contact trust state as the badge sees it. */
data class ContactTrust(val key: PublicIdentity, val verified: Boolean, val keyChanged: Boolean, val rotatedFrom: PublicIdentity? = null, val method: VerifyMethod? = null)

object TrustRules {
    /** Apply a verified key-move to a stored contact. Unknown/unsigned key changes are handled by the caller as keyChanged=true. */
    fun applyMove(c: ContactTrust, m: KeyMove, now: Long): ContactTrust {
        require(m.verify(now) == Verdict.VALID && m.old == c.key) { "move doesn't apply to this contact" }
        return ContactTrust(m.new, verified = false, keyChanged = true, rotatedFrom = m.old)
    }
}

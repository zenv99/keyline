package pc.identity

/**
 * Cross-signed binding between the Ed25519 identity and a Nostr secp256k1 (BIP-340) key (spec §6).
 * statement = canonical("pc-bind-v1", ed25519Pub, nostrXOnlyPub, seq, createdAt, expiresAt)
 * edSig    = Ed25519(identity seed, statement)
 * nostrSig = BIP-340 Schnorr(nostr key, SHA-256(statement))
 * Both must verify, so neither key can be claimed by the other's owner alone.
 */
class KeyBinding(val identity: PublicIdentity, val nostrPub: ByteArray, val seq: Long, val createdAt: Long, val expiresAt: Long,
                 val edSig: ByteArray, val nostrSig: ByteArray) {
    fun statement(): ByteArray = statement(identity, nostrPub, seq, createdAt, expiresAt)
    fun encode(): ByteArray = CanonicalWriter("pc-bind-env-v1").bytes(statement()).bytes(edSig).bytes(nostrSig).toByteArray()
    fun digest(): ByteArray = Crypto.sha256(encode())

    fun verify(now: Long): Verdict = when {
        nostrPub.size != 32 || edSig.size != 64 || nostrSig.size != 64 -> Verdict.MALFORMED
        !identity.verify(statement(), edSig) -> Verdict.BAD_SIGNATURE
        !Crypto.schnorrVerify(nostrPub, Crypto.sha256(statement()), nostrSig) -> Verdict.BAD_SIGNATURE
        expiresAt <= createdAt -> Verdict.MALFORMED
        expiresAt - createdAt > Time.MAX_BINDING_LIFETIME -> Verdict.LIFETIME_TOO_LONG
        createdAt > now + Time.MAX_SKEW -> Verdict.NOT_YET_VALID
        now >= expiresAt -> Verdict.EXPIRED
        else -> Verdict.VALID
    }

    companion object {
        fun statement(id: PublicIdentity, nostrPub: ByteArray, seq: Long, created: Long, expires: Long): ByteArray =
            CanonicalWriter(RecordType.BINDING.domain).bytes(id.bytes).bytes(nostrPub).u64(seq).u64(created).u64(expires).toByteArray()

        fun create(id: IdentityKeyPair, nostrPriv: ByteArray, counter: SeqCounter, now: Long, lifetime: Long = 365 * Time.DAY): KeyBinding {
            require(lifetime in 1..Time.MAX_BINDING_LIFETIME)
            val npub = Crypto.secpXOnlyPublic(nostrPriv)
            val seq = counter.next(now)
            val st = statement(id.publicKey, npub, seq, now, now + lifetime)
            return KeyBinding(id.publicKey, npub, seq, now, now + lifetime, id.sign(st), Crypto.schnorrSign(nostrPriv, Crypto.sha256(st)))
        }

        fun decode(b: ByteArray): KeyBinding = CanonicalReader(b, "pc-bind-env-v1").run {
            val st = bytes(); val ed = bytes(); val ns = bytes(); end()
            CanonicalReader(st, RecordType.BINDING.domain).run {
                KeyBinding(PublicIdentity(bytes()), bytes(), u64(), u64(), u64(), ed, ns).also { end() }
            }
        }
    }
}

package pc.identity

/** Signed object types. Each type has its own signing domain (domain separation). */
enum class RecordType(val code: Int, val domain: String) {
    REACHABILITY(1, "pc-reach-v1"), HEARTBEAT(2, "pc-heartbeat-v1"), BINDING(3, "pc-bind-v1");
    companion object { fun of(c: Int) = entries.firstOrNull { it.code == c } ?: throw MalformedException("unknown record type $c") }
}

object Time { const val DAY = 86_400L; const val MAX_LIFETIME = 35 * DAY; const val HEARTBEAT_INTERVAL = 30 * DAY; const val MAX_SKEW = 300L
    const val MAX_BINDING_LIFETIME = 400 * DAY }

/** Reachability record: how to reach an identity (spec §5). */
data class ReachabilityRecord(
    val identity: PublicIdentity, val seq: Long, val createdAt: Long, val expiresAt: Long,
    val contactAddress: String, val onionAddress: String? = null, val capabilities: List<String> = emptyList(),
) {
    fun body(): ByteArray = CanonicalWriter(RecordType.REACHABILITY.domain).bytes(identity.bytes).u64(seq).u64(createdAt).u64(expiresAt)
        .str(contactAddress).opt(onionAddress).strList(capabilities).toByteArray()
    companion object {
        fun parse(b: ByteArray): ReachabilityRecord = CanonicalReader(b, RecordType.REACHABILITY.domain).run {
            ReachabilityRecord(PublicIdentity(bytes()), u64(), u64(), u64(), str(), opt(), strList()).also { end() }
        }
    }
}

/** Monthly liveness heartbeat (spec §7): refers to the record (and binding) it keeps alive. */
data class Heartbeat(
    val identity: PublicIdentity, val seq: Long, val issuedAt: Long, val expiresAt: Long,
    val recordDigest: ByteArray, val bindingDigest: ByteArray?,
) {
    fun body(): ByteArray = CanonicalWriter(RecordType.HEARTBEAT.domain).bytes(identity.bytes).u64(seq).u64(issuedAt).u64(expiresAt)
        .bytes(recordDigest).bytes(bindingDigest ?: ByteArray(0)).toByteArray()
    companion object {
        fun parse(b: ByteArray): Heartbeat = CanonicalReader(b, RecordType.HEARTBEAT.domain).run {
            val h = Heartbeat(PublicIdentity(bytes()), u64(), u64(), u64(), bytes(), bytes().let { if (it.isEmpty()) null else it }); end()
            if (h.recordDigest.size != 32 || (h.bindingDigest != null && h.bindingDigest.size != 32)) throw MalformedException("digest size"); h
        }
    }
}

/** Envelope = type || body || Ed25519 signature over body. */
class SignedEnvelope(val type: RecordType, val body: ByteArray, val signature: ByteArray) {
    fun encode(): ByteArray = CanonicalWriter("pc-env-v1").u8(type.code).bytes(body).bytes(signature).toByteArray()
    fun digest(): ByteArray = Crypto.sha256(encode())
    companion object {
        fun decode(b: ByteArray): SignedEnvelope = CanonicalReader(b, "pc-env-v1").run {
            SignedEnvelope(RecordType.of(u8()), bytes(), bytes()).also { end(); if (it.signature.size != 64) throw MalformedException("sig size") }
        }
        fun sign(key: IdentityKeyPair, type: RecordType, body: ByteArray) = SignedEnvelope(type, body, key.sign(body))
    }
}

/** Signer-side monotonic counter: seq = max(last + 1, now). Time-based floor keeps it monotonic even
 *  after restoring an old backup (which would otherwise reuse counters and look like equivocation). */
class SeqCounter(private var last: Long = 0) {
    @Synchronized fun next(now: Long): Long { last = maxOf(last + 1, now); return last }
    val current get() = last
}

class RecordFactory(private val key: IdentityKeyPair, private val counter: SeqCounter) {
    fun reachability(now: Long, contactAddress: String, onion: String? = null, caps: List<String> = emptyList(), lifetime: Long = Time.MAX_LIFETIME): SignedEnvelope {
        require(lifetime in 1..Time.MAX_LIFETIME)
        val r = ReachabilityRecord(key.publicKey, counter.next(now), now, now + lifetime, contactAddress, onion, caps)
        return SignedEnvelope.sign(key, RecordType.REACHABILITY, r.body())
    }
    fun heartbeat(now: Long, record: SignedEnvelope, binding: KeyBinding?): SignedEnvelope {
        val h = Heartbeat(key.publicKey, counter.next(now), now, now + Time.MAX_LIFETIME, record.digest(), binding?.digest())
        return SignedEnvelope.sign(key, RecordType.HEARTBEAT, h.body())
    }
}

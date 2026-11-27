package pc.identity

enum class Verdict { VALID, DUPLICATE, MALFORMED, BAD_SIGNATURE, WRONG_KEY, NOT_YET_VALID, EXPIRED, LIFETIME_TOO_LONG, REPLAY_OLD_SEQ, EQUIVOCATION }
data class Checked<T>(val verdict: Verdict, val value: T? = null) { val ok get() = verdict == Verdict.VALID || verdict == Verdict.DUPLICATE }

/** Verifier-side memory of the highest seq accepted per (identity, type), to reject rollbacks and detect equivocation. */
class SeqTracker {
    private val seen = HashMap<Pair<PublicIdentity, RecordType>, Pair<Long, ByteArray>>()
    @Synchronized fun check(id: PublicIdentity, t: RecordType, seq: Long, digest: ByteArray): Verdict {
        val prev = seen[id to t] ?: return Verdict.VALID
        return when {
            seq > prev.first -> Verdict.VALID
            seq == prev.first && digest.contentEquals(prev.second) -> Verdict.DUPLICATE
            seq == prev.first -> Verdict.EQUIVOCATION
            else -> Verdict.REPLAY_OLD_SEQ
        }
    }
    @Synchronized fun accept(id: PublicIdentity, t: RecordType, seq: Long, digest: ByteArray) {
        val prev = seen[id to t]; if (prev == null || seq > prev.first) seen[id to t] = seq to digest
    }
}

class Verifier(private val tracker: SeqTracker = SeqTracker()) {
    private fun timeCheck(created: Long, expires: Long, now: Long, maxLife: Long): Verdict? = when {
        expires <= created -> Verdict.MALFORMED
        expires - created > maxLife -> Verdict.LIFETIME_TOO_LONG
        created > now + Time.MAX_SKEW -> Verdict.NOT_YET_VALID
        now >= expires -> Verdict.EXPIRED
        else -> null
    }
    private fun envelope(bytes: ByteArray, t: RecordType): SignedEnvelope? = try { SignedEnvelope.decode(bytes).takeIf { it.type == t } } catch (e: Exception) { null }

    fun reachability(bytes: ByteArray, now: Long, expected: PublicIdentity? = null, commit: Boolean = true): Checked<ReachabilityRecord> {
        val env = envelope(bytes, RecordType.REACHABILITY) ?: return Checked(Verdict.MALFORMED)
        val r = try { ReachabilityRecord.parse(env.body) } catch (e: Exception) { return Checked(Verdict.MALFORMED) }
        return finish(env, r.identity, r.seq, r.createdAt, r.expiresAt, Time.MAX_LIFETIME, now, expected, commit, r)
    }

    fun heartbeat(bytes: ByteArray, now: Long, expected: PublicIdentity? = null, commit: Boolean = true): Checked<Heartbeat> {
        val env = envelope(bytes, RecordType.HEARTBEAT) ?: return Checked(Verdict.MALFORMED)
        val h = try { Heartbeat.parse(env.body) } catch (e: Exception) { return Checked(Verdict.MALFORMED) }
        return finish(env, h.identity, h.seq, h.issuedAt, h.expiresAt, Time.MAX_LIFETIME, now, expected, commit, h)
    }

    /** Record a reachability record as accepted (when the caller checked extra conditions after commit=false). */
    fun commit(env: SignedEnvelope, rec: ReachabilityRecord) = tracker.accept(rec.identity, env.type, rec.seq, env.digest())

    private fun <T> finish(env: SignedEnvelope, id: PublicIdentity, seq: Long, created: Long, expires: Long, maxLife: Long,
                           now: Long, expected: PublicIdentity?, commit: Boolean, v: T): Checked<T> {
        if (expected != null && expected != id) return Checked(Verdict.WRONG_KEY)
        if (!id.verify(env.body, env.signature)) return Checked(Verdict.BAD_SIGNATURE)
        timeCheck(created, expires, now, maxLife)?.let { return Checked(it) }
        val s = tracker.check(id, env.type, seq, env.digest())
        if (s == Verdict.VALID && commit) tracker.accept(id, env.type, seq, env.digest())
        return if (s == Verdict.VALID || s == Verdict.DUPLICATE) Checked(s, v) else Checked(s)
    }
}

enum class Liveness { ACTIVE, RENEW_DUE, INACTIVE }

object HeartbeatPolicy {
    /** Status of an identity given its latest verified heartbeat and the record being shown. */
    fun status(hb: Heartbeat?, recordEnvelope: SignedEnvelope?, now: Long): Liveness {
        if (hb == null || recordEnvelope == null) return Liveness.INACTIVE
        if (now >= hb.expiresAt || hb.issuedAt > now + Time.MAX_SKEW) return Liveness.INACTIVE
        if (!hb.recordDigest.contentEquals(recordEnvelope.digest())) return Liveness.INACTIVE // heartbeat is for a different record
        return if (now - hb.issuedAt >= Time.HEARTBEAT_INTERVAL) Liveness.RENEW_DUE else Liveness.ACTIVE
    }
    /** Owner side: when the app must re-sign (monthly). */
    fun nextDue(hb: Heartbeat) = hb.issuedAt + Time.HEARTBEAT_INTERVAL
}

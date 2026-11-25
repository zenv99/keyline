package pc.identity

import kotlin.test.*

class RecordsTest {
    private val now = 1_795_440_000L
    private val key = IdentityKeyPair.generate()
    private val counter = SeqCounter()
    private val f = RecordFactory(key, counter)
    private val addr = "simplex:/contact#/?v=2-7&smp=smp%3A%2F%2Fexample.onion%2Fq" // dummy, not a real address

    @Test fun record_sign_verify_roundtrip() {
        val env = f.reachability(now, addr, "abc.onion", listOf("voice-relay", "voice-onion"))
        val c = Verifier().reachability(env.encode(), now + 60)
        assertEquals(Verdict.VALID, c.verdict)
        assertEquals(addr, c.value!!.contactAddress); assertEquals(listOf("voice-relay", "voice-onion"), c.value!!.capabilities)
        assertEquals(now + Time.MAX_LIFETIME, c.value!!.expiresAt)
    }

    @Test fun tampering_any_byte_is_detected() {
        val bytes = f.reachability(now, addr).encode()
        for (i in bytes.indices) {
            val t = bytes.copyOf(); t[i] = (t[i].toInt() xor 0x01).toByte()
            val v = Verifier().reachability(t, now).verdict
            assertTrue(v == Verdict.MALFORMED || v == Verdict.BAD_SIGNATURE || v == Verdict.LIFETIME_TOO_LONG || v == Verdict.NOT_YET_VALID || v == Verdict.EXPIRED, "byte $i -> $v")
            assertNotEquals(Verdict.VALID, v)
        }
    }

    @Test fun expiry_boundaries() {
        val env = f.reachability(now, addr)
        assertEquals(Verdict.VALID, Verifier().reachability(env.encode(), now + Time.MAX_LIFETIME - 1).verdict)
        assertEquals(Verdict.EXPIRED, Verifier().reachability(env.encode(), now + Time.MAX_LIFETIME).verdict)
        assertEquals(Verdict.NOT_YET_VALID, Verifier().reachability(env.encode(), now - Time.MAX_SKEW - 1).verdict)
        assertEquals(Verdict.VALID, Verifier().reachability(env.encode(), now - Time.MAX_SKEW).verdict)
        assertFailsWith<IllegalArgumentException> { f.reachability(now, addr, lifetime = Time.MAX_LIFETIME + 1) }
    }

    @Test fun lifetime_over_35_days_rejected_even_if_signed() {
        val r = ReachabilityRecord(key.publicKey, counter.next(now), now, now + Time.MAX_LIFETIME + 1, addr)
        val env = SignedEnvelope.sign(key, RecordType.REACHABILITY, r.body())
        assertEquals(Verdict.LIFETIME_TOO_LONG, Verifier().reachability(env.encode(), now).verdict)
    }

    @Test fun monotonic_counter_replay_and_equivocation() {
        val v = Verifier()
        val old = f.reachability(now, addr); val new = f.reachability(now + 10, addr + "x")
        assertEquals(Verdict.VALID, v.reachability(new.encode(), now + 20).verdict)
        assertEquals(Verdict.DUPLICATE, v.reachability(new.encode(), now + 20).verdict)
        assertEquals(Verdict.REPLAY_OLD_SEQ, v.reachability(old.encode(), now + 20).verdict)
        val seqNew = ReachabilityRecord.parse(new.body).seq
        val fork = SignedEnvelope.sign(key, RecordType.REACHABILITY, ReachabilityRecord(key.publicKey, seqNew, now + 10, now + 1000, "other").body())
        assertEquals(Verdict.EQUIVOCATION, v.reachability(fork.encode(), now + 20).verdict)
    }

    @Test fun wrong_key_and_type_confusion() {
        val env = f.reachability(now, addr)
        assertEquals(Verdict.WRONG_KEY, Verifier().reachability(env.encode(), now, expected = IdentityKeyPair.generate().publicKey).verdict)
        // a signature made by another key over the same body fails
        val other = IdentityKeyPair.generate()
        assertEquals(Verdict.BAD_SIGNATURE, Verifier().reachability(SignedEnvelope(RecordType.REACHABILITY, env.body, other.sign(env.body)).encode(), now).verdict)
        // a heartbeat can't be passed off as a record (domain separation + type)
        val hb = f.heartbeat(now, env, null)
        assertEquals(Verdict.MALFORMED, Verifier().reachability(hb.encode(), now).verdict)
        assertEquals(Verdict.MALFORMED, Verifier().reachability(SignedEnvelope(RecordType.REACHABILITY, hb.body, hb.signature).encode(), now).verdict)
    }

    @Test fun heartbeat_lifecycle() {
        val rec = f.reachability(now, addr)
        val hbEnv = f.heartbeat(now, rec, null)
        val hb = Verifier().heartbeat(hbEnv.encode(), now).value!!
        assertEquals(now + 35 * Time.DAY, hb.expiresAt); assertEquals(now + 30 * Time.DAY, HeartbeatPolicy.nextDue(hb))
        assertEquals(Liveness.ACTIVE, HeartbeatPolicy.status(hb, rec, now + 29 * Time.DAY))
        assertEquals(Liveness.RENEW_DUE, HeartbeatPolicy.status(hb, rec, now + 30 * Time.DAY))
        assertEquals(Liveness.RENEW_DUE, HeartbeatPolicy.status(hb, rec, now + 35 * Time.DAY - 1))
        assertEquals(Liveness.INACTIVE, HeartbeatPolicy.status(hb, rec, now + 35 * Time.DAY))
        assertEquals(Liveness.INACTIVE, HeartbeatPolicy.status(null, rec, now))
        assertEquals(Liveness.INACTIVE, HeartbeatPolicy.status(hb, f.reachability(now + 5, "other"), now + 10)) // heartbeat for a different record
        assertEquals(Verdict.EXPIRED, Verifier().heartbeat(hbEnv.encode(), now + 35 * Time.DAY).verdict)
        // monthly renewal: new heartbeat, higher seq, accepted; old one now a replay
        val v = Verifier(); assertTrue(v.heartbeat(hbEnv.encode(), now + 1).ok)
        val renewed = f.heartbeat(now + 30 * Time.DAY, rec, null)
        assertEquals(Verdict.VALID, v.heartbeat(renewed.encode(), now + 30 * Time.DAY).verdict)
        assertEquals(Verdict.REPLAY_OLD_SEQ, v.heartbeat(hbEnv.encode(), now + 30 * Time.DAY).verdict)
    }

    @Test fun canonical_encoding_rejects_trailing_and_truncated() {
        val b = f.reachability(now, addr).encode()
        assertEquals(Verdict.MALFORMED, Verifier().reachability(b + byteArrayOf(0), now).verdict)
        assertEquals(Verdict.MALFORMED, Verifier().reachability(b.copyOf(b.size - 1), now).verdict)
        assertEquals(Verdict.MALFORMED, Verifier().reachability(ByteArray(0), now).verdict)
    }
}

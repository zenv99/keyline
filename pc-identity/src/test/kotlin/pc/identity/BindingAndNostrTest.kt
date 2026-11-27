package pc.identity

import kotlin.test.*

class BindingAndNostrTest {
    private val now = 1_795_440_000L
    private val key = IdentityKeyPair.generate()
    private val nostr = Crypto.newSecpKey()
    private val counter = SeqCounter()

    @Test fun binding_cross_signed() {
        val b = KeyBinding.create(key, nostr, counter, now)
        assertEquals(Verdict.VALID, b.verify(now))
        val d = KeyBinding.decode(b.encode()); assertEquals(Verdict.VALID, d.verify(now))
        assertContentEquals(Crypto.secpXOnlyPublic(nostr), d.nostrPub)
        // swap in another Nostr key: Ed25519 sig no longer covers it
        val other = Crypto.secpXOnlyPublic(Crypto.newSecpKey())
        assertEquals(Verdict.BAD_SIGNATURE, KeyBinding(b.identity, other, b.seq, b.createdAt, b.expiresAt, b.edSig, b.nostrSig).verify(now))
        // an attacker with only the Ed25519 key can't bind a Nostr key they don't hold
        val st = KeyBinding.statement(key.publicKey, other, 9, now, now + 10)
        assertEquals(Verdict.BAD_SIGNATURE, KeyBinding(key.publicKey, other, 9, now, now + 10, key.sign(st), b.nostrSig).verify(now))
        // an attacker with only a Nostr key can't claim someone's identity
        val victim = IdentityKeyPair.generate().publicKey; val evil = Crypto.newSecpKey(); val evilPub = Crypto.secpXOnlyPublic(evil)
        val st2 = KeyBinding.statement(victim, evilPub, 1, now, now + 10)
        assertEquals(Verdict.BAD_SIGNATURE, KeyBinding(victim, evilPub, 1, now, now + 10, key.sign(st2), Crypto.schnorrSign(evil, Crypto.sha256(st2))).verify(now))
        assertEquals(Verdict.EXPIRED, b.verify(now + 365 * Time.DAY))
    }

    @Test fun nostr_event_id_escaping() {
        val s = NostrEvent.serializeForId("ab", 1, 1, listOf(listOf("t", "a\"b")), "line1\nline2\\ é 😀")
        assertEquals("[0,\"ab\",1,1,[[\"t\",\"a\\\"b\"]],\"line1\\nline2\\\\ é 😀\"]", s)
    }

    @Test fun reachability_event_end_to_end() {
        val rec = RecordFactory(key, counter).reachability(now, "simplex:/contact#/?v=2&smp=test")
        val bind = KeyBinding.create(key, nostr, counter, now)
        val hint = NumberFormat.shortHint(key.publicKey)
        val ev = ReachabilityEvents.reachabilityEvent(nostr, rec, bind, hint, now)
        assertTrue(ev.verifyNostr())
        val parsed = NostrEvent.parse(ev.toJson())
        assertEquals(ev, parsed)
        val r = ReachabilityEvents.verifyReachability(parsed, Verifier(), now + 5, expected = key.publicKey)
        assertEquals(Verdict.VALID, r.verdict); assertEquals("simplex:/contact#/?v=2&smp=test", r.value!!.record.contactAddress)

        // wrong expected identity (user scanned someone else's QR)
        assertEquals(Verdict.WRONG_KEY, ReachabilityEvents.verifyReachability(parsed, Verifier(), now, expected = IdentityKeyPair.generate().publicKey).verdict)
        // tampered content -> Nostr id mismatch
        assertEquals(Verdict.BAD_SIGNATURE, ReachabilityEvents.verifyReachability(parsed.copy(content = parsed.content.dropLast(1) + (if (parsed.content.last() == 'A') "B" else "A")), Verifier(), now).verdict)
        // a valid event re-signed by a different (unbound) Nostr key is rejected
        val thief = Crypto.newSecpKey()
        val stolen = NostrEvent.sign(thief, now, ev.kind, ev.tags, ev.content)
        assertEquals(Verdict.WRONG_KEY, ReachabilityEvents.verifyReachability(stolen, Verifier(), now).verdict)
        // squatting someone's hint with your own valid record
        val squatter = IdentityKeyPair.generate(); val sq = Crypto.newSecpKey(); val sc = SeqCounter()
        val sqEv = ReachabilityEvents.reachabilityEvent(sq, RecordFactory(squatter, sc).reachability(now, "evil"), KeyBinding.create(squatter, sq, sc, now), hint, now)
        assertEquals(Verdict.WRONG_KEY, ReachabilityEvents.verifyReachability(sqEv, Verifier(), now).verdict)
        // expired
        assertEquals(Verdict.EXPIRED, ReachabilityEvents.verifyReachability(parsed, Verifier(), now + 36 * Time.DAY).verdict)
    }

    @Test fun heartbeat_event_signs() {
        val rec = RecordFactory(key, counter).reachability(now, "x")
        val bind = KeyBinding.create(key, nostr, counter, now)
        val hb = RecordFactory(key, counter).heartbeat(now, rec, bind)
        val ev = ReachabilityEvents.heartbeatEvent(nostr, hb, bind, NumberFormat.shortHint(key.publicKey), now)
        assertTrue(ev.verifyNostr()); assertEquals((now + 35 * Time.DAY).toString(), ev.tag("expiration"))
        assertEquals(Verdict.VALID, Verifier().heartbeat(ev.content.unb64url(), now).verdict)
    }

    @Test fun export_kotlin_event_for_nostr_tools() {
        val ev = NostrEvent.sign(nostr, now, NostrEvent.KIND_APP_DATA, listOf(listOf("d", "x"), listOf("t", "q \" b \\ n \n")), "héllo 😀\n\\ \"q\"")
        assertTrue(ev.verifyNostr())
        java.io.File("build/kotlin-event.json").writeText(ev.toJson())
    }

    /** Interop: an event signed by nostr-tools (JS, the most used Nostr library) must verify here.
     *  Fixture generated locally by interop/make-fixture.mjs (no network, no relays). */
    @Test fun nostr_tools_interop_fixture() {
        val f = javaClass.getResource("/nostr-tools-fixture.json")!!
        val ev = NostrEvent.parse(f.readText())
        assertTrue(ev.verifyNostr(), "nostr-tools event must verify")
        assertFalse(ev.copy(content = ev.content + " ").verifyNostr(), "tampered nostr-tools event must fail")
    }
}

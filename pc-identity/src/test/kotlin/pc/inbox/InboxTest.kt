package pc.inbox

import pc.identity.*
import kotlin.test.*

class InboxTest {
    private var now = 1_795_440_000L
    private val easy = PowParams(8 * 1024, 1, 4)
    private val me = IdentityKeyPair.generate()

    private fun req(from: IdentityKeyPair = IdentityKeyPair.generate(), p: PowParams = easy, to: PublicIdentity = me.publicKey, name: String = "Ana", t: Long = now) =
        ContactRequest.create(from, to, p, name, "hi, it's Ana from the climbing gym", "simplex:/contact#x", t)!!.first

    @Test fun pow_is_disabled_and_legacy_hash_helpers_still_work() {
        assertFalse(Pow.ENABLED)
        val c = Pow.challenge(me.publicKey, IdentityKeyPair.generate().publicKey, now, ByteArray(32))
        val t0 = System.nanoTime()
        val p = Pow.solve(easy, c)!!
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 200) // no-op: no hashing
        assertEquals(0L, p.nonce); assertEquals(0L, p.tries)
        assertTrue(Pow.verify(easy, c, 0)) // always true while disabled
        assertTrue(Pow.verify(easy, c, 123456789L))
        // leftover helpers still compute (not used for first contact)
        assertEquals(0, Pow.leadingZeroBits(byteArrayOf(0x80.toByte()))); assertEquals(9, Pow.leadingZeroBits(byteArrayOf(0, 0x40)))
        assertEquals(easy, PowParams.parse(listOf("voice-relay", easy.capability())))
        assertFailsWith<IllegalArgumentException> { PowParams(1024, 1, 7) }   // too little memory
        assertFailsWith<IllegalArgumentException> { PowParams(16 * 1024, 1, 30) } // absurd difficulty refused (protects senders)
        assertEquals(128 * 50.0, PowParams.DEFAULT.expectedMillis(50.0))
    }

    @Test fun request_checks() {
        val s = IdentityKeyPair.generate(); val r = req(s)
        assertEquals(ContactRequest.Check.OK, ContactRequest.decode(r.encode()).verify(me.publicKey, easy, now))
        assertEquals(ContactRequest.Check.WRONG_RECIPIENT, r.verify(IdentityKeyPair.generate().publicKey, easy, now))
        // difficulty / nonce are ignored while Pow.ENABLED is false; a valid signature still passes
        assertEquals(ContactRequest.Check.OK, r.verify(me.publicKey, PowParams(8 * 1024, 1, 6), now))
        assertEquals(ContactRequest.Check.TOO_OLD, r.verify(me.publicKey, easy, now + 3 * Time.DAY))
        assertEquals(ContactRequest.Check.FROM_FUTURE, r.verify(me.publicKey, easy, now - 3600))
        // tamper: change the note -> signature fails
        val t = ContactRequest(r.sender, r.recipient, r.displayName, "send me money", r.contactAddress, r.issuedAt, r.powCapability, r.powNonce, r.sig)
        assertEquals(ContactRequest.Check.BAD_SIGNATURE, t.verify(me.publicKey, easy, now))
        // a signed request with any nonce is accepted while PoW is disabled
        val n = 1L
        val sig = s.sign(CanonicalWriter("pc-request-sig-v1").bytes(r.statement()).u64(n).toByteArray())
        val unsignedPow = ContactRequest(r.sender, r.recipient, r.displayName, r.note, r.contactAddress, r.issuedAt, r.powCapability, n, sig)
        assertEquals(ContactRequest.Check.OK, unsignedPow.verify(me.publicKey, easy, now))
        // a proof for one recipient can't be replayed to another
        val other = IdentityKeyPair.generate()
        val moved = ContactRequest(r.sender, other.publicKey, r.displayName, r.note, r.contactAddress, r.issuedAt, r.powCapability, r.powNonce, r.sig)
        assertEquals(ContactRequest.Check.BAD_SIGNATURE, moved.verify(other.publicKey, easy, now))
        assertEquals(ContactRequest.Check.MALFORMED, req(name = "\u0007bell").verify(me.publicKey, easy, now))
    }

    @Test fun inbox_accept_block_report_and_rate_limits() {
        val inbox = RequestInbox(easy, RateLimits(perSenderMax = 2, globalMax = 5), me.publicKey) { now }
        val ana = IdentityKeyPair.generate(); val r1 = req(ana)
        assertEquals(RequestInbox.Outcome.ADDED, inbox.receive(r1.encode()).outcome)
        assertEquals(RequestInbox.Outcome.DUPLICATE, inbox.receive(r1.encode()).outcome)
        assertEquals(RequestInbox.Outcome.ADDED, inbox.receive(req(ana, name = "Ana B").encode()).outcome) // newer request replaces
        assertEquals(RequestInbox.Outcome.RATE_LIMITED, inbox.receive(req(ana, name = "Ana C").encode()).outcome) // 3rd in 24 h
        now += Time.DAY + 1
        assertEquals(RequestInbox.Outcome.ADDED, inbox.receive(req(ana, name = "Ana D", t = now).encode()).outcome) // window passed
        assertEquals(1, inbox.pending().size)
        // global limit
        val many = List(5) { req(t = now) }; val out = many.map { inbox.receive(it.encode()).outcome }
        assertEquals(RequestInbox.Outcome.RATE_LIMITED, out.last()); assertEquals(4, out.count { it == RequestInbox.Outcome.ADDED })
        // accept / block / report
        assertNotNull(inbox.accept(ana.publicKey)); assertEquals(RequestInbox.Outcome.ALREADY_CONTACT, inbox.receive(req(ana, name = "x", t = now).encode()).outcome)
        val spam = many[0].sender; inbox.block(spam)
        assertEquals(RequestInbox.Outcome.DROPPED_BLOCKED, inbox.receive(many[0].encode()).outcome)
        val creep = many[1].sender; inbox.report(creep, "harassment"); assertEquals(1, inbox.reports.size); assertTrue(creep in inbox.blocked)
        assertEquals(RequestInbox.State.REPORTED, inbox.all().first { it.request.sender == creep }.state)
        // invalid requests count against the sender's limit (cheap checks first) but never enter the inbox
        assertEquals(RequestInbox.Outcome.REJECTED, RequestInbox(easy, me = me.publicKey) { now }.receive(req(to = IdentityKeyPair.generate().publicKey).encode()).outcome)
        // persistence round trip
        val back = RequestInbox.decode(inbox.encode(), me.publicKey) { now }
        assertEquals(inbox.all().map { it.request.sender to it.state }, back.all().map { it.request.sender to it.state })
        assertEquals(inbox.blocked, back.blocked); assertEquals(1, back.reports.size); assertEquals(easy, back.params)
    }

    @Test fun invite_is_single_use_by_default_110() {
        val inbox = RequestInbox(PowParams.DEFAULT, me = me.publicKey) { now }
        val inv = Invite.create(me, now); assertEquals(1, inv.maxUses)
        val parsed = Invite.parseText(inv.toText())!!.second!!
        assertEquals(RequestInbox.Outcome.ACCEPTED_INVITED, inbox.receive(ContactRequest.createInvited(IdentityKeyPair.generate(), parsed, "B", "", "x", now).encode()).outcome)
        assertEquals(ContactRequest.Check.BAD_INVITE, inbox.receive(ContactRequest.createInvited(IdentityKeyPair.generate(), parsed, "C", "", "x", now).encode()).check)
    }

    @Test fun invited_contacts_stay_friction_free_strangers_need_no_pow() {
        val inbox = RequestInbox(PowParams.DEFAULT, me = me.publicKey) { now }
        val inv = Invite.create(me, now, maxUses = 2)
        val (id, parsed) = Invite.parseText(inv.toText())!!; assertEquals(me.publicKey, id)
        val friend = IdentityKeyPair.generate(); val t0 = System.nanoTime()
        val r = ContactRequest.createInvited(friend, parsed!!, "Mike", "", "simplex:/contact#m", now)
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 200) // invite path does no extra work
        assertEquals(RequestInbox.Outcome.ACCEPTED_INVITED, inbox.receive(r.encode()).outcome); assertTrue(friend.publicKey in inbox.contacts)
        assertEquals(RequestInbox.Outcome.ACCEPTED_INVITED, inbox.receive(ContactRequest.createInvited(IdentityKeyPair.generate(), parsed, "B", "", "x", now).encode()).outcome)
        assertEquals(ContactRequest.Check.BAD_INVITE, inbox.receive(ContactRequest.createInvited(IdentityKeyPair.generate(), parsed, "C", "", "x", now).encode()).check) // uses exhausted
        // stranger without invite and without a proof is accepted into the inbox (PoW withdrawn)
        val s = IdentityKeyPair.generate(); val st = ContactRequest.statement(s.publicKey, me.publicKey, "Spam", "", "x", now, PowParams.DEFAULT.capability())
        val noPow = ContactRequest(s.publicKey, me.publicKey, "Spam", "", "x", now, PowParams.DEFAULT.capability(), 1, s.sign(CanonicalWriter("pc-request-sig-v1").bytes(st).u64(1).toByteArray()))
        assertEquals(RequestInbox.Outcome.ADDED, inbox.receive(noPow.encode()).outcome)
        // someone else's invite, expired invite, forged invite
        val other = IdentityKeyPair.generate()
        assertEquals(ContactRequest.Check.WRONG_RECIPIENT, ContactRequest.createInvited(friend, Invite.create(other, now), "x", "", "x", now).verify(me.publicKey, PowParams.DEFAULT, now))
        assertEquals(ContactRequest.Check.BAD_INVITE, ContactRequest.createInvited(friend, Invite.create(me, now, lifetime = 10), "x", "", "x", now + 20).verify(me.publicKey, PowParams.DEFAULT, now + 20))
        val forged = Invite(me.publicKey, ByteArray(16), now + 100, 5, ByteArray(64))
        assertEquals(ContactRequest.Check.BAD_INVITE, ContactRequest.createInvited(friend, forged, "x", "", "x", now).verify(me.publicKey, PowParams.DEFAULT, now))
        assertEquals(2, RequestInbox.decode(inbox.encode(), me.publicKey) { now }.inviteUses.values.single())
    }
}

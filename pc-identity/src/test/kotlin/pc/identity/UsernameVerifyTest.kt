package pc.identity

import kotlin.test.*

class UsernameVerifyTest {
    private val now = 1_795_440_000L

    @Test fun username_rules_ascii_only() {
        assertEquals(Username.Check.Ok("zen.357"), Username.check("@Zen.357"))
        for (bad in listOf("zеn.357" /* Cyrillic е */, "zen 357", "ze", "9zen", "zen..357", "zen.", "zen_", "a".repeat(21), "ｚｅｎ", "zen\u200b357", "zén", "admin", "Supp0rt", "r00t"))
            assertTrue(Username.check(bad) is Username.Check.Bad, bad)
        // lookalikes share a skeleton
        val sk = Username.skeleton("zen.357")
        for (l in listOf("zen_357", "zen357", "2en.357", "zeen.357", "zen.35t")) assertEquals(sk, Username.skeleton(l), l)
        assertEquals(Username.skeleton("modern"), Username.skeleton("rnodern"))
        assertNotEquals(sk, Username.skeleton("ben.357"))
    }

    @Test fun claims_first_come_contested_pins_lookalikes() {
        val a = IdentityKeyPair.generate(); val b = IdentityKeyPair.generate(); val c = IdentityKeyPair.generate()
        val ca = UsernameClaim.create(a, "zen.357", SeqCounter(), now - 100)
        assertEquals(Verdict.VALID, ca.verify(now)); assertEquals(Verdict.VALID, UsernameClaim.decode(ca.encode()).verify(now))
        assertEquals(Verdict.BAD_SIGNATURE, UsernameClaim(b.publicKey, ca.username, ca.seq, ca.firstClaimedAt, ca.createdAt, ca.expiresAt, ca.sig).verify(now))
        assertEquals(Verdict.EXPIRED, ca.verify(now + Time.MAX_LIFETIME))
        var r = UsernameResolver.resolve("@zen.357", listOf(ca), now)
        assertEquals(UsernameResolver.Status.UNIQUE, r.status)
        // squatter claims the same name: CONTESTED, all shown, earliest first (hint only)
        val cb = UsernameClaim.create(b, "zen.357", SeqCounter(), now)
        r = UsernameResolver.resolve("zen.357", listOf(cb, ca), now, pinned = a.publicKey)
        assertEquals(UsernameResolver.Status.CONTESTED, r.status); assertEquals(listOf(a.publicKey, b.publicKey), r.claimants.map { it.identity })
        assertFalse(r.pinChanged); assertEquals(a.publicKey, r.winner!!.identity); assertEquals(1, r.ignoredCount) // earliest owns it; later claim ignored but warned
        // pinned key gone, another key holds it -> pinChanged
        assertTrue(UsernameResolver.resolve("zen.357", listOf(cb), now, pinned = a.publicKey).pinChanged)
        assertFalse(UsernameResolver.resolve("zen.357", listOf(ca), now, pinned = a.publicKey).pinChanged)
        // renewal keeps firstClaimedAt; a key's newest claim is its only name
        val ca2 = UsernameClaim.create(a, "zen.357", SeqCounter(ca.seq), now, previous = ca); assertEquals(ca.firstClaimedAt, ca2.firstClaimedAt)
        val aOther = UsernameClaim.create(a, "zen.other", SeqCounter(ca2.seq), now + 1)
        assertEquals(UsernameResolver.Status.NOT_FOUND, UsernameResolver.resolve("zen.357", listOf(ca2, aOther), now + 2).status)
        // lookalike
        val cc = UsernameClaim.create(c, "zen_357", SeqCounter(), now)
        assertEquals(listOf("zen_357"), UsernameResolver.resolve("zen.357", listOf(ca), now, lookalikeClaims = listOf(cc)).lookalikes)
    }

    @Test fun tofu_observations() {
        val a = IdentityKeyPair.generate(); val pin = ContactTrust(a.publicKey, verified = false, keyChanged = false)
        assertEquals(Tofu.Observation.FIRST_USE, Tofu.observe(null, a.publicKey, now = now))
        assertEquals(Tofu.Observation.SAME_KEY, Tofu.observe(pin, a.publicKey, now = now))
        val (nk, mv) = KeyMove.rotate(a, SeqCounter(), now)
        assertEquals(Tofu.Observation.KEY_ROTATED, Tofu.observe(pin, nk.publicKey, mv, now + 1))
        assertEquals(Tofu.Observation.KEY_CHANGED, Tofu.observe(pin, nk.publicKey, null, now + 1))
        assertEquals(Tofu.Observation.KEY_CHANGED, Tofu.observe(pin, IdentityKeyPair.generate().publicKey, mv, now + 1)) // move for another key doesn't help
    }

    @Test fun safety_qr_payload_roundtrip() {
        val a = IdentityKeyPair.generate().publicKey; val b = IdentityKeyPair.generate().publicKey; val m = IdentityKeyPair.generate().publicKey
        assertEquals(SafetyQr.Result.MATCH, SafetyQr.check(SafetyCode.qrPayload(b, a), me = a, expected = b))
        assertEquals(SafetyQr.Result.MISMATCH, SafetyQr.check(SafetyCode.qrPayload(m, a), me = a, expected = b))
        assertEquals(SafetyQr.Result.INVALID, SafetyQr.check("pcqr1:garbage", me = a, expected = b))
        assertEquals(SafetyQr.Result.MISMATCH, SafetyQr.check(SafetyCode.qrPayload(b, m), me = a, expected = b)) // they have a wrong key for me
    }
}

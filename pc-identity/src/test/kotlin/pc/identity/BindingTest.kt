package pc.identity

import kotlin.test.*

class BindingTest {
    private val now = 1_795_440_000L
    private val key = IdentityKeyPair.generate()
    private val nostr = Crypto.newSecpKey()
    private val counter = SeqCounter()

    @Test fun binding_cross_signed() {
        val b = KeyBinding.create(key, nostr, counter, now)
        assertEquals(Verdict.VALID, b.verify(now))
        val d = KeyBinding.decode(b.encode()); assertEquals(Verdict.VALID, d.verify(now))
        assertContentEquals(Crypto.secpXOnlyPublic(nostr), d.nostrPub)
        // swap in another key: Ed25519 sig no longer covers it
        val other = Crypto.secpXOnlyPublic(Crypto.newSecpKey())
        assertEquals(Verdict.BAD_SIGNATURE, KeyBinding(b.identity, other, b.seq, b.createdAt, b.expiresAt, b.edSig, b.nostrSig).verify(now))
        // an attacker with only the Ed25519 key can't bind a secp key they don't hold
        val st = KeyBinding.statement(key.publicKey, other, 9, now, now + 10)
        assertEquals(Verdict.BAD_SIGNATURE, KeyBinding(key.publicKey, other, 9, now, now + 10, key.sign(st), b.nostrSig).verify(now))
        // an attacker with only a secp key can't claim someone's identity
        val victim = IdentityKeyPair.generate().publicKey; val evil = Crypto.newSecpKey(); val evilPub = Crypto.secpXOnlyPublic(evil)
        val st2 = KeyBinding.statement(victim, evilPub, 1, now, now + 10)
        assertEquals(Verdict.BAD_SIGNATURE, KeyBinding(victim, evilPub, 1, now, now + 10, key.sign(st2), Crypto.schnorrSign(evil, Crypto.sha256(st2))).verify(now))
        assertEquals(Verdict.EXPIRED, b.verify(now + 365 * Time.DAY))
    }
}

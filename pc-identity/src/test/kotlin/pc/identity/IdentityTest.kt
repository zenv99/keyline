package pc.identity

import kotlin.test.*

class IdentityTest {
    private val now = 1_795_440_000L // 2026-11-23 UTC-ish, fixed for determinism

    @Test fun keygen_sign_verify_and_seed_roundtrip() {
        val k = IdentityKeyPair.generate()
        val sig = k.sign("hello".toByteArray())
        assertTrue(k.publicKey.verify("hello".toByteArray(), sig))
        assertFalse(k.publicKey.verify("hellO".toByteArray(), sig))
        assertEquals(k.publicKey, IdentityKeyPair.fromSeed(k.exportSeed()).publicKey)
        assertNotEquals(k.publicKey, IdentityKeyPair.generate().publicKey)
    }

    @Test fun full_number_roundtrip_and_errors() {
        val id = IdentityKeyPair.generate().publicKey
        val n = id.fullNumber
        assertTrue(n.startsWith("pc1")); assertEquals(62, n.length)
        assertEquals(id, NumberFormat.parseFullNumber(n))
        assertEquals(id, NumberFormat.parseFullNumber(n.uppercase()))
        // every single-character substitution is rejected (Bech32m checksum)
        val cs = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        for (i in 3 until n.length) { val c = cs[(cs.indexOf(n[i]) + 7) % 32]; val bad = n.substring(0, i) + c + n.substring(i + 1)
            assertFailsWith<MalformedException> { NumberFormat.parseFullNumber(bad) } }
        assertFailsWith<MalformedException> { NumberFormat.parseFullNumber(Bech32m.encode("xx", Bech32m.convertBits(IntArray(33) { 1 }, 8, 5, true))) }
        assertFailsWith<MalformedException> { NumberFormat.parseFullNumber(Bech32m.encode("pc", Bech32m.convertBits(IntArray(33) { if (it == 0) 2 else 0 }, 8, 5, true))) }
    }

    @Test fun known_answer_number_and_hint() {
        val id = IdentityKeyPair.fromSeed("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60".unhex()).publicKey
        val n = id.fullNumber; val h = NumberFormat.shortHint(id)
        println("KAT full=$n hint=${NumberFormat.displayHint(h)} safety=${SafetyCode.fingerprint(id)}")
        // Pinned known answers (spec v1). Changing any format parameter must change these deliberately.
        assertEquals("pc1q8t44xqps2cs4d74f0ld8jtyquaqactj70d2vge94upp568hqag352uh99r", n)
        assertEquals("6498221542879223", h)
        assertEquals("788673767157982538902887874446", SafetyCode.fingerprint(id))
        assertEquals(n, NumberFormat.fullNumber(NumberFormat.parseFullNumber(n)))
        assertEquals(h, NumberFormat.shortHint(id)) // deterministic
        assertTrue(Damm.isValid(h)); assertEquals(16, h.length)
    }

    @Test fun hint_checksum_catches_typos() {
        val h = NumberFormat.shortHint(IdentityKeyPair.generate().publicKey)
        assertEquals(h, NumberFormat.parseHint(NumberFormat.displayHint(h)))
        for (i in h.indices) for (d in '0'..'9') if (d != h[i]) {
            val bad = h.substring(0, i) + d + h.substring(i + 1)
            assertFailsWith<MalformedException>("single digit $i") { NumberFormat.parseHint(bad) } }
        for (i in 0 until h.length - 1) if (h[i] != h[i + 1]) {
            val bad = h.substring(0, i) + h[i + 1] + h[i] + h.substring(i + 2)
            assertFailsWith<MalformedException>("transposition $i") { NumberFormat.parseHint(bad) } }
        assertFailsWith<MalformedException> { NumberFormat.parseHint("123") }
    }

    @Test fun safety_code_symmetric_and_distinct() {
        val a = IdentityKeyPair.generate().publicKey; val b = IdentityKeyPair.generate().publicKey; val c = IdentityKeyPair.generate().publicKey
        assertEquals(SafetyCode.forPair(a, b), SafetyCode.forPair(b, a))
        assertEquals(60, SafetyCode.forPair(a, b).length)
        assertNotEquals(SafetyCode.forPair(a, b), SafetyCode.forPair(a, c))
        assertEquals(SafetyCode.qrPayload(a, b), SafetyCode.qrPayload(b, a))
        assertEquals(3, SafetyCode.display(SafetyCode.forPair(a, b)).lines().size)
    }

    @Test fun seq_counter_monotonic_even_after_restore() {
        val c = SeqCounter(); val s1 = c.next(now); val s2 = c.next(now); assertTrue(s2 > s1)
        val restored = SeqCounter(s1 - 100) // stale backup
        assertTrue(restored.next(now + 10) > s2)
    }
}

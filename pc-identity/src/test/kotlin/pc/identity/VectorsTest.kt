package pc.identity

import kotlin.test.*

/** Known-answer tests from the standards, proving we wired the audited libraries correctly. */
class VectorsTest {
    @Test fun rfc8032_ed25519_test1() {
        val seed = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60".unhex()
        assertEquals("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", Crypto.ed25519PublicFromSeed(seed).hex())
        val sig = Crypto.ed25519Sign(seed, ByteArray(0))
        assertEquals("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b", sig.hex())
        assertTrue(Crypto.ed25519Verify(Crypto.ed25519PublicFromSeed(seed), ByteArray(0), sig))
    }

    @Test fun bip340_official_vectors() {
        val lines = javaClass.getResource("/bip340-test-vectors.csv")!!.readText().lines().drop(1).filter { it.isNotBlank() }
        var checked = 0
        for (l in lines) {
            val c = l.split(",")
            val (idx, sk, pk, aux, msg, sig, result) = Seven(c)
            val m = msg.unhex(); if (m.size != 32) continue // libsecp256k1-kmp API takes 32-byte messages; variable-length vectors skipped
            if (sk.isNotEmpty()) {
                assertEquals(pk.lowercase(), Crypto.secpXOnlyPublic(sk.unhex()).hex(), "pk vector $idx")
                assertEquals(sig.lowercase(), Crypto.schnorrSign(sk.unhex(), m, aux.unhex()).hex(), "sig vector $idx")
            }
            assertEquals(result == "TRUE", Crypto.schnorrVerify(pk.unhex(), m, sig.unhex()), "verify vector $idx")
            checked++
        }
        assertTrue(checked >= 15, "checked $checked vectors")
    }
    private data class Seven(val a: String, val b: String, val c: String, val d: String, val e: String, val f: String, val g: String) {
        constructor(l: List<String>) : this(l[0], l[1], l[2], l[3], l[4], l[5], l[6])
    }

    @Test fun bip350_valid_and_invalid() {
        for (v in listOf("A1LQFN3A", "a1lqfn3a", "an83characterlonghumanreadablepartthatcontainsthetheexcludedcharactersbioandnumber11sg7hg6",
                "abcdef1l7aum6echk45nj3s0wdvt2fg8x9yrzpqzd3ryx", "11llllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllludsr8",
                "split1checkupstagehandshakeupstreamerranterredcaperredlc445v", "?1v759aa"))
            Bech32m.decode(v)
        for (bad in listOf("an84characterslonghumanreadablepartthatcontainsthetheexcludedcharactersbioandnumber11558rfn",
                "qyrz8wqd2c9m", "1qyrz8wqd2c9m", "y1b0jsk6g", "lt1igcx5c0", "in1muywd", "mm1crxm3i", "au1s5cgom",
                "M1VUXWEZ", "16plkw9", "1p2gdwpf", "a1lqfn3q" /* bech32 (not m) style tamper */))
            assertFailsWith<MalformedException>(bad) { Bech32m.decode(bad) }
    }

    @Test fun damm_known_value() { assertEquals(4, Damm.checkDigit("572")); assertTrue(Damm.isValid("5724")); assertFalse(Damm.isValid("5274")) }

    @Test fun argon2id_rfc9106_style_sanity() {
        // Deterministic and parameter-sensitive (full RFC 9106 vectors use secret/ad inputs not exposed here).
        val a = Crypto.argon2id("p".toByteArray(), "saltsalt".toByteArray(), 1024, 2, 1, 16)
        assertContentEquals(a, Crypto.argon2id("p".toByteArray(), "saltsalt".toByteArray(), 1024, 2, 1, 16))
        assertFalse(a.contentEquals(Crypto.argon2id("p".toByteArray(), "saltsalt".toByteArray(), 1024, 3, 1, 16)))
    }
}

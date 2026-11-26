package pc.license

import org.junit.jupiter.api.Test
import pc.license.PremiumLicense.Result
import pc.license.PremiumLicense.Tier
import java.util.Base64
import kotlin.test.*

class PremiumLicenseTest {
    private val seed = ByteArray(32) { (it * 7 + 1).toByte() }
    private val pub = PremiumLicense.publicKeyOf(seed)
    private val now = 1_795_500_000L // 2026-11-24

    @Test fun lifetime_founder_roundtrip_and_status() {
        val k = PremiumLicense.mint(seed, Tier.FOUNDER, 0)
        assertTrue(k.startsWith("KL-PLUS-")); assertTrue(k.length < 130, "short enough to paste: ${k.length}")
        val r = assertIs<Result.Valid>(PremiumLicense.verify(k, now, pub))
        assertEquals(Tier.FOUNDER, r.license.tier); assertTrue(r.license.lifetime)
        assertEquals("Founder (Lifetime)", r.license.status(now))
        assertIs<Result.Valid>(PremiumLicense.verify(k, Long.MAX_VALUE / 2, pub)) // never expires
    }

    @Test fun key_id_is_signed_and_shown() {
        val k = PremiumLicense.mint(seed, Tier.FOUNDER, 0, keyId = "founder-01")
        val r = assertIs<Result.Valid>(PremiumLicense.verify(k, now, pub))
        assertEquals("founder-01", r.license.keyId); assertEquals("Founder (Lifetime) · key founder-01", r.license.statusWithId(now))
        // changing the id breaks the signature
        val raw = Base64.getUrlDecoder().decode(k.removePrefix("KL-PLUS-")); val t = raw.copyOf().also { it[23 + 4] = '2'.code.toByte() }
        assertIs<Result.Invalid>(PremiumLicense.verify("KL-PLUS-" + Base64.getUrlEncoder().withoutPadding().encodeToString(t), now, pub))
        assertFailsWith<IllegalArgumentException> { PremiumLicense.mint(seed, Tier.PLUS, 0, keyId = "demo 01") }
        assertFailsWith<IllegalArgumentException> { PremiumLicense.mint(seed, Tier.PLUS, 0, keyId = "x".repeat(33)) }
        assertTrue(k.length < 140, "still short: ${k.length}")
    }

    @Test fun timed_key_expires() {
        val exp = now + 30 * 86_400
        val k = PremiumLicense.mint(seed, Tier.PLUS, exp)
        assertEquals("Plus (until 2026-12-24)", assertIs<Result.Valid>(PremiumLicense.verify(k, now, pub)).license.status(now))
        assertIs<Result.Expired>(PremiumLicense.verify(k, exp, pub))
        assertIs<Result.Valid>(PremiumLicense.verify(PremiumLicense.mint(seed, Tier.FREE, exp), now, pub))
    }

    @Test fun whitespace_from_chat_apps_is_ignored_and_nonces_differ() {
        val k = PremiumLicense.mint(seed, Tier.FOUNDER, 0)
        assertIs<Result.Valid>(PremiumLicense.verify("  " + k.chunked(20).joinToString("\n") + " \n", now, pub))
        assertNotEquals(k, PremiumLicense.mint(seed, Tier.FOUNDER, 0))
    }

    @Test fun forged_tampered_or_wrong_key_fails_closed() {
        val k = PremiumLicense.mint(seed, Tier.PLUS, now + 86_400)
        val raw = Base64.getUrlDecoder().decode(k.removePrefix("KL-PLUS-"))
        // flip tier PLUS -> FOUNDER and expiry -> lifetime without re-signing
        val t = raw.copyOf().also { it[1] = 2; for (i in 2 until 10) it[i] = 0 }
        assertIs<Result.Invalid>(PremiumLicense.verify("KL-PLUS-" + Base64.getUrlEncoder().withoutPadding().encodeToString(t), now, pub))
        val other = ByteArray(32) { 9 }
        assertIs<Result.Invalid>(PremiumLicense.verify(PremiumLicense.mint(other, Tier.FOUNDER, 0), now, pub))
        assertIs<Result.Invalid>(PremiumLicense.verify(k.dropLast(3), now, pub))
        assertIs<Result.Invalid>(PremiumLicense.verify("KL-PRO-abc", now, pub))
        assertIs<Result.Invalid>(PremiumLicense.verify("KL-PLUS-!!!", now, pub))
        // a key minted for a different (test) master never verifies against the built-in master key
        assertIs<Result.Invalid>(PremiumLicense.verify(k, now))
    }
}

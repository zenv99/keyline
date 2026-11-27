package pc.security

import kotlin.test.*

class BadgeEngineTest {
    private val bools = listOf(null, true, false)

    /** Every combination of inputs (incl. unknowns and anomalies), checked against the invariants. */
    @Test fun exhaustive_never_overclaims() {
        var n = 0; var secure = 0
        val anomalySets = listOf(emptySet<Anomaly>()) + Anomaly.entries.map { setOf(it) } + listOf(Anomaly.entries.toSet())
        for (t in listOf<Transport?>(null) + Transport.entries) for (e in bools) for (tor in bools) for (ice in bools) for (v in bools) for (kc in bools)
            for (rot in listOf(false, true)) for (ms in listOf(0L, 2999L, 3000L, 60_000L)) for (an in anomalySets) {
                val i = CallSecurityInputs(t, e, tor, ice, v, kc, rot, ms, an); val r = BadgeEngine.evaluate(i); n++
                val anomaly = an.isNotEmpty() || kc == true || (t == Transport.ONION_DIRECT && e == false)
                val allGood = t == Transport.ONION_DIRECT && e == true && tor == true && ice == false && kc == false && an.isEmpty() // no manual verification needed
                if (r.state == BadgeState.SECURE) { secure++; assertTrue(allGood, "overclaim: $i") }
                if (allGood) assertEquals(BadgeState.SECURE, r.state, "$i")
                if (t == Transport.PSTN) { assertEquals(BadgeState.NOT_SECURE, r.state); assertTrue(r.banner.isEmpty()) }
                else if (anomaly) { assertEquals(BadgeState.NOT_SECURE, r.state, "anomaly must be red: $i"); assertTrue(r.banner.isNotEmpty()); assertEquals("Warning", BadgeEngine.Copy.badgeLabel(r)) }
                else assertTrue(r.banner.isEmpty(), "no banner when nothing is wrong: $i")
                if (r.state == BadgeState.CHECKING) assertTrue(ms < BadgeEngine.CHECKING_MAX_MS)
                if (ms >= BadgeEngine.CHECKING_MAX_MS) assertNotEquals(BadgeState.CHECKING, r.state)
                if (r.state == BadgeState.PARTIAL) assertTrue(r.reasons.isNotEmpty())
                if (t == Transport.RELAY && r.state == BadgeState.PARTIAL) assertTrue(Reason.RELAY_SEES_IP in r.reasons)
                r.reasons.forEach { assertTrue(BadgeEngine.Copy.reason(it, "Mike").isNotBlank()) }
            }
        assertEquals(5 * 3 * 3 * 3 * 3 * 3 * 2 * 4 * anomalySets.size, n)
        assertTrue(secure > 0)
    }

    @Test fun mvp_turn_path_is_partial_without_banner() {
        val r = BadgeEngine.evaluate(CallSecurityInputs(Transport.RELAY, true, null, true, false, false, millisSinceStart = 5000))
        assertEquals(BadgeState.PARTIAL, r.state); assertEquals(listOf(Reason.RELAY_SEES_IP), r.reasons); assertTrue(r.banner.isEmpty())
    }

    @Test fun verification_is_informational_only_and_key_change_is_red() {
        for (v in listOf(null, true, false)) assertEquals(BadgeState.SECURE, BadgeEngine.evaluate(CallSecurityInputs(Transport.ONION_DIRECT, true, true, false, v, false, millisSinceStart = 5000)).state)
        val k = BadgeEngine.evaluate(CallSecurityInputs(Transport.ONION_DIRECT, true, true, false, true, true, millisSinceStart = 0))
        assertEquals(BadgeState.NOT_SECURE, k.state); assertEquals(listOf(Anomaly.KEY_CHANGED), k.banner) // immediate, even during checking, even if QR-verified
        assertEquals("Warning: Mike's security key changed. Could be a new phone or interception. Don't share anything sensitive until you confirm.", BadgeEngine.Copy.banner(Anomaly.KEY_CHANGED, "Mike"))
        val d = BadgeEngine.evaluate(CallSecurityInputs(Transport.RELAY, true, null, true, false, false, millisSinceStart = 5000, anomalies = setOf(Anomaly.DOWNGRADE)))
        assertEquals(BadgeState.NOT_SECURE, d.state); assertEquals(listOf(Anomaly.DOWNGRADE), d.banner)
    }

    @Test fun alert_copy_never_claims_certainty() {
        for (a in Anomaly.entries) { val t = BadgeEngine.Copy.banner(a, "Mike"); assertFalse(t.contains("intercepted", ignoreCase = true), t); assertTrue(t.startsWith("Warning:"), t) }
    }

    @Test fun onion_first_policy_and_one_sentence() {
        assertEquals(CallPathPolicy.Path.ONION, CallPathPolicy.choose(true, 1800).path)
        assertEquals(CallPathPolicy.Path.ONION, CallPathPolicy.choose(true, 5_000).path) // 6 s budget (was 4 s)
        val slow = CallPathPolicy.choose(true, 6001); assertEquals(CallPathPolicy.Path.RELAY, slow.path); assertTrue(slow.fellBack)
        assertEquals(CallPathPolicy.Path.RELAY, CallPathPolicy.choose(true, null).path); assertEquals(CallPathPolicy.Path.RELAY, CallPathPolicy.choose(false, null).path)
        assertEquals(Anomaly.DOWNGRADE, CallPathPolicy.midCallChange(CallPathPolicy.Path.ONION, CallPathPolicy.Path.RELAY))
        assertNull(CallPathPolicy.midCallChange(CallPathPolicy.Path.RELAY, CallPathPolicy.Path.RELAY))
        val fb = BadgeEngine.evaluate(CallSecurityInputs(Transport.RELAY, true, null, true, null, false, onionFellBack = true, millisSinceStart = 5000))
        assertEquals(BadgeState.PARTIAL, fb.state); assertTrue(fb.banner.isEmpty()) // automatic fallback at start: amber, no red
        assertTrue(BadgeEngine.Copy.sentence(fb, "Mike").contains("Tor couldn't connect"))
        val sec = BadgeEngine.evaluate(CallSecurityInputs(Transport.ONION_DIRECT, true, true, false, null, false, millisSinceStart = 5000))
        assertEquals("Private: encrypted end to end and routed through Tor.", BadgeEngine.Copy.sentence(sec, "Mike"))
        // every state yields exactly one non-blank sentence
        for (t in listOf<Transport?>(null) + Transport.entries) for (kc in listOf(null, true, false)) {
            val r = BadgeEngine.evaluate(CallSecurityInputs(t, true, true, false, null, kc, millisSinceStart = 5000))
            assertTrue(BadgeEngine.Copy.sentence(r, "Mike").isNotBlank())
        }
    }

    @Test fun fixed_colors() {
        assertEquals(0xFF6DD58C, BadgeEngine.Colors.dark[BadgeState.SECURE]); assertEquals(0xFFBA1A1A, BadgeEngine.Colors.light[BadgeState.NOT_SECURE])
        assertEquals(4, BadgeEngine.Colors.dark.size); assertEquals(4, BadgeEngine.Colors.light.size)
    }
}

package pc.voice

import org.junit.jupiter.api.Test
import pc.security.*
import kotlin.test.*

/** Keyline 1.0.5: Tor ON = Tor-only calls, fail-closed (never the relay, never a direct path). */
class TorOnlyCallTest {
    @Test fun policy_never_picks_relay_when_tor_only() {
        assertEquals(CallPathPolicy.Path.ONION, CallPathPolicy.choose(true, 25_000, torOnly = true).path) // slow but private is fine
        for ((avail, ms) in listOf(true to null, false to null, true to TorOnlyCallPolicy.DIAL_BUDGET_MS + 1, false to 1_000L)) {
            val d = CallPathPolicy.choose(avail, ms, torOnly = true)
            assertEquals(CallPathPolicy.Path.NONE, d.path); assertFalse(d.fellBack)
        }
        // Tor off keeps the old onion-first-then-relay behaviour
        assertEquals(CallPathPolicy.Path.RELAY, CallPathPolicy.choose(true, null).path)
    }

    @Test fun state_ends_instead_of_relay() {
        val a = PrivateCallState(torOnly = true); a.onionResult(null)
        assertEquals(PrivateCallState.Phase.ENDED, a.phase); assertTrue(a.torFailed); assertFalse(a.fellBack)
        val b = PrivateCallState(torOnly = true); b.onionUnavailable("tor not ready")
        assertEquals(PrivateCallState.Phase.ENDED, b.phase); assertTrue(b.torFailed)
        val c = PrivateCallState(torOnly = true); c.onionResult(12_000); assertEquals(PrivateCallState.Phase.ONION, c.phase)
        c.streamDropped("eof"); assertEquals(PrivateCallState.Phase.RECONNECTING_ONION, c.phase)
        assertEquals(TorOnlyCallPolicy.RECONNECT_BUDGET_MS, c.reconnectBudgetMs)
        c.reconnectResult(false); assertEquals(PrivateCallState.Phase.ENDED, c.phase); assertTrue(c.torFailed); assertFalse(c.downgraded)
        val off = PrivateCallState(); off.onionResult(null); assertEquals(PrivateCallState.Phase.RELAY, off.phase)
    }

    @Test fun badge_says_connecting_over_tor_for_the_whole_setup() {
        val st = PrivateCallState(torOnly = true)
        for (ms in listOf(0L, 2_000L, 10_000L, 45_000L)) {
            val r = BadgeEngine.evaluate(st.inputs(keyChanged = false, millis = ms))
            assertEquals(BadgeState.CHECKING, r.state)
            assertEquals("Connecting over Tor…", BadgeEngine.Copy.badgeLabel(r)); assertEquals("Connecting over Tor…", BadgeEngine.Copy.sentence(r, "Ana"))
        }
        // anomalies still win
        assertEquals(BadgeState.NOT_SECURE, BadgeEngine.evaluate(st.inputs(keyChanged = true, millis = 1_000)).state)
        // not Tor only: old behaviour (Not secure after the checking window)
        assertEquals(BadgeState.NOT_SECURE, BadgeEngine.evaluate(PrivateCallState().inputs(false, 10_000)).state)
    }

    /** Fake Tor: first upload after [firstMs], one more every [stepMs]. */
    private class FakeTor(val firstMs: Long?, val stepMs: Long = 300) : OnionControl {
        val t0 = System.nanoTime(); var purges = 0
        private fun el() = (System.nanoTime() - t0) / 1_000_000
        override fun addOnion(virtualPort: Int, localPort: Int) = "a".repeat(56) + ".onion"
        override fun awaitPublished(onion: String, timeoutMs: Long): Long? {
            val f = firstMs ?: run { Thread.sleep(timeoutMs); return null }
            val wait = f - el(); if (wait > timeoutMs) { Thread.sleep(timeoutMs); return null }
            if (wait > 0) Thread.sleep(wait); return wait.coerceAtLeast(0)
        }
        override fun uploadCount(onion: String) = firstMs?.let { f -> if (el() < f) 0 else (1 + (el() - f) / stepMs).toInt() } ?: 0
        override fun delOnion(onion: String) {}
        override fun purgeHsClientState() { purges++ }
    }

    @Test fun publish_wait_waits_for_several_uploads_and_refuses_without_any() {
        OnionHost(FakeTor(firstMs = 200, stepMs = 300)).use { h ->
            val ms = h.awaitPublishedTorOnly(timeoutMs = 5_000, minUploads = 4, settleMs = 2_500)!!
            assertTrue(ms in 1_000..2_000, "waited $ms ms") // 4th upload at ~1100 ms
        }
        OnionHost(FakeTor(firstMs = 100, stepMs = 10_000)).use { h ->
            val ms = h.awaitPublishedTorOnly(timeoutMs = 5_000, minUploads = 4, settleMs = 500)!!
            assertTrue(ms in 550..1_200, "settle bound, waited $ms ms")
        }
        OnionHost(FakeTor(firstMs = null)).use { h -> assertNull(h.awaitPublishedTorOnly(timeoutMs = 600)) } // never send the offer
    }

    @Test fun tor_only_dial_purges_hs_state_between_windows() {
        val tor = FakeTor(firstMs = 0)
        val dead = java.net.ServerSocket(0).use { it.localPort } // nothing listens: every SOCKS connect fails fast
        val offer = OnionOffer.create("b".repeat(56) + ".onion", 443)
        val (s, ms, windows) = TorOnlyDial.dial(offer, "127.0.0.1", dead, object : VoiceSession.Listener {}, tor,
            budgetMs = 1_200, attemptMs = 400, retryMs = 100)
        assertNull(s); assertTrue(ms >= 1_200); assertEquals(3, windows); assertEquals(2, tor.purges)
    }

    @Test fun sheet_lists_every_reason_and_names_the_relay() {
        val r = BadgeEngine.evaluate(CallSecurityInputs(Transport.RELAY, e2eConfirmed = false, keyChanged = false, millisSinceStart = 9_000, onionFellBack = true))
        assertEquals(listOf(Reason.ONION_FALLBACK, Reason.RELAY_SEES_IP, Reason.E2E_LAYER_OFF), r.reasons)
        val lines = BadgeEngine.Copy.reasonLines(r, "Ana")
        assertEquals(3, lines.size) // the sentence is a different text from each reason line, so all three are listed
        assertTrue(lines.all { it.isNotBlank() })
        assertTrue(BadgeEngine.Copy.sentence(r, "Ana").contains("SimpleX Chat relay (third party)"))
        assertTrue(lines.any { it.contains("SimpleX Chat relay (third party)") })
        // nothing in badge copy says "our relay" or "third-party relay" any more
        for (re in Reason.entries) assertFalse(BadgeEngine.Copy.reason(re, "Ana").contains("our relay") || BadgeEngine.Copy.reason(re, "Ana").contains("third-party relay"))
    }

    @Test fun custom_relay_servers_say_a_relay() {
        val r = BadgeEngine.evaluate(CallSecurityInputs(Transport.RELAY, e2eConfirmed = true, keyChanged = false, millisSinceStart = 9_000, onionFellBack = true))
        try {
            BadgeEngine.Copy.customRelayServers = true
            val all = listOf(BadgeEngine.Copy.sentence(r, "Ana")) + BadgeEngine.Copy.reasonLines(r, "Ana")
            assertEquals("Encrypted end to end. Tor couldn't connect, so a relay carries this call and can see your IP address.", all[0])
            assertTrue(all.none { it.contains("SimpleX") }, all.toString())
            assertTrue(BadgeEngine.Copy.reason(Reason.RELAY_SEES_IP, "Ana").startsWith("Your audio is encrypted, but the relay can see"))
        } finally { BadgeEngine.Copy.customRelayServers = false }
        assertTrue(BadgeEngine.Copy.sentence(r, "Ana").contains("a SimpleX Chat relay (third party)"))
    }

    @Test fun faster_call_adds_peer_sees_ip_even_on_a_relay() {
        val base = CallSecurityInputs(Transport.RELAY, e2eConfirmed = true, keyChanged = false, millisSinceStart = 9_000)
        assertEquals(listOf(Reason.RELAY_SEES_IP), BadgeEngine.evaluate(base).reasons)
        val fast = BadgeEngine.evaluate(base.copy(ipSharedWithPeer = true))
        assertEquals(BadgeState.PARTIAL, fast.state)
        assertEquals(listOf(Reason.RELAY_SEES_IP, Reason.PEER_SEES_IP), fast.reasons)
        assertTrue(BadgeEngine.Copy.reasonLines(fast, "Ana").contains("Your audio is encrypted, but Ana's device can see your IP address."))
        assertTrue(fast.banner.isEmpty()) // a user choice, not an anomaly: no red banner
    }
}

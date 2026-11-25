package pc.discovery

import pc.identity.*
import kotlin.test.*
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Round trips against the PUBLIC Nostr relays the app uses. Publishes throwaway names ("kltest" + random digits) with a
 * 10-minute lifetime, so nothing lingers. Skipped unless PC_LIVE_PUBLIC_RELAYS=1 (never runs in normal test runs).
 */
class LiveUsernameConflictIT {
    private val on = System.getenv("PC_LIVE_PUBLIC_RELAYS") == "1"
    private val urls = listOf("wss://nos.lol", "wss://relay.primal.net", "wss://offchain.pub", "wss://relay.damus.io")
    private fun now() = System.currentTimeMillis() / 1000
    private val life = 600L

    private class Who { val key = IdentityKeyPair.generate(); val nostr = Crypto.newSecpKey(); val counter = SeqCounter() }
    private fun claimEv(w: Who, name: String, at: Long): NostrEvent {
        val bind = KeyBinding.create(w.key, w.nostr, w.counter, at, lifetime = life)
        return Directory.usernameEvent(w.nostr, UsernameClaim.create(w.key, name, w.counter, at, lifetime = life), bind, at)
    }
    private fun <T> withRelays(f: (List<RelayClient>) -> T): T {
        val rs = urls.mapNotNull { u -> runCatching { RelayClient(u, timeoutMs = 15_000) }.getOrNull() }
        try { return f(rs) } finally { rs.forEach { runCatching { it.close() } } }
    }

    @Test fun publish_then_search_finds_it() {
        assumeTrue(on, "live public relays only (PC_LIVE_PUBLIC_RELAYS=1)")
        val name = "kltest" + (100000..999999).random()
        withRelays { rs ->
            val me = Who(); val ev = claimEv(me, name, now())
            val acks = rs.count { runCatching { it.publish(ev).accepted }.getOrDefault(false) }
            println("RESULT live publish @$name acks=$acks/${rs.size}")
            assertTrue(acks >= 2, "at least 2 public relays must accept the claim")
            val r = Directory(rs).lookupUsername("@" + name.uppercase(), now())
            assertEquals(me.key.publicKey, r.winner!!.identity); assertEquals(0, r.ignoredCount)
        }
    }

    @Test fun two_keys_same_name_earliest_wins_on_live_relays() {
        assumeTrue(on, "live public relays only (PC_LIVE_PUBLIC_RELAYS=1)")
        val name = "kltest" + (100000..999999).random()
        withRelays { rs ->
            val first = Who(); val second = Who(); val t = now()
            val a = claimEv(first, name, t); val b = claimEv(second, name, t + 2)
            val ackA = rs.count { runCatching { it.publish(a).accepted }.getOrDefault(false) }
            val ackB = rs.count { runCatching { it.publish(b).accepted }.getOrDefault(false) }
            println("RESULT live conflict @$name acksFirst=$ackA acksSecond=$ackB")
            assertTrue(ackA >= 2 && ackB >= 2)
            val r = Directory(rs).lookupUsername(name, now() + 3)
            assertEquals(first.key.publicKey, r.winner!!.identity, "earliest valid claim owns the name")
            assertEquals(1, r.ignoredCount, "the later claim is ignored but counted for the 'verify by QR' warning")
            // A phone that pinned the second key is warned, never re-pointed.
            assertTrue(Directory(rs).lookupUsername(name, now() + 3, pinned = second.key.publicKey).pinChanged)
        }
    }
}

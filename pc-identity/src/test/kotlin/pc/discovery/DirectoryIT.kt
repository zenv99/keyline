package pc.discovery

import pc.identity.*
import kotlin.test.*
import org.junit.jupiter.api.Assumptions.assumeTrue

/** Integration tests against LOCAL relays only (inside netns m1test). Skipped unless PC_RELAY_URL is set. */
class DirectoryIT {
    private val urlA = System.getenv("PC_RELAY_URL"); private val urlB = System.getenv("PC_RELAY_URL_B")
    private val onion = System.getenv("PC_ONION_RELAY_URL"); private val socks = System.getenv("PC_SOCKS_PORT")?.toInt()
    private fun now() = System.currentTimeMillis() / 1000
    private val tag = "it" + System.nanoTime()

    class Person(val hints: HintScheme) {
        val key = IdentityKeyPair.generate(); val nostr = Crypto.newSecpKey(); val counter = SeqCounter()
        val bind = KeyBinding.create(key, nostr, counter, System.currentTimeMillis() / 1000)
        val hint get() = hints.hint(key.publicKey)
        fun reach(now: Long, addr: String, c: SeqCounter = counter, life: Long = Time.MAX_LIFETIME) =
            ReachabilityEvents.reachabilityEvent(nostr, RecordFactory(key, c).reachability(now, addr, lifetime = life), bind, hint, now)
        fun hb(now: Long, recEv: NostrEvent): NostrEvent {
            val rec = SignedEnvelope.decode(java.util.Base64.getUrlDecoder().decode(recEv.content))
            return ReachabilityEvents.heartbeatEvent(nostr, RecordFactory(key, counter).heartbeat(now, rec, bind), bind, hint, now)
        }
    }

    // A random 1-digit test scheme so that every identity in this run collides (v1 hints are 16 digits, Argon2id).
    private val weak: HintScheme = run { val b = (System.nanoTime() % 9 + 1).toString() + (System.nanoTime() / 7 % 10); val h = b + Damm.checkDigit(b); HintScheme { h } }

    @Test fun publish_query_v1_hint_and_full_number() {
        assumeTrue(urlA != null)
        RelayClient(urlA!!).use { r ->
            val p = Person(HINT_V1); val ev = p.reach(now(), "simplex:/contact#$tag")
            assertTrue(r.publish(ev).accepted); assertTrue(r.publish(p.hb(now(), ev)).accepted)
            val dir = Directory(listOf(r))
            val res = dir.lookupByHint(NumberFormat.displayHint(p.hint), now())
            assertEquals(1, res.matches.size); val m = res.matches[0]
            assertEquals(p.key.publicKey, m.identity); assertEquals("simplex:/contact#$tag", m.record.contactAddress); assertEquals(Liveness.ACTIVE, m.liveness)
            assertEquals(m.identity, dir.lookupByNumber(p.key.publicKey.fullNumber, now())!!.identity)
            println("RESULT v1 lookup ok: ${NumberFormat.displayHint(p.hint)} -> ${m.identity.fullNumber}")
        }
    }

    @Test fun hint_collisions_show_all_matches_and_squatting_rejected() {
        assumeTrue(urlA != null)
        RelayClient(urlA!!).use { r ->
            val people = List(3) { Person(weak) }
            people.forEach { assertTrue(r.publish(it.reach(now(), "addr-$tag-${it.hashCode()}")).accepted) }
            // squatter: valid record for a real key, but filed under a hint that isn't that key's hint
            val sq = Person(weak); val ev = ReachabilityEvents.reachabilityEvent(sq.nostr, RecordFactory(sq.key, sq.counter).reachability(now(), "evil"), sq.bind, people[0].hint, now())
            r.publish(ev)
            val res = Directory(listOf(r), HINT_V1).lookupByHint(people[0].hint, now())
            assertEquals(0, res.matches.size, "under v1 scheme the weak-hint records are squats") // all rejected, none shown
            val res2 = Directory(listOf(r), weak).lookupByHint(people[0].hint, now())
            assertTrue(res2.matches.map { it.identity }.containsAll(people.map { it.key.publicKey } + sq.key.publicKey))
            println("RESULT collision: hint ${people[0].hint} -> ${res2.matches.size} matches, v1-scheme rejects=${res.rejected}")
        }
    }

    @Test fun expiry_client_side_and_relay_nip40() {
        assumeTrue(urlA != null)
        RelayClient(urlA!!).use { r ->
            val p = Person(HINT_V1); assertTrue(r.publish(p.reach(now(), "exp-$tag")).accepted)
            val later = now() + Time.MAX_LIFETIME + Time.DAY
            val res = Directory(listOf(r)).lookupByHint(p.hint, later)
            assertTrue(res.matches.isEmpty()); assertEquals(listOf(p.key.publicKey), res.expired); assertEquals(1, res.rejected[Verdict.EXPIRED])
            // relay-side NIP-40: a 2 s record should disappear from the relay
            val q = Person(HINT_V1); val pr = r.publish(q.reach(now(), "short-$tag", life = 2)); Thread.sleep(4000)
            val after = r.query(kotlinx.serialization.json.buildJsonObject { put("#d", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("pc-reach:" + q.hint)) }) })
            println("RESULT nip40: publish accepted=${pr.accepted} '${pr.message}', served after expiry=${after.size}")
        }
    }

    @Test fun equivocation_stale_and_heartbeat_across_two_relays() {
        assumeTrue(urlA != null && urlB != null)
        RelayClient(urlA!!).use { a -> RelayClient(urlB!!).use { b ->
            val p = Person(HINT_V1); val t = now()
            val c2 = SeqCounter(); val e1 = p.reach(t, "A-$tag", SeqCounter()); val e2 = p.reach(t, "B-$tag", c2)
            assertTrue(a.publish(e1).accepted); assertTrue(b.publish(e2).accepted)
            val res = Directory(listOf(a, b)).lookupByHint(p.hint, t)
            assertEquals(1, res.matches.size); assertTrue(Flag.EQUIVOCATION in res.matches[0].flags); assertEquals(2, res.matches[0].relaysSeen)
            // stale: device has seen a newer record (relay A), relay B serves an older one only
            val q = Person(HINT_V1); val old = q.reach(t - 10, "old-$tag"); val new = q.reach(t, "new-$tag")
            b.publish(old); a.publish(new); a.publish(q.hb(t, new))
            val mem = SeqTracker()
            val first = Directory(listOf(a), memory = mem).lookupByHint(q.hint, t).matches.single()
            assertEquals("new-$tag", first.record.contactAddress); assertEquals(Liveness.ACTIVE, first.liveness)
            val second = Directory(listOf(b), memory = mem).lookupByHint(q.hint, t).matches.single()
            assertTrue(Flag.STALE_RECORD_SERVED in second.flags); assertEquals(Liveness.INACTIVE, second.liveness)
            println("RESULT equivocation flags=${res.matches[0].flags}; stale flags=${second.flags} liveness(no hb)=${second.liveness}")
        } }
    }

    @Test fun key_move_published_and_found() {
        assumeTrue(urlA != null)
        RelayClient(urlA!!).use { r ->
            val p = Person(HINT_V1); r.publish(p.reach(now(), "pre-$tag"))
            val (nk, move) = KeyMove.rotate(p.key, p.counter, now())
            assertTrue(r.publish(Directory.keyMoveEvent(p.nostr, move, p.hint, now())).accepted)
            val m = Directory(listOf(r)).lookupByHint(p.hint, now()).matches.single()
            assertTrue(Flag.KEY_MOVED in m.flags); assertEquals(nk.publicKey, m.movedTo)
        }
    }

    @Test fun onion_directory_via_private_tor() {
        assumeTrue(onion != null && socks != null)
        val t0 = System.nanoTime()
        RelayClient(onion!!, socksPort = socks, timeoutMs = 120_000).use { r ->
            val p = Person(HINT_V1); val t1 = System.nanoTime()
            assertTrue(r.publish(p.reach(now(), "onion-$tag")).accepted)
            val t2 = System.nanoTime()
            val m = Directory(listOf(r)).lookupByHint(p.hint, now()).matches.single()
            val t3 = System.nanoTime()
            assertEquals("onion-$tag", m.record.contactAddress)
            println("RESULT onion: connect=${(t1 - t0) / 1_000_000}ms publish=${(t2 - t1) / 1_000_000}ms lookup=${(t3 - t2) / 1_000_000}ms")
        }
    }
}

class UsernameIT {
    private val url = System.getenv("PC_RELAY_URL")
    @Test fun username_publish_contest_lookalike() {
        assumeTrue(url != null)
        val now = System.currentTimeMillis() / 1000; val name = "ada" + (now % 100000)
        RelayClient(url!!).use { r ->
            val a = DirectoryIT.Person(HINT_V1); val b = DirectoryIT.Person(HINT_V1); val c = DirectoryIT.Person(HINT_V1)
            val ca = UsernameClaim.create(a.key, name, a.counter, now - 5)
            assertTrue(r.publish(Directory.usernameEvent(a.nostr, ca, a.bind, now)).accepted)
            val dir = Directory(listOf(r))
            val r1 = dir.lookupUsername("@" + name.uppercase(), now)
            assertEquals(UsernameResolver.Status.UNIQUE, r1.status); assertEquals(a.key.publicKey, r1.claimants.single().identity)
            // squatter + lookalike
            r.publish(Directory.usernameEvent(b.nostr, UsernameClaim.create(b.key, name, b.counter, now), b.bind, now))
            r.publish(Directory.usernameEvent(c.nostr, UsernameClaim.create(c.key, name.replaceFirst("ada", "aada"), c.counter, now), c.bind, now))
            val r2 = dir.lookupUsername(name, now, pinned = a.key.publicKey)
            assertEquals(UsernameResolver.Status.CONTESTED, r2.status); assertEquals(a.key.publicKey, r2.claimants.first().identity); assertTrue(r2.pinChanged)
            assertEquals(listOf(name.replaceFirst("ada", "aada")), r2.lookalikes)
            println("RESULT username: unique=${r1.status} then ${r2.status} claimants=${r2.claimants.size} lookalikes=${r2.lookalikes}")
        }
    }
}

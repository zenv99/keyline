package pc.discovery

import kotlinx.serialization.json.*
import pc.discovery.KeylineSearch.Result
import pc.identity.*
import kotlin.test.*

/**
 * Search-to-connect: @username / Keyline ID / full key search over simulated relays (event lists, NIP-01 filter matching,
 * no network). Every record is built with the existing signers and checked by the existing verifiers.
 */
class KeylineSearchTest {
    private val now = 1_795_440_000L
    private val link = "simplex:/contact#/?v=2-7&smp=smp%3A%2F%2Fexample%2Fa"

    private inner class Person(name: String?) {
        val key = IdentityKeyPair.generate(); val nostr = Crypto.newSecpKey(); val counter = SeqCounter()
        val bind = KeyBinding.create(key, nostr, counter, now - 1000)
        val hint = fakeHint(key.publicKey)
        val claim = name?.let { UsernameClaim.create(key, it, counter, now - 500) }
        fun nameEv() = Directory.usernameEvent(nostr, claim!!, bind, now - 500)
        fun reachEv(contact: String = link, at: Long = now - 400, lifetime: Long = Time.MAX_LIFETIME) =
            ReachabilityEvents.reachabilityEvent(nostr, RecordFactory(key, counter).reachability(at, contact, lifetime = lifetime), bind, hint, at)
    }

    // Deterministic fake Keyline IDs (the real one is Argon2id, 64 MiB): 15 digits from the key + Damm check digit.
    private fun fakeHint(id: PublicIdentity): String {
        val body = id.bytes.take(8).joinToString("") { (it.toInt() and 0xFF).toString().padStart(3, '0') }.take(15)
        return body + Damm.checkDigit(body)
    }

    /** A relay pool: matches kinds, #d, #t and authors like a NIP-01 relay. null events = every relay unreachable. */
    private fun search(events: List<NostrEvent>?, calls: MutableList<List<JsonObject>>? = null) = KeylineSearch({ filters ->
        calls?.add(filters)
        events?.filter { ev -> filters.any { f -> matches(f, ev) } }
    }, ::fakeHint)

    private fun matches(f: JsonObject, ev: NostrEvent): Boolean {
        f["kinds"]?.jsonArray?.let { k -> if (k.none { it.jsonPrimitive.int == ev.kind }) return false }
        f["#d"]?.jsonArray?.let { d -> if (d.none { it.jsonPrimitive.content == ev.tag("d") }) return false }
        f["#t"]?.jsonArray?.let { t -> if (t.none { it.jsonPrimitive.content == ev.tag("t") }) return false }
        f["authors"]?.jsonArray?.let { a -> if (a.none { it.jsonPrimitive.content == ev.pubkey }) return false }
        return true
    }

    @Test fun parses_usernames_ids_and_keys() {
        assertEquals(KeylineSearch.Query.ByUsername("zen.357"), KeylineSearch.parse(" @Zen.357 "))
        val p = Person(null)
        assertEquals(KeylineSearch.Query.ById(p.hint), KeylineSearch.parse(NumberFormat.displayHint(p.hint)))
        assertEquals(KeylineSearch.Query.ByKey(p.key.publicKey), KeylineSearch.parse(p.key.publicKey.fullNumber))
        val typo = p.hint.dropLast(1) + ((p.hint.last() - '0' + 1) % 10)
        assertTrue(KeylineSearch.parse("+0 $typo") is KeylineSearch.Query.Invalid)
        assertTrue(KeylineSearch.parse("") is KeylineSearch.Query.Invalid)
        assertTrue(KeylineSearch.parse("pc1notakey") is KeylineSearch.Query.Invalid)
        assertTrue(search(emptyList()).search("@a", now) is Result.Invalid)
    }

    @Test fun username_found_with_verified_contact_link() {
        val zen = Person("zen.357")
        val r = search(listOf(zen.nameEv(), zen.reachEv())).search("@zen.357", now)
        val f = assertIs<Result.Found>(r); assertFalse(f.contested)
        val p = f.people.single()
        assertEquals(zen.key.publicKey, p.identity); assertEquals("zen.357", p.username)
        assertEquals(NumberFormat.displayHint(zen.hint), p.keylineId)
        assertEquals(link, p.contactLink); assertTrue(p.canConnect); assertEquals(KeylineSearch.Listing.OK, p.listing)
    }

    @Test fun id_and_full_key_search_find_the_same_person_and_their_name() {
        val zen = Person("zen.357"); val events = listOf(zen.nameEv(), zen.reachEv())
        val byId = assertIs<Result.Found>(search(events).search(NumberFormat.displayHint(zen.hint), now)).people.single()
        assertEquals("zen.357", byId.username); assertTrue(byId.canConnect)
        val byKey = assertIs<Result.Found>(search(events).search(zen.key.publicKey.fullNumber, now)).people.single()
        assertEquals(zen.key.publicKey, byKey.identity); assertEquals(link, byKey.contactLink)
    }

    @Test fun not_found_and_offline() {
        assertIs<Result.NotFound>(search(emptyList()).search("@nobody.here", now))
        assertIs<Result.NotFound>(search(emptyList()).search(NumberFormat.displayHint(Person(null).hint), now))
        assertEquals(Result.Offline, search(null).search("@zen.357", now))
        assertEquals(Result.Offline, search(null).search(NumberFormat.displayHint(Person(null).hint), now))
    }

    @Test fun forged_and_misfiled_records_are_ignored() {
        val zen = Person("zen.357"); val evil = Person(null)
        // Evil signs a reach record with its own key but files it under zen's Keyline ID: dropped (ID doesn't match the key).
        val parked = ReachabilityEvents.reachabilityEvent(evil.nostr, RecordFactory(evil.key, evil.counter).reachability(now - 10, "simplex:/contact#evil"), evil.bind, zen.hint, now - 10)
        // Tampered content: signature check fails.
        val good = zen.reachEv()
        val tampered = NostrEvent(good.id, good.pubkey, good.createdAt, good.kind, good.tags, good.content.reversed(), good.sig)
        val r = assertIs<Result.Found>(search(listOf(zen.nameEv(), parked, tampered, good)).search(NumberFormat.displayHint(zen.hint), now))
        assertEquals(zen.key.publicKey, r.people.single().identity); assertEquals(link, r.people.single().contactLink)
        assertIs<Result.NotFound>(search(listOf(parked)).search(NumberFormat.displayHint(zen.hint), now))
    }

    @Test fun duplicate_username_shows_only_the_earliest_owner_with_a_warning() {
        val a = Person("same.name"); val b = Person(null)
        val late = UsernameClaim.create(b.key, "same.name", b.counter, now - 100)
        val bEv = Directory.usernameEvent(b.nostr, late, b.bind, now - 100)
        val f = assertIs<Result.Found>(search(listOf(bEv, a.nameEv(), a.reachEv(), b.reachEv())).search("@same.name", now))
        assertEquals(listOf(a.key.publicKey), f.people.map { it.identity }) // never auto-picks the later claimant
        assertEquals(1, f.ignoredCount); assertFalse(f.pinChanged)
        // A phone that saved b for this name keeps b (shown separately) and is warned; the name lookup never re-points it.
        val pinnedSearch = KeylineSearch({ fl -> listOf(bEv, a.nameEv(), a.reachEv(), b.reachEv()).filter { ev -> fl.any { matches(it, ev) } } }, ::fakeHint) { b.key.publicKey }
        val g = assertIs<Result.Found>(pinnedSearch.search("@same.name", now))
        assertTrue(g.pinChanged); assertEquals(b.key.publicKey, g.pinned!!.identity); assertEquals(a.key.publicKey, g.people.single().identity)
    }

    @Test fun backdated_claims_before_the_directory_epoch_are_ignored() {
        val a = Person("real.owner"); val evil = Person(null)
        val back = UsernameClaim(evil.key.publicKey, "real.owner", 1, UsernameResolver.EPOCH - 1, now - 50, now + Time.DAY,
            evil.key.sign(UsernameClaim.statement(evil.key.publicKey, "real.owner", 1, UsernameResolver.EPOCH - 1, now - 50, now + Time.DAY)))
        val evEv = Directory.usernameEvent(evil.nostr, back, evil.bind, now - 50)
        val f = assertIs<Result.Found>(search(listOf(evEv, a.nameEv(), a.reachEv())).search("@real.owner", now))
        assertEquals(a.key.publicKey, f.people.single().identity); assertEquals(0, f.ignoredCount)
    }

    @Test fun newest_listing_wins_and_older_copies_are_flagged() {
        val zen = Person("zen.357")
        val old = zen.reachEv("simplex:/contact#old", at = now - 900)
        val neu = zen.reachEv(link, at = now - 100)
        val p = assertIs<Result.Found>(search(listOf(zen.nameEv(), old, neu)).search("@zen.357", now)).people.single()
        assertEquals(link, p.contactLink); assertTrue(p.olderCopiesIgnored)
    }

    @Test fun withdrawn_and_missing_listing_cannot_connect() {
        val zen = Person("zen.357")
        val withdrawn = assertIs<Result.Found>(search(listOf(zen.nameEv(), zen.reachEv(link, now - 900), zen.reachEv("", now - 100))).search("@zen.357", now)).people.single()
        assertEquals(KeylineSearch.Listing.WITHDRAWN, withdrawn.listing); assertFalse(withdrawn.canConnect); assertNull(withdrawn.contactLink)
        val noRecord = assertIs<Result.Found>(search(listOf(zen.nameEv())).search("@zen.357", now)).people.single()
        assertEquals(KeylineSearch.Listing.NO_LINK, noRecord.listing); assertFalse(noRecord.canConnect)
        val notALink = assertIs<Result.Found>(search(listOf(zen.nameEv(), zen.reachEv("javascript:alert(1)"))).search("@zen.357", now)).people.single()
        assertEquals(KeylineSearch.Listing.NO_LINK, notALink.listing); assertNull(notALink.contactLink)
    }

    @Test fun stale_records_are_reported_as_stale() {
        val zen = Person("zen.357")
        val later = now + Time.MAX_LIFETIME + Time.DAY // nobody renewed for over a month
        assertIs<Result.Stale>(search(listOf(zen.nameEv(), zen.reachEv())).search("@zen.357", later))
        assertIs<Result.Stale>(search(listOf(zen.reachEv())).search(NumberFormat.displayHint(zen.hint), later))
        // Name still valid but the listing expired: found, Message/Call unavailable.
        val shortListing = zen.reachEv(lifetime = Time.DAY)
        val p = assertIs<Result.Found>(search(listOf(zen.nameEv(), shortListing)).search("@zen.357", now + 2 * Time.DAY)).people.single()
        assertEquals(KeylineSearch.Listing.EXPIRED, p.listing); assertFalse(p.canConnect)
    }

    @Test fun superseded_username_points_to_the_new_name() {
        val me = Person("zen.357")
        val neu = UsernameClaim.create(me.key, "zen.keyline", me.counter, now - 50, me.claim)
        val rel = Directory.usernameReleaseEvent(me.nostr, "zen.357", neu, me.bind, now - 50)
        val newEv = Directory.usernameEvent(me.nostr, neu, me.bind, now - 50)
        val events = listOf(me.nameEv(), rel, newEv, me.reachEv())
        assertEquals(Result.Superseded("zen.357", "zen.keyline"), search(events).search("@zen.357", now))
        val p = assertIs<Result.Found>(search(events).search("@zen.keyline", now)).people.single()
        assertEquals(me.key.publicKey, p.identity); assertTrue(p.canConnect)
        // By ID the person shows their current name.
        assertEquals("zen.keyline", assertIs<Result.Found>(search(events).search(NumberFormat.displayHint(me.hint), now)).people.single().username)
    }

    @Test fun queries_only_the_needed_addresses() {
        val zen = Person("zen.357"); val calls = mutableListOf<List<JsonObject>>()
        search(listOf(zen.nameEv(), zen.reachEv()), calls).search("@zen.357", now)
        val ds = calls.flatten().mapNotNull { it["#d"]?.jsonArray?.single()?.jsonPrimitive?.content }
        assertEquals(listOf("pc-user:zen.357", "pc-reach:${zen.hint}"), ds)
        assertTrue(calls.flatten().none { it["#d"] == null && it["#t"] == null && it["authors"] == null }) // never "give me everything"
    }
}

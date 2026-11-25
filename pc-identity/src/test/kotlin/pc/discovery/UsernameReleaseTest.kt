package pc.discovery

import pc.identity.*
import kotlin.test.*

/** Editable usernames: a signed superseding "release" record frees the old name; relays are simulated as event lists (no network). */
class UsernameReleaseTest {
    private val now = 1_795_440_000L

    private class Me { val key = IdentityKeyPair.generate(); val nostr = Crypto.newSecpKey(); val counter = SeqCounter() }

    @Test fun release_frees_old_name_and_new_name_resolves() {
        val me = Me(); val bind = KeyBinding.create(me.key, me.nostr, me.counter, now - 200)
        val old = UsernameClaim.create(me.key, "zen.357", me.counter, now - 100)
        val oldEv = Directory.usernameEvent(me.nostr, old, bind, now - 100)
        assertEquals(UsernameResolver.Status.UNIQUE, Directory.resolveUsernameEvents("zen.357", listOf(oldEv), emptyList(), now).status)

        val neu = UsernameClaim.create(me.key, "zen.keyline", me.counter, now, old)
        assertEquals(now, neu.firstClaimedAt) // different name: fresh firstClaimedAt
        val newEv = Directory.usernameEvent(me.nostr, neu, bind, now)
        val rel = Directory.usernameReleaseEvent(me.nostr, "zen.357", neu, bind, now)
        assertEquals("pc-user:zen.357", rel.tag("d")); assertEquals("zen.357", rel.tag("pc-release"))

        // A relay that did NOT replace the old claim still returns it next to the release record: the newer claim wins.
        val r = Directory.resolveUsernameEvents("zen.357", listOf(oldEv, rel), listOf(oldEv, rel), now)
        assertEquals(UsernameResolver.Status.NOT_FOUND, r.status); assertTrue(r.lookalikes.isEmpty())
        // NIP-33 relay (replaced): only the release record remains.
        assertEquals(UsernameResolver.Status.NOT_FOUND, Directory.resolveUsernameEvents("zen.357", listOf(rel), emptyList(), now).status)
        // New name resolves to the same key.
        val n = Directory.resolveUsernameEvents("zen.keyline", listOf(newEv), emptyList(), now)
        assertEquals(UsernameResolver.Status.UNIQUE, n.status); assertEquals(me.key.publicKey, n.claimants.single().identity)
    }

    @Test fun released_name_is_reserved_for_30_days_then_free_and_pinned_contacts_are_warned() {
        val me = Me(); val bind = KeyBinding.create(me.key, me.nostr, me.counter, now - 200)
        val old = UsernameClaim.create(me.key, "zen.357", me.counter, now - 100)
        val neu = UsernameClaim.create(me.key, "zen.keyline", me.counter, now, old)
        val rel = Directory.usernameReleaseEvent(me.nostr, "zen.357", neu, bind, now)
        val other = Me(); val ob = KeyBinding.create(other.key, other.nostr, other.counter, now)
        // Inside the cooldown: another key's claim is ignored, and the reservation is reported.
        val grab = Directory.usernameEvent(other.nostr, UsernameClaim.create(other.key, "zen.357", other.counter, now + 10), ob, now + 10)
        val r = Directory.resolveUsernameEvents("zen.357", listOf(rel, grab), emptyList(), now + 20, pinned = me.key.publicKey)
        assertEquals(UsernameResolver.Status.NOT_FOUND, r.status); assertTrue(r.reservedFor(other.key.publicKey, now + 20))
        assertEquals(now + UsernameResolver.RESERVE_AFTER_RELEASE, r.reservedUntil)
        // After 30 days the name is free again: the other key owns it, and a phone that pinned me is warned.
        val later = now + UsernameResolver.RESERVE_AFTER_RELEASE + 60
        val ob2 = KeyBinding.create(other.key, other.nostr, other.counter, later)
        val taken = Directory.usernameEvent(other.nostr, UsernameClaim.create(other.key, "zen.357", other.counter, later), ob2, later)
        val r2 = Directory.resolveUsernameEvents("zen.357", listOf(rel, taken), emptyList(), later, pinned = me.key.publicKey)
        assertEquals(UsernameResolver.Status.UNIQUE, r2.status); assertEquals(other.key.publicKey, r2.claimants.single().identity); assertTrue(r2.pinChanged)
    }

    @Test fun forged_or_malformed_release_records_are_rejected() {
        val me = Me(); val bind = KeyBinding.create(me.key, me.nostr, me.counter, now - 200)
        val old = UsernameClaim.create(me.key, "zen.357", me.counter, now - 100)
        val oldEv = Directory.usernameEvent(me.nostr, old, bind, now - 100)
        // Attacker with their own keys cannot release my name: their record carries THEIR claim, which never outranks mine.
        val evil = Me(); val eb = KeyBinding.create(evil.key, evil.nostr, evil.counter, now)
        val evilRel = Directory.usernameReleaseEvent(evil.nostr, "zen.357", UsernameClaim.create(evil.key, "evil.one", evil.counter, now), eb, now)
        val r = Directory.resolveUsernameEvents("zen.357", listOf(oldEv, evilRel), emptyList(), now)
        assertEquals(UsernameResolver.Status.UNIQUE, r.status); assertEquals(me.key.publicKey, r.claimants.single().identity)
        // Using my binding with another Nostr key fails the binding check.
        val neu = UsernameClaim.create(me.key, "zen.keyline", me.counter, now, old)
        val wrongSigner = Directory.usernameReleaseEvent(evil.nostr, "zen.357", neu, bind, now)
        assertNull(Directory.usernameClaimFrom(wrongSigner, now))
        // A release can't point at the same name, and a release tag must match the d address.
        assertFailsWith<IllegalArgumentException> { Directory.usernameReleaseEvent(me.nostr, "zen.keyline", neu, bind, now) }
        val okRel = Directory.usernameReleaseEvent(me.nostr, "zen.357", neu, bind, now)
        val tampered = NostrEvent.sign(me.nostr, now, NostrEvent.KIND_APP_DATA, okRel.tags.map { if (it[0] == "d") listOf("d", "pc-user:other.name") else it }, okRel.content)
        assertNull(Directory.usernameClaimFrom(tampered, now))
        assertNotNull(Directory.usernameClaimFrom(okRel, now))
    }
}

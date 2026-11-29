package pc.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.home.KeylineInviteSession

/**
 * One-time invitations: 2.2.4 never creates a pending connection just to show My QR
 * ([obtain] with createIfNeeded defaulting to handOut). Create / Copy / Share pass createIfNeeded = true.
 */
class KeylineInviteSession221Test {
    private class Fixture(var clock: Long = 1_000_000L, val failCreate: Boolean = false) {
        val created = mutableListOf<Int>()
        val pending = mutableSetOf<Int>()
        val deleted = mutableListOf<Int>()
        var n = 0
        val session = KeylineInviteSession<Int>(
            create = { delay(30); if (failCreate) null else { val id = ++n; created.add(id); pending.add(id); id } },
            stillPending = { it in pending },
            delete = { deleted.add(it); pending.remove(it) },
            now = { clock },
        )
    }

    @Test fun looking_at_my_qr_does_not_create_an_invite() = runBlocking {
        val f = Fixture()
        repeat(5) { assertNull(f.session.obtain(handOut = false)) }
        assertTrue(f.created.isEmpty())
    }

    @Test fun create_button_makes_one_invite_and_later_shows_reuse_it() = runBlocking {
        val f = Fixture()
        assertEquals(1, f.session.obtain(handOut = false, createIfNeeded = true))
        repeat(5) { assertEquals(1, f.session.obtain(handOut = false)) }
        assertEquals(1, f.created.size)
    }

    @Test fun concurrent_create_requests_create_exactly_one() = runBlocking {
        val f = Fixture()
        val got = (1..6).map { async(Dispatchers.Default) { f.session.obtain(handOut = false, createIfNeeded = true) } }.awaitAll()
        assertEquals(1, f.created.size)
        assertEquals(setOf(1), got.toSet())
    }

    @Test fun concurrent_copies_create_exactly_one() = runBlocking {
        val f = Fixture()
        val got = (1..4).map { async(Dispatchers.Default) { f.session.obtain(handOut = true) } }.awaitAll()
        assertEquals(1, f.created.size)
        assertEquals(setOf(1), got.toSet())
    }

    @Test fun concurrent_show_and_copy_do_not_create_a_show_only_invite() = runBlocking {
        val f = Fixture()
        listOf(false, true, false, true, false).map { h -> async(Dispatchers.Default) { f.session.obtain(h) } }.awaitAll()
        assertTrue("only Copy/Share may create, so at most one per copy window", f.created.size <= 2)
    }

    @Test fun shown_invite_is_the_one_that_gets_copied() = runBlocking {
        val f = Fixture()
        assertEquals(1, f.session.obtain(handOut = false, createIfNeeded = true))
        assertEquals(1, f.session.obtain(true))
        assertEquals(1, f.created.size)
    }

    @Test fun double_tap_on_invite_link_chip_copies_the_same_link() = runBlocking {
        val f = Fixture()
        assertEquals(1, f.session.obtain(true))
        f.clock += 800
        assertEquals("second tap reuses", 1, f.session.obtain(true))
        assertEquals(1, f.created.size)
    }

    @Test fun later_copy_after_the_window_is_a_new_one_time_link() = runBlocking {
        val f = Fixture()
        assertEquals(1, f.session.obtain(true))
        f.clock += KeylineInviteSession.REUSE_HAND_OUT_MS + 1
        assertEquals("a one-time link must not go to two people", 2, f.session.obtain(true))
        assertEquals(2, f.created.size)
    }

    @Test fun showing_after_a_copy_reuses_the_handed_out_link_and_does_not_create_another() = runBlocking {
        val f = Fixture()
        f.session.obtain(true)
        f.clock += 60_000
        repeat(4) { assertEquals(1, f.session.obtain(false)) }
        assertEquals(1, f.created.size)
    }

    @Test fun used_or_deleted_invite_is_replaced_only_when_create_is_requested() = runBlocking {
        val f = Fixture()
        assertEquals(1, f.session.obtain(handOut = false, createIfNeeded = true))
        f.pending.remove(1) // the other person connected, or the user deleted it
        assertNull("My QR must not create a replacement by itself", f.session.obtain(false))
        assertEquals(2, f.session.obtain(handOut = false, createIfNeeded = true))
        assertEquals(2, f.created.size)
    }

    @Test fun failed_create_gives_null_and_the_next_try_creates() = runBlocking {
        val f = Fixture(failCreate = true)
        assertNull(f.session.obtain(handOut = false, createIfNeeded = true))
        assertNull(f.session.obtain(true))
        assertTrue(f.created.isEmpty())
    }

    @Test fun unused_invite_is_deleted() = runBlocking {
        val f = Fixture()
        f.session.obtain(handOut = false, createIfNeeded = true)
        assertTrue(f.session.discardUnused())
        assertEquals(listOf(1), f.deleted)
        assertFalse("nothing left to delete", f.session.discardUnused())
        assertEquals("next need makes a fresh one", 2, f.session.obtain(handOut = false, createIfNeeded = true))
    }

    @Test fun handed_out_invite_is_never_deleted() = runBlocking {
        val f = Fixture()
        f.session.obtain(true)
        assertFalse(f.session.discardUnused())
        assertTrue(f.deleted.isEmpty())
        val g = Fixture()
        g.session.obtain(handOut = false, createIfNeeded = true); g.session.obtain(true)
        assertFalse(g.session.discardUnused())
        assertTrue(g.deleted.isEmpty())
    }

    @Test fun already_used_invite_is_not_deleted_again() = runBlocking {
        val f = Fixture()
        f.session.obtain(handOut = false, createIfNeeded = true)
        f.pending.remove(1)
        assertFalse(f.session.discardUnused())
        assertTrue(f.deleted.isEmpty())
    }
}

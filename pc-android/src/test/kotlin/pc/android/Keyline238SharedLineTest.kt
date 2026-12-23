package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.PhoneLinkCallLine
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelinkentry.PhoneLineNote
import pc.android.phonelinkentry.PhoneLineNoteIds
import java.nio.file.Files

/**
 * KeyLine 2.2.38: a line shared by two phones (Message Carbons), the line's call history and missed-call badge, thread-open
 * suppression only while really on screen, and notification ids per line. Every multi-line check uses a second (joined) line.
 * All data is made up (555 numbers, example.com).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline238SharedLineTest {
    companion object {
        const val GW = "+15555550142@cheogram.com/CHEOGRAM%gw1"
        const val GW_BARE = "+15555550142@cheogram.com"
        const val THREAD = "+15555550142"
        const val OTHER = "+15555550199@cheogram.com"
        const val ME = "me@example.com"
        fun jmi(el: String, sid: String) = "<$el xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
        fun propose(sid: String) = "<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'/></propose>"
        fun carbonXml(kind: String, from: String, to: String, id: String?, body: String?, stamp: String? = null, extra: String = "") =
            "<$kind xmlns='urn:xmpp:carbons:2'><forwarded xmlns='urn:xmpp:forward:0'>" +
                (if (stamp != null) "<delay xmlns='urn:xmpp:delay' stamp='$stamp'/>" else "") +
                "<message xmlns='jabber:client' from='$from' to='$to' type='chat'" + (if (id != null) " id='$id'" else "") + ">" +
                (if (body != null) "<body>$body</body>" else "") + extra + "</message></forwarded></$kind>"
    }

    private class Rig(jid: String = ME, advertised: Boolean = true, resumable: Boolean = false, dir: java.io.File = Files.createTempDirectory("kl238").toFile(),
                      vault: JmpVault? = null, start: Boolean = true) {
        val stream = FakeJmpStream().also { it.carbonsAdvertised = advertised; it.resumable = resumable; it.own = "$jid/keyline" }
        val vault: JmpVault = vault ?: JmpVault(dir, SoftWrapper())
        var now = 5_000_000L
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        var n = 0
        val alerts = mutableListOf<Pair<String, String>>()
        val reads = mutableListOf<String>()
        val client = JmpClient(stream, this.vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { now },
            sleep = { _ -> val g = CompletableDeferred<Unit>(); gates += g; g.await() }, newId = { "id" + (n++) }).also {
            it.externalKeepAlive = true
            it.notifier = JmpNotifier { th, b -> alerts += th to b }
            it.onThreadRead = { th -> reads += th }
        }
        val calls get() = client.calls
        init {
            if (this.vault.account() == null) this.vault.saveAccount(JmpAccount(jid, "pw"))
            if (start) client.start(JmpNet())
            now += 1000   // texts and calls after this are newer than the first-run read baseline
        }
        fun fireTimers() { val g = ArrayList(gates); gates.clear(); g.forEach { it.complete(Unit) } }
    }

    // ---------------------------------------------------------------- carbons on / off

    @Test fun carbons_are_enabled_on_a_fresh_connect_when_the_server_advertises_them() {
        val r = Rig()
        assertTrue(r.client.carbonsOn)
        assertEquals(1, r.stream.carbonsEnabled)
        assertTrue(r.stream.carbonIqs.first().contains("disco#info")); assertTrue(r.stream.carbonIqs.last().startsWith("<enable xmlns='urn:xmpp:carbons:2'"))
    }

    @Test fun carbons_stay_off_when_the_server_does_not_advertise_them() {
        val r = Rig(advertised = false)
        assertFalse(r.client.carbonsOn); assertEquals(0, r.stream.carbonsEnabled)
        assertTrue("texts still work", r.client.send("5555550142", "hello") != null)
    }

    @Test fun carbons_are_enabled_again_after_a_fresh_reconnect_but_not_after_a_resumed_stream() {
        val r = Rig(resumable = true)
        assertEquals(1, r.stream.carbonsEnabled)
        r.stream.drop(); r.fireTimers()   // resumed stream: the server still has carbons on
        assertEquals(1, r.stream.carbonsEnabled); assertTrue(r.client.carbonsOn)
        r.stream.resumable = false
        r.stream.drop(); r.fireTimers()   // new session: carbons start off again, so enable again
        assertEquals(2, r.stream.carbonsEnabled); assertTrue(r.client.carbonsOn)
    }

    // ---------------------------------------------------------------- accept only from our own account

    @Test fun forged_carbons_are_dropped_and_never_alert() {
        val r = Rig()
        val xml = carbonXml("received", GW, "$ME/keyline", "f1", "pay me now")
        listOf(null, "", "mallory@evil.example", "$ME.evil.example", "$ME@evil.example", "x$ME", GW_BARE, "me@example.org").forEach { r.stream.carbon(it, xml) }
        assertTrue(r.client.texts.value.isEmpty()); assertTrue(r.alerts.isEmpty()); assertEquals(0, r.client.unreadCount)
        r.stream.carbon("mallory@evil.example", carbonXml("sent", "$ME/keyline", GW_BARE, "f2", "fake sent"))
        assertTrue(r.client.texts.value.isEmpty())
        r.stream.carbon("mallory@evil.example", carbonXml("received", GW, "$ME/keyline", "f3", null, extra = propose("forged1")))
        assertNull("a forged carbon never rings", r.calls.call.value)
    }

    // 2.2.38 fix 2 (XEP-0280 section 7): only the exact bare JID counts; a full JID with a resource is dropped.
    @Test fun a_carbon_from_our_own_account_is_accepted_only_from_the_exact_bare_jid() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", "c1", "hi"))
        r.stream.carbon("$ME/phone2", carbonXml("received", GW, "$ME/keyline", "c2", "again"))
        assertEquals(listOf("hi"), r.client.texts.value.map { it.body })
    }

    @Test fun a_malformed_or_wrong_namespace_carbon_is_dropped() {
        val r = Rig()
        r.stream.carbon(ME, "<received xmlns='urn:xmpp:carbons:2'><forwarded xmlns='urn:xmpp:forward:0'></forwarded></received>")
        r.stream.carbon(ME, "<received xmlns='urn:evil:carbons'><forwarded xmlns='urn:xmpp:forward:0'><message from='$GW' to='$ME'><body>x</body></message></forwarded></received>")
        r.stream.carbon(ME, "not xml")
        r.stream.carbon(ME, carbonXml("received", "bob@jabber.org/x", ME, "g1", "not jmp"))
        assertTrue(r.client.texts.value.isEmpty())
    }

    // ---------------------------------------------------------------- duplicates

    @Test fun a_carbon_and_the_direct_copy_make_one_text_one_alert() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", "m1", "lunch?"))
        r.stream.incoming(GW, "lunch?", "m1")
        assertEquals(1, r.client.texts.value.size); assertEquals(1, r.alerts.size); assertEquals(1, r.client.unreadCount)
        val r2 = Rig()
        r2.stream.incoming(GW, "lunch?", "m1")
        r2.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", "m1", "lunch?"))
        assertEquals(1, r2.client.texts.value.size); assertEquals(1, r2.alerts.size)
    }

    @Test fun a_copy_without_an_id_is_the_same_text_only_within_a_few_seconds() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", "m2", "ping"))
        r.stream.incoming(GW, "ping", null)
        assertEquals(1, r.client.texts.value.size)
        r.now += 60_000
        r.stream.incoming(GW, "ping", null)   // a real second ping a minute later
        assertEquals(2, r.client.texts.value.size)
    }

    @Test fun two_real_texts_with_the_same_words_and_different_ids_both_stay() {
        val r = Rig()
        r.stream.incoming(GW, "ok", "a1"); r.stream.incoming(GW, "ok", "a2")
        assertEquals(2, r.client.texts.value.size); assertEquals(2, r.alerts.size)
    }

    // ---------------------------------------------------------------- sent carbon

    @Test fun a_text_sent_from_our_other_phone_shows_as_sent_with_no_alert_and_no_unread() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, "s1", "on my way"))
        val t = r.client.texts.value.single()
        assertTrue(t.out); assertEquals(JmpText.State.SENT, t.state); assertEquals(THREAD, t.thread); assertEquals("on my way", t.body)
        assertEquals(0, r.client.unreadCount); assertTrue(r.alerts.isEmpty())
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, "s1", "on my way"))
        assertEquals("the same sent carbon twice is one row", 1, r.client.texts.value.size)
    }

    @Test fun a_delayed_carbon_keeps_its_own_time() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", "d1", "earlier", stamp = "2026-12-23T01:00:00Z"))
        assertEquals(java.time.Instant.parse("2026-12-23T01:00:00Z").toEpochMilli(), r.client.texts.value.single().atMs)
    }

    // ---------------------------------------------------------------- calls on a shared line

    @Test fun a_live_carbon_copy_of_a_call_and_the_direct_one_ring_once() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", null, null, extra = propose("c1")))
        assertEquals(JmpCall.State.INCOMING, r.calls.call.value!!.state)
        r.stream.jmi(GW, propose("c1"))
        assertEquals("one ring", 1, r.stream.elements.count { it.second.contains("<ringing") })
    }

    @Test fun a_delayed_carbon_copy_of_a_call_never_rings() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", null, null, stamp = "2026-12-23T01:00:00Z", extra = propose("old1")))
        assertNull(r.calls.call.value)
        assertTrue(r.client.callLog.value.isEmpty())
    }

    @Test fun a_call_answered_on_the_other_phone_stops_ringing_and_is_not_missed() {
        val r = Rig()
        r.stream.jmi(GW, propose("in1"))
        assertEquals(JmpCall.State.INCOMING, r.calls.call.value!!.state)
        r.now += 1000
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("proceed", "in1")))
        val c = r.calls.call.value!!
        assertEquals(JmpCall.State.ENDED, c.state); assertNull(c.error)
        assertTrue("no history row", r.client.callLog.value.isEmpty()); assertEquals(0, r.client.missedUnread)
        // the late retract from the caller is not a miss either
        r.stream.jmi(GW, jmi("retract", "in1"))
        assertEquals(0, r.client.missedUnread)
    }

    @Test fun a_call_declined_on_the_other_phone_is_not_missed() {
        val r = Rig()
        r.stream.jmi(GW, propose("in2")); r.now += 1000
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("reject", "in2")))
        assertEquals(JmpCall.State.ENDED, r.calls.call.value!!.state)
        assertTrue(r.client.callLog.value.isEmpty()); assertEquals(0, r.client.missedUnread)
    }

    @Test fun answered_elsewhere_needs_the_same_call_the_same_caller_and_our_own_account() {
        val r = Rig()
        r.stream.jmi(GW, propose("in3"))
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("proceed", "other-sid")))   // different call
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", OTHER, null, null, extra = jmi("proceed", "in3")))            // different caller
        r.stream.carbon("mallory@evil.example", carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("proceed", "in3")))   // forged
        assertEquals(JmpCall.State.INCOMING, r.calls.call.value!!.state)
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("ringing", "in3")))   // ringing is not an answer
        assertEquals(JmpCall.State.INCOMING, r.calls.call.value!!.state)
    }

    @Test fun a_delayed_sent_carbon_does_not_end_a_live_ring() {
        val r = Rig()
        r.stream.jmi(GW, propose("in4"))
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, stamp = "2026-12-23T01:00:00Z", extra = jmi("proceed", "in4")))
        assertEquals(JmpCall.State.INCOMING, r.calls.call.value!!.state)
    }

    @Test fun a_missed_call_is_a_row_and_counts_until_the_calls_tab_is_viewed_and_survives_a_restart() {
        val dir = Files.createTempDirectory("kl238m").toFile(); val w = SoftWrapper()
        val r = Rig(vault = JmpVault(dir, w))
        r.stream.jmi(GW, propose("m1")); r.now += 2000
        r.stream.jmi(GW, jmi("retract", "m1"))
        val row = r.client.callLog.value.single()
        assertEquals(JmpCallEntry.Dir.MISSED, row.dir); assertEquals(THREAD, row.thread)
        assertEquals(1, r.client.missedUnread)
        // restart: a new client on the same saved line keeps the history and the unseen count
        val again = Rig(vault = JmpVault(dir, w), start = false)
        assertEquals(1, again.client.callLog.value.size)
        r.now += 1000; r.client.markCallsViewed()
        assertEquals(0, r.client.missedUnread)
        val third = Rig(vault = JmpVault(dir, w), start = false)
        assertEquals(0, third.client.missedUnread); assertEquals(1, third.client.callLog.value.size)
        // a new miss after viewing counts again
        r.stream.jmi(GW, propose("m2")); r.now += 1000; r.stream.jmi(GW, jmi("retract", "m2"))
        assertEquals(1, r.client.missedUnread); assertEquals(2, r.client.callLog.value.size)
    }

    @Test fun signing_out_clears_the_call_history() {
        val r = Rig()
        r.stream.jmi(GW, propose("x1")); r.now += 1000; r.stream.jmi(GW, jmi("retract", "x1"))
        assertEquals(1, r.client.callLog.value.size)
        r.client.signOut()
        assertTrue(r.client.callLog.value.isEmpty()); assertTrue(r.vault.calls().isEmpty())
    }

    @Test fun call_rows_follow_the_rules_for_direction() {
        fun call(out: Boolean, state: JmpCall.State, error: String? = null, connected: Long? = null) =
            JmpCall("s", THREAD, out, state, error = error, connectedAtMs = connected)
        assertEquals(JmpCallEntry.Dir.OUT, JmpCallLog.entryFor(call(true, JmpCall.State.ENDED), null, 10_000)!!.dir)
        assertEquals(JmpCallEntry.Dir.IN, JmpCallLog.entryFor(call(false, JmpCall.State.ENDED, connected = 4_000), null, 10_000)!!.dir)
        assertEquals(6, JmpCallLog.entryFor(call(false, JmpCall.State.ENDED, connected = 4_000), null, 10_000)!!.durationSec)
        assertEquals(JmpCallEntry.Dir.MISSED, JmpCallLog.entryFor(call(false, JmpCall.State.ENDED, "Missed call"), null, 10_000)!!.dir)
        assertNull("declined or answered elsewhere", JmpCallLog.entryFor(call(false, JmpCall.State.ENDED), null, 10_000))
        assertNull("still live", JmpCallLog.entryFor(call(false, JmpCall.State.INCOMING), null, 10_000))
        assertNull("already written", JmpCallLog.entryFor(call(false, JmpCall.State.ENDED, "Missed call"), call(false, JmpCall.State.ENDED, "Missed call"), 10_000))
    }

    // ---------------------------------------------------------------- on screen only while really on screen

    @Test fun an_open_thread_hides_the_alert_only_while_the_app_is_in_front() {
        val r = Rig()
        r.client.openThread = THREAD
        r.stream.incoming(GW, "one", "o1")
        assertTrue("on screen: no alert", r.alerts.isEmpty()); assertEquals(0, r.client.unreadCount)
        r.client.setForeground(false)   // backgrounded or locked with the thread still open
        r.now += 1000
        r.stream.incoming(GW, "two", "o2")
        assertEquals(listOf(THREAD to "two"), r.alerts); assertEquals("stays unread", 1, r.client.unreadCount)
    }

    @Test fun coming_back_to_the_open_thread_reads_it_and_clears_its_notification() {
        val r = Rig()
        r.client.openThread = THREAD
        r.client.setForeground(false)
        r.stream.incoming(GW, "two", "o2")
        r.reads.clear()
        r.client.setForeground(true)
        assertEquals(0, r.client.unreadCount); assertEquals(listOf(THREAD), r.reads)
    }

    @Test fun reading_a_thread_tells_the_notification_code_to_clear_it() {
        val r = Rig()
        r.stream.incoming(GW, "hi", "k1")
        r.reads.clear()
        r.client.markRead(THREAD)
        assertEquals(listOf(THREAD), r.reads); assertEquals(0, r.client.unreadCount)
    }

    @Test fun a_text_for_a_thread_that_is_not_open_always_alerts() {
        val r = Rig()
        r.client.openThread = "+15555550199"
        r.stream.incoming(GW, "hello", "z1")
        assertEquals(1, r.alerts.size); assertEquals(1, r.client.unreadCount)
    }

    // ---------------------------------------------------------------- a joined second line

    private fun twoLines(): Triple<JmpMultiVault, Rig, Rig> {
        val dir = Files.createTempDirectory("kl238ml").toFile()
        val mv = JmpMultiVault(dir, SoftWrapper())
        val l1 = mv.addLine(JmpAccount(ME, "pw"), number = "+15555550101")
        val l2 = mv.addLine(JmpAccount("team@example.com", "pw"), number = "+15555550102", replaceExisting = false)
        assertNotEquals(l1.id, l2.id)
        val a = Rig(jid = ME, vault = mv.vaultFor(l1.id)); val b = Rig(jid = "team@example.com", vault = mv.vaultFor(l2.id))
        return Triple(mv, a, b)
    }

    @Test fun badges_count_every_line_not_just_the_selected_one() {
        val (_, a, b) = twoLines()
        a.stream.incoming(GW, "to line one", "p1")
        b.stream.incoming(GW, "to line two", "p2"); b.stream.incoming(GW, "again", "p3")
        b.stream.jmi(GW, propose("w1")); b.now += 1000; b.stream.jmi(GW, jmi("retract", "w1"))
        val counts = listOf(a, b).map { LineCounts(it.client.unreadCount, it.client.missedUnread) }
        assertEquals(listOf(1, 2), counts.map { it.texts }); assertEquals(listOf(0, 1), counts.map { it.missed })
        assertEquals(4, counts.sumOf { it.total })
        // the badge on the Texts tab and the Calls tab and home all add the same per-line numbers
        assertEquals(counts.sumOf { it.texts } + counts.sumOf { it.missed }, counts.sumOf { it.total })
    }

    @Test fun carbons_on_a_joined_line_use_that_lines_own_account() {
        val (_, a, b) = twoLines()
        assertTrue(a.client.carbonsOn && b.client.carbonsOn)
        b.stream.carbon("team@example.com", carbonXml("received", GW, "team@example.com/keyline", "j1", "for the team"))
        assertEquals(1, b.client.texts.value.size)
        b.stream.carbon(ME, carbonXml("received", GW, "team@example.com/keyline", "j2", "line one's identity is forged here"))
        assertEquals(1, b.client.texts.value.size)
        a.stream.carbon("team@example.com", carbonXml("received", GW, "$ME/keyline", "j3", "line two's identity is forged here"))
        assertTrue(a.client.texts.value.isEmpty())
    }

    @Test fun answered_elsewhere_on_a_joined_line_ends_only_that_lines_ring() {
        val (_, a, b) = twoLines()
        a.stream.jmi(GW, propose("same")); b.stream.jmi(GW, propose("same"))
        b.stream.carbon("team@example.com", carbonXml("sent", "team@example.com/phone2", GW_BARE, null, null, extra = jmi("proceed", "same")))
        assertEquals(JmpCall.State.ENDED, b.calls.call.value!!.state)
        assertEquals(JmpCall.State.INCOMING, a.calls.call.value!!.state)
        assertEquals(0, b.client.missedUnread)
    }

    @Test fun a_call_rings_on_one_line_and_the_screen_binds_to_that_line() {
        val known = listOf("line-1", "line-2")
        assertEquals("line-2", PhoneLinkCallLine.resolve("line-2", "line-1", "line-1", known))
        assertEquals("line-2", PhoneLinkCallLine.resolve(null, "line-2", "line-1", known))
        assertEquals("line-1", PhoneLinkCallLine.resolve(null, null, "line-1", known))
        assertEquals("line-1", PhoneLinkCallLine.resolve("gone", "gone", "line-1", known))
        assertEquals("line-1", PhoneLinkCallLine.resolve(null, null, "removed", known))
        assertEquals("line-1", PhoneLinkCallLine.resolve("", "", "", known))
    }

    @Test fun the_call_screen_never_leaves_a_live_call_for_another_line() {
        assertTrue(PhoneLinkCallLine.shouldRebind(null, "line-2", false, false))
        assertTrue(PhoneLinkCallLine.shouldRebind("line-1", "line-2", false, false))
        assertFalse("live call on line 1", PhoneLinkCallLine.shouldRebind("line-1", "line-2", true, false))
        assertTrue("line 2 is ringing", PhoneLinkCallLine.shouldRebind("line-1", "line-2", true, true))
        assertFalse(PhoneLinkCallLine.shouldRebind("line-1", "line-1", false, true))
    }

    // ---------------------------------------------------------------- notifications

    private fun note(line: String = "L1", multi: Boolean = true, missed: Boolean = false) =
        PhoneLineNote(line, "(555) 010-0101", multi, THREAD, "Sam", "secret words", missed)

    @Test fun notification_ids_differ_by_line_and_by_thread() {
        val ids = setOf(
            PhoneLineNoteIds.textId("L1", THREAD), PhoneLineNoteIds.textId("L2", THREAD), PhoneLineNoteIds.textId("L1", "+15555550199"),
            PhoneLineNoteIds.missedId("L1", THREAD), PhoneLineNoteIds.missedId("L2", THREAD),
        )
        assertEquals(5, ids.size)
        assertEquals(PhoneLineNoteIds.textId("L1", THREAD), PhoneLineNoteIds.textId("L1", THREAD))
        val taps = setOf(PhoneLineNoteIds.tapCode("L1", THREAD, false), PhoneLineNoteIds.tapCode("L2", THREAD, false), PhoneLineNoteIds.tapCode("L1", THREAD, true), PhoneLineNoteIds.tapCode("L2", THREAD, true))
        assertEquals(4, taps.size)
    }

    @Test fun the_receiving_line_is_named_only_with_more_than_one_line_and_never_when_previews_are_hidden() {
        assertEquals("To (555) 010-0101", PhoneLineNoteIds.lineSubtext(note(multi = true), hidden = false))
        assertNull(PhoneLineNoteIds.lineSubtext(note(multi = false), hidden = false))
        assertNull(PhoneLineNoteIds.lineSubtext(note(multi = true), hidden = true))
    }

    @Test fun hidden_and_lock_screen_settings_hide_the_sender_and_the_text() {
        val n = note()
        assertEquals("Sam", PhoneLineNoteIds.title(n, false)); assertEquals(PhoneLineNoteIds.HIDDEN_TITLE, PhoneLineNoteIds.title(n, true))
        assertEquals("secret words", PhoneLineNoteIds.body(n, hidden = false, showText = true))
        assertEquals(PhoneLineNoteIds.HIDDEN_BODY, PhoneLineNoteIds.body(n, hidden = false, showText = false))
        assertEquals(PhoneLineNoteIds.HIDDEN_BODY, PhoneLineNoteIds.body(n, hidden = true, showText = true))
        assertEquals(PhoneLineNoteIds.MISSED_BODY, PhoneLineNoteIds.body(note(missed = true), hidden = false, showText = true))
        assertFalse(PhoneLineNoteIds.body(note(missed = true), hidden = true, showText = true).contains("secret"))
    }

    @Test fun line_counts_total_adds_texts_and_missed_calls() {
        assertEquals(5, LineCounts(3, 2).total); assertEquals(0, LineCounts(0, 0).total)
    }
}

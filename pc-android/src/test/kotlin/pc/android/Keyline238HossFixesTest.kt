package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.packet.StanzaError
import org.jxmpp.jid.impl.JidCreate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelink.jmp.call.JmpCallListener
import pc.android.ui.PcTheme
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * KeyLine 2.2.38 review fixes (7). Made-up data only (555 numbers, example.com). Fix 1 to 6 are pure logic or Robolectric; the entry-on
 * wiring is source-checked here and compiled in the android module (Keyline238HossFixesWiringTest).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class Keyline238HossFixesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    companion object {
        const val ME = "me@example.com"
        const val GW = "+15555550142@cheogram.com/CHEOGRAM%gw1"
        const val GW_BARE = "+15555550142@cheogram.com"
        fun jmi(el: String, sid: String) = "<$el xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
        fun propose(sid: String) = "<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'/></propose>"
        fun carbonXml(kind: String, from: String, to: String, id: String?, body: String?, stamp: String? = null, extra: String = "") =
            "<$kind xmlns='urn:xmpp:carbons:2'><forwarded xmlns='urn:xmpp:forward:0'>" +
                (if (stamp != null) "<delay xmlns='urn:xmpp:delay' stamp='$stamp'/>" else "") +
                "<message xmlns='jabber:client' from='$from' to='$to' type='chat'" + (if (id != null) " id='$id'" else "") + ">" +
                (if (body != null) "<body>$body</body>" else "") + extra + "</message></forwarded></$kind>"
        fun src(p: String): String = listOf(File(p), File("pc-android/$p"), File("../pc-android/$p")).first { it.exists() }.readText()
    }

    private class Rig(jid: String = ME, dir: File = Files.createTempDirectory("kl238fx").toFile(), val vault: JmpVault = JmpVault(dir, SoftWrapper())) {
        val stream = FakeJmpStream().also { it.own = "$jid/keyline" }
        var now = 5_000_000L
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { now },
            sleep = { _ -> val g = CompletableDeferred<Unit>(); gates += g; g.await() }, newId = { "id" + System.nanoTime() }).also { it.externalKeepAlive = true }
        val calls get() = client.calls
        init {
            if (vault.account() == null) vault.saveAccount(JmpAccount(jid, "pw"))
            client.start(JmpNet()); now += 1000
        }
        fun fireTimers() { val g = ArrayList(gates); gates.clear(); g.forEach { it.complete(Unit) } }
    }

    // ================================================================ 1. carbons are switched on for the ACCOUNT

    @Test fun fix1_the_enable_request_goes_to_our_own_bare_jid_and_the_check_to_the_server() {
        val r = Rig()
        assertTrue(r.client.carbonsOn)
        assertEquals("disco#info check stays on the server domain", "example.com", r.stream.carbonTos.first())
        assertEquals("enable goes to our own bare JID (no resource, not the domain)", ME, r.stream.carbonTos.last())
        assertEquals(2, r.stream.carbonTos.size)
    }

    @Test fun fix1_a_joined_line_enables_on_its_own_account() {
        val r = Rig(jid = "team@example.com")
        assertEquals("team@example.com", r.stream.carbonTos.last())
    }

    private fun enableRequest() = RawIq.request("<enable xmlns='urn:xmpp:carbons:2'/>").apply { to = JidCreate.from(ME); type = IQ.Type.set }
    private val ownFull = JidCreate.from("$ME/keyline")
    private fun reply(req: IQ, from: String?, error: Boolean = false): IQ =
        (if (error) IQ.createErrorResponse(req, StanzaError.Condition.service_unavailable) else IQ.createResultIQ(req)).also { it.from = from?.let { f -> JidCreate.from(f) } }

    @Test fun fix1_reply_filter_for_a_request_to_our_own_account() {
        SmackJmpTransport.setup(null)
        val req = enableRequest()
        val f = SmackJmpRegistrar.replyFilter(req, allowNoFrom = false, ownAccount = ownFull)
        assertTrue("from our bare JID", f.accept(reply(req, ME)))
        assertTrue("no from (servers answer for the account)", f.accept(reply(req, null)))
        assertTrue("an error from our bare JID is a real answer (it then fails safely)", f.accept(reply(req, ME, error = true)))
        assertTrue("an error with no from", f.accept(reply(req, null, error = true)))
        assertFalse("from the server domain", f.accept(reply(req, "example.com")))
        assertFalse("from a stranger", f.accept(reply(req, "mallory@evil.example")))
        assertFalse("a stranger's error", f.accept(reply(req, "mallory@evil.example", error = true)))
        assertFalse("from one of our full JIDs", f.accept(reply(req, "$ME/phone2")))
        assertFalse("from a look-alike", f.accept(reply(req, "me@example.com.evil.example")))
        val other = RawIq.request("<enable xmlns='urn:xmpp:carbons:2'/>").apply { to = JidCreate.from(ME); type = IQ.Type.set }
        assertFalse("a reply to a different request id", f.accept(reply(other, ME)))
        val get = IQ.createResultIQ(req) as IQ; get.from = JidCreate.from(ME); get.type = IQ.Type.get
        assertFalse("not a result or error", f.accept(get))
    }

    @Test fun fix1_every_other_request_keeps_the_strict_filter() {
        SmackJmpTransport.setup(null)
        val domainReq = RawIq.request("<command xmlns='http://jabber.org/protocol/commands' node='x'/>").apply { to = JidCreate.from("cheogram.com"); type = IQ.Type.set }
        val f = SmackJmpRegistrar.replyFilter(domainReq, allowNoFrom = false, ownAccount = ownFull)
        assertFalse("no from is still rejected for a request to a server", f.accept(reply(domainReq, null)))
        assertTrue(f.accept(reply(domainReq, "cheogram.com/CHEOGRAM%x")))
        assertFalse(f.accept(reply(domainReq, "mallory@evil.example")))
        val strangerReq = RawIq.request("<x xmlns='urn:x'/>").apply { to = JidCreate.from("bob@example.org"); type = IQ.Type.get }
        val g = SmackJmpRegistrar.replyFilter(strangerReq, allowNoFrom = false, ownAccount = ownFull)
        assertFalse(g.accept(reply(strangerReq, null))); assertTrue(g.accept(reply(strangerReq, "bob@example.org/res")))
        // no own account known: exactly the old behaviour
        val old = SmackJmpRegistrar.replyFilter(domainReq, allowNoFrom = false)
        assertFalse(old.accept(reply(domainReq, null))); assertTrue(SmackJmpRegistrar.replyFilter(domainReq).accept(reply(domainReq, null)))
        val a = SmackJmpRegistrar.replyFilter(enableRequest(), allowNoFrom = false, ownAccount = null)
        assertFalse("without an own account a bare-JID request is strict too", a.accept(reply(enableRequest(), null)))
    }

    @Test fun fix1_the_transport_uses_the_own_account_filter_only_there() {
        val t = src("src/phonelink/kotlin/pc/android/phonelink/jmp/SmackJmpTransport.kt")
        assertTrue(t.contains("SmackJmpRegistrar.replyFilter(req, allowNoFrom = false, ownAccount = c.user)"))
        assertEquals("sign-up keeps its own filter", 1, Regex("replyFilter\\(").findAll(t).count())
    }

    @Test fun fix1_a_rejected_or_failed_reply_leaves_sign_in_and_texts_alone() {
        // a reply the filter rejects makes the request time out; an error reply raises. Both are swallowed off the connect path.
        val r1 = Rig(); r1.stream.carbonsAdvertised = true
        val r2 = FakeJmpStream().also { it.own = "$ME/keyline"; it.carbonIqHook = { x -> if (x.startsWith("<enable")) throw java.net.SocketTimeoutException("no reply") } }
        val vault = JmpVault(Files.createTempDirectory("kl238fx2").toFile(), SoftWrapper()).also { it.saveAccount(JmpAccount(ME, "pw")) }
        val c = JmpClient(r2, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }).also { it.externalKeepAlive = true }
        c.start(JmpNet())
        assertEquals(JmpClient.Status.ONLINE, c.status.value); assertFalse(c.carbonsOn); assertEquals(1, r2.connects)
        assertNotNull(c.send("5555550142", "still works")); assertEquals(1, r2.sent.size)
        assertEquals(JmpClient.Status.ONLINE, r1.client.status.value)
    }

    // ================================================================ 2. exact bare JID

    @Test fun fix2_only_the_exact_bare_jid_is_ours() {
        assertTrue(JmpCarbons.fromUs(ME, ME)); assertTrue(JmpCarbons.fromUs(ME, "$ME/keyline"))
        assertTrue("case does not matter in a JID", JmpCarbons.fromUs("Me@Example.com", ME))
        assertFalse(JmpCarbons.fromUs("$ME/phone2", ME)); assertFalse(JmpCarbons.fromUs("$ME/", ME)); assertFalse(JmpCarbons.fromUs("example.com", ME))
        assertFalse(JmpCarbons.fromUs(null, ME)); assertFalse(JmpCarbons.fromUs("", ME)); assertFalse(JmpCarbons.fromUs(ME, null)); assertFalse(JmpCarbons.fromUs(ME, ""))
        assertNull(JmpCarbons.parse("$ME/phone2", ME, carbonXml("received", GW, "$ME/keyline", "x", "hi")))
        assertNotNull(JmpCarbons.parse(ME, ME, carbonXml("received", GW, "$ME/keyline", "x", "hi")))
        val r = Rig()
        r.stream.carbon("$ME/phone2", carbonXml("received", GW, "$ME/keyline", "n1", "from a resource"))
        assertTrue(r.client.texts.value.isEmpty())
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", "n2", "from the account"))
        assertEquals(listOf("from the account"), r.client.texts.value.map { it.body })
    }

    // ================================================================ 3. a delay stamp on the OUTER message

    @Test fun fix3_an_outer_delayed_carbon_never_rings_but_its_text_still_shows() {
        val r = Rig()
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", null, null, extra = propose("old1")), outerDelayed = true)
        assertNull("no ring from a stored copy", r.calls.call.value); assertTrue(r.client.callLog.value.isEmpty())
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", "t1", "stored text"), outerDelayed = true)
        assertEquals(listOf("stored text"), r.client.texts.value.map { it.body })
        r.stream.carbon(ME, carbonXml("received", GW, "$ME/keyline", null, null, extra = propose("live1")), outerDelayed = false)
        assertEquals("a live copy still rings", JmpCall.State.INCOMING, r.calls.call.value!!.state)
    }

    @Test fun fix3_a_stored_sent_copy_does_not_end_a_live_ring() {
        val r = Rig()
        r.stream.jmi(GW, propose("live2"))
        r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("proceed", "live2")), outerDelayed = true)
        assertEquals(JmpCall.State.INCOMING, r.calls.call.value!!.state)
    }

    @Test fun fix3_the_transport_passes_the_outer_delay_to_the_client() {
        val t = src("src/phonelink/kotlin/pc/android/phonelink/jmp/SmackJmpTransport.kt")
        assertTrue(t.contains("val outerDelayed = m.getExtension(DELAY_QNAME) != null"))
        assertTrue(t.contains("listener?.onCarbon(from, it.toXML().toString(), outerDelayed)"))
    }

    // ================================================================ 4. the ringing line marker

    private fun ringRig(line: String): Rig {
        val r = Rig(); r.calls.listener = JmpCallListener { call, prev ->
            when (JmpRuntime.ringEvent(call, prev)) { JmpRuntime.RingEvent.START -> JmpRuntime.noteRingStart(line); JmpRuntime.RingEvent.END -> JmpRuntime.noteRingEnd(line); else -> {} }
        }
        return r
    }

    private fun resetRing() { JmpRuntime.noteRingStart("x"); JmpRuntime.noteRingEnd("x") }

    @Test fun fix4_the_marker_clears_when_that_line_stops_ringing_however_it_ended() {
        resetRing()
        val ways: List<Pair<String, (Rig) -> Unit>> = listOf(
            "declined here" to { r -> r.calls.decline() },
            "caller hung up" to { r -> r.stream.jmi(GW, jmi("retract", "w")) },
            "answered elsewhere" to { r -> r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("proceed", "w"))) },
            "declined elsewhere" to { r -> r.stream.carbon(ME, carbonXml("sent", "$ME/phone2", GW_BARE, null, null, extra = jmi("reject", "w"))) },
            "ring timeout" to { r -> r.fireTimers() },
        )
        for ((name, end) in ways) {
            val r = ringRig("line-1")
            r.stream.jmi(GW, propose("w"))
            assertEquals("$name: ringing", "line-1", JmpRuntime.ringingLineId)
            end(r)
            assertEquals("$name: cleared", JmpCall.State.ENDED, r.calls.call.value?.state ?: JmpCall.State.ENDED)
            assertNull("$name: marker cleared", JmpRuntime.ringingLineId)
        }
    }

    @Test fun fix4_an_older_ending_never_clears_a_newer_ring_on_another_line() {
        resetRing()
        JmpRuntime.noteRingStart("line-1"); JmpRuntime.noteRingStart("line-2")
        JmpRuntime.noteRingEnd("line-1")
        assertEquals("line-2", JmpRuntime.ringingLineId)
        JmpRuntime.noteRingEnd("line-2"); assertNull(JmpRuntime.ringingLineId)
        JmpRuntime.noteRingEnd("line-2"); assertNull(JmpRuntime.ringingLineId)
    }

    @Test fun fix4_two_real_lines_ring_in_turn() {
        resetRing()
        val a = ringRig("line-1"); val b = ringRig("line-2")
        a.stream.jmi(GW, propose("a1")); assertEquals("line-1", JmpRuntime.ringingLineId)
        b.stream.jmi(GW, propose("b1")); assertEquals("line-2", JmpRuntime.ringingLineId)
        a.stream.jmi(GW, jmi("retract", "a1")); assertEquals("line 1's end keeps line 2's ring", "line-2", JmpRuntime.ringingLineId)
        b.stream.jmi(GW, jmi("retract", "b1")); assertNull(JmpRuntime.ringingLineId)
    }

    @Test fun fix4_sign_out_and_the_runtime_listener_use_the_same_rules() {
        val rt = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt")
        assertTrue(rt.contains("ringEvent(call, prev) == RingEvent.START")); assertTrue(rt.contains("ringEvent(call, prev) == RingEvent.END"))
        assertTrue("sign-out clears", rt.substringAfter("fun removeLine(").substringBefore("fun totalUnreadCount").contains("noteRingEnd(lineId)"))
        assertTrue(rt.substringAfter("RingEvent.END").substringBefore("ring(null, lineId)").contains("noteRingEnd(lineId)"))
        assertEquals("the marker is only set inside noteRingStart", 1, Regex("ringingLineId = lineId").findAll(rt).count())
    }

    // ================================================================ 5. Calls viewed per line

    private fun missCall(r: Rig, sid: String) { r.stream.jmi(GW, propose(sid)); r.now += 1000; r.stream.jmi(GW, jmi("retract", sid)); r.now += 1000 }

    @Test fun fix5_marking_one_line_viewed_leaves_the_other_lines_missed_calls() {
        val a = Rig(); val b = Rig(jid = "team@example.com")
        missCall(a, "p1"); missCall(b, "q1"); missCall(b, "q2")
        assertEquals(1, a.client.missedUnread); assertEquals(2, b.client.missedUnread)
        a.client.markCallsViewed()
        assertEquals(0, a.client.missedUnread); assertEquals("line 2 untouched", 2, b.client.missedUnread)
        b.client.markCallsViewed(); assertEquals(0, b.client.missedUnread)
        missCall(a, "p2"); assertEquals(1, a.client.missedUnread); assertEquals(0, b.client.missedUnread)
    }

    private fun chip(id: String, sel: Boolean) = PhoneLineChip(id, "($id)", sel, 0)

    @Test fun fix5_the_calls_tab_reports_the_line_it_shows_and_again_when_the_line_changes() {
        val viewed = mutableListOf<String?>()
        rule.setContent {
            KeylineTheme { var sel by remember { mutableStateOf("l1") }; var tab by remember { mutableStateOf(PhoneTab.CALLS) }
                PhoneLinkTabsScreen(tab, { tab = it }, {}, JmpClient.Status.ONLINE, listOf(chip("l1", sel == "l1"), chip("l2", sel == "l2")), { sel = it }, "($sel)", false, {},
                    TabsFixture.texts, TabsFixture.marks, TabsFixture.calls, 0, 0, {}, {}, { viewed += it }, null, setup = { Box(Modifier.fillMaxSize()) })
            }
        }
        // The badge fix may report the shown line again (resume, call list change); every report must name the shown line.
        rule.waitForIdle(); assertTrue(viewed.isNotEmpty()); assertEquals(setOf<String?>("l1"), viewed.toSet())
        rule.onNodeWithTag("kl-pt-line-l2").performClick(); rule.waitForIdle()
        assertEquals("l2", viewed.last()); val afterL2 = viewed.size
        rule.onNodeWithTag("kl-pt-tab-texts").performClick(); rule.waitForIdle()
        assertEquals("the Texts tab views nothing", afterL2, viewed.size)
        rule.onNodeWithTag("kl-pt-line-l1").performClick(); rule.waitForIdle()
        assertEquals("still on Texts", afterL2, viewed.size)
        rule.onNodeWithTag("kl-pt-tab-calls").performClick(); rule.waitForIdle()
        assertTrue(viewed.size > afterL2); assertEquals("l1", viewed.last())
        assertEquals(setOf<String?>("l1", "l2"), viewed.toSet())
    }

    @Test fun fix5_the_runtime_has_no_mark_all_and_the_host_marks_the_shown_line() {
        val rt = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt")
        assertFalse(rt.contains("markAllCallsViewed")); assertTrue(rt.contains("fun markCallsViewed(ctx: Context, lineId: String)"))
        val e = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertFalse(e.contains("markAllCallsViewed")); assertTrue(e.contains("JmpRuntime.markCallsViewed(ctx, id)")); assertTrue(e.contains("onCallsViewed = { shown -> (shown ?: activeLine?.id)"))
        assertTrue(src("src/phonelink/kotlin/pc/android/phonelink/PhoneLinkTabs.kt").contains("LaunchedEffect(shownLine, calls.size, calls.lastOrNull()) { callsViewed(shownLine) }"))
    }

    // ================================================================ 6. read marks under one lock

    @Test fun fix6_reading_threads_and_viewing_calls_at_the_same_time_lose_no_mark() {
        val dir = Files.createTempDirectory("kl238lock").toFile(); val w = SoftWrapper()
        val vault = JmpVault(dir, w).also { it.saveAccount(JmpAccount(ME, "pw")) }
        val tick = AtomicLong(10_000_000L)
        val client = JmpClient(FakeJmpStream(), vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { tick.incrementAndGet() })
        val n = 150; val go = CountDownLatch(1); val done = CountDownLatch(3)
        fun worker(body: () -> Unit) = Thread { go.await(); body(); done.countDown() }.apply { start() }
        worker { for (i in 0 until n) client.markRead("+1555555" + (1000 + i)) }
        worker { for (i in 0 until n) client.markRead("+1555556" + (1000 + i)) }
        worker { for (i in 0 until n) client.markCallsViewed() }
        go.countDown()
        assertTrue("no deadlock", done.await(60, TimeUnit.SECONDS))
        val live = client.readMarks.value; val saved = vault.readMarks()!!
        assertEquals("the saved marks are the marks in memory", live, saved)
        assertEquals("every thread kept its mark", 2 * n, live.keys.count { it.startsWith("+1555555") || it.startsWith("+1555556") })
        assertTrue(live.containsKey(JmpCallLog.CALLS_MARK))
        assertEquals(JmpClient(FakeJmpStream(), JmpVault(dir, w), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }).readMarks.value, live)
    }

    @Test fun fix6_both_updates_are_under_the_same_lock_and_the_alert_callback_runs_outside_it() {
        val c = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpClient.kt")
        val mr = c.substringAfter("fun markRead(thread: String) {").substringBefore("/** 2.2.38: call history")
        assertTrue(mr.contains("synchronized(lock) {")); assertTrue(mr.indexOf("synchronized(lock)") < mr.indexOf("vault.saveReadMarks(m)"))
        assertTrue("the notification callback runs after the lock is released", mr.contains("        }\n        clearThreadNotification(thread)"))
        val ct = c.substringAfter("private fun clearThreadNotification(thread: String) {").substringBefore("\n    }")
        assertTrue(ct.contains("callback(thread)"))
        val cv = c.substringAfter("fun markCallsViewed() {").substringBefore("private fun recordCall")
        assertTrue(cv.contains("synchronized(lock) {")); assertTrue(cv.indexOf("synchronized(lock)") < cv.indexOf("vault.saveReadMarks(m)"))
    }

    // ================================================================ 7. opening screen and a pending order

    private val progress = { step: GetNumberStep -> GetNumberProgress(step = step, e164 = "+15555550142", pretty = "(555) 555-0142") }

    @Test fun fix7_start_screen_for_every_combination() {
        val steps = listOf(GetNumberStep.COSTS, GetNumberStep.PAY_KEYLINE, GetNumberStep.JMP_SETUP, GetNumberStep.PAY_JMP, GetNumberStep.DONE)
        for (s in steps) {
            val pending = PhoneLinkLanding.hasPendingOrder(progress(s)); assertTrue(s.name, pending)
            assertEquals("working line + $s: tabs", 0, PhoneLinkLanding.startScreen(true, true, pending))
            assertEquals("no line + $s: the order resumes as before", 10, PhoneLinkLanding.startScreen(true, false, pending))
        }
        assertFalse("picking is not an order", PhoneLinkLanding.hasPendingOrder(progress(GetNumberStep.PICK)))
        assertFalse("no number picked", PhoneLinkLanding.hasPendingOrder(GetNumberProgress(step = GetNumberStep.JMP_SETUP)))
        assertEquals(0, PhoneLinkLanding.startScreen(true, true, false)); assertEquals(0, PhoneLinkLanding.startScreen(true, false, false))
        assertEquals("locked: the flow, as before", 10, PhoneLinkLanding.startScreen(false, false, false)); assertEquals(10, PhoneLinkLanding.startScreen(false, true, true))
    }

    @Test fun fix7_a_pending_order_survives_a_restart_untouched_and_still_resumes_without_a_line() {
        val dir = Files.createTempDirectory("kl238order").toFile(); val w = SoftWrapper()
        for (s in listOf(GetNumberStep.PAY_JMP, GetNumberStep.DONE)) {
            GetNumberProgressStore(dir, w).save(progress(s).copy(jmpPayUrl = if (s == GetNumberStep.PAY_JMP) "https://pay.example.com/x" else "", jmpPayOpened = true, jmpDeposit = "$20.00"))
            val bytes = File(dir, GetNumberProgressStore.FILE).readBytes().toList()
            // restart: new store object, same file
            val loaded = GetNumberProgressStore(dir, w).load()!!
            assertEquals(s, loaded.step); assertEquals("+15555550142", loaded.e164); assertTrue(loaded.jmpPayOpened); assertEquals("$20.00", loaded.jmpDeposit)
            assertEquals("working line: tabs, order kept", 0, PhoneLinkLanding.startScreen(true, true, PhoneLinkLanding.hasPendingOrder(loaded)))
            assertEquals("no line: order resumes", 10, PhoneLinkLanding.startScreen(true, false, PhoneLinkLanding.hasPendingOrder(loaded)))
            assertEquals("deciding the screen wrote nothing", bytes, File(dir, GetNumberProgressStore.FILE).readBytes().toList())
        }
    }

    @Test fun fix7_the_host_decides_from_saved_state_and_never_clears_a_pending_order() {
        val e = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertTrue(e.contains("PhoneLinkLanding.startScreen(valid, runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false), PhoneLinkLanding.hasPendingOrder(gn))"))
        assertFalse(e.contains("if (gn.hasNumber && gn.step != GetNumberStep.PICK) 10 else 0"))
        assertTrue(e.contains("onAddNumber = { openAddNumber { if (!PhoneLinkLanding.hasPendingOrder(gn)) clearGn(); screen = 10 } }"))
        assertTrue(e.contains("pendingOrder = if (PhoneLinkLanding.hasPendingOrder(gn)) pc.android.phonelink.PendingOrderUi(gn.pretty, gn.step == GetNumberStep.DONE) { screen = 10 } else null"))
        // the only places that clear it are the finish screen's three buttons and the unguarded add-number path is gone
        val clears = Regex("clearGn\\(\\)").findAll(e).count()
        assertTrue("clearGn calls: definition, three finish buttons, guarded add-number ($clears)", clears == 5)
    }

    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now0 = 1_796_112_000L
    private val licence = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now0 + 365 * 86_400L), now0, pc.license.PremiumLicense.publicKeyOf(seed))

    private fun setupWith(order: PendingOrderUi?, withLine: Boolean = true) {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                JmpActivateScreen(licence, {}, {}, {}, opener = LinkOpener { }, onGetNumber = {}, lines = if (withLine) listOf(TabsFixture.lineUi()) else emptyList(), onAddNumber = {}, onRefer = {},
                    jmp = JmpStepUi(JmpClient.Status.ONLINE, null, { _, _ -> }, {}, {}, {}), embedded = true, pendingOrder = order)
            } } }
        }
    }

    @Test fun fix7_setup_shows_the_order_row_for_unfinished_and_finished_orders_and_hides_it_otherwise() {
        var opened = 0
        setupWith(PendingOrderUi("(555) 555-0142", false) { opened++ })
        rule.onNodeWithTag("kl-pl-order").assertIsDisplayed()
        rule.onNodeWithText(PhoneLinkCopy.ORDER_TITLE).assertIsDisplayed(); rule.onNodeWithTag("kl-pl-order-number").assertTextEquals("(555) 555-0142")
        rule.onNodeWithTag("kl-pl-order-go").assertTextEquals(PhoneLinkCopy.ORDER_CONTINUE).performClick(); assertEquals(1, opened)
        // the rest of Setup is still there
        rule.onNodeWithTag("kl-pl-lines").assertExists(); rule.onNodeWithTag("kl-pl-add-number").assertExists()
    }

    @Test fun fix7_a_finished_order_says_finish() {
        setupWith(PendingOrderUi("(555) 555-0142", true) { })
        rule.onNodeWithText(PhoneLinkCopy.ORDER_DONE_TITLE).assertIsDisplayed(); rule.onNodeWithTag("kl-pl-order-go").assertTextEquals(PhoneLinkCopy.ORDER_FINISH)
    }

    @Test fun fix7_no_order_no_row() {
        setupWith(null); rule.onNodeWithTag("kl-pl-order").assertDoesNotExist(); rule.onNodeWithTag("kl-pl-lines").assertExists()
    }

    @Test fun fix7_the_new_words_pass_the_copy_rules() {
        listOf(PhoneLinkCopy.ORDER_TITLE, PhoneLinkCopy.ORDER_DONE_TITLE, PhoneLinkCopy.ORDER_CONTINUE, PhoneLinkCopy.ORDER_FINISH).forEach { s ->
            assertFalse(s, Regex("your number|\\bown\\b|lifetime|cheogram|numberbarn|simplex|end-to-end|\\$", RegexOption.IGNORE_CASE).containsMatchIn(s))
            assertTrue(s, s in PhoneLinkCopy.ALL)
        }
    }

    @Test fun fix7_render_for_the_picture() {
        val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        setupWith(PendingOrderUi("(555) 555-0142", false) { })
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "setup-pending-order.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}

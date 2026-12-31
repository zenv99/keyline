package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.*
import java.nio.file.Files

/** My Number calls: local ICE candidates never reach JMP before our session-initiate / session-accept is accepted,
 *  and leaving the call screen does not end a live call. */
class KeylineCallFix3Test {
    companion object {
        const val GW = "+13055550142@cheogram.com/sip"
        val OFFER = PhoneLinkJmpCallTest.OFFER
        val CAND = PhoneLinkJmpCallTest.CAND
        fun jmi(el: String, sid: String) = "<$el xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
    }

    private class Rig {
        val stream = FakeJmpStream()
        val vault = JmpVault(Files.createTempDirectory("klcallfix3").toFile(), SoftWrapper())
        var n = 0
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { 5_000_000L },
            newId = { "id" + (n++) })
        val calls get() = client.calls
        val engine = PhoneLinkJmpCallTest.FakeEngine()
        init {
            client.externalKeepAlive = true
            vault.saveAccount(JmpAccount("me@example.com", "pw"))
            client.start(JmpNet())
            calls.attach(engine)
        }
        fun actions() = stream.jingles.map { JingleXml.parse(it.second).action }
    }

    @Test fun candidate_arriving_while_session_initiate_is_in_flight_waits_until_it_is_accepted() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.calls.call.value!!.sid
        r.stream.jmi(GW, jmi("proceed", sid))
        // The browser reports a local candidate while the session-initiate IQ is still waiting for JMP's reply.
        var fired = false
        r.engine.events!!.let { ev ->
            jingleHook = { if (!fired) { fired = true; ev.onLocalCandidate(CAND, "0") } }
        }
        r.engine.events!!.onLocalOffer(OFFER)
        jingleHook = null
        assertTrue("candidate fired during session-initiate", fired)
        assertEquals(listOf("session-initiate", "transport-info"), r.actions())
        assertEquals(JmpCall.State.CONNECTING, r.calls.call.value!!.state)
    }

    @Test fun candidates_after_the_accepted_session_initiate_go_out_in_order() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.calls.call.value!!.sid
        r.stream.jmi(GW, jmi("proceed", sid))
        r.engine.events!!.onLocalCandidate(CAND, "0")   // before the offer: queued as before
        r.engine.events!!.onLocalOffer(OFFER)
        r.engine.events!!.onLocalCandidate(CAND.replace("46154", "46155"), "0")
        assertEquals(listOf("session-initiate", "transport-info", "transport-info"), r.actions())
    }

    @Test fun refused_session_initiate_sends_no_candidates_afterwards() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.calls.call.value!!.sid
        r.stream.jmi(GW, jmi("proceed", sid))
        r.engine.events!!.onLocalCandidate(CAND, "0")
        r.stream.jingleError = "service-unavailable"
        r.engine.events!!.onLocalOffer(OFFER)
        r.engine.events!!.onLocalCandidate(CAND, "0")
        assertEquals(listOf("session-initiate"), r.actions())
        assertEquals(JmpCall.State.FAILED, r.calls.call.value!!.state)
    }

    private fun src(path: String) = (java.io.File(path).takeIf { it.exists() } ?: java.io.File("../pc-android/$path")).readText()

    @Test fun leaving_the_call_screen_does_not_hang_up_or_destroy_a_live_call() {
        val a = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
        val destroy = a.substring(a.indexOf("override fun onDestroy()"), a.indexOf("companion object"))
        assertFalse("onDestroy must not hang up a live call", destroy.contains("hangUp"))
        assertFalse("onDestroy must not destroy the call WebView of a live call", destroy.contains("e.destroy()"))
        assertTrue(destroy.contains("PhoneLinkCallKeeper.callLive"))
        assertTrue(a.contains("PhoneLinkCallKeeper.engineFor(this, lineIdNow())"))
        assertTrue(a.contains("PhoneLinkCallService.start(this, lineIdNow())"))
        val k = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallKeeper.kt")
        assertTrue(k.contains("WebViewCallEngine(ctx.applicationContext)"))
        assertTrue(k.contains("Call in progress"))
        val m = src("src/main/AndroidManifest.xml")
        assertTrue(m.contains("pc.android.phonelinkentry.PhoneLinkCallService"))
    }

    @Test fun swipe_down_minimizes_and_the_in_app_bar_and_notification_return_to_the_call() {
        val a = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
        assertTrue(a.contains("detectVerticalDragGestures("))
        assertTrue(a.contains("if (dy > 80.dp.toPx() && calls.call.value?.live == true) minimize()"))
        val min = a.substring(a.indexOf("private fun minimize()"), a.indexOf("override fun onResume()"))
        assertTrue(min.contains("moveTaskToBack(true)"))
        assertFalse(min.contains("hangUp"))
        assertFalse(min.contains("finish()"))
        val bar = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallBar.kt")
        assertTrue(bar.contains("\"Tap to return\""))
        assertTrue(bar.contains("!shown"))
        assertTrue(bar.contains("PhoneLinkCallActivity.ACTION_SHOW"))
        val off = src("src/phonelink/entry-off/kotlin/pc/android/phonelinkentry/PhoneLinkCallBar.kt")
        assertTrue(off.contains("fun PhoneLinkCallBarLayout"))
        val app = (java.io.File("../src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/App.kt").takeIf { it.exists() }
            ?: java.io.File("src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/App.kt")).readText()
        assertTrue(app.contains("pc.android.phonelinkentry.PhoneLinkCallBarLayout {"))
        val k = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallKeeper.kt")
        assertTrue(k.contains("\"Return\""))
        assertTrue(k.contains("\"End\""))
        assertTrue(k.contains("override fun onTaskRemoved"))
        assertTrue(k.contains("PhoneLinkCallKeeper.hangUpLive(this, intent"))
        val m = src("src/main/AndroidManifest.xml")
        assertTrue(m.contains("android:stopWithTask=\"false\""))
    }
}


/** Test hook: runs when a jingle IQ is sent, before it is recorded. */
var jingleHook: (() -> Unit)? = null

package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelink.jmp.call.JmpCallManager
import pc.android.phonelink.jmp.call.JmpCallSignaling

/** Declining a call on one phone stops the ring on the other phone sharing the line, with or without Message Carbons. Made-up data. */
class Keyline239DeclineTest {
    // ------------------------------------------------------------------ decline reaches the other phone

    private class Sig(override val ownJid: String?) : JmpCallSignaling {
        val jmi = mutableListOf<Pair<String, String>>()
        override fun sendJmi(toJid: String, childXml: String) { jmi += toJid to childXml }
        override fun jingle(toJid: String, childXml: String) {}
    }
    private fun mgr(sig: Sig) = JmpCallManager(sig, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, sleep = { _ -> CompletableDeferred<Unit>().await() })
    private val GW = "+15555550142@cheogram.com/CHEOGRAM%gw1"
    private fun propose(sid: String) = "<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'/></propose>"

    @Test fun declining_tells_the_caller_and_our_own_account_so_the_other_phone_stops() {
        val sa = Sig("me@example.com/keyline-aaaaaaaa"); val sb = Sig("me@example.com/keyline-bbbbbbbb")
        val a = mgr(sa); val b = mgr(sb)
        a.onJmi(GW, propose("s1")); b.onJmi(GW, propose("s1"))
        assertEquals(JmpCall.State.INCOMING, a.call.value!!.state); assertEquals(JmpCall.State.INCOMING, b.call.value!!.state)
        a.decline()
        assertTrue("caller told", sa.jmi.any { it.first == GW && it.second.contains("<reject") && it.second.contains("decline") })
        val own = sa.jmi.firstOrNull { it.first == "me@example.com" && it.second.contains("<reject") }
        assertNotNull("own account told", own)
        // The server delivers that to our other phone, from our own account.
        b.onJmi("me@example.com/keyline-aaaaaaaa", own!!.second)
        assertEquals(JmpCall.State.ENDED, b.call.value!!.state); assertNull("not a missed call", b.call.value!!.error)
    }

    @Test fun a_stale_own_reject_for_another_call_changes_nothing() {
        val sb = Sig("me@example.com/keyline-bbbbbbbb"); val b = mgr(sb)
        b.onJmi(GW, propose("s2"))
        b.onJmi("me@example.com/keyline-aaaaaaaa", "<reject xmlns='urn:xmpp:jingle-message:0' id='other'/>")
        assertEquals(JmpCall.State.INCOMING, b.call.value!!.state)
    }
}

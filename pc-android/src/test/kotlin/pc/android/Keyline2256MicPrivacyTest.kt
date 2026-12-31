package pc.android

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.*
import java.nio.file.Files
import kotlin.coroutines.CoroutineContext

/**
 * 2.2.56 HOSS blockers: a call ended while its audio is still starting must never start the microphone afterwards,
 * and local ICE candidates are dropped at call end, ignored when late, and capped.
 */
class Keyline2256MicPrivacyTest {
    companion object {
        const val GW = "+13055550142@cheogram.com/sip"
        val OFFER = PhoneLinkJmpCallTest.OFFER
        val CAND = PhoneLinkJmpCallTest.CAND
        fun jmi(el: String, sid: String) = "<$el xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
    }

    /** Holds launched work until [runAll], so the ICE server lookup can finish after the call has ended. */
    class QueueDispatcher : CoroutineDispatcher() {
        val q = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { q.addLast(block) }
        fun runAll() { while (q.isNotEmpty()) q.removeFirst().run() }
    }

    private class Rig(io: CoroutineDispatcher = Dispatchers.Unconfined) {
        val stream = FakeJmpStream()
        val vault = JmpVault(Files.createTempDirectory("klmic").toFile(), SoftWrapper())
        var n = 0
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), io, { true }, { 5_000_000L },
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
        @Suppress("UNCHECKED_CAST")
        fun queuedCands(): List<Any> = calls.javaClass.getDeclaredField("localCands").apply { isAccessible = true }.get(calls) as List<Any>
    }

    @Test fun outgoing_call_ended_during_the_ice_lookup_never_starts_audio() {
        val io = QueueDispatcher()
        val r = Rig(io)
        r.calls.dial("3055550142")!!
        val sid = r.calls.call.value!!.sid
        io.runAll()
        r.stream.jmi(GW, jmi("proceed", sid))          // queues the ICE lookup, then startOutgoing
        assertTrue("lookup queued", io.q.isNotEmpty())
        r.calls.hangUp()
        assertFalse(r.calls.call.value!!.live)
        io.runAll()                                     // lookup finishes after End
        assertFalse("audio must not start after End", r.engine.log.contains("start"))
        assertTrue(r.engine.log.contains("close"))
    }

    @Test fun outgoing_call_still_live_after_the_ice_lookup_starts_audio() {
        val io = QueueDispatcher()
        val r = Rig(io)
        r.calls.dial("3055550142")!!
        val sid = r.calls.call.value!!.sid
        io.runAll()
        r.stream.jmi(GW, jmi("proceed", sid))
        io.runAll()
        assertTrue(r.engine.log.contains("start"))
    }

    @Test fun incoming_call_ended_during_the_ice_lookup_never_starts_audio() {
        val io = QueueDispatcher()
        val r = Rig(io)
        r.stream.jmi(GW, PhoneLinkJmpCallTest.propose("in1"))
        r.calls.accept()
        io.runAll()
        assertTrue(r.stream.jingle(GW, PhoneLinkJmpCallTest.initiate("in1")))   // queues the ICE lookup, then acceptOffer
        assertTrue("lookup queued", io.q.isNotEmpty())
        r.calls.hangUp()
        assertFalse(r.calls.call.value!!.live)
        io.runAll()
        assertFalse("audio must not start after End", r.engine.log.contains("offer"))
    }

    @Test fun incoming_call_still_live_after_the_ice_lookup_starts_audio() {
        val io = QueueDispatcher()
        val r = Rig(io)
        r.stream.jmi(GW, PhoneLinkJmpCallTest.propose("in1"))
        r.calls.accept()
        io.runAll()
        assertTrue(r.stream.jingle(GW, PhoneLinkJmpCallTest.initiate("in1")))
        io.runAll()
        assertTrue(r.engine.log.contains("offer"))
    }

    @Test fun call_end_clears_queued_candidates_and_late_ones_are_ignored() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.calls.call.value!!.sid
        r.stream.jmi(GW, jmi("proceed", sid))
        r.engine.events!!.onLocalCandidate(CAND, "0")    // before the offer: queued
        assertEquals(1, r.queuedCands().size)
        r.calls.hangUp()
        assertEquals("cleared at end", 0, r.queuedCands().size)
        r.engine.events!!.onLocalCandidate(CAND, "0")    // late, after the end
        assertEquals("late candidate ignored", 0, r.queuedCands().size)
        assertFalse(r.actions().contains("transport-info"))
    }

    @Test fun local_candidate_queue_is_capped() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.calls.call.value!!.sid
        r.stream.jmi(GW, jmi("proceed", sid))
        repeat(JmpCallManager.MAX_LOCAL_CANDS + 20) { r.engine.events!!.onLocalCandidate(CAND, "0") }
        assertEquals(JmpCallManager.MAX_LOCAL_CANDS, r.queuedCands().size)
    }
}

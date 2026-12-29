package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.*
import java.nio.file.Files

/**
 * My Number call fix: JMP's gateway (Asterisk) sends no BUNDLE group, but the WebView runs WebRTC with bundlePolicy
 * "max-bundle". The SDP built from Jingle must carry "a=group:BUNDLE <mids>", else Chrome refuses the gateway's answer
 * (outgoing) or offer (incoming) and the call fails with "Check your connection". Also: failures name their stage and
 * carry a sanitized detail.
 */
class KeylineCallBundleFixTest {
    companion object {
        const val FP = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        const val GW = "+13055550142@cheogram.com/sip"
        fun accept(sid: String) = "<jingle xmlns='urn:xmpp:jingle:1' action='session-accept' sid='$sid' responder='$GW'>" +
            "<content creator='initiator' name='0' senders='both'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'>" +
            "<payload-type id='0' name='PCMU' clockrate='8000'/><payload-type id='126' name='telephone-event' clockrate='8000'/><rtcp-mux/></description>" +
            "<transport xmlns='urn:xmpp:jingle:transports:ice-udp:1' ufrag='gw2x' pwd='gatewaypassword9876543210'>" +
            "<fingerprint xmlns='urn:xmpp:jingle:apps:dtls:0' hash='sha-256' setup='active'>$FP</fingerprint>" +
            "<candidate component='1' foundation='2' generation='0' id='c2' ip='203.0.113.11' port='10002' priority='2130706431' protocol='udp' type='host'/>" +
            "</transport></content></jingle>"
        fun initiate(sid: String) = "<jingle xmlns='urn:xmpp:jingle:1' action='session-initiate' sid='$sid' initiator='$GW'>" +
            "<content creator='initiator' name='audio' senders='both'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'>" +
            "<payload-type id='0' name='PCMU' clockrate='8000'/><rtcp-mux/></description>" +
            "<transport xmlns='urn:xmpp:jingle:transports:ice-udp:1' ufrag='gw1x' pwd='gatewaypassword0123456789'>" +
            "<fingerprint xmlns='urn:xmpp:jingle:apps:dtls:0' hash='sha-256' setup='actpass'>$FP</fingerprint>" +
            "</transport></content></jingle>"
        fun jmi(el: String, sid: String) = "<$el xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
    }

    class FakeEngine : JmpCallEngine {
        override var events: JmpCallEngine.Events? = null
        var answer: String? = null
        var offer: String? = null
        override fun startOutgoing(iceServers: List<IceServer>, relayOnly: Boolean) {}
        override fun acceptOffer(sdp: String, iceServers: List<IceServer>, relayOnly: Boolean) { offer = sdp }
        override fun applyAnswer(sdp: String) { answer = sdp }
        override fun addRemoteCandidate(candidate: String, mid: String) {}
        override fun setMuted(muted: Boolean) {}
        override fun dtmf(tones: String) {}
        override fun close() {}
    }

    private class Rig {
        val stream = FakeJmpStream()
        val vault = JmpVault(Files.createTempDirectory("klcallbundle").toFile(), SoftWrapper())
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        var n = 0
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { 5_000_000L },
            sleep = { _ -> val g = CompletableDeferred<Unit>(); gates += g; g.await() }, newId = { "id" + (n++) })
        val calls get() = client.calls
        val engine = FakeEngine()
        init {
            client.externalKeepAlive = true
            vault.saveAccount(JmpAccount("me@example.com", "pw"))
            client.start(JmpNet())
            calls.attach(engine)
        }
        fun sid() = calls.call.value!!.sid
    }

    @Test fun gateway_session_accept_becomes_an_answer_with_bundle() {
        val j = JingleXml.parse(accept("s1"))
        assertNull(j.rtp.group)
        val sdp = JingleSdp.toSdp(j.rtp, isOffer = false, isInitiator = true).toString()
        assertTrue(sdp, sdp.contains("a=group:BUNDLE 0\r\n"))
        assertTrue(sdp, sdp.contains("a=mid:0\r\n"))
    }

    @Test fun gateway_session_initiate_becomes_an_offer_with_bundle() {
        val sdp = JingleSdp.toSdp(JingleXml.parse(initiate("s2")).rtp, isOffer = true, isInitiator = false).toString()
        assertTrue(sdp, sdp.contains("a=group:BUNDLE audio\r\n"))
        assertTrue(sdp, sdp.contains("a=mid:audio\r\n"))
    }

    @Test fun a_bundle_group_sent_in_jingle_is_kept_as_is() {
        val rtp = JingleXml.parse(accept("s3")).rtp
        val sdp = JingleSdp.toSdp(rtp.copy(group = ContentGroup("BUNDLE", listOf("0"))), isOffer = false, isInitiator = true).toString()
        assertEquals(1, Regex("a=group:BUNDLE").findAll(sdp).count())
    }

    @Test fun outgoing_call_hands_the_engine_an_answer_with_bundle() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.sid()
        r.stream.jmi(GW, jmi("proceed", sid))
        r.engine.events!!.onLocalOffer(Keyline241CallLogTest.OFFER)
        assertTrue(r.stream.jingle(GW, accept(sid)))
        val a = r.engine.answer
        assertNotNull(a)
        assertTrue(a!!, a.contains("a=group:BUNDLE 0\r\n"))
    }

    @Test fun failures_name_their_stage_and_keep_a_sanitized_detail() {
        val r = Rig()
        fun failWith(reason: String): JmpCall {
            r.calls.dial("3055550142")!!
            r.engine.events!!.onFailed(reason)
            val c = r.calls.call.value!!
            r.calls.dismiss()
            return c
        }
        val bundle = failWith("answer: InvalidAccessError Failed to execute 'setRemoteDescription' on 'RTCPeerConnection': Answer cannot remove m= section with mid='0' from already-established BUNDLE group. +13055550142")
        assertEquals("Call setup failed.", bundle.error)
        assertTrue(bundle.detail!!, bundle.detail!!.startsWith("call setup: answer: InvalidAccessError"))
        assertFalse(bundle.detail!!, bundle.detail!!.any { it.isDigit() })
        assertFalse(bundle.detail!!, bundle.detail!!.contains("3055550142"))
        assertEquals("Call encryption setup failed.", failWith("answer: InvalidAccessError Called with SDP without DTLS fingerprint.").error)
        assertEquals("No audio connection to JMP.", failWith("ice failed").error)
        assertEquals("Call audio could not start.", failWith("start: AbortError").error)
        assertEquals("Microphone permission is off", failWith("start: NotAllowedError Permission denied").error)
        for (c in listOf(bundle)) assertNotEquals("Call failed. Check your connection and try again.", c.error)
    }

    @Test fun signaling_refusal_carries_a_signaling_detail() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        r.stream.jingleError = "service-unavailable"
        r.engine.events!!.onLocalOffer(Keyline241CallLogTest.OFFER)
        val c = r.calls.call.value!!
        assertEquals("JMP did not accept the call", c.error)
        assertTrue(c.detail ?: "null", c.detail!!.startsWith("signaling: JMP refused session-initiate"))
    }
}

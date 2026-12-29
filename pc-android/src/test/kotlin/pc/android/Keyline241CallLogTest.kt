package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.*
import java.nio.file.Files

/** 2.2.41: outgoing JMP call steps in the Delivery log (no numbers, JIDs, IPs or session ids), a gateway answer from another
 *  resource of the same gateway number, and plain reasons on the failed-call screen. */
class Keyline241CallLogTest {
    companion object {
        const val FP = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        val OFFER = listOf(
            "v=0", "o=- 4611731400430051336 2 IN IP4 127.0.0.1", "s=-", "t=0 0", "a=group:BUNDLE 0", "a=msid-semantic: WMS s1",
            "m=audio 9 UDP/TLS/RTP/SAVPF 111 0 126", "c=IN IP4 0.0.0.0", "a=ice-ufrag:abcd", "a=ice-pwd:0123456789abcdefghijklmn",
            "a=fingerprint:sha-256 $FP", "a=setup:actpass", "a=mid:0", "a=sendrecv", "a=rtcp-mux", "a=rtpmap:111 opus/48000/2",
            "a=rtpmap:0 PCMU/8000", "a=rtpmap:126 telephone-event/8000",
        ).joinToString("\r\n", postfix = "\r\n")
        const val TEL = "+13055550142@cheogram.com/tel"
        const val SIP = "+13055550142@cheogram.com/sip"
        const val CAND = "candidate:842163049 1 udp 1677729535 198.51.100.7 46154 typ srflx raddr 10.0.0.5 rport 46154 generation 0 ufrag abcd network-id 3"
        fun accept(sid: String) = "<jingle xmlns='urn:xmpp:jingle:1' action='session-accept' sid='$sid' responder='$TEL'>" +
            "<content creator='initiator' name='0' senders='both'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'>" +
            "<payload-type id='0' name='PCMU' clockrate='8000'/><rtcp-mux/></description>" +
            "<transport xmlns='urn:xmpp:jingle:transports:ice-udp:1' ufrag='gw2' pwd='gatewaypassword9876543210'>" +
            "<fingerprint xmlns='urn:xmpp:jingle:apps:dtls:0' hash='sha-256' setup='passive'>$FP</fingerprint>" +
            "<candidate component='1' foundation='2' generation='0' id='c2' ip='203.0.113.11' port='10002' priority='2130706431' protocol='udp' type='host'/>" +
            "</transport></content></jingle>"
        fun terminate(sid: String, reason: String) = "<jingle xmlns='urn:xmpp:jingle:1' action='session-terminate' sid='$sid'><reason><$reason/></reason></jingle>"
        fun jmi(el: String, sid: String) = "<$el xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
    }

    class FakeEngine : JmpCallEngine {
        override var events: JmpCallEngine.Events? = null
        val log = mutableListOf<String>()
        override fun startOutgoing(iceServers: List<IceServer>, relayOnly: Boolean) { log += "start" }
        override fun acceptOffer(sdp: String, iceServers: List<IceServer>, relayOnly: Boolean) { log += "offer" }
        override fun applyAnswer(sdp: String) { log += "answer" }
        override fun addRemoteCandidate(candidate: String, mid: String) { log += "cand" }
        override fun setMuted(muted: Boolean) {}
        override fun dtmf(tones: String) {}
        override fun close() { log += "close" }
    }

    private class Rig {
        val stream = FakeJmpStream()
        val vault = JmpVault(Files.createTempDirectory("kl241call").toFile(), SoftWrapper())
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        var n = 0
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { 5_000_000L },
            sleep = { _ -> val g = CompletableDeferred<Unit>(); gates += g; g.await() }, newId = { "sid-" + (n++) + "-7f3a9c2e5b8d1a6f" })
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

    private val logged = mutableListOf<String>()
    private val savedLog = JmpConnect.log
    init { JmpConnect.log = { s -> logged += s } }
    @After fun restore() { JmpConnect.log = savedLog }

    /** Same rules as KeylineDeliveryLog.redact (common module), plus checks for anything that identifies a call. */
    private fun assertNoLeaks(lines: List<String>, vararg secrets: String) {
        val long = Regex("[A-Za-z0-9+/=_%-]{20,}")
        val digits = Regex("\\d{7,}")
        val ip = Regex("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b")
        for (l in lines) {
            assertFalse("long token in: $l", long.containsMatchIn(l))
            assertFalse("digits in: $l", digits.containsMatchIn(l))
            assertFalse("IP in: $l", ip.containsMatchIn(l))
            assertFalse("@ in: $l", l.contains('@'))
            assertFalse("candidate in: $l", l.contains("candidate"))
            for (s in secrets) assertFalse("secret $s in: $l", l.contains(s))
        }
    }

    @Test fun outgoing_call_steps_are_logged_without_numbers_jids_ips_or_session_ids() {
        val r = Rig()
        r.calls.dial("(305) 555-0142")!!
        val sid = r.sid()
        r.stream.jmi(TEL, jmi("ringing", sid))
        r.stream.jmi(TEL, jmi("proceed", sid))
        r.engine.events!!.onLocalCandidate(CAND, "0")
        r.engine.events!!.onLocalOffer(OFFER)
        assertTrue(r.stream.jingle(TEL, accept(sid)))
        r.engine.events!!.onConnected()
        r.calls.hangUp()
        val calls = logged.filter { it.startsWith("jmp_call ") }
        for (step in listOf("dial: sending propose", "ringing", "proceed: starting audio", "offer ready: sending session-initiate",
            "session-initiate accepted by JMP", "session-accept", "audio connected (ICE)", "hang up by user at active")) assertTrue("missing '$step' in $calls", calls.contains("jmp_call $step"))
        assertTrue(calls.any { it.startsWith("jmp_call end: ended") })
        assertNoLeaks(logged, sid, "3055550142", "305", "abcd", "gw2", "cheogram", "example.com")
    }

    @Test fun failures_are_logged_with_their_step_and_no_details_leak() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        r.stream.jmi(TEL, jmi("proceed", r.sid()))
        r.stream.jingleError = "service-unavailable"
        r.engine.events!!.onLocalOffer(OFFER)
        assertEquals("JMP did not accept the call", r.calls.call.value!!.error)
        assertTrue(logged.toString(), logged.contains("jmp_call session-initiate failed: error service-unavailable"))
        r.calls.dismiss()
        r.calls.dial("3055550142")!!
        r.stream.jmi(TEL, jmi("proceed", r.sid()))
        r.engine.events!!.onLocalOffer(OFFER)
        r.engine.events!!.onFailed("ice failed")
        assertTrue(logged.toString(), logged.any { it.startsWith("jmp_call audio failed: ICE failed") && it.endsWith("at connecting") })
        r.calls.dismiss()
        r.calls.dial("3055550142")!!
        r.engine.events!!.onFailed("start: NotAllowedError Permission denied 3055550142")
        assertEquals("Microphone permission is off", r.calls.call.value!!.error)
        assertTrue(logged.toString(), logged.any { it.startsWith("jmp_call audio failed: microphone not available") && it.endsWith("at calling") })
        assertNull(r.calls.dial("12"))
        assertTrue(logged.contains("jmp_call dial refused: not a valid number"))
        assertNoLeaks(logged, "3055550142")
    }

    @Test fun gateway_answer_from_another_resource_is_still_refused_but_logged() {
        // Matching is unchanged from 2.2.40 (exact full JID). The log now says why a stanza was refused.
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.sid()
        r.stream.jmi(SIP, jmi("proceed", sid))
        r.engine.events!!.onLocalOffer(OFFER)
        assertFalse("session-accept from /tel after proceed from /sip", r.stream.jingle(TEL, accept(sid)))
        assertFalse(r.engine.log.contains("answer"))
        assertTrue(logged.toString(), logged.contains("jmp_call jingle session-accept not matched: other gateway resource"))
        assertFalse(r.stream.jingle("+13055550999@cheogram.com/tel", terminate(sid, "success")))
        assertTrue(logged.contains("jmp_call jingle session-terminate not matched: other sender"))
        assertTrue(r.calls.call.value!!.live)
        assertNoLeaks(logged, sid, "3055550142", "3055550999")
    }

    @Test fun early_session_accept_for_our_own_call_is_taken_not_refused() {
        // Race: the gateway's session-accept arrives before the proceed message is processed. peerFull is still null,
        // so the sid alone identifies our call and the accept must not be answered item-not-found.
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.sid()
        assertTrue("early session-accept", r.stream.jingle(TEL, accept(sid)))
        assertTrue(r.engine.log.contains("answer"))
        assertFalse(logged.toString(), logged.any { it.contains("not matched") })
        // Early proceed afterwards still starts nothing twice and does not break the call.
        r.stream.jmi(TEL, jmi("proceed", sid))
        assertTrue(r.calls.call.value!!.live)
        // A stanza for another session is refused and logged.
        assertFalse(r.stream.jingle(TEL, terminate("sid-other-0000", "success")))
        assertTrue(logged.toString(), logged.contains("jmp_call jingle session-terminate not matched: other session"))
        assertNoLeaks(logged, sid, "3055550142")
    }

    @Test fun early_transport_info_and_terminate_before_proceed_are_handled() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.sid()
        val ti = "<jingle xmlns='urn:xmpp:jingle:1' action='transport-info' sid='$sid'><content creator='initiator' name='0'>" +
            "<transport xmlns='urn:xmpp:jingle:transports:ice-udp:1' ufrag='gw2' pwd='gatewaypassword9876543210'>" +
            "<candidate component='1' foundation='2' generation='0' id='c2' ip='203.0.113.11' port='10002' priority='2130706431' protocol='udp' type='host'/>" +
            "</transport></content></jingle>"
        assertTrue("early transport-info", r.stream.jingle(TEL, ti))
        assertTrue(r.stream.jingle(TEL, terminate(sid, "busy")))
        assertEquals("Busy", r.calls.call.value!!.error)
        assertTrue(logged.toString(), logged.contains("jmp_call session-terminate: busy at calling"))
        assertNoLeaks(logged, sid, "3055550142", "203.0.113.11")
    }

    @Test fun terminate_reasons_become_short_plain_words() {
        val r = Rig()
        fun failWith(reason: String): String? {
            r.calls.dial("3055550142")!!
            val sid = r.sid()
            r.stream.jmi(TEL, jmi("proceed", sid))
            r.engine.events!!.onLocalOffer(OFFER)
            r.stream.jingle(TEL, terminate(sid, reason))
            val c = r.calls.call.value!!
            val e = if (c.state == JmpCall.State.FAILED) c.error else "ENDED:" + c.error
            r.calls.dismiss()
            return e
        }
        assertEquals("Could not connect the audio", failWith("connectivity-error"))
        assertEquals("Could not connect the audio", failWith("failed-transport"))
        assertEquals("JMP could not set up the call", failWith("failed-application"))
        assertEquals("JMP could not set up the call", failWith("unsupported-transports"))
        assertEquals("No answer", failWith("timeout"))
        assertEquals("Call ended", failWith("general-error"))
        assertEquals("ENDED:Busy", failWith("busy"))
        assertEquals("ENDED:Call declined", failWith("decline"))
        assertTrue(logged.toString(), logged.contains("jmp_call session-terminate: connectivity-error at connecting"))
    }

    @Test fun activity_logs_mic_permission_and_refuses_calls_while_tor_is_on() {
        val src = java.io.File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt").takeIf { it.exists() }
            ?: java.io.File("../pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
        val a = src.readText()
        assertTrue(a.contains("withMic { if (calls.dial(n) == null"))
        assertTrue(a.indexOf("if (torBlocks(client, n)) return") < a.indexOf("withMic { if (calls.dial(n) == null"))
        assertTrue(a.contains("const val CALL_TOR_ON = \"Calls can't use Tor. Turn off Tor to call.\""))
        for (s in listOf("mic permission granted", "mic permission denied", "mic permission asked", "dial refused: Tor is on")) assertTrue(s, a.contains("jlog(\"$s\")"))
    }

    @Test fun answering_while_tor_is_on_is_refused_and_the_incoming_call_keeps_ringing() {
        val src = java.io.File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt").takeIf { it.exists() }
            ?: java.io.File("../pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
        val a = src.readText()
        assertTrue(a.contains("onAccept = { if (!torBlocksAnswer()) withMic { calls.accept() } },"))
        assertTrue(a.contains("ACTION_ANSWER -> { i.action = null; if (!torBlocksAnswer()) withMic { calls.accept() } }"))
        val body = a.substring(a.indexOf("private fun torBlocksAnswer()"), a.indexOf("/** Ring while incoming"))
        assertTrue(body.contains("if (!client.net.viaTor) return false"))
        assertTrue(body.contains("jlog(\"answer refused: Tor is on\")"))
        assertTrue(body.contains("error = CALL_TOR_ON"))
        assertFalse("answering must not decline or hang up the incoming call", body.contains("decline") || body.contains("hangUp") || body.contains("accept("))
        // Closing the message goes back to the ringing call instead of finishing (onDestroy would hang up a live call).
        assertTrue(a.contains("val ringing = calls.call.value?.state == JmpCall.State.INCOMING; localError = null; if (!ringing) { calls.dismiss(); finish() }"))
        assertTrue(a.contains("route(if (live?.state == JmpCall.State.INCOMING) live else c)"))
    }

    @Test fun error_reply_to_our_own_propose_ends_the_call_at_once() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.sid()
        // Not ours: no id, another id, another sender, the gateway itself. The call keeps waiting.
        r.stream.listener!!.onSendErrorFrom(null, "service-unavailable", TEL)
        r.stream.listener!!.onSendErrorFrom("sid-other-0000", "service-unavailable", TEL)
        r.stream.listener!!.onSendErrorFrom(sid, "service-unavailable", "+13055550999@cheogram.com")
        r.stream.listener!!.onSendErrorFrom(sid, "service-unavailable", "cheogram.com")
        r.stream.listener!!.onSendErrorFrom(sid, "service-unavailable", "mallory@evil.example")
        assertEquals(JmpCall.State.CALLING, r.calls.call.value!!.state)
        assertFalse(logged.toString(), logged.any { it.contains("propose refused") })
        // Ours: same message id, from the number we called. Ends now with plain words.
        r.stream.listener!!.onSendErrorFrom(sid, "service-unavailable", TEL)
        val c = r.calls.call.value!!
        assertEquals(JmpCall.State.FAILED, c.state)
        assertEquals("JMP could not set up the call", c.error)
        assertTrue(logged.toString(), logged.contains("jmp_call propose refused: error reply from the gateway at calling"))
        assertTrue(logged.toString(), logged.contains("jmp_call end: failed (JMP could not set up the call) after calling"))
        // A late copy of the same error changes nothing, and a new call is not ended by the old call's error.
        r.calls.dismiss()
        r.calls.dial("3055550142")!!
        val sid2 = r.sid()
        assertTrue(sid2 != sid)
        r.stream.listener!!.onSendErrorFrom(sid, "service-unavailable", TEL)
        assertEquals(JmpCall.State.CALLING, r.calls.call.value!!.state)
        // Once the gateway has answered (proceed), a late error for the propose does not end the call.
        r.stream.jmi(TEL, jmi("proceed", sid2))
        r.stream.listener!!.onSendErrorFrom(sid2, "service-unavailable", TEL)
        assertEquals(JmpCall.State.CONNECTING, r.calls.call.value!!.state)
        assertNoLeaks(logged, sid, sid2, "3055550142", "3055550999", "service-unavailable")
    }

    @Test fun error_reply_to_our_propose_does_not_mark_a_recent_text_failed() {
        val r = Rig()
        val t = r.client.send("3055550142", "hello")!!
        r.calls.dial("3055550142")!!
        val sid = r.sid()
        r.stream.listener!!.onSendErrorFrom(sid, "service-unavailable", TEL)
        assertEquals(JmpCall.State.FAILED, r.calls.call.value!!.state)
        assertTrue(r.client.texts.value.first { it.id == t.id }.state != JmpText.State.FAILED)
    }

    @Test fun microphone_that_cannot_be_opened_says_microphone_is_off_and_other_errors_stay() {
        val r = Rig()
        for (reason in listOf("start: NotReadableError Could not start audio source", "offer: NotFoundError Requested device not found", "start: TrackStartError")) {
            r.calls.dial("3055550142")!!
            r.engine.events!!.onFailed(reason)
            val c = r.calls.call.value!!
            assertEquals(reason, JmpCall.State.FAILED, c.state)
            assertEquals(reason, "Microphone is off. Turn it on to call.", c.error)
            r.calls.dismiss()
        }
        assertTrue(logged.toString(), logged.any { it.startsWith("jmp_call audio failed: microphone not available") && it.endsWith("at calling") })
        // Permission refused keeps its own words.
        r.calls.dial("3055550142")!!
        r.engine.events!!.onFailed("start: NotAllowedError Permission denied")
        assertEquals("Microphone permission is off", r.calls.call.value!!.error)
        r.calls.dismiss()
        // Not a microphone error: unchanged.
        for (reason in listOf("ice failed", "answer: InvalidStateError", "start: AbortError")) {
            r.calls.dial("3055550142")!!
            r.engine.events!!.onFailed(reason)
            assertNotEquals(reason, "Call failed. Check your connection and try again.", r.calls.call.value!!.error); assertNotNull(reason, r.calls.call.value!!.detail)
            r.calls.dismiss()
        }
        assertNoLeaks(logged)
    }
}

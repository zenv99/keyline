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

/** JMP calls: Jingle <-> SDP (ported from Conversations/Cheogram) and the call state machine over fake Jingle exchanges. */
class PhoneLinkJmpCallTest {
    companion object {
        const val FP = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        // A Chromium (WebView) audio-only offer, as jmp-call.js produces it.
        val OFFER = listOf(
            "v=0", "o=- 4611731400430051336 2 IN IP4 127.0.0.1", "s=-", "t=0 0", "a=group:BUNDLE 0", "a=extmap-allow-mixed", "a=msid-semantic: WMS s1",
            "m=audio 9 UDP/TLS/RTP/SAVPF 111 63 9 0 8 13 110 126", "c=IN IP4 0.0.0.0", "a=rtcp:9 IN IP4 0.0.0.0",
            "a=ice-ufrag:abcd", "a=ice-pwd:0123456789abcdefghijklmn", "a=ice-options:trickle", "a=fingerprint:sha-256 $FP", "a=setup:actpass", "a=mid:0",
            "a=extmap:1 urn:ietf:params:rtp-hdrext:ssrc-audio-level", "a=extmap:2 http://www.webrtc.org/experiments/rtp-hdrext/abs-send-time",
            "a=sendrecv", "a=msid:s1 t1", "a=rtcp-mux", "a=rtpmap:111 opus/48000/2", "a=rtcp-fb:111 transport-cc", "a=fmtp:111 minptime=10;useinbandfec=1",
            "a=rtpmap:63 red/48000/2", "a=fmtp:63 111/111", "a=rtpmap:9 G722/8000", "a=rtpmap:0 PCMU/8000", "a=rtpmap:8 PCMA/8000", "a=rtpmap:13 CN/8000",
            "a=rtpmap:110 telephone-event/48000", "a=rtpmap:126 telephone-event/8000", "a=ssrc:1001 cname:abc", "a=ssrc:1001 msid:s1 t1",
        ).joinToString("\r\n", postfix = "\r\n")
        val ANSWER = OFFER.replace("a=setup:actpass", "a=setup:active").replace("ice-ufrag:abcd", "ice-ufrag:efgh")
        const val GW = "+13055550142@cheogram.com/CHEOGRAM%gw1"
        const val CAND = "candidate:842163049 1 udp 1677729535 198.51.100.7 46154 typ srflx raddr 10.0.0.5 rport 46154 generation 0 ufrag abcd network-id 3"
        fun initiate(sid: String, extraCandidate: Boolean = true) = "<jingle xmlns='urn:xmpp:jingle:1' action='session-initiate' sid='$sid' initiator='$GW'>" +
            "<content creator='initiator' name='audio' senders='both'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'>" +
            "<payload-type id='0' name='PCMU' clockrate='8000'/><payload-type id='101' name='telephone-event' clockrate='8000'><parameter name='' value='0-16'/></payload-type>" +
            "<rtcp-mux/></description><transport xmlns='urn:xmpp:jingle:transports:ice-udp:1' ufrag='gw1' pwd='gatewaypassword0123456789'>" +
            "<fingerprint xmlns='urn:xmpp:jingle:apps:dtls:0' hash='sha-256' setup='actpass'>$FP</fingerprint>" +
            (if (extraCandidate) "<candidate component='1' foundation='1' generation='0' id='c1' ip='203.0.113.10' port='10000' priority='2130706431' protocol='udp' type='host'/>" else "") +
            "</transport></content></jingle>"
        fun accept(sid: String) = "<jingle xmlns='urn:xmpp:jingle:1' action='session-accept' sid='$sid' responder='$GW'>" +
            "<content creator='initiator' name='0' senders='both'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'>" +
            "<payload-type id='0' name='PCMU' clockrate='8000'/><payload-type id='126' name='telephone-event' clockrate='8000'/><rtcp-mux/></description>" +
            "<transport xmlns='urn:xmpp:jingle:transports:ice-udp:1' ufrag='gw2' pwd='gatewaypassword9876543210'>" +
            "<fingerprint xmlns='urn:xmpp:jingle:apps:dtls:0' hash='sha-256' setup='passive'>$FP</fingerprint>" +
            "<candidate component='1' foundation='2' generation='0' id='c2' ip='203.0.113.11' port='10002' priority='2130706431' protocol='udp' type='host'/>" +
            "</transport></content></jingle>"
        fun transportInfo(sid: String, name: String) = "<jingle xmlns='urn:xmpp:jingle:1' action='transport-info' sid='$sid'><content creator='initiator' name='$name'>" +
            "<transport xmlns='urn:xmpp:jingle:transports:ice-udp:1' ufrag='gw1' pwd='gatewaypassword0123456789'>" +
            "<candidate component='1' foundation='3' generation='0' id='c3' ip='203.0.113.12' port='10004' priority='1686052607' protocol='udp' type='srflx' rel-addr='10.1.1.1' rel-port='10004'/>" +
            "</transport></content></jingle>"
        fun terminate(sid: String, reason: String = "success") = "<jingle xmlns='urn:xmpp:jingle:1' action='session-terminate' sid='$sid'><reason><$reason/></reason></jingle>"
        fun jmi(el: String, sid: String) = "<$el xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
        fun propose(sid: String, media: String = "audio") = "<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='$media'/></propose>"
    }

    class FakeEngine : JmpCallEngine {
        override var events: JmpCallEngine.Events? = null
        val log = mutableListOf<String>()
        var lastSdp = ""
        val remote = mutableListOf<Pair<String, String>>()
        var servers: List<IceServer> = emptyList()
        var relay = false
        override fun startOutgoing(iceServers: List<IceServer>, relayOnly: Boolean) { log += "start"; servers = iceServers; relay = relayOnly }
        override fun acceptOffer(sdp: String, iceServers: List<IceServer>, relayOnly: Boolean) { log += "offer"; lastSdp = sdp; servers = iceServers; relay = relayOnly }
        override fun applyAnswer(sdp: String) { log += "answer"; lastSdp = sdp }
        override fun addRemoteCandidate(candidate: String, mid: String) { remote += candidate to mid }
        override fun setMuted(muted: Boolean) { log += "mute:$muted" }
        override fun dtmf(tones: String) { log += "dtmf:$tones" }
        override fun close() { log += "close" }
    }

    private class Rig(viaTor: Boolean = false) {
        val stream = FakeJmpStream()
        val vault = JmpVault(Files.createTempDirectory("jmpcall").toFile(), SoftWrapper())
        var now = 5_000_000L
        var n = 0
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { now },
            sleep = { _ -> val g = CompletableDeferred<Unit>(); gates += g; g.await() }, newId = { "id" + (n++) })
        val calls get() = client.calls
        val engine = FakeEngine()
        val events = mutableListOf<String>()
        init {
            client.externalKeepAlive = true
            vault.saveAccount(JmpAccount("me@example.com", "pw"))
            client.start(if (viaTor) JmpNet("127.0.0.1", 9050, 60) else JmpNet())
            calls.listener = JmpCallListener { c, _ -> events += (c?.state?.name ?: "null") }
            calls.attach(engine)
        }
        fun fireTimers() { val g = ArrayList(gates); gates.clear(); g.forEach { it.complete(Unit) } }
        fun jmiTo(i: Int = -1) = stream.elements[if (i < 0) stream.elements.size + i else i]
        fun jingleTo(i: Int = -1) = stream.jingles[if (i < 0) stream.jingles.size + i else i]
        fun sid() = calls.call.value!!.sid
    }

    // ---------------------------------------------------------------- SDP <-> Jingle

    @Test fun sdp_parses_chromium_offer() {
        val s = Sdp.parse(OFFER)
        assertEquals(1, s.media.size); assertEquals("BUNDLE 0", s.one("group"))
        val m = s.media[0]
        assertEquals(listOf("111", "63", "9", "0", "8", "13", "110", "126"), m.formats)
        assertEquals("0", m.one("mid")); assertEquals("actpass", m.one("setup"))
    }

    @Test fun offer_to_jingle_keeps_codecs_dtmf_fingerprint_and_bundle() {
        val j = JingleSdp.fromSdp(Sdp.parse(OFFER), isInitiator = true)
        val c = j.contents.single()
        assertEquals("0", c.name); assertEquals("audio", c.media); assertEquals("both", c.senders)
        assertEquals(PayloadType(111, "opus", 48000, 2, listOf("minptime" to "10", "useinbandfec" to "1"), listOf(RtcpFb("transport-cc"))), c.payloads[0])
        assertEquals(listOf("" to "111/111"), c.payloads.first { it.id == 63 }.params)
        assertTrue(c.payloads.any { it.id == 126 && it.name == "telephone-event" && it.clockrate == 8000 })
        assertEquals(Fingerprint("sha-256", FP, "actpass"), c.transport.fingerprint)
        assertEquals("abcd", c.transport.ufrag); assertEquals(listOf("trickle"), c.transport.iceOptions)
        assertEquals(2, c.hdrExts.size); assertTrue(c.rtcpMux); assertTrue(c.extmapAllowMixed)
        assertEquals(listOf(Source("1001", listOf("cname" to "abc", "msid" to "s1 t1"))), c.sources)
        assertEquals(ContentGroup("BUNDLE", listOf("0")), j.group)
    }

    @Test fun jingle_xml_round_trip_and_back_to_sdp() {
        val j = JingleSdp.fromSdp(Sdp.parse(OFFER), isInitiator = true)
        val xml = JingleXml.jingle("session-initiate", "s1", initiator = "me@example.com/keyline", rtp = j)
        assertTrue(xml.startsWith("<jingle xmlns='urn:xmpp:jingle:1' action='session-initiate' sid='s1'"))
        val back = JingleXml.parse(xml)
        assertEquals("session-initiate", back.action); assertEquals("s1", back.sid); assertEquals("me@example.com/keyline", back.initiator)
        // ice-options has no Jingle element (XEP-0176); toSdp puts trickle back
        assertEquals(j.contents.map { it.copy(transport = it.transport.copy(iceOptions = emptyList())) }, back.rtp.contents); assertEquals(j.group, back.rtp.group)
        val sdp = JingleSdp.toSdp(back.rtp, isOffer = true, isInitiator = false).toString()
        listOf("a=group:BUNDLE 0", "m=audio 9 UDP/TLS/RTP/SAVPF 111 63 9 0 8 13 110 126", "a=rtpmap:111 opus/48000/2", "a=fmtp:111 minptime=10;useinbandfec=1",
            "a=fmtp:63 111/111", "a=rtcp-fb:111 transport-cc", "a=rtpmap:126 telephone-event/8000", "a=fingerprint:sha-256 $FP", "a=setup:actpass",
            "a=ice-ufrag:abcd", "a=mid:0", "a=rtcp-mux", "a=sendrecv", "a=ssrc:1001 cname:abc", "a=extmap:1 urn:ietf:params:rtp-hdrext:ssrc-audio-level")
            .forEach { assertTrue("missing $it", sdp.contains(it + "\r\n")) }
        assertEquals(j.contents.single().payloads, JingleSdp.fromSdp(Sdp.parse(sdp), true).contents.single().payloads)
    }

    @Test fun gateway_offer_to_sdp() {
        val j = JingleXml.parse(initiate("x"))
        val sdp = JingleSdp.toSdp(j.rtp, isOffer = true, isInitiator = false).toString()
        assertTrue(sdp.contains("m=audio 9 UDP/TLS/RTP/SAVPF 0 101\r\n"))
        assertTrue(sdp.contains("a=fmtp:101 0-16\r\n")); assertTrue(sdp.contains("a=setup:actpass\r\n")); assertTrue(sdp.contains("a=ice-pwd:gatewaypassword0123456789\r\n"))
        assertEquals(1, j.rtp.contents.single().transport.candidates.size)
    }

    @Test fun candidates_convert_both_ways() {
        val c = Candidate.fromSdp(CAND, idGen = { "x1" })!!
        assertEquals(Candidate("842163049", 1, "udp", 1677729535L, "198.51.100.7", 46154, "srflx", 0, "x1", 3, "10.0.0.5", 46154), c)
        assertEquals("candidate:842163049 1 udp 1677729535 198.51.100.7 46154 typ srflx raddr 10.0.0.5 rport 46154 generation 0 ufrag abcd network-id 3", c.toSdp("abcd"))
        val xml = JingleXml.candidate(c)
        assertTrue(xml.contains("rel-addr='10.0.0.5'") && xml.contains("type='srflx'") && xml.contains("network='3'"))
        assertNull(Candidate.fromSdp("candidate:garbage"))
        val parsed = JingleXml.parse(transportInfo("s", "0")).rtp.contents.single().transport.candidates.single()
        assertEquals("candidate:3 1 udp 1686052607 203.0.113.12 10004 typ srflx raddr 10.1.1.1 rport 10004 generation 0 ufrag gw1", parsed.toSdp("gw1"))
    }

    @Test fun bad_xml_is_refused() {
        assertThrows(Exception::class.java) { JingleXml.parse("<!DOCTYPE x [<!ENTITY e 'x'>]><jingle xmlns='urn:xmpp:jingle:1'/>") }
        assertThrows(Exception::class.java) { JingleXml.parse("<query xmlns='jabber:iq:roster'/>") }
    }

    @Test fun extdisco_gives_stun_and_turn_from_own_server() {
        val l = ExtDisco.parse("<services xmlns='urn:xmpp:extdisco:2'><service type='stun' host='turn.example.com' port='3478' transport='udp'/>" +
            "<service type='turn' host='turn.example.com' port='3478' transport='udp' username='u' password='p' restricted='1'/>" +
            "<service type='turns' host='turn.example.com' port='5349' transport='tcp'/><service type='ftp' host='x'/></services>")
        assertEquals(listOf(IceServer(listOf("stun:turn.example.com:3478")), IceServer(listOf("turn:turn.example.com:3478?transport=udp"), "u", "p")), l)
        assertTrue(ExtDisco.parse("").isEmpty())
    }

    // ---------------------------------------------------------------- calls over fake Jingle

    @Test fun outgoing_call_full_flow() {
        val r = Rig()
        r.stream.extDisco = "<services xmlns='urn:xmpp:extdisco:2'><service type='stun' host='stun.example.com' port='3478'/></services>"
        val c = r.calls.dial("(305) 555-0142")!!
        val sid = c.sid
        assertEquals(JmpCall.State.CALLING, c.state)
        val (to, prop) = r.jmiTo()
        assertEquals("+13055550142@cheogram.com", to)
        assertTrue(prop.contains("<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'>") && prop.contains("media='audio'"))
        assertNull(r.calls.dial("3055550143"))   // one call at a time
        r.stream.jmi(GW, jmi("ringing", sid))
        assertEquals(JmpCall.State.RINGING_OUT, r.calls.call.value!!.state)
        r.stream.jmi(GW, jmi("proceed", sid))
        assertEquals(JmpCall.State.CONNECTING, r.calls.call.value!!.state)
        assertEquals(listOf("start"), r.engine.log)
        assertEquals(listOf(IceServer(listOf("stun:stun.example.com:3478"))), r.engine.servers)
        r.engine.events!!.onLocalCandidate(CAND, "0")
        assertTrue(r.stream.jingles.isEmpty())
        r.engine.events!!.onLocalOffer(OFFER)
        assertEquals(GW, r.jingleTo(0).first)
        val init = JingleXml.parse(r.jingleTo(0).second)
        assertEquals("session-initiate", init.action); assertEquals(sid, init.sid); assertEquals("me@example.com/keyline", init.initiator)
        val ti = JingleXml.parse(r.jingleTo(1).second)
        assertEquals("transport-info", ti.action); assertEquals("0", ti.rtp.contents.single().name); assertEquals("abcd", ti.rtp.contents.single().transport.ufrag)
        assertEquals("198.51.100.7", ti.rtp.contents.single().transport.candidates.single().ip)
        assertTrue(r.stream.jingle(GW, accept(sid)))
        assertEquals("answer", r.engine.log.last())
        assertTrue(r.engine.lastSdp.contains("a=setup:passive\r\n") && r.engine.lastSdp.contains("a=rtpmap:126 telephone-event/8000\r\n"))
        assertEquals(listOf("candidate:2 1 udp 2130706431 203.0.113.11 10002 typ host generation 0 ufrag gw2" to "0"), r.engine.remote)
        assertTrue(r.stream.jingle(GW, transportInfo(sid, "0")))
        assertEquals(2, r.engine.remote.size)
        r.now += 1000
        r.engine.events!!.onConnected()
        val active = r.calls.call.value!!
        assertEquals(JmpCall.State.ACTIVE, active.state); assertEquals(r.now, active.connectedAtMs)
        r.calls.setMuted(true); assertTrue(r.calls.call.value!!.muted); assertEquals("mute:true", r.engine.log.last())
        r.calls.setSpeaker(true); assertTrue(r.calls.call.value!!.speaker)
        assertTrue(r.calls.dtmf('5')); assertTrue(r.calls.dtmf('#')); assertFalse(r.calls.dtmf('x'))
        assertEquals(listOf("dtmf:5", "dtmf:#"), r.engine.log.filter { it.startsWith("dtmf") })
        r.calls.hangUp()
        val term = JingleXml.parse(r.jingleTo().second)
        assertEquals("session-terminate", term.action); assertEquals("success", term.reason)
        assertTrue(r.jmiTo().second.startsWith("<finish xmlns='urn:xmpp:jingle-message:0' id='$sid'>"))
        assertEquals(JmpCall.State.ENDED, r.calls.call.value!!.state); assertEquals("close", r.engine.log.last())
        assertEquals(listOf("CALLING", "RINGING_OUT", "CONNECTING", "ACTIVE", "ACTIVE", "ACTIVE", "ENDED"), r.events)
        r.calls.dismiss(); assertNull(r.calls.call.value)
    }

    @Test fun incoming_call_rings_accepts_and_answers() {
        val r = Rig()
        r.stream.jmi(GW, propose("in1"))
        val c = r.calls.call.value!!
        assertEquals(JmpCall.State.INCOMING, c.state); assertEquals("+13055550142", c.number); assertFalse(c.outgoing)
        assertEquals(GW to jmi("ringing", "in1"), r.jmiTo())
        assertFalse(r.calls.dtmf('1'))
        r.calls.accept()
        assertEquals("me@example.com" to jmi("accept", "in1"), r.jmiTo(-2))
        assertEquals(GW to jmi("proceed", "in1"), r.jmiTo())
        assertEquals(JmpCall.State.CONNECTING, r.calls.call.value!!.state)
        assertTrue(r.stream.jingle(GW, initiate("in1")))
        assertEquals("offer", r.engine.log.last())
        assertTrue(r.engine.lastSdp.contains("m=audio 9 UDP/TLS/RTP/SAVPF 0 101\r\n"))
        assertEquals("audio", r.engine.remote.single().second)
        r.engine.events!!.onLocalCandidate(CAND, "audio")
        r.engine.events!!.onLocalAnswer(ANSWER.replace("a=mid:0", "a=mid:audio").replace("BUNDLE 0", "BUNDLE audio"))
        val acc = JingleXml.parse(r.jingleTo(0).second)
        assertEquals("session-accept", acc.action); assertEquals("me@example.com/keyline", acc.responder); assertEquals(GW, acc.initiator)
        assertEquals("audio", acc.rtp.contents.single().name); assertEquals("active", acc.rtp.contents.single().transport.fingerprint!!.setup)
        assertEquals("transport-info", JingleXml.parse(r.jingleTo(1).second).action)
        r.engine.events!!.onConnected()
        assertEquals(JmpCall.State.ACTIVE, r.calls.call.value!!.state)
        assertTrue(r.stream.jingle(GW, terminate("in1")))
        assertEquals(JmpCall.State.ENDED, r.calls.call.value!!.state); assertNull(r.calls.call.value!!.error)
    }

    @Test fun incoming_retracted_is_a_missed_call_and_decline_sends_reject() {
        val r = Rig()
        r.stream.jmi(GW, propose("a"))
        r.stream.jmi(GW, jmi("retract", "a"))
        assertEquals(JmpCall.State.ENDED, r.calls.call.value!!.state); assertEquals("Missed call", r.calls.call.value!!.error)
        r.stream.jmi(GW, propose("b"))
        val sentBefore = r.stream.elements.size
        r.calls.decline()
        // Exactly two rejects: the caller's (with the decline reason) and one to our own bare account, so our other phone stops ringing (the share fix).
        assertEquals(2, r.stream.elements.size - sentBefore)
        val toCaller = r.jmiTo(sentBefore); val toOwn = r.jmiTo(sentBefore + 1)
        assertEquals(GW, toCaller.first)
        assertEquals("<reject xmlns='urn:xmpp:jingle-message:0' id='b'><reason xmlns='urn:xmpp:jingle:1'><decline/></reason></reject>", toCaller.second)
        assertEquals("me@example.com", toOwn.first)
        assertEquals("<reject xmlns='urn:xmpp:jingle-message:0' id='b'/>", toOwn.second)
        assertEquals(JmpCall.State.ENDED, r.calls.call.value!!.state)
    }

    @Test fun busy_unsupported_and_non_jmp_proposals() {
        val r = Rig()
        r.stream.jmi(GW, propose("a"))
        r.stream.jmi("+14155550123@cheogram.com/x", propose("b"))
        assertTrue(r.jmiTo().second.contains("id='b'") && r.jmiTo().second.contains("<busy/>"))
        assertEquals("a", r.sid())
        val before = r.stream.elements.size
        r.stream.jmi("friend@example.org/phone", propose("c"))
        assertEquals(before, r.stream.elements.size)   // KeyLine only takes JMP calls
        assertFalse(r.stream.jingle("friend@example.org/phone", initiate("z")))
        r.calls.decline()
        r.stream.jmi(GW, propose("v", "video"))
        assertTrue(r.jmiTo().second.contains("<unsupported-applications/>"))
        assertFalse(r.stream.jingle(GW, terminate("unknown")))
    }

    @Test fun other_device_answering_stops_ringing_here() {
        val r = Rig()
        r.stream.jmi(GW, propose("a"))
        r.stream.jmi("me@example.com/desktop", jmi("accept", "a"))
        assertEquals(JmpCall.State.ENDED, r.calls.call.value!!.state)
    }

    @Test fun plain_jingle_without_propose_rings_too() {
        val r = Rig()
        assertTrue(r.stream.jingle(GW, initiate("p1")))
        assertEquals(JmpCall.State.INCOMING, r.calls.call.value!!.state)
        assertTrue(r.engine.log.isEmpty())
        r.calls.accept()
        assertEquals("offer", r.engine.log.last())
        assertTrue(r.stream.elements.none { it.second.startsWith("<proceed") })
    }

    @Test fun outgoing_declined_or_gateway_error_or_no_answer() {
        val r = Rig()
        r.calls.dial("+1 305 555 0142")!!
        r.stream.jmi(GW, "<reject xmlns='urn:xmpp:jingle-message:0' id='" + r.sid() + "'><reason xmlns='urn:xmpp:jingle:1'><busy/></reason></reject>")
        assertEquals(JmpCall.State.ENDED, r.calls.call.value!!.state); assertEquals("Busy", r.calls.call.value!!.error)
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        r.stream.jingleError = "service-unavailable"
        r.engine.events!!.onLocalOffer(OFFER)
        assertEquals(JmpCall.State.FAILED, r.calls.call.value!!.state); assertEquals("JMP did not accept the call", r.calls.call.value!!.error)
        r.calls.dismiss()
        r.calls.dial("3055550142")!!
        val sid3 = r.sid()
        r.fireTimers()
        assertEquals(JmpCall.State.FAILED, r.calls.call.value!!.state); assertEquals("No answer", r.calls.call.value!!.error)
        assertTrue(r.jmiTo().second.startsWith("<retract xmlns='urn:xmpp:jingle-message:0' id='$sid3'>") && r.jmiTo().second.contains("<timeout/>"))
    }

    @Test fun cancel_while_ringing_retracts() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        val sid = r.sid()
        r.calls.hangUp()
        assertTrue(r.jmiTo().second.startsWith("<retract xmlns='urn:xmpp:jingle-message:0' id='$sid'>"))
        assertTrue(r.stream.jingles.isEmpty())
    }

    @Test fun media_failure_and_stream_loss() {
        val r = Rig()
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        r.engine.events!!.onLocalOffer(OFFER)
        r.engine.events!!.onFailed("ice failed")
        assertEquals(JmpCall.State.FAILED, r.calls.call.value!!.state)
        assertEquals("connectivity-error", JingleXml.parse(r.jingleTo().second).reason)
        r.calls.dismiss()
        r.calls.dial("3055550142")!!
        r.engine.events!!.onFailed("NotAllowedError: Permission denied")
        assertEquals("Microphone permission is off", r.calls.call.value!!.error)
        r.calls.dismiss()
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        r.engine.events!!.onLocalOffer(OFFER); r.stream.jingle(GW, accept(r.sid())); r.engine.events!!.onConnected()
        r.stream.drop()   // a connected call survives a stream drop (media is direct)
        assertEquals(JmpCall.State.ACTIVE, r.calls.call.value!!.state)
        r.calls.hangUp(); r.calls.dismiss()
        r.stream.connected = true
        r.calls.dial("3055550142")!!
        r.stream.drop()   // still setting up: fails clearly
        assertEquals(JmpCall.State.FAILED, r.calls.call.value!!.state); assertEquals("Connection to JMP lost", r.calls.call.value!!.error)
    }

    @Test fun relay_only_over_tor_when_own_server_offers_turn() {
        val r = Rig(viaTor = true)
        r.stream.extDisco = "<services xmlns='urn:xmpp:extdisco:2'><service type='turn' host='t.example.com' port='3478' username='u' password='p'/></services>"
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        assertTrue(r.engine.relay)
        val r2 = Rig(viaTor = true)
        r2.calls.dial("3055550142")!!
        r2.stream.jmi(GW, jmi("proceed", r2.sid()))
        assertFalse(r2.engine.relay)   // no TURN on the user's server: direct (limit, reported)
    }

    @Test fun keepalive_tick_from_alarm_and_early_on_smp_wake() {
        val r = Rig()
        val every = JmpKeepAlive.pingSec(30) * 1000L
        assertTrue(r.client.keepAliveTick()); assertEquals(0, r.stream.pings)
        r.now += every / 2 + 1
        assertTrue(r.client.keepAliveTick()); assertEquals(0, r.stream.pings)
        assertTrue(r.client.keepAliveTick(early = true)); assertEquals(1, r.stream.pings)
        r.now += every
        r.stream.pingOk = false
        assertFalse(r.client.keepAliveTick()); assertEquals(2, r.stream.pings)
        assertNotEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }

    @Test fun outgoing_propose_send_failure_fails_immediately() {
        val r = Rig()
        r.stream.connected = false
        r.calls.dial("3055550142")!!
        val c = r.calls.call.value!!
        assertEquals(JmpCall.State.FAILED, c.state)
        assertEquals("Could not place the call", c.error)
        assertTrue("expected propose detail, got: ${c.detail}", c.detail?.contains("propose not sent") == true)
    }

    @Test fun ice_servers_retry_after_empty_and_refresh_after_ttl() {
        val r = Rig()
        // First call gets empty ExtDisco (e.g. transient timeout): must NOT cache empty forever.
        r.stream.extDisco = ""
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        assertTrue(r.engine.servers.isEmpty())
        r.calls.hangUp(); r.calls.dismiss()

        // Second call sees ExtDisco return TURN credentials.
        r.stream.extDisco = "<services xmlns='urn:xmpp:extdisco:2'><service type='turn' host='t1.example.com' port='3478' username='u1' password='p1'/></services>"
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        assertEquals(listOf("turn:t1.example.com:3478"), r.engine.servers.single().urls)
        assertEquals("u1", r.engine.servers.single().username)
        r.calls.hangUp(); r.calls.dismiss()

        // Within TTL, cached TURN server is reused without a new ExtDisco IQ.
        val iqsBefore = r.stream.iqs.count { it.startsWith("<services") }
        r.stream.extDisco = "<services xmlns='urn:xmpp:extdisco:2'><service type='turn' host='t2.example.com' port='3478' username='u2' password='p2'/></services>"
        r.now += 5 * 60_000L
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        assertEquals(iqsBefore, r.stream.iqs.count { it.startsWith("<services") })
        assertEquals("u1", r.engine.servers.single().username)
        r.calls.hangUp(); r.calls.dismiss()

        // Past 30-minute TTL, fresh TURN credentials are fetched so ephemeral creds never go stale.
        r.now += JmpClient.ICE_CACHE_TTL_MS
        r.calls.dial("3055550142")!!
        r.stream.jmi(GW, jmi("proceed", r.sid()))
        assertEquals(iqsBefore + 1, r.stream.iqs.count { it.startsWith("<services") })
        assertEquals("u2", r.engine.servers.single().username)
    }

    @Test fun call_strings_are_plain_and_name_jmp() {
        assertEquals("Phone Link call", pc.android.phonelink.PhoneLinkCopy.CALL_TITLE)
        assertTrue(pc.android.phonelink.PhoneLinkCopy.JMP_NOT_E2E.contains("can call 911"))
        pc.android.phonelink.PhoneLinkCopy.CALL_STRINGS.forEach { s -> listOf("donation", "Archon", "Ba" + "li").forEach { assertFalse(s, s.contains(it, true)) } }
    }
}

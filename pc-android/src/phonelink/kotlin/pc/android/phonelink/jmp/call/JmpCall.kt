/*
 * KeyLine: JMP calls (Jingle RTP, XEP-0166/0167/0176/0320/0293/0294/0338/0339/0353).
 *
 * Ported to Kotlin from Conversations (eu.siacs.conversations.xmpp.jingle: SessionDescription, RtpContentMap,
 * stanzas.RtpDescription, stanzas.IceUdpTransportInfo, stanzas.Group, JingleRtpConnection, JingleConnectionManager)
 * as shipped in Cheogram Android (https://git.singpolyma.net/cheogram-android, commit fb099f9b, Dec 14, 2026).
 * Conversations: Copyright (c) Daniel Gultsch and the Conversations contributors.
 * Cheogram Android: Copyright (c) Soprani.ca, Stephen Paul Weber and the Cheogram contributors.
 * KeyLine changes: Copyright (c) the KeyLine contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version. This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details. KeyLine as a whole is licensed under the GNU AGPL v3; section 13
 * of both licenses allows combining the two. See NOTICE.md.
 */
package pc.android.phonelink.jmp.call

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.w3c.dom.Element
import pc.android.phonelink.jmp.JmpAddress
import pc.android.phonelink.jmp.JmpXml

/** A STUN/TURN server for WebRTC (from the user's own XMPP server, XEP-0215). */
data class IceServer(val urls: List<String>, val username: String? = null, val credential: String? = null)

/**
 * The media side of a JMP call: WebRTC in the system WebView (the same engine KeyLine calls use). Commands are async; results
 * come back through [Events]. SDP is plain text, candidates are "candidate:..." strings with their media id.
 */
interface JmpCallEngine {
    interface Events {
        fun onLocalOffer(sdp: String)
        fun onLocalAnswer(sdp: String)
        fun onLocalCandidate(candidate: String, mid: String?)
        fun onConnected()
        fun onFailed(reason: String)
    }
    var events: Events?
    fun startOutgoing(iceServers: List<IceServer>, relayOnly: Boolean)
    fun acceptOffer(sdp: String, iceServers: List<IceServer>, relayOnly: Boolean)
    fun applyAnswer(sdp: String)
    fun addRemoteCandidate(candidate: String, mid: String)
    fun setMuted(muted: Boolean)
    fun dtmf(tones: String)
    fun close()
}

/** Stanzas out (JmpClient over Smack). [jingle] is an IQ set round trip and throws on an error reply. */
interface JmpCallSignaling {
    val ownJid: String?
    fun sendJmi(toJid: String, childXml: String)
    /** Same, with the message stanza id [id], so an error reply to this message can be matched to it. */
    fun sendJmi(toJid: String, childXml: String, id: String) = sendJmi(toJid, childXml)
    fun jingle(toJid: String, childXml: String)
}

/** What the call screen shows. */
data class JmpCall(
    val sid: String,
    val number: String,                 // E.164, e.g. +13055550142
    val outgoing: Boolean,
    val state: State,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val connectedAtMs: Long? = null,
    val error: String? = null,
    /** Call fix: short technical reason for a failed call (stage + error name, sanitized). Shown under "Details", copyable. */
    val detail: String? = null,
) {
    enum class State { CALLING, RINGING_OUT, INCOMING, CONNECTING, ACTIVE, ENDED, FAILED }
    val live get() = state != State.ENDED && state != State.FAILED
}

fun interface JmpCallListener { fun onCall(call: JmpCall?, previous: JmpCall?) }

/**
 * One JMP call at a time, signalled with Jingle Message Initiation (XEP-0353) and Jingle RTP (XEP-0167) with ICE-UDP and
 * DTLS-SRTP, as JingleConnectionManager / JingleRtpConnection in Conversations and Cheogram. KeyLine only talks to JMP
 * (+1...@cheogram.com); anything else is ignored.
 *
 * Outgoing: propose (bare JID) -> ringing -> proceed (full JID) -> session-initiate -> session-accept.
 * Incoming: propose -> ringing (sent) -> user accepts -> proceed -> session-initiate (from JMP) -> session-accept.
 * Extra ICE candidates go both ways as transport-info. Ending: retract / reject / session-terminate, plus finish.
 */
class JmpCallManager(
    private val sig: JmpCallSignaling,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val iceServers: suspend () -> List<IceServer> = { emptyList() },
    private val relayOnly: () -> Boolean = { false },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) : JmpCallEngine.Events {
    private val _call = MutableStateFlow<JmpCall?>(null)
    val call: StateFlow<JmpCall?> = _call
    @Volatile var listener: JmpCallListener? = null
    /** 2.2.38: second listener for the local call history (the ring listener above is set separately by the runtime). */
    @Volatile var recorder: JmpCallListener? = null
    /** 2.2.38: sids of calls already handled, so a second copy of the same propose (direct plus carbon, or late) never rings again. */
    private val seenSids = ArrayDeque<String>()

    private val lock = Any()
    private var peerBare: String? = null
    private var peerFull: String? = null
    private var engine: JmpCallEngine? = null
    private val pending = ArrayList<(JmpCallEngine) -> Unit>()
    private var remoteOffer: JingleIq? = null
    private var sessionStarted = false          // session-initiate sent (outgoing) or received (incoming)
    private var accepted = false                // user tapped Answer
    private val localCands = ArrayList<Pair<String, String?>>()
    private var localTransport: Map<String, Transport> = emptyMap()   // mid -> ufrag/pwd for transport-info
    /**
     * Call fix: true once our session-initiate (outgoing) or session-accept (incoming) IQ was answered without error.
     * Cheogram/Conversations hold local ICE candidates until the session-initiate has gone out
     * (WebRTCWrapper.setIsReadyToReceiveIceCandidates). Here a candidate that arrived after the offer was read but before
     * the session-initiate IQ was written went out on another IO thread and could reach JMP BEFORE the session-initiate.
     * Now such candidates wait and go out, in order, after that IQ is accepted.
     */
    private var localSignalAcked = false
    private var draining = false
    private var timer: Job? = null
    private var proposeMsgId: String? = null     // message id of our outgoing propose (same as its session id)

    // ------------------------------------------------------------------ user actions

    /** Calls [number] (any US/Canada format). Returns null if the number is not valid or a call is already on. */
    fun dial(number: String): JmpCall? = synchronized(lock) {
        val n = JmpAddress.normalize(number) ?: run { clog("dial refused: not a valid number"); return null }
        if (_call.value?.live == true) { clog("dial skipped: a call is already on"); return null }
        reset()
        val sid = newId()
        peerBare = JmpAddress.jidFor(n)
        set(JmpCall(sid, n, true, JmpCall.State.CALLING))
        clog("dial: sending propose")
        // The propose goes out with the session id as its message id, so a type=error reply can be tied to this propose only.
        proposeMsgId = sid
        out(failWith = "Could not place the call", step = "propose", detail = "signaling: propose not sent") { sig.sendJmi(peerBare!!, "<propose xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(sid) + "'><description xmlns='" + JNs.RTP + "' media='audio'/></propose>", sid) }
        arm(PROPOSE_TIMEOUT_MS, "No answer")
        _call.value
    }

    fun accept(): Unit = synchronized(lock) {
        val c = _call.value ?: return
        if (c.state != JmpCall.State.INCOMING || accepted) return
        accepted = true
        set(c.copy(state = JmpCall.State.CONNECTING))
        val to = peerFull ?: return
        if (remoteOffer != null) answerOffer()   // session-initiate came without a propose
        else {
            out {
                sig.ownJid?.substringBefore('/')?.let { me -> sig.sendJmi(me, "<accept xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(c.sid) + "'/>") }
                sig.sendJmi(to, "<proceed xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(c.sid) + "'/>")
            }
        }
        arm(CONNECT_TIMEOUT_MS, "Could not connect")
    }

    fun decline(): Unit = synchronized(lock) {
        val c = _call.value ?: return
        if (c.state != JmpCall.State.INCOMING) return
        val to = peerFull
        if (to != null) {
            if (remoteOffer != null) out { sig.jingle(to, JingleXml.jingle("session-terminate", c.sid, reason = "decline")) }
            else out { sig.sendJmi(to, "<reject xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(c.sid) + "'><reason xmlns='" + JNs.JINGLE + "'><decline/></reason></reject>") }
        }
        // Share fix: say it to our own account too (as accept() does), so our other phone stops ringing even without Message Carbons.
        sig.ownJid?.substringBefore('/')?.let { me -> out { sig.sendJmi(me, "<reject xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(c.sid) + "'/>") } }
        end(JmpCall.State.ENDED, null)
    }

    fun hangUp(): Unit = synchronized(lock) {
        val c = _call.value ?: return
        if (!c.live) { set(null); return }
        if (c.state == JmpCall.State.INCOMING) return decline()
        val full = peerFull
        if (full == null || (!sessionStarted && c.outgoing)) {
            out { sig.sendJmi(peerBare!!, "<retract xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(c.sid) + "'><reason xmlns='" + JNs.JINGLE + "'><cancel/></reason></retract>") }
        } else {
            val reason = if (c.state == JmpCall.State.ACTIVE) "success" else "cancel"
            out { sig.jingle(full, JingleXml.jingle("session-terminate", c.sid, reason = reason)) }
            out { sig.sendJmi(peerBare ?: full.substringBefore('/'), "<finish xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(c.sid) + "'><reason xmlns='" + JNs.JINGLE + "'><" + reason + "/></reason></finish>") }
        }
        clog("hang up by user at " + c.state.name.lowercase())
        end(JmpCall.State.ENDED, null)
    }

    /** The service stopped while this call was ringing: end it here as a missed call (nothing can be signalled now). */
    fun abandonIncoming(): Unit = synchronized(lock) {
        val c = _call.value ?: return
        if (c.state == JmpCall.State.INCOMING) end(JmpCall.State.ENDED, "Missed call")
    }

    fun setMuted(m: Boolean): Unit = synchronized(lock) { val c = _call.value ?: return; set(c.copy(muted = m)); onEngine { it.setMuted(m) } }
    fun setSpeaker(on: Boolean): Unit = synchronized(lock) { val c = _call.value ?: return; set(c.copy(speaker = on)) }

    /** Keypad tones for phone menus (RFC 4733 telephone-event, as Cheogram's dialpad). Only while connected. */
    fun dtmf(digit: Char): Boolean = synchronized(lock) {
        if (_call.value?.state != JmpCall.State.ACTIVE || digit !in DTMF_KEYS) return false
        engine?.dtmf(digit.toString()); true
    }

    /** Ended screen closed. */
    fun dismiss(): Unit = synchronized(lock) { if (_call.value?.live == false) set(null) }

    /** The call screen's WebRTC is ready; runs what was waiting for it. */
    fun attach(e: JmpCallEngine): Unit = synchronized(lock) {
        engine = e; e.events = this
        val p = ArrayList(pending); pending.clear(); p.forEach { it(e) }
    }

    fun detach(e: JmpCallEngine): Unit = synchronized(lock) { if (engine === e) { engine = null; e.events = null } }

    // ------------------------------------------------------------------ stanzas in

    /** A JMI element in a message. [fromJid] is the full sender JID. */
    fun onJmi(fromJid: String, childXml: String): Unit = synchronized(lock) {
        val el = runCatching { JmpXml.parse(childXml) }.getOrNull() ?: return
        if (el.namespaceURI != JNs.JMI) return
        val sid = el.getAttribute("id").takeIf { it.isNotEmpty() } ?: return
        val name = el.localName ?: el.nodeName
        val bare = fromJid.substringBefore('/')
        val me = sig.ownJid?.substringBefore('/')
        if (bare == me) {   // another of the user's devices answered or declined: stop ringing here
            val c = _call.value
            if (c != null && c.sid == sid && c.state == JmpCall.State.INCOMING && (name == "accept" || name == "reject")) end(JmpCall.State.ENDED, null)
            return
        }
        val number = JmpAddress.threadFor(fromJid) ?: return
        if (number == JmpAddress.SERVICE_THREAD) return
        val c = _call.value
        when (name) {
            "propose" -> {
                val audio = kids(el, "description").any { it.namespaceURI == JNs.RTP && it.getAttribute("media") == "audio" }
                if (!audio) { out { sig.sendJmi(fromJid, "<reject xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(sid) + "'><reason xmlns='" + JNs.JINGLE + "'><unsupported-applications/></reason></reject>") }; return }
                if (c?.live == true) {
                    if (c.sid != sid) out { sig.sendJmi(fromJid, "<reject xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(sid) + "'><reason xmlns='" + JNs.JINGLE + "'><busy/></reason></reject>") }
                    return
                }
                if (sid in seenSids) return   // 2.2.38: already rang (or ended): a repeat copy is never a new call
                seenSids.addLast(sid); while (seenSids.size > 32) seenSids.removeFirst()
                reset()
                peerBare = bare; peerFull = fromJid
                set(JmpCall(sid, number, false, JmpCall.State.INCOMING))
                out { sig.sendJmi(fromJid, "<ringing xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(sid) + "'/>") }
                arm(RING_TIMEOUT_MS, null)
            }
            "ringing" -> if (c != null && c.sid == sid && c.outgoing && c.state == JmpCall.State.CALLING) { clog("ringing"); set(c.copy(state = JmpCall.State.RINGING_OUT)) }
            "proceed" -> if (c != null && c.sid == sid && c.outgoing && peerFull == null && (c.state == JmpCall.State.CALLING || c.state == JmpCall.State.RINGING_OUT)) {
                clog("proceed: starting audio")
                peerFull = fromJid
                set(c.copy(state = JmpCall.State.CONNECTING))
                arm(CONNECT_TIMEOUT_MS, "Could not connect")
                scope.launch(io) {
                    val servers = runCatching { iceServers() }.getOrDefault(emptyList()); val relay = relayOnly()
                    // Mic fix: the call may have ended while the ICE servers were looked up. Never start the mic/audio then.
                    synchronized(lock) { if (_call.value?.sid == sid && _call.value?.live == true) onEngine { it.startOutgoing(servers, relay) } }
                }
            }
            "reject" -> if (c != null && c.sid == sid && c.outgoing && c.live) { clog("reject: " + (reasonName(el) ?: "no reason")); end(JmpCall.State.ENDED, reasonText(el) ?: "Call declined") }
            "retract" -> if (c != null && c.sid == sid && !c.outgoing && c.live) end(JmpCall.State.ENDED, "Missed call")
            "finish" -> if (c != null && c.sid == sid && c.live && c.state != JmpCall.State.CONNECTING) end(JmpCall.State.ENDED, null)
        }
    }

    /**
     * 2.2.38: a JMI element another phone of ours SENT (a sent carbon). If it answers or declines the call that is
     * ringing here, stop ringing: it is not a missed call. Only the same session and the same caller count.
     */
    fun onJmiSent(toJid: String, childXml: String): Unit = synchronized(lock) {
        val el = runCatching { JmpXml.parse(childXml) }.getOrNull() ?: return
        if (el.namespaceURI != JNs.JMI) return
        val sid = el.getAttribute("id").takeIf { it.isNotEmpty() } ?: return
        val name = el.localName ?: el.nodeName
        val c = _call.value ?: return
        if (c.sid != sid || c.state != JmpCall.State.INCOMING) return
        if (toJid.substringBefore('/').lowercase() != peerBare?.lowercase()) return
        if (name == "proceed" || name == "accept" || name == "reject") end(JmpCall.State.ENDED, null)
    }

    /**
     * A message of type=error came back. If it answers our own outgoing propose (same message id, from the number we
     * called) while that call is still waiting for the gateway, the call ends now instead of waiting for "No answer".
     * Anything else (no id, another id, another sender, a call that already moved on) changes nothing.
     * Returns true when the error was for our propose.
     */
    fun onMessageError(stanzaId: String?, fromJid: String?): Boolean = synchronized(lock) {
        if (stanzaId.isNullOrEmpty() || fromJid == null) return false
        val c = _call.value ?: return false
        val pm = proposeMsgId ?: return false
        if (!c.outgoing || !c.live || c.sid != pm || stanzaId != pm) return false
        if (c.state != JmpCall.State.CALLING && c.state != JmpCall.State.RINGING_OUT) return false
        if (fromJid.substringBefore('/').lowercase() != peerBare?.lowercase()) return false
        clog("propose refused: error reply from the gateway at " + c.state.name.lowercase())
        fail("JMP could not set up the call", "signaling: JMP refused the call request")
        true
    }

    /** A Jingle IQ set. Returns false for an unknown session (the IQ is then answered item-not-found). */
    fun onJingle(fromJid: String, childXml: String): Boolean = synchronized(lock) {
        val j = runCatching { JingleXml.parse(childXml) }.getOrNull() ?: run { clog("jingle ignored: bad XML"); return false }
        val c = _call.value
        val number = JmpAddress.threadFor(fromJid)?.takeIf { it != JmpAddress.SERVICE_THREAD } ?: run { clog("jingle ignored: not from the phone gateway"); return false }
        if (j.action == "session-initiate") {
            if (c != null && c.sid == j.sid && !c.outgoing && c.live) {
                if (peerFull != null && peerFull != fromJid) return false
                peerFull = fromJid; remoteOffer = j; sessionStarted = true
                if (accepted) answerOffer()
                return true
            }
            if (c?.live == true) { out { sig.jingle(fromJid, JingleXml.jingle("session-terminate", j.sid, reason = "busy")) }; return true }
            if (j.rtp.contents.none { it.media == "audio" }) return false
            // A session without a propose first (plain Jingle): ring it the same way.
            reset()
            peerBare = fromJid.substringBefore('/'); peerFull = fromJid; remoteOffer = j; sessionStarted = true
            set(JmpCall(j.sid, number, false, JmpCall.State.INCOMING))
            arm(RING_TIMEOUT_MS, null)
            return true
        }
        if (c == null || c.sid != j.sid || (peerFull != null && peerFull != fromJid)) {
            if (c != null && c.live) {
                val pf = peerFull
                clog("jingle " + actionName(j.action) + " not matched: " + (if (c.sid != j.sid) "other session" else if (pf == null) "no proceed yet"
                    else if (pf.substringBefore('/') == fromJid.substringBefore('/')) "other gateway resource" else "other sender"))
            }
            return false
        }
        when (j.action) {
            "session-accept" -> {
                if (!c.outgoing) return false
                clog("session-accept")
                val sdp = runCatching { JingleSdp.toSdp(j.rtp, isOffer = false, isInitiator = true).toString() }.getOrElse { fail("Bad answer from JMP"); return true }
                onEngine { e ->
                    e.applyAnswer(sdp)
                    j.rtp.contents.forEach { ct -> ct.transport.candidates.forEach { e.addRemoteCandidate(it.toSdp(ct.transport.ufrag), ct.name) } }
                }
            }
            "transport-info" -> j.rtp.contents.forEach { ct ->
                val ufrag = ct.transport.ufrag ?: remoteOffer?.rtp?.contents?.firstOrNull { it.name == ct.name }?.transport?.ufrag
                ct.transport.candidates.forEach { cand -> onEngine { it.addRemoteCandidate(cand.toSdp(ufrag), ct.name) } }
            }
            "session-terminate" -> {
                clog("session-terminate: " + reasonWord(j.reason) + " at " + c.state.name.lowercase())
                end(if (j.reason == null || j.reason == "success" || j.reason == "decline" || j.reason == "cancel" || j.reason == "busy" || c.state == JmpCall.State.ACTIVE) JmpCall.State.ENDED else JmpCall.State.FAILED,
                    when (j.reason) {
                        "busy" -> "Busy"; "decline" -> "Call declined"; "success", "cancel", null -> null
                        "connectivity-error", "failed-transport" -> if (c.state == JmpCall.State.ACTIVE) null else "Could not connect the audio"
                        "media-error", "failed-application", "incompatible-parameters", "unsupported-applications", "unsupported-transports" -> if (c.state == JmpCall.State.ACTIVE) null else "JMP could not set up the call"
                        "timeout", "expired" -> if (c.state == JmpCall.State.ACTIVE) null else "No answer"
                        else -> "Call ended"
                    })
            }
            "session-info" -> {}
            else -> { clog("jingle " + actionName(j.action) + " not handled"); return false }
        }
        true
    }

    /** The stream dropped. A call that is still setting up fails; a connected call goes on (media is peer to peer). */
    fun onStreamLost(): Unit = synchronized(lock) {
        val c = _call.value ?: return
        if (c.live && c.state != JmpCall.State.ACTIVE) { clog("connection to JMP lost while setting up"); fail("Connection to JMP lost", "signaling: connection to JMP lost") }
    }

    // ------------------------------------------------------------------ engine events

    override fun onLocalOffer(sdp: String): Unit = synchronized(lock) {
        val c = _call.value ?: return
        val to = peerFull ?: return
        val rtp = runCatching { JingleSdp.fromSdp(Sdp.parse(sdp), isInitiator = true) }.getOrElse { clog("offer could not be read"); fail("Could not start the call"); return }
        clog("offer ready: sending session-initiate")
        localTransport = rtp.contents.associate { it.name to it.transport }
        sessionStarted = true
        val xml = JingleXml.jingle("session-initiate", c.sid, initiator = sig.ownJid, rtp = rtp)
        localSignalAcked = false
        out(failWith = "JMP did not accept the call", step = "session-initiate", detail = "signaling: JMP refused session-initiate") {
            sig.jingle(to, xml)
            clog("session-initiate accepted by JMP")
            synchronized(lock) { if (_call.value?.sid == c.sid) { localSignalAcked = true; drainCandidates() } }
        }
    }

    override fun onLocalAnswer(sdp: String): Unit = synchronized(lock) {
        val c = _call.value ?: return
        val to = peerFull ?: return
        val offer = remoteOffer ?: return
        val rtp0 = runCatching { JingleSdp.fromSdp(Sdp.parse(sdp), isInitiator = false) }.getOrElse { fail("Could not answer the call"); return }
        // Keep the offer's content names and creator (RtpContentMap.toContentModification in Conversations).
        val rtp = rtp0.copy(contents = rtp0.contents.map { ct -> ct.copy(creator = offer.rtp.contents.firstOrNull { it.name == ct.name }?.creator ?: "initiator") })
        localTransport = rtp.contents.associate { it.name to it.transport }
        val xml = JingleXml.jingle("session-accept", c.sid, initiator = offer.initiator ?: to, responder = sig.ownJid, rtp = rtp)
        localSignalAcked = false
        clog("answer ready: sending session-accept")
        out(failWith = "JMP did not take the answer", step = "session-accept", detail = "signaling: JMP refused session-accept") {
            sig.jingle(to, xml)
            synchronized(lock) { if (_call.value?.sid == c.sid) { localSignalAcked = true; drainCandidates() } }
        }
    }

    override fun onLocalCandidate(candidate: String, mid: String?): Unit = synchronized(lock) {
        val c = _call.value ?: return
        // ICE fix: a candidate reported after the call ended is ignored, and the queue is capped.
        if (!c.live) return
        val to = peerFull
        if (localCands.size >= MAX_LOCAL_CANDS) return
        localCands += candidate to mid
        if (to == null || localTransport.isEmpty() || !localSignalAcked) return
        drainCandidates()
    }

    override fun onConnected(): Unit = synchronized(lock) {
        val c = _call.value ?: return
        if (c.state == JmpCall.State.CONNECTING) { clog("audio connected (ICE)"); timer?.cancel(); set(c.copy(state = JmpCall.State.ACTIVE, connectedAtMs = clock())) }
    }

    override fun onFailed(reason: String): Unit = synchronized(lock) {
        val c = _call.value ?: return
        if (!c.live) return
        val to = peerFull
        if (to != null && sessionStarted) out { sig.jingle(to, JingleXml.jingle("session-terminate", c.sid, reason = "connectivity-error")) }
        val mic = reason.contains("ermission", true) || reason.contains("NotAllowed")
        // The mic could not be opened although permission is on (in use by another app, no mic, hardware refused).
        val micOff = !mic && MIC_UNAVAILABLE.any { reason.contains(it, true) }
        // Call fix: name the stage instead of the generic "Check your connection".
        val stage = when {
            mic || micOff -> "microphone"
            reason.contains("ice failed") -> "no audio route"
            reason.startsWith("answer:") || reason.startsWith("offer:") -> "call setup"
            else -> "call audio"
        }
        clog("audio failed: " + (if (mic || micOff) "microphone not available" else if (reason.contains("ice failed")) "ICE failed" else "media error") +
            " (" + stage + ": " + safeDetail(reason) + ") at " + c.state.name.lowercase())
        val msg = when {
            mic -> "Microphone permission is off"
            micOff -> MIC_OFF
            reason.contains("ice failed") -> NO_ROUTE
            (reason.startsWith("answer:") || reason.startsWith("offer:")) && (reason.contains("fingerprint", true) || reason.contains("DTLS", true)) -> ENCRYPTION_FAILED
            reason.startsWith("answer:") || reason.startsWith("offer:") -> SETUP_FAILED
            else -> AUDIO_FAILED
        }
        fail(msg, stage + ": " + safeDetail(reason))
    }

    // ------------------------------------------------------------------ helpers

    /** Sends queued local candidates in order, one at a time, on one coroutine. Call under [lock]. */
    private fun drainCandidates() {
        if (draining) return
        draining = true
        scope.launch(io) {
            while (true) {
                val next = synchronized(lock) {
                    val c = _call.value
                    val to = peerFull
                    if (c == null || to == null || !c.live || !localSignalAcked || localCands.isEmpty()) { draining = false; null }
                    else Triple(c.sid, to, localCands.removeAt(0))
                } ?: break
                runCatching { sendCandidate(next.first, next.second, next.third.first, next.third.second) }
            }
        }
    }

    private fun sendCandidate(sid: String, to: String, candidate: String, mid: String?) {
        val cand = Candidate.fromSdp(candidate) ?: return
        val name = mid ?: localTransport.keys.firstOrNull() ?: return
        val t = localTransport[name] ?: localTransport.values.first()
        val rtp = JingleRtp(listOf(RtpContent(name = name, media = "audio", creator = if (_call.value?.outgoing == true) "initiator" else (remoteOffer?.rtp?.contents?.firstOrNull { it.name == name }?.creator ?: "initiator"),
            transport = Transport(t.ufrag, t.pwd, null, listOf(cand)))))
        sig.jingle(to, JingleXml.jingle("transport-info", sid, rtp = rtp, withDescription = false))
    }

    private fun answerOffer() {
        val offer = remoteOffer ?: return
        val sdp = runCatching { JingleSdp.toSdp(offer.rtp, isOffer = true, isInitiator = false).toString() }.getOrElse { fail("Bad call offer from JMP"); return }
        val sid = offer.sid
        scope.launch(io) {
            val servers = runCatching { iceServers() }.getOrDefault(emptyList()); val relay = relayOnly()
            synchronized(lock) {
                // Mic fix: the call may have ended while the ICE servers were looked up. Never start the mic/audio then.
                if (_call.value?.sid != sid || _call.value?.live != true) return@synchronized
                onEngine { e ->
                    e.acceptOffer(sdp, servers, relay)
                    offer.rtp.contents.forEach { ct -> ct.transport.candidates.forEach { e.addRemoteCandidate(it.toSdp(ct.transport.ufrag), ct.name) } }
                }
            }
        }
    }

    private fun onEngine(f: (JmpCallEngine) -> Unit) { val e = engine; if (e != null) f(e) else pending += f }

    private fun out(failWith: String? = null, step: String = "", detail: String? = null, f: () -> Unit) = out({ }, failWith, step, detail, f)

    private fun out(onError: (Exception) -> Unit, failWith: String? = null, step: String = "", detail: String? = null, f: () -> Unit) {
        val sid = _call.value?.sid
        scope.launch(io) {
            try { f() } catch (e: Exception) {
                onError(e)
                if (step.isNotEmpty()) clog(step + " failed: " + errName(e))
                if (failWith != null) synchronized(lock) { if (_call.value?.sid == sid) fail(failWith, detail?.let { it + " (" + safeDetail(errName(e)) + ")" }) }
            }
        }
    }

    private fun arm(ms: Long, error: String?) {
        timer?.cancel()
        val sid = _call.value?.sid
        timer = scope.launch(io) {
            sleep(ms)
            synchronized(lock) {
                val c = _call.value ?: return@synchronized
                if (c.sid != sid || !c.live || c.state == JmpCall.State.ACTIVE) return@synchronized
                if (c.state == JmpCall.State.INCOMING) { end(JmpCall.State.ENDED, "Missed call"); return@synchronized }
                val full = peerFull
                if (full != null && sessionStarted) out { sig.jingle(full, JingleXml.jingle("session-terminate", c.sid, reason = "timeout")) }
                else if (c.outgoing) out { sig.sendJmi(peerBare!!, "<retract xmlns='" + JNs.JMI + "' id='" + JmpXml.esc(c.sid) + "'><reason xmlns='" + JNs.JINGLE + "'><timeout/></reason></retract>") }
                clog("timeout at " + c.state.name.lowercase())
                fail(error ?: "No answer")
            }
        }
    }

    private fun fail(msg: String, detail: String? = null) = end(JmpCall.State.FAILED, msg, detail)

    private fun end(state: JmpCall.State, msg: String?, detail: String? = null) {
        val c = _call.value ?: return
        if (c.live) clog("end: " + state.name.lowercase() + (if (msg != null) " (" + msg + ")" else "") + " after " + c.state.name.lowercase())
        timer?.cancel(); timer = null
        engine?.close(); pending.clear()
        // ICE fix: drop queued local candidates now, not only when the next call starts.
        localCands.clear(); localSignalAcked = false
        set(c.copy(state = state, error = msg, detail = if (state == JmpCall.State.FAILED) detail else null))
    }

    /** Call fix: technical reason without numbers, addresses or ids (letters and a few marks only, max 80 chars). */
    private fun safeDetail(reason: String): String =
        reason.replace(Regex("[0-9]"), "").replace(Regex("[^A-Za-z :.'()_-]"), " ").replace(Regex("\\s+"), " ").trim().take(80)

    private fun reset() { proposeMsgId = null; peerBare = null; peerFull = null; remoteOffer = null; sessionStarted = false; accepted = false; localCands.clear(); localTransport = emptyMap(); localSignalAcked = false; pending.clear(); timer?.cancel() }

    private fun set(c: JmpCall?) { val prev = _call.value; _call.value = c; if (prev != c) { listener?.onCall(c, prev); recorder?.onCall(c, prev) } }

    private fun kids(el: Element, name: String?): List<Element> {
        val out = ArrayList<Element>(); val n = el.childNodes
        for (i in 0 until n.length) { val k = n.item(i); if (k is Element && (name == null || (k.localName ?: k.nodeName) == name)) out += k }
        return out
    }

    /** Delivery-log step. Only fixed words, state names and protocol reason names: never a number, JID, IP, candidate or session id. */
    private fun clog(s: String) { runCatching { pc.android.phonelink.jmp.JmpConnect.log("jmp_call " + s) } }

    private fun errName(e: Exception): String {
        val cond = (e as? pc.android.phonelink.jmp.JmpIqException)?.condition
        return if (cond != null) "error " + cond.replace('_', '-').filter { it.isLetterOrDigit() || it == '-' }.take(40) else pc.android.phonelink.jmp.JmpConnect.tag(e)
    }

    private fun actionName(a: String) = if (a in JINGLE_ACTIONS) a else "other"

    private fun reasonWord(r: String?) = when (r) { null -> "no reason"; in JINGLE_REASONS -> r; else -> "other reason" }

    private fun reasonName(el: Element): String? {
        val r = kids(el, "reason").firstOrNull() ?: return null
        return kids(r, null as String?).firstOrNull { (it.localName ?: it.nodeName) != "text" }?.let { reasonWord(it.localName ?: it.nodeName) }
    }

    private fun reasonText(el: Element): String? {
        val r = kids(el, "reason").firstOrNull() ?: return null
        return when (kids(r, "busy").isNotEmpty()) { true -> "Busy"; false -> null }
    }

    companion object {
        const val PROPOSE_TIMEOUT_MS = 60_000L
        const val RING_TIMEOUT_MS = 60_000L
        /** ICE fix: most local candidates kept for one call (a normal call has a handful). */
        const val MAX_LOCAL_CANDS = 64
        const val CONNECT_TIMEOUT_MS = 40_000L
        const val DTMF_KEYS = "0123456789*#"
        const val MIC_OFF = "Microphone is off. Turn it on to call."
        /** Call fix: stage-specific failures (were all "Call failed. Check your connection and try again."). */
        const val NO_ROUTE = "No audio connection to JMP."
        const val SETUP_FAILED = "Call setup failed."
        const val ENCRYPTION_FAILED = "Call encryption setup failed."
        const val AUDIO_FAILED = "Call audio could not start."
        /** getUserMedia error names (and old Chrome names) that mean the microphone itself could not be opened. */
        private val MIC_UNAVAILABLE = listOf("NotReadableError", "NotFoundError", "TrackStartError", "DevicesNotFoundError", "Could not start audio source")
        private val JINGLE_ACTIONS = setOf("session-initiate", "session-accept", "session-terminate", "session-info", "transport-info", "transport-replace", "transport-accept", "transport-reject", "content-add", "content-remove", "content-modify", "content-accept", "content-reject", "description-info", "security-info")
        private val JINGLE_REASONS = setOf("alternative-session", "busy", "cancel", "connectivity-error", "decline", "expired", "failed-application", "failed-transport", "general-error", "gone", "incompatible-parameters", "media-error", "security-error", "success", "timeout", "unsupported-applications", "unsupported-transports")
    }
}

/** XEP-0215 external services (STUN/TURN on the user's own XMPP server), as Conversations uses them. */
object ExtDisco {
    const val NS = "urn:xmpp:extdisco:2"
    const val REQUEST = "<services xmlns='urn:xmpp:extdisco:2'/>"
    fun parse(xml: String): List<IceServer> {
        if (xml.isBlank()) return emptyList()
        val root = runCatching { JmpXml.parse(xml) }.getOrNull() ?: return emptyList()
        val out = ArrayList<IceServer>(); val n = root.getElementsByTagNameNS(NS, "service")
        for (i in 0 until n.length) {
            val s = n.item(i) as Element
            val type = s.getAttribute("type").lowercase(); val host = s.getAttribute("host"); val port = s.getAttribute("port").toIntOrNull()
            if (host.isEmpty() || type !in setOf("stun", "stuns", "turn", "turns") || host.any { it.isWhitespace() || it == '?' }) continue
            val transport = s.getAttribute("transport").lowercase().takeIf { it == "udp" || it == "tcp" }
            val h = if (host.contains(':') && !host.startsWith("[")) "[" + host + "]" else host
            val url = type + ":" + h + (port?.let { ":" + it } ?: "") + (if (type.startsWith("turn") && transport != null) "?transport=" + transport else "")
            val user = s.getAttribute("username").takeIf { it.isNotEmpty() }; val pw = s.getAttribute("password").takeIf { it.isNotEmpty() }
            if (type.startsWith("turn") && (user == null || pw == null)) continue
            out += IceServer(listOf(url), user, pw)
        }
        return out
    }
}

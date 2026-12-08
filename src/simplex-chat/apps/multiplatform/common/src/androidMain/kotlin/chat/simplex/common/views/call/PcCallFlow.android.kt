package chat.simplex.common.views.call

import android.content.Context
import chat.simplex.common.model.CR
import chat.simplex.common.model.ChatModel.controller
import chat.simplex.common.platform.CallSoundsPlayer
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import chat.simplex.common.platform.chatModel
import kotlinx.coroutines.*
import kotlinx.datetime.Clock
import pc.android.voice.CallLink
import pc.android.voice.PrivateCallAudio
import pc.android.voice.PrivateCallEngine
import pc.security.CallPathPolicy
import pc.security.MixedTorCall
import pc.security.TorOnlyCallPolicy
import pc.voice.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Onion-first private calls inside SimpleX (M5). Signaling reuses SimpleX's own encrypted call messages, no core changes:
 *  - Callee: on ring, start hosting a fresh onion (embedded Tor). On accept, send OnionOffer.toText() as the call "offer"
 *    instead of a WebRTC SDP, and don't start WebRTC (no ICE sockets = IP never exposed).
 *  - Caller: on an onion offer, dial through Tor within CallPathPolicy.ONION_TIMEOUT_MS. Success: answer "pc-onion-ok"
 *    and run Opus over the stream. Failure: end the attempt and immediately re-place the same call on the relay; the
 *    callee's app auto-accepts that redial (the user already accepted), and the badge says Tor couldn't connect.
 *  - Mid-call onion loss: reconnect privately within the budget; else move to the relay with the red DOWNGRADE banner.
 * Limitation: both phones need this build (a stock SimpleX caller can't read an onion offer).
 *
 * Keyline 1.0.5, Tor ON (KeylineTor, the default): Tor-only audio calls, fail-closed (TorOnlyCallPolicy). The relay is never
 * used and never auto-accepted: the callee sends the offer only after its onion is on the HSDirs, the caller dials longer
 * with HS-state purges, a mid-call drop reconnects privately or ends; any failure ends the call and offers a voice message,
 * which SimpleX sends over Tor. A WebRTC (SDP) audio offer from a peer without private calls is refused, not answered.
 * The badge reads "Connecting over Tor…" meanwhile. Video calls still use WebRTC (unchanged, open decision).
 */
object PcCallFlow {
  private lateinit var engine: PrivateCallEngine
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  enum class Role { CALLER, CALLEE }

  class Active(val contactId: Long, val role: Role, val state: PrivateCallState, val host: OnionHost?, val offer: OnionOffer) {
    @Volatile var session: VoiceSession? = null
    @Volatile var audio: PrivateCallAudio? = null
    lateinit var link: CallLink
  }
  @Volatile private var active: Active? = null
  private val prepared = ConcurrentHashMap<Long, Deferred<OnionHost?>>()
  /** contactId -> (until, state of the failed/dropped onion attempt) : the next call with them goes on the relay, badge carries it. */
  private val relayNext = ConcurrentHashMap<Long, Pair<Long, PrivateCallState>>()
  private const val REDIAL_WINDOW_MS = 60_000L
  /** Keyline 1.0.5: contactId -> when the other side ended (so a local hang-up doesn't show the Tor-only alert). */
  private val remoteEndedAt = ConcurrentHashMap<Long, Long>()
  /** Keyline 1.3.8: longest the callee waits for its onion descriptor upload before sending the offer anyway. */
  private const val PUBLISH_WAIT_MS = 8_000L
  private fun now() = System.currentTimeMillis()

  val installed get() = ::engine.isInitialized
  /** Keyline 1.0.5: the embedded Tor, so KeylineTor can point messaging at it. */
  fun embeddedTor(): pc.android.voice.EmbeddedTor? = if (installed) engine.tor else null
  private fun torOnly() = chat.simplex.common.views.keyline.KeylineTor.isOn()
  /** Any SOCKS proxy (embedded Tor, Orbot, or a custom/remote proxy). WebRTC would leak the real IP around it. */
  private fun socksProxyOn() = chat.simplex.common.views.chat.KeylineTrusted.socksOn()
  /** Tor or any SOCKS proxy: relay-only calls, no direct-first, no Trusted shortcut, no "Faster call". */
  fun torOrSocksActive() = torOnly() || socksProxyOn()
  /**
   * KeyLine 2.2.9: onion calls only while Tor is really on for messages. The old "pc-voice" onion_default flag can stay true
   * after Tor was turned off another way (upstream "Use SOCKS proxy" switch, a failed switch-off, an old install). Then a
   * Tor-off phone still hosted an onion on Accept (3 s + up to 8 s publish wait), the other phone dialed it (6 s), it failed,
   * and the call was ended and placed again on WebRTC: 15-20 s after Accept. Now Tor off = straight to WebRTC.
   */
  private fun onionOn() = pc.security.OnionCallGate.useOnion(engine.available(), torOnly())
  /** Badge while a Tor-only audio call has no onion attempt yet (caller waiting for the callee's offer). */
  val connectingOverTor = PrivateCallState(torOnly = true)
  fun torOnlyActive() = installed && torOnly()

  // Keyline 1.1.0 (11:29): only one side has Extra security: Tor on -> the call connects on the relay (MixedTorCall).
  /** contactIds whose current call is a one-sided relay call (the Tor-on user sees MixedTorCall.NOTE). */
  private val mixedRelay = ConcurrentHashMap<Long, Boolean>()
  /** Callee: contactId -> until when a re-placed relay invitation from them counts as the same call. */
  private val awaitRedial = ConcurrentHashMap<Long, Long>()
  /** Callee: the delayed "couldn't connect over Tor" alert, cancelled if the relay redial arrives. */
  private val pendingTorAlert = ConcurrentHashMap<Long, Job>()
  fun mixedRelayNote(contactId: Long) = installed && torOnly() && mixedRelay.containsKey(contactId)

  /** Keyline 1.1.0: Extra security switch: private calls over Tor on/off (off = direct calls, no Tor for calls). */
  fun setPrivateCalls(on: Boolean) { if (installed) engine.enabled = on }

  /** Keyline 1.1.0: Tor demand, so KeylineTor holds Tor only while Tor is on for messages. */
  fun torDemand(): pc.android.voice.TorDemand? = if (installed) engine.demand else null

  // Keyline 1.1.0: Tor runs for a call only from ring/dial until the call ends (TorRunPolicy, TorDemand). No prewarm at app start:
  // the ring itself is a call invitation over the normal message connection and never needed Tor.
  private val callHolds = ConcurrentHashMap<Long, Boolean>()
  private const val CALL_HOLD_WATCHDOG_MS = 3 * 60_000L
  private fun holdTorForCall(contactId: Long) {
    if (!onionOn()) return
    if (callHolds.putIfAbsent(contactId, true) == null) {
      engine.demand.acquire(pc.security.TorRunPolicy.Reason.CALL)
      // if no call with this contact is up by then (missed call whose end we didn't see), let Tor go
      scope.launch {
        delay(CALL_HOLD_WATCHDOG_MS)
        while (chatModel.activeCall.value?.contact?.contactId == contactId) delay(30_000)
        releaseTorForCall(contactId)
      }
    }
  }
  private fun releaseTorForCall(contactId: Long) {
    if (callHolds.remove(contactId) != null) engine.demand.release(pc.security.TorRunPolicy.Reason.CALL)
  }

  fun install(ctx: Context) {
    if (installed) return
    engine = PrivateCallEngine(ctx)
    PcCallHooks.onOutgoing = { id, media -> if (media == CallMediaType.Audio) holdTorForCall(id) }
    PcCallHooks.onInvitation = ::onInvitation
    PcCallHooks.calleeAccept = ::calleeAccept
    PcCallHooks.onOffer = ::onOffer
    PcCallHooks.onAnswer = ::onAnswer
    PcCallHooks.onEnded = ::onEnded
    PcCallHooks.onRemoteEnded = { id -> remoteEndedAt[id] = now() }
    PcCallHooks.forceRelay = { torOnly() || socksProxyOn() } // Tor or any SOCKS: a WebRTC call never goes direct
    PcCallHooks.torOn = { torOnly() } // 2.2.12: "Tor on: calls may be late." on the call screens
    PcCallHooks.directOverride = { c -> PcFasterCall.phase(c) != PcFasterCall.Phase.IDLE } // 2.2.11: Faster call = direct
  }

  /** For the badge: the onion state of the call with this contact (active onion call, or the attempt that preceded a relay call). */
  fun stateFor(contactId: Long): PrivateCallState? =
    active?.takeIf { it.contactId == contactId }?.state ?: relayNext[contactId]?.second
  /** Onion-path jitter-buffer counters (played, concealed, droppedLate) for the call-quality prompt; null off the onion path. */
  fun jitterCounters(contactId: Long): Triple<Int, Int, Int>? = active?.takeIf { it.contactId == contactId && it.session != null }
    ?.let { a -> runCatching { a.link.jb.stats.let { Triple(it.played, it.concealed, it.droppedLate) } }.getOrNull() }
  fun isOnion(contactId: Long) = active?.let { it.contactId == contactId && it.session != null } == true
  fun setMuted(contactId: Long, muted: Boolean) { active?.takeIf { it.contactId == contactId }?.audio?.muted = muted }

  private fun redialPending(contactId: Long) = relayNext[contactId]?.let { now() < it.first } == true

  // ---------------- callee ----------------
  private fun onInvitation(inv: RcvCallInvitation): Boolean {
    val id = inv.contact.contactId
    if (torOnly() && MixedTorCall.isRelayRedial(awaitRedial[id], now(), inv.callType.media == CallMediaType.Audio)) {
      // the caller has Extra security off: it re-placed our onion call on the relay. Same call, already accepted by the user.
      awaitRedial.remove(id); pendingTorAlert.remove(id)?.cancel(); mixedRelay[id] = true
      Log.d(TAG, "pc: one-sided Tor: relay redial accepted")
      scope.launch(Dispatchers.Main) { chatModel.callManager.acceptIncomingCall(inv) }
      return true
    }
    awaitRedial.remove(id)
    if (!torOnly() && redialPending(id) && inv.callType.media == CallMediaType.Audio) {
      // the same call, re-placed on the relay after the onion attempt failed: the user already accepted it
      scope.launch(Dispatchers.Main) { chatModel.callManager.acceptIncomingCall(inv) }
      return true
    }
    relayNext.remove(id)
    if (inv.callType.media == CallMediaType.Audio) holdTorForCall(id)
    if (inv.callType.media == CallMediaType.Audio && onionOn())
      prepared[id] = scope.async { runCatching { engine.prepareHost(20_000) }.onFailure { Log.e(TAG, "pc: prepareHost ${it.message}") }.getOrNull() }
    // KeyLine 2.2.10: load the call page while it rings, so Accept goes straight to WebRTC (no mic or network until Accept)
    if (!onionOn() || inv.callType.media != CallMediaType.Audio) prewarmCallWebView()
    return false
  }

  private fun calleeAccept(inv: RcvCallInvitation, startWebRtc: () -> Unit): Boolean {
    val id = inv.contact.contactId
    if (mixedRelay.containsKey(id)) return false // one-sided Tor relay redial: stock WebRTC (relay forced by forceRelay)
    val strict = torOnly() && inv.callType.media == CallMediaType.Audio
    if (!strict && redialPending(id)) return false
    // Tor only: never start WebRTC for an audio call; host the onion now if it wasn't prepared on ring
    val prep = prepared.remove(id) ?: if (strict) scope.async { runCatching { engine.prepareHost(TorOnlyCallPolicy.PUBLISH_WAIT_MS) }.getOrNull() } else return false
    scope.launch {
      val host = withTimeoutOrNull(if (strict) TorOnlyCallPolicy.PUBLISH_WAIT_MS else 3_000) { prep.await() }
      if (host == null && strict) {
        Log.d(TAG, "pc: tor only: Tor not ready, no call (no relay)")
        endTorOnly(id, inv.remoteHostId, inv.contact, midCall = false); return@launch
      }
      if (host == null) {
        relayNext[id] = (now() + REDIAL_WINDOW_MS) to PrivateCallState().also { it.onionUnavailable("tor not ready") }
        withContext(Dispatchers.Main) { startWebRtc() }; return@launch
      }
      val st = PrivateCallState(torOnly = strict); val a = Active(id, Role.CALLEE, st, host, host.offer)
      a.link = CallLink { cause -> onDropped(a, cause) }; active = a
      // Keyline 1.3.8: publish before the offer. The onion was added when the phone started ringing; wait (bounded) until
      // Tor reports its descriptor UPLOADED, so the caller's first fetch finds it instead of failing with "No more HSDir
      // available" and falling back to the relay. Usually already done by the time the user taps Accept (returns at once).
      // Keyline 1.0.5, Tor only: wait for several HSDir uploads (TorOnlyCallPolicy), and never send an offer for an onion
      // that isn't published at all: the caller would burn every HSDir and the call would fail anyway.
      val pubMs = withContext(Dispatchers.IO) { runCatching { if (strict) host.awaitPublishedTorOnly() else host.awaitPublished(PUBLISH_WAIT_MS) }.getOrNull() }
      Log.d(TAG, "pc: onion descriptor " + (if (pubMs != null) "uploaded after $pubMs ms" else "not confirmed in time"))
      if (active !== a) return@launch
      if (strict && pubMs == null) { st.onionUnavailable("onion not published"); endTorOnly(id, inv.remoteHostId, inv.contact, midCall = false); return@launch }
      val sentAt = System.nanoTime()
      controller.apiSendCallOffer(inv.remoteHostId, inv.contact, host.offer.toText(), "[]", CallMediaType.Audio, CallCapabilities(encryption = true))
      update(id) { it.copy(callState = CallState.OfferSent, localCapabilities = CallCapabilities(encryption = true)) }
      val s = host.accept(if (strict) TorOnlyCallPolicy.ACCEPT_MS else CallPathPolicy.ONION_TIMEOUT_MS + 6_000, a.link)
      if (s == null || active !== a) {
        s?.close()
        // Tor only: the caller couldn't reach us and ends the call; if its end didn't arrive, end here (no relay either way)
        if (strict && active === a) { st.onionResult(null); endTorOnly(id, inv.remoteHostId, inv.contact, midCall = false) }
        return@launch   // not Tor only: caller will end + redial on the relay
      }
      val connMs = (System.nanoTime() - sentAt) / 1_000_000
      st.onionResult(if (strict) connMs.coerceAtMost(TorOnlyCallPolicy.DIAL_BUDGET_MS) else connMs.coerceAtMost(CallPathPolicy.ONION_TIMEOUT_MS))
      connected(a, inv.remoteHostId, s)
    }
    return true
  }

  private fun onAnswer(r: CR.CallAnswer): Boolean {
    if (r.answer.rtcSession != "pc-onion-ok") return false
    return true // the stream is already up (callee side marks Connected when the handshake completes)
  }

  // ---------------- caller ----------------
  private fun onOffer(r: CR.CallOffer): Boolean {
    if (!OnionOffer.isOffer(r.offer.rtcSession)) {
      // Keyline 1.1.0 (11:29): a WebRTC audio offer means the other side has Extra security off. Connect on the relay
      // (forced by forceRelay, so neither IP is shown to the other person), still end-to-end encrypted, and show the note.
      if (r.callType.media == CallMediaType.Audio &&
        MixedTorCall.onPeerOffer(torOnly(), peerSentOnionOffer = false) == MixedTorCall.OfferAction.RELAY_WITH_NOTE) {
        chatModel.activeCall.value?.takeIf { it.contact.apiId == r.contact.apiId }?.let { mixedRelay[it.contact.contactId] = true }
        Log.d(TAG, "pc: one-sided Tor: WebRTC offer accepted on the relay")
      }
      return false
    }
    val offer = OnionOffer.parse(r.offer.rtcSession)
    val call = chatModel.activeCall.value?.takeIf { it.contact.apiId == r.contact.apiId } ?: return true
    val id = call.contact.contactId
    scope.launch {
      val strict = torOnly()
      val st = PrivateCallState(torOnly = strict)
      if (offer == null || !onionOn()) {
        st.onionUnavailable(if (offer == null) "bad offer" else "private calls off")
        if (strict) endTorOnly(id, call.remoteHostId, call.contact, midCall = false) else fallback(call, st)
        return@launch
      }
      val a = Active(id, Role.CALLER, st, null, offer); a.link = CallLink { cause -> onDropped(a, cause) }; active = a
      update(id) { it.copy(callState = CallState.OfferReceived, hasSharedKey = true) }
      val (s, ms) = if (strict) runCatching { engine.dialTorOnly(offer, a.link).let { it.first to it.second } }.getOrElse { null to TorOnlyCallPolicy.DIAL_BUDGET_MS }
                    else runCatching { engine.dial(offer, a.link) }.getOrElse { null to CallPathPolicy.ONION_TIMEOUT_MS }
      if (s == null || active !== a) {
        s?.close(); st.onionResult(null)
        if (strict) { if (active === a) endTorOnly(id, call.remoteHostId, call.contact, midCall = false) } else fallback(call, st)
        return@launch
      }
      st.onionResult(ms)
      controller.apiSendCallAnswer(call.remoteHostId, call.contact, "pc-onion-ok", "[]")
      connected(a, call.remoteHostId, s)
    }
    return true
  }

  /** End the onion attempt and re-place the same call on the relay, keeping the call screen up. */
  private suspend fun fallback(call: Call, st: PrivateCallState) {
    val id = call.contact.contactId
    relayNext[id] = (now() + REDIAL_WINDOW_MS) to st
    active?.takeIf { it.contactId == id }?.let { stopActive(it) }
    controller.apiEndCall(call.remoteHostId, call.contact)
    withContext(Dispatchers.Main) {
      chatModel.activeCall.value = call.copy(callState = CallState.WaitCapabilities, callUUID = null, connectedAt = null, connectionInfo = null)
      chatModel.callCommand.add(WCallCommand.Capabilities(call.initialCallType))
    }
  }

  // ---------------- both ----------------
  private suspend fun connected(a: Active, rh: Long?, s: VoiceSession) {
    a.session = s
    a.audio = PrivateCallAudio(a.link.jb) { seq, pkt -> a.session?.sendAudio(seq, pkt) ?: false }.also { it.start() }
    withContext(Dispatchers.Main) { CallSoundsPlayer.stop() }
    update(a.contactId) { it.copy(callState = CallState.Connected, connectedAt = it.connectedAt ?: Clock.System.now(), hasSharedKey = true,
      localCapabilities = CallCapabilities(encryption = true)) }
    chatModel.activeCall.value?.let { c -> controller.apiCallStatus(rh, c.contact, WebRTCCallStatus.Connected) }
  }

  private fun onDropped(a: Active, cause: String) {
    if (active !== a) return
    a.state.streamDropped(cause)
    when (a.state.phase) {
      PrivateCallState.Phase.ENDED -> scope.launch { chatModel.activeCall.value?.takeIf { it.contact.contactId == a.contactId }?.let { chatModel.callManager.endCall(it) } }
      PrivateCallState.Phase.RECONNECTING_ONION -> scope.launch {
        val s = if (a.role == Role.CALLER) (if (a.state.torOnly) engine.dialTorOnly(a.offer, a.link, a.state.reconnectBudgetMs).first
                                            else engine.dial(a.offer, a.link, a.state.reconnectBudgetMs).first)
                else a.host?.accept(a.state.reconnectBudgetMs + 2_000, a.link)
        if (active !== a) { s?.close(); return@launch }
        a.state.reconnectResult(s != null)
        if (s != null) { a.link.jb.resetClock(); a.session = s }
        else if (a.state.torOnly) {
          // Keyline 1.0.5, Tor only: end the call, never move it to the relay; offer a voice message over Tor
          val c = chatModel.activeCall.value?.takeIf { it.contact.contactId == a.contactId }
          if (c != null) endTorOnly(a.contactId, c.remoteHostId, c.contact, midCall = true) else stopActive(a)
        }
        else {
          // never silent: DOWNGRADE (red) is carried into the relay call
          relayNext[a.contactId] = (now() + REDIAL_WINDOW_MS) to a.state
          if (a.role == Role.CALLER) chatModel.activeCall.value?.takeIf { it.contact.contactId == a.contactId }?.let { fallback(it, a.state) }
          else stopActive(a)
        }
      }
      else -> {} // ENCRYPTION_FAILED: red banner; the user decides (End call)
    }
  }

  private fun stopActive(a: Active) {
    if (active === a) active = null
    a.audio?.stop(); a.session?.close(); a.host?.close()
  }

  private fun onEnded(call: Call) {
    val id = call.contact.contactId
    prepared.remove(id)?.let { d -> scope.launch { d.await()?.close() } }
    releaseTorForCall(id) // Keyline 1.1.0: Tor goes dormant, then stops after the grace period unless messaging needs it
    mixedRelay.remove(id)
    val a = active?.takeIf { it.contactId == id } ?: return
    if (a.state.torOnly) {
      // Keyline 1.0.5, Tor only: the other side ended because the private path failed (or hung up). No relay redial.
      val byPeer = remoteEndedAt.remove(id)?.let { now() - it < 5_000 } == true
      if (byPeer && MixedTorCall.onPeerEndedBeforeConnect(true, a.role == Role.CALLEE, a.session != null, a.state.torFailed) == MixedTorCall.EndAction.WAIT_FOR_RELAY_REDIAL) {
        a.state.onionResult(null)
        // Keyline 1.1.0: a caller with Extra security off re-places the call on the relay right away. Wait for that first;
        // only if it doesn't come (the caller had Tor on and its Tor failed, or it hung up) show the Tor-only alert.
        awaitRedial[id] = now() + MixedTorCall.REDIAL_GRACE_MS // short: a later fresh call from them must ring, not auto-accept
        pendingTorAlert.remove(id)?.cancel()
        pendingTorAlert[id] = scope.launch {
          delay(MixedTorCall.REDIAL_GRACE_MS)
          awaitRedial.remove(id)
          if (pendingTorAlert.remove(id) != null && !mixedRelay.containsKey(id)) withContext(Dispatchers.Main) { showTorOnlyFallback(call.remoteHostId, call.contact, midCall = false) }
        }
      }
      relayNext.remove(id)
    } else if (a.session == null && a.role == Role.CALLEE) {
      // caller couldn't reach our onion and is re-placing the call on the relay
      a.state.onionResult(null); relayNext[id] = (now() + REDIAL_WINDOW_MS) to a.state
    } else if (relayNext[id]?.second !== a.state) relayNext.remove(id)
    stopActive(a)
  }

  /**
   * Keyline 1.0.5, Tor only: end the call (no relay, no direct path) and offer a voice message, which SimpleX sends over Tor.
   * Marks the active attempt failed first, so onEnded doesn't show the alert twice.
   */
  private suspend fun endTorOnly(contactId: Long, rh: Long?, contact: chat.simplex.common.model.Contact, midCall: Boolean) {
    active?.takeIf { it.contactId == contactId }?.let { a -> if (!a.state.torFailed) a.state.onionUnavailable("tor only: no private path"); stopActive(a) }
    relayNext.remove(contactId)
    withContext(Dispatchers.Main) {
      CallSoundsPlayer.stop()
      chatModel.activeCall.value?.takeIf { it.contact.contactId == contactId }?.let { chatModel.callManager.endCall(it) }
      showTorOnlyFallback(rh, contact, midCall)
    }
  }

  private suspend fun update(contactId: Long, f: (Call) -> Call) = withContext(Dispatchers.Main) {
    chatModel.activeCall.value?.takeIf { it.contact.contactId == contactId }?.let { chatModel.activeCall.value = f(it) }
  }
}

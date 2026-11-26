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
  /** Keyline 1.3.8: longest the callee waits for its onion descriptor upload before sending the offer anyway. */
  private const val PUBLISH_WAIT_MS = 8_000L
  private fun now() = System.currentTimeMillis()

  val installed get() = ::engine.isInitialized

  fun install(ctx: Context) {
    if (installed) return
    engine = PrivateCallEngine(ctx)
    engine.prewarm()
    PcCallHooks.onInvitation = ::onInvitation
    PcCallHooks.calleeAccept = ::calleeAccept
    PcCallHooks.onOffer = ::onOffer
    PcCallHooks.onAnswer = ::onAnswer
    PcCallHooks.onEnded = ::onEnded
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
    if (redialPending(id) && inv.callType.media == CallMediaType.Audio) {
      // the same call, re-placed on the relay after the onion attempt failed: the user already accepted it
      scope.launch(Dispatchers.Main) { chatModel.callManager.acceptIncomingCall(inv) }
      return true
    }
    relayNext.remove(id)
    if (inv.callType.media == CallMediaType.Audio && engine.available())
      prepared[id] = scope.async { runCatching { engine.prepareHost(20_000) }.onFailure { Log.e(TAG, "pc: prepareHost ${it.message}") }.getOrNull() }
    return false
  }

  private fun calleeAccept(inv: RcvCallInvitation, startWebRtc: () -> Unit): Boolean {
    val id = inv.contact.contactId
    if (redialPending(id)) return false
    val prep = prepared.remove(id) ?: return false
    scope.launch {
      val host = withTimeoutOrNull(3_000) { prep.await() }
      if (host == null) {
        relayNext[id] = (now() + REDIAL_WINDOW_MS) to PrivateCallState().also { it.onionUnavailable("tor not ready") }
        withContext(Dispatchers.Main) { startWebRtc() }; return@launch
      }
      val st = PrivateCallState(); val a = Active(id, Role.CALLEE, st, host, host.offer)
      a.link = CallLink { cause -> onDropped(a, cause) }; active = a
      // Keyline 1.3.8: publish before the offer. The onion was added when the phone started ringing; wait (bounded) until
      // Tor reports its descriptor UPLOADED, so the caller's first fetch finds it instead of failing with "No more HSDir
      // available" and falling back to the relay. Usually already done by the time the user taps Accept (returns at once).
      val pubMs = withContext(Dispatchers.IO) { runCatching { host.awaitPublished(PUBLISH_WAIT_MS) }.getOrNull() }
      Log.d(TAG, "pc: onion descriptor " + (if (pubMs != null) "uploaded after $pubMs ms" else "not confirmed within $PUBLISH_WAIT_MS ms (dial retries cover it)"))
      if (active !== a) return@launch
      val sentAt = System.nanoTime()
      controller.apiSendCallOffer(inv.remoteHostId, inv.contact, host.offer.toText(), "[]", CallMediaType.Audio, CallCapabilities(encryption = true))
      update(id) { it.copy(callState = CallState.OfferSent, localCapabilities = CallCapabilities(encryption = true)) }
      val s = host.accept(CallPathPolicy.ONION_TIMEOUT_MS + 6_000, a.link)
      if (s == null || active !== a) { s?.close(); return@launch }   // caller will end + redial on the relay
      st.onionResult(((System.nanoTime() - sentAt) / 1_000_000).coerceAtMost(CallPathPolicy.ONION_TIMEOUT_MS))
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
    if (!OnionOffer.isOffer(r.offer.rtcSession)) return false
    val offer = OnionOffer.parse(r.offer.rtcSession)
    val call = chatModel.activeCall.value?.takeIf { it.contact.apiId == r.contact.apiId } ?: return true
    val id = call.contact.contactId
    scope.launch {
      val st = PrivateCallState()
      if (offer == null || !engine.available()) { st.onionUnavailable(if (offer == null) "bad offer" else "private calls off"); fallback(call, st); return@launch }
      val a = Active(id, Role.CALLER, st, null, offer); a.link = CallLink { cause -> onDropped(a, cause) }; active = a
      update(id) { it.copy(callState = CallState.OfferReceived, hasSharedKey = true) }
      val (s, ms) = runCatching { engine.dial(offer, a.link) }.getOrElse { null to CallPathPolicy.ONION_TIMEOUT_MS }
      if (s == null || active !== a) { s?.close(); st.onionResult(null); fallback(call, st); return@launch }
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
        val s = if (a.role == Role.CALLER) engine.dial(a.offer, a.link, a.state.reconnectBudgetMs).first
                else a.host?.accept(a.state.reconnectBudgetMs + 2_000, a.link)
        if (active !== a) { s?.close(); return@launch }
        a.state.reconnectResult(s != null)
        if (s != null) { a.link.jb.resetClock(); a.session = s }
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
    val a = active?.takeIf { it.contactId == id } ?: return
    if (a.session == null && a.role == Role.CALLEE) {
      // caller couldn't reach our onion and is re-placing the call on the relay
      a.state.onionResult(null); relayNext[id] = (now() + REDIAL_WINDOW_MS) to a.state
    } else if (relayNext[id]?.second !== a.state) relayNext.remove(id)
    stopActive(a)
  }

  private suspend fun update(contactId: Long, f: (Call) -> Call) = withContext(Dispatchers.Main) {
    chatModel.activeCall.value?.takeIf { it.contact.contactId == contactId }?.let { chatModel.activeCall.value = f(it) }
  }
}

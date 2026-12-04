package pc.security

/**
 * Call path policy (M4): the private onion path is the DEFAULT. Try it first; only if it can't connect within
 * ONION_TIMEOUT_MS, start on the relay automatically. The badge says which path was used. Changing path DURING a call
 * from onion to relay is never silent: it raises the DOWNGRADE anomaly (red banner).
 */
object CallPathPolicy {
    const val ONION_TIMEOUT_MS = 6_000L // the owner, 23 Nov 2026: raised from 4 s after the M5 chutney runs (typical dial 3.8–4.0 s)
    enum class Path { ONION, RELAY, /** Keyline 1.0.5, Tor ON: no call path at all (offer a voice message over Tor instead). */ NONE }
    data class Decision(val path: Path, val fellBack: Boolean, val why: String)

    /** [onionConnectMs] = time the onion stream took to connect, or null if it failed / isn't available. */
    fun choose(onionAvailable: Boolean, onionConnectMs: Long?, torOnly: Boolean = false): Decision = when {
        torOnly -> if (onionAvailable && onionConnectMs != null && onionConnectMs <= TorOnlyCallPolicy.DIAL_BUDGET_MS)
            Decision(Path.ONION, false, "onion connected in $onionConnectMs ms")
            else Decision(Path.NONE, false, if (!onionAvailable) "onion path unavailable (Tor only: no relay)" else "onion failed (Tor only: no relay)")
        !onionAvailable -> Decision(Path.RELAY, true, "onion path unavailable")
        onionConnectMs != null && onionConnectMs <= ONION_TIMEOUT_MS -> Decision(Path.ONION, false, "onion connected in $onionConnectMs ms")
        else -> Decision(Path.RELAY, true, if (onionConnectMs == null) "onion failed" else "onion too slow ($onionConnectMs ms)")
    }
    fun midCallChange(from: Path, to: Path): Anomaly? = if (from == Path.ONION && to == Path.RELAY) Anomaly.DOWNGRADE else null
}

/**
 * Keyline 1.0.5: Tor ON (the default) means Tor-only calls, fail-closed. A call never moves to the WebRTC relay or a direct
 * path (both of which expose both IP addresses); if the onion path can't be set up, the call ends and the app offers a
 * voice message, which SimpleX sends over Tor (SOCKS) like any other message.
 *  - Callee: wait for the call onion's descriptor to be on the HSDirs before sending the offer (HS_DESC UPLOADED, control-spec).
 *    Not just the first upload: a client fetch goes to one of 6 HSDirs and each miss burns one ("No more HSDir available to
 *    query"), so wait for [PUBLISH_MIN_UPLOADS] uploads or [PUBLISH_SETTLE_MS] after the first, within [PUBLISH_WAIT_MS].
 *  - Caller: dial for up to [DIAL_BUDGET_MS] in [DIAL_ATTEMPT_MS] windows, retrying every [DIAL_RETRY_MS] (not 150 ms, which
 *    used up every HSDir in about a second) and purging Tor's HS client state between windows (SIGNAL NEWNYM ->
 *    hs_client_purge_state(): forgets which HSDirs were already asked and any cached failure).
 */
object TorOnlyCallPolicy {
    const val PUBLISH_WAIT_MS = 30_000L
    const val PUBLISH_MIN_UPLOADS = 4
    const val PUBLISH_SETTLE_MS = 2_500L
    const val DIAL_BUDGET_MS = 60_000L // 1.0.5: 60 s (was 30 s; box diag: 3/20 calls needed 30-49 s)
    const val DIAL_ATTEMPT_MS = 10_000L
    const val DIAL_RETRY_MS = 1_000L
    /** Callee listens this long after sending the offer (caller budget + signalling margin). */
    const val ACCEPT_MS = DIAL_BUDGET_MS + 10_000L
    /** Mid-call onion loss: reconnect privately for this long, then end the call (never the relay). */
    const val RECONNECT_BUDGET_MS = 15_000L
}

/**
 * Keyline 1.1.0 (11:29): when only ONE side has Extra security: Tor on, the voice call connects on the existing free
 * relay path (WebRTC, still end-to-end encrypted, the relay hides each IP from the other person) instead of failing closed,
 * and the Tor-on user sees [NOTE]. When BOTH sides have it on, calls stay Tor-only (TorOnlyCallPolicy, fail-closed).
 * How each side learns the other has it off (no new protocol message):
 *  - Tor-on CALLER: the callee answers with a WebRTC offer instead of an onion offer ([onPeerOffer]).
 *  - Tor-on CALLEE: it sends an onion offer; a caller without private calls ends that attempt and re-places the same call on
 *    the relay at once (existing fallback). The callee waits [REDIAL_GRACE_MS] for that re-placed invitation before showing
 *    the "couldn't connect over Tor" alert, and auto-accepts it as a relay call with the note ([onPeerEndedBeforeConnect]).
 */
object MixedTorCall {
    const val NOTE = "This call isn't going through Tor, so the relay can see your IP address. To call through Tor, you and your friend both need Extra security: Tor on."
    /** The re-placed relay invitation arrives within a second or two (one SMP round trip); 6 s leaves margin. Estimate. Also the
     *  window in which an invitation from them counts as that re-placed call (kept short so a fresh call still rings). */
    const val REDIAL_GRACE_MS = 6_000L

    enum class OfferAction { PRIVATE_ONION, RELAY_WITH_NOTE, NORMAL }
    /** Caller side, an audio call: what to do with the callee's offer. */
    fun onPeerOffer(localTorOn: Boolean, peerSentOnionOffer: Boolean): OfferAction = when {
        peerSentOnionOffer -> OfferAction.PRIVATE_ONION // both sides have private calls; Tor-only if local Tor is on
        localTorOn -> OfferAction.RELAY_WITH_NOTE         // peer has Extra security off: relay, not fail-closed
        else -> OfferAction.NORMAL
    }

    enum class EndAction { WAIT_FOR_RELAY_REDIAL, NOTHING }
    /** Callee side, Tor on: the caller ended our onion attempt before any stream came up. */
    fun onPeerEndedBeforeConnect(localTorOn: Boolean, isCallee: Boolean, sessionUp: Boolean, localTorFailed: Boolean): EndAction =
        if (localTorOn && isCallee && !sessionUp && !localTorFailed) EndAction.WAIT_FOR_RELAY_REDIAL else EndAction.NOTHING

    /** Callee side: an incoming audio invitation from [contact] while we wait for a re-placed relay call. */
    fun isRelayRedial(waitUntilMs: Long?, nowMs: Long, audio: Boolean): Boolean = audio && waitUntilMs != null && nowMs < waitUntilMs
}

/**
 * KeyLine 2.2.9: when a call may use the onion (Tor) path. Only when private calls are available on this phone AND Tor is
 * actually on for messages (KeylineTor.isOn). A stale private-calls flag with Tor off must never trigger the onion attempt:
 * that attempt plus the relay redial made Tor-off calls take 15-20 s after Accept.
 */
object OnionCallGate {
    fun useOnion(privateCallsAvailable: Boolean, torOnForMessages: Boolean): Boolean = privateCallsAvailable && torOnForMessages
}

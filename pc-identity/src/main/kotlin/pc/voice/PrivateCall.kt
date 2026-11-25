package pc.voice

import pc.security.*

/**
 * Path state for one call (onion-first, M5). The UI renders [inputs] through BadgeEngine.
 *  - Start: try onion; if it isn't up within CallPathPolicy.ONION_TIMEOUT_MS, start the relay call (amber, "Tor couldn't connect").
 *  - Mid-call onion drop: try to reconnect privately for [reconnectBudgetMs]; if that fails, move to the relay and raise
 *    DOWNGRADE (red banner, beep). Never silent.
 *  - Authentication failure on the stream: ENCRYPTION_FAILED (red), no automatic relay switch.
 */
class PrivateCallState(val reconnectBudgetMs: Long = CallPathPolicy.ONION_TIMEOUT_MS) {
    enum class Phase { CONNECTING_ONION, ONION, RECONNECTING_ONION, RELAY, ENDED }
    @Volatile var phase = Phase.CONNECTING_ONION; private set
    @Volatile var fellBack = false; private set
    @Volatile var downgraded = false; private set
    @Volatile var encryptionFailed = false; private set
    @Volatile var onionConnectMs: Long? = null; private set
    @Volatile var reason: String = ""; private set

    @Synchronized fun onionResult(connectMs: Long?) {
        val d = CallPathPolicy.choose(onionAvailable = true, onionConnectMs = connectMs)
        onionConnectMs = connectMs; reason = d.why
        if (d.path == CallPathPolicy.Path.ONION) phase = Phase.ONION else { fellBack = true; phase = Phase.RELAY }
    }
    @Synchronized fun onionUnavailable(why: String) { fellBack = true; phase = Phase.RELAY; reason = why }
    @Synchronized fun streamDropped(cause: String) {
        if (phase != Phase.ONION) return
        if (cause == "bye") { phase = Phase.ENDED; return }
        if (cause == "crypto") { encryptionFailed = true; return }
        phase = Phase.RECONNECTING_ONION; reason = "onion stream lost ($cause)"
    }
    @Synchronized fun reconnectResult(ok: Boolean) {
        if (phase != Phase.RECONNECTING_ONION) return
        if (ok) phase = Phase.ONION else { phase = Phase.RELAY; downgraded = CallPathPolicy.midCallChange(CallPathPolicy.Path.ONION, CallPathPolicy.Path.RELAY) == Anomaly.DOWNGRADE }
    }
    @Synchronized fun end() { phase = Phase.ENDED }

    /** Badge inputs. [relayInputs] = what the WebRTC relay call reports once it's running. */
    fun inputs(keyChanged: Boolean?, millis: Long, relayInputs: CallSecurityInputs? = null): CallSecurityInputs {
        val an = buildSet { if (downgraded) add(Anomaly.DOWNGRADE); if (encryptionFailed) add(Anomaly.ENCRYPTION_FAILED) }
        return when (phase) {
            Phase.ONION, Phase.RECONNECTING_ONION -> CallSecurityInputs(Transport.ONION_DIRECT, e2eConfirmed = !encryptionFailed, torConfirmed = true,
                iceSocketsOpen = false, keyChanged = keyChanged, millisSinceStart = millis, anomalies = an)
            Phase.RELAY -> (relayInputs ?: CallSecurityInputs(millisSinceStart = millis, keyChanged = keyChanged))
                .let { it.copy(anomalies = it.anomalies + an, onionFellBack = fellBack, keyChanged = keyChanged) }
            else -> CallSecurityInputs(millisSinceStart = millis, keyChanged = keyChanged, anomalies = an)
        }
    }
}

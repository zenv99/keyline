package pc.security

/**
 * Call path policy (Zen, M4): the private onion path is the DEFAULT. Try it first; only if it can't connect within
 * ONION_TIMEOUT_MS, start on the relay automatically. The badge says which path was used. Changing path DURING a call
 * from onion to relay is never silent: it raises the DOWNGRADE anomaly (red banner).
 */
object CallPathPolicy {
    const val ONION_TIMEOUT_MS = 6_000L // Zen, 23 Nov 2026: raised from 4 s after the M5 chutney runs (typical dial 3.8–4.0 s)
    enum class Path { ONION, RELAY }
    data class Decision(val path: Path, val fellBack: Boolean, val why: String)

    /** [onionConnectMs] = time the onion stream took to connect, or null if it failed / isn't available. */
    fun choose(onionAvailable: Boolean, onionConnectMs: Long?): Decision = when {
        !onionAvailable -> Decision(Path.RELAY, true, "onion path unavailable")
        onionConnectMs != null && onionConnectMs <= ONION_TIMEOUT_MS -> Decision(Path.ONION, false, "onion connected in $onionConnectMs ms")
        else -> Decision(Path.RELAY, true, if (onionConnectMs == null) "onion failed" else "onion too slow ($onionConnectMs ms)")
    }
    fun midCallChange(from: Path, to: Path): Anomaly? = if (from == Path.ONION && to == Path.RELAY) Anomaly.DOWNGRADE else null
}

package pc.voice

/**
 * Decides when to suggest "Poor connection? Switch to encrypted voice notes" on a live call. Pure logic, no I/O.
 *
 * Poor = sustained packet loss (>= [lossPoorPct] for [sustainSamples] samples in a row), sustained jitter
 * (>= [jitterPoorMs] likewise), or [reconnectsPoor] reconnects inside [windowMs]. The prompt clears after [clearAfterMs]
 * of good samples, and a dismissal snoozes it for [snoozeMs] so it never nags.
 */
class CallQualityMonitor(
    private val windowMs: Long = 30_000,
    private val lossPoorPct: Double = 8.0,
    private val jitterPoorMs: Int = 120,
    private val reconnectsPoor: Int = 2,
    private val sustainSamples: Int = 3,
    private val clearAfterMs: Long = 10_000,
    private val snoozeMs: Long = 120_000,
) {
    enum class Reason { PACKET_LOSS, JITTER, RECONNECTS }

    private var badRun = 0
    private var lastBadAt: Long? = null
    private val reconnects = ArrayDeque<Long>()
    private var snoozeUntil = Long.MIN_VALUE
    var reason: Reason? = null; private set

    /** One measurement (about once a second). Null fields = not measured on this call path. */
    fun sample(nowMs: Long, lossPct: Double? = null, jitterMs: Int? = null) {
        val lossBad = lossPct != null && lossPct >= lossPoorPct
        val jitterBad = jitterMs != null && jitterMs >= jitterPoorMs
        if (lossBad || jitterBad) {
            badRun++
            if (badRun >= sustainSamples) { lastBadAt = nowMs; reason = if (lossBad) Reason.PACKET_LOSS else Reason.JITTER }
        } else badRun = 0
    }

    fun reconnect(nowMs: Long) {
        reconnects.addLast(nowMs)
        while (reconnects.isNotEmpty() && nowMs - reconnects.first() > windowMs) reconnects.removeFirst()
        if (reconnects.size >= reconnectsPoor) { lastBadAt = nowMs; reason = Reason.RECONNECTS }
    }

    fun dismiss(nowMs: Long) { snoozeUntil = nowMs + snoozeMs }

    /** true while the voice-note suggestion should be visible. */
    fun shouldPrompt(nowMs: Long): Boolean {
        val bad = lastBadAt ?: return false
        if (nowMs - bad > clearAfterMs) { reason = null; return false }
        return nowMs >= snoozeUntil
    }

    companion object {
        /** Loss proxy for the onion (TCP) path from jitter-buffer counters between two snapshots: concealed + late frames. */
        fun lossPct(played: Int, concealed: Int, droppedLate: Int): Double? {
            val total = played + concealed + droppedLate
            return if (total <= 0) null else (concealed + droppedLate) * 100.0 / total
        }
    }
}

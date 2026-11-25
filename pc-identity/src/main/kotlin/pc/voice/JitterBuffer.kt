package pc.voice

/**
 * Playout buffer tuned for TCP-over-Tor: nothing is ever lost, but head-of-line stalls deliver frames late in a burst.
 *
 * Pure logic, driven by [tick] every [frameMs] (the audio clock). Policy:
 *  - Target delay adapts to the observed excess transit (p95 over the last [windowFrames] arrivals, + margin), clamped
 *    to [minTargetMs]..[maxTargetMs]; starts at [initialTargetMs].
 *  - Missing frame at its slot: conceal (Opus PLC) and HOLD the position for up to [maxHoldMs]. A TCP stall
 *    then costs a short concealment but no audio is skipped. Past [maxHoldMs] we skip ahead (the frames are dropped
 *    when they arrive late), so a long stall can't grow the delay without bound.
 *  - After a stall the buffer is deeper than the target: catch up by dropping 1 of every [catchUpEvery] frames until the
 *    depth is back near target (about 1.33x speed by default; a real build can time-stretch here instead).
 */
class JitterBuffer(
    val frameMs: Int = 20,
    val initialTargetMs: Int = 200,
    val minTargetMs: Int = 60,
    val maxTargetMs: Int = 600,
    val maxHoldMs: Int = 400,
    val catchUpEvery: Int = 4,
    val windowFrames: Int = 200,
    val marginMs: Int = 20,
) {
    sealed class Out { class Play(val seq: Long, val payload: ByteArray) : Out(); object Conceal : Out() }
    data class Stats(var played: Int = 0, var concealed: Int = 0, var droppedLate: Int = 0, var droppedCatchUp: Int = 0, var holds: Int = 0)

    val stats = Stats()
    private val q = java.util.TreeMap<Long, ByteArray>()
    private var next = -1L                 // next seq to play; -1 until started
    private var startAt = -1L              // local ms when playout starts
    private var heldMs = 0
    private var catchUpCount = 0
    private val excess = ArrayDeque<Int>()
    private var minTransit = Long.MAX_VALUE
    private var newest = -1L
    var targetMs = initialTargetMs; private set

    /** [seq] audio frame index (0,1,2…), [senderMs] sender's capture clock, [nowMs] local arrival clock. */
    @Synchronized fun push(seq: Long, senderMs: Long, nowMs: Long, payload: ByteArray) {
        val transit = nowMs - senderMs
        if (transit < minTransit) minTransit = transit
        excess.addLast((transit - minTransit).toInt()); if (excess.size > windowFrames) excess.removeFirst()
        if (excess.size >= 25) { val s = excess.sorted(); targetMs = (s[(s.size * 95) / 100 - 1] + marginMs).coerceIn(minTargetMs, maxTargetMs) }
        if (next >= 0 && seq < next) { stats.droppedLate++; return }
        q[seq] = payload; if (seq > newest) newest = seq
        if (next < 0) { next = seq; startAt = nowMs + targetMs }
    }

    /** After a private reconnect the sender's clock restarts: forget transit history (keep the play position). */
    @Synchronized fun resetClock() { minTransit = Long.MAX_VALUE; excess.clear() }

    /** Buffered audio ahead of the play position, ms. */
    @Synchronized fun depthMs(): Int = if (next < 0 || newest < next) 0 else ((newest - next + 1) * frameMs).toInt()

    /** Call once per [frameMs] of audio. Returns null before playout has started. */
    @Synchronized fun tick(nowMs: Long): Out? {
        if (next < 0 || nowMs < startAt) return null
        // catch up after a stall
        if (depthMs() > targetMs + 3 * frameMs && q.containsKey(next) && ++catchUpCount % catchUpEvery == 0) { q.remove(next); next++; stats.droppedCatchUp++ }
        val f = q.remove(next)
        if (f != null) { next++; heldMs = 0; stats.played++; return Out.Play(next - 1, f) }
        stats.concealed++
        if (heldMs < maxHoldMs) { heldMs += frameMs; stats.holds++ }  // hold: wait for the stalled frame
        else { next++ }                                               // give up on this frame; it'll be dropped when it lands
        while (q.isNotEmpty() && q.firstKey() < next) { q.pollFirstEntry(); stats.droppedLate++ }
        return Out.Conceal
    }
}

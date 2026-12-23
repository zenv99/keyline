package pc.android.phonelink.jmp

import pc.android.phonelink.jmp.call.JmpCall

/**
 * 2.2.38: the phone line's own call history, kept on the phone only (same Keystore-encrypted vault as the texts).
 * One row per call that actually happened: answered (IN), placed (OUT) or MISSED. A call declined, or answered on
 * another phone sharing the line, is not a missed call and has no row. Numbers are never logged.
 */
data class JmpCallEntry(val id: String, val thread: String, val dir: Dir, val atMs: Long, val durationSec: Int = 0) {
    enum class Dir { IN, OUT, MISSED }
}

object JmpCallLog {
    /** Reserved read-mark key: when the Calls tab was last viewed. Not a phone number, so it never matches a text thread. */
    const val CALLS_MARK = "#calls"
    const val MAX_ENTRIES = 500
    const val MISSED_ERROR = "Missed call"

    /** The history row for a call that just ended, or null if it leaves none. */
    fun entryFor(call: JmpCall, previous: JmpCall?, nowMs: Long): JmpCallEntry? {
        if (call.live) return null
        if (previous != null && !previous.live) return null   // already terminal: don't write twice
        val connected = call.connectedAtMs
        val dur = if (connected != null) ((nowMs - connected) / 1000L).coerceIn(0L, 86_400L).toInt() else 0
        return when {
            call.outgoing -> JmpCallEntry(call.sid, call.number, JmpCallEntry.Dir.OUT, nowMs, dur)
            connected != null -> JmpCallEntry(call.sid, call.number, JmpCallEntry.Dir.IN, nowMs, dur)
            call.error == MISSED_ERROR -> JmpCallEntry(call.sid, call.number, JmpCallEntry.Dir.MISSED, nowMs)
            else -> null   // declined here, or answered / declined on another phone
        }
    }

    fun add(list: List<JmpCallEntry>, e: JmpCallEntry): List<JmpCallEntry> =
        if (list.any { it.id == e.id }) list else (list + e).takeLast(MAX_ENTRIES)

    /** Missed calls not yet seen: newer than the first-run baseline and the last time the Calls tab was viewed. */
    fun missedUnread(list: List<JmpCallEntry>, marks: Map<String, Long>): Int {
        val since = maxOf(marks[JmpUnread.ALL] ?: 0L, marks[CALLS_MARK] ?: 0L)
        return list.count { it.dir == JmpCallEntry.Dir.MISSED && it.atMs > since }
    }
}

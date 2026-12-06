package pc.android.home

/**
 * KeyLine 2.2.11: what the "Extra security: Tor" switch shows (pure, unit-tested).
 *
 * The Settings screen re-reads the real Tor state every second. Before 2.2.11 that read overwrote the switch at once,
 * so a tap flipped it and the next read flipped it back until the background apply had finished. The apply ran on
 * the app's shared one-at-a-time background queue, so when that queue was busy the switch kept snapping back and
 * looked dead. Now a tap is held as [pending] until the apply finishes (or [HOLD_MS] passes), and the read can't undo it.
 */
data class ExtraTorToggle(val actual: Boolean, val pending: Boolean? = null, val pendingSince: Long = 0L) {
    val shown: Boolean get() = pending ?: actual
    /** The switch never has a disabled state: it can always be tapped. */
    val enabled: Boolean get() = true

    fun tap(on: Boolean, now: Long): ExtraTorToggle = copy(pending = on, pendingSince = now)
    /** The apply finished; [actualNow] is the re-read state. */
    fun applied(actualNow: Boolean): ExtraTorToggle = ExtraTorToggle(actualNow)
    /** Periodic read of the real state. Ignored while a tap is being applied (unless it is stuck past [HOLD_MS]). */
    fun poll(actualNow: Boolean, now: Long): ExtraTorToggle =
        if (pending != null && (actualNow == pending || now - pendingSince > HOLD_MS)) ExtraTorToggle(actualNow)
        else copy(actual = actualNow)

    companion object { const val HOLD_MS = 15_000L }
}

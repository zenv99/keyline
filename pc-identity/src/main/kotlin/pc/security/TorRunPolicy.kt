package pc.security

/**
 * Keyline 1.1.0 (alerts/battery): when the embedded Tor may run. Pure logic, no Android, unit-tested.
 *
 * Before 1.1.0 Tor was started at every app start (prewarm) and never stopped, so it ran 24/7 even when only calls used it.
 * Now Tor runs only while something needs it:
 *  - MESSAGING: the user has Tor on for messages (SimpleX SOCKS proxy -> embedded Tor). Instant alerts then need Tor up.
 *  - CALL: an audio call is ringing, being dialled or in progress (the ring itself arrives over the normal message
 *    connection as a call invitation, so Tor is not needed to ring; it is needed to host/dial the call's onion).
 *  - FETCH: a periodic ("Battery saver") check is running while Tor is on for messages.
 * When nothing needs it, Tor is stopped after a grace period (kept short on low-RAM phones). Tor's own
 * DormantClientTimeout (see [TORRC]) makes it stop building circuits during that grace period.
 */
object TorRunPolicy {
    enum class Reason { MESSAGING, CALL, FETCH }
    enum class Action { RUN, IDLE_GRACE, STOP }

    /**
     * Low-RAM phones: Android's own flag, or total RAM below 5 GiB. Phones sold as "4 GB" report about 3.6 GiB and are
     * included; phones sold as "6 GB" report about 5.5 GiB and are not.
     */
    const val LOW_RAM_TOTAL_BYTES: Long = 5L * 1024 * 1024 * 1024
    fun isLowRam(isLowRamDevice: Boolean, totalMemBytes: Long): Boolean =
        isLowRamDevice || (totalMemBytes in 1 until LOW_RAM_TOTAL_BYTES)

    /**
     * Keyline 2.0: also low-RAM when Android gives this app a small heap (ActivityManager.memoryClass, MB). 192 MB or less is
     * typical of 2-3 GB phones; 4 GB+ phones report 256 MB or more. 0 = unknown.
     */
    const val LOW_MEMORY_CLASS_MB: Int = 192
    fun isLowRam(isLowRamDevice: Boolean, totalMemBytes: Long, memoryClassMb: Int): Boolean =
        isLowRam(isLowRamDevice, totalMemBytes) || (memoryClassMb in 1..LOW_MEMORY_CLASS_MB)

    /**
     * Keyline 2.0: onTrimMemory levels at which an IDLE Tor (no call ringing or in progress, not on for messages) is stopped
     * at once instead of waiting out the grace period: the system is short of memory (RUNNING_LOW 10, RUNNING_CRITICAL 15) or
     * the app is on the cached LRU list (BACKGROUND 40 and up). UI_HIDDEN (20), the normal "app went to background", does not
     * stop it, so a quick call-back still starts fast. A Tor that is needed is never stopped here.
     */
    fun stopIdleOnTrim(level: Int): Boolean = level == 10 || level == 15 || level >= 40

    /** Keyline 2.0: when the last need goes away (call ended, check done), Tor is put dormant at once rather than after 10 min. */
    fun dormantWhenIdle(needs: Set<Reason>): Boolean = needs.isEmpty()

    /** Keep Tor (dormant) this long after the last need, so a redial or call-back starts fast; then stop it. */
    const val STOP_GRACE_MS: Long = 15 * 60_000L
    const val STOP_GRACE_LOW_RAM_MS: Long = 2 * 60_000L
    fun stopGraceMs(lowRam: Boolean) = if (lowRam) STOP_GRACE_LOW_RAM_MS else STOP_GRACE_MS

    /** Starting Tor before anything needs it (prewarm) is never done on low-RAM phones. */
    fun prewarmAllowed(lowRam: Boolean) = !lowRam

    fun decide(needs: Set<Reason>, msSinceLastNeed: Long, lowRam: Boolean): Action = when {
        needs.isNotEmpty() -> Action.RUN
        msSinceLastNeed >= stopGraceMs(lowRam) -> Action.STOP
        else -> Action.IDLE_GRACE
    }

    /**
     * User torrc for the embedded Tor (Guardian Project TorService reads it with -f, after its own torrc-defaults).
     * Only documented Tor client options, no crypto changes:
     *  - ReducedConnectionPadding 1: Tor's documented option for mobile clients. The guard stops sending netflow padding
     *    to the phone (by default a cell every 1.5-9.5 s on an idle connection, which keeps waking the CPU and radio);
     *    the client pads every 9-14 s only while awake and closes idle connections sooner.
     *    Trade-off: weaker protection against an ISP's netflow-record analysis (padding-spec, section 2).
     *  - DormantClientTimeout 10 minutes (Tor's minimum): with no client activity Tor stops building circuits and
     *    fetching directory info. Open streams (Tor on for messages) count as activity, so messaging is unaffected.
     *  - DormantCanceledByStartup 1: starting Tor for a call always starts it active.
     */
    const val TORRC: String = "ReducedConnectionPadding 1\nDormantClientTimeout 10 minutes\nDormantCanceledByStartup 1\n"
}

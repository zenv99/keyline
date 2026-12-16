package chat.simplex.common

/**
 * Wake locks for receiving while the phone sleeps. Pure logic, unit-tested.
 *
 * KeyLine 2.2.12: back to upstream SimpleX timing. Instant notifications depend on these short wake-ups to reconnect dead
 * relay connections in deep sleep (upstream comment in SimplexService). Keyline 2.0 had shortened them for battery
 * (10 s after events, 60 s after network changes, early release when offline); on phones with strict deep sleep that left
 * messages waiting until the app was opened. Kept from 2.0: one network lock at a time (no stacking) and the flap backoff.
 */
/** KeyLine 2.2.15: called on each SMP receive (radio is up), so Phone Link's JMP keepalive can ride the same wake. */
object KeylineRadioWake { @Volatile var hook: (() -> Unit)? = null }

object KeylineWakePolicy {
  const val RECEIVE_LOCK_TIMEOUT_MS = 60_000L
  const val RECEIVE_HOLD_CALL_MS = 30_000L
  /** 2.2.12: upstream's 30 s after every event again (10 s was too short to reconnect on phones with strict deep sleep). */
  const val RECEIVE_HOLD_OTHER_MS = 30_000L
  fun receiveHoldMs(callSignal: Boolean): Long = if (callSignal) RECEIVE_HOLD_CALL_MS else RECEIVE_HOLD_OTHER_MS

  /** 2.2.12: upstream's 180 s for every network change again. SimpleX relies on this window to reconnect while the phone
   *  sleeps; the shorter 2.0 values left dead connections on phones with strict deep sleep until the app was opened. */
  const val NETWORK_LOCK_DIRECT_MS = 180_000L
  const val NETWORK_LOCK_PROXY_MS = 180_000L
  /** 2.2.12: offline holds 180 s too, like upstream, so a quick Wi-Fi -> mobile switch reconnects before the phone sleeps. */
  const val NETWORK_LOCK_OFFLINE_CAP_MS = 180_000L
  fun networkLockMs(online: Boolean, viaProxy: Boolean): Long = when {
    !online -> NETWORK_LOCK_OFFLINE_CAP_MS
    viaProxy -> NETWORK_LOCK_PROXY_MS
    else -> NETWORK_LOCK_DIRECT_MS
  }
  /** Upstream: offline is reported after 3 s, in case another network takes over (Wi-Fi -> mobile). */
  const val OFFLINE_REPORT_DELAY_MS = 3_000L
}

/**
 * Keyline 2.0: backoff for connectivity flaps. The first changes in a quiet period apply at once (a real Wi-Fi <-> mobile
 * switch reconnects with no added delay, so incoming calls are not delayed). From the [threshold]th change within
 * [windowMs] the change is applied after 2 s, 4 s, 8 s, capped at [maxMs]; only the latest state is applied, so a flapping
 * network causes one reconnect instead of a storm.
 */
class NetworkFlapBackoff(
  private val windowMs: Long = 30_000L,
  private val threshold: Int = 3,
  private val baseMs: Long = 2_000L,
  private val maxMs: Long = 10_000L,
) {
  private val times = ArrayDeque<Long>()
  @Synchronized fun delayFor(nowMs: Long): Long {
    while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
    times.addLast(nowMs)
    val over = times.size - threshold
    if (over < 0) return 0L
    return minOf(maxMs, baseMs shl minOf(over, 10))
  }
}

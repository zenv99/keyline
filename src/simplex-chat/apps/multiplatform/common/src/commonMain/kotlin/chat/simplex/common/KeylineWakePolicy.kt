package chat.simplex.common

/**
 * Keyline 2.0 (27 Nov 2026: lighter Instant mode, calls must still always ring). Pure logic, unit-tested.
 *
 * Receive loop (SimpleXAPI.startReceiver): upstream holds a partial wake lock for 30 s after EVERY received event, mainly to
 * avoid a race with the incoming-call activity (upstream comment). Keyline keeps the full 30 s after call signalling events
 * and holds 10 s after everything else, which is still long enough to post a notification (that happens inside
 * processReceivedMsg, before the hold starts). The 60 s safety timeout on each lock is unchanged.
 *
 * Network changes (NetworkObserver): upstream takes a 180 s wake lock on every change and never releases it early, and the
 * locks stack on flapping networks. Keyline releases the previous lock when a new change arrives, holds 60 s after going
 * online on a direct connection (two direct connect timeouts, NetCfg.defaults tcpConnectTimeout background 45 s) and keeps 180 s
 * only when messages go through a SOCKS proxy (Tor), where reconnecting is slow. Going offline there is nothing to reconnect,
 * so the lock is held only until the offline state has been reported.
 *
 * SMP ping interval (NetCfg.defaults, 20 min) and TCP keepalive (Keyline 120 s) are not changed.
 */
object KeylineWakePolicy {
  const val RECEIVE_LOCK_TIMEOUT_MS = 60_000L
  const val RECEIVE_HOLD_CALL_MS = 30_000L
  const val RECEIVE_HOLD_OTHER_MS = 10_000L
  fun receiveHoldMs(callSignal: Boolean): Long = if (callSignal) RECEIVE_HOLD_CALL_MS else RECEIVE_HOLD_OTHER_MS

  /** 2.2.12: back to upstream's 180 s. The relays reconnect inside this window after a network change; 60 s was too short
   *  on phones with strict deep sleep, which left dead connections until the app was opened. */
  const val NETWORK_LOCK_DIRECT_MS = 180_000L
  const val NETWORK_LOCK_PROXY_MS = 180_000L
  /** Offline: held only until the offline state is reported; this is just the safety cap. */
  const val NETWORK_LOCK_OFFLINE_CAP_MS = 20_000L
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

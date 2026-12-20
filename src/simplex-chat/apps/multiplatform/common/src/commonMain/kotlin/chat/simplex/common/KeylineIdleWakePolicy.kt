package chat.simplex.common

/**
 * KeyLine 2.2.16: idle wake for Instant mode. Pure logic, unit-tested.
 *
 * Why: in deep sleep the CPU is suspended, so neither the kernel TCP keepalive nor the core's 10-minute relay PING runs.
 * A carrier or router NAT then drops the idle relay link without either side knowing, and the relay's next message is
 * lost on the dead mapping until the app is opened (which wakes the CPU and reconnects). Nothing woke the app in Instant
 * mode: the only periodic job (ServiceStartWorker) runs every 3 hours and only restarts a stopped service.
 *
 * Fix: an inexact allow-while-idle alarm (no permission needed; Android lets it fire in Doze, at most about once per 9 min)
 * wakes the app every [INTERVAL_MS]. If no relay event arrived for [QUIET_MS], it reconnects all relays (the same action as
 * the upstream "Reconnect all servers" button): new links are made and any waiting messages are delivered on resubscribe.
 * A wake lock of [lockMs] keeps the CPU up while that runs. Busy links (recent events) are left alone.
 */
object KeylineIdleWakePolicy {
  const val INTERVAL_MS = 15 * 60_000L
  const val QUIET_MS = 10 * 60_000L
  const val MIN_GAP_MS = 5 * 60_000L
  const val LOCK_DIRECT_MS = 45_000L
  const val LOCK_PROXY_MS = 90_000L // Tor builds new circuits first

  @Volatile var lastEventAt: Long = 0L
  @Volatile var lastReconnectAt: Long = 0L

  fun noteEvent(now: Long = System.currentTimeMillis()) { lastEventAt = now }
  fun noteReconnect(now: Long = System.currentTimeMillis()) { lastReconnectAt = now }

  fun lockMs(viaProxy: Boolean): Long = if (viaProxy) LOCK_PROXY_MS else LOCK_DIRECT_MS

  fun shouldReconnect(foreground: Boolean, chatRunning: Boolean, online: Boolean, now: Long,
                      lastEvent: Long = lastEventAt, lastReconnect: Long = lastReconnectAt): Boolean =
    !foreground && chatRunning && online && now - lastEvent >= QUIET_MS && now - lastReconnect >= MIN_GAP_MS

  /** 2.2.17: the core reports dead or pending relay subscriptions: reconnect even if events arrived lately. */
  fun reconnectUnhealthy(unhealthy: Boolean, foreground: Boolean, chatRunning: Boolean, online: Boolean, now: Long,
                         lastReconnect: Long = lastReconnectAt): Boolean =
    unhealthy && !foreground && chatRunning && online && now - lastReconnect >= MIN_GAP_MS

  /**
   * 2.2.23: idle-wake reconnect decision. When the core reports healthy active subscriptions (session active,
   * active > 0, pending == 0), NEVER tear down healthy relays just because no chat message arrived recently.
   * Only reconnect when subscriptions/session are unhealthy, or fall back to quiet-time check if subs could not be read.
   */
  fun shouldReconnectOnWake(
    subsKnown: Boolean,
    healthy: Boolean,
    foreground: Boolean,
    chatRunning: Boolean,
    online: Boolean,
    now: Long,
    lastEvent: Long = lastEventAt,
    lastReconnect: Long = lastReconnectAt,
  ): Boolean {
    if (foreground || !chatRunning || !online || now - lastReconnect < MIN_GAP_MS) return false
    return if (subsKnown) !healthy else now - lastEvent >= QUIET_MS
  }
}

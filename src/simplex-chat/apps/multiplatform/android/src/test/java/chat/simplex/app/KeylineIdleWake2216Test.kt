package chat.simplex.app

import chat.simplex.common.KeylineIdleWakePolicy as P
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.16: idle wake keeps Instant alerts arriving while the phone sleeps. */
class KeylineIdleWake2216Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun policy_reconnects_only_quiet_background_online() {
    val now = 10_000_000_000L
    assertTrue(P.shouldReconnect(false, true, true, now, lastEvent = now - P.QUIET_MS, lastReconnect = 0L))
    assertFalse(P.shouldReconnect(true, true, true, now, now - P.QUIET_MS, 0L))      // app open
    assertFalse(P.shouldReconnect(false, false, true, now, now - P.QUIET_MS, 0L))    // chat not running
    assertFalse(P.shouldReconnect(false, true, false, now, now - P.QUIET_MS, 0L))    // offline
    assertFalse(P.shouldReconnect(false, true, true, now, now - 60_000L, 0L))        // relays talking
    assertFalse(P.shouldReconnect(false, true, true, now, 0L, now - 60_000L))        // just reconnected
  }

  @Test fun timings() {
    assertEquals(15 * 60_000L, P.INTERVAL_MS)
    assertTrue(P.INTERVAL_MS >= 9 * 60_000L) // Doze allows an allow-while-idle alarm about once per 9 min
    assertTrue(P.QUIET_MS < P.INTERVAL_MS)
    assertEquals(45_000L, P.lockMs(false)); assertEquals(90_000L, P.lockMs(true))
  }

  @Test fun wired_without_new_permissions() {
    val w = src("android/src/main/java/chat/simplex/app/KeylineIdleWake.kt")
    assertTrue(w.contains("setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP"))
    assertFalse(w.contains("setExact"))
    assertTrue(w.contains("ChatController.reconnectAllServers(null)"))
    val m = src("android/src/main/AndroidManifest.xml")
    assertTrue(m.contains("android:name=\".KeylineIdleWake\$Receiver\""))
    assertFalse(m.contains("SCHEDULE_EXACT_ALARM")); assertFalse(m.contains("USE_EXACT_ALARM"))
    val s = src("android/src/main/java/chat/simplex/app/SimplexService.kt")
    assertTrue(s.contains("KeylineIdleWake.arm(self)"))
    assertEquals(2, Regex("KeylineIdleWake.armIfInstant\\(context\\)").findAll(s).count())
    val a = src("android/src/main/java/chat/simplex/app/SimplexApp.kt")
    assertTrue(a.contains("if (mode == NotificationsMode.SERVICE) KeylineIdleWake.arm(SimplexApp.context) else KeylineIdleWake.cancel(SimplexApp.context)"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").contains("KeylineIdleWakePolicy.noteEvent()"))
  }

  @Test fun wake_does_not_reconnect_when_subscriptions_are_healthy() {
    val now = 10_000_000_000L
    // subs=4/0 session=true -> healthy=true -> NEVER tear down relays even if quiet
    assertFalse(P.shouldReconnectOnWake(subsKnown = true, healthy = true, foreground = false, chatRunning = true, online = true, now = now, lastEvent = 0L, lastReconnect = 0L))
    // subs unhealthy (pending > 0 or active == 0 or session == false) -> reconnect
    assertTrue(P.shouldReconnectOnWake(subsKnown = true, healthy = false, foreground = false, chatRunning = true, online = true, now = now, lastEvent = now - 1000L, lastReconnect = 0L))
    // subs unknown -> fall back to quiet-time rule
    assertTrue(P.shouldReconnectOnWake(subsKnown = false, healthy = false, foreground = false, chatRunning = true, online = true, now = now, lastEvent = now - P.QUIET_MS, lastReconnect = 0L))
    assertFalse(P.shouldReconnectOnWake(subsKnown = false, healthy = false, foreground = false, chatRunning = true, online = true, now = now, lastEvent = now - 60_000L, lastReconnect = 0L))
    // respects MIN_GAP_MS, foreground, offline, stopped
    assertFalse(P.shouldReconnectOnWake(subsKnown = true, healthy = false, foreground = true, chatRunning = true, online = true, now = now, lastEvent = 0L, lastReconnect = 0L))
    assertFalse(P.shouldReconnectOnWake(subsKnown = true, healthy = false, foreground = false, chatRunning = true, online = false, now = now, lastEvent = 0L, lastReconnect = 0L))
    assertFalse(P.shouldReconnectOnWake(subsKnown = true, healthy = false, foreground = false, chatRunning = true, online = true, now = now, lastEvent = 0L, lastReconnect = now - 60_000L))
  }

  @Test fun relay_drop_host_extraction_is_hostname_only() {
    assertEquals("smp11.simplex.im", chat.simplex.common.KeylineDeliveryLog.extractSafeRelayHost("""{"type":"hostDisconnected","host":"smp://fp123456@smp11.simplex.im:5223,abc.onion"}"""))
    assertEquals("xftp2.simplex.im", chat.simplex.common.KeylineDeliveryLog.extractSafeRelayHost("""{"type":"chatErrors","info":"timeout on xftp2.simplex.im"}"""))
    assertNull(chat.simplex.common.KeylineDeliveryLog.extractSafeRelayHost("""{"type":"chatErrors","info":"secret user text"}"""))
  }
}

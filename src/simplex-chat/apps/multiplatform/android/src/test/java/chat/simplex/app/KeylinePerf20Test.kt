package chat.simplex.app

import chat.simplex.common.KeylineWakePolicy
import chat.simplex.common.NetworkFlapBackoff
import chat.simplex.common.model.NotificationsMode
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Keyline 2.0 : lighter Instant mode without hurting calls. */
class KeylinePerf20Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun instant_stays_the_default() {
    assertEquals(NotificationsMode.SERVICE, NotificationsMode.default)
  }

  @Test fun receive_hold_keeps_30s_for_calls() {
    assertEquals(30_000L, KeylineWakePolicy.receiveHoldMs(callSignal = true))
    assertEquals(30_000L, KeylineWakePolicy.receiveHoldMs(callSignal = false))
    assertEquals(60_000L, KeylineWakePolicy.RECEIVE_LOCK_TIMEOUT_MS)
    val api = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue(api.contains("is CR.CallInvitation, is CR.CallOffer, is CR.CallAnswer, is CR.CallExtraInfo, is CR.CallEnded -> true"))
    assertTrue(api.contains("delay(holdMs)"))
    assertFalse(api.contains("delay(30000)\n            release()"))
  }

  @Test fun network_lock_sizes() {
    assertEquals(180_000L, KeylineWakePolicy.networkLockMs(online = true, viaProxy = false))
    assertEquals(180_000L, KeylineWakePolicy.networkLockMs(online = true, viaProxy = true))
    assertEquals(180_000L, KeylineWakePolicy.networkLockMs(online = false, viaProxy = true))
    val obs = src("common/src/androidMain/kotlin/chat/simplex/common/helpers/NetworkObserver.kt")
    assertTrue("previous lock released, no stacking", obs.contains("releaseNetworkLock() // upstream stacked"))
    assertFalse(obs.contains("getWakeLock(timeout = 180000)"))
    assertFalse("offline keeps the lock (upstream)", obs.contains("release() // offline"))
  }

  @Test fun flap_backoff() {
    val b = NetworkFlapBackoff()
    assertEquals(0L, b.delayFor(0))       // a real switch applies at once
    assertEquals(0L, b.delayFor(1_000))
    assertEquals(2_000L, b.delayFor(2_000)) // 3rd change in 30 s
    assertEquals(4_000L, b.delayFor(3_000))
    assertEquals(8_000L, b.delayFor(4_000))
    assertEquals(10_000L, b.delayFor(5_000)) // capped
    assertEquals(10_000L, b.delayFor(6_000))
    assertEquals(0L, b.delayFor(100_000))  // quiet again: no delay
  }

  @Test fun no_permanent_wakelock_and_ping_unchanged() {
    val svc = src("android/src/main/java/chat/simplex/app/SimplexService.kt")
    assertTrue("upstream #6176 permanent wake lock stays commented out", svc.contains("//        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager).run {"))
    val api = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertEquals(2, Regex("smpPingInterval = 1200_000_000").findAll(api).count())
  }

  @Test fun tor_dormant_after_call_and_trim() {
    val demand = File(mp, "../../../../pc-android/src/main/kotlin/pc/android/voice/TorDemand.kt").readText()
    assertTrue(demand.contains("if (TorRunPolicy.dormantWhenIdle(needs())) tor.sleep()"))
    assertTrue(demand.contains("fun acquire(reason: Reason) {") && demand.contains("tor.start(); tor.wakeUp()"))
    assertTrue(src("android/src/main/java/chat/simplex/app/SimplexApp.kt").contains("PcCallFlow.torDemand()?.onTrimMemory(level)"))
  }
}

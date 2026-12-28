package chat.simplex.app

import chat.simplex.common.KeylineDeliveryLog as D
import chat.simplex.common.KeylineIdleWakePolicy as P
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.17: delivery log (always on, redacted) and Delivery check wiring. */
class KeylineDelivery2217Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun redacts_links_addresses_ids_numbers() {
    val r = D.redact("smp://abcDEF1234567890abcdef@relay.example.com x zen@example.org 15551234567 key=QUJDREVGR0hJSktMTU5PUFFSU1RVVldY ok")
    assertFalse(r.contains("relay.example.com")); assertFalse(r.contains("zen@")); assertFalse(r.contains("15551234567")); assertFalse(r.contains("QUJDREVG"))
    assertTrue(r.endsWith(" ok"))
    assertTrue(D.redact("x".repeat(500)).length <= 200)
  }

  @Test fun chat_ref_is_short_and_stable() {
    assertEquals(D.chatRef("@12"), D.chatRef("@12"))
    assertTrue(D.chatRef("@12").length <= 5)
  }

  @Test fun ring_is_bounded_and_collapses_repeats() {
    repeat(D.MAX_LINES + 50) { D.log("t", "line $it") }
    assertEquals(D.MAX_LINES, D.snapshot().size)
    D.log("t", "same"); D.log("t", "same"); D.log("t", "same"); D.log("t", "next")
    val tail = D.snapshot().takeLast(3)
    assertTrue(tail[0].endsWith("t same")); assertTrue(tail[1].endsWith("(x3)")); assertTrue(tail[2].endsWith("t next"))
  }

  @Test fun unhealthy_relays_reconnect_with_gap() {
    val now = 10_000_000_000L
    assertTrue(P.reconnectUnhealthy(true, false, true, true, now, 0L))
    assertFalse(P.reconnectUnhealthy(false, false, true, true, now, 0L))
    assertFalse(P.reconnectUnhealthy(true, true, true, true, now, 0L))
    assertFalse(P.reconnectUnhealthy(true, false, true, true, now, now - 60_000L))
  }

  @Test fun logging_wired_on_every_alert_path() {
    val na = src("android/src/main/java/chat/simplex/app/model/NtfManager.android.kt")
    // 2.2.31 (PC-181): incoming call and JMP call posts are logged too, so 3 message paths + 2 call paths = 5.
    // Bridge text alerts are logged too: 3 message paths + 2 call paths + 1 bridge path = 6.
    assertEquals(6, Regex("keylinePost\\(\"").findAll(na).count())
    assertTrue(na.contains("keylinePost(\"bridge text\")"))
    assertTrue(na.contains("catch (e: Throwable)"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/platform/NtfManager.kt").contains("KeylineDeliveryLog.log(\"ntf\", \"skip \$ref"))
    val s = src("android/src/main/java/chat/simplex/app/SimplexService.kt")
    assertTrue(s.contains("KeylineDeliveryLog.serviceRunning = true")); assertTrue(s.contains("KeylineDeliveryLog.serviceRunning = false"))
    assertTrue(s.contains("battery_ask_vc"))
    assertTrue(src("android/src/main/java/chat/simplex/app/SimplexApp.kt").contains("KeylineDeliveryLog.init(filesDir)"))
    assertTrue(src("android/src/main/java/chat/simplex/app/KeylineIdleWake.kt").contains("ChatController.getAgentSubsTotal(null)"))
    assertTrue(src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").contains("onDeliveryCheck = { openKeylineDeliveryCheck() }"))
    assertFalse(src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").contains("KeylineDeliveryLog.log(\"msg\", \"received \${cItem"))
  }

  @Test fun keeps_signup_error_class_names_readable() {
    // 2.2.22 vc458: "err=IllegalArgumentException" (28 chars incl. "err=") was scrubbed to <id>; the new format is not.
    assertEquals("jmp_signup step=reg_info host=jabber.fr <id>", D.redact("jmp_signup step=reg_info host=jabber.fr err=IllegalArgumentException"))
    assertEquals("jmp_signup step=reg_info host=jabber.fr err: IllegalArgumentEx", D.redact("jmp_signup step=reg_info host=jabber.fr err: IllegalArgumentEx"))
    assertEquals("jmp_signup step=reg_info host=jabber.fr err: Unsupported.Operation.Ex", D.redact("jmp_signup step=reg_info host=jabber.fr err: Unsupported.Operation.Ex"))
  }
}

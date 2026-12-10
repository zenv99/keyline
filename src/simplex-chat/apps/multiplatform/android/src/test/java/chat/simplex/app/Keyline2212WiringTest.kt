package chat.simplex.app

import chat.simplex.common.views.call.TOR_LATE_NOTE
import chat.simplex.common.views.call.keylineShowTorLateNote
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.12: Tor-late note and Keep KeyLine running wiring (source checks, like the other Keyline tests). */
class Keyline2212WiringTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun tor_note_text_and_rule() {
    assertEquals("Tor on: calls may be late.", TOR_LATE_NOTE)
    assertTrue(keylineShowTorLateNote(keyline = true, torOn = true))
    assertFalse(keylineShowTorLateNote(true, false))
    assertFalse(keylineShowTorLateNote(false, true))
  }

  @Test fun tor_note_on_outgoing_incoming_and_lock_screen() {
    assertTrue(src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt").contains("PcCallHooks.torOn = { torOnly() }"))
    assertTrue(src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt").contains("KeylineTorLateNote(muted"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/call/IncomingCallAlertView.kt").contains("KeylineTorLateNote("))
    assertTrue(src("android/src/main/java/chat/simplex/app/views/call/CallActivity.kt").contains("KeylineTorLateNote("))
  }

  @Test fun video_call_has_no_text_over_the_picture() {
    val v = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt")
    assertTrue(v.contains("val showName = !videoCall || call.callState != CallState.Connected"))
    assertTrue(v.contains("if (!videoCall) {\n        Spacer(Modifier.height(10.dp))\n        KeylineCallIpBadge(call)"))
    assertTrue(v.contains("showFlash = !videoCall)"))
  }

  @Test fun keep_running_wired_with_real_check_resolve_and_once_flag() {
    val ui = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
    assertTrue(ui.contains("isIgnoringBatteryOptimizations(androidAppContext.packageName)"))
    assertTrue(ui.contains("KeylineKeepRunning(delivery.batteryUnrestricted)"))
    assertTrue(ui.contains("packageManager.resolveActivity(it, 0)"))
    assertTrue(ui.contains("runCatching { androidAppContext.startActivity(i) }"))
    assertTrue(ui.contains("prefs.edit().putBoolean(KEEP_RUNNING_SHOWN_KEY, true)"))
    val manifest = src("android/src/main/AndroidManifest.xml")
    listOf("com.coloros.safecenter", "com.miui.securitycenter", "com.samsung.android.lool").forEach { assertTrue(it, manifest.contains("<package android:name=\"$it\" />")) }
  }
}

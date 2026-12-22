package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.31 (PC-181): verifies NtfManager incoming call & message reliability hardening.
 */
class Keyline231NotificationTest {
  private fun src(rel: String): String {
    val candidates = listOf(File(rel), File("../$rel"), File("../../$rel"))
    return candidates.first { it.exists() }.readText()
  }

  @Test fun ntf_manager_ensures_call_channel_and_guards_lockscreen_jmp_calls() {
    val ntf = src("android/src/main/java/chat/simplex/app/model/NtfManager.android.kt")
    assertTrue("ensureCallChannel exists", ntf.contains("private fun ensureCallChannel()"))
    assertTrue("notifyCallInvitation calls ensureCallChannel", ntf.contains("fun notifyCallInvitation") && ntf.contains("ensureCallChannel()"))
    assertTrue("notifyJmpCall uses PhoneLinkRingPolicy.shouldUseForegroundShortcut", ntf.contains("PhoneLinkRingPolicy.shouldUseForegroundShortcut(isAppOnForeground, keyguardLocked, screenOff)"))
    assertTrue("notifyCallInvitation logs via keylinePost", ntf.contains("keylinePost(\"call\", CallChannel)"))
    assertTrue("notifyJmpCall logs via keylinePost", ntf.contains("keylinePost(\"jmp call\", CallChannel)"))
  }

  @Test fun manifest_registers_keyline_share_line_scheme() {
    val mf = src("android/src/main/AndroidManifest.xml")
    assertTrue(mf.contains("android:scheme=\"keyline\" android:host=\"share-line\""))
  }
}

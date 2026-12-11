package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.12: tapping the Trusted chip on the call screen shows what Trusted does. */
class Keyline2212TrustedInfoTest {
  private fun src(p: String) = File("../common/src/$p").readText()

  @Test fun tapping_the_chip_opens_the_explanation_and_the_switch_still_toggles() {
    val badge = src("androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt")
    assertTrue("call chip tap opens the Trusted info", badge.contains("KeylineCallFlash.showTrustedInfo = !KeylineCallFlash.showTrustedInfo"))
    assertTrue("switch still toggles", badge.contains("onCheckedChange = { set(it) }"))
    assertTrue("48dp touch target on the label", badge.contains("heightIn(min = 48.dp)"))
    assertTrue("sheet shown on the call screen", badge.contains("if (KeylineCallFlash.showTrustedInfo)"))
    assertTrue("forced relay never claims a direct call", badge.contains("PcCallHooks.forceRelay?.invoke() == true"))
    assertTrue(badge.contains("KeylineTrusted.socksOn()"))
  }

  @Test fun sheet_text_is_the_approved_copy() {
    val copy = src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt")
    assertTrue(copy.contains("const val CALL_INFO = \"Direct call, better quality. Your IP may be visible to the caller unless you use a VPN. Read receipts enabled.\""))
    assertTrue(copy.contains("const val CALL_INFO_RELAY = \"Tor on: call goes through the relay.\""))
  }
}

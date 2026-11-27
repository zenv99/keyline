package chat.simplex.app

import chat.simplex.common.KeylineBrand
import chat.simplex.common.model.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Keyline 1.0.5 (27 Nov): received message text is shown EXACTLY as its sender wrote it. The earlier blanket brand
 * replace turned the upstream support bot's welcome into a false "Keyline team ... crowdfunding" message.
 */
class KeylineBrandMessageTextTest {
  private val upB = "S" + "impleX"; private val up = "s" + "implex"

  @Test fun supportBotWelcome_isNotRewritten() {
    val t = "Hello! This is a $upB team support bot - not an AI.\nDiscover public groups: $up.chat/directory\n\nWe just launched equity crowdfunding on Wefunder!"
    val f = listOf(FormattedText("Hello! This is a "), FormattedText("$upB team", Format.Italic()), FormattedText(" support bot - not an AI.\nDiscover public groups: "),
      FormattedText("$up.chat/directory", Format.HyperLink(null, "https://$up.chat/directory")), FormattedText("\n\nWe just launched equity crowdfunding on Wefunder!"))
    val (t2, f2) = KeylineBrand.messageText(t, f)
    assertEquals(t, t2.toString()); assertSame(f, f2)
    assertFalse(t2.toString().contains("KeyLine"))
  }

  @Test fun previewAndPlainText_areNotRewritten() {
    val s = "Join the $upB users group: https://smp4.$up.im/g#abc"
    assertEquals(s, KeylineBrand.messagePreview(s))
    val (t2, f2) = KeylineBrand.messageText("old $upB text", null)
    assertNull(f2); assertEquals("old $upB text", t2)
  }

  @Test fun peerNames_areNotRewritten_onlyPresetRelayNames() {
    assertEquals("Ask $upB Team", KeylineBrand.name("Ask $upB Team"))
    assertEquals("$upB Chat", KeylineBrand.name("$upB Chat"))
    assertEquals("${KeylineBrand.THIRD_PARTY_RELAY} 2", KeylineBrand.name("$upB Chat Relay 2"))
    assertEquals("Ask $upB Team connected", KeylineBrand.text("Ask $upB Team connected"))
    assertEquals("KeyLine links: on", KeylineBrand.text("$upB links: on"))
  }

  @Test fun presetHosts_areNamedAsThirdParty_notKeyline() {
    val shown = KeylineBrand.host("smp8.$up.im")
    assertEquals("${KeylineBrand.THIRD_PARTY_RELAY} smp8", shown)
    assertFalse(shown.contains("KeyLine"))
  }
}

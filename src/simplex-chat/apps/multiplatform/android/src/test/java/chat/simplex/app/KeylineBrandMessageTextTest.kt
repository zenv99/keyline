package chat.simplex.app

import chat.simplex.common.KeylineBrand
import chat.simplex.common.model.*
import org.junit.Assert.*
import org.junit.Test

/** Message text kept from earlier versions (upstream bot / group messages) never shows the upstream brand. */
class KeylineBrandMessageTextTest {
  private val upB = "S" + "impleX"; private val up = "s" + "implex"
  private fun visible(t: CharSequence, f: List<FormattedText>?): String = f?.joinToString("") { ft ->
    when (val x = ft.format) { is Format.HyperLink -> x.showText ?: ft.text; is Format.SimplexLink -> x.showText ?: ft.text; else -> ft.text } } ?: t.toString()

  @Test fun plainAndStyledSegmentsAndRawLinks() {
    val t = "Welcome to $upB Chat! Visit https://$up.chat/directory"
    val f = listOf(FormattedText("Welcome to "), FormattedText("$upB Chat", Format.Bold()), FormattedText("! Visit "), FormattedText("https://$up.chat/directory", Format.Uri()))
    val (t2, f2) = KeylineBrand.messageText(t, f)
    assertFalse(visible(t2, f2), visible(t2, f2).contains(up, ignoreCase = true))
    assertFalse(t2.toString().contains(up, ignoreCase = true))
    assertEquals(f.size, f2!!.size)
    // the link target is unchanged
    assertEquals("https://$up.chat/directory", (f2[3].format as Format.HyperLink).linkUri)
  }

  @Test fun previewAndUnformatted() {
    assertFalse(KeylineBrand.messagePreview("Join the $upB users group: https://smp4.$up.im/g#abc").contains(up, ignoreCase = true))
    val (t2, f2) = KeylineBrand.messageText("old $upB text", null)
    assertNull(f2); assertEquals("old Keyline text", t2)
  }

  @Test fun untouchedWithoutBrand() {
    val f = listOf(FormattedText("hi"))
    val (t2, f2) = KeylineBrand.messageText("hi", f)
    assertSame(f, f2); assertEquals("hi", t2)
  }
}

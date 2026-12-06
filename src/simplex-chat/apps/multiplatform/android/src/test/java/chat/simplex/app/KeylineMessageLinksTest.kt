package chat.simplex.app

import chat.simplex.common.model.Format
import chat.simplex.common.model.FormattedText
import chat.simplex.common.views.chat.item.MessageTextLinks
import org.junit.Assert.*
import org.junit.Test

class KeylineMessageLinksTest {
  @Test fun schemedHttps_isDetectedAndKept() {
    val text = "See https://keyline.tech today"
    val hits = MessageTextLinks.find(text)
    assertEquals(listOf("https://keyline.tech"), hits.map { it.href })
    assertEquals("https://keyline.tech", text.substring(hits[0].start, hits[0].end))
  }

  @Test fun bareDomainWithPath_isDetectedAsHttps() {
    val text = "docs are at archonaerospace.com/software"
    val hits = MessageTextLinks.find(text)
    assertEquals(listOf("https://archonaerospace.com/software"), hits.map { it.href })
    assertEquals("archonaerospace.com/software", hits[0].raw)
  }

  @Test fun bareHost_isDetected() {
    assertEquals(listOf("https://keyline.tech"), MessageTextLinks.find("try keyline.tech").map { it.href })
  }

  @Test fun versionNumbers_andFileNames_areNotLinks() {
    val text = "KeyLine 2.2.6 notes.txt photo.jpg archive.tar.gz build.gradle"
    assertTrue(MessageTextLinks.find(text).isEmpty())
    assertNull(MessageTextLinks.enrich(text, null))
  }

  @Test fun emails_areNotTreatedAsWebLinks() {
    assertTrue(MessageTextLinks.find("write to someone@example.com please").isEmpty())
  }

  @Test fun trailingPunctuation_isNotPartOfTheLink() {
    val hits = MessageTextLinks.find("Go to https://keyline.tech.")
    assertEquals("https://keyline.tech", hits.single().raw)
  }

  @Test fun enrich_fillsFormattedTextWhenCoreLeftItNull() {
    val text = "Also archonaerospace.com/software"
    val ft = MessageTextLinks.enrich(text, null)!!
    assertEquals(2, ft.size)
    assertEquals("Also ", ft[0].text)
    assertNull(ft[0].format)
    assertEquals("archonaerospace.com/software", ft[1].text)
    assertTrue(ft[1].format is Format.Uri)
  }

  @Test fun enrich_keepsExistingFormats_andFillsMissedBarePath() {
    val text = "See https://keyline.tech and archonaerospace.com/software"
    val core = listOf(
      FormattedText("See "),
      FormattedText("https://keyline.tech", Format.Uri()),
      FormattedText(" and archonaerospace.com/software"),
    )
    val ft = MessageTextLinks.enrich(text, core)!!
    val uris = ft.filter { it.format is Format.Uri }.map { it.text }
    assertEquals(listOf("https://keyline.tech", "archonaerospace.com/software"), uris)
  }

  @Test fun menuHref_prefersTheLongPressedLink_elseTheFirst() {
    val text = "https://keyline.tech or archonaerospace.com/software"
    assertEquals(
      "https://archonaerospace.com/software",
      MessageTextLinks.menuHref(text, null, "archonaerospace.com/software")
    )
    assertEquals("https://keyline.tech", MessageTextLinks.menuHref(text, null, null))
    assertNull(MessageTextLinks.menuHref("no links here, just 2.2.6", null, null))
  }

  @Test fun href_alwaysHasAScheme() {
    assertEquals("https://archonaerospace.com/software", MessageTextLinks.href("archonaerospace.com/software"))
    assertEquals("https://keyline.tech", MessageTextLinks.href("https://keyline.tech"))
    assertEquals("http://example.com", MessageTextLinks.href("http://example.com"))
  }
}

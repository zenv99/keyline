package chat.simplex.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** KeyLine 2.0: 14.1 option-3 labels (legal-2.0/option3-replacements.md Table A), verbatim in base strings.xml. */
class KeylineOption3Test {
  private val xml = generateSequence(File("").absoluteFile) { it.parentFile }
    .map { File(it, "common/src/commonMain/moko-resources/base/strings.xml") }.first { it.exists() }.readText()
  private fun s(name: String) = Regex("<string name=\"$name\"[^>]*>([\\s\\S]*?)</string>").find(xml)!!.groupValues[1].replace("\\'", "'").replace("\\n", "\n")
  private val label = "Public groups aren't end-to-end encrypted. The relay servers can read posts, and anyone with the link can join. Use a private group for private conversations."

  @Test fun table_a_verbatim() {
    assertEquals(label, s("keyline_public_group_label"))
    assertEquals("Join this public group?", s("keyline_join_public_group_title"))
    assertEquals("Join", s("keyline_join_public_group_join"))
    assertEquals("Posts in this public group aren't end-to-end encrypted. The relay servers can read them, and anyone with the link can join.", s("e2ee_info_no_e2ee"))
    assertEquals("New public group (Not end-to-end encrypted)", s("keyline_new_public_group_sheet"))
    assertEquals("New public group", s("create_channel_title"))
    assertEquals("Create public group", s("create_channel_button"))
    assertEquals("Tap Join group. Not end-to-end encrypted.", s("chat_banner_join_channel"))
    assertEquals("Join public group", s("compose_view_join_channel"))
    assertEquals("Group link", s("channel_link"))
    assertTrue(s("your_profile_shared_with_channel_relays").endsWith("\n$label"))
  }

  @Test fun no_visible_channel_outside_whats_new() {
    val bad = Regex("<string name=\"([^\"]+)\"[^>]*>([^<]*)</string>").findAll(xml)
      .filter { !it.groupValues[1].matches(Regex("v[67]_[0-9]_.*")) && Regex("(?i)\\bchannels?\\b").containsMatchIn(it.groupValues[2]) }
      .map { it.groupValues[1] }.toList()
    assertEquals(emptyList<String>(), bad)
  }
}

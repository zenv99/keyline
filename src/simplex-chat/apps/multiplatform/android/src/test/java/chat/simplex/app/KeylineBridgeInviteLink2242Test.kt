package chat.simplex.app

import chat.simplex.common.KeylineLinks
import org.junit.Assert.*
import org.junit.Test

/**
 * 2.2.42: the permanent address link put into bridged chats by "Invite to KeyLine" is the full keyline.tech/c# form,
 * passes the /c page's payload check, and decodes back to the exact link the chat core made.
 */
class KeylineBridgeInviteLink2242Test {
  private val pageRegex = Regex("^(?:F/[A-Za-z0-9_-]+={0,2}|[a-z]/(?:[sf][0-9]+|[A-Za-z0-9.-]*\\.[A-Za-z0-9.-]+)/[A-Za-z0-9_/+=?&.-]+)$")
  private fun res(n: String) = javaClass.classLoader!!.getResource("keyline-core-fixtures/$n")!!.readText().trim()
  private val up = "s" + "implex"
  private val addresses = listOf(
    "https://smp6.$up.im/a#lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw",
    "https://relay.example.org/a#Zz9-_q",
  )

  @Test fun fullAddressLink_passesPageCheck_andDecodesExactly() {
    for (core in addresses + listOf(res("roundtrip-address.core"))) {
      val full = chat.simplex.common.model.simplexChatLink(core) // what simplexChatUri(short = false) returns
      assertTrue(full, full.startsWith(KeylineLinks.WEB_PREFIX))
      val payload = full.removePrefix(KeylineLinks.WEB_PREFIX)
      assertTrue("page regex rejects: $payload", pageRegex.matches(payload) && payload.length <= 8192)
      assertEquals(core, KeylineLinks.toCore(full))
      assertFalse(Regex("(?i)simple\\s?x").containsMatchIn(full))
      // A second read gives the same link.
      assertEquals(full, chat.simplex.common.model.simplexChatLink(core))
    }
  }
}

package chat.simplex.app

import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.KeylineBrand
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.helpers.generalGetString
import chat.simplex.res.MR
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guard for the owner's rule: no user-visible upstream brand anywhere outside Settings → Legal.
 *
 * The fixtures are real chat-core output (see test resources keyline-core-fixtures/README.md): a brand-new profile,
 * the first items of a fresh contact chat, a fresh group, and the preset relays/operators. Every string the Keyline UI
 * draws for them (chat list name + preview, chat banner, every first chat item, chat info, relay names, link
 * descriptions, notifications) is pushed through the app's own model and display code and must not contain the brand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineCoreFreshProfileTest {
  private val brand = Regex("(?i)simple\\s?x")
  private val brandHost = Regex("(?i)simplex\\.(im|chat)|simplexonflux")

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun res(name: String): String =
    requireNotNull(javaClass.classLoader!!.getResource("keyline-core-fixtures/$name")) { "missing fixture $name" }.readText()

  private fun e2eeText(info: E2EEInfo, group: Boolean): String = KeylineBrand.e2eeInfoText(info, group)

  /** What the Keyline screens draw for one chat: list row, banner, chat info header, each item, preview, notification. */
  private fun visibleStrings(chat: Chat): List<Pair<String, String>> {
    val ci = chat.chatInfo
    val out = mutableListOf(
      "chatViewName" to ci.chatViewName, "displayName" to ci.displayName, "fullName" to ci.fullName,
      "shortDescr" to (ci.shortDescr ?: ""), "profileDescription" to (ci.profileDescription ?: ""),
    )
    if (ci is ChatInfo.Direct) out += "contact.displayName" to ci.contact.displayName
    if (ci is ChatInfo.Group) out += "membership.displayName" to ci.groupInfo.membership.displayName
    chat.chatItems.forEachIndexed { i, item ->
      val c = item.content
      val shown = when (c) {
        is CIContent.ChatBanner -> null // drawn from chatInfo strings above
        is CIContent.SndDirectE2EEInfo -> e2eeText(c.e2eeInfo, false)
        is CIContent.RcvDirectE2EEInfo -> e2eeText(c.e2eeInfo, false)
        is CIContent.SndGroupE2EEInfo -> e2eeText(c.e2eeInfo, true)
        is CIContent.RcvGroupE2EEInfo -> e2eeText(c.e2eeInfo, true)
        else -> if (c.msgContent == null) KeylineBrand.text(c.text(ci.isChannel)) else item.text
      }
      if (shown != null) out += "item[$i] ${c::class.simpleName}" to shown
      // chat-list preview and notification text (core itemText through the Keyline preview path)
      out += "preview[$i]" to (if (c.msgContent == null) KeylineBrand.text(item.text) else KeylineBrand.messagePreview(item.text))
    }
    return out
  }

  private fun assertNoBrand(where: String, strings: List<Pair<String, String>>) {
    // the Legal-approved name of the preset third-party relays is the one allowed brand text outside Settings -> Legal
    val hits = strings.map { (k, v) -> k to v.replace(KeylineBrand.THIRD_PARTY_RELAY, "") }.filter { (_, v) -> brand.containsMatchIn(v) || brandHost.containsMatchIn(v) }
    assertTrue("$where shows the upstream brand: $hits", hits.isEmpty())
  }

  /** The Keyline chat list / contacts / search / share sheet all start from this filter (ChatModel.updateChats/addChat). */
  private fun keylineVisible(chats: List<Chat>) = chats.filterNot { it.chatInfo.chatDeleted || isUpstreamTeamPresetCard(it) }

  @Test fun freshProfile_coreCreatesTeamCard_andKeylineHidesIt() {
    val chats: List<Chat> = json.decodeFromString(res("fresh-profile-chats.json"))
    assertTrue("the core no longer creates the team card; update this test", chats.any(::isUpstreamTeamPresetCard))
    val visible = keylineVisible(chats)
    assertFalse(visible.any(::isUpstreamTeamPresetCard))
    visible.forEach { assertNoBrand("fresh profile chat ${it.id}", visibleStrings(it)) }
  }

  @Test fun freshContact_firstEncryptedChatItems_noBrand() {
    val chat: Chat = json.decodeFromString(res("fresh-contact-chat.json"))
    assertTrue(chat.chatItems.any { it.content is CIContent.RcvDirectE2EEInfo || it.content is CIContent.SndDirectE2EEInfo })
    assertNoBrand("fresh contact chat", visibleStrings(chat))
  }

  @Test fun freshContact_chatList_noBrand() {
    val chats: List<Chat> = json.decodeFromString(res("fresh-contact-list.json"))
    keylineVisible(chats).forEach { assertNoBrand("chat list row ${it.id}", visibleStrings(it)) }
  }

  @Test fun freshGroup_featureItems_noBrand() {
    val chat: Chat = json.decodeFromString(res("fresh-group-chat.json"))
    // the core's own item text for the links feature carries the brand; Keyline must not show it
    assertTrue(brand.containsMatchIn(res("fresh-group-chat.json")))
    assertNoBrand("fresh group chat", visibleStrings(chat))
  }

  @Test fun teamContact_patchedName_connectedName_link_or_avatar_isHidden() {
    val chats: List<Chat> = json.decodeFromString(res("fresh-profile-chats.json"))
    val card = chats.first(::isUpstreamTeamPresetCard)
    val ct = (card.chatInfo as ChatInfo.Direct).contact
    fun with(p: LocalProfile) = card.copy(chatInfo = ChatInfo.Direct(ct.copy(profile = p)))
    val b = "Simple" + "X"
    // the core's preset card (Keyline's patched name, the team address link)
    assertTrue(isUpstreamTeamPresetCard(with(ct.profile.copy(displayName = "Ask KeyLine help", localAlias = ""))))
    // 1.0.5: never by name alone - a contact that only has the brand in its name is a real chat
    assertFalse(isUpstreamTeamPresetCard(with(ct.profile.copy(displayName = "$b Chat team", contactLink = null, image = null, shortDescr = null))))
    // only the team short link
    assertTrue(isUpstreamTeamPresetCard(with(ct.profile.copy(displayName = "Support", contactLink = "https://smp6.simplex.im/a#lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw", image = null, shortDescr = null))))
    // only the team avatar
    assertTrue(isUpstreamTeamPresetCard(with(ct.profile.copy(displayName = "Support", contactLink = null, shortDescr = null))))
    // a real person is not hidden
    assertFalse(isUpstreamTeamPresetCard(with(ct.profile.copy(displayName = "alice", fullName = "", contactLink = null, image = null, shortDescr = null))))
  }

  @Test fun presetRelays_areShownUnderKeylineLabel() {
    val hosts = Regex("@([^,\\s]+)").findAll(res("preset-servers.txt")).map { it.groupValues[1] }.toList()
    assertTrue(hosts.size >= 3)
    hosts.forEach { h ->
      // serverHostname() = KeylineBrand.host(first host of the parsed address); parsing needs the native core, so the host is taken from the fixture
      val shown = KeylineBrand.host(h)
      val rest = shown.replace(KeylineBrand.THIRD_PARTY_RELAY, "")
      assertFalse("host $h shown as $shown", brand.containsMatchIn(rest) || brandHost.containsMatchIn(rest))
      // 1.0.5: preset relays are named as the third party they are, never as Keyline's
      assertTrue(shown.startsWith(KeylineBrand.THIRD_PARTY_RELAY) || shown.startsWith("Flux relay") || !h.contains("simplex"))
    }
    val relayNames = Regex("(?m)^\\s+(\\S.*?Relay \\d+):").findAll(res("preset-servers.txt")).map { it.groupValues[1] }.toList()
    assertTrue(relayNames.isNotEmpty())
    relayNames.forEach { n ->
      val r = UserChatRelay(chatRelayId = 1, address = "https://smp6.simplex.im/r#x", relayProfile = RelayProfile(displayName = n, fullName = ""),
        domains = listOf("simplex.im"), preset = true, enabled = true, deleted = false)
      assertFalse("relay $n shown as ${r.displayName}", brand.containsMatchIn(r.displayName.replace(KeylineBrand.THIRD_PARTY_RELAY, "")))
    }
  }

  @Test fun presetOperator_isShownAsPresetRelays() {
    val line = res("preset-operators.txt").lineSequence().first { it.contains("(simplex)") }
    val m = Regex("\\(simplex\\)\\. (.+?) \\((.+?)\\)").find(line)!!
    val op = ServerOperator.sampleData1.copy(tradeName = m.groupValues[1], legalName = m.groupValues[2])
    listOf(op.displayName, op.legalName_, op.legalNameDisplay ?: "").forEach { assertFalse(it, brand.containsMatchIn(it)) }
  }

  @Test fun linksInMessages_describedAsKeyline() {
    val f = Format.SimplexLink(showText = null, linkType = SimplexLinkType.contact, simplexUri = "simplex:/a#x?h=smp8.simplex.im", smpHosts = listOf("smp8.simplex.im"))
    val label = f.simplexLinkText.replace(KeylineBrand.THIRD_PARTY_RELAY, "")
    assertFalse(f.simplexLinkText, brand.containsMatchIn(label) || brandHost.containsMatchIn(label))
    // 1.0.5: what someone wrote is shown as written (no rewrite of message text or previews)
    val msg = "add me https://smp8.simplex.im/a#abc and https://simplex.chat/contact#/?v=1"
    assertEquals(msg, KeylineBrand.messagePreview(msg))
    assertEquals("@alice", KeylineBrand.publicName("@alice.simplex"))
    assertEquals(KeylineBrand.SITE, KeylineBrand.helpLink("https://simplex.chat/docs/guide/readme.html"))
    assertEquals("https://simplex.chat/contact#/?v=1&x", KeylineBrand.helpLink("https://simplex.chat/contact#/?v=1&x"))
  }
}

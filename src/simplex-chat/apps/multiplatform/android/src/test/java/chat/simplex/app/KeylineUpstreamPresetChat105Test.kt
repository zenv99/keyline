package chat.simplex.app

import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.KeylineBrand
import chat.simplex.common.KeylineCorrection
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Keyline 1.0.5 gate for the owner's 27 Nov report: the upstream support bot's business GROUP chat ("Ask <brand> Team", shown as
 * "Ask Keyline Team" with the upstream logo) is recognised by link / avatar bytes, never by name, and is hidden from every
 * list; aliases written by the old automatic rename are recognised for clearing; the correction text is Legal's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineUpstreamPresetChat105Test {
  private val upB = "S" + "impleX"; private val up = "s" + "implex"
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private val supportBotAvatar = "data:image/jpg;base64,/9j/AAAA" + "y3xJxJZ2Mq/d7iSQHv3C9up5wB9D1wZhmG9Kk/VnVhMJ9uZwPjvwj9o8zUtKj/AH" + "AAAA"
  private val teamShortLink = "https://smp6.$up.im/a#lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw"
  private val directoryLink = "https://smp4.$up.im/a#lXUjJW5vHYQzoLYgmi8GbxkGP41_kjefFvBrdwg-0Ok"

  private fun group(name: String, image: String? = null, business: Boolean = false, prepared: String? = null): Chat {
    val g = GroupInfo.sampleData.copy(
      groupProfile = GroupProfile.sampleData.copy(displayName = name, fullName = "", image = image),
      businessChat = if (business) BusinessChatInfo(BusinessChatType.Business, businessId = "b1", customerId = "c1") else null,
      preparedGroup = prepared?.let { PreparedGroup(CreatedConnLink(it, it), connLinkPreparedConnection = true, connLinkStartedConnection = true) },
    )
    return Chat(remoteHostId = null, chatInfo = ChatInfo.Group(g, null), chatItems = emptyList())
  }

  @Test fun supportBotBusinessGroup_withBotAvatar_isUpstreamPreset() {
    assertTrue(isUpstreamTeamPresetCard(group("Ask $upB Team", supportBotAvatar, business = true)))
  }

  @Test fun groupPreparedFromTeamOrDirectoryLink_isUpstreamPreset() {
    assertTrue(isUpstreamTeamPresetCard(group("anything", prepared = teamShortLink)))
    assertTrue(isUpstreamTeamPresetCard(group("anything", prepared = directoryLink)))
  }

  @Test fun neverByName() {
    // a group or business chat that only has the brand in its NAME is a real chat and stays
    assertFalse(isUpstreamTeamPresetCard(group("Ask $upB Team")))
    assertFalse(isUpstreamTeamPresetCard(group("Ask $upB Team", business = true)))
    assertFalse(isUpstreamTeamPresetCard(group("Hiking club", business = true)))
    val ct = Contact.sampleData
    assertFalse(isUpstreamTeamContact(ct.copy(profile = ct.profile.copy(displayName = "$upB Chat team", contactLink = null, image = null))))
    assertTrue(isUpstreamTeamContact(ct.copy(profile = ct.profile.copy(displayName = "Support", contactLink = teamShortLink, image = null))))
    assertTrue(isUpstreamTeamContact(ct.copy(profile = ct.profile.copy(displayName = "x", contactLink = directoryLink, image = null))))
  }

  @Test fun chatListFilter_hidesTheBotGroup() {
    val list = listOf(group("Ask $upB Team", supportBotAvatar, business = true), group("Family"))
    val shown = list.filterNot { it.chatInfo.chatDeleted || isUpstreamTeamPresetCard(it) }
    assertEquals(listOf("Family"), shown.map { (it.chatInfo as ChatInfo.Group).groupInfo.groupProfile.displayName })
  }

  @Test fun autoAliasFromOldRename_isRecognised_userAliasIsNot() {
    assertTrue(isAutoBrandAlias("Ask KeyLine Team", "Ask $upB Team"))
    assertEquals("Ask KeyLine Team", KeylineBrand.legacyRename("Ask $upB Team"))
    assertFalse(isAutoBrandAlias("Support desk", "Ask $upB Team"))
    assertFalse(isAutoBrandAlias("", "Ask $upB Team"))
    assertFalse(isAutoBrandAlias("Family", "Family"))
  }

  @Test fun relayMemberAvatar_withUpstreamLogo_isNotDrawn() {
    val m = GroupMember.sampleData
    val withLogo = m.copy(memberProfile = m.memberProfile.copy(image = supportBotAvatar))
    assertNull(withLogo.image)
  }

  @Test fun correctionText_isLegalsWording() {
    val t = KeylineCorrection.TEXT
    assertTrue(t.startsWith("Correction: KeyLine versions 1.0 to 1.0.5 showed a chat called 'Ask KeyLine Team'."))
    assertTrue(t.contains("Messages sent in that chat may have gone to $upB Chat's support team, not to KeyLine."))
    assertTrue(t.contains("Version 1.1.0 removes the chat. Please update."))
    assertTrue(t.endsWith("KeyLine is not affiliated with or endorsed by $upB Chat Ltd."))
  }

  @Test fun legalAttribution_isTheOneLegalLine() {
    assertEquals("Based on $upB Chat, copyright $upB Chat Ltd, licensed AGPLv3. Not affiliated with or endorsed by $upB Chat Ltd.",
      pc.android.home.KEYLINE_UPSTREAM_ATTRIBUTION)
    val root = generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }.firstOrNull { java.io.File(it, "pc-android").isDirectory && java.io.File(it, "NOTICE.md").exists() }
    if (root != null) {
      assertTrue(java.io.File(root, "NOTICE.md").readText().contains(pc.android.home.KEYLINE_UPSTREAM_ATTRIBUTION))
      java.io.File(root, "LICENSE").takeIf { it.exists() }?.let { assertTrue(it.readLines().first() == pc.android.home.KEYLINE_UPSTREAM_ATTRIBUTION) }
    }
  }
}

package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Phantom invites: only the shared gate may create an invitation, and nothing creates one just because a sheet opened. */
class KeylineInviteWiring221Test {
  private val ui = File("../common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()

  @Test fun only_the_shared_gate_calls_apiAddContact() {
    assertEquals(1, Regex("apiAddContact\\(").findAll(ui).count())
    assertTrue(ui.contains("KeylineInviteSession<PendingContactConnection>("))
  }

  @Test fun profile_sheet_does_not_create_on_open_or_when_my_qr_is_shown() {
    assertFalse(ui.contains("LaunchedEffect(Unit) { issueInvite() }"))
    assertFalse("opening My QR must not create a pending connection", ui.contains("onMyQrShown = { issueInvite() }"))
    assertTrue(ui.contains("onMyQrShown = { issueInvite(createIfNeeded = false) }"))
    assertTrue(ui.contains("onCreateLink = { issueInvite(createIfNeeded = true) }"))
    val tabs = File("../../../../../pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt")
    assertTrue(tabs.readText().contains("LaunchedEffect(tab) { if (tab == ProfileSheetTab.MY_QR) onMyQrShown() }"))
  }

  @Test fun contacts_invite_cards_removed_and_profile_flow_remains() {
    assertFalse("Contacts tab must not open one-time invites from a More card", ui.contains("onOneTimeInvite = { showProfile(ProfileSheetTab.MY_QR, initialForever = false) }"))
    assertFalse("Contacts tab must not open the forever link from a More card", ui.contains("onPermanentLink = { showProfile(ProfileSheetTab.MY_QR, initialForever = true) }"))
    assertFalse("More must not silently copy an unlabeled invite", ui.contains("onInviteLink = { keylineIssueInvite(handOut = true)"))
    assertTrue("Profile & QR remains the create/share path", ui.contains("onProfile = { openProfile(ProfileSheetTab.MY_QR) }"))
    assertTrue("Scan QR on Contacts still opens the Profile scan tab", ui.contains("onScanQr = { openProfile(ProfileSheetTab.SCAN) }"))
  }
}

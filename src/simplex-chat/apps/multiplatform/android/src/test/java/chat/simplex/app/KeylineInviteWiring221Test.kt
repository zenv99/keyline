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

  @Test fun invite_link_chip_goes_through_the_gate() {
    assertTrue(ui.contains("onInviteLink = { keylineIssueInvite(handOut = true)"))
  }
}

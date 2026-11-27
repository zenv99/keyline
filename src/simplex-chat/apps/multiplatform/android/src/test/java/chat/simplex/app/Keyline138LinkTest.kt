package chat.simplex.app

import android.content.Intent
import android.net.Uri
import chat.simplex.common.KeylineLinks
import chat.simplex.common.platform.chatModel
import chat.simplex.common.views.helpers.AlertManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Keyline 1.3.8: a tapped link (browser, messenger, system camera QR) reaches the connect flow with the #payload intact.
 * Uses real one-time invitation / address links made by the chat core (keyline-core-fixtures).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Keyline138LinkTest {
  @org.junit.Before fun setUp() { chat.simplex.common.platform.androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext() }
  private fun res(n: String) = javaClass.classLoader!!.getResource("keyline-core-fixtures/$n")!!.readText().trim()
  private val cores get() = listOf(res("roundtrip-invitation.core"), res("roundtrip-address.core"))

  private fun tap(url: String): String? {
    chatModel.appOpenUrl.value = null
    processIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    return chatModel.appOpenUrl.value?.second
  }

  @Test fun tappedHttpsLink_opensConnectFlow_withExactCoreLink() {
    for (core in cores) {
      val share = KeylineLinks.toShare(core)
      assertTrue(share, share.startsWith("https://keyline.tech/c#"))
      val handed = tap(share)
      assertEquals("the app must receive the full link, fragment included", share, handed)
      assertEquals(core, KeylineLinks.toCore(handed!!))
    }
  }

  @Test fun tappedAppSchemeLink_fromLandingPage_opensConnectFlow() {
    for (core in cores) {
      val app = KeylineLinks.toAppScheme(core)
      val handed = tap(app)
      assertEquals(app, handed)
      assertEquals(core, KeylineLinks.toCore(handed!!))
    }
  }

  /** What messengers and camera apps sometimes do to a link on the way. Each must still decode to the exact core link. */
  @Test fun mangledLinks_stillDecode() {
    for (core in cores) {
      val share = KeylineLinks.toShare(core)
      val payload = share.removePrefix(KeylineLinks.WEB_PREFIX)
      val variants = listOf(
        "http://keyline.tech/c#$payload",
        "https://www.keyline.tech/c#$payload",
        "keyline.tech/c#$payload",
        "https://keyline.tech/c/#$payload",
        "https://keyline.tech/c?utm_source=chat#$payload",
        "https://keyline.tech/c%23$payload",
        "https://keyline.tech/c#" + payload.replace("/", "%2F"),
        "  <https://keyline.tech/c#$payload>  ",
        "keyline:/c#$payload",
      )
      for (v in variants) {
        assertTrue(v, KeylineLinks.isKeylineConnLink(v))
        assertEquals(v, core, KeylineLinks.toCore(v))
      }
      // the Intent route for the URL-shaped ones
      for (v in variants.filter { it.startsWith("http") }) assertEquals(v, core, KeylineLinks.toCore(tap(v)!!))
    }
  }

  @Test fun linkThatLostItsPayload_showsClearMessage_insteadOfSilentNoOp() {
    for (bare in listOf("https://keyline.tech/c", "https://keyline.tech/c#", "https://keyline.tech/c/", "keyline://c")) {
      assertTrue(bare, KeylineLinks.isIncompleteConnLink(bare))
      assertFalse(bare, KeylineLinks.isKeylineConnLink(bare))
      AlertManager.shared.hideAllAlerts()
      assertNull(tap(bare))
      assertTrue("an alert must be shown for $bare", AlertManager.shared.hasAlertsShown())
    }
    AlertManager.shared.hideAllAlerts()
  }

  @Test fun otherKeylineLinks_unchanged() {
    assertFalse(KeylineLinks.isKeylineConnLink("keyline://connect?handle=@maya.chen"))
    assertFalse(KeylineLinks.isIncompleteConnLink("keyline://connect?handle=@maya.chen"))
    assertFalse(KeylineLinks.isKeylineConnLink("https://keyline.tech/u/maya.chen"))
    assertFalse(KeylineLinks.isKeylineConnLink("https://keyline.tech/"))
    assertEquals("https://keyline.tech/", KeylineLinks.toCore("https://keyline.tech/"))
  }
}

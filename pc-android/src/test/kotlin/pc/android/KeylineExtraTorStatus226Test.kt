package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.home.EXTRA_TOR_SUB
import pc.android.home.NotifChoice
import pc.android.home.SettingsUi
import pc.android.home.extraTorSub
import pc.security.TorRouteStatus

/** KeyLine 2.2.6: Settings > Extra security: Tor shows a live status line while Tor is on. */
class KeylineExtraTorStatus226Test {
  private fun ui(on: Boolean, status: String?) = SettingsUi("Ava", "ID x", null, NotifChoice.values().first(), "Relays",
    extraSecurityTor = on, extraTorStatus = status)

  @Test fun off_shows_only_legal_subtitle() = assertEquals(EXTRA_TOR_SUB, extraTorSub(ui(false, TorRouteStatus.Copy.CONNECTED)))
  @Test fun on_appends_status() {
    assertEquals(EXTRA_TOR_SUB + "\n" + TorRouteStatus.Copy.NOT_RUNNING_USER, extraTorSub(ui(true, TorRouteStatus.Copy.NOT_RUNNING_USER)))
  }
  @Test fun on_without_status_yet_is_unchanged() = assertEquals(EXTRA_TOR_SUB, extraTorSub(ui(true, null)))
}

package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Keyline 2.0 (Legal 27 Nov 2026): version name, no upstream badge screens, addresses in foss only. */
class KeylineLegal20Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun version_name_is_2_0() {
    assertEquals("2.2.11-test", chat.simplex.common.PcBranding.VERSION_NAME)
    assertEquals("KeyLine 2.2.11-test", chat.simplex.common.PcBranding.DISPLAY_NAME)
    val g = src("android/build.gradle.kts")
    assertTrue(g.contains("val keylineVersionName = \"2.2.11-test\""))
    assertTrue(g.contains("it.versionName.set(keylineVersionName); it.versionCode.set(440)"))
    assertTrue(g.contains("\"keyline-\$keylineVersionName-\\\$1.apk\""))
  }

  @Test fun upstream_badge_screens_unreachable() {
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/badges/BadgesView.kt")
      .contains("if (chat.simplex.common.PcBranding.KEYLINE) { LaunchedEffect(Unit) { close() }; return }"))
    val img = src("common/src/commonMain/kotlin/chat/simplex/common/views/helpers/ChatInfoImage.kt")
    assertTrue(img.contains("fun showBadgeInfoAlert(name: String, badge: LocalBadge, uriHandler: UriHandler) {\n  // KeyLine 2.0 (Legal): no upstream badge info, \"Support SimpleX\" or crowdfunding link from a badge tap.\n  if (chat.simplex.common.PcBranding.KEYLINE) return"))
    assertTrue(img.contains("if (onBadgeClick != null && !chat.simplex.common.PcBranding.KEYLINE) it.clickable"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/chatlist/ChatListView.kt")
      .contains("val alert = if (chat.simplex.common.PcBranding.KEYLINE) null else bannerBadgeAlert()"))
  }

  @Test fun support_addresses_in_foss_only() {
    assertTrue(KeylineSupportAddresses.BTC.startsWith("bc1q")) // this unit test runs the foss variant
    assertTrue(KeylineSupportAddresses.XMR.startsWith("42yot"))
    val google = src("android/src/google/java/chat/simplex/app/KeylineSupportAddresses.kt")
    assertTrue(google.contains("const val BTC = \"\"") && google.contains("const val XMR = \"\""))
    assertFalse(google.contains("bc1q")); assertFalse(google.contains("42yot"))
    val shared = File(mp, "../../../../pc-identity/src/main/kotlin/pc/support/Donations.kt").readText()
    assertFalse(shared.contains("bc1qgj3"))
    assertFalse(shared.contains("42yot1"))
  }
}

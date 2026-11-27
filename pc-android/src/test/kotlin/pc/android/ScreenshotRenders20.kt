package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

/**
 * Keyline 2.0 SIMULATED Robolectric renders (not a device or emulator screenshot). Run only when PC_SCREENSHOT_DIR is set.
 * Fictional sample names only (KeylineSamples).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1400dp-night-xxhdpi")
class ScreenshotRenders20 {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String, content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent(content)
        rule.mainClock.advanceTimeBy(3000)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun get_connected() = shot("2.0-01-get-connected-RENDER-not-device") {
        KeylineTheme { GetConnectedScreen(onBack = {}, paidLinks = true, vpnOn = false, esimAvailable = true) }
    }
    @Test fun home_new_menu() = shot("2.0-02-home-new-menu-no-get-a-number-RENDER-not-device") { KeylineSamples.Home(fabOpen = true) }
    @Test fun need_number_sheet() = shot("2.0-03-need-number-sheet-no-button-RENDER-not-device") {
        KeylineTheme { NeedKeylineNumberSheet(onGetNumber = {}, onDismiss = {}) }
    }
    @Test fun settings_support_row() = shot("2.0-04-settings-support-row-RENDER-not-device") {
        pc.support.Donations.configure(DonationAddresses.BTC, DonationAddresses.XMR)
        KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions()) }
    }
    @Test @Config(qualifiers = "w411dp-h891dp-night-xxhdpi") fun welcome_411() = shot("2.0-06-welcome-411x891-RENDER-not-device") {
        KeylineTheme { KeylineWelcomeScreen(onGetStarted = {}, onRestore = {}, versionLabel = "KeyLine 2.0") }
    }
    @Test @Config(qualifiers = "w360dp-h640dp-night-xxhdpi") fun welcome_360() = shot("2.0-07-welcome-360x640-small-RENDER-not-device") {
        KeylineTheme { KeylineWelcomeScreen(onGetStarted = {}, onRestore = {}, versionLabel = "KeyLine 2.0") }
    }
    // The banner is an item at the top of the chat list inside the real home screen (header + search above it), as in the app
    // (KeylineAppUi.android.kt passes deliveryFix to ChatRowsList in KeylineHomeScreen's chats slot).
    @Test fun home_fix_notifications() = shot("2.0-08-home-fix-notifications-RENDER-not-device") {
        KeylineSamples.Home(deliveryFix = HomeDeliveryFix.NOTIFICATIONS)
    }
    @Test fun home_fix_battery() = shot("2.0-09-home-fix-battery-RENDER-not-device") {
        KeylineSamples.Home(deliveryFix = HomeDeliveryFix.BATTERY)
    }
    // vc419 first launch: no welcome screen; home opens with the auto-created neutral profile and no chats yet
    @Test fun first_launch_home() = shot("2.0-12-first-launch-home-RENDER-not-device") {
        KeylineSamples.Home(chatRows = emptyList(), meUi = KeylineSamples.me.copy(displayName = "User 4821"))
    }
    @Test fun settings_restore_row() = shot("2.0-13-settings-restore-row-RENDER-not-device") {
        KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions()) }
    }
    @Test fun home_fix_fullscreen() = shot("2.0-10-home-fix-fullscreen-calls-RENDER-not-device") {
        KeylineSamples.Home(deliveryFix = HomeDeliveryFix.FULL_SCREEN)
    }
    // Same arguments as the app (KeylineAppUi.android.kt:596; PcBranding.DISPLAY_NAME = "Keyline 2.0")
    @Test fun legal_tag_v20() = shot("2.0-11-settings-legal-tag-v2.0-RENDER-not-device") {
        KeylineTheme { LegalCreditsScreen({}, onFullLicense = {}, version = "KeyLine 2.0") }
    }
    @Test fun support_screen() = shot("2.0-05-support-screen-RENDER-not-device") {
        pc.support.Donations.configure(DonationAddresses.BTC, DonationAddresses.XMR)
        KeylineTheme { SupportDonateScreen(onCopy = { _, _ -> }, onBack = {}) }
    }

    // ---- 2.0 privacy (relay default off, no-VPN prompt), consent, KeyLine name ----
    private fun snap(vpn: pc.security.PrivacyStatus.Vpn, relay: Boolean) =
        pc.security.PrivacyStatus.evaluate(pc.security.PrivacyStatus.Inputs(vpn = vpn, relayOn = relay))
    @Test fun home_chip_amber() = shot("2.0-14-home-KeyLine-title-amber-chip-no-vpn-relay-off-RENDER-not-device") {
        KeylineSamples.Home(privacyChip = { pc.android.ui.PrivacyStatusChip(snap(pc.security.PrivacyStatus.Vpn.OFF, false), onOpen = {}) })
    }
    @Test fun home_chip_quiet() = shot("2.0-15-home-KeyLine-title-quiet-vpn-on-RENDER-not-device") {
        KeylineSamples.Home(privacyChip = { pc.android.ui.PrivacyStatusChip(snap(pc.security.PrivacyStatus.Vpn.ON, false), onOpen = {}) })
    }
    @Test fun sheet_amber() = shot("2.0-16-privacy-sheet-amber-no-vpn-relay-off-RENDER-not-device") {
        KeylineTheme { pc.android.ui.PrivacyStatusSheet(snap(pc.security.PrivacyStatus.Vpn.OFF, false), onRow = {}, onFix = {}) }
    }
    @Test fun sheet_green() = shot("2.0-17-privacy-sheet-vpn-on-green-row-RENDER-not-device") {
        KeylineTheme { pc.android.ui.PrivacyStatusSheet(snap(pc.security.PrivacyStatus.Vpn.ON, false), onRow = {}, onFix = {}) }
    }
    @Test fun consent_first_launch() = shot("2.0-18-consent-first-launch-RENDER-not-device") {
        KeylineTheme { KeylineConsentScreen(KeylineConsent.Variant.FIRST_LAUNCH, {}, {}, {}) }
    }
    @Test fun consent_existing() = shot("2.0-19-consent-1x-one-time-sheet-RENDER-not-device") {
        KeylineTheme { KeylineConsentScreen(KeylineConsent.Variant.EXISTING_1X, {}, {}, {}) }
    }
    @Test fun consent_terms_doc() = shot("2.0-20-consent-terms-bundled-reflowed-RENDER-not-device") {
        KeylineTheme { KeylineLegalDocScreen(KeylineConsent.Doc.TERMS, onBack = {}) }
    }
    @Test fun consent_privacy_doc() = shot("2.0-28-consent-privacy-bundled-reflowed-RENDER-not-device") {
        KeylineTheme { KeylineLegalDocScreen(KeylineConsent.Doc.PRIVACY, onBack = {}) }
    }
    @Test fun legal_notice_record() = shot("2.0-21-settings-legal-no-duplicate-relay-row-RENDER-not-device") {
        KeylineTheme { LegalCreditsScreen({}, onFullLicense = {}, version = "KeyLine 2.0", consentRecord = KeylineConsent.current(1, 1_795_768_200_000)) }
    }
    @Test fun about_notice() = shot("2.0-22-settings-about-notice-RENDER-not-device") {
        KeylineTheme { AboutKeylineScreen("KeyLine 2.0", {}) }
    }
    // Settings > Legal, scrolled to the end: documents, "Contact KeyLine" (mailto:privacy@keyline.tech) and the consent record
    @Test fun legal_contact_row() {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent { KeylineTheme { LegalCreditsScreen({}, onFullLicense = {}, version = "KeyLine 2.0", consentRecord = KeylineConsent.current(1, 1_795_768_200_000)) } }
        rule.onNodeWithTag("kl-legal-contact").performScrollTo()
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "2.0-27-settings-legal-contact-row-RENDER-not-device.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

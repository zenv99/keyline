package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.android.net.AffiliateLinks
import pc.android.net.ProtonVpnLinks
import pc.android.net.VpnStatus

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class GetConnectedTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun paid_links_flag_on_by_default_debug_and_release() {
        // the owner, 27 Nov 2026: "Yes, turn on Get connected in the next public build."
        assertTrue(KeylineConnectFlags.paidLinks())
        assertTrue(BuildConfig.KEYLINE_PAID_LINKS)
    }

    @Test fun vpn_transport_helper() {
        assertFalse(VpnStatus.hasVpnTransport(null))
    }

    @Test fun legal_14_1_labels_exact() {
        assertEquals("Sold by Saily, not KeyLine. KeyLine earns a commission.", GetConnectedCopy.soldBy(GetConnectedCopy.SAILY_PROVIDER, commission = true))
        assertEquals("Sold by Proton AG, not KeyLine.", GetConnectedCopy.soldBy(GetConnectedCopy.PROTON_PROVIDER, commission = false))
        assertEquals("Provider terms apply.", GetConnectedCopy.PROVIDER_TERMS)
        assertEquals("KeyLine earns a commission if you buy.", GetConnectedCopy.ESIM_COMMISSION)
        // Keyline 2.0 Legal changes 
        assertEquals("Provider terms apply.", GetConnectedCopy.PROTON_TERMS)
        assertEquals("Get eSIM", GetConnectedCopy.OPEN_SAILY)
        assertEquals("A VPN hides your IP address from servers and the people you call. The VPN company can see it.", GetConnectedCopy.VPN_LINE)
        assertEquals("Saily may ask for ID, depending on the country.", GetConnectedCopy.SAILY_KYC)
    }

    /** No Airalo, Maya Mobile or Mullvad; no general disclosure; no checkout or payment wording. */
    private fun assertNoForbidden() {
        for (t in listOf("Airalo", "Maya", "Mullvad", "simplex", "Some links are affiliate", "checkout", "Pay ", "Buy now", "price", "\$", "€", "subscribe"))
            rule.onAllNodesWithText(t, substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test fun screen_flag_off_opens_plain_saily_without_commission_claim() {
        val opened = mutableListOf<String>()
        rule.setContent {
            KeylineTheme {
                GetConnectedScreen(onBack = {}, paidLinks = false, vpnOn = false, esimAvailable = false, openUrl = { opened += it; true })
            }
        }
        rule.onNodeWithTag("kl-get-connected").assertExists()
        rule.onNodeWithText(GetConnectedCopy.TITLE).assertExists()
        rule.onNodeWithText(GetConnectedCopy.VPN_LINE).assertExists()
        rule.onNodeWithTag("kl-connect-saily-disclosure").assertTextEquals("Sold by Saily, not KeyLine.")
        rule.onNodeWithTag("kl-connect-saily-commission").assertDoesNotExist() // plain link: no commission claim
        rule.onAllNodesWithText("commission", substring = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-connect-vpn-disclosure").assertTextEquals("Sold by Proton AG, not KeyLine.")
        rule.onNodeWithTag("kl-connect-open-saily").performClick()
        assertEquals(listOf(GetConnectedCopy.SAILY_PLAIN_URL), opened)
        rule.onNodeWithTag("kl-connect-open-proton").assertExists()
        rule.onNodeWithText(GetConnectedCopy.OPEN_PROTON).assertExists()
        rule.onNodeWithTag("kl-connect-vpn-on").assertDoesNotExist()
        rule.onNodeWithText(GetConnectedCopy.ESIM_UNAVAILABLE).assertExists()
        assertNoForbidden()
    }

    @Test fun screen_flag_on_saily_tracked_with_commission_proton_plain_without() {
        val opened = mutableListOf<String>()
        val saily = AffiliateLinks.DEFAULT.partner("saily")!!.url
        assertTrue(saily.contains("go.saily.site"))
        rule.setContent {
            KeylineTheme {
                GetConnectedScreen(onBack = {}, paidLinks = true, vpnOn = false, esimAvailable = true, openUrl = { opened += it; true })
            }
        }
        // vc419: commission sentence is body text above the button; the small print keeps "Sold by Saily, not Keyline."
        rule.onNodeWithTag("kl-connect-saily-commission").assertTextEquals("KeyLine earns a commission if you buy.")
        val commissionTop = rule.onNodeWithTag("kl-connect-saily-commission").fetchSemanticsNode().boundsInRoot.top
        assertTrue("above the button", commissionTop < rule.onNodeWithTag("kl-connect-open-saily").fetchSemanticsNode().boundsInRoot.top)
        rule.onNodeWithTag("kl-connect-saily-disclosure").assertTextEquals("Sold by Saily, not KeyLine.")
        rule.onNodeWithTag("kl-connect-saily-terms").assertTextEquals("Provider terms apply.")
        // Proton has no Partners URL: plain link, so no commission claim
        rule.onNodeWithTag("kl-connect-vpn-disclosure").assertTextEquals("Sold by Proton AG, not KeyLine.")
        rule.onNodeWithTag("kl-connect-vpn-terms").assertTextEquals("Provider terms apply.")
        rule.onNodeWithTag("kl-connect-open-saily").assertTextEquals("Get eSIM")
        rule.onNodeWithTag("kl-connect-saily-kyc").assertTextEquals("Saily may ask for ID, depending on the country.")
        rule.onNodeWithText("Open Saily").assertDoesNotExist()
        rule.onNodeWithText("selfie", substring = true).assertDoesNotExist()
        rule.onAllNodesWithText("KeyLine earns a commission", substring = true).assertCountEquals(1)
        rule.onNodeWithTag("kl-connect-open-saily").performClick()
        assertEquals(listOf(saily), opened)
        rule.onNodeWithTag("kl-connect-other-options").assertDoesNotExist()
        rule.onNodeWithTag("kl-connect-esim-settings").assertExists()
        rule.onNodeWithTag("kl-connect-esim-unavailable").assertDoesNotExist()
        rule.onNodeWithText(GetConnectedCopy.ESIM_INSTALL).assertExists()
        assertNoForbidden()
    }

    @Test fun paid_vpn_link_would_claim_commission_beside_the_button() {
        val opened = mutableListOf<String>()
        val paidVpn = "https://partners.example/proton-keyline"
        rule.setContent {
            KeylineTheme {
                GetConnectedScreen(onBack = {}, paidLinks = true, paidVpnUrl = paidVpn, vpnOn = false, esimAvailable = false,
                    openUrl = { opened += it; true }, openProton = { opened += paidVpn; true })
            }
        }
        rule.onNodeWithTag("kl-connect-vpn-disclosure").assertTextEquals("Sold by Proton AG, not KeyLine. KeyLine earns a commission.")
        rule.onNodeWithTag("kl-connect-open-proton").performClick()
        assertEquals(listOf(paidVpn), opened)
        assertNoForbidden()
    }

    @Test fun screen_is_link_out_only_no_checkout() {
        // Every action on the screen opens a URL/app outside Keyline; no billing or payment code is referenced.
        val src = java.io.File("src/main/kotlin/pc/android/home/GetConnectedScreen.kt").readText()
        for (t in listOf("billing", "BillingClient", "Stripe", "PaymentSheet", "checkout", "purchase", "crypto", "maya", "airalo", "mullvad"))
            assertFalse(t, src.contains(t, ignoreCase = true))
    }

    @Test fun vpn_on_hides_proton_button() {
        rule.setContent {
            KeylineTheme {
                GetConnectedScreen(onBack = {}, paidLinks = false, vpnOn = true, esimAvailable = false)
            }
        }
        rule.onNodeWithTag("kl-connect-vpn-on").assertExists()
        rule.onNodeWithText(GetConnectedCopy.VPN_ON).assertExists()
        rule.onNodeWithTag("kl-connect-open-proton").assertDoesNotExist()
        rule.onNodeWithTag("kl-connect-vpn-disclosure").assertDoesNotExist()
        rule.onAllNodesWithText("Mullvad", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test fun settings_row_opens_get_connected() {
        var fromSettings = 0
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onGetConnected = { fromSettings++ }))
            }
        }
        rule.onNodeWithTag("kl-set-get-connected").performScrollTo().assertExists()
        rule.onNodeWithText(GetConnectedCopy.TITLE).assertExists()
        rule.onNodeWithText(GetConnectedCopy.SETTINGS_SUB).assertExists()
        rule.onNodeWithTag("kl-set-get-connected").performClick()
        assertEquals(1, fromSettings)
    }

    @Test fun empty_home_row_opens_get_connected() {
        var fromHome = 0
        rule.setContent {
            KeylineTheme { EmptyChats(onGetConnected = { fromHome++ }) }
        }
        rule.onNodeWithTag("kl-home-get-connected").assertExists()
        rule.onNodeWithText(GetConnectedCopy.HOME_ROW_SUB).assertExists()
        rule.onNodeWithTag("kl-home-get-connected").performClick()
        assertEquals(1, fromHome)
    }

    @Test fun proton_destinations_are_official_and_untracked() {
        assertEquals("ch.protonvpn.android", ProtonVpnLinks.PACKAGE_ID)
        assertTrue(ProtonVpnLinks.PLAY_MARKET.startsWith("market://details?id="))
        assertTrue(ProtonVpnLinks.OFFICIAL_ANDROID.startsWith("https://protonvpn.com/"))
        assertFalse(ProtonVpnLinks.OFFICIAL_ANDROID.contains("?"))
        assertFalse(ProtonVpnLinks.PLAY_HTTPS.contains("aff"))
        assertNull(ProtonVpnLinks.PARTNERS_TRACKING_URL)
        assertNull(ProtonVpnLinks.paidTrackingUrl(paidLinks = true))
        assertNull(ProtonVpnLinks.paidTrackingUrl(paidLinks = false))
    }
}

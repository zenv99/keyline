package pc.android

import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.android.net.ConnectionTransport
import pc.android.net.SecureCommsLinkProfile
import pc.android.net.TSatelliteSetup
import pc.android.net.TransportDetector

class SatelliteDetectionTest {
    private fun detect(transports: Set<Int>, internet: Boolean, operator: String? = null, sdk: Int = 35) =
        TransportDetector.fromCapabilities({ it in transports }, internet, operator, sdk)

    @Test fun api35_transport_satellite_wins() {
        assertEquals(ConnectionTransport.SATELLITE, detect(setOf(TransportDetector.TRANSPORT_SATELLITE, NetworkCapabilities.TRANSPORT_CELLULAR), true, "T-Mobile", 35))
    }

    @Test fun older_api_uses_operator_heuristic() {
        assertEquals(ConnectionTransport.SATELLITE, detect(setOf(NetworkCapabilities.TRANSPORT_CELLULAR), true, "T-Mobile SpaceX", 34))
        assertEquals(ConnectionTransport.SATELLITE, detect(setOf(NetworkCapabilities.TRANSPORT_CELLULAR), true, "T-Sat D2C", 29))
        assertEquals(ConnectionTransport.SATELLITE, detect(emptySet(), false, "Starlink", 26))
        assertEquals(ConnectionTransport.CELLULAR, detect(setOf(NetworkCapabilities.TRANSPORT_CELLULAR), true, "T-Mobile", 34))
    }

    @Test fun wifi_and_cellular_and_offline() {
        assertEquals(ConnectionTransport.WIFI, detect(setOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_CELLULAR), true))
        assertEquals(ConnectionTransport.CELLULAR, detect(setOf(NetworkCapabilities.TRANSPORT_CELLULAR), true))
        assertEquals(ConnectionTransport.OFFLINE, detect(emptySet(), false, null, 34))
    }

    @Test fun securecomms_switches_to_low_bandwidth_on_satellite_and_restores() {
        assertEquals(SecureCommsLinkProfile.LOW_BANDWIDTH, SecureCommsLinkProfile.forTransport(ConnectionTransport.SATELLITE))
        assertTrue(SecureCommsLinkProfile.LOW_BANDWIDTH.isLowBandwidth)
        assertTrue(SecureCommsLinkProfile.LOW_BANDWIDTH.compactPayloads)
        assertTrue(SecureCommsLinkProfile.LOW_BANDWIDTH.lowBitrateVoice)
        assertFalse(SecureCommsLinkProfile.LOW_BANDWIDTH.mediaAutoDownload)
        assertTrue(SecureCommsLinkProfile.LOW_BANDWIDTH.connectTimeoutMs > SecureCommsLinkProfile.NORMAL.connectTimeoutMs)
        assertTrue(SecureCommsLinkProfile.LOW_BANDWIDTH.retryBackoffMs > SecureCommsLinkProfile.NORMAL.retryBackoffMs)
        assertTrue(SecureCommsLinkProfile.LOW_BANDWIDTH.maxRetries > SecureCommsLinkProfile.NORMAL.maxRetries)
        for (t in listOf(ConnectionTransport.WIFI, ConnectionTransport.CELLULAR, ConnectionTransport.OFFLINE)) {
            assertEquals(t.name, SecureCommsLinkProfile.NORMAL, SecureCommsLinkProfile.forTransport(t))
            assertFalse(SecureCommsLinkProfile.forTransport(t).isLowBandwidth)
        }
    }

    @Test fun enrollment_copy_and_url() {
        assertEquals("https://www.t-mobile.com/coverage/satellite-phone-service", TSatelliteSetup.ENROLL_URL)
        assertTrue(TSatelliteSetup.EXPLAINER.contains("Pricing is shown by T-Mobile"))
        assertFalse(TSatelliteSetup.EXPLAINER.contains("$"))
        assertTrue(TSatelliteSetup.EXPLAINER.contains("AT&T") && TSatelliteSetup.EXPLAINER.contains("Verizon"))
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SatelliteTransportUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun indicator_shows_satellite_low_bandwidth_then_restores_on_wifi() {
        var transport by androidx.compose.runtime.mutableStateOf(ConnectionTransport.SATELLITE)
        rule.setContent { KeylineTheme {
            CommModeBar(CommMode.SECURE_COMMS, {}, carrierNumberActive = false, onOpenNumbers = {}, transport = transport)
        } }
        rule.onNodeWithTag("kl-transport-label").assertTextEquals("Satellite (Low-Bandwidth)")
        rule.onNodeWithTag("kl-transport-profile").assertTextEquals("SecureComms · Low-Bandwidth / High-Latency · compact payloads, low-bitrate voice, no media auto-download")
        transport = ConnectionTransport.WIFI
        rule.onNodeWithTag("kl-transport-label").assertTextEquals("Wi-Fi")
        rule.onNodeWithTag("kl-transport-profile").assertDoesNotExist()
        transport = ConnectionTransport.CELLULAR
        rule.onNodeWithTag("kl-transport-label").assertTextEquals("Cellular")
    }

    @Test fun numbers_tab_opens_tsatellite_setup() {
        rule.setContent { KeylineTheme { NumbersTab(initialPage = "satellite") } }
        rule.onNodeWithTag("kl-satellite-setup").assertExists()
        rule.onNodeWithTag("kl-satellite-headline").assertTextEquals(TSatelliteSetup.HEADLINE)
        rule.onNodeWithTag("kl-satellite-open").assertExists()
        val intent = TSatelliteSetup.enrollmentIntent()
        assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
        assertEquals(TSatelliteSetup.ENROLL_URL, intent.data.toString())
    }

    @Test fun settings_network_opens_tsatellite_setup() {
        rule.setContent { KeylineTheme {
            ProfileQrSheet(KeylineSamples.me, initialTab = ProfileSheetTab.SETTINGS, onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
                settings = {
                    var sat by remember { mutableStateOf(false) }
                    if (sat) TSatelliteSetupScreen(onBack = { sat = false }, onOpenEnrollment = {})
                    else KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onSatellite = { sat = true }))
                }) {}
        } }
        rule.onNodeWithTag("kl-set-satellite").assertExists()
        rule.onNodeWithTag("kl-set-satellite").performScrollTo().performClick() // 2.1: Network section sits lower in Settings
        rule.onNodeWithTag("kl-satellite-setup").assertExists()
        rule.onNodeWithTag("kl-satellite-open").assertExists()
    }
}

package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

/** KeyLine 2.1: More tab (Contacts + Mesh network) and the offline Mesh screen. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineMesh21Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun regions_table() {
        assertEquals("PH_915", MeshRegions.find("ph")!!.regions.first())
        assertEquals("Use 915 MHz · also 868 MHz, 433 MHz", MeshRegions.summary(MeshRegions.find("PH")!!))
        assertEquals("Use 920–925 MHz", MeshRegions.summary(MeshRegions.find("TH")!!))
        // no region code is ever shown to the user
        MeshRegions.countries.forEach { c -> assertFalse(c.name, Regex("""\b[A-Z]{2,}(_[0-9]+)?\b""").containsMatchIn(MeshRegions.summary(c).removePrefix("Use "))) }
        assertEquals(MeshCopy.UNKNOWN_REGION, MeshRegions.summary(MeshRegions.find("ID")!!))
        assertNull(MeshRegions.find("ZZ"))
        // every region code we show is a real code with a band entry
        MeshRegions.countries.flatMap { it.regions }.forEach { assertTrue("no band for $it", MeshRegions.bands.containsKey(it)) }
        assertEquals(MeshRegions.countries.size, MeshRegions.countries.map { it.iso }.toSet().size)
    }

    @Test fun more_tab_switches_sections_and_hides_search_on_mesh() {
        rule.setContent { KeylineTheme {
            var tab by remember { mutableStateOf(HomeTab.CONTACTS) }; var q by remember { mutableStateOf("") }
            KeylineHomeScreen(KeylineSamples.me, tab, { tab = it }, q, { q = it }, onProfile = {}, onNewAction = {},
                chats = {}, calls = {}, numbers = {}, contacts = { query -> ContactsTab(KeylineSamples.contacts, query) }, settings = {},
                mesh = { MeshNetworkScreen(openUrl = {}) })
        } }
        rule.onNodeWithTag("kl-tab-contacts").assertExists()
        assertTrue(rule.onAllNodesWithText("More").fetchSemanticsNodes().isNotEmpty()) // tab label (and the top-bar title)
        rule.onNodeWithTag("kl-search").assertExists()
        rule.onAllNodesWithTag("kl-contact-row", useUnmergedTree = true).assertCountEquals(KeylineSamples.contacts.size)
        rule.onNodeWithTag("kl-more-mesh").performClick()
        rule.onNodeWithTag("kl-mesh").assertExists()
        rule.onNodeWithTag("kl-search").assertDoesNotExist()
        rule.onNodeWithTag("kl-more-contacts").performClick()
        rule.onNodeWithTag("kl-search").assertExists()
    }

    @Test fun mesh_screen_opens_links_only_on_tap_and_picks_country() {
        val opened = mutableListOf<String>()
        rule.setContent { KeylineTheme { MeshNetworkScreen(openUrl = { opened += it }) } }
        assertTrue("nothing may open on its own", opened.isEmpty())
        rule.onNodeWithTag("kl-mesh-country").performClick()
        rule.onNodeWithTag("kl-mesh-picker").assertExists()
        rule.onAllNodesWithTag("kl-mesh-pick-AU").onFirst().performClick() // first row (alphabetical), always on screen
        rule.waitForIdle()
        rule.onNodeWithTag("kl-mesh-picker").assertDoesNotExist()
        val band = rule.onNodeWithTag("kl-mesh-band", useUnmergedTree = true).fetchSemanticsNode()
            .config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString { t -> t.text }
        assertTrue("band text was: $band", band?.contains("915–928 MHz") == true)
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasTestTag("kl-mesh-map"))
        rule.onNodeWithTag("kl-mesh-map").performClick()
        assertEquals(listOf(MeshLinks.LIVE_MAP), opened)
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasTestTag("kl-mesh-trademark"))
        rule.onNodeWithTag("kl-mesh-trademark").assertExists()
        rule.onNodeWithTag("kl-mesh-warning").assertExists()
    }

    @Test fun gear_offline_links_on_tap_and_vpn_notice() {
        val opened = mutableListOf<String>(); var toMesh = 0
        rule.setContent { KeylineTheme { GearScreen(openUrl = { opened += it }, onOpenMesh = { toMesh++ }, country = "AE") } }
        assertTrue("nothing may open on its own", opened.isEmpty())
        rule.onNodeWithTag("kl-gear-vpn-law").assertTextEquals(GearCopy.VPN_LAW_HERE)
        rule.onNodeWithTag("kl-gear-shop-travel_router").performClick()
        assertEquals(listOf(GearLinks.TRAVEL_ROUTER!!.url), opened)
        // placeholder (non-affiliate) links never show the commission line
        rule.onNodeWithTag("kl-gear-disclosure-travel_router").assertTextEquals(GearCopy.SOLD_BY)
        rule.onNodeWithTag("kl-gear").performScrollToNode(hasTestTag("kl-gear-open-mesh"))
        rule.onNodeWithTag("kl-gear-open-mesh").performClick()
        assertEquals(1, toMesh)
        assertFalse(GearCatalog.vpnRestricted("PH")); assertTrue(GearCatalog.vpnRestricted("cn"))
    }

    @Test fun settings_has_top_level_chat_data() {
        var opened = 0
        rule.setContent { KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onChatData = { opened++ })) } }
        rule.onNodeWithTag("kl-set-chat-data").performScrollTo().performClick()
        assertEquals(1, opened)
        listOf("ACCOUNT", "CHATS", "PRIVACY & SECURITY", "NETWORK", "ABOUT", "ADVANCED").forEach { rule.onNodeWithText(it).assertExists() }
    }

    @Test fun shop_cards_buy_on_tap_and_band_warning() {
        val opened = mutableListOf<String>()
        rule.setContent { KeylineTheme { MeshNetworkScreen(openUrl = { opened += it }, initialCountry = "PH") } }
        assertTrue(opened.isEmpty())
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasTestTag("kl-shop-buy-t1000e"))
        rule.onNodeWithTag("kl-shop-buy-t1000e").performClick()
        assertEquals(listOf(MeshShopLinks.T1000E.url), opened)
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasTestTag("kl-setup-step-4"))
        rule.onNodeWithTag("kl-setup-step-3").assertExists()
        assertTrue(MeshShop.covers(MeshRegions.find("PH")))
        assertFalse(MeshShop.covers(MeshRegions.find("CN")))
        assertTrue(MeshShop.steps("915 MHz")[2].body.contains("915 MHz"))
        assertEquals(4, MeshShop.products.size)
    }
}

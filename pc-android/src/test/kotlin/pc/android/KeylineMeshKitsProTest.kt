package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

/** KeyLine 2.2.12 draft: Mesh tab setup kits (Outdoor, Indoor, Car, Hiking) with a per-item live flag that defaults to off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineMeshKitsProTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun y(tag: String): Float =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    @Test fun catalog_has_four_kits_all_not_live_no_prices_no_admin_links() {
        assertEquals(listOf("outdoor", "indoor", "car", "hiking"), MeshKits.all.map { it.id.slug })
        MeshKits.all.forEach { k ->
            assertFalse(k.id.slug + " kit must default to not live", k.live)
            assertNull(MeshStoreLinks.link(k))
            assertNull(k.priceText)
            (k.products + k.extras).forEach { p ->
                assertFalse(p.slug + " must default to not live", p.live)
                assertNull(MeshStoreLinks.link(p))
                assertNull(p.priceText)
            }
        }
        assertEquals("https://archonaerospace.com/shop/kit/outdoor", MeshStoreLinks.kitUrl("outdoor"))
        assertEquals("https://archonaerospace.com/shop/seeed-sensecap-t1000-e", MeshStoreLinks.productUrl("seeed-sensecap-t1000-e"))
        // Bad slugs never build a URL (no admin host, no path tricks).
        listOf("Admin", "../admin", "a/b", "", "kit/outdoor", "x?y").forEach {
            assertNull(it, MeshStoreLinks.kitUrl(it)); assertNull(it, MeshStoreLinks.productUrl(it))
        }
        val copy = MeshKits.all.flatMap { listOf(it.title, it.line, it.blurb, it.footer) + (it.products + it.extras).flatMap { p -> listOf(p.title, p.spec) } }.joinToString("\n")
        assertFalse("no invented prices", Regex("""[$€£]\s?\d|\bUSD\b""").containsMatchIn(copy))
        assertFalse("no trademark symbols", copy.contains("™") || copy.replace("Meshtastic®", "").contains("®"))
        assertFalse(copy.contains("admin.archonaerospace"))
    }

    @Test fun mesh_tab_shows_kits_first_then_country_setup_map() {
        rule.setContent { KeylineTheme { MeshNetworkScreen(openUrl = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText("Pick a setup").assertIsDisplayed()
        listOf("outdoor", "indoor", "car", "hiking").forEach { rule.onNodeWithTag("kl-mesh-kit-" + it).assertExists() }
        listOf("outdoor", "indoor", "car", "hiking").forEach { rule.onNodeWithTag("kl-mesh-kit-" + it + "-shop").assertTextEquals("Coming soon") }
        assertTrue(y("kl-mesh-section-kits") < y("kl-mesh-country"))
        // Old "3 · Get a radio" single Shop button and the numbered intro are gone.
        rule.onNodeWithTag("kl-mesh-shop").assertDoesNotExist()
        rule.onNodeWithTag("kl-mesh-section-intro").assertDoesNotExist()
        rule.onNodeWithText("3 · Get a radio").assertDoesNotExist()
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasTestTag("kl-mesh-trademark"))
        assertTrue(y("kl-mesh-country") < y("kl-mesh-section-setup"))
        assertTrue(y("kl-mesh-section-setup") < y("kl-mesh-section-map"))
        assertTrue(y("kl-mesh-section-map") < y("kl-mesh-warning"))
    }

    @Test fun nothing_opens_while_kits_are_coming_soon_and_card_opens_detail() {
        val opened = mutableListOf<String>()
        rule.setContent { KeylineTheme { MeshNetworkScreen(openUrl = { opened += it }, openStore = { opened += it }) } }
        rule.onNodeWithTag("kl-mesh-kit-outdoor-shop").performClick()
        rule.onNodeWithTag("kl-mesh-kit-hiking-shop").performClick()
        assertTrue("no link may open while Coming soon: " + opened, opened.isEmpty())
        rule.onNodeWithTag("kl-mesh-kit-outdoor").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-mesh-kit-detail").assertExists()
        rule.onNodeWithText("Outdoor kit").assertExists()
        rule.onNodeWithTag("kl-mesh-kit-detail-shop").assertTextEquals("Coming soon")
        rule.onNodeWithTag("kl-mesh-kit-detail-shop").performClick()
        assertTrue(opened.isEmpty())
        rule.onNodeWithTag("kl-mesh-kit-back").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-mesh").assertExists()
    }

    @Test fun live_kit_shop_opens_its_kit_page() {
        val live = MeshKits.outdoor.copy(live = true)
        val opened = mutableListOf<String>()
        rule.setContent { KeylineTheme { MeshKitGrid(listOf(live), onOpen = {}, openShop = { opened += it }) } }
        rule.onNodeWithTag("kl-mesh-kit-outdoor-shop").assertTextEquals("Shop")
        rule.onNodeWithTag("kl-mesh-kit-outdoor-shop").performClick()
        assertEquals(listOf("https://archonaerospace.com/shop/kit/outdoor"), opened)
    }
}

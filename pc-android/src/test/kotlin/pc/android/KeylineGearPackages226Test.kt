package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.GearLinks
import pc.android.home.GearPackageCopy
import pc.android.home.GearPackages
import pc.android.home.GearScreen
import pc.android.home.KeylineTheme

/** KeyLine 2.2.6: indoor and outdoor Meshtastic package cards on More > Gear. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineGearPackages226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun allCopy(): List<String> = listOf(
        GearPackageCopy.INDOOR_TITLE, GearPackageCopy.INDOOR_BLURB,
        GearPackageCopy.OUTDOOR_TITLE, GearPackageCopy.OUTDOOR_BLURB,
        GearPackageCopy.EXTRAS, GearPackageCopy.PLACEHOLDER,
        GearPackageCopy.BAND_WARNING, GearPackageCopy.TRADEMARK,
        GearPackageCopy.INDOOR_NODE_TITLE, GearPackageCopy.INDOOR_NODE_DESC,
        GearPackageCopy.INDOOR_USB_TITLE, GearPackageCopy.INDOOR_USB_DESC,
        GearPackageCopy.INDOOR_COAX_TITLE, GearPackageCopy.INDOOR_COAX_DESC,
        GearPackageCopy.INDOOR_PASS_TITLE, GearPackageCopy.INDOOR_PASS_DESC,
        GearPackageCopy.INDOOR_ANTENNA_TITLE, GearPackageCopy.INDOOR_ANTENNA_DESC,
        GearPackageCopy.INDOOR_MOUNT_TITLE, GearPackageCopy.INDOOR_MOUNT_DESC,
        GearPackageCopy.INDOOR_SPARE_COAX_TITLE, GearPackageCopy.INDOOR_SPARE_COAX_DESC,
        GearPackageCopy.INDOOR_PIGTAIL_TITLE, GearPackageCopy.INDOOR_PIGTAIL_DESC,
        GearPackageCopy.INDOOR_SEALANT_TITLE, GearPackageCopy.INDOOR_SEALANT_DESC,
        GearPackageCopy.INDOOR_HARDWARE_TITLE, GearPackageCopy.INDOOR_HARDWARE_DESC,
        GearPackageCopy.OUTDOOR_NODE_TITLE, GearPackageCopy.OUTDOOR_NODE_DESC,
        GearPackageCopy.OUTDOOR_SOLAR_TITLE, GearPackageCopy.OUTDOOR_SOLAR_DESC,
        GearPackageCopy.OUTDOOR_BATTERY_TITLE, GearPackageCopy.OUTDOOR_BATTERY_DESC,
        GearPackageCopy.OUTDOOR_BOX_TITLE, GearPackageCopy.OUTDOOR_BOX_DESC,
        GearPackageCopy.OUTDOOR_ANTENNA_TITLE, GearPackageCopy.OUTDOOR_ANTENNA_DESC,
        GearPackageCopy.OUTDOOR_MOUNT_TITLE, GearPackageCopy.OUTDOOR_MOUNT_DESC,
        GearPackageCopy.OUTDOOR_SPARE_COAX_TITLE, GearPackageCopy.OUTDOOR_SPARE_COAX_DESC,
        GearPackageCopy.OUTDOOR_ADAPTER_TITLE, GearPackageCopy.OUTDOOR_ADAPTER_DESC,
        GearPackageCopy.OUTDOOR_SEALANT_TITLE, GearPackageCopy.OUTDOOR_SEALANT_DESC,
        GearPackageCopy.OUTDOOR_HARDWARE_TITLE, GearPackageCopy.OUTDOOR_HARDWARE_DESC,
    )

    @Test fun catalog_has_indoor_and_outdoor_kits_with_extras_and_no_prices_or_affiliate_claims() {
        assertEquals("https://archonaerospace.com/shop#mesh", GearPackages.STORE_URL)
        assertEquals(2, GearPackages.all.size)
        assertEquals(6, GearPackages.indoor.items.size)
        assertEquals(4, GearPackages.indoor.extras.size)
        assertEquals(6, GearPackages.outdoor.items.size)
        assertEquals(4, GearPackages.outdoor.extras.size)
        assertEquals(
            listOf("indoor-node", "indoor-usb", "indoor-coax", "indoor-pass", "indoor-antenna", "indoor-mount"),
            GearPackages.indoor.items.map { it.id },
        )
        assertEquals(
            listOf("outdoor-node", "outdoor-solar", "outdoor-battery", "outdoor-box", "outdoor-antenna", "outdoor-mount"),
            GearPackages.outdoor.items.map { it.id },
        )
        val joined = allCopy().joinToString("\n")
        assertFalse("no invented prices", Regex("""[$€£]|USD|price|\$\d""", RegexOption.IGNORE_CASE).containsMatchIn(joined))
        val withoutTrademark = allCopy().filter { it != GearPackageCopy.TRADEMARK }.joinToString("\n")
        assertFalse("no affiliate or earn wording", Regex("""affiliat|\bearn\b|commission""", RegexOption.IGNORE_CASE).containsMatchIn(withoutTrademark))
        assertFalse("no completeness claim", joined.contains("Everything you need", ignoreCase = true))
        assertEquals(
            "The main parts for an indoor node, with the antenna run outside.",
            GearPackageCopy.INDOOR_BLURB,
        )
        assertEquals(
            "Use only the LoRa band allowed in your country, and ground outdoor antennas against lightning.",
            GearPackageCopy.BAND_WARNING,
        )
        assertEquals(
            "RAK, WisBlock and WisMesh are RAKwireless trademarks. Not affiliated.",
            GearPackageCopy.TRADEMARK,
        )
    }

    @Test fun gear_list_shows_packages_above_existing_shop_and_opens_mesh_store_only_on_package_shop_tap() {
        val opened = mutableListOf<String>()
        rule.setContent { KeylineTheme { GearScreen(openUrl = { opened += it }) } }
        assertTrue(opened.isEmpty())
        rule.onNodeWithTag("kl-gear-package-indoor").assertIsDisplayed()
        rule.onNodeWithTag("kl-gear-package-outdoor").assertIsDisplayed()
        rule.onNodeWithText(GearPackageCopy.INDOOR_TITLE).assertIsDisplayed()
        rule.onNodeWithText(GearPackageCopy.OUTDOOR_TITLE).assertIsDisplayed()
        rule.onNodeWithText("Travel safe").assertIsDisplayed()
        rule.onNodeWithTag("kl-gear-shop").assertIsDisplayed()
        rule.onNodeWithTag("kl-gear-package-indoor-shop").performClick()
        assertEquals(listOf(GearPackages.STORE_URL), opened)
        rule.onNodeWithTag("kl-gear-package-detail").assertDoesNotExist()
        opened.clear()
        rule.onNodeWithTag("kl-gear-package-outdoor-shop").performClick()
        assertEquals(listOf(GearPackages.STORE_URL), opened)
        opened.clear()
        rule.onNodeWithTag("kl-gear-shop").performClick()
        assertEquals(listOf(GearLinks.GEAR_STORE_URL), opened)
        rule.onNodeWithTag("kl-gear-shop-travel_router").assertDoesNotExist()
    }

    @Test fun indoor_card_opens_detail_with_each_item_image_label_and_extras() {
        val opened = mutableListOf<String>()
        rule.setContent { KeylineTheme { GearScreen(openUrl = { opened += it }) } }
        rule.onNodeWithTag("kl-gear-package-indoor").performClick()
        rule.onNodeWithTag("kl-gear-package-detail").assertExists()
        assertTrue("nothing may open on its own", opened.isEmpty())
        rule.onNodeWithText(GearPackageCopy.BAND_WARNING).assertExists()
        GearPackages.indoor.items.forEach { item ->
            rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
                androidx.compose.ui.test.hasTestTag("kl-gear-package-item-${item.id}"),
            )
            rule.onNodeWithTag("kl-gear-package-item-${item.id}").assertExists()
            rule.onNodeWithText(item.title).assertExists()
            rule.onNodeWithText(item.description).assertExists()
        }
        rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("kl-gear-package-extras"),
        )
        rule.onNodeWithText(GearPackageCopy.EXTRAS).assertExists()
        GearPackages.indoor.extras.forEach { item ->
            rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
                androidx.compose.ui.test.hasTestTag("kl-gear-package-item-${item.id}"),
            )
            rule.onNodeWithTag("kl-gear-package-item-${item.id}").assertExists()
            rule.onNodeWithText(item.title).assertExists()
        }
        val lastExtra = GearPackages.indoor.extras.last()
        rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("kl-gear-package-item-${lastExtra.id}"),
        )
        rule.onNodeWithTag("kl-gear-package-item-${lastExtra.id}", useUnmergedTree = true)
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText(GearPackageCopy.PLACEHOLDER)))
        rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("kl-gear-package-detail-shop"),
        )
        rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("kl-gear-package-trademark"),
        )
        rule.onNodeWithText(GearPackageCopy.TRADEMARK).assertExists()
        rule.onNodeWithTag("kl-gear-package-detail-shop").performClick()
        assertEquals(listOf(GearPackages.STORE_URL), opened)
        rule.onNodeWithTag("kl-gear-package-back").performClick()
        rule.onNodeWithTag("kl-gear-package-detail").assertDoesNotExist()
        rule.onNodeWithTag("kl-gear-package-indoor").assertIsDisplayed()
    }

    @Test fun outdoor_card_opens_detail_with_each_item_and_extras() {
        rule.setContent { KeylineTheme { GearScreen(openUrl = {}) } }
        rule.onNodeWithTag("kl-gear-package-outdoor").performClick()
        rule.onNodeWithTag("kl-gear-package-detail").assertExists()
        rule.onNodeWithText(GearPackageCopy.BAND_WARNING).assertExists()
        GearPackages.outdoor.items.forEach { item ->
            rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
                androidx.compose.ui.test.hasTestTag("kl-gear-package-item-${item.id}"),
            )
            rule.onNodeWithTag("kl-gear-package-item-${item.id}").assertExists()
            rule.onNodeWithText(item.title).assertExists()
        }
        rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("kl-gear-package-extras"),
        )
        GearPackages.outdoor.extras.forEach { item ->
            rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
                androidx.compose.ui.test.hasTestTag("kl-gear-package-item-${item.id}"),
            )
            rule.onNodeWithTag("kl-gear-package-item-${item.id}").assertExists()
        }
        rule.onNodeWithText(GearPackageCopy.EXTRAS).assertExists()
        rule.onNodeWithTag("kl-gear-package-detail-list").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("kl-gear-package-trademark"),
        )
        rule.onNodeWithText(GearPackageCopy.TRADEMARK).assertExists()
    }
}

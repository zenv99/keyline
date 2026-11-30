package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

/** KeyLine 2.2.6: Mesh tab order (setup, live map, then the rest) and removal of the offline-privacy line. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineMesh226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Exact text removed from the Mesh screen (t989u). Kept here so the deletion stays tested. */
    private val removedPrivacyLine =
        "Nothing on this screen goes online. The live map and the buy links open in your browser only when you tap them."

    private fun showMesh() {
        rule.setContent { KeylineTheme { MeshNetworkScreen(openUrl = {}) } }
        rule.waitForIdle()
    }

    private fun y(tag: String): Float =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    /** Scroll so [lower] is composed, then require [upper] to sit above it in the same frame. */
    private fun assertAbove(upper: String, lower: String) {
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasTestTag(lower))
        rule.waitForIdle()
        val uy = y(upper)
        val ly = y(lower)
        assertTrue("$upper (y=$uy) should be above $lower (y=$ly)", uy < ly)
    }

    @Test fun mesh_order_is_setup_then_live_map_then_rest() {
        showMesh()
        // First paint: setup is at the top, live map directly under it.
        rule.onNodeWithText("1 · Set it up in 5 minutes").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-section-setup").assertIsDisplayed()
        rule.onNodeWithTag("kl-setup-step-1").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-map").assertIsDisplayed()
        val firstSetup = y("kl-mesh-section-setup")
        val firstMap = y("kl-mesh-map")
        assertTrue("setup should sit above the live map ($firstSetup, $firstMap)", firstSetup < firstMap)
        if (rule.onAllNodesWithTag("kl-mesh-section-intro").fetchSemanticsNodes().isNotEmpty()) {
            val firstIntro = y("kl-mesh-section-intro")
            assertTrue("live map should sit above the rest ($firstMap, $firstIntro)", firstMap < firstIntro)
        }

        // Adjacent pairs, measured in one frame each, in screen order.
        assertAbove("kl-mesh-section-setup", "kl-mesh-setup")
        assertAbove("kl-mesh-setup", "kl-mesh-map")
        assertAbove("kl-mesh-map", "kl-mesh-section-intro")
        assertAbove("kl-mesh-section-intro", "kl-mesh-country")
        assertAbove("kl-mesh-country", "kl-mesh-shop")
        assertAbove("kl-mesh-shop", "kl-mesh-warning")
        assertAbove("kl-mesh-warning", "kl-mesh-trademark")

        // Display-order numbering (t995u): setup is 1, country is 2, radio is 3.
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasText("2 · Your country"))
        rule.waitForIdle()
        rule.onNodeWithText("2 · Your country").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasText("3 · Get a radio"))
        rule.waitForIdle()
        rule.onNodeWithText("3 · Get a radio").assertIsDisplayed()
        rule.onNodeWithText("3 · Set it up in 5 minutes").assertDoesNotExist()
        rule.onNodeWithText("1 · Your country").assertDoesNotExist()
        rule.onNodeWithText("2 · Get a radio").assertDoesNotExist()
    }

    @Test fun mesh_screen_does_not_show_removed_privacy_line() {
        showMesh()
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasTestTag("kl-mesh-trademark"))
        rule.waitForIdle()
        rule.onNodeWithText(removedPrivacyLine).assertDoesNotExist()
        rule.onNodeWithText("Nothing on this screen goes online", substring = true).assertDoesNotExist()
        rule.onNodeWithText("tap them", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-mesh-trademark").assertExists()
        rule.onNodeWithTag("kl-mesh-warning").assertExists()
    }
}

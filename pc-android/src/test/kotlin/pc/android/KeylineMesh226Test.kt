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

    @Test fun mesh_order_is_kits_then_country_then_setup_then_live_map() {
        // 2.2.12 draft: setup kits first (owner: organize mesh, open the store to products). Replaces the 2.2.6 order.
        showMesh()
        rule.onNodeWithTag("kl-mesh-section-kits").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-kit-outdoor").assertIsDisplayed()

        assertAbove("kl-mesh-section-kits", "kl-mesh-country")
        assertAbove("kl-mesh-country", "kl-mesh-section-setup")
        assertAbove("kl-mesh-section-setup", "kl-mesh-setup")
        assertAbove("kl-mesh-setup", "kl-mesh-section-map")
        assertAbove("kl-mesh-section-map", "kl-mesh-warning")
        assertAbove("kl-mesh-warning", "kl-mesh-trademark")

        // Numbered headers (1 · 2 · 3) and the single "Get a radio" Shop button are gone; kits replace them.
        rule.onNodeWithText(" · ", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-mesh-shop").assertDoesNotExist()
        rule.onNodeWithTag("kl-mesh-section-intro").assertDoesNotExist()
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

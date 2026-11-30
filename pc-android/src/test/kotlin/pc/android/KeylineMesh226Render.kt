package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.HomeTab
import pc.android.home.KeylineHomeScreen
import pc.android.home.KeylineTheme
import pc.android.home.MeshNetworkScreen
import pc.android.home.MoreSection
import pc.android.ui.PcTheme
import java.io.File

/**
 * RENDER-only screenshot of More > Mesh after the 2.2.6 reorder (setup, live map, then the rest)
 * and the removal of the "Nothing on this screen goes online" line.
 * Written when PC_SCREENSHOT_DIR is set. Not a device screenshot.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineMesh226Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun mesh_tab_setup_then_live_map() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var tab by remember { mutableStateOf(HomeTab.CONTACTS) }
                        var q by remember { mutableStateOf("") }
                        KeylineHomeScreen(
                            KeylineSamples.me, tab, { tab = it }, q, { q = it },
                            onProfile = {}, onNewAction = {},
                            chats = {}, calls = {}, numbers = {}, contacts = {}, settings = {},
                            mesh = { MeshNetworkScreen(openUrl = {}) },
                            initialMoreSection = MoreSection.MESH,
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("kl-mesh").assertExists()
        rule.onNodeWithText("1 · Set it up in 5 minutes").assertExists()
        rule.onNodeWithTag("kl-mesh-section-setup").assertExists()
        capture("226-mesh-reorder")
        // Lower headers are below the first paint; capture them so the numbers can be checked.
        rule.onNodeWithTag("kl-mesh").performScrollToNode(hasText("3 · Get a radio"))
        rule.waitForIdle()
        rule.onNodeWithText("2 · Your country").assertExists()
        rule.onNodeWithText("3 · Get a radio").assertExists()
        capture("226-mesh-renumber-lower")
    }
}

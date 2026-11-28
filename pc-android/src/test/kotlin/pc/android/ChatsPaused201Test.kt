package pc.android

import android.graphics.Bitmap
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
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

/** KeyLine 2.0.1: "Chats are paused, tap to turn on" on the chat list while the engine is not running. Fictional sample names. */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ChatsPaused201Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun bar_shows_taps_and_clears() {
        var paused by mutableStateOf(true)
        var taps = 0
        rule.setContent { KeylineTheme { ChatRowsList(KeylineSamples.chats, "", {}, chatsPaused = paused, onTurnOnChats = { taps++; paused = false }) } }
        rule.onNodeWithText("Chats are paused, tap to turn on").assertIsDisplayed()
        rule.onNodeWithTag("kl-chats-paused-button").assertHasClickAction()
        System.getenv("PC_SCREENSHOT_DIR")?.let { dir ->
            rule.waitForIdle()
            val v = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
            File(dir).mkdirs(); File(dir, "2.0.1-chats-paused-bar-RENDER-not-device.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        rule.onNodeWithTag("kl-chats-paused-button").performClick()
        rule.waitForIdle()
        assertEquals(1, taps)
        rule.onAllNodesWithText("Chats are paused, tap to turn on").assertCountEquals(0)
    }

    @Test fun no_bar_while_running() {
        rule.setContent { KeylineTheme { ChatRowsList(KeylineSamples.chats, "", {}) } }
        rule.onAllNodesWithTag("kl-chats-paused").assertCountEquals(0)
    }
}

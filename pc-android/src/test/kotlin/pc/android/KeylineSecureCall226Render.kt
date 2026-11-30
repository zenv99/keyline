package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import pc.android.home.CallDir
import pc.android.home.CallRoute
import pc.android.home.CallRowUi
import pc.android.home.CallsTab
import pc.android.home.ContactUi
import pc.android.home.HomeTab
import pc.android.home.KeylineHomeScreen
import pc.android.home.KeylineTheme
import pc.android.home.SECURE_CALL_LABEL
import pc.android.ui.PcTheme
import pc.security.BadgeState
import java.io.File

/** RENDER-only screenshot of Calls with the Secure call label and no (i). Written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineSecureCall226Render {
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

    @Test fun calls_tab_secure_call_no_info_ava_sam() {
        val recent = listOf(
            CallRowUi("c1", 1, "Ava", "Today 09:05 · 4:12", CallDir.OUT, false, BadgeState.SECURE, CallRoute.TOR),
            CallRowUi("c2", 2, "Sam", "Yesterday 18:02 · 2:03", CallDir.IN, true, BadgeState.SECURE, CallRoute.TOR),
        )
        val people = listOf(ContactUi(1, "Ava"), ContactUi(2, "Sam"))
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var tab by remember { mutableStateOf(HomeTab.CALLS) }
                        var q by remember { mutableStateOf("") }
                        KeylineHomeScreen(
                            KeylineSamples.me, tab, { tab = it }, q, { q = it },
                            onProfile = {}, onNewAction = {},
                            chats = {}, 
                            calls = { query -> CallsTab(recent, people, query) { _, _ -> } },
                            numbers = {},
                            contacts = {},
                            settings = {},
                        )
                    }
                }
            }
        }
        rule.onAllNodesWithTag("kl-secure-call", useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithText(SECURE_CALL_LABEL, useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithText("(i)", substring = true, useUnmergedTree = true).assertCountEquals(0)
        // Ava and Sam each appear twice: Recent call rows and the Contacts section under Calls.
        rule.onAllNodesWithText("Ava", useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithText("Sam", useUnmergedTree = true).onFirst().assertExists()
        capture("226-secure-call-no-info")
    }
}

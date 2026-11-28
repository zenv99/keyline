package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

/**
 * SIMULATED Robolectric renders of More > A+ Social. Not a device screenshot.
 * Run only when PC_SCREENSHOT_DIR is set. Demo names are Ava and Sam only.
 * Label every file RENDER-not-device and UNTESTED.
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotRendersAplusSocial {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private val me = MeUi("Ava", "ID +0 0000 0000 0000 0001", "+0 0000 0000 0000 0001", "https://keyline.tech/i/example-only")
    private val people = listOf(ContactUi(1, "Ava"), ContactUi(2, "Sam"))

    @Composable
    private fun MoreHome(section: MoreSection) {
        KeylineTheme {
            var tab by remember { mutableStateOf(HomeTab.CONTACTS) }
            var q by remember { mutableStateOf("") }
            KeylineHomeScreen(
                me, tab, { tab = it }, q, { q = it },
                onProfile = {}, onNewAction = {},
                chats = {}, calls = {}, numbers = {},
                contacts = { query -> ContactsTab(people, query) },
                settings = {},
                mesh = { MeshNetworkScreen(openUrl = {}) },
                gear = { open -> GearScreen(openUrl = {}, onOpenMesh = open) },
                initialMoreSection = section,
                showGetANumber = false,
            )
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent { content() }
        rule.mainClock.advanceTimeBy(3000)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun more_contacts() = shot("more-aplus-contacts-RENDER-not-device-UNTESTED") { MoreHome(MoreSection.CONTACTS) }
    @Test fun more_aplus() = shot("more-aplus-aplus-RENDER-not-device-UNTESTED") { MoreHome(MoreSection.APLUS) }
}

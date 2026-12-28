package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.ui.PcTheme
import java.io.File

/** RENDER-only: Settings menu and the pages that received the former All settings options. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineAllSettingsDispersedRender {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val ava = KeylineSamples.settings.copy(displayName = "Ava", handle = "ID +0 1111 2222 3333 4444")

    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val shown = androidx.compose.runtime.mutableStateOf<SettingsPage?>(null)
    private var started = false

    private fun back() = rule.onNodeWithTag("kl-set-page-back").performClick()

    private fun show(page: SettingsPage?) {
        if (!started) {
        started = true
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme { Box(Modifier.fillMaxSize()) { KeylineSettingsTab(ava, SettingsActions(onPermanentLink = {}, onSendFeedback = {}), paged = true) } }
                }
            }
        }
        }
        if (page != null) rule.onNodeWithTag(page.tag).performScrollTo().performClick()
    }

    @Test fun render_settings_pages() {
        Assume.assumeTrue(out != null)
        show(null); capture("settings-menu")
        show(SettingsPage.CHATS); capture("settings-chats"); back()
        show(SettingsPage.NOTIFICATIONS); capture("settings-notifications"); back()
        show(SettingsPage.BACKUP); capture("settings-backup-transfer"); back()
        show(SettingsPage.HELP); rule.onNodeWithTag("kl-set-shutdown").performScrollTo(); capture("settings-help-about")
    }
}

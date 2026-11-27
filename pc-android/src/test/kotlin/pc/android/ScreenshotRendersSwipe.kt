package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
 * SIMULATED Robolectric renders of home-list swipe actions. Not a device or emulator screenshot.
 * Run only when PC_SCREENSHOT_DIR is set. Fictional names: Ava and Sam only.
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotRendersSwipe {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private val me = MeUi("Ava", "ID +0 0000 0000 0000 0000", "+0 0000 0000 0000 0000", null)
    private val ava = ChatRowUi("1", "Ava", "On my way", "09:12", unread = 1)
    private val sam = ChatRowUi("2", "Sam", "See you at 8", "08:57")

    @Composable
    private fun Home(reveal: SwipeToDismissBoxValue? = null, confirm: Boolean = false) {
        Box(Modifier.fillMaxSize()) {
            KeylineHomeScreen(
                me, HomeTab.CHATS, {}, "", {}, {}, {},
                unreadChats = 1,
                chats = {
                    androidx.compose.foundation.layout.Column {
                        if (reveal != null) ChatRowSwipeReveal(ava, reveal) else ChatRow(ava, {})
                        ChatRow(sam, {})
                    }
                },
                calls = {}, numbers = {}, contacts = {}, settings = {},
            )
            if (confirm) {
                // In-layout stand-in: Material AlertDialog renders in a separate window that
                // decorView.draw() cannot capture. Production uses the existing Delete contact /
                // Delete chat AlertManager dialogs (same copy and API path).
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).padding(28.dp), contentAlignment = Alignment.Center) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface).padding(20.dp)) {
                        Text("Delete chat?", color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                        Text("Delete Ava?", color = KeylineColors.Muted, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                            Text("Cancel", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(12.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Delete", color = KeylineColors.Red, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(12.dp))
                        }
                    }
                }
            }
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent { KeylineTheme { content() } }
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun swipe_01_home_list() = shot("1.1.0-swipe-01-home-SIMULATED") { Home() }
    @Test fun swipe_02_delete_reveal() = shot("1.1.0-swipe-02-delete-reveal-SIMULATED") { Home(reveal = SwipeToDismissBoxValue.EndToStart) }
    @Test fun swipe_03_reply_reveal() = shot("1.1.0-swipe-03-reply-reveal-SIMULATED") { Home(reveal = SwipeToDismissBoxValue.StartToEnd) }
    @Test fun swipe_04_delete_confirm() = shot("1.1.0-swipe-04-delete-confirm-SIMULATED") { Home(confirm = true) }
}

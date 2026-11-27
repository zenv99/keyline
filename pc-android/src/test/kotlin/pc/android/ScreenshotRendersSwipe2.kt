package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

/**
 * SIMULATED Robolectric renders of in-chat swipe-to-reply and home long-press menus.
 * Not a device or emulator screenshot. Run only when PC_SCREENSHOT_DIR is set.
 * Fictional names: Ava and Sam only.
 *
 * The mid-drag and quoted-composer frames are in-layout stand-ins of the upstream
 * ChatView / ContextItemView (same reply path). The long-press menu is an in-layout
 * stand-in: production uses DefaultDropdownMenu + ContactMenuItems (and the other
 * existing list menus), which render in a popup window that decorView.draw() cannot capture.
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotRendersSwipe2 {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private val me = MeUi("Ava", "ID +0 0000 0000 0000 0000", "+0 0000 0000 0000 0000", null)
    private val ava = ChatRowUi("1", "Ava", "On my way", "09:12", unread = 1)
    private val sam = ChatRowUi("2", "Sam", "See you at 8", "08:57")

    @Composable
    private fun SimulatedBadge() {
        Text(
            "SIMULATED · UNTESTED on device",
            color = KeylineColors.Amber,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .background(KeylineColors.SurfaceHigh)
                .padding(horizontal = 16.dp, vertical = 6.dp)
        )
    }

    @Composable
    private fun ChatHeader(title: String) {
        Row(
            Modifier.fillMaxWidth().background(KeylineColors.Surface).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.ArrowBack, null, tint = KeylineColors.Text, modifier = Modifier.size(22.dp).padding(start = 4.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(36.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                Text(title.take(1), color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(10.dp))
            Text(title, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        }
    }

    @Composable
    private fun IncomingBubble(text: String, modifier: Modifier = Modifier) {
        Box(
            modifier
                .clip(RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp))
                .background(KeylineColors.SurfaceHigh)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(text, color = KeylineColors.Text, fontSize = 16.sp)
        }
    }

    @Composable
    private fun ChatMidDrag() {
        Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian)) {
            SimulatedBadge()
            ChatHeader("Ava")
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp)) {
                Icon(
                    KeylineIcons.Reply,
                    contentDescription = "Reply",
                    tint = KeylineColors.Accent,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, top = 10.dp)
                        .size(22.dp)
                        .alpha(1f)
                )
                IncomingBubble(
                    "On my way",
                    Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 42.dp)
                        .padding(start = 12.dp)
                )
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 24.dp)) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp))
                            .background(KeylineColors.Accent.copy(alpha = 0.18f))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text("See you at 8", color = KeylineColors.Text, fontSize = 16.sp)
                    }
                }
            }
        }
    }

    @Composable
    private fun ChatQuotedComposer() {
        Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian)) {
            SimulatedBadge()
            ChatHeader("Ava")
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp, start = 16.dp, end = 16.dp)) {
                IncomingBubble("On my way")
                Box(Modifier.align(Alignment.BottomEnd).padding(bottom = 8.dp)) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp))
                            .background(KeylineColors.Accent.copy(alpha = 0.18f))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text("See you at 8", color = KeylineColors.Text, fontSize = 16.sp)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().background(KeylineColors.Surface)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(KeylineIcons.Reply, contentDescription = null, tint = KeylineColors.Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Ava", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("On my way", color = KeylineColors.Muted, fontSize = 14.sp, maxLines = 1)
                    }
                    Icon(Icons.Default.Close, contentDescription = "Cancel reply", tint = KeylineColors.Muted, modifier = Modifier.size(18.dp))
                }
                Box(
                    Modifier
                        .padding(start = 12.dp, end = 12.dp, bottom = 16.dp, top = 4.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(KeylineColors.SurfaceHigh)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text("Message", color = KeylineColors.Dim, fontSize = 16.sp)
                }
            }
        }
    }

    @Composable
    private fun HomeLongPress() {
        Box(Modifier.fillMaxSize()) {
            KeylineHomeScreen(
                me, HomeTab.CHATS, {}, "", {}, {}, {},
                unreadChats = 1,
                chats = {
                    Column {
                        Box {
                            ChatRow(ava, {})
                            Column(
                                Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 16.dp, top = 8.dp)
                                    .width(220.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(KeylineColors.Surface)
                                    .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp))
                                    .padding(vertical = 6.dp)
                            ) {
                                MenuLine("Mute", KeylineColors.Text)
                                MenuLine("Favorite", KeylineColors.Text)
                                MenuLine("Mark read", KeylineColors.Text)
                                MenuLine("Clear", KeylineColors.Amber)
                                MenuLine("Delete", KeylineColors.Red)
                            }
                        }
                        ChatRow(sam, {})
                    }
                },
                calls = {}, numbers = {}, contacts = {}, settings = {},
            )
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) { SimulatedBadge() }
        }
    }

    @Composable
    private fun MenuLine(label: String, color: Color) {
        Text(label, color = color, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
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

    @Test fun swipe2_01_message_reply_mid_drag() = shot("1.1.0-swipe2-01-message-reply-mid-drag-SIMULATED") { ChatMidDrag() }
    @Test fun swipe2_02_quoted_composer() = shot("1.1.0-swipe2-02-quoted-composer-SIMULATED") { ChatQuotedComposer() }
    @Test fun swipe2_03_long_press_menu() = shot("1.1.0-swipe2-03-long-press-menu-SIMULATED") { HomeLongPress() }
}

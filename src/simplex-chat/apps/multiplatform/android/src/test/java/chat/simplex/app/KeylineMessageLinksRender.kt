package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.SimplexLinkMode
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.ui.theme.appColors
import chat.simplex.common.views.chat.item.MarkdownText
import chat.simplex.common.views.chat.item.MessageTextLinks
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * RENDER of clickable message links and the long-press Open link / Copy link menu.
 * UNTESTED on a device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineMessageLinksRender {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) {
      Column(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() }
    } }
    repeat(16) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(120)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Composable
  private fun Banner() {
    Text(
      "RENDER · message links · UNTESTED on a device",
      color = Color(0xFFECF2FF), fontSize = 13.sp, fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(12.dp)
    )
  }

  @Composable
  private fun MenuRow(label: String) {
    Text(label, color = MaterialTheme.colors.onSurface, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
  }

  @Composable
  private fun Bubble(mine: Boolean, name: String, text: String) {
    val ft = MessageTextLinks.enrich(text, null)
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
      horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
      Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = Modifier.widthIn(max = 300.dp)) {
        Text(name, color = MaterialTheme.colors.secondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
        Box(
          Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (mine) MaterialTheme.appColors.sentMessage else MaterialTheme.appColors.receivedMessage)
            .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
          MarkdownText(text, ft, toggleSecrets = false, linkMode = SimplexLinkMode.DESCRIPTION)
        }
      }
    }
  }

  @Test fun chat_with_links() = shot("links-chat-RENDER") {
    Banner()
    Text("Ava", color = Color(0xFF9AA0A6), fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    Bubble(mine = false, name = "Ava", text = "See https://keyline.tech")
    Bubble(mine = true, name = "Sam", text = "and archonaerospace.com/software")
  }

  @Test fun long_press_menu() = shot("links-menu-RENDER") {
    Banner()
    Text("Long-press on Sam's message", color = Color(0xFF9AA0A6), fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    Bubble(mine = true, name = "Sam", text = "and archonaerospace.com/software")
    Column(
      Modifier
        .padding(start = 80.dp, top = 8.dp, end = 16.dp)
        .width(260.dp)
        .clip(RoundedCornerShape(25.dp))
        .background(MaterialTheme.colors.surface)
        .padding(vertical = 4.dp)
    ) {
      MenuRow("Open link")
      MenuRow("Copy link")
      MenuRow("Copy")
    }
  }

  @Test fun open_confirmation() = shot("links-confirm-RENDER") {
    Banner()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Column(
        Modifier
          .padding(24.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(MaterialTheme.colors.surface)
          .padding(20.dp)
          .widthIn(max = 340.dp)
      ) {
        Text("Open web link?", color = MaterialTheme.colors.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        Text("https://archonaerospace.com/software", color = MaterialTheme.colors.onSurface, fontSize = 15.sp)
        Spacer(Modifier.height(16.dp))
        Text("Open", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary, fontSize = 16.sp)
        Spacer(Modifier.height(12.dp))
        Text("Cancel", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary, fontSize = 16.sp)
      }
    }
  }
}

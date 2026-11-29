package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.item.ViewOnceMediaPlaceholder
import chat.simplex.res.MR
import dev.icerock.moko.resources.compose.painterResource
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

/** View-once placeholder and Starred messages row. RENDER/UNTESTED. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline224FeaturesRender {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) {
      Column(Modifier.fillMaxSize().background(Color(0xFF0B0E14))) { content() }
    } }
    repeat(16) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(120)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun view_once_placeholder() {
    shot("2.2.4-view-once-placeholder-RENDER") {
      Text("RENDER · View once · unopened received photo · UNTESTED on device",
        color = Color(0xFFECF2FF), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(12.dp))
      Text("Sam sent a photo", color = Color(0xFF9AA0A6), fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
      Box(Modifier.padding(16.dp)) { ViewOnceMediaPlaceholder(smallView = false) {} }
    }
  }

  @Test fun starred_row() {
    shot("2.2.4-starred-messages-row-RENDER") {
      Text("RENDER · Ava contact info · Starred messages row · UNTESTED on device",
        color = Color(0xFFECF2FF), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(12.dp))
      Row(
        Modifier.fillMaxWidth().padding(16.dp).background(Color(0xFF141923)).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("★", color = Color(0xFF9AA0A6), fontSize = 20.sp)
        Text("Starred messages", Modifier.padding(start = 8.dp).weight(1f), color = Color(0xFFECF2FF), fontSize = 16.sp)
        Text("3", color = Color(0xFF9AA0A6), fontSize = 16.sp)
      }
    }
  }
}

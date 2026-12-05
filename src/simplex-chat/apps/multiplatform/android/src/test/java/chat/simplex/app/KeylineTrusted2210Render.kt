package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.Chat
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.call.KeylineTrustedChipContent
import chat.simplex.common.views.chat.KeylineTrusted
import chat.simplex.common.views.chat.KeylineTrustedCopy
import chat.simplex.common.views.chat.KeylineTrustedRow
import chat.simplex.common.views.helpers.AlertManager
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

/** KeyLine 2.2.10 Trusted switch: contact profile row, call-screen chip, one-time explainer. RENDER, not a device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineTrusted2210Render {
  private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR") ?: System.getenv("PC_SCREENSHOT_DIR"))?.let { File(it).apply { mkdirs() } }
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun idle() = repeat(12) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }

  @Test fun trusted_toggles() {
    Assume.assumeTrue(out != null)
    val f = File.createTempFile("kltr", ".v1").also { it.delete() }
    KeylineTrusted.resetForTest(f)
    val chat = Chat.sampleData
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colors.background).padding(top = 24.dp)) {
          Text("Contact profile", color = MaterialTheme.colors.secondary, modifier = Modifier.padding(16.dp))
          KeylineTrustedRow(chat)
          Spacer(Modifier.height(40.dp))
          Text("Call screen", color = MaterialTheme.colors.secondary, modifier = Modifier.padding(16.dp))
          Box(Modifier.fillMaxWidth().background(Color(0xFF0B0F17)).padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
            Row { KeylineTrustedChipContent(false) {}; Spacer(Modifier.width(24.dp)); KeylineTrustedChipContent(true) {} }
          }
        }
      }
    }
    idle()
    snap(act, "2.2.10-trusted-01-off-RENDER-not-device")
    KeylineTrusted.setTrusted(chat.id, true)
    idle()
    snap(act, "2.2.10-trusted-02-on-RENDER-not-device")
  }

  @Test fun explainer_dialog() {
    Assume.assumeTrue(out != null)
    val mgr = AlertManager.shared
    mgr.hideAllAlerts()
    mgr.showAlertMsg(title = KeylineTrustedCopy.LABEL, text = KeylineTrustedCopy.EXPLAINER, confirmText = "OK")
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) { Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { mgr.showInView() } } }
    for (i in 0 until 40) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)); if (org.robolectric.shadows.ShadowDialog.getLatestDialog() != null) break }
    idle()
    val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog() ?: error("no dialog")
    val base = act.window.decorView
    val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    base.draw(c); c.drawColor(0x99000000.toInt())
    val dv = dlg.window!!.decorView
    if (dv.width == 0) { dv.measure(android.view.View.MeasureSpec.makeMeasureSpec(base.width * 9 / 10, android.view.View.MeasureSpec.AT_MOST),
      android.view.View.MeasureSpec.makeMeasureSpec(base.height, android.view.View.MeasureSpec.AT_MOST)); dv.layout(0, 0, dv.measuredWidth, dv.measuredHeight) }
    c.save(); c.translate((base.width - dv.width) / 2f, (base.height - dv.height) / 2f); dv.draw(c); c.restore()
    File(out, "2.2.10-trusted-03-explainer-RENDER-not-device.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    dlg.dismiss(); mgr.hideAllAlerts()
  }

  private fun snap(act: ComponentActivity, name: String) {
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}

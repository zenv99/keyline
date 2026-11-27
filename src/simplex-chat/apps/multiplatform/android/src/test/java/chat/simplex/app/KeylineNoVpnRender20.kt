package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.call.KeylineNoVpnPrompt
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

/** KeyLine 2.0: the real no-VPN dialog (AlertManager, upstream alert style) and its Learn more text. RENDER, not a device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineNoVpnRender20 {
  private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR") ?: System.getenv("PC_SCREENSHOT_DIR"))?.let { File(it).apply { mkdirs() } }
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun render(name: String, mgr: AlertManager = AlertManager.shared, open: () -> Unit) {
    Assume.assumeTrue(out != null)
    mgr.hideAllAlerts()
    open()
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) { Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { mgr.showInView() } } }
    for (i in 0 until 40) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)); if (org.robolectric.shadows.ShadowDialog.getLatestDialog() != null) break }
    repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog() ?: error("no dialog")
    val base = act.window.decorView
    val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    base.draw(c); c.drawColor(0x99000000.toInt())
    val dv = dlg.window!!.decorView
    if (dv.width == 0) { dv.measure(android.view.View.MeasureSpec.makeMeasureSpec(base.width * 9 / 10, android.view.View.MeasureSpec.AT_MOST),
      android.view.View.MeasureSpec.makeMeasureSpec(base.height, android.view.View.MeasureSpec.AT_MOST)); dv.layout(0, 0, dv.measuredWidth, dv.measuredHeight) }
    c.save(); c.translate((base.width - dv.width) / 2f, (base.height - dv.height) / 2f); dv.draw(c); c.restore()
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    dlg.dismiss(); mgr.hideAllAlerts()
  }

  @Test fun no_vpn_dialog() = render("2.0-23-no-vpn-dialog-RENDER-not-device") { KeylineNoVpnPrompt.show() }

  // KeyLine 2.0 (14.1 option 3): join a public group by link (the real ConnectPlan path), fictional "Ava's book club"
  @Test fun join_public_group_confirm() = render("2.0-24-join-public-group-confirm-RENDER-not-device", AlertManager.privacySensitive) {
    chat.simplex.common.views.newchat.showPrepareGroupAlert(null,
      chat.simplex.common.model.CreatedConnLink("https://keyline.tech/g#demo", null),
      chat.simplex.common.model.GroupShortLinkInfo(direct = false, groupRelays = listOf("relay.example")),
      chat.simplex.common.model.GroupShortLinkData(chat.simplex.common.model.GroupProfile.sampleData.copy(displayName = "Ava's book club", fullName = "")),
      close = null, cleanup = null)
  }
}

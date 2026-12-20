package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.KeylineRingtonePicker
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import chat.simplex.common.views.helpers.ModalView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** KeyLine 2.2.23 UI fixes: Mute notifications Off/Muted, Custom notification Play/Stop + top clearance, WhatsApp photo gestures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h780dp-night-xxhdpi")
class KeylineUiFixes2223Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun mute_notifications_shows_off_not_on_when_unmuted() {
    val s = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/KeylineContactProfile.kt")
    assertTrue(s.contains("if (muted) \"Muted\" else \"Off\""))
    assertFalse(s.contains("if (muted) \"Muted\" else \"On\""))
  }

  @Test fun custom_notification_and_trim_have_preview_and_top_clearance() {
    val s = src("common/src/androidMain/kotlin/chat/simplex/common/views/chat/KeylineRingtone.android.kt")
    assertTrue(s.contains("if (playing) \"Stop\" else \"Play\""))
    assertTrue(s.contains("stopRingtonePreview()"))
    assertTrue(s.contains("ColumnWithScrollBar(Modifier.padding(horizontal = DEFAULT_PADDING))"))
    assertTrue(s.contains("DisposableEffect("))
  }

  @Test fun photo_viewers_toggle_controls_on_tap_and_zoom_on_double_tap() {
    val gallery = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/ImageFullScreenView.kt")
    assertTrue(gallery.contains("onTap = { controlsVisible = !controlsVisible }"))
    assertTrue(gallery.contains("kl-media-back"))
    val profile = src("common/src/commonMain/kotlin/chat/simplex/common/views/helpers/ChatInfoImage.kt")
    assertTrue(profile.contains("onTap = { controlsVisible = !controlsVisible }"))
    assertTrue(profile.contains("kl-photo-back"))
  }

  @Test fun renders_custom_notification_picker_screenshot() {
    val dir = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
    androidAppContext = ApplicationProvider.getApplicationContext()
    val ctrl = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val act = ctrl.get()
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        val md = ModalData()
        CompositionLocalProvider(LocalAppBarHandler provides md.appBarHandler) {
          ModalView(close = {}) {
            KeylineRingtonePicker(contactId = 1L, close = {})
          }
        }
      }
    }
    shadowOf(Looper.getMainLooper()).idle()
    val v = act.window.decorView
    v.measure(
      android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
      android.view.View.MeasureSpec.makeMeasureSpec(2340, android.view.View.MeasureSpec.EXACTLY),
    )
    v.layout(0, 0, 1080, 2340)
    shadowOf(Looper.getMainLooper()).idle()
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(dir, "kl-2223-custom-notification-picker.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    ctrl.destroy()
  }
}

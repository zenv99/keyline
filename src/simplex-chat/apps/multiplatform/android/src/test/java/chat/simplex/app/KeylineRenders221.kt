package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.KeylineTimeFormat
import chat.simplex.common.KeylineTimeFormat.Mode
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.usersettings.AppIcon
import chat.simplex.common.views.usersettings.AppearanceScope
import chat.simplex.common.views.usersettings.AppearanceLayout
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File
import java.time.LocalDateTime
import java.util.Locale

/** 2.2.1: home list with AM/PM times (demo names Ava and Sam) and Settings > Appearance > Time format. Drawn images, not device screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineRenders221 {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
  private val me = MeUi("Zen", "ID 1234 5678", "1234 5678", null)
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() } } } }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun t(h: Int, m: Int, mode: Mode) = KeylineTimeFormat.time(LocalDateTime.of(2026, 11, 28, h, m), mode, phone24 = true, locale = Locale.US)

  private fun rows(mode: Mode) = listOf(
    ChatRowUi("1", "Ava", "See you at the gate at 5", t(15, 21, mode), unread = 2),
    ChatRowUi("2", "Sam", "\uD83C\uDFA4 Voice message", t(11, 5, mode)),
    ChatRowUi("3", "Ava", "\uD83D\uDCDE Call", "Yesterday"),
  )

  @Composable private fun home(rows: List<ChatRowUi>) = KeylineScreen {
    KeylineHomeScreen(me, HomeTab.CHATS, {}, "", {}, onProfile = {}, onNewAction = {},
      chats = { q -> ChatRowsList(rows, q, onOpen = {}) }, calls = {}, numbers = {}, contacts = {}, settings = {})
  }

  @Test fun home_12h() = shot("home-12h-ampm") { home(rows(Mode.H12)) }
  @Test fun home_24h() = shot("home-24h-before") { home(rows(Mode.H24)) }

  @Test fun appearance_time_format() = shot("appearance-time-format") {
    val prefs = ChatController.appPrefs
    prefs.keylineTimeFormat.set("12h")
    AppearanceScope.AppearanceLayout(remember { mutableStateOf(AppIcon.DEFAULT) }, prefs.appLanguage, prefs.systemDarkTheme, changeIcon = {})
  }
}

package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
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

/**
 * 1.0.3-test: the HOME screen as the app draws it, for the brand check (nothing upstream-branded outside Settings → Legal).
 * Chat rows come from real chat-core output for a brand-new profile (keyline-core-fixtures), mapped by the app's own rowOf()
 * and filtered exactly like the running app (deleted chats and the upstream preset team card are not listed).
 * Profile is fictional demo data.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineHome103 {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
  private fun res(n: String) = javaClass.classLoader!!.getResource("keyline-core-fixtures/$n")!!.readText()
  private val me = MeUi("Maya Lindqvist", "@maya.demo", "+0 1111 2222 3333 4444", null)
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { content() }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun freshProfileRows(): List<ChatRowUi> {
    val profile: List<Chat> = json.decodeFromString(res("fresh-profile-chats.json"))
    val shown = profile.filter { !it.chatInfo.chatDeleted && !isUpstreamTeamPresetCard(it) }
    println("KL103 home fresh-profile chats from core=${profile.size} shown=${shown.size} titles=${shown.map { it.chatInfo.chatViewName }}")
    return shown.map { chat.simplex.common.views.keyline.rowOf(it) }
  }

  @Composable private fun home(rows: List<ChatRowUi>) = KeylineScreen {
    KeylineHomeScreen(me, HomeTab.CHATS, {}, "", {}, onProfile = {}, onNewAction = {},
      chats = { q -> ChatRowsList(rows, q, onOpen = {}) }, calls = {}, numbers = {}, contacts = {}, settings = {})
  }

  @Test fun home_freshProfile() { val rows = freshProfileRows(); shot("1.0.3-home-fresh-profile") { home(rows) } }
  @Test fun home_empty() = shot("1.0.3-home-empty") { home(emptyList()) }
  @Test fun home_fabOpen() { val rows = freshProfileRows(); shot("1.0.3-home-new-menu") {
    KeylineScreen { KeylineHomeScreen(me, HomeTab.CHATS, {}, "", {}, onProfile = {}, onNewAction = {},
      chats = { q -> ChatRowsList(rows, q, onOpen = {}) }, calls = {}, numbers = {}, contacts = {}, settings = {}, fabExpandedInitially = true) } } }
  @Test fun firstRun_welcome() = shot("1.0.3-first-run-welcome") { KeylineScreen { KeylineWelcomeScreen(onGetStarted = {}, onRestore = {}) } }
}

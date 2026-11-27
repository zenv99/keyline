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
import chat.simplex.common.AppLock
import chat.simplex.common.KeylineBrand
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.helpers.*
import org.junit.Assert.*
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

/** Keyline 1.0.1-test: app-lock prompt wording, and the upstream team card filter no longer hides real people on relay smp6. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineScreens101 {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun res(name: String): String =
    requireNotNull(javaClass.classLoader!!.getResource("keyline-core-fixtures/$name")) { "missing fixture $name" }.readText()

  private fun str(name: String): String {
    val ctx = androidAppContext
    val id = ctx.resources.getIdentifier(name, "string", ctx.packageName)
    assertTrue("missing string $name", id != 0)
    return ctx.getString(id)
  }

  @Test fun lockPrompt_wording() {
    assertEquals("Enable biometrics?", str("la_notice_title_simplex_lock"))
    assertEquals("Protect KeyLine with your fingerprint, face or phone PIN, or a KeyLine passcode. You'll confirm once to turn it on.",
      str("la_notice_to_protect_your_information_turn_on_simplex_lock_you_will_be_prompted_to_complete_authentication_before_this_feature_is_enabled"))
    assertEquals("Enable biometrics", str("la_notice_turn_on"))
    assertEquals("Not now", str("la_notice_not_now"))
  }

  @Test fun teamCard_stillHidden_butRealContactOnSameRelayIsNot() {
    val chats: List<Chat> = json.decodeFromString(res("fresh-profile-chats.json"))
    val card = chats.first(::isUpstreamTeamPresetCard)
    val ct = (card.chatInfo as ChatInfo.Direct).contact
    // a real person whose address is on the same preset relay (same relay key, different queue): must stay visible
    val person = card.copy(chatInfo = ChatInfo.Direct(ct.copy(profile = ct.profile.copy(displayName = "Rina Demo", fullName = "", shortDescr = null, image = null,
      contactLink = "simplex:/contact#/?v=2-7&smp=smp%3A%2F%2FPQUV2eL0t7OStZOoAsPEV2QYWt4-xilbakvGUGOItUo%3D%40smp6.simplex.im%2FDemoQueueId0000000000000000000000%23%2F%3Fv%3D1"))))
    assertFalse(isUpstreamTeamPresetCard(person))
    assertTrue(isUpstreamTeamPresetCard(card))
    assertTrue(KeylineBrand.isTeamLink((ct.profile.contactLink)))
    // the trigger condition uses exactly these ids; both are in the core card's link or the team short link
    assertTrue(KeylineBrand.TEAM_LINK_IDS.any { ct.profile.contactLink!!.contains(it) })
    assertFalse(KeylineBrand.TEAM_LINK_IDS.any { it.startsWith("PQUV") })
  }

  @Test fun lockPrompt_render() {
    Assume.assumeTrue(out != null)
    val prefs = ChatController.appPrefs
    prefs.performLA.set(false); prefs.laNoticeShown.set(false)
    AppLock.showLANotice(prefs.laNoticeShown)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) { Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { AlertManager.shared.showInView() } } }
    for (i in 0 until 40) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)); if (org.robolectric.shadows.ShadowDialog.getLatestDialog() != null) break }
    repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    assertTrue(prefs.laNoticeShown.get())
    // the alert is a Compose Dialog (its own window): draw the activity, a scrim, then the dialog window centred on top
    val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog() ?: error("no lock prompt dialog")
    val base = act.window.decorView
    val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    base.draw(c); c.drawColor(0x99000000.toInt())
    val dv = dlg.window!!.decorView
    if (dv.width == 0) { dv.measure(android.view.View.MeasureSpec.makeMeasureSpec(base.width * 9 / 10, android.view.View.MeasureSpec.AT_MOST),
      android.view.View.MeasureSpec.makeMeasureSpec(base.height, android.view.View.MeasureSpec.AT_MOST)); dv.layout(0, 0, dv.measuredWidth, dv.measuredHeight) }
    c.save(); c.translate((base.width - dv.width) / 2f, (base.height - dv.height) / 2f); dv.draw(c); c.restore()
    File(out, "1.0.1-lock-prompt.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}

package chat.simplex.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import chat.simplex.common.views.helpers.ModalView
import chat.simplex.common.views.usersettings.CallSettingsLayout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.sounds.KeylineSoundChoice
import pc.android.sounds.KeylineSoundChoices
import java.io.File

/** KeyLine 2.2.41: message sound picker and ring picker samples (Play / Stop, stop on leaving), settings rows, pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h780dp-night-xxhdpi")
class Keyline241SoundsUiTest {
  // Read this checkout, not another worktree that may not exist on this machine.
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private val composeRule = createAndroidComposeRule<ComponentActivity>()
  private val registerActivityRule = object : org.junit.rules.ExternalResource() {
    override fun before() {
      val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
      val info = android.content.pm.ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = ctx.packageName
      }
      org.robolectric.Shadows.shadowOf(ctx.packageManager).addOrUpdateActivity(info)
    }
  }
  @get:Rule val ruleChain: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(registerActivityRule).around(composeRule)
  private val rule get() = composeRule
  private val pics: File? = System.getenv("KEYLINE_SCREENSHOT_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
  private lateinit var dir: File

  private fun mediaReady() {
    org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider { org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(3_000, 0) }
  }

  @Before fun setup() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    dir = File(androidAppContext.cacheDir, "snd-ui-" + System.nanoTime()).apply { mkdirs() }
    KeylineSoundChoices.dirOverride = dir
    KeylineRingtones.resetForTest(File(dir, KeylineSoundChoices.RING_FILE))
  }

  private fun modal(content: @androidx.compose.runtime.Composable () -> Unit) {
    rule.setContent {
      SimpleXTheme(darkTheme = true) {
        val md = ModalData()
        CompositionLocalProvider(LocalAppBarHandler provides md.appBarHandler) {
          ModalView(close = {}) { content() }
        }
      }
    }
    rule.waitForIdle()
  }

  private fun picture(name: String) {
    rule.mainClock.advanceTimeBy(1000)
    rule.waitForIdle()
    val bmp = rule.activity.window.decorView.let { v ->
      Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { b ->
        rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
      }
    }
    val outDir = pics ?: return
    File(outDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun message_picker_lists_default_with_play_and_saves_choice() {
    modal { KeylineMessageSoundPicker(close = {}) }
    rule.onAllNodesWithText("Message sound").assertCountEquals(2)   // page title + toolbar title
    rule.onNodeWithText("Default").assertExists()
    rule.onAllNodesWithText("Play").assertCountEquals(1)
    picture("sounds-message-picker.png")
    rule.onNodeWithText("Default").performClick()
    rule.waitForIdle()
    assertNull(KeylineSoundChoices.messageSound(androidAppContext).uri)
  }

  @Test fun message_picker_play_then_stop() {
    mediaReady()
    modal { KeylineMessageSoundPicker(close = {}) }
    rule.onAllNodesWithText("Play")[0].performClick()
    rule.waitForIdle()
    assertTrue(keylineSoundPreviewPlaying())
    rule.onNodeWithText("Stop").assertExists()
    picture("sounds-message-picker-playing.png")
    rule.onNodeWithText("Stop").performClick()
    rule.waitForIdle()
    assertFalse(keylineSoundPreviewPlaying())
    rule.onNodeWithText("Play").assertExists()
  }

  @Test fun ring_picker_play_then_stop() {
    mediaReady()
    modal { KeylineRingtonePicker(contactId = null, close = {}) }
    rule.onAllNodesWithText("Default ringtone").assertCountEquals(2)   // page title + toolbar title
    picture("sounds-ring-picker.png")
    rule.onAllNodesWithText("Play")[0].performClick()
    rule.waitForIdle()
    assertTrue(keylineSoundPreviewPlaying())
    picture("sounds-ring-picker-playing.png")
    rule.onNodeWithText("Stop").performClick()
    rule.waitForIdle()
    assertFalse(keylineSoundPreviewPlaying())
  }

  @Test fun leaving_picker_stops_sample() {
    val show = mutableStateOf(true)
    mediaReady()
    modal { if (show.value) KeylineMessageSoundPicker(close = {}) }
    rule.onAllNodesWithText("Play")[0].performClick()
    rule.waitForIdle()
    assertTrue(keylineSoundPreviewPlaying())
    rule.runOnUiThread { show.value = false }
    rule.waitForIdle()
    assertFalse(keylineSoundPreviewPlaying())
  }

  @Test fun play_default_with_missing_sound_does_not_crash() {
    // No media info registered: Robolectric's MediaPlayer fails to open the default ring, like a missing sound file.
    modal { KeylineMessageSoundPicker(close = {}) }
    rule.onAllNodesWithText("Play")[0].performClick()
    rule.waitForIdle()
    rule.onNodeWithText("Default").assertExists()
    rule.onNodeWithText("Play").assertExists()
    assertFalse(keylineSoundPreviewPlaying())
  }

  @Test fun message_sound_row_is_below_the_relay_note() {
    val s = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/usersettings/CallSettings.kt").readText()
    assertTrue(s.indexOf("keyline_relay_help") < s.indexOf("Text(\"Message sound\""))
    assertTrue(s.indexOf("Text(\"Default ringtone\")") < s.indexOf("keyline_relay_help"))
  }

  @Test fun message_sound_label_default_then_chosen() {
    assertEquals("Default", keylineMessageSoundLabel())
    KeylineSoundChoices.setMessageSound(androidAppContext, KeylineSoundChoice("android.resource://x/raw/a", label = "Chime"))
    assertEquals("Chime", keylineMessageSoundLabel())
  }

  @Test fun settings_rows_picture() {
    rule.setContent {
      SimpleXTheme(darkTheme = true) {
        val md = ModalData()
        CompositionLocalProvider(LocalAppBarHandler provides md.appBarHandler) {
          ModalView(close = {}) {
            CallSettingsLayout(
              webrtcPolicyRelay = SharedPreference(get = { false }, set = {}),
              callOnLockScreen = SharedPreference(get = { CallOnLockScreen.SHOW }, set = {}),
              editIceServers = {},
            )
          }
        }
      }
    }
    rule.waitForIdle()
    rule.onNodeWithText("Default ringtone").assertExists()
    rule.onNodeWithText("Message sound").assertExists()
    picture("sounds-settings-call-rows.png")
  }

  @Test fun contact_rows_picture() {
    rule.setContent {
      SimpleXTheme(darkTheme = true) {
        val md = ModalData()
        CompositionLocalProvider(LocalAppBarHandler provides md.appBarHandler) {
          ModalView(close = {}) {
            Column { KeylineWhatsAppContactRows(Chat.sampleData, Contact.sampleData, close = {}, verifyClicked = {}, connectionCode = null) }
          }
        }
      }
    }
    rule.waitForIdle()
    rule.onNodeWithText("Ringtone").assertExists()
    rule.onNodeWithText("Custom notifications").assertDoesNotExist()
    picture("sounds-contact-rows.png")
  }

  @Test fun notifications_count_sound_channels_too() {
    val n = File(mp, "android/src/main/java/chat/simplex/app/model/NtfManager.android.kt").readText()
    assertFalse(n.contains("channelId == MessageChannel"))
    assertTrue(n.contains("NotificationCompat.Builder(context, msgChannel)"))
    assertTrue(n.contains("callChannelNow(invitation.contact.contactId)"))
    assertTrue(n.contains("callChannelNow(null)"))
  }
}

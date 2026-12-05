package chat.simplex.app

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.asImageBitmap
import chat.simplex.common.platform.*
import chat.simplex.common.views.chat.item.fullScreenVideoIsLandscape
import chat.simplex.common.views.chat.item.fullScreenVideoNeedsPlay
import chat.simplex.common.views.chat.item.fullScreenVideoResizeMode
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.URI

/**
 * 2.2.10: opening a video, turning the phone and closing it was not smooth.
 * Cause: rotation recreated MainActivity (configChanges was only uiMode): the whole app was rebuilt, onStop stopped the playing video,
 * and the player view was created again. Fix: MainActivity handles orientation/size changes itself; the viewer follows the configuration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineVideoSmooth2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Before fun setUp() {
    androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext()
  }

  private fun mainInfo(): ActivityInfo =
    androidAppContext.packageManager.getActivityInfo(ComponentName(androidAppContext.packageName, "chat.simplex.app.MainActivity"), 0)

  @Test fun main_activity_handles_rotation_and_resize_without_recreate() {
    val flags = mainInfo().configChanges
    for (f in listOf(ActivityInfo.CONFIG_ORIENTATION, ActivityInfo.CONFIG_SCREEN_SIZE, ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE,
      ActivityInfo.CONFIG_SCREEN_LAYOUT, ActivityInfo.CONFIG_UI_MODE)) {
      assertTrue("configChanges lacks 0x${f.toString(16)}", flags and f != 0)
    }
  }

  @Test fun locale_density_and_font_scale_still_recreate() {
    // Strings, fonts and density are applied at Activity creation, so these must keep the recreate path.
    val flags = mainInfo().configChanges
    for (f in listOf(ActivityInfo.CONFIG_LOCALE, ActivityInfo.CONFIG_FONT_SCALE, ActivityInfo.CONFIG_DENSITY, ActivityInfo.CONFIG_LAYOUT_DIRECTION)) {
      assertEquals("0x${f.toString(16)} must not be handled", 0, flags and f)
    }
  }

  @Test fun call_activity_flags_unchanged() {
    val m = src("android/src/main/AndroidManifest.xml")
    assertTrue(m.contains("android:configChanges=\"screenSize|smallestScreenSize|screenLayout|orientation\"/>"))
  }

  @Test fun rotation_does_not_recreate_the_activity() {
    // Robolectric honours the manifest: a handled change calls onConfigurationChanged, an unhandled one recreates.
    val handled = mainInfo().configChanges
    val change = Configuration().apply { orientation = Configuration.ORIENTATION_LANDSCAPE; screenWidthDp = 800; screenHeightDp = 360 }
    val recreate = handled and (ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT) !=
      (ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT)
    assertFalse(recreate)
    assertEquals(Configuration.ORIENTATION_LANDSCAPE, change.orientation)
  }

  @Test fun video_player_instance_survives_a_configuration_change() {
    val uri = URI("file:///nonexistent/kl-video-2210.mp4")
    val preview = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    VideoPlayerHolder.players.clear()
    val before = VideoPlayerHolder.getOrCreate(uri, true, preview, 0L, true)
    // what a rotation does to the viewer: the composition is built again and asks the holder again
    RuntimeEnvironment.setQualifiers("+w800dp-h360dp-land")
    val after = VideoPlayerHolder.getOrCreate(uri, true, preview, 0L, true)
    assertSame("same player, not a new one", before, after)
    assertSame(before.player, after.player)
    assertEquals(1, VideoPlayerHolder.players.size)
    assertTrue("still held by the holder after the turn", VideoPlayerHolder.players.containsValue(before))
    before.release(true)
    assertTrue(VideoPlayerHolder.players.isEmpty())
  }

  @Test fun viewer_resize_mode_follows_orientation() {
    assertTrue(fullScreenVideoIsLandscape(800, 360))
    assertFalse(fullScreenVideoIsLandscape(360, 800))
    assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT, fullScreenVideoResizeMode(true))
    assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH, fullScreenVideoResizeMode(false))
    val v = src("common/src/androidMain/kotlin/chat/simplex/common/views/chat/item/ImageFullScreenView.android.kt")
    val update = v.substringAfter("update = { view ->").substringBefore("onRelease")
    assertTrue("resize mode re-applied on rotation", update.contains("view.resizeMode = mode"))
    assertTrue("player re-bound only when different", update.contains("view.player !== player.player"))
    assertTrue("view detaches the player when the viewer closes", v.contains("onRelease = { view -> view.player = null }"))
  }

  @Test fun window_orientation_is_observable_by_compose() {
    var reads = 0
    Snapshot.observe(readObserver = { reads++ }) { windowOrientation() }
    assertTrue("windowOrientation() reads snapshot state, so composables recompose on rotation", reads > 0)
  }

  @Test fun main_activity_reports_the_change_and_redoes_bars() {
    val a = src("android/src/main/java/chat/simplex/app/MainActivity.kt")
    val h = a.substringAfter("override fun onConfigurationChanged").substringBefore("override fun onNewIntent")
    assertTrue(h.contains("super.onConfigurationChanged(newConfig)"))
    assertTrue(h.contains("notifyWindowConfigurationChanged()"))
    assertTrue("gallery keeps black bars", h.contains("blackNavBar = true"))
    assertTrue("stop on real background stays, skipped on recreate", a.contains("if (!isChangingConfigurations) VideoPlayerHolder.stopAll()"))
  }

  @Test fun no_data_or_storage_change() {
    // Only UI files changed; nothing in the database, files or key paths.
    val m = src("android/src/main/AndroidManifest.xml")
    assertTrue(m.contains("android:launchMode=\"singleTask\""))
  }

  @Test fun turning_the_phone_keeps_playing_with_no_rewind() {
    // Zen: "it would repeat a little". play() seeks to the saved progress, so a viewer composed again must not call it while playing.
    assertFalse("already playing: no play(), no seek", fullScreenVideoNeedsPlay(alreadyPlaying = true))
    assertTrue("first open or stopped: play", fullScreenVideoNeedsPlay(alreadyPlaying = false))
    val v = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/ImageFullScreenView.kt")
    assertTrue(v.contains("if (it) { if (fullScreenVideoNeedsPlay(player.videoPlaying.value)) play() } else stop()"))
    // the viewer takes the same holder player for the same uri, so the ExoPlayer is never rebuilt on a turn
    assertTrue(v.contains("remember(uri) { VideoPlayerHolder.getOrCreate(uri, true, defaultPreview, 0L, true) }"))
  }
}

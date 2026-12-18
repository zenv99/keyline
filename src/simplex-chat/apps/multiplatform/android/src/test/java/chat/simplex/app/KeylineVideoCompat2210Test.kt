package chat.simplex.app

import android.media.MediaFormat
import chat.simplex.common.platform.VideoCompatPolicy
import chat.simplex.common.platform.VideoSourceInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.2.10: a one minute Pixel video was big and black on an Oppo A60 (Snapdragon 680: HEVC 8-bit hardware decode only, no 10-bit).
 * Upstream sends the picked file untouched. KeyLine converts to H.264 SDR 720p 30 fps ~2.5 Mbps AAC before sending, and the
 * receiver shows a clear message instead of a black picture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineVideoCompat2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  private fun v(mime: String? = "video/avc", w: Int = 1280, h: Int = 720, fps: Float = 30f, bps: Long = 2_500_000, hdr: Boolean = false, ms: Long = 60_000) =
    VideoSourceInfo(mime, w, h, fps, bps, hdr, ms)

  @Test fun pixelDefaultHevc1080IsConverted() = assertTrue(VideoCompatPolicy.needsTranscode(v("video/hevc", 1920, 1080, 30f, 16_000_000)))
  @Test fun pixelHdr10BitHevc4k60IsConverted() = assertTrue(VideoCompatPolicy.needsTranscode(v("video/hevc", 3840, 2160, 60f, 50_000_000, hdr = true)))
  @Test fun h264Hdr10BitIsConverted() = assertTrue(VideoCompatPolicy.needsTranscode(v(hdr = true)))
  @Test fun h264_1080pIsConverted() = assertTrue(VideoCompatPolicy.needsTranscode(v(w = 1920, h = 1080, bps = 8_000_000)))
  @Test fun h264_720p60IsConverted() = assertTrue(VideoCompatPolicy.needsTranscode(v(fps = 60f)))
  @Test fun h264HighBitrateIsConverted() = assertTrue(VideoCompatPolicy.needsTranscode(v(bps = 12_000_000)))
  @Test fun av1VP9AreConverted() {
    assertTrue(VideoCompatPolicy.needsTranscode(v("video/av01")))
    assertTrue(VideoCompatPolicy.needsTranscode(v("video/x-vnd.on2.vp9")))
  }
  @Test fun unknownSizeIsConverted() = assertTrue(VideoCompatPolicy.needsTranscode(v(w = 0, h = 0)))

  @Test fun smallH264SdrIsSentAsIs() {
    // 2.2.22: sent as is only at or under 2 Mbps (was 5 Mbps)
    assertFalse(VideoCompatPolicy.needsTranscode(v(bps = 1_600_000)))
    assertTrue(VideoCompatPolicy.needsTranscode(v()))
    // portrait 720x1280 (short side 720) and 29.97 fps
    // portrait 720x1280 (short side 720) and 29.97 fps, small bitrate
    assertFalse(VideoCompatPolicy.needsTranscode(v(w = 720, h = 1280, fps = 29.97f, bps = 1_600_000)))
    // 2.2.22: our own hold-to-record clip, now recorded at 1.6 Mbps
    assertFalse(VideoCompatPolicy.needsTranscode(v(w = 1280, h = 720, bps = 1_600_000, ms = 10_000)))
    // 2.2.22: a 3 Mbps H.264 720p clip is now made smaller (was sent as is up to 5 Mbps)
    assertTrue(VideoCompatPolicy.needsTranscode(v(w = 1280, h = 720, bps = 3_000_000, ms = 10_000)))
  }

  @Test fun scalesDownOnlyNeverUp() {
    assertEquals(720, VideoCompatPolicy.scaleToShortSide(v(w = 1920, h = 1080)))
    assertEquals(720, VideoCompatPolicy.scaleToShortSide(v(w = 1080, h = 1920)))
    assertEquals(720, VideoCompatPolicy.scaleToShortSide(v(w = 3840, h = 2160)))
    assertNull(VideoCompatPolicy.scaleToShortSide(v(w = 1280, h = 720)))
    assertNull(VideoCompatPolicy.scaleToShortSide(v(w = 640, h = 360)))
  }

  @Test fun framesDroppedOnlyAbove30() {
    assertTrue(VideoCompatPolicy.needsFrameDrop(v(fps = 60f)))
    assertTrue(VideoCompatPolicy.needsFrameDrop(v(fps = 120f)))
    assertFalse(VideoCompatPolicy.needsFrameDrop(v(fps = 30f)))
    assertFalse(VideoCompatPolicy.needsFrameDrop(v(fps = 29.97f)))
    assertFalse(VideoCompatPolicy.needsFrameDrop(v(fps = 24f)))
  }

  @Test fun oneMinuteIsAboutThirteenMb() {
    // 2.2.22: 1.6 Mbps video + 96k audio
    val mb = VideoCompatPolicy.estimateBytes(60_000) / 1_000_000.0
    assertTrue("est $mb MB", mb in 12.0..13.5)
  }

  @Test fun hdrDetection() {
    assertTrue(VideoCompatPolicy.isHdr(MediaFormat.COLOR_TRANSFER_HLG, null))
    assertTrue(VideoCompatPolicy.isHdr(MediaFormat.COLOR_TRANSFER_ST2084, null))
    assertTrue(VideoCompatPolicy.isHdr(null, MediaFormat.COLOR_STANDARD_BT2020))
    assertFalse(VideoCompatPolicy.isHdr(MediaFormat.COLOR_TRANSFER_SDR_VIDEO, MediaFormat.COLOR_STANDARD_BT709))
    assertFalse(VideoCompatPolicy.isHdr(null, null))
  }

  @Test fun noSupportedVideoTrackIsUnplayable() {
    assertTrue(VideoCompatPolicy.videoUnplayable(listOf(false)))
    assertTrue(VideoCompatPolicy.videoUnplayable(listOf(false, false)))
    assertFalse(VideoCompatPolicy.videoUnplayable(listOf(true)))
    assertFalse(VideoCompatPolicy.videoUnplayable(listOf(false, true)))
    assertFalse("audio-only file is not a video problem", VideoCompatPolicy.videoUnplayable(emptyList()))
  }

  // --- wiring (source checks, same style as the other KeyLine tests) ---

  @Test fun sendPathConvertsBeforeSending() {
    val c = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeView.kt")
    assertTrue(c.contains("prepareVideoForSend(uri)"))
    assertTrue("a cancelled conversion drops the item", c.contains("VideoPrep.Cancelled -> null"))
    val a = src("common/src/androidMain/kotlin/chat/simplex/common/platform/VideoCompat.android.kt")
    assertTrue(a.contains("MimeTypes.VIDEO_H264") && a.contains("MimeTypes.AUDIO_AAC"))
    assertTrue(a.contains("HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL"))
    assertTrue(a.contains("Presentation.createForShortSide"))
    assertTrue(a.contains("transformer.cancel()"))
    assertTrue("fallback to the original file", a.contains("sending original"))
    assertTrue(a.contains("VideoPrep.Cancelled"))
  }

  @Test fun desktopKeepsTheFileAsIs() =
    assertTrue(src("common/src/desktopMain/kotlin/chat/simplex/common/platform/VideoCompat.desktop.kt").contains("VideoPrep.Use(uri)"))

  @Test fun receiverShowsMessageInsteadOfBlack() {
    val p = src("common/src/androidMain/kotlin/chat/simplex/common/platform/VideoPlayer.android.kt")
    assertTrue(p.contains("onPlayerError"))
    assertTrue(p.contains("onTracksChanged"))
    assertTrue(p.contains("setEnableDecoderFallback(true)"))
    val m = src("common/src/androidMain/kotlin/chat/simplex/common/platform/VideoCantPlay.android.kt")
    assertTrue(m.contains("Can't play this video"))
    assertTrue(m.contains("Open with") && m.contains("Share"))
    assertFalse("never deletes the file", m.contains(".delete(") || m.contains("deleteFile"))
  }

  @Test fun noNewPermissionsNoTrackers() {
    val manifest = src("android/src/main/AndroidManifest.xml")
    // media3 is a local library: no network/analytics added to our manifest
    assertEquals(1, Regex("android.permission.INTERNET").findAll(manifest).count())
    val g = src("common/build.gradle.kts")
    assertTrue(g.contains("androidx.media3:media3-transformer"))
    assertFalse(g.contains("firebase", ignoreCase = true) || g.contains("crashlytics", ignoreCase = true) || g.contains("ffmpeg", ignoreCase = true))
  }
}

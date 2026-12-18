@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package chat.simplex.common.platform

import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.*
import androidx.media3.transformer.Composition
import chat.simplex.common.helpers.toUri
import chat.simplex.common.model.ChatModel
import chat.simplex.common.views.helpers.*
import chat.simplex.res.*
import SectionItemView
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.*
import java.io.File
import java.net.URI
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val VC_TAG = "KeylineVideoCompat"

/** What the picked file looks like. Pure data so the decision below can be unit tested. */
data class VideoSourceInfo(
  val videoMime: String?,
  val width: Int,
  val height: Int,
  val fps: Float,
  val bitrate: Long,
  val hdr: Boolean,
  val durationMs: Long
) {
  val shortSide: Int get() = minOf(width, height)
}

/**
 * Chat video policy: H.264, SDR, 720p, 30 fps, about 1.6 Mbps, AAC 96k. Plays on every phone and keeps files small.
 * 2.2.22: was 2.5 Mbps video + 128k audio, and H.264 up to 5 Mbps was sent as is, so a 20 s clip was about 6-12 MB and
 * took a long time to arrive. Now about 4 MB for 20 s.
 */
object VideoCompatPolicy {
  const val TARGET_SHORT_SIDE = 720
  const val TARGET_FPS = 30f
  const val VIDEO_BPS = 1_600_000
  const val AUDIO_BPS = 96_000
  /** An H.264 SDR file at or under this is sent as is. */
  const val KEEP_MAX_BPS = 2_000_000L
  private const val FPS_SLACK = 30.5f

  fun needsTranscode(i: VideoSourceInfo): Boolean = when {
    i.videoMime != MimeTypes.VIDEO_H264 -> true
    i.hdr -> true
    i.shortSide <= 0 -> true
    i.shortSide > TARGET_SHORT_SIDE -> true
    i.fps > FPS_SLACK -> true
    i.bitrate > KEEP_MAX_BPS -> true
    else -> false
  }

  /** Short side to scale down to, or null to keep the size (never scales up). */
  fun scaleToShortSide(i: VideoSourceInfo): Int? = if (i.shortSide > TARGET_SHORT_SIDE) TARGET_SHORT_SIDE else null

  fun needsFrameDrop(i: VideoSourceInfo): Boolean = i.fps > FPS_SLACK

  /** Rough output size, used to check free space first. */
  fun estimateBytes(durationMs: Long): Long = (durationMs / 1000.0 * (VIDEO_BPS + AUDIO_BPS) / 8).toLong()

  /** True when the file has a video track but this phone cannot decode any of them (the player would show black). */
  fun videoUnplayable(videoGroupSupported: List<Boolean>): Boolean = videoGroupSupported.isNotEmpty() && videoGroupSupported.none { it }

  /** HLG, PQ (HDR10) or BT.2020 colour. */
  fun isHdr(colorTransfer: Int?, colorStandard: Int?): Boolean =
    colorTransfer == MediaFormat.COLOR_TRANSFER_ST2084 || colorTransfer == MediaFormat.COLOR_TRANSFER_HLG ||
      colorStandard == MediaFormat.COLOR_STANDARD_BT2020
}

private fun MediaFormat.int(key: String): Int? = if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null

private fun MediaFormat.numberAsFloat(key: String): Float? =
  if (!containsKey(key)) null else runCatching { getFloat(key) }.getOrNull() ?: runCatching { getInteger(key).toFloat() }.getOrNull()

internal fun probeVideoSource(uri: URI, sizeBytes: Long?): VideoSourceInfo? {
  val extractor = MediaExtractor()
  val mmr = MediaMetadataRetriever()
  return try {
    extractor.setDataSource(androidAppContext, uri.toUri(), null)
    var format: MediaFormat? = null
    for (t in 0 until extractor.trackCount) {
      val f = extractor.getTrackFormat(t)
      if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { format = f; break }
    }
    format ?: return null
    mmr.setDataSource(androidAppContext, uri.toUri())
    val durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    val mmrFps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()
    val bitrate = format.int(MediaFormat.KEY_BIT_RATE)?.toLong()
      ?: if (sizeBytes != null && durationMs > 0) sizeBytes * 8000 / durationMs else 0L
    VideoSourceInfo(
      videoMime = format.getString(MediaFormat.KEY_MIME),
      width = format.int(MediaFormat.KEY_WIDTH) ?: 0,
      height = format.int(MediaFormat.KEY_HEIGHT) ?: 0,
      fps = format.numberAsFloat(MediaFormat.KEY_FRAME_RATE) ?: mmrFps ?: 0f,
      bitrate = bitrate,
      hdr = VideoCompatPolicy.isHdr(format.int(MediaFormat.KEY_COLOR_TRANSFER), format.int(MediaFormat.KEY_COLOR_STANDARD)),
      durationMs = durationMs
    )
  } catch (e: Throwable) {
    Log.e(VC_TAG, "probe failed: ${e.message}")
    null
  } finally {
    runCatching { extractor.release() }
    runCatching { mmr.release() }
  }
}

private fun buildComposition(uri: URI, info: VideoSourceInfo): Composition {
  val video = ArrayList<androidx.media3.common.Effect>()
  if (VideoCompatPolicy.needsFrameDrop(info)) video.add(FrameDropEffect.createDefaultFrameDropEffect(VideoCompatPolicy.TARGET_FPS))
  VideoCompatPolicy.scaleToShortSide(info)?.let { video.add(Presentation.createForShortSide(it)) }
  val item = EditedMediaItem.Builder(MediaItem.fromUri(uri.toUri()))
    .setEffects(Effects(emptyList(), video))
    .build()
  val b = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
  // HDR (HLG / HDR10) is tone-mapped to SDR so colours are right and old decoders can play it
  if (Build.VERSION.SDK_INT >= 29) b.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
  return b.build()
}

private suspend fun transcode(uri: URI, info: VideoSourceInfo, out: File, progress: MutableState<Int>): Unit = withContext(Dispatchers.Main) {
  val encoderFactory = DefaultEncoderFactory.Builder(androidAppContext)
    .setRequestedVideoEncoderSettings(
      VideoEncoderSettings.Builder()
        .setBitrate(VideoCompatPolicy.VIDEO_BPS)
        .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        .build()
    )
    .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(VideoCompatPolicy.AUDIO_BPS).build())
    .setEnableFallback(true)
    .build()
  suspendCancellableCoroutine<Unit> { cont ->
    val transformer = Transformer.Builder(androidAppContext)
      .setVideoMimeType(MimeTypes.VIDEO_H264)
      .setAudioMimeType(MimeTypes.AUDIO_AAC)
      .setEncoderFactory(encoderFactory)
      .addListener(object : Transformer.Listener {
        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
          if (cont.isActive) cont.resume(Unit)
        }
        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
          if (cont.isActive) cont.resumeWithException(exportException)
        }
      })
      .build()
    val poll = CoroutineScope(Dispatchers.Main).launch {
      val holder = ProgressHolder()
      while (isActive) {
        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress.value = holder.progress
        delay(250)
      }
    }
    cont.invokeOnCancellation {
      poll.cancel()
      // Transformer must be called on its own (main) thread
      CoroutineScope(Dispatchers.Main).launch { runCatching { transformer.cancel() } }
    }
    try {
      transformer.start(buildComposition(uri, info), out.absolutePath)
    } catch (e: Throwable) {
      poll.cancel()
      if (cont.isActive) cont.resumeWithException(e)
    }
  }
}

private fun showPreparingAlert(progress: MutableState<Int>, onCancel: () -> Unit) {
  AlertManager.shared.showAlertDialogButtonsColumn(
    title = "Preparing video",
    text = null,
    dismissible = false,
    belowTextContent = {
      val p by progress
      LinearProgressIndicator(
        progress = (p / 100f).coerceIn(0f, 1f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        color = MaterialTheme.colors.primary
      )
    }
  ) {
    Column {
      SectionItemView({ onCancel() }) {
        Text(stringResource(MR.strings.cancel_verb), Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary)
      }
    }
  }
}

actual suspend fun prepareVideoForSend(uri: URI): VideoPrep {
  val sizeBytes = getFileSize(uri)
  val info = withContext(Dispatchers.IO) { probeVideoSource(uri, sizeBytes) }
  // Unknown format: send as is (the receiver now shows a clear message if it cannot play it)
  if (info == null || !VideoCompatPolicy.needsTranscode(info)) return VideoPrep.Use(uri)
  val dir = File(tmpDir, "video_compat").also { it.mkdirs() }
  // old leftovers (a crash mid-way)
  dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
  if (dir.usableSpace < VideoCompatPolicy.estimateBytes(info.durationMs) * 2 + 64L * 1024 * 1024) {
    Log.w(VC_TAG, "not enough space to convert, sending original")
    return VideoPrep.Use(uri)
  }
  val out = File(dir, "VID_${System.currentTimeMillis()}.mp4")
  ChatModel.filesToDelete.add(out)
  val progress = mutableStateOf(0)
  var cancelled = false
  return coroutineScope {
    val work = async { transcode(uri, info, out, progress) }
    withContext(Dispatchers.Main) { showPreparingAlert(progress) { cancelled = true; work.cancel() } }
    try {
      work.await()
      if (out.length() > 0) VideoPrep.Use(out.toURI()) else { out.delete(); VideoPrep.Use(uri) }
    } catch (e: CancellationException) {
      out.delete()
      if (cancelled) VideoPrep.Cancelled else throw e
    } catch (e: Throwable) {
      // Any failure: send the original file, same as before
      Log.e(VC_TAG, "convert failed, sending original: ${e.message}")
      out.delete()
      VideoPrep.Use(uri)
    } finally {
      withContext(NonCancellable + Dispatchers.Main) { AlertManager.shared.hideAlert() }
    }
  }
}

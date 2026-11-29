package chat.simplex.common.views.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import chat.simplex.common.model.CryptoFile
import chat.simplex.common.platform.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * KeyLine 2.2: iOS-style voice waveform. Peaks are computed on this device from the
 * (already decrypted, in memory) audio, are never sent, and never written to disk.
 */
object VoicePeaks {
  /** Resolution peaks are decoded at; views resample down to the bars that fit. */
  const val DECODE_BARS = 96
  /** Quietest bar height, as a fraction, so silence still draws as a thin bar. */
  const val MIN_LEVEL = 0.06f
  /** Bottom of the dB scale mapped to [MIN_LEVEL]. */
  const val FLOOR_DB = -50f

  /** Maps a 16-bit peak (0..32767, e.g. MediaRecorder.getMaxAmplitude) to a 0..1 bar level on a dB scale. */
  fun level(amplitude: Int): Float {
    val a = amplitude.coerceIn(0, 32767)
    if (a == 0) return MIN_LEVEL
    val db = 20f * log10(a / 32767f)
    val t = ((db - FLOOR_DB) / -FLOOR_DB).coerceIn(0f, 1f)
    return MIN_LEVEL + (1f - MIN_LEVEL) * t
  }

  /** Down-samples [peaks] to [count] bars, each bar taking the max of the peaks it covers. Up-sampling repeats peaks. */
  fun resample(peaks: FloatArray, count: Int): FloatArray {
    if (count <= 0) return FloatArray(0)
    if (peaks.isEmpty()) return FloatArray(count) { MIN_LEVEL }
    val out = FloatArray(count)
    val n = peaks.size
    for (i in 0 until count) {
      val from = (i.toLong() * n / count).toInt()
      val to = max(from + 1, ((i + 1).toLong() * n / count).toInt()).coerceAtMost(n)
      var m = 0f
      for (j in from until to) m = max(m, peaks[j])
      out[i] = m
    }
    return out
  }

  /** Scales levels so the loudest bar is 1, keeping [MIN_LEVEL] as the floor. */
  fun normalize(levels: FloatArray): FloatArray {
    val top = levels.maxOrNull() ?: return levels
    if (top <= MIN_LEVEL) return FloatArray(levels.size) { MIN_LEVEL }
    return FloatArray(levels.size) { i ->
      val t = ((levels[i] - MIN_LEVEL) / (top - MIN_LEVEL)).coerceIn(0f, 1f)
      // Perceptual contrast so mid-range speech does not collapse into one blob.
      (MIN_LEVEL + (1f - MIN_LEVEL) * t.pow(0.62f)).coerceIn(MIN_LEVEL, 1f)
    }
  }

  /** How many bars of [barWidthPx] with [gapPx] between them fit in [widthPx]. */
  fun barsThatFit(widthPx: Float, barWidthPx: Float, gapPx: Float): Int =
    if (widthPx <= 0f || barWidthPx <= 0f) 0 else ((widthPx + gapPx) / (barWidthPx + gapPx)).toInt().coerceAtLeast(1)
}

/**
 * Streams 16-bit PCM samples into [bars] peak buckets without keeping the PCM.
 * [totalFrames] is the expected frame count (duration * sample rate); frames past it go to the last bar.
 */
class PeakAccumulator(bars: Int, totalFrames: Long, channels: Int = 1) {
  private val total = max(1L, totalFrames)
  private val ch = max(1, channels)
  private val peaks = IntArray(max(1, bars))
  private var sampleIndex = 0L

  val frames: Long get() = sampleIndex / ch

  fun add(sample: Short) = add(sample.toInt())

  fun add(sample: Int) {
    val frame = sampleIndex / ch
    sampleIndex++
    val bucket = min(peaks.size - 1L, frame * peaks.size / total).toInt()
    val a = if (sample <= Short.MIN_VALUE.toInt()) 32767 else min(32767, kotlin.math.abs(sample))
    if (a > peaks[bucket]) peaks[bucket] = a
  }

  /** Bar levels, 0..1, normalized so the loudest bar is 1. A file shorter than expected is stretched over all bars. */
  fun result(): FloatArray {
    val f = frames
    val used = if (f <= 0L || f >= total) peaks.size else max(1L, (f * peaks.size + total - 1) / total).toInt().coerceAtMost(peaks.size)
    val levels = FloatArray(used) { VoicePeaks.level(peaks[it]) }
    return VoicePeaks.normalize(if (used == peaks.size) levels else VoicePeaks.resample(levels, peaks.size))
  }
}

/** In-memory only cache of decoded peaks, keyed by file and its crypto nonce. */
object VoiceWaveformCache {
  private const val MAX_ENTRIES = 64
  private val cache = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > MAX_ENTRIES
  }
  private val failed = HashSet<String>()
  // One decode at a time, so scrolling a chat with many voice messages does not start many codecs.
  private val decodeLock = Mutex()

  private fun key(fileSource: CryptoFile): String? {
    val path = if (fileSource.isAbsolutePath) fileSource.filePath else getAppFilePath(fileSource.filePath)
    val f = File(path)
    if (!f.exists()) return null
    return "$path|${fileSource.cryptoArgs?.fileNonce ?: "plain"}|${f.length()}|${f.lastModified()}"
  }

  /** Previews and render tests only: seed peaks for an existing file without decoding. */
  fun putForPreview(fileSource: CryptoFile, peaks: FloatArray) { key(fileSource)?.let { k -> synchronized(cache) { cache[k] = peaks; failed.remove(k) } } }

  fun cached(fileSource: CryptoFile): FloatArray? = key(fileSource)?.let { k -> synchronized(cache) { cache[k] } }

  /** Returns peaks, or null when this platform/file cannot be decoded (callers keep the slider). */
  suspend fun peaks(fileSource: CryptoFile): FloatArray? = withContext(Dispatchers.IO) {
    val k = key(fileSource) ?: return@withContext null
    synchronized(cache) { cache[k]?.let { return@withContext it }; if (k in failed) return@withContext null }
    decodeLock.withLock {
      synchronized(cache) { cache[k]?.let { return@withLock it } }
      val p = runCatching { decodeVoicePeaks(fileSource, VoicePeaks.DECODE_BARS) }
        .onFailure { Log.e(TAG, "voice waveform decode: ${it.message}") }.getOrNull()
      synchronized(cache) { if (p != null && p.isNotEmpty()) cache[k] = p else failed.add(k) }
      p?.takeIf { it.isNotEmpty() }
    }
  }
}

@Composable
fun rememberVoicePeaks(fileSource: CryptoFile?): State<FloatArray?> =
  produceState(initialValue = fileSource?.let { VoiceWaveformCache.cached(it) }, fileSource?.filePath, fileSource?.cryptoArgs) {
    value = if (fileSource == null) null else VoiceWaveformCache.peaks(fileSource)
  }

private val BAR_WIDTH = 3.dp
private val BAR_GAP = 2.dp

/**
 * Played bars in [playedColor] up to [progress] (0..1), the rest in [unplayedColor], and a thin playhead
 * when [showPlayhead]. Tap or drag calls [onSeek] with a 0..1 fraction. Accessible as a seekable progress bar.
 */
@Composable
fun VoiceWaveform(
  peaks: FloatArray,
  progress: Float,
  playedColor: Color,
  unplayedColor: Color,
  playheadColor: Color,
  showPlayhead: Boolean,
  contentDescription: String,
  modifier: Modifier = Modifier,
  onSeek: ((Float) -> Unit)? = null,
) {
  val density = LocalDensity.current
  val barW = with(density) { BAR_WIDTH.toPx() }
  val gap = with(density) { BAR_GAP.toPx() }
  val p = progress.coerceIn(0f, 1f)
  val seek = rememberUpdatedState(onSeek)
  val gestures = if (onSeek == null) Modifier else Modifier
    .pointerInput(Unit) { detectTapGestures { o -> seek.value?.invoke((o.x / size.width).coerceIn(0f, 1f)) } }
    .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> seek.value?.invoke((change.position.x / size.width).coerceIn(0f, 1f)) } }
  Canvas(
    modifier
      .then(gestures)
      .semantics(mergeDescendants = true) {
        this.contentDescription = contentDescription
        progressBarRangeInfo = ProgressBarRangeInfo(p, 0f..1f)
        if (onSeek != null) setProgress { v -> seek.value?.invoke(v.coerceIn(0f, 1f)); true }
      }
  ) {
    val count = VoicePeaks.barsThatFit(size.width, barW, gap)
    if (count == 0) return@Canvas
    val bars = VoicePeaks.resample(peaks, count)
    val used = count * barW + (count - 1) * gap
    val x0 = 0f
    val mid = size.height / 2f
    val r = CornerRadius(barW / 2f, barW / 2f)
    val playedX = x0 + used * p
    // Min height is a thin line, not the bar width — using barW here made short bubbles look like one blob.
    val minH = max(2f, size.height * VoicePeaks.MIN_LEVEL)
    for (i in 0 until count) {
      val x = x0 + i * (barW + gap)
      val h = max(minH, size.height * bars[i])
      val color = if (x + barW / 2f <= playedX) playedColor else unplayedColor
      drawRoundRect(color, Offset(x, mid - h / 2f), Size(barW, h), r)
    }
    if (showPlayhead) {
      val px = playedX.coerceIn(0f, used)
      drawRect(playheadColor, Offset(px - with(density) { 1.dp.toPx() } / 2f, 0f), Size(with(density) { 1.dp.toPx() }, size.height))
    }
  }
}

/** Live bars while recording: grows from the left, then scrolls so the newest level is always at the right. */
@Composable
fun LiveVoiceWaveform(levels: List<Float>, color: Color, latestColor: Color, modifier: Modifier = Modifier) {
  val density = LocalDensity.current
  val barW = with(density) { BAR_WIDTH.toPx() }
  val gap = with(density) { BAR_GAP.toPx() }
  Canvas(modifier.clearAndSetSemantics { }) {
    val count = VoicePeaks.barsThatFit(size.width, barW, gap)
    if (count == 0 || levels.isEmpty()) return@Canvas
    val shown = if (levels.size > count) levels.subList(levels.size - count, levels.size) else levels
    val mid = size.height / 2f
    val r = CornerRadius(barW / 2f, barW / 2f)
    val minH = max(2f, size.height * VoicePeaks.MIN_LEVEL)
    shown.forEachIndexed { i, lv ->
      val x = i * (barW + gap)
      val h = max(minH, size.height * lv.coerceIn(VoicePeaks.MIN_LEVEL, 1f))
      drawRoundRect(if (i == shown.lastIndex) latestColor else color, Offset(x, mid - h / 2f), Size(barW, h), r)
    }
  }
}

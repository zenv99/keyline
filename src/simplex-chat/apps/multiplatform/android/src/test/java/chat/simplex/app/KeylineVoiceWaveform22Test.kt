package chat.simplex.app

import chat.simplex.common.model.MsgContent
import chat.simplex.common.model.json
import chat.simplex.common.views.chat.PeakAccumulator
import chat.simplex.common.views.chat.VoicePeaks
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** KeyLine 2.2 voice waveform: peak math (pure, no device) and the no-metadata guarantee. */
class KeylineVoiceWaveform22Test {
  private val eps = 1e-4f

  @Test fun level_maps_silence_to_floor_and_full_scale_to_one() {
    assertEquals(VoicePeaks.MIN_LEVEL, VoicePeaks.level(0), eps)
    assertEquals(1f, VoicePeaks.level(32767), eps)
    assertEquals(1f, VoicePeaks.level(99999), eps) // clamped
    assertEquals(VoicePeaks.MIN_LEVEL, VoicePeaks.level(-5), eps)
    // -50 dB (~104) is the floor
    assertEquals(VoicePeaks.MIN_LEVEL, VoicePeaks.level(100), 0.01f)
  }

  @Test fun level_is_monotonic() {
    var prev = -1f
    for (a in listOf(0, 50, 200, 1000, 4000, 12000, 32767)) {
      val l = VoicePeaks.level(a)
      assertTrue("level($a)=$l not above $prev", l >= prev)
      prev = l
    }
    // -6 dB is clearly louder than -30 dB
    assertTrue(VoicePeaks.level(16384) > VoicePeaks.level(1036) + 0.3f)
  }

  @Test fun resample_down_keeps_the_max_of_each_group() {
    val p = floatArrayOf(0.1f, 0.9f, 0.2f, 0.3f, 0.5f, 0.4f)
    assertArrayEquals(floatArrayOf(0.9f, 0.5f), VoicePeaks.resample(p, 2), eps)
    assertArrayEquals(floatArrayOf(0.9f, 0.3f, 0.5f), VoicePeaks.resample(p, 3), eps)
    assertArrayEquals(p, VoicePeaks.resample(p, 6), eps)
  }

  @Test fun resample_up_repeats_and_edges_are_safe() {
    assertArrayEquals(floatArrayOf(0.2f, 0.2f, 0.8f, 0.8f), VoicePeaks.resample(floatArrayOf(0.2f, 0.8f), 4), eps)
    assertEquals(0, VoicePeaks.resample(floatArrayOf(0.5f), 0).size)
    val empty = VoicePeaks.resample(FloatArray(0), 5)
    assertEquals(5, empty.size)
    empty.forEach { assertEquals(VoicePeaks.MIN_LEVEL, it, eps) }
    // every output bar is one of the inputs (no invented peaks)
    val src = FloatArray(96) { (it % 7) / 7f }
    VoicePeaks.resample(src, 37).forEach { v -> assertTrue(src.any { kotlin.math.abs(it - v) < eps }) }
  }

  @Test fun normalize_scales_loudest_to_one_and_keeps_silence_flat() {
    val n = VoicePeaks.normalize(floatArrayOf(VoicePeaks.MIN_LEVEL, 0.3f, 0.54f))
    assertEquals(1f, n.max(), eps)
    assertEquals(VoicePeaks.MIN_LEVEL, n[0], eps)
    assertTrue(n[1] > VoicePeaks.MIN_LEVEL && n[1] < 1f)
    VoicePeaks.normalize(FloatArray(4) { VoicePeaks.MIN_LEVEL }).forEach { assertEquals(VoicePeaks.MIN_LEVEL, it, eps) }
    assertEquals(0, VoicePeaks.normalize(FloatArray(0)).size)
  }

  @Test fun bars_that_fit() {
    assertEquals(0, VoicePeaks.barsThatFit(0f, 3f, 2f))
    assertEquals(1, VoicePeaks.barsThatFit(3f, 3f, 2f))
    assertEquals(2, VoicePeaks.barsThatFit(8f, 3f, 2f))
    assertEquals(20, VoicePeaks.barsThatFit(98f, 3f, 2f))
  }

  @Test fun accumulator_puts_a_spike_in_the_right_bar() {
    val acc = PeakAccumulator(bars = 4, totalFrames = 100)
    for (i in 0 until 100) acc.add(if (i == 60) 20000 else 0)
    val r = acc.result()
    assertEquals(4, r.size)
    assertEquals(1f, r[2], eps)
    listOf(0, 1, 3).forEach { assertEquals(VoicePeaks.MIN_LEVEL, r[it], eps) }
  }

  @Test fun accumulator_uses_absolute_value_and_handles_short_min() {
    val acc = PeakAccumulator(bars = 2, totalFrames = 4)
    acc.add((-12000).toShort()); acc.add(0.toShort()); acc.add(Short.MIN_VALUE); acc.add(0.toShort())
    val r = acc.result()
    assertEquals(1f, r[1], eps) // Short.MIN_VALUE is full scale
    assertTrue(r[0] > VoicePeaks.MIN_LEVEL && r[0] < 1f)
  }

  @Test fun accumulator_counts_frames_not_samples_for_stereo() {
    val acc = PeakAccumulator(bars = 2, totalFrames = 4, channels = 2)
    // 4 frames x 2 channels; spike on the right channel of frame 3 belongs in the second bar
    val samples = intArrayOf(0, 0, 0, 0, 0, 0, 0, 30000)
    samples.forEach { acc.add(it) }
    assertEquals(4L, acc.frames)
    val r = acc.result()
    assertEquals(VoicePeaks.MIN_LEVEL, r[0], eps)
    assertEquals(1f, r[1], eps)
  }

  @Test fun accumulator_stretches_a_file_shorter_than_its_header() {
    // Header said 100 frames, decoder produced 50 with a spike at the end: the spike lands at the right edge, not mid-way.
    val acc = PeakAccumulator(bars = 10, totalFrames = 100)
    for (i in 0 until 50) acc.add(if (i == 49) 30000 else 500)
    val r = acc.result()
    assertEquals(10, r.size)
    assertEquals(1f, r[9], eps)
    assertTrue(r.take(8).all { it < 1f })
  }

  @Test fun accumulator_overrun_goes_to_last_bar() {
    val acc = PeakAccumulator(bars = 3, totalFrames = 30)
    for (i in 0 until 30) acc.add(100)
    acc.add(32000) // frame 31, past the header length
    assertEquals(1f, acc.result()[2], eps)
  }

  @Test fun accumulator_is_bounded_memory_for_five_minutes() {
    // 5 min @ 16 kHz mono = 4.8M samples through 96 buckets, result is 96 floats.
    val acc = PeakAccumulator(bars = VoicePeaks.DECODE_BARS, totalFrames = 4_800_000)
    for (i in 0 until 4_800_000) acc.add(((i * 7919) % 20000) - 10000)
    val r = acc.result()
    assertEquals(VoicePeaks.DECODE_BARS, r.size)
    r.forEach { assertTrue(it in VoicePeaks.MIN_LEVEL..1f) }
  }

  @Test fun voice_message_content_carries_no_waveform() {
    // The waveform is local UI only: the message JSON stays exactly type/text/duration (no protocol change, no metadata).
    val enc = json.encodeToString(MsgContent.serializer(), MsgContent.MCVoice("", 8))
    val keys = json.parseToJsonElement(enc).jsonObject.keys
    assertEquals(setOf("type", "text", "duration"), keys)
  }
}

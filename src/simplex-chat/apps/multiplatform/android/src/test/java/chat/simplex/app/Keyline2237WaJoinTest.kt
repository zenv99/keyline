package chat.simplex.app

import chat.simplex.common.views.chat.AudioSample
import chat.simplex.common.views.chat.AudioSegmentReader
import chat.simplex.common.views.chat.AudioSegmentWriter
import chat.simplex.common.views.chat.SampleJoiner
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

/**
 * The lossless join of voice segments. The join algorithm (frame copy plus moving each file's clock to where the one before ended)
 * is run on real AAC files (16 kHz mono 24 kbps, made with ffmpeg, the same settings the recorder uses), read by a small
 * MP4 reader written for this test. Only the Android MediaExtractor reader cannot run on the computer; the writer is plain Kotlin (Mp4AacWriter).
 */
class Keyline2237WaJoinTest {
  /** Minimal MP4 audio reader: sample sizes, offsets and times from stts / stsz / stsc / stco. */
  class Mp4Reader(private val bytes: ByteArray, override val mime: String = "audio/mp4a-latm") : AudioSegmentReader {
    override var sampleRate = 0
    override var channels = 1
    override var config = ByteArray(0)
    private val sizes = ArrayList<Int>()
    private val offsets = ArrayList<Long>()
    private val times = ArrayList<Long>()
    private var i = 0
    val frameCount get() = sizes.size
    var closed = false

    init { parse() }

    private fun be32(o: Int) = ByteBuffer.wrap(bytes, o, 4).int
    private fun be16(o: Int) = ByteBuffer.wrap(bytes, o, 2).short.toInt() and 0xffff
    private fun be64(o: Int) = ByteBuffer.wrap(bytes, o, 8).long

    private fun boxes(from: Int, to: Int): List<Triple<String, Int, Int>> {
      val r = ArrayList<Triple<String, Int, Int>>()
      var p = from
      while (p + 8 <= to) {
        var size = be32(p).toLong() and 0xffffffffL
        val type = String(bytes, p + 4, 4, Charsets.ISO_8859_1)
        var header = 8
        if (size == 1L) { size = be64(p + 8); header = 16 }
        if (size == 0L) size = (to - p).toLong()
        r.add(Triple(type, p + header, (p + size).toInt()))
        p += size.toInt()
      }
      return r
    }
    private fun find(list: List<Triple<String, Int, Int>>, type: String) = list.first { it.first == type }

    private fun parse() {
      val moov = find(boxes(0, bytes.size), "moov")
      val trak = boxes(moov.second, moov.third).first { it.first == "trak" }
      val mdia = find(boxes(trak.second, trak.third), "mdia")
      val mdiaBoxes = boxes(mdia.second, mdia.third)
      val mdhd = find(mdiaBoxes, "mdhd")
      val timescale = if (bytes[mdhd.second].toInt() == 1) be32(mdhd.second + 20) else be32(mdhd.second + 12)
      val minf = find(mdiaBoxes, "minf")
      val stbl = find(boxes(minf.second, minf.third), "stbl")
      val sb = boxes(stbl.second, stbl.third)
      // sample entry: channel count at +16, sample rate (16.16) at +24 inside the first entry of stsd
      val stsd = find(sb, "stsd")
      val entry = stsd.second + 8
      channels = be16(entry + 8 + 16)
      sampleRate = be16(entry + 8 + 24)
      // codec setup: the AudioSpecificConfig inside esds (tag 3 > tag 4 > tag 5), found by walking the descriptors
      val mp4a = boxes(entry + 8 + 28, stsd.third).first { it.first == "esds" }
      var p = mp4a.second + 4
      fun tag(): Pair<Int, Int> { val t = bytes[p++].toInt() and 0xff; var len = 0; do { val b = bytes[p++].toInt() and 0xff; len = (len shl 7) or (b and 0x7f); if (b and 0x80 == 0) break } while (true); return t to len }
      check(tag().first == 3); p += 3
      check(tag().first == 4); p += 13
      val (t5, l5) = tag(); check(t5 == 5)
      config = bytes.copyOfRange(p, p + l5)
      val stsz = find(sb, "stsz")
      val fixed = be32(stsz.second + 4); val n = be32(stsz.second + 8)
      for (k in 0 until n) sizes.add(if (fixed != 0) fixed else be32(stsz.second + 12 + 4 * k))
      val stts = find(sb, "stts")
      var t = 0L
      for (e in 0 until be32(stts.second + 4)) {
        val count = be32(stts.second + 8 + 8 * e); val delta = be32(stts.second + 12 + 8 * e)
        repeat(count) { times.add(t * 1_000_000L / timescale); t += delta }
      }
      val chunkOffsets = ArrayList<Long>()
      val stco = sb.firstOrNull { it.first == "stco" }
      val co64 = sb.firstOrNull { it.first == "co64" }
      if (stco != null) for (k in 0 until be32(stco.second + 4)) chunkOffsets.add(be32(stco.second + 8 + 4 * k).toLong() and 0xffffffffL)
      else for (k in 0 until be32(co64!!.second + 4)) chunkOffsets.add(be64(co64.second + 8 + 8 * k))
      val stsc = find(sb, "stsc")
      val runs = (0 until be32(stsc.second + 4)).map { Triple(be32(stsc.second + 8 + 12 * it), be32(stsc.second + 12 + 12 * it), 0) }
      var sample = 0
      for (c in chunkOffsets.indices) {
        val perChunk = runs.last { it.first <= c + 1 }.second
        var off = chunkOffsets[c]
        repeat(perChunk) { if (sample < n) { offsets.add(off); off += sizes[sample]; sample++ } }
      }
    }

    override fun next(): AudioSample? {
      if (i >= sizes.size) return null
      val s = AudioSample(bytes.copyOfRange(offsets[i].toInt(), offsets[i].toInt() + sizes[i]), times[i])
      i++
      return s
    }
    override fun close() { closed = true }
  }

  class Collect : AudioSegmentWriter {
    val samples = ArrayList<AudioSample>()
    var began = false; var finished = false; var aborted = false
    override fun begin(first: AudioSegmentReader) { began = true }
    override fun write(s: AudioSample) { samples.add(s) }
    override fun finish() { finished = true }
    override fun abort() { aborted = true }
  }

  private fun fixture(name: String) = Keyline2237WaJoinTest::class.java.getResourceAsStream("/kl2237/$name")!!.readBytes()
  private val frameUs = 1_000_000L * 1024 / 16000

  @Test fun the_real_recordings_are_16khz_mono_aac_in_1024_sample_frames() {
    val a = Mp4Reader(fixture("seg-a.m4a")); val b = Mp4Reader(fixture("seg-b.m4a"))
    for (r in listOf(a, b)) { assertEquals(16000, r.sampleRate); assertEquals(1, r.channels) }
    assertTrue(a.frameCount in 23..26); assertTrue(b.frameCount in 15..18)
    var prev = -1L
    while (true) { val s = a.next() ?: break; if (prev >= 0) assertEquals(frameUs, s.timeUs - prev); prev = s.timeUs }
  }

  @Test fun joining_two_real_files_keeps_every_frame_byte_for_byte_and_the_clock_continuous() {
    val ba = fixture("seg-a.m4a"); val bb = fixture("seg-b.m4a")
    val wanted = ArrayList<ByteArray>()
    Mp4Reader(ba).let { r -> while (true) wanted.add((r.next() ?: break).data) }
    Mp4Reader(bb).let { r -> while (true) wanted.add((r.next() ?: break).data) }
    val readers = HashMap<String, Mp4Reader>()
    val w = Collect()
    val j = SampleJoiner(open = { p -> Mp4Reader(if (p == "a") ba else bb).also { readers[p] = it } }, newWriter = { w }, deleteFile = {})
    assertTrue(j.join(listOf("a", "b"), "out"))
    assertTrue(w.began && w.finished && !w.aborted)
    assertEquals(wanted.size, w.samples.size)
    wanted.indices.forEach { assertArrayEquals("frame $it", wanted[it], w.samples[it].data) }
    // one clock: every frame exactly one AAC frame after the one before, across the seam too
    for (k in 1 until w.samples.size) assertEquals("frame $k", frameUs, w.samples[k].timeUs - w.samples[k - 1].timeUs)
    assertEquals(0L, w.samples[0].timeUs)
    // total length = all frames
    assertEquals(wanted.size * frameUs, w.samples.last().timeUs + frameUs)
    assertTrue("both files were closed", readers.values.all { it.closed })
  }

  @Test fun a_file_whose_clock_does_not_start_at_zero_is_moved_to_the_end_of_the_one_before() {
    val ba = fixture("seg-a.m4a")
    val shifted = object : AudioSegmentReader {
      val inner = Mp4Reader(ba)
      override val mime get() = inner.mime; override val sampleRate get() = inner.sampleRate; override val channels get() = inner.channels; override val config get() = inner.config
      override fun next() = inner.next()?.let { AudioSample(it.data, it.timeUs + 5_000_000L) }
      override fun close() {}
    }
    val w = Collect()
    val j = SampleJoiner(open = { if (it == "x") Mp4Reader(ba) else shifted }, newWriter = { w }, deleteFile = {})
    assertTrue(j.join(listOf("x", "y"), "out"))
    for (k in 1 until w.samples.size) assertEquals(frameUs, w.samples[k].timeUs - w.samples[k - 1].timeUs)
  }

  @Test fun three_files_join_in_order() {
    val ba = fixture("seg-a.m4a"); val bb = fixture("seg-b.m4a")
    val w = Collect()
    val j = SampleJoiner(open = { p -> Mp4Reader(if (p == "b") bb else ba) }, newWriter = { w }, deleteFile = {})
    assertTrue(j.join(listOf("a", "b", "a2"), "out"))
    val n = Mp4Reader(ba).frameCount * 2 + Mp4Reader(bb).frameCount
    assertEquals(n, w.samples.size)
    for (k in 1 until w.samples.size) assertEquals(frameUs, w.samples[k].timeUs - w.samples[k - 1].timeUs)
  }

  @Test fun different_audio_settings_fail_cleanly_and_remove_the_output() {
    val ba = fixture("seg-a.m4a")
    val odd = object : AudioSegmentReader {
      val inner = Mp4Reader(ba)
      override val mime = "audio/mp4a-latm"; override val sampleRate = 44100; override val channels = 1; override val config = inner.config
      override fun next() = inner.next(); override fun close() {}
    }
    val w = Collect(); val deleted = ArrayList<String>()
    val j = SampleJoiner(open = { if (it == "a") Mp4Reader(ba) else odd }, newWriter = { w }, deleteFile = { deleted.add(it) })
    assertFalse(j.join(listOf("a", "b"), "out"))
    assertTrue(w.aborted); assertFalse(w.finished)
    assertEquals(listOf("out"), deleted)
  }

  @Test fun an_unreadable_file_fails_cleanly() {
    val w = Collect(); val deleted = ArrayList<String>()
    val j = SampleJoiner(open = { throw java.io.IOException("bad file") }, newWriter = { w }, deleteFile = { deleted.add(it) })
    assertFalse(j.join(listOf("a", "b"), "out"))
    assertEquals(listOf("out"), deleted)
  }

  @Test fun a_writer_that_fails_midway_fails_cleanly() {
    val ba = fixture("seg-a.m4a")
    val w = object : AudioSegmentWriter {
      var n = 0; var aborted = false
      override fun begin(first: AudioSegmentReader) {}
      override fun write(s: AudioSample) { if (++n == 5) throw IllegalStateException("muxer died") }
      override fun finish() {}
      override fun abort() { aborted = true }
    }
    val deleted = ArrayList<String>()
    assertFalse(SampleJoiner(open = { Mp4Reader(ba) }, newWriter = { w }, deleteFile = { deleted.add(it) }).join(listOf("a", "b"), "out"))
    assertTrue(w.aborted); assertEquals(listOf("out"), deleted)
  }

  @Test fun files_without_audio_fail_instead_of_writing_an_empty_clip() {
    val empty = object : AudioSegmentReader {
      override val mime = "audio/mp4a-latm"; override val sampleRate = 16000; override val channels = 1; override val config = ByteArray(2)
      override fun next(): AudioSample? = null; override fun close() {}
    }
    val w = Collect()
    assertFalse(SampleJoiner(open = { empty }, newWriter = { w }, deleteFile = {}).join(listOf("a", "b"), "out"))
    assertFalse(w.finished)
  }

  @Test fun nothing_to_join_is_a_failure() {
    assertFalse(SampleJoiner(open = { throw AssertionError() }, newWriter = { Collect() }, deleteFile = {}).join(emptyList(), "out"))
  }

  /** A recording whose clock starts below zero (an encoder's first timestamp can be negative): every time moved by [shiftUs]. */
  private fun shiftedReader(bytes: ByteArray, shiftUs: Long, config: ByteArray? = null) = object : AudioSegmentReader {
    val inner = Mp4Reader(bytes)
    override val mime get() = inner.mime; override val sampleRate get() = inner.sampleRate; override val channels get() = inner.channels
    override val config get() = config ?: inner.config
    override fun next() = inner.next()?.let { AudioSample(it.data, it.timeUs + shiftUs) }
    override fun close() {}
  }

  @Test fun negative_start_times_set_each_parts_clock_once_and_the_join_stays_continuous() {
    val ba = fixture("seg-a.m4a"); val bb = fixture("seg-b.m4a")
    val w = Collect()
    val j = SampleJoiner(open = { if (it == "a") shiftedReader(ba, -21_333L) else shiftedReader(bb, -5_000_000L) }, newWriter = { w }, deleteFile = {})
    assertTrue(j.join(listOf("a", "b"), "out"))
    val n = Mp4Reader(ba).frameCount + Mp4Reader(bb).frameCount
    assertEquals(n, w.samples.size)
    assertEquals("the first frame is at zero", 0L, w.samples[0].timeUs)
    for (k in 1 until w.samples.size) assertEquals("frame $k", frameUs, w.samples[k].timeUs - w.samples[k - 1].timeUs)
  }

  @Test fun a_clock_that_steps_back_is_held_at_the_part_start_never_below_it() {
    val ba = fixture("seg-a.m4a")
    var k = 0
    val odd = object : AudioSegmentReader {
      val inner = Mp4Reader(ba)
      override val mime get() = inner.mime; override val sampleRate get() = inner.sampleRate; override val channels get() = inner.channels; override val config get() = inner.config
      override fun next() = inner.next()?.let { val i = k++; AudioSample(it.data, if (i == 1) 40_000L else 100_000L + i * 64_000L) }
      override fun close() {}
    }
    val w = Collect()
    assertTrue(SampleJoiner(open = { odd }, newWriter = { w }, deleteFile = {}).join(listOf("a"), "out"))
    assertTrue(w.samples.all { it.timeUs >= 0 })
  }

  @Test fun a_different_codec_setup_in_a_later_part_fails_the_join_and_removes_the_output() {
    val ba = fixture("seg-a.m4a")
    val other = Mp4Reader(ba).config.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x08).toByte() }
    val w = Collect(); val deleted = ArrayList<String>()
    val j = SampleJoiner(open = { if (it == "a") Mp4Reader(ba) else shiftedReader(ba, 0L, other) }, newWriter = { w }, deleteFile = { deleted.add(it) })
    assertFalse("same rate, channels and mime but another AudioSpecificConfig", j.join(listOf("a", "b"), "out"))
    assertTrue(w.aborted); assertFalse(w.finished); assertEquals(listOf("out"), deleted)
    // the same setup still joins
    val w2 = Collect()
    assertTrue(SampleJoiner(open = { Mp4Reader(ba) }, newWriter = { w2 }, deleteFile = {}).join(listOf("a", "b"), "out"))
  }

  @Test fun canRead_is_true_for_a_real_part_false_for_a_broken_or_empty_one() {
    val ba = fixture("seg-a.m4a")
    assertTrue(SampleJoiner(open = { Mp4Reader(ba) }, newWriter = { Collect() }).canRead("a"))
    assertFalse(SampleJoiner(open = { throw java.io.IOException("bad") }, newWriter = { Collect() }).canRead("a"))
    assertFalse(SampleJoiner(open = { Mp4Reader(ByteArray(300) { 7 }) }, newWriter = { Collect() }).canRead("a"))
    val closed = ArrayList<Boolean>()
    val none = object : AudioSegmentReader {
      override val mime = "audio/mp4a-latm"; override val sampleRate = 16000; override val channels = 1; override val config = ByteArray(2)
      override fun next(): AudioSample? = null; override fun close() { closed.add(true) }
    }
    assertFalse(SampleJoiner(open = { none }, newWriter = { Collect() }).canRead("a")); assertEquals(listOf(true), closed)
  }

  @Test fun the_android_reader_uses_the_platform_extractor_and_the_writer_is_plain_kotlin() {
    val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
    val t = File(mp, "common/src/androidMain/kotlin/chat/simplex/common/views/chat/SendMsgView.android.kt").readText()
    assertTrue(t.contains("MediaExtractor()") && t.contains("newWriter = { Mp4AacWriter(it) }"))
    assertTrue("the codec setup is handed on unchanged", t.contains("getByteBuffer(\"csd-0\")"))
    // no re-encoding and no platform muxer: no codec is created
    assertFalse(t.contains("MediaMuxer") || t.contains("MediaCodec.createEncoderByType") || t.contains("MediaCodec.createDecoderByType"))
  }
}

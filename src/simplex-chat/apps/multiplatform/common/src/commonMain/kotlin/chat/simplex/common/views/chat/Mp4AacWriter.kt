package chat.simplex.common.views.chat

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToLong

/**
 * Writes AAC frames into an ordinary MPEG-4 audio file (.m4a, "M4A " brand): ftyp, moov first (so a player can start at once and seek),
 * then one mdat holding the frames exactly as recorded. Plain Kotlin, so the same code runs on a phone and in the computer tests, and the
 * result can be decoded and checked with ffmpeg. The frames are never changed; only the sample table around them is new.
 */
class Mp4AacWriter(private val path: String): AudioSegmentWriter {
  private var config = ByteArray(0)
  private var rate = 0
  private var channels = 0
  private var begun = false
  private val sizes = ArrayList<Int>()
  private val timesUs = ArrayList<Long>()
  private val frames = ByteArrayOutputStream()

  override fun begin(first: AudioSegmentReader) {
    config = first.config
    rate = first.sampleRate
    channels = first.channels
    require(config.isNotEmpty() && rate > 0 && channels > 0) { "no audio setup" }
    begun = true
  }

  override fun write(s: AudioSample) {
    check(begun)
    sizes.add(s.data.size); timesUs.add(s.timeUs); frames.write(s.data)
  }

  override fun finish() {
    check(begun && sizes.isNotEmpty()) { "no audio" }
    val bytes = build()
    FileOutputStream(File(path)).use { it.write(bytes); it.flush(); runCatching { it.fd.sync() } }
  }

  override fun abort() { sizes.clear(); timesUs.clear(); frames.reset() }

  private fun box(type: String, body: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(); val d = DataOutputStream(out)
    d.writeInt(8 + body.size); d.writeBytes(type); d.write(body)
    return out.toByteArray()
  }
  private fun body(f: DataOutputStream.() -> Unit): ByteArray { val o = ByteArrayOutputStream(); DataOutputStream(o).f(); return o.toByteArray() }
  private fun fullBox(type: String, version: Int, flags: Int, f: DataOutputStream.() -> Unit) =
    box(type, body { writeByte(version); writeByte(flags shr 16); writeShort(flags and 0xffff); f() })

  private fun descriptor(tag: Int, content: ByteArray) = body { writeByte(tag); writeByte(0x80); writeByte(0x80); writeByte(0x80); writeByte(content.size); write(content) }

  private fun build(): ByteArray {
    val n = sizes.size
    // sample times in the track's own clock (one tick per sample), their gaps and the total length
    val ticks = LongArray(n) { (timesUs[it] * rate / 1_000_000.0).roundToLong() }
    val deltas = IntArray(n) { if (it < n - 1) (ticks[it + 1] - ticks[it]).toInt().coerceAtLeast(1) else if (n > 1) (ticks[n - 1] - ticks[n - 2]).toInt().coerceAtLeast(1) else AAC_FRAME }
    val durationTicks = ticks[n - 1] + deltas[n - 1]
    val durationMs = durationTicks * 1000 / rate

    val ftyp = box("ftyp", body { writeBytes("M4A "); writeInt(0); writeBytes("M4A "); writeBytes("mp42"); writeBytes("isom"); writeBytes("mp42") })

    val esds = fullBox("esds", 0, 0) {
      val dsi = descriptor(5, config)
      val dcd = descriptor(4, body { writeByte(0x40); writeByte(0x15); writeByte(0); writeShort(0); writeInt(0); writeInt(0); write(dsi) })
      val sl = descriptor(6, byteArrayOf(2))
      write(descriptor(3, body { writeShort(0); writeByte(0); write(dcd); write(sl) }))
    }
    val mp4a = box("mp4a", body {
      write(ByteArray(6)); writeShort(1)            // reserved, data reference index
      writeInt(0); writeInt(0)                        // version, revision, vendor
      writeShort(channels); writeShort(16); writeShort(0); writeShort(0)
      writeInt(rate shl 16)
      write(esds)
    })
    val stsd = fullBox("stsd", 0, 0) { writeInt(1); write(mp4a) }

    val runs = ArrayList<Pair<Int, Int>>()          // (count, delta)
    for (d in deltas) if (runs.isNotEmpty() && runs.last().second == d) runs[runs.size - 1] = runs.last().first + 1 to d else runs.add(1 to d)
    val stts = fullBox("stts", 0, 0) { writeInt(runs.size); runs.forEach { writeInt(it.first); writeInt(it.second) } }
    val stsc = fullBox("stsc", 0, 0) { writeInt(1); writeInt(1); writeInt(n); writeInt(1) }   // every frame in one chunk
    val stsz = fullBox("stsz", 0, 0) { writeInt(0); writeInt(n); sizes.forEach { writeInt(it) } }

    fun moov(chunkOffset: Int): ByteArray {
      val stco = fullBox("stco", 0, 0) { writeInt(1); writeInt(chunkOffset) }
      val stbl = box("stbl", stsd + stts + stsc + stsz + stco)
      val dinf = box("dinf", fullBox("dref", 0, 0) { writeInt(1); write(fullBox("url ", 0, 1) {}) })
      val minf = box("minf", fullBox("smhd", 0, 0) { writeShort(0); writeShort(0) } + dinf + stbl)
      val hdlr = fullBox("hdlr", 0, 0) { writeInt(0); writeBytes("soun"); writeInt(0); writeInt(0); writeInt(0); writeBytes("SoundHandler"); writeByte(0) }
      val mdhd = fullBox("mdhd", 0, 0) { writeInt(0); writeInt(0); writeInt(rate); writeInt(durationTicks.toInt()); writeShort(0x55c4); writeShort(0) }
      val mdia = box("mdia", mdhd + hdlr + minf)
      val matrix = body { writeInt(0x10000); writeInt(0); writeInt(0); writeInt(0); writeInt(0x10000); writeInt(0); writeInt(0); writeInt(0); writeInt(0x40000000) }
      val tkhd = fullBox("tkhd", 0, 3) { writeInt(0); writeInt(0); writeInt(1); writeInt(0); writeInt(durationMs.toInt()); writeInt(0); writeInt(0); writeShort(0); writeShort(0); writeShort(0x0100); writeShort(0); write(matrix); writeInt(0); writeInt(0) }
      val trak = box("trak", tkhd + mdia)
      val mvhd = fullBox("mvhd", 0, 0) { writeInt(0); writeInt(0); writeInt(1000); writeInt(durationMs.toInt()); writeInt(0x10000); writeShort(0x0100); writeShort(0); writeInt(0); writeInt(0); write(matrix); repeat(6) { writeInt(0) }; writeInt(2) }
      return box("moov", mvhd + trak)
    }
    // moov comes before mdat, so the frame data starts after ftyp + moov + the 8 byte mdat header
    val moovSize = moov(0).size
    val dataStart = ftyp.size + moovSize + 8
    val out = ByteArrayOutputStream(dataStart + frames.size())
    out.write(ftyp); out.write(moov(dataStart))
    DataOutputStream(out).apply { writeInt(8 + frames.size()); writeBytes("mdat") }
    frames.writeTo(out)
    return out.toByteArray()
  }

  companion object { const val AAC_FRAME = 1024 }
}

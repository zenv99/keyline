package pc.voice

import java.io.ByteArrayOutputStream
import java.io.File

/** Test helper: read/write Ogg Opus packets (RFC 7845) so the harness can send REAL Opus frames made by ffmpeg/libopus. */
object OggOpus {
    data class Stream(val head: ByteArray, val tags: ByteArray, val packets: List<ByteArray>)

    fun read(f: File): Stream {
        val b = f.readBytes(); var i = 0; val pk = mutableListOf<ByteArray>(); val cur = ByteArrayOutputStream()
        while (i + 27 <= b.size) {
            require(String(b, i, 4) == "OggS"); val nseg = b[i + 26].toInt() and 0xFF
            val segs = (0 until nseg).map { b[i + 27 + it].toInt() and 0xFF }; var p = i + 27 + nseg
            for (s in segs) { cur.write(b, p, s); p += s; if (s < 255) { pk += cur.toByteArray(); cur.reset() } }
            i = p
        }
        return Stream(pk[0], pk[1], pk.drop(2))
    }

    private val crcTable = IntArray(256) { n -> var r = n shl 24; repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }; r }
    private fun crc(b: ByteArray): Int { var c = 0; for (x in b) c = (c shl 8) xor crcTable[((c ushr 24) xor (x.toInt() and 0xFF)) and 0xFF]; return c }

    fun write(f: File, s: Stream) {
        val out = ByteArrayOutputStream(); var seq = 0; var gran = 0L
        fun page(p: ByteArray, flags: Int, g: Long) {
            val lace = ByteArrayOutputStream(); var n = p.size; while (n >= 255) { lace.write(255); n -= 255 }; lace.write(n)
            val h = ByteArrayOutputStream(); h.write("OggS".toByteArray()); h.write(0); h.write(flags)
            for (k in 0 until 8) h.write((g ushr (8 * k)).toInt() and 0xFF)
            for (k in 0 until 4) h.write((0x50435635 ushr (8 * k)) and 0xFF)
            for (k in 0 until 4) h.write((seq ushr (8 * k)) and 0xFF)
            repeat(4) { h.write(0) }; val l = lace.toByteArray(); h.write(l.size); h.write(l); h.write(p)
            val pg = h.toByteArray(); val c = crc(pg); for (k in 0 until 4) pg[22 + k] = (c ushr (8 * k)).toByte(); out.write(pg); seq++
        }
        page(s.head, 2, 0); page(s.tags, 0, 0)
        s.packets.forEachIndexed { k, p -> gran += 960; page(p, if (k == s.packets.lastIndex) 4 else 0, gran) }
        f.writeBytes(out.toByteArray())
    }

    /** 48 kHz mono, 16 kb/s CBR, 20 ms frames: the private-call codec settings. null if ffmpeg/libopus isn't installed. */
    fun makeTestClip(dir: File, seconds: Int): File? {
        val f = File(dir, "clip-$seconds.opus"); if (f.exists()) return f
        val p = runCatching { ProcessBuilder("ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
            "sine=frequency=330:beep_factor=4:duration=$seconds,volume=0.5", "-ac", "1", "-ar", "48000", "-c:a", "libopus", "-b:a", "16k",
            "-vbr", "off", "-frame_duration", "20", "-application", "voip", f.path).redirectErrorStream(true).start() }.getOrNull() ?: return null
        return if (p.waitFor() == 0 && f.exists()) f else null
    }

    fun decodePcmSha(f: File): String? {
        val p = runCatching { ProcessBuilder("ffmpeg", "-loglevel", "error", "-i", f.path, "-f", "s16le", "-ac", "1", "-ar", "48000", "-").start() }.getOrNull() ?: return null
        val bytes = p.inputStream.readBytes(); if (p.waitFor() != 0) return null
        return java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } + ":" + bytes.size
    }
}

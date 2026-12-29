package pc.android.phonelink.jmp

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Android records AAC into a generic MP4 container (ftyp brand "isom"). Gateways that inspect the file
 * contents then identify it as video/mp4, even when the upload says audio/mp4 and the name ends in .m4a.
 * The brand must make libmagic (used by Cheogram's cacheOOB, Main.hs) answer "audio/mp4":
 *  - "isom"/"mp42"/... -> "video/mp4": the note arrives as a video.
 *  - "M4A "           -> "audio/x-m4a": Cheogram's MIME-to-extension map (Network.Mime) has no entry for
 *    audio/x-m4a, so the cached link Cheogram hands to the MMS gateway gets NO file extension, and the
 *    gateway/carrier cannot tell what the file is (2.2.54 regression: voice notes stopped arriving).
 *  - "M4B "           -> "audio/mp4": the cached link ends in .m4a.
 * Changing the brand touches only 4 bytes; audio data, file size and offsets stay the same.
 */
internal object JmpAudioFormat {
    private fun type(b: ByteArray, offset: Int = 0) = String(b, offset, 4, Charsets.US_ASCII)

    /** Brand written into audio-only recordings. libmagic reports "M4B " as audio/mp4. */
    internal const val AUDIO_BRAND = "M4B "

    /** Returns true when the file's brand was changed to [AUDIO_BRAND]. */
    @Synchronized
    fun markAsAudio(file: File): Boolean {
        RandomAccessFile(file, if (needsChange(file)) "rw" else "r").use { f ->
            if (!genericMp4(f)) return false
            if (tracks(f) == Tracks.VIDEO) throw IOException("Voice recording contains video")
            f.seek(8)
            f.write(AUDIO_BRAND.toByteArray(Charsets.US_ASCII))
            return true
        }
    }

    fun needsChange(file: File): Boolean = runCatching { RandomAccessFile(file, "r").use { genericMp4(it) } }.getOrDefault(false)

    private fun genericMp4(f: RandomAccessFile): Boolean {
        if (f.length() < 16) return false
        val h = ByteArray(12)
        f.seek(0); f.readFully(h)
        val size = java.nio.ByteBuffer.wrap(h, 0, 4).int.toLong() and 0xffffffffL
        if (type(h, 4) != "ftyp" || size < 16 || size > f.length()) return false
        return type(h, 8) in setOf("isom", "iso2", "iso5", "iso6", "mp41", "mp42", "3gp4", "3gp5", "3gp6", "3g2a", "M4A ")  // "M4A ": notes recorded by 2.2.54, fixed on retry
    }

    fun isAudioOnlyMp4(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { f -> tracks(f) == Tracks.AUDIO }
    }.getOrDefault(false)

    private enum class Tracks { AUDIO, VIDEO, UNKNOWN }

    private fun tracks(f: RandomAccessFile): Tracks {
        var audio = false
        var video = false
        var visited = 0
        fun walk(start: Long, end: Long, depth: Int) {
            var pos = start
            while (pos + 8 <= end && visited++ < 10000) {
                f.seek(pos)
                var size = f.readInt().toLong() and 0xffffffffL
                val nameBytes = ByteArray(4); f.readFully(nameBytes)
                val name = type(nameBytes)
                var header = 8L
                if (size == 1L) {
                    if (pos + 16 > end) return
                    size = f.readLong(); header = 16L
                } else if (size == 0L) size = end - pos
                if (size < header || size > end - pos) return
                val body = pos + header
                if (depth < 4 && name in setOf("moov", "trak", "mdia")) {
                    walk(body, pos + size, depth + 1)
                } else if (name == "hdlr" && pos + size - body >= 12) {
                    f.seek(body + 8)
                    val h = ByteArray(4); f.readFully(h)
                    when (type(h)) { "soun" -> audio = true; "vide" -> video = true }
                }
                pos += size
            }
        }
        walk(0, f.length(), 0)
        return if (video) Tracks.VIDEO else if (audio) Tracks.AUDIO else Tracks.UNKNOWN
    }
}

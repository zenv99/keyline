package pc.android.voice

import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Opus via the platform codec (Android's libopus in MediaCodec; encoder needs API 29+). 48 kHz mono, 16 kb/s, 20 ms frames
 * (the M1-measured settings). No extra native library in the APK.
 */
object OpusParams { const val RATE = 48_000; const val FRAME = 960; const val BITRATE = 16_000; const val PRESKIP = 312 }

class OpusEncoder : AutoCloseable {
    private val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, OpusParams.RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, OpusParams.BITRATE); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, OpusParams.FRAME * 2)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start() }
    private val info = MediaCodec.BufferInfo(); private var pts = 0L

    /** 960 PCM16 samples in, zero or more Opus packets out. */
    fun encode(pcm: ShortArray, out: (ByteArray) -> Unit) {
        val i = c.dequeueInputBuffer(20_000)
        if (i >= 0) { val b = c.getInputBuffer(i)!!; b.clear(); b.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
            c.queueInputBuffer(i, 0, pcm.size * 2, pts, 0); pts += 20_000 }
        while (true) {
            val o = c.dequeueOutputBuffer(info, 0); if (o < 0) break
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                val b = c.getOutputBuffer(o)!!; b.position(info.offset); b.limit(info.offset + info.size); out(ByteArray(info.size).also { b.get(it) }) }
            c.releaseOutputBuffer(o, false)
        }
    }
    override fun close() { runCatching { c.stop() }; c.release() }
}

class OpusDecoder : AutoCloseable {
    private fun le(n: Int, v: Long) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply { if (n == 8) putLong(v) else putShort(v.toShort()) }.array()
    private val head = "OpusHead".toByteArray() + byteArrayOf(1, 1) + le(2, OpusParams.PRESKIP.toLong()) +
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(OpusParams.RATE).array() + byteArrayOf(0, 0, 0)
    private val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, OpusParams.RATE, 1).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(head))
            setByteBuffer("csd-1", ByteBuffer.wrap(le(8, OpusParams.PRESKIP * 1_000_000_000L / OpusParams.RATE)))
            setByteBuffer("csd-2", ByteBuffer.wrap(le(8, 80_000_000L)))
        }, null, null, 0); start() }
    private val info = MediaCodec.BufferInfo(); private var pts = 0L
    private val pending = ArrayDeque<ShortArray>()

    /** One Opus packet in; returns the next 20 ms of PCM if the codec has produced it (else null -> play silence). */
    fun decode(pkt: ByteArray): ShortArray? {
        val i = c.dequeueInputBuffer(20_000)
        if (i >= 0) { val b = c.getInputBuffer(i)!!; b.clear(); b.put(pkt); c.queueInputBuffer(i, 0, pkt.size, pts, 0); pts += 20_000 }
        while (true) {
            val o = c.dequeueOutputBuffer(info, 0); if (o < 0) break
            if (info.size > 0) { val b = c.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN); b.position(info.offset); b.limit(info.offset + info.size)
                pending.addLast(ShortArray(info.size / 2).also { b.asShortBuffer().get(it) }) }
            c.releaseOutputBuffer(o, false)
        }
        return pending.removeFirstOrNull()
    }
    override fun close() { runCatching { c.stop() }; c.release() }
}

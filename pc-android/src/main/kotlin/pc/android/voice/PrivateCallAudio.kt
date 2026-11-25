package pc.android.voice

import android.annotation.SuppressLint
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import pc.voice.JitterBuffer
import kotlin.concurrent.thread

/**
 * Audio loop for a private call: mic -> Opus -> [send]; [jb] -> Opus decode -> speaker. The playout thread is paced by
 * AudioTrack's blocking write (20 ms per tick). Concealment = silence (MediaCodec has no explicit Opus PLC call).
 */
class PrivateCallAudio(private val jb: JitterBuffer, private val send: (seq: Long, pkt: ByteArray) -> Boolean) {
    @Volatile var muted = false
    @Volatile private var running = false
    private var cap: Thread? = null; private var play: Thread? = null

    @SuppressLint("MissingPermission") // RECORD_AUDIO is requested by SimpleX before any call starts
    fun start() {
        if (running) return; running = true
        cap = thread(name = "pcv-capture", priority = Thread.MAX_PRIORITY) {
            val min = AudioRecord.getMinBufferSize(OpusParams.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, OpusParams.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, OpusParams.FRAME * 8))
            val aec = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
            val ns = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
            val enc = OpusEncoder(); val buf = ShortArray(OpusParams.FRAME); var seq = 0L
            try { rec.startRecording()
                while (running) { var n = 0; while (n < buf.size && running) { val r = rec.read(buf, n, buf.size - n); if (r <= 0) break; n += r }
                    if (muted) buf.fill(0)
                    enc.encode(buf) { pkt -> send(seq++, pkt) } }
            } finally { runCatching { rec.stop() }; rec.release(); aec?.release(); ns?.release(); enc.close() }
        }
        play = thread(name = "pcv-playout", priority = Thread.MAX_PRIORITY) {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(OpusParams.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(OpusParams.FRAME * 2 * 3).setTransferMode(AudioTrack.MODE_STREAM).build()
            val dec = OpusDecoder(); val silence = ShortArray(OpusParams.FRAME)
            try { track.play()
                while (running) {
                    val pcm = when (val o = jb.tick(System.nanoTime() / 1_000_000)) { is JitterBuffer.Out.Play -> dec.decode(o.payload) ?: silence; else -> silence }
                    track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                }
            } finally { runCatching { track.stop() }; track.release(); dec.close() }
        }
    }

    fun stop() { running = false; cap?.join(500); play?.join(500) }
}

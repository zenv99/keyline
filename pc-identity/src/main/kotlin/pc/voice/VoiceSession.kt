package pc.voice

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.*
import pc.security.TorOnlyCallPolicy
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * An established private-call stream (after [VoiceHandshake]). Full duplex: [sendAudio] from the capture/encode loop,
 * received audio goes to [Listener.onAudio] (normally into a [JitterBuffer]). Pings every [pingMs] measure RTT and keep
 * the stream alive; no data for [deadAfterMs] = dropped (Tor circuit gone), reported once via [Listener.onDropped].
 */
class VoiceSession(private val socket: Socket, private val keys: SessionKeys, private val listener: Listener,
                   val pingMs: Long = 500, val deadAfterMs: Long = 3_000, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) : AutoCloseable {
    interface Listener {
        fun onAudio(audioSeq: Long, senderMs: Long, payload: ByteArray) {}
        fun onRtt(ms: Long) {}
        /** [cause]: "bye" (peer hung up), "timeout", "io", or "crypto" (authentication failure = ENCRYPTION_FAILED). */
        fun onDropped(cause: String) {}
    }
    private val t0 = clock()
    private val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private val inp = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val closed = AtomicBoolean(false)
    @Volatile private var lastRx = clock()
    @Volatile var lastRttMs: Long? = null; private set
    var framesSent = 0L; private set
    var framesReceived = 0L; private set
    fun nowMs() = clock() - t0

    init {
        socket.tcpNoDelay = true
        thread(isDaemon = true, name = "pcv-rx") { rxLoop() }
        thread(isDaemon = true, name = "pcv-ping") { while (!closed.get()) {
            Thread.sleep(pingMs); if (closed.get()) break
            if (clock() - lastRx > deadAfterMs) { drop("timeout"); break }
            runCatching { send(FrameType.PING, long8(clock())) }.onFailure { drop("io") } } }
    }

    private fun long8(v: Long) = ByteArray(8) { (v ushr (56 - 8 * it)).toByte() }
    private fun readLong(b: ByteArray, o: Int = 0): Long { var v = 0L; for (i in 0 until 8) v = (v shl 8) or (b[o + i].toLong() and 0xFF); return v }

    @Synchronized private fun send(type: Int, payload: ByteArray) {
        VoiceHandshake.writeFrame(out, keys.send.seal(nowMs().toInt(), type, payload)); out.flush()
    }

    /** One encoded audio frame (Opus, 20 ms). [captureMs] = when it was captured, on this session's clock ([nowMs]). */
    fun sendAudio(audioSeq: Long, payload: ByteArray): Boolean {
        if (closed.get()) return false
        val p = ByteArray(8 + payload.size); long8(audioSeq).copyInto(p); payload.copyInto(p, 8)
        return runCatching { send(FrameType.AUDIO, p); framesSent++ }.onFailure { drop("io") }.isSuccess
    }

    private fun rxLoop() {
        try {
            while (!closed.get()) {
                val f = keys.recv.open(VoiceHandshake.readFrame(inp)); lastRx = clock()
                when (f.type) {
                    FrameType.AUDIO -> { framesReceived++; listener.onAudio(readLong(f.payload), f.senderMs.toLong(), f.payload.copyOfRange(8, f.payload.size)) }
                    FrameType.PING -> runCatching { send(FrameType.PONG, f.payload) }
                    FrameType.PONG -> { val r = clock() - readLong(f.payload); lastRttMs = r; listener.onRtt(r) }
                    FrameType.BYE -> { drop("bye"); return }
                    else -> throw VoiceCryptoException("unexpected frame type ${f.type}")
                }
            }
        } catch (e: VoiceCryptoException) { drop("crypto") } catch (e: Exception) { drop("io") }
    }

    private fun drop(cause: String) { if (closed.compareAndSet(false, true)) { runCatching { socket.close() }; listener.onDropped(cause) } }
    val isOpen get() = !closed.get()

    /** Drop the stream without a goodbye (tests: simulates a dead circuit / app killed). */
    fun abort() { closed.set(true); runCatching { socket.close() } }

    /** Hang up cleanly. */
    override fun close() { if (!closed.get()) { runCatching { send(FrameType.BYE, ByteArray(0)) }; closed.set(true); runCatching { socket.close() } } }

    companion object {
        /** Caller: connect to the offer's onion through Tor's SOCKS port, retrying until [budgetMs]. null = didn't make it. */
        fun dial(offer: OnionOffer, socksHost: String, socksPort: Int, budgetMs: Long, listener: Listener, retryDelayMs: Long = 150): Pair<VoiceSession?, Long> {
            val t0 = System.nanoTime(); fun el() = (System.nanoTime() - t0) / 1_000_000
            var last: Exception? = null
            while (el() < budgetMs) {
                val s = Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress(socksHost, socksPort)))
                try {
                    s.connect(InetSocketAddress.createUnresolved(offer.onion, offer.port), (budgetMs - el()).toInt().coerceAtLeast(1))
                    s.soTimeout = (budgetMs - el()).toInt().coerceAtLeast(500)
                    val k = VoiceHandshake.caller(offer, DataInputStream(s.getInputStream()), DataOutputStream(s.getOutputStream()))
                    s.soTimeout = 0
                    return VoiceSession(s, k, listener) to el()
                } catch (e: VoiceCryptoException) { runCatching { s.close() }; throw e }
                catch (e: Exception) { last = e; runCatching { s.close() }; Thread.sleep(retryDelayMs.coerceAtMost((budgetMs - el()).coerceAtLeast(0))) }
            }
            return null to el()
        }
    }
}

/**
 * Callee: a fresh onion service for this call, backed by a loopback listener. Put [offer] into the SimpleX call offer,
 * then [accept]. Connections with the wrong tag/psk are rejected and we keep listening until the deadline.
 */
/**
 * Keyline 1.0.5, Tor only (TorOnlyCallPolicy): dial in [attemptMs] windows within [budgetMs], retrying every [retryMs], and
 * purge Tor's HS client state between windows so HSDirs that missed the descriptor earlier are asked again. Returns the
 * session (or null), ms used, and the number of windows.
 */
object TorOnlyDial {
    fun dial(offer: OnionOffer, socksHost: String, socksPort: Int, listener: VoiceSession.Listener, tor: OnionControl?,
             budgetMs: Long = TorOnlyCallPolicy.DIAL_BUDGET_MS, attemptMs: Long = TorOnlyCallPolicy.DIAL_ATTEMPT_MS,
             retryMs: Long = TorOnlyCallPolicy.DIAL_RETRY_MS): Triple<VoiceSession?, Long, Int> {
        val t0 = System.nanoTime(); fun el() = (System.nanoTime() - t0) / 1_000_000
        var windows = 0
        while (el() < budgetMs) {
            if (windows > 0) tor?.purgeHsClientState()
            windows++
            val (s, _) = VoiceSession.dial(offer, socksHost, socksPort, minOf(attemptMs, budgetMs - el()), listener, retryMs)
            if (s != null) return Triple(s, el(), windows)
        }
        return Triple(null, el(), windows)
    }
}

class OnionHost(private val tor: OnionControl, val virtualPort: Int = 443) : AutoCloseable {
    private val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
    val onion: String = tor.addOnion(virtualPort, server.localPort)
    val offer: OnionOffer = OnionOffer.create(onion, virtualPort)
    var rejected = 0; private set

    fun awaitPublished(timeoutMs: Long) = tor.awaitPublished(onion, timeoutMs)

    /**
     * Keyline 1.0.5, Tor only (TorOnlyCallPolicy): wait for the first HSDir upload, then for [minUploads] uploads or
     * [settleMs] more, all within [timeoutMs]. Returns ms waited, or null if not even one upload was confirmed (the
     * caller must then NOT send the offer). If the Tor instance doesn't report upload counts, the first upload + settle applies.
     */
    fun awaitPublishedTorOnly(timeoutMs: Long = TorOnlyCallPolicy.PUBLISH_WAIT_MS, minUploads: Int = TorOnlyCallPolicy.PUBLISH_MIN_UPLOADS,
                              settleMs: Long = TorOnlyCallPolicy.PUBLISH_SETTLE_MS): Long? {
        val t0 = System.nanoTime(); fun el() = (System.nanoTime() - t0) / 1_000_000
        tor.awaitPublished(onion, timeoutMs) ?: return null
        val settleEnd = el() + settleMs
        while (el() < settleEnd && el() < timeoutMs) {
            val n = tor.uploadCount(onion); if (n >= minUploads) break
            Thread.sleep(100)
        }
        return el()
    }

    @Volatile private var closedHost = false
    fun accept(timeoutMs: Long, listener: VoiceSession.Listener): VoiceSession? {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val left = (deadline - System.nanoTime()) / 1_000_000; if (left <= 0) return null
            server.soTimeout = left.toInt()
            val s = try { server.accept() } catch (e: SocketTimeoutException) { return null } catch (e: SocketException) { return null }
            try { s.soTimeout = 10_000
                val k = VoiceHandshake.callee(offer, DataInputStream(s.getInputStream()), DataOutputStream(s.getOutputStream()))
                s.soTimeout = 0; return VoiceSession(s, k, listener)
            } catch (e: Exception) { rejected++; runCatching { s.close() } }
        }
    }

    override fun close() { if (!closedHost) { closedHost = true; tor.delOnion(onion); runCatching { server.close() } } }
}

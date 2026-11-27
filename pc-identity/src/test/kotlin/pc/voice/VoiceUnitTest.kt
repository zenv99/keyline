package pc.voice

import org.junit.jupiter.api.Test
import pc.security.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.*

class VoiceUnitTest {
    private val onion = "a".repeat(56) + ".onion"

    private fun pair(offerC: OnionOffer, offerS: OnionOffer, lC: VoiceSession.Listener, lS: VoiceSession.Listener): Pair<Result<VoiceSession>, Result<VoiceSession>> {
        val ss = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val srv = CompletableFuture.supplyAsync { val s = ss.accept(); s.soTimeout = 3000; runCatching { VoiceSession(s, VoiceHandshake.callee(offerS, DataInputStream(s.getInputStream()), DataOutputStream(s.getOutputStream())).also { s.soTimeout = 0 }, lS) }.onFailure { s.close() } }
        val c = Socket(ss.inetAddress, ss.localPort); c.soTimeout = 3000
        val cr = runCatching { VoiceSession(c, VoiceHandshake.caller(offerC, DataInputStream(c.getInputStream()), DataOutputStream(c.getOutputStream())).also { c.soTimeout = 0 }, lC) }
        if (cr.isFailure) c.close()
        val sr = srv.get(5, TimeUnit.SECONDS); ss.close(); return cr to sr
    }

    @Test fun offer_text_roundtrip_and_rejects_junk() {
        val o = OnionOffer.create(onion, 443)
        assertEquals(o, OnionOffer.parse(o.toText())); assertTrue(OnionOffer.isOffer(o.toText()))
        assertNull(OnionOffer.parse("pc-onion-v1:evil.com:443:AAAA:BBBB")); assertNull(OnionOffer.parse("v=0\r\no=- 1 2 IN IP4 127.0.0.1"))
    }

    @Test fun handshake_audio_both_ways_ping_and_bye() {
        val o = OnionOffer.create(onion, 443)
        val gotC = LinkedBlockingQueue<Pair<Long, ByteArray>>(); val gotS = LinkedBlockingQueue<Pair<Long, ByteArray>>(); val dropped = LinkedBlockingQueue<String>(); val rtt = LinkedBlockingQueue<Long>()
        val (c, s) = pair(o, o, object : VoiceSession.Listener { override fun onAudio(a: Long, ms: Long, p: ByteArray) { gotC.put(a to p) }; override fun onRtt(ms: Long) { rtt.put(ms) } },
            object : VoiceSession.Listener { override fun onAudio(a: Long, ms: Long, p: ByteArray) { gotS.put(a to p) }; override fun onDropped(cause: String) { dropped.put(cause) } })
        val cs = c.getOrThrow(); val sv = s.getOrThrow()
        repeat(50) { cs.sendAudio(it.toLong(), byteArrayOf(it.toByte(), 1, 2)); sv.sendAudio(it.toLong(), byteArrayOf(9, it.toByte())) }
        repeat(50) { val (a, p) = gotS.poll(2, TimeUnit.SECONDS)!!; assertEquals(it.toLong(), a); assertContentEquals(byteArrayOf(it.toByte(), 1, 2), p) }
        repeat(50) { assertEquals(it.toLong(), gotC.poll(2, TimeUnit.SECONDS)!!.first) }
        assertNotNull(rtt.poll(3, TimeUnit.SECONDS))
        cs.close(); assertEquals("bye", dropped.poll(3, TimeUnit.SECONDS))
    }

    @Test fun wrong_psk_or_tag_fails_closed() {
        val o = OnionOffer.create(onion, 443)
        val (c, s) = pair(o.copy(psk = ByteArray(32) { 7 }), o, object : VoiceSession.Listener {}, object : VoiceSession.Listener {})
        assertTrue(c.isFailure); assertTrue(s.isFailure)
        assertIs<VoiceCryptoException>(s.exceptionOrNull() ?: c.exceptionOrNull())
        val (c2, s2) = pair(o.copy(tag = ByteArray(16)), o, object : VoiceSession.Listener {}, object : VoiceSession.Listener {})
        assertTrue(c2.isFailure && s2.isFailure)
    }

    @Test fun tampered_replayed_or_reordered_frames_are_rejected() {
        val k = ByteArray(32) { it.toByte() }; val tx = FrameCipher(k); val rx = FrameCipher(k)
        val f0 = tx.seal(1, FrameType.AUDIO, byteArrayOf(1)); val f1 = tx.seal(2, FrameType.AUDIO, byteArrayOf(2)); val f2 = tx.seal(3, FrameType.AUDIO, byteArrayOf(3))
        assertEquals(1, rx.open(f0).senderMs)
        assertFailsWith<VoiceCryptoException> { rx.open(f0) }                     // replay
        val rx2 = FrameCipher(k); rx2.open(f0); assertFailsWith<VoiceCryptoException> { rx2.open(f2) } // skipped / reordered
        val bad = f1.copyOf(); bad[3] = (bad[3].toInt() xor 1).toByte(); val rx3 = FrameCipher(k); rx3.open(f0); assertFailsWith<VoiceCryptoException> { rx3.open(bad) }
    }

    /** M1-like onion trace (case c-typical-ish): ~290 ms transit, Gaussian jitter, TCP head-of-line stalls, FIFO. */
    private fun trace(n: Int, seed: Int, base: Double = 290.0, sigma: Double = 45.0, stallP: Double = 0.008, stallMs: IntRange = 250..450): LongArray {
        val r = java.util.Random(seed.toLong()); var prev = 0L; var stallUntil = 0L
        return LongArray(n) { i -> val send = i * 20L
            if (r.nextDouble() < stallP) stallUntil = send + stallMs.random(Random(seed + i))
            val a = maxOf(prev, send + (base + r.nextGaussian() * sigma).toLong().coerceAtLeast(100), stallUntil); prev = a; a }
    }

    @Test fun jitter_buffer_beats_fixed_150ms_on_tcp_stalls() {
        val n = 15_000; val arr = trace(n, 42); val minT = (0 until n).minOf { arr[it] - it * 20L }
        val fixedLate = (0 until n).count { arr[it] - it * 20L > minT + 150 }.toDouble() / n
        val jb = JitterBuffer(); var i = 0; val delays = mutableListOf<Long>()
        var now = 0L
        while (now < arr.last() + 2000) { while (i < n && arr[i] <= now) { jb.push(i.toLong(), i * 20L, arr[i], ByteArray(40)); i++ }
            val o = jb.tick(now); if (o is JitterBuffer.Out.Play) delays += now - o.seq * 20; now += 20 }
        val st = jb.stats; val concealed = st.concealed.toDouble() / (st.played + st.concealed)
        val lost = (st.droppedLate + st.droppedCatchUp).toDouble() / n
        val p50 = delays.sorted()[delays.size / 2]; val p95 = delays.sorted()[delays.size * 95 / 100]
        println("RESULT jitter-sim fixed150 late=${"%.1f".format(fixedLate * 100)}% adaptive: concealed=${"%.2f".format(concealed * 100)}% dropped=${"%.2f".format(lost * 100)}% target=${jb.targetMs}ms playout p50=${p50}ms p95=${p95}ms holds=${st.holds}")
        assertTrue(fixedLate > 0.05, "trace must actually stress a fixed buffer")
        assertTrue(concealed < 0.02, "concealed $concealed"); assertTrue(lost < 0.03, "dropped $lost")
        assertTrue(p50 < minT + 260, "p50 $p50 vs min transit $minT")
    }

    @Test fun jitter_buffer_long_stall_is_bounded() {
        val jb = JitterBuffer(); var now = 0L
        for (s in 0 until 50) { jb.push(s.toLong(), s * 20L, s * 20L + 100, ByteArray(1)) }
        repeat(60) { jb.tick(now); now += 20 }   // played what it had; then a 2 s stall:
        repeat(100) { jb.tick(now); now += 20 }
        for (s in 50 until 200) jb.push(s.toLong(), s * 20L, now, ByteArray(1))
        repeat(300) { jb.tick(now); now += 20 }
        assertTrue(jb.stats.holds <= 2 * 20 + 1, "hold capped at maxHoldMs per gap (${jb.stats.holds})"); assertTrue(jb.stats.droppedLate > 0)
        assertTrue(jb.depthMs() <= jb.targetMs + 80)
    }

    @Test fun private_call_state_onion_first_fallback_and_downgrade() {
        val a = PrivateCallState(); a.onionResult(1800)
        assertEquals(BadgeState.SECURE, BadgeEngine.evaluate(a.inputs(keyChanged = false, millis = 5000)).state)
        val b = PrivateCallState(); b.onionResult(null)
        val rb = BadgeEngine.evaluate(b.inputs(false, 5000, CallSecurityInputs(Transport.RELAY, true, null, true, null, false, millisSinceStart = 5000)))
        assertEquals(BadgeState.PARTIAL, rb.state); assertTrue(Reason.ONION_FALLBACK in rb.reasons); assertTrue(rb.banner.isEmpty())
        a.streamDropped("timeout"); assertEquals(PrivateCallState.Phase.RECONNECTING_ONION, a.phase); a.reconnectResult(true)
        assertEquals(BadgeState.SECURE, BadgeEngine.evaluate(a.inputs(false, 9000)).state)
        a.streamDropped("io"); a.reconnectResult(false)
        val ra = BadgeEngine.evaluate(a.inputs(false, 12000, CallSecurityInputs(Transport.RELAY, true, null, true, null, false, millisSinceStart = 12000)))
        assertEquals(BadgeState.NOT_SECURE, ra.state); assertEquals(listOf(Anomaly.DOWNGRADE), ra.banner)
        val c = PrivateCallState(); c.onionResult(900); c.streamDropped("crypto")
        assertEquals(listOf(Anomaly.ENCRYPTION_FAILED), BadgeEngine.evaluate(c.inputs(false, 5000)).banner)
        val d = PrivateCallState(); d.onionResult(900); d.streamDropped("bye"); assertEquals(PrivateCallState.Phase.ENDED, d.phase)
    }
}

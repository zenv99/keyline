package pc.voice

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import pc.security.CallPathPolicy
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.*

/**
 * M6, item 15 (Zen approved): private-call voice over the PUBLIC Tor network. Two separate local tor daemons on the box:
 * tor A hosts the callee's onion (control port), tor B is the caller's client (SOCKS + control port for NEWNYM).
 * No emulated delay. Env: PC_PUBLIC_TOR=1 PC_TOR_CONTROL / PC_TOR_COOKIE (A), PC_SOCKS_PORT + PC_TOR_CONTROL_B / PC_TOR_COOKIE_B (B).
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class PublicTorVoiceIT {
    private fun env(k: String) = System.getenv(k)
    private val on = env("PC_PUBLIC_TOR") == "1"
    private val socks get() = env("PC_SOCKS_PORT")!!.toInt()
    private val results = File(env("PC_RESULTS_DIR") ?: "build/m6-results").apply { mkdirs() }
    private val seconds = env("PC_VOICE_SECONDS")?.toInt() ?: 30
    private fun ctl(k: String, c: String) = env(k)!!.let { TorControl(it.substringBefore(':'), it.substringAfter(':').toInt(), File(env(c)!!)) }
    private fun torA() = ctl("PC_TOR_CONTROL", "PC_TOR_COOKIE")
    private fun torB() = ctl("PC_TOR_CONTROL_B", "PC_TOR_COOKIE_B")
    private fun need() = assumeTrue(on, "public Tor run only (PC_PUBLIC_TOR=1)")
    private val budget = CallPathPolicy.ONION_TIMEOUT_MS
    private val nop = object : VoiceSession.Listener {}

    private fun pct(l: List<Long>, p: Int) = l.sorted().let { if (it.isEmpty()) -1 else it[(it.size * p / 100).coerceAtMost(it.size - 1)] }
    private fun json(v: Any?): String = when (v) { null -> "null"; is String -> "\"$v\""; is Map<*, *> -> v.entries.joinToString(",", "{", "}") { "\"${it.key}\":" + json(it.value) }
        is List<*> -> v.joinToString(",", "[", "]") { json(it) }; is Double -> "%.2f".format(java.util.Locale.ROOT, v); else -> v.toString() }
    private fun summary(l: List<Long>) = mapOf("n" to l.size, "min" to (l.minOrNull() ?: -1), "p50" to pct(l, 50), "p90" to pct(l, 90), "max" to (l.maxOrNull() ?: -1))

    /** Clears tor B's onion-descriptor cache and marks circuits dirty, so the next dial is a cold client (as on a fresh phone). */
    private fun coldClient(b: TorControl) { b.cmd("SIGNAL NEWNYM"); Thread.sleep(10_500) }

    /** Accept loop on the callee side for a measurement dial; returns once one caller got through. */
    private fun acceptOne(host: OnionHost, ms: Long) = thread { runCatching { host.accept(ms, nop)?.abort() } }

    @Test @Order(1) fun cold_fresh_onion_per_call() {
        need()
        val rows = mutableListOf<Map<String, Any?>>()
        torA().use { a -> torB().use { b -> repeat((env("PC_COLD_N") ?: "5").toInt()) { i ->
            coldClient(b)
            OnionHost(a).use { host ->
                val pub = host.awaitPublished(120_000)
                val acc = acceptOne(host, 180_000)
                // what the app does today: 6 s budget straight after the offer arrives
                val (s1, ms1) = VoiceSession.dial(host.offer, "127.0.0.1", socks, budget, nop); s1?.close()
                // how long until the fresh onion is actually reachable (keep retrying)
                val tr = System.nanoTime(); var reach: Long? = if (s1 != null) ms1 else null
                if (s1 == null) { val (s2, _) = VoiceSession.dial(host.offer, "127.0.0.1", socks, 150_000, nop); s2?.close(); if (s2 != null) reach = ms1 + (System.nanoTime() - tr) / 1_000_000 }
                acc.join(5_000)
                val row = mapOf("i" to i, "publish_ms" to pub, "within_6s" to (s1 != null), "dial_ms_if_ok" to (if (s1 != null) ms1 else null), "reachable_after_offer_ms" to reach)
                println("RESULT cold $i " + json(row)); rows += row
            } } } }
        File(results, "public-cold.json").writeText(json(mapOf("budget_ms" to budget, "rows" to rows,
            "within_6s" to rows.count { it["within_6s"] == true }, "reachable_ms" to summary(rows.mapNotNull { it["reachable_after_offer_ms"] as Long? }),
            "publish_ms" to summary(rows.mapNotNull { it["publish_ms"] as Long? }))) + "\n")
    }

    @Test @Order(2) fun warm_onion_cold_client_dials() {
        need()
        val dials = mutableListOf<Long?>()
        torA().use { a -> torB().use { b -> OnionHost(a).use { host ->
            host.awaitPublished(120_000)
            val acc0 = acceptOne(host, 200_000); val (s0, _) = VoiceSession.dial(host.offer, "127.0.0.1", socks, 180_000, nop); s0?.close(); acc0.join(5_000)
            assertNotNull(s0, "onion never became reachable"); Thread.sleep(30_000) // descriptor now on all HSDirs
            repeat((env("PC_WARM_N") ?: "10").toInt()) { i ->
                coldClient(b); val acc = acceptOne(host, 30_000)
                val (s, ms) = VoiceSession.dial(host.offer, "127.0.0.1", socks, 30_000, nop); s?.close(); acc.join(5_000)
                dials += if (s != null) ms else null; println("RESULT warm $i dial=${if (s != null) "$ms ms" else "FAILED (30 s)"} within6s=${s != null && ms <= budget}")
            }
        } } }
        val ok = dials.filterNotNull()
        File(results, "public-warm.json").writeText(json(mapOf("budget_ms" to budget, "dials_ms" to dials, "within_6s" to ok.count { it <= budget }, "failed" to dials.count { it == null }, "dial_ms" to summary(ok))) + "\n")
    }

    class Dir(val name: String) : VoiceSession.Listener {
        val sentAt = ConcurrentHashMap<Long, Long>(); val got = ConcurrentHashMap<Long, ByteArray>(); val transit = ConcurrentHashMap<Long, Long>()
        val jb = JitterBuffer(); val played = mutableListOf<Long>(); val m2e = mutableListOf<Long>(); val rtt = CopyOnWriteArrayList<Long>()
        override fun onAudio(audioSeq: Long, senderMs: Long, payload: ByteArray) {
            val now = System.nanoTime() / 1_000_000; got[audioSeq] = payload; sentAt[audioSeq]?.let { transit[audioSeq] = now - it }; jb.push(audioSeq, senderMs, now, payload) }
        override fun onRtt(ms: Long) { rtt += ms }
    }

    @Test @Order(3) fun full_duplex_opus_calls_over_public_tor() {
        need()
        val clip = OggOpus.makeTestClip(results, seconds)?.let { OggOpus.read(it) }
        val calls = mutableListOf<Map<String, Any?>>()
        torA().use { a -> torB().use { b -> OnionHost(a).use { host ->
            host.awaitPublished(120_000)
            val acc0 = acceptOne(host, 200_000); val (s0, _) = VoiceSession.dial(host.offer, "127.0.0.1", socks, 180_000, nop); s0?.close(); acc0.join(5_000); assertNotNull(s0)
            repeat((env("PC_CALLS_N") ?: "3").toInt()) { i ->
                coldClient(b)
                val c2s = Dir("caller->callee"); val s2c = Dir("callee->caller")
                val accd = arrayOfNulls<VoiceSession>(1); val th = thread { accd[0] = host.accept(60_000, c2s) }
                val (caller, dialMs) = VoiceSession.dial(host.offer, "127.0.0.1", socks, 60_000, s2c); th.join(60_000)
                assertNotNull(caller); val callee = assertNotNull(accd[0])
                val n = seconds * 50; val frames = clip?.packets ?: List(n) { ByteArray(40) { k -> (it + k).toByte() } }
                val done = CountDownLatch(4)
                fun sender(s: VoiceSession, d: Dir) = thread { val t0 = System.nanoTime()
                    for (k in 0 until n) { val due = t0 + k * 20_000_000L; while (System.nanoTime() < due) Thread.sleep(0, 200_000)
                        d.sentAt[k.toLong()] = System.nanoTime() / 1_000_000; s.sendAudio(k.toLong(), frames[k % frames.size]) }; done.countDown() }
                fun player(d: Dir) = thread { val t0 = System.nanoTime(); var k = 0L
                    while (true) { val now = System.nanoTime() / 1_000_000; val o = d.jb.tick(now)
                        if (o is JitterBuffer.Out.Play) { d.played += o.seq; d.sentAt[o.seq]?.let { d.m2e += now - it + 40 } }
                        if ((System.nanoTime() - t0) > (seconds + 20) * 1_000_000_000L) break
                        if (d.played.isNotEmpty() && d.played.last() >= n - 1) break
                        k++; val due = t0 + k * 20_000_000L; while (System.nanoTime() < due) Thread.sleep(0, 200_000) }; done.countDown() }
                sender(caller!!, c2s); sender(callee, s2c); player(c2s); player(s2c)
                assertTrue(done.await(seconds + 60L, TimeUnit.SECONDS)); caller.close(); Thread.sleep(300); callee.abort()
                val dirs = listOf(c2s, s2c).associate { d -> val tr = d.transit.values.toList(); val st = d.jb.stats
                    // transit = one-way delay; jitter = mean |Δtransit| between consecutive frames (RFC 3550-style, ms)
                    val seq = (0 until n).mapNotNull { d.transit[it.toLong()] }; val jit = if (seq.size > 1) seq.zipWithNext { x, y -> kotlin.math.abs(y - x) }.average() else -1.0
                    d.name to mapOf("sent" to n, "received" to d.got.size, "loss_pct" to 100.0 * (n - d.got.size) / n, "transit_p50" to pct(tr, 50), "transit_p95" to pct(tr, 95), "transit_p99" to pct(tr, 99), "transit_max" to pct(tr, 100),
                        "jitter_ms" to jit, "concealed_pct" to 100.0 * st.concealed / (st.played + st.concealed).coerceAtLeast(1), "late_dropped_pct" to 100.0 * (st.droppedLate + st.droppedCatchUp) / n,
                        "jb_target_ms" to d.jb.targetMs, "m2e_p50" to pct(d.m2e, 50), "m2e_p95" to pct(d.m2e, 95)) }
                val rtts = s2c.rtt.toList()
                val row = mapOf("call" to i, "dial_ms" to dialMs, "rtt" to summary(rtts), "directions" to dirs)
                println("RESULT call $i " + json(row)); calls += row
            } } } }
        File(results, "public-voice.json").writeText("[" + calls.joinToString(",\n") { json(it) } + "]\n")
    }

    @Test @Order(4) fun fallback_and_midcall_on_public_tor() {
        need()
        val offline = OnionOffer.create(OnionVoiceIT.validOfflineOnion(), 443)
        val (s, ms) = VoiceSession.dial(offline, "127.0.0.1", socks, budget, nop); assertNull(s)
        println("RESULT public fallback: valid-but-offline onion -> relay decision after $ms ms (budget $budget)")
        var detect = -1L; var rec: Long? = null; var down = -1L
        torA().use { a -> OnionHost(a).use { host ->
            host.awaitPublished(120_000)
            val acc0 = arrayOfNulls<VoiceSession>(1); val dropped = CountDownLatch(1)
            var th = thread { acc0[0] = host.accept(200_000, nop) }
            val (c, _) = VoiceSession.dial(host.offer, "127.0.0.1", socks, 180_000, object : VoiceSession.Listener { override fun onDropped(cause: String) { dropped.countDown() } })
            th.join(10_000); assertNotNull(c)
            val st = PrivateCallState(); val tk = System.nanoTime(); acc0[0]!!.abort(); assertTrue(dropped.await(20, TimeUnit.SECONDS)); detect = (System.nanoTime() - tk) / 1_000_000; st.streamDropped("io")
            th = thread { acc0[0] = host.accept(st.reconnectBudgetMs + 1_000, nop) }
            val (c2, rms) = VoiceSession.dial(host.offer, "127.0.0.1", socks, st.reconnectBudgetMs, nop); th.join(st.reconnectBudgetMs + 2_000); if (c2 != null) rec = rms
            c2?.abort(); acc0[0]?.abort(); host.close()
            val (c3, fms) = VoiceSession.dial(host.offer, "127.0.0.1", socks, st.reconnectBudgetMs, nop); assertNull(c3); down = fms
        } }
        println("RESULT public mid-call: drop detected in $detect ms; private reconnect ${rec?.let { "ok in $it ms" } ?: "failed"}; onion gone -> relay+DOWNGRADE after $down ms")
        File(results, "public-fallback.json").writeText(json(mapOf("budget_ms" to budget, "offline_onion_fallback_ms" to ms, "drop_detect_ms" to detect, "reconnect_ms" to rec, "downgrade_after_ms" to down)) + "\n")
    }
}

package pc.voice

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import pc.security.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.*

/**
 * End-to-end private call over Tor. M5: the PRIVATE chutney network (callee on 008h's control port, caller via 007c's SOCKS).
 * M6 (item 15 approved): the PUBLIC Tor network, two separate local tor daemons (callee tor A control port, caller tor B SOCKS),
 * no delay profile (PC_PROFILE_FILE unset), PC_VOICE_PROFILES=none,none,... = N independent calls, each with a fresh onion.
 * Real Opus frames (libopus via ffmpeg, 16 kb/s CBR, 20 ms) both ways at the same time; link delay set via m1/delayproxy profile.
 * Env: PC_TOR_CONTROL=127.0.0.1:8008 PC_TOR_COOKIE=<008h control_auth_cookie> PC_SOCKS_PORT=9007 PC_PROFILE_FILE=m1/profile-tor.json
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class OnionVoiceIT {
    private val ctl = System.getenv("PC_TOR_CONTROL"); private val cookie = System.getenv("PC_TOR_COOKIE")?.let(::File)
    private val socks = System.getenv("PC_SOCKS_PORT")?.toInt(); private val profileFile = System.getenv("PC_PROFILE_FILE")?.let(::File)
    private val results = File(System.getenv("PC_RESULTS_DIR") ?: "build/m5-results").apply { mkdirs() }
    private val seconds = System.getenv("PC_VOICE_SECONDS")?.toInt() ?: 20
    private fun tor() = TorControl(ctl!!.substringBefore(':'), ctl.substringAfter(':').toInt(), cookie)
    private fun need() = assumeTrue(ctl != null && socks != null, "needs private chutney tor (PC_TOR_CONTROL, PC_SOCKS_PORT)")
    private val profiles = mapOf(
        "none" to """{"base_ms": 0, "jitter_ms": 0, "stall_p": 0, "stall_ms": 0}""",
        "good" to """{"base_ms": 20, "jitter_ms": 5, "stall_p": 0.0005, "stall_ms": 200}""",
        "typical" to """{"base_ms": 35, "jitter_ms": 12, "stall_p": 0.001, "stall_ms": 250}""",
        "poor" to """{"base_ms": 60, "jitter_ms": 25, "stall_p": 0.003, "stall_ms": 400}""")
    private fun setProfile(name: String) { profileFile?.writeText(profiles.getValue(name)); Thread.sleep(1500) }

    class Direction(val name: String) : VoiceSession.Listener {
        val sentAt = ConcurrentHashMap<Long, Long>(); val got = ConcurrentHashMap<Long, ByteArray>(); val transit = ConcurrentHashMap<Long, Long>()
        val jb = JitterBuffer(); val played = mutableListOf<Long>(); val m2e = mutableListOf<Long>()
        override fun onAudio(audioSeq: Long, senderMs: Long, payload: ByteArray) {
            val now = System.nanoTime() / 1_000_000; got[audioSeq] = payload; sentAt[audioSeq]?.let { transit[audioSeq] = now - it }
            jb.push(audioSeq, senderMs, now, payload)
        }
    }

    private fun pct(l: List<Long>, p: Int) = l.sorted().let { if (it.isEmpty()) -1 else it[(it.size * p / 100).coerceAtMost(it.size - 1)] }

    private fun runCall(profile: String, clip: OggOpus.Stream?): Map<String, Any?> {
        setProfile(profile)
        tor().use { t ->
            val tSetup = System.nanoTime()
            OnionHost(t).use { host ->
                val pubMs = host.awaitPublished(90_000)
                val c2s = Direction("caller->callee"); val s2c = Direction("callee->caller")
                val accepted = arrayOfNulls<VoiceSession>(1); val acc = thread { accepted[0] = host.accept(60_000, c2s) }
                val tDial = System.nanoTime()
                val (caller, ms) = VoiceSession.dial(host.offer, "127.0.0.1", socks!!, 60_000, s2c)
                acc.join(60_000)
                val callee = accepted[0]
                assertNotNull(caller, "dial failed"); assertNotNull(callee, "accept failed")
                val withinBudget = ms <= CallPathPolicy.ONION_TIMEOUT_MS
                val n = seconds * 50
                val frames = clip?.packets ?: List(n) { ByteArray(40) { k -> (it + k).toByte() } }
                val done = CountDownLatch(4)
                fun sender(s: VoiceSession, d: Direction) = thread { val t0 = System.nanoTime()
                    for (i in 0 until n) { val due = t0 + i * 20_000_000L; while (System.nanoTime() < due) Thread.sleep(0, 200_000)
                        d.sentAt[i.toLong()] = System.nanoTime() / 1_000_000; s.sendAudio(i.toLong(), frames[i % frames.size]) }; done.countDown() }
                fun player(d: Direction) = thread { val t0 = System.nanoTime(); var k = 0L
                    while (true) { val now = System.nanoTime() / 1_000_000; val o = d.jb.tick(now)
                        if (o is JitterBuffer.Out.Play) { d.played += o.seq; d.sentAt[o.seq]?.let { d.m2e += now - it + 40 } }
                        if (d.played.size + d.jb.stats.concealed > n + 200 || (System.nanoTime() - t0) > (seconds + 15) * 1_000_000_000L) break
                        if (d.played.isNotEmpty() && d.played.last() >= n - 1) break
                        k++; val due = t0 + k * 20_000_000L; while (System.nanoTime() < due) Thread.sleep(0, 200_000) }; done.countDown() }
                sender(caller!!, c2s); sender(callee!!, s2c); player(c2s); player(s2c)
                assertTrue(done.await(seconds + 40L, TimeUnit.SECONDS))
                val rtt = caller.lastRttMs
                caller.close(); Thread.sleep(300)
                val dirs = listOf(c2s, s2c).associate { d ->
                    val tr = d.transit.values.toList(); val st = d.jb.stats
                    if (clip != null) assertTrue((0 until n).all { d.got[it.toLong()]?.contentEquals(frames[it % frames.size]) == true }, "every Opus frame must arrive bit-exact")
                    d.name to mapOf("received" to d.got.size, "sent" to n, "transit_p50" to pct(tr, 50), "transit_p95" to pct(tr, 95), "transit_p99" to pct(tr, 99), "transit_max" to pct(tr, 100),
                        "concealed_pct" to 100.0 * st.concealed / (st.played + st.concealed).coerceAtLeast(1), "dropped_pct" to 100.0 * (st.droppedLate + st.droppedCatchUp) / n,
                        "jb_target_ms" to d.jb.targetMs, "m2e_p50" to pct(d.m2e, 50), "m2e_p95" to pct(d.m2e, 95))
                }
                // write what the callee received as an Ogg file and decode it: must be identical PCM to the original clip
                var pcmMatch: Boolean? = null
                if (clip != null) { val o = File(results, "rx-$profile.opus"); OggOpus.write(o, OggOpus.Stream(clip.head, clip.tags, (0 until n).map { c2s.got[it.toLong()]!! }))
                    val ref = File(results, "ref-$n.opus"); if (!ref.exists()) OggOpus.write(ref, OggOpus.Stream(clip.head, clip.tags, (0 until n).map { frames[it % frames.size] }))
                    pcmMatch = OggOpus.decodePcmSha(o) == OggOpus.decodePcmSha(ref) && OggOpus.decodePcmSha(o) != null; assertTrue(pcmMatch!!) }
                return mapOf("profile" to profile, "publish_ms" to pubMs, "dial_ms" to ms, "dial_within_budget" to withinBudget,
                    "setup_total_ms" to (System.nanoTime() - tSetup) / 1_000_000, "rtt_ms" to rtt, "opus" to (clip != null), "pcm_identical" to pcmMatch, "directions" to dirs,
                    "dial_started_after_publish_ms" to (tDial - tSetup) / 1_000_000)
            }
        }
    }

    private fun json(v: Any?): String = when (v) { null -> "null"; is String -> "\"$v\""; is Map<*, *> -> v.entries.joinToString(",", "{", "}") { "\"${it.key}\":" + json(it.value) }
        is Double -> "%.2f".format(java.util.Locale.ROOT, v); else -> v.toString() }

    @Test @Order(1) fun real_opus_full_duplex_over_private_onion() {
        need()
        val clipFile = OggOpus.makeTestClip(results, seconds); val clip = clipFile?.let { OggOpus.read(it) }
        println("RESULT opus clip: ${clip?.packets?.size ?: 0} packets, sizes ${clip?.packets?.map { it.size }?.distinct()?.take(5)}")
        val all = (System.getenv("PC_VOICE_PROFILES") ?: "none,good,typical,poor").split(',').map { p -> runCall(p, clip).also { println("RESULT voice $p " + json(it)) } }
        File(results, "onion-voice.json").writeText("[" + all.joinToString(",\n") { json(it) } + "]\n")
        setProfile("none")
    }

    @Test @Order(2) fun unreachable_onion_falls_back_within_budget() {
        need(); setProfile("typical")
        val bogus = OnionOffer.create("b".repeat(55) + "d.onion", 443)
        val (s, ms) = VoiceSession.dial(bogus, "127.0.0.1", socks!!, CallPathPolicy.ONION_TIMEOUT_MS, object : VoiceSession.Listener {})
        assertNull(s); assertTrue(ms <= CallPathPolicy.ONION_TIMEOUT_MS + 600, "fallback took $ms ms")
        val st = PrivateCallState(); st.onionResult(null)
        val r = BadgeEngine.evaluate(st.inputs(false, 5000, CallSecurityInputs(Transport.RELAY, true, null, true, null, false, millisSinceStart = 5000)))
        assertEquals(BadgeState.PARTIAL, r.state); assertTrue(Reason.ONION_FALLBACK in r.reasons)
        // a well-formed v3 address whose key was never published (looks like a real but offline callee)
        val offline = OnionOffer.create(validOfflineOnion(), 443)
        val (s2, ms2) = VoiceSession.dial(offline, "127.0.0.1", socks!!, CallPathPolicy.ONION_TIMEOUT_MS, object : VoiceSession.Listener {})
        assertNull(s2); assertTrue(ms2 <= CallPathPolicy.ONION_TIMEOUT_MS + 600, "offline fallback took $ms2 ms")
        println("RESULT fallback: unreachable onion -> relay decision after $ms ms; valid-but-offline onion after $ms2 ms (budget ${CallPathPolicy.ONION_TIMEOUT_MS})")
        File(results, "fallback.json").writeText("{\"fallback_ms\":$ms,\"offline_fallback_ms\":$ms2,\"budget_ms\":${CallPathPolicy.ONION_TIMEOUT_MS}}\n"); setProfile("none")
    }

    companion object { @JvmStatic fun validOfflineOnion(): String {
        val pub = org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(java.security.SecureRandom()).generatePublicKey().encoded
        val d = org.bouncycastle.jcajce.provider.digest.SHA3.Digest256().digest(".onion checksum".toByteArray() + pub + byteArrayOf(3))
        val raw = pub + d.copyOf(2) + byteArrayOf(3); val a = "abcdefghijklmnopqrstuvwxyz234567"; val sb = StringBuilder(); var buf = 0; var bits = 0
        for (b in raw) { buf = (buf shl 8) or (b.toInt() and 0xff); bits += 8; while (bits >= 5) { sb.append(a[(buf shr (bits - 5)) and 31]); bits -= 5 } }
        return sb.toString() + ".onion"
    } }

    @Test @Order(3) fun mid_call_drop_reconnects_or_raises_downgrade_and_wrong_key_fails_closed() {
        need(); setProfile("good")
        tor().use { t -> OnionHost(t).use { host ->
            host.awaitPublished(90_000)
            val st = PrivateCallState(); val dropped = CountDownLatch(1); var cause = ""
            val acc = arrayOfNulls<VoiceSession>(1); val th = thread { acc[0] = host.accept(60_000, object : VoiceSession.Listener {}) }
            // a stranger with the onion address but not the SimpleX-delivered psk is rejected, and the host keeps listening
            assertFailsWith<VoiceCryptoException> { VoiceSession.dial(host.offer.copy(psk = ByteArray(32) { 1 }), "127.0.0.1", socks!!, 60_000, object : VoiceSession.Listener {}) }
            val (c, ms) = VoiceSession.dial(host.offer, "127.0.0.1", socks!!, 60_000, object : VoiceSession.Listener { override fun onDropped(cause0: String) { cause = cause0; dropped.countDown() } })
            th.join(60_000); assertNotNull(c); assertNotNull(acc[0]); assertTrue(host.rejected >= 1)
            st.onionResult(ms.coerceAtMost(CallPathPolicy.ONION_TIMEOUT_MS))
            assertEquals(BadgeState.SECURE, BadgeEngine.evaluate(st.inputs(false, 5000)).state)
            // (1) stream dies, peer still there -> private reconnect succeeds
            val tKill = System.nanoTime(); acc[0]!!.abort()
            assertTrue(dropped.await(10, TimeUnit.SECONDS)); val detectMs = (System.nanoTime() - tKill) / 1_000_000; st.streamDropped(cause)
            val th2 = thread { acc[0] = host.accept(10_000, object : VoiceSession.Listener {}) }
            val (c2, rms) = VoiceSession.dial(host.offer, "127.0.0.1", socks!!, st.reconnectBudgetMs, object : VoiceSession.Listener {}); th2.join(10_000)
            st.reconnectResult(c2 != null)
            println("RESULT mid-call: drop detected in $detectMs ms ($cause); private reconnect ${if (c2 != null) "ok in $rms ms" else "failed"}")
            // (2) peer's onion gone -> reconnect fails -> relay + DOWNGRADE banner
            c2?.abort(); acc[0]?.abort(); host.close(); st.streamDropped("io")
            val (c3, fms) = VoiceSession.dial(host.offer, "127.0.0.1", socks!!, st.reconnectBudgetMs, object : VoiceSession.Listener {}); st.reconnectResult(c3 != null)
            val r = BadgeEngine.evaluate(st.inputs(false, 20_000, CallSecurityInputs(Transport.RELAY, true, null, true, null, false, millisSinceStart = 20_000)))
            assertNull(c3); assertEquals(listOf(Anomaly.DOWNGRADE), r.banner)
            println("RESULT mid-call: onion gone -> relay with DOWNGRADE banner after $fms ms")
            File(results, "midcall.json").writeText("{\"drop_detect_ms\":$detectMs,\"cause\":\"$cause\",\"reconnect_ok\":${c2 != null},\"reconnect_ms\":$rms,\"downgrade_after_ms\":$fms}\n")
        } }
        setProfile("none")
    }
}

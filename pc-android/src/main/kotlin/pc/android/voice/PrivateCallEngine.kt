package pc.android.voice

import android.content.Context
import android.os.Build
import pc.security.CallPathPolicy
import pc.voice.*

/**
 * Onion-first private calls on the phone: embedded Tor + per-call onion + Opus audio. Independent of SimpleX; the SimpleX
 * glue (PcCallFlow) carries the [OnionOffer] inside SimpleX's encrypted call offer and decides fallback.
 */
class PrivateCallEngine(ctx: Context) {
    private val app = ctx.applicationContext
    val tor = EmbeddedTor(app)
    private val prefs = app.getSharedPreferences("pc-voice", Context.MODE_PRIVATE)

    /** "Private calls over Tor" (default ON). Both phones need this build. */
    var enabled: Boolean
        get() = prefs.getBoolean("onion_default", true)
        set(v) { prefs.edit().putBoolean("onion_default", v).apply(); if (v) prewarm() }

    /** Opus encoder in MediaCodec needs Android 10+. */
    fun available() = enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Start Tor early (app start / ringing) so onion setup fits in the few-second budget. */
    fun prewarm() { if (available()) tor.start() }

    /** Callee, on ring: host the call's onion now so it's published by the time the user accepts. Blocking. */
    fun prepareHost(torTimeoutMs: Long): OnionHost? {
        if (!available() || !tor.awaitReady(torTimeoutMs)) return null
        return OnionHost(tor.control())
    }

    /** Caller: dial within the onion budget (Tor readiness counts against it). */
    fun dial(offer: OnionOffer, listener: VoiceSession.Listener, budgetMs: Long = CallPathPolicy.ONION_TIMEOUT_MS): Pair<VoiceSession?, Long> {
        val t0 = System.nanoTime(); fun el() = (System.nanoTime() - t0) / 1_000_000
        if (!available() || !tor.awaitReady(budgetMs)) return null to el()
        val (s, ms) = VoiceSession.dial(offer, "127.0.0.1", tor.socksPort, budgetMs - el(), listener)
        return s to el()
    }
}

/** Forwards stream events; audio lands in [jb]. One per call, survives private reconnects. */
class CallLink(val jb: JitterBuffer = JitterBuffer(), private val dropped: (String) -> Unit) : VoiceSession.Listener {
    override fun onAudio(audioSeq: Long, senderMs: Long, payload: ByteArray) = jb.push(audioSeq, senderMs, System.nanoTime() / 1_000_000, payload)
    override fun onDropped(cause: String) = dropped(cause)
}

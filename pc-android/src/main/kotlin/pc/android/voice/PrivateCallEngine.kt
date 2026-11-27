package pc.android.voice

import android.content.Context
import android.os.Build
import pc.security.CallPathPolicy
import pc.security.TorOnlyCallPolicy
import pc.security.TorRunPolicy
import pc.voice.*

/**
 * Onion-first private calls on the phone: embedded Tor + per-call onion + Opus audio. Independent of SimpleX; the SimpleX
 * glue (PcCallFlow) carries the [OnionOffer] inside SimpleX's encrypted call offer and decides fallback.
 */
class PrivateCallEngine(ctx: Context) {
    private val app = ctx.applicationContext
    val tor = EmbeddedTor(app)
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * "Private calls over Tor". Both phones need this build. Keyline 1.1.0 (27 Nov): OFF by default; turned on
     * together with Tor for messages by Settings > "Extra security: Tor" (KeylineTor.setExtraSecurity). Off = calls go direct
     * (upstream WebRTC through the relay) and no Tor process runs for calls.
     */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(v) { prefs.edit().putBoolean(KEY_ENABLED, v).apply(); if (v) prewarm() else demand.stopNowIfIdle() }

    companion object {
        /** SharedPreferences "pc-voice". Written only by a user action (old Private calls screen, Extra security toggle, 1.1.0 migration). */
        const val PREFS = "pc-voice"
        const val KEY_ENABLED = "onion_default"
    }

    /** Opus encoder in MediaCodec needs Android 10+. */
    fun available() = enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Keyline 1.1.0: low-RAM phone (TorRunPolicy): no prewarm, and Tor stops sooner after a call. */
    val lowRam: Boolean = runCatching {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        TorRunPolicy.isLowRam(am.isLowRamDevice, mi.totalMem, am.memoryClass) // 2.0: + memoryClass
    }.getOrDefault(false)

    /** Who needs Tor right now; Tor runs only while this is non-empty (plus a grace period). */
    val demand = TorDemand(tor) { lowRam }

    /**
     * Start Tor early so onion setup fits in the few-second budget. Keyline 1.1.0: no longer called at app start (Tor ran
     * 24/7 for a call-only feature); only when the user switches private calls on, and never on low-RAM phones.
     * Calls start Tor on ring/dial through [demand].
     */
    fun prewarm() { if (available() && TorRunPolicy.prewarmAllowed(lowRam)) demand.acquire(TorRunPolicy.Reason.CALL).also { demand.release(TorRunPolicy.Reason.CALL) } }

    /** Callee, on ring: host the call's onion now so it's published by the time the user accepts. Blocking. */
    fun prepareHost(torTimeoutMs: Long): OnionHost? {
        if (!available() || !tor.awaitReady(torTimeoutMs)) return null
        return OnionHost(tor.control())
    }

    /**
     * Keyline 1.0.5, Tor only (TorOnlyCallPolicy): dial in windows within [budgetMs], purging Tor's HS client state between
     * windows. Tor readiness counts against the budget. Returns (session or null, ms, windows).
     */
    fun dialTorOnly(offer: OnionOffer, listener: VoiceSession.Listener, budgetMs: Long = TorOnlyCallPolicy.DIAL_BUDGET_MS): Triple<VoiceSession?, Long, Int> {
        val t0 = System.nanoTime(); fun el() = (System.nanoTime() - t0) / 1_000_000
        if (!available() || !tor.awaitReady(budgetMs)) return Triple(null, el(), 0)
        val ctl = runCatching { tor.control() }.getOrNull()
        val (s, _, w) = TorOnlyDial.dial(offer, "127.0.0.1", tor.socksPort, listener, ctl, budgetMs - el())
        return Triple(s, el(), w)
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

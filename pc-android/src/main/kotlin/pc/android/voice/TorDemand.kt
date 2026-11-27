package pc.android.voice

import android.os.SystemClock
import kotlinx.coroutines.*
import pc.security.TorRunPolicy
import pc.security.TorRunPolicy.Action
import pc.security.TorRunPolicy.Reason

/**
 * Keyline 1.1.0: runs the embedded Tor only while something needs it (TorRunPolicy). Reasons are counted, so a call that
 * starts while Tor is on for messages doesn't stop Tor when it ends. When the last need goes away, Tor stays up (going
 * dormant by itself, DormantClientTimeout) for the grace period, then is stopped. No wake locks and no alarms: the stop
 * check runs on a coroutine delay, which simply runs late if the phone is asleep.
 */
class TorDemand(private val tor: EmbeddedTor, private val lowRam: () -> Boolean) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val counts = HashMap<Reason, Int>()
    private var lastNeedAt = SystemClock.elapsedRealtime()
    private var stopJob: Job? = null

    @Synchronized fun needs(): Set<Reason> = counts.filterValues { it > 0 }.keys

    @Synchronized fun acquire(reason: Reason) {
        counts[reason] = (counts[reason] ?: 0) + 1
        stopJob?.cancel(); stopJob = null
        tor.start(); tor.wakeUp()
    }

    @Synchronized fun release(reason: Reason) {
        val n = (counts[reason] ?: 0) - 1
        if (n <= 0) counts.remove(reason) else counts[reason] = n
        if (counts.isEmpty()) {
            lastNeedAt = SystemClock.elapsedRealtime()
            // Keyline 2.0: the call (or check) that needed Tor is over: dormant now, stopped after the grace period.
            // A new ring or dial calls acquire(), which sends ACTIVE first, so a later call is not affected.
            if (TorRunPolicy.dormantWhenIdle(needs())) tor.sleep()
            scheduleStop()
        }
    }

    /** Keyline 2.0: memory pressure (TorRunPolicy.stopIdleOnTrim): stop an idle Tor now. Never stops a Tor that is needed. */
    @Synchronized fun onTrimMemory(level: Int) {
        if (TorRunPolicy.stopIdleOnTrim(level)) stopNowIfIdle()
    }

    /** Set/clear a reason that is either on or off (messaging: Tor on/off for messages). */
    @Synchronized fun hold(reason: Reason, on: Boolean) {
        val has = (counts[reason] ?: 0) > 0
        if (on && !has) acquire(reason) else if (!on && has) { counts[reason] = 1; release(reason) }
    }

    /** Keyline 1.1.0: Extra security turned off: stop Tor now unless a call (or anything else) still needs it. */
    @Synchronized fun stopNowIfIdle() {
        if (needs().isEmpty()) { stopJob?.cancel(); stopJob = null; tor.stop() }
    }

    private fun scheduleStop() {
        stopJob?.cancel()
        val grace = TorRunPolicy.stopGraceMs(lowRam())
        stopJob = scope.launch {
            delay(grace)
            synchronized(this@TorDemand) {
                val since = SystemClock.elapsedRealtime() - lastNeedAt
                if (TorRunPolicy.decide(needs(), since, lowRam()) == Action.STOP) tor.stop()
            }
        }
    }
}

package pc.security

import kotlin.test.*
import pc.security.TorRunPolicy.Action
import pc.security.TorRunPolicy.Reason

class TorRunPolicyTest {
    private val GiB = 1024L * 1024 * 1024

    @Test fun lowRam_flagOrUnder5GiB() {
        assertTrue(TorRunPolicy.isLowRam(true, 8 * GiB), "Android low-RAM flag wins")
        assertTrue(TorRunPolicy.isLowRam(false, (3.6 * GiB).toLong()), "4 GB phone (OPPO A60 4 GB class)")
        assertFalse(TorRunPolicy.isLowRam(false, (5.5 * GiB).toLong()), "6 GB phone reports ~5.5 GiB")
        assertFalse(TorRunPolicy.isLowRam(false, 12 * GiB))
        assertFalse(TorRunPolicy.isLowRam(false, 0), "unknown total RAM is not treated as low")
    }

    @Test fun prewarm_neverOnLowRam() {
        assertFalse(TorRunPolicy.prewarmAllowed(lowRam = true))
        assertTrue(TorRunPolicy.prewarmAllowed(lowRam = false))
    }

    @Test fun runsOnlyWhileNeeded() {
        assertEquals(Action.RUN, TorRunPolicy.decide(setOf(Reason.CALL), 0, false))
        assertEquals(Action.RUN, TorRunPolicy.decide(setOf(Reason.MESSAGING), 0, true))
        assertEquals(Action.RUN, TorRunPolicy.decide(setOf(Reason.FETCH), 0, true))
        assertEquals(Action.IDLE_GRACE, TorRunPolicy.decide(emptySet(), 60_000, false))
        assertEquals(Action.STOP, TorRunPolicy.decide(emptySet(), TorRunPolicy.STOP_GRACE_MS, false))
        assertEquals(Action.STOP, TorRunPolicy.decide(emptySet(), TorRunPolicy.STOP_GRACE_LOW_RAM_MS, true), "low RAM stops sooner")
        assertEquals(Action.IDLE_GRACE, TorRunPolicy.decide(emptySet(), TorRunPolicy.STOP_GRACE_LOW_RAM_MS, false))
    }

    @Test fun torrc_onlyDocumentedClientOptions() {
        val lines = TorRunPolicy.TORRC.trim().lines()
        assertEquals(listOf("ReducedConnectionPadding 1", "DormantClientTimeout 10 minutes", "DormantCanceledByStartup 1"), lines)
        assertFalse(TorRunPolicy.TORRC.contains("ConnectionPadding 0"), "padding reduced, not disabled")
    }
}

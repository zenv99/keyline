package pc.security

import kotlin.test.*
import pc.security.TorRunPolicy.Reason

/** Keyline 2.0 : Tor dormant after a call, idle Tor stopped under memory pressure, memoryClass gate. */
class TorRunPolicy20Test {
    @Test fun memory_class_marks_small_heaps_low_ram() {
        val eightGb = 8L * 1024 * 1024 * 1024
        assertTrue(TorRunPolicy.isLowRam(false, eightGb, 128))
        assertTrue(TorRunPolicy.isLowRam(false, eightGb, 192))
        assertFalse(TorRunPolicy.isLowRam(false, eightGb, 256))
        assertFalse(TorRunPolicy.isLowRam(false, eightGb, 0)) // unknown
        assertTrue(TorRunPolicy.isLowRam(true, eightGb, 512))
        assertFalse(TorRunPolicy.prewarmAllowed(TorRunPolicy.isLowRam(false, eightGb, 128)))
    }

    @Test fun trim_levels_that_stop_an_idle_tor() {
        assertTrue(TorRunPolicy.stopIdleOnTrim(10))  // RUNNING_LOW
        assertTrue(TorRunPolicy.stopIdleOnTrim(15))  // RUNNING_CRITICAL
        assertTrue(TorRunPolicy.stopIdleOnTrim(40))  // BACKGROUND
        assertTrue(TorRunPolicy.stopIdleOnTrim(80))  // COMPLETE
        assertFalse(TorRunPolicy.stopIdleOnTrim(5))  // RUNNING_MODERATE
        assertFalse(TorRunPolicy.stopIdleOnTrim(20)) // UI_HIDDEN: normal background, keep the call-back grace
    }

    @Test fun dormant_only_when_nothing_needs_tor() {
        assertTrue(TorRunPolicy.dormantWhenIdle(emptySet()))
        assertFalse(TorRunPolicy.dormantWhenIdle(setOf(Reason.CALL)))      // ringing or in a call
        assertFalse(TorRunPolicy.dormantWhenIdle(setOf(Reason.MESSAGING))) // Tor on for messages
        // a ringing/ongoing call is RUN, never stopped
        assertEquals(TorRunPolicy.Action.RUN, TorRunPolicy.decide(setOf(Reason.CALL), Long.MAX_VALUE, lowRam = true))
    }
}

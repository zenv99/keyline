package pc.voice

import org.junit.jupiter.api.Test
import kotlin.test.*

class CallQualityMonitorTest {
    @Test fun good_call_never_prompts() {
        val m = CallQualityMonitor()
        (0L..60L).forEach { m.sample(it * 1000, lossPct = 1.0, jitterMs = 30) }
        assertFalse(m.shouldPrompt(60_000))
    }

    @Test fun sustained_loss_prompts_and_clears() {
        val m = CallQualityMonitor()
        m.sample(1000, lossPct = 15.0); m.sample(2000, lossPct = 15.0); assertFalse(m.shouldPrompt(2000)) // one blip is not enough
        m.sample(3000, lossPct = 15.0); assertTrue(m.shouldPrompt(3000)); assertEquals(CallQualityMonitor.Reason.PACKET_LOSS, m.reason)
        (4L..20L).forEach { m.sample(it * 1000, lossPct = 0.5) }
        assertFalse(m.shouldPrompt(20_000))
    }

    @Test fun jitter_and_reconnects() {
        val j = CallQualityMonitor(); repeat(3) { j.sample(it * 1000L, jitterMs = 200) }
        assertTrue(j.shouldPrompt(2500)); assertEquals(CallQualityMonitor.Reason.JITTER, j.reason)
        val r = CallQualityMonitor(); r.reconnect(1_000); assertFalse(r.shouldPrompt(1_000))
        r.reconnect(20_000); assertTrue(r.shouldPrompt(20_000)); assertEquals(CallQualityMonitor.Reason.RECONNECTS, r.reason)
        val far = CallQualityMonitor(); far.reconnect(0); far.reconnect(45_000); assertFalse(far.shouldPrompt(45_000)) // outside 30 s window
    }

    @Test fun dismiss_snoozes() {
        val m = CallQualityMonitor(); repeat(3) { m.sample(it * 1000L, lossPct = 20.0) }
        assertTrue(m.shouldPrompt(2000)); m.dismiss(2000)
        (3L..10L).forEach { m.sample(it * 1000, lossPct = 20.0) }
        assertFalse(m.shouldPrompt(10_000))
        (11L..130L).forEach { m.sample(it * 1000, lossPct = 20.0) }
        assertTrue(m.shouldPrompt(130_000))
    }

    @Test fun onion_loss_proxy() {
        assertNull(CallQualityMonitor.lossPct(0, 0, 0))
        assertEquals(10.0, CallQualityMonitor.lossPct(45, 5, 0)!!, 0.001)
        assertEquals(20.0, CallQualityMonitor.lossPct(40, 5, 5)!!, 0.001)
    }
}

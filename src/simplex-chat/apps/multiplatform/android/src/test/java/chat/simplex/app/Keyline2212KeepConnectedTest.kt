package chat.simplex.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Keyline2212KeepConnectedTest {
  @Test fun reconnects_only_after_a_quiet_period() {
    val now = 100_000_000L
    assertFalse(KeepConnectedWorker.shouldReconnect(now, now - 60_000L))
    assertTrue(KeepConnectedWorker.shouldReconnect(now, now - KeepConnectedWorker.QUIET_MS))
    assertTrue(KeepConnectedWorker.shouldReconnect(now, 0L))
  }
}

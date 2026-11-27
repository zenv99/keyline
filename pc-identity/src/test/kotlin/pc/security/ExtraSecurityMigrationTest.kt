package pc.security

import kotlin.test.*
import pc.security.ExtraSecurityMigration.Messaging

class ExtraSecurityMigrationTest {
    private fun d(socks: Boolean, local: Boolean = true, port: Int = 9050, applied: Boolean = false, managed: Int? = null, calls: Boolean? = null) =
        ExtraSecurityMigration.decide(socks, local, port, applied, managed, calls)

    @Test fun freshInstall_off() = with(d(false)) { assertFalse(extraSecurity); assertFalse(callsOverTor); assertEquals(Messaging.NO_CHANGE, messaging) }

    @Test fun public102_noChoice_off() = with(d(false, calls = null)) { assertFalse(extraSecurity) }

    @Test fun our105Default_undone() = with(d(true, port = 37151, applied = true, managed = 37151)) {
        assertFalse(extraSecurity); assertFalse(callsOverTor); assertEquals(Messaging.TURN_OFF_OUR_DEFAULT, messaging)
    }

    @Test fun userOrbot_kept() {
        with(d(true, port = 9050)) { assertTrue(extraSecurity); assertEquals(Messaging.KEEP_USER_PROXY, messaging) }
        // 1.0.5 applyDefault saw the user's proxy already on: flag set, no managed port written
        with(d(true, port = 9050, applied = true, managed = null)) { assertTrue(extraSecurity); assertEquals(Messaging.KEEP_USER_PROXY, messaging) }
        // user re-pointed our proxy to Orbot after 1.0.5 set it up
        with(d(true, port = 9050, applied = true, managed = 37151)) { assertTrue(extraSecurity); assertEquals(Messaging.KEEP_USER_PROXY, messaging) }
    }

    @Test fun explicitPrivateCalls_on() = with(d(false, calls = true)) {
        assertTrue(extraSecurity); assertTrue(callsOverTor); assertEquals(Messaging.SET_EMBEDDED_TOR, messaging)
    }

    @Test fun explicitCallsOff_andOur105Default_off() = with(d(true, port = 1, applied = true, managed = 1, calls = false)) {
        assertFalse(extraSecurity); assertEquals(Messaging.TURN_OFF_OUR_DEFAULT, messaging)
    }

    @Test fun remoteProxy_untouched_notCounted() = with(d(true, local = false)) { assertFalse(extraSecurity); assertEquals(Messaging.NO_CHANGE, messaging) }
}

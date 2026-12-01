package pc.security

import kotlin.test.*
import pc.security.TorRouteStatus.State
import pc.security.TorRouteStatus.Owner

/** KeyLine 2.2.6: Tor shows as connected only when the proxy the core really uses is a working Tor port. */
class TorRouteStatusTest {
    private fun i(socks: Boolean = true, local: Boolean = true, port: Int = 41234, managed: Int? = 41234,
                  running: Boolean = true, ready: Boolean = true, torPort: Int = 41234, listening: Boolean? = null) =
        TorRouteStatus.Inputs(socks, local, port, managed, running, ready, torPort, listening)

    @Test fun torOff_isOff_andNoStatusLine() {
        assertEquals(State.OFF, TorRouteStatus.decide(i(socks = false)))
        assertNull(TorRouteStatus.line(i(socks = false)))
    }
    @Test fun remoteSocksProxy_isNotTorOnThisDevice() = assertEquals(State.OFF, TorRouteStatus.decide(i(local = false)))

    @Test fun embedded_ready_onSamePort_connected() {
        assertEquals(Owner.EMBEDDED, TorRouteStatus.owner(i()))
        assertEquals(State.CONNECTED, TorRouteStatus.decide(i()))
        assertEquals(TorRouteStatus.Copy.CONNECTED, TorRouteStatus.line(i()))
    }
    @Test fun embedded_bootstrapping_starting() = assertEquals(State.STARTING, TorRouteStatus.decide(i(ready = false)))
    @Test fun embedded_readyButPortNotSyncedYet_starting() = assertEquals(State.STARTING, TorRouteStatus.decide(i(torPort = 40000)))
    @Test fun embedded_notRunning_notRunning() {
        val x = i(running = false, ready = false, torPort = -1)
        assertEquals(State.NOT_RUNNING, TorRouteStatus.decide(x))
        assertEquals(TorRouteStatus.Copy.NOT_RUNNING_EMBEDDED, TorRouteStatus.line(x))
    }

    // The 2.2.4 gap: upstream "Use SOCKS proxy" at 127.0.0.1:9050, never managed by us, nothing listening (no Orbot).
    @Test fun userProxy_deadPort_isNotConnected_evenIfEmbeddedTorIsUp() {
        val x = i(port = 9050, managed = null, listening = false)
        assertEquals(Owner.USER_LOCAL, TorRouteStatus.owner(x))
        assertEquals(State.NOT_RUNNING, TorRouteStatus.decide(x))
        assertEquals(TorRouteStatus.Copy.NOT_RUNNING_USER, TorRouteStatus.line(x))
    }
    @Test fun userProxy_listening_connected() = assertEquals(State.CONNECTED, TorRouteStatus.decide(i(port = 9050, managed = 41234, listening = true)))
    @Test fun userProxy_notCheckedYet_starting() = assertEquals(State.STARTING, TorRouteStatus.decide(i(port = 9050, managed = null, listening = null)))

    @Test fun copy_neverClaimsDirectFallback() {
        listOf(TorRouteStatus.Copy.STARTING, TorRouteStatus.Copy.NOT_RUNNING_EMBEDDED, TorRouteStatus.Copy.NOT_RUNNING_USER).forEach {
            assertTrue(it.contains("Messages wait"), it)
        }
    }
}

package pc.security

import kotlin.test.*

class OnionCallGateTest {
    @Test fun torOffNeverUsesOnionEvenWithStalePrivateCallsFlag() {
        assertFalse(OnionCallGate.useOnion(privateCallsAvailable = true, torOnForMessages = false))
        assertFalse(OnionCallGate.useOnion(privateCallsAvailable = false, torOnForMessages = false))
    }
    @Test fun torOnUsesOnionOnlyWhenPrivateCallsAvailable() {
        assertTrue(OnionCallGate.useOnion(privateCallsAvailable = true, torOnForMessages = true))
        assertFalse(OnionCallGate.useOnion(privateCallsAvailable = false, torOnForMessages = true))
    }
}

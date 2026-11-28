package pc.android

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import pc.security.*

/** KeyLine 2.2: call security lines say why, and reflect this phone's VPN (never the other person's). */
class KeylineVpnCopy22Test {
    @After fun reset() { BadgeEngine.Copy.localVpnOn = false }

    private val direct = CallSecurityInputs(Transport.DIRECT, e2eConfirmed = true, keyChanged = false, millisSinceStart = 5000)

    @Test fun without_vpn_the_real_ip_is_named() {
        val r = BadgeEngine.evaluate(direct)
        assertEquals(BadgeState.PARTIAL, r.state)
        assertEquals("Encrypted end to end, directly: Ana can see your IP address.", BadgeEngine.Copy.sentence(r, "Ana"))
    }

    @Test fun with_vpn_the_vpn_ip_is_named() {
        BadgeEngine.Copy.localVpnOn = true
        val r = BadgeEngine.evaluate(direct)
        assertEquals("Encrypted end to end, directly: Ana can see your VPN's IP address, not your real one.", BadgeEngine.Copy.sentence(r, "Ana"))
    }

    @Test fun ip_lines_say_the_other_persons_vpn_cant_be_seen() {
        val lines = BadgeEngine.Copy.reasonLines(BadgeEngine.evaluate(direct), "Ana")
        assertTrue(lines.toString(), lines.contains(BadgeEngine.Copy.peerVpnNote("Ana")))
        val secureLines = BadgeEngine.Copy.reasonLines(BadgeEngine.evaluate(
            CallSecurityInputs(Transport.ONION_DIRECT, true, true, false, null, false, millisSinceStart = 5000)), "Ana")
        assertFalse(secureLines.contains(BadgeEngine.Copy.peerVpnNote("Ana")))
    }
}

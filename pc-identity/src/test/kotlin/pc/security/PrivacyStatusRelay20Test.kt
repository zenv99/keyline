package pc.security

import kotlin.test.*
import pc.security.PrivacyStatus as PS

/** KeyLine 2.0: relay off by default; no VPN + relay off + no Tor voice = amber (CHECK), never green for a VPN alone. */
class PrivacyStatusRelay20Test {
    private fun base(vpn: PS.Vpn, relay: Boolean?, tor: PS.Tor = PS.Tor.OFF) = PS.Inputs(vpn = vpn, tor = tor, relayOn = relay)
    private fun vpnRow(s: PS.Snapshot) = s.now.single { it.id == PS.RowId.VPN }

    @Test fun no_vpn_relay_off_is_check_and_shows_chip() {
        for (v in listOf(PS.Vpn.OFF, PS.Vpn.UNKNOWN)) {
            val i = base(v, relay = false)
            assertTrue(PS.callIpExposed(i))
            val s = PS.evaluate(i)
            assertEquals(PS.Rollup.CHECK, s.rollup)
            assertTrue(s.showChip, "CHECK state shows the chip")
            assertEquals(PS.Tone.CHECK, vpnRow(s).tone)
            assertNotEquals(PS.Tone.OK, vpnRow(s).tone, "unknown is never green")
        }
    }

    @Test fun vpn_on_relay_on_or_tor_voice_clears_it() {
        for (i in listOf(base(PS.Vpn.ON, false), base(PS.Vpn.OFF, true), base(PS.Vpn.UNKNOWN, true), base(PS.Vpn.OFF, false, PS.Tor.ON_MESSAGES_AND_CALLS))) {
            assertFalse(PS.callIpExposed(i), "$i")
            assertEquals(PS.Rollup.QUIET, PS.evaluate(i).rollup)
        }
        assertTrue(PS.callIpHiddenFromContact(base(PS.Vpn.OFF, true)))
        assertTrue(PS.callIpHiddenFromContact(base(PS.Vpn.OFF, false, PS.Tor.ON_MESSAGES_AND_CALLS)))
        assertFalse(PS.callIpHiddenFromContact(base(PS.Vpn.ON, false)), "a VPN alone does not hide the IP from the relay-less peer claim")
    }

    @Test fun vpn_only_keeps_existing_vpn_row_wording() {
        val s = PS.evaluate(base(PS.Vpn.ON, false))
        assertEquals(PS.Copy.ON, vpnRow(s).state)
        assertEquals(PS.Tone.OK, vpnRow(s).tone)
        val all = (s.now + s.onDevice + s.delivery).joinToString { it.name + " " + it.state }
        assertFalse(all.contains("protected", ignoreCase = true) || all.contains("Secure ", ignoreCase = false), all)
    }

    @Test fun relay_on_without_vpn_keeps_vpn_row_off_not_green() {
        val s = PS.evaluate(base(PS.Vpn.OFF, true))
        assertEquals(PS.Tone.OFF, vpnRow(s).tone)
    }

    @Test fun not_wired_keeps_old_behaviour() {
        assertFalse(PS.callIpExposed(base(PS.Vpn.OFF, null)))
        assertEquals(PS.Rollup.QUIET, PS.evaluate(base(PS.Vpn.OFF, null)).rollup)
    }
}

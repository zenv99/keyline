package pc.links

import org.junit.jupiter.api.Test
import kotlin.test.*
import pc.support.Donations

class DonationsTest {
    private val btc = "bc1qgj3ce8qeq22s37py9s6m2ksjpz9v3zhls5re3a"
    private val xmr = "42yot1mtHB1hj4763eugvF4iTFHDhc6F4M7BAHWiuRgtWEaZaqoR48YGHsTQPoVckH7SkaM1KupXaPcUXu32NaHzDUEnAzq"

    @Test fun no_addresses_unless_a_flavor_configures_them() {
        Donations.configure("", "")
        assertTrue(Donations.wallets.isEmpty()); assertFalse(Donations.available)
        assertEquals("Support", Donations.TITLE)
        assertEquals("Voluntary support to the developer. Not a purchase, not a donation, not tax-deductible, and never required.", Donations.DISCLAIMER)
    }
    @Test fun btc_and_xmr_shown() {
        Donations.configure(btc, xmr)
        val w = Donations.wallets
        assertTrue(Donations.available)
        assertEquals(listOf("BTC", "XMR"), w.map { it.ticker })
        assertTrue(w[1].uri.startsWith("monero:42yot1mt"))
        assertEquals("bitcoin:bc1qgj3ce8qeq22s37py9s6m2ksjpz9v3zhls5re3a", w[0].uri)
    }
    @Test fun checksum_rejects_typos() {
        assertTrue(Donations.bech32Ok("bc1qgj3ce8qeq22s37py9s6m2ksjpz9v3zhls5re3a"))
        assertTrue(Donations.bech32Ok("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")) // BIP-173 test vector
        assertFalse(Donations.bech32Ok("bc1qgj3ce8qeq22s37py9s6m2ksjpz9v3zhls5re3b"))
        assertFalse(Donations.bech32Ok("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t5"))
        assertTrue(Donations.moneroOk(xmr))
        assertFalse(Donations.moneroOk(xmr.replace("Azq", "Azr")))
    }
}

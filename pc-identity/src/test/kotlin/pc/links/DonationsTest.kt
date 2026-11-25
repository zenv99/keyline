package pc.links

import org.junit.jupiter.api.Test
import kotlin.test.*
import pc.support.Donations

class DonationsTest {
    @Test fun btc_and_xmr_shown() {
        val w = Donations.wallets
        assertEquals(listOf("BTC", "XMR"), w.map { it.ticker })
        assertTrue(w[1].uri.startsWith("monero:42yot1mt"))
        assertEquals("bitcoin:bc1qgj3ce8qeq22s37py9s6m2ksjpz9v3zhls5re3a", w[0].uri)
    }
    @Test fun checksum_rejects_typos() {
        assertTrue(Donations.bech32Ok("bc1qgj3ce8qeq22s37py9s6m2ksjpz9v3zhls5re3a"))
        assertTrue(Donations.bech32Ok("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")) // BIP-173 test vector
        assertFalse(Donations.bech32Ok("bc1qgj3ce8qeq22s37py9s6m2ksjpz9v3zhls5re3b"))
        assertFalse(Donations.bech32Ok("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t5"))
        assertTrue(Donations.moneroOk(Donations.XMR_ADDRESS))
        assertFalse(Donations.moneroOk(Donations.XMR_ADDRESS.replace("Azq", "Azr")))
    }
}

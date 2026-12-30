
package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jivesoftware.smack.packet.IQ
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import pc.android.bridges.ui.BridgesUiState
import pc.android.bridges.ui.ExtraBridgeState
import pc.bridge.api.BridgeKind
import org.junit.runner.RunWith
import org.jxmpp.jid.impl.JidCreate
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.GetNumberCosts
import pc.android.phonelink.GnBrowseState
import pc.android.phonelink.GnPickScreen
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*
import java.net.SocketTimeoutException

/** KeyLine 2.2.27: JMP register reply filter, provider-choice step, price per number, port-in copy, stale retry, Bridges defaults. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class Keyline227JmpRegisterFixTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // ---- 1. jabber:iq:register reply from cheogram.com/CHEOGRAM%jabber:iq:register ----
    @Test fun register_command_reply_with_resource_is_accepted_other_domains_rejected() {
        SmackJmpTransport.setup(null)
        val req = RawIq.request("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register'/>")
            .apply { to = JidCreate.from("cheogram.com"); type = IQ.Type.set }
        val f = SmackJmpRegistrar.replyFilter(req)
        val withResource = IQ.createResultIQ(req) as IQ
        withResource.from = JidCreate.from("cheogram.com/CHEOGRAM%jabber:iq:register")
        assertTrue("reply from cheogram.com/<resource> must be accepted", f.accept(withResource))
        val bare = IQ.createResultIQ(req) as IQ; bare.from = JidCreate.from("cheogram.com")
        assertTrue(f.accept(bare))
        val stranger = IQ.createResultIQ(req) as IQ; stranger.from = JidCreate.from("evil.example/CHEOGRAM%jabber:iq:register")
        assertFalse(f.accept(stranger))
        val wrongId = (IQ.createResultIQ(req) as IQ).apply { stanzaId = "other"; from = JidCreate.from("cheogram.com/x") }
        assertFalse(f.accept(wrongId))
    }

    // ---- 1b. provider-choice step ----
    private fun providerList(vararg opts: Pair<String, String>) = DataForm("form", "Choose a phone number provider", emptyList(), listOf(
        FormField("backend", FieldType.LIST_SINGLE, "Provider", required = true, options = opts.map { FormOption(it.first, it.second) }),
        FormField("FORM_TYPE", FieldType.HIDDEN, values = listOf("jabber:iq:register")),
    ))

    @Test fun provider_choice_step_picks_jmp() {
        assertEquals("backend" to "jmp.chat", JmpPrefill.providerChoice(providerList("JMP" to "jmp.chat", "Vonage SGX" to "vonage.sgx.soprani.ca", "Twilio SGX" to "twilio.sgx.soprani.ca")))
        val gateway = DataForm("form", "Register with backend", emptyList(), listOf(FormField("gateway", FieldType.JID_SINGLE, "Gateway JID")))
        assertEquals("gateway" to "jmp.chat", JmpPrefill.providerChoice(gateway))
    }

    @Test fun provider_choice_is_null_for_other_steps_or_when_jmp_is_not_offered() {
        val search = JmpXml.parseCommand(JmpFixtures.TN_SEARCH).form
        assertNull(JmpPrefill.providerChoice(search))
        val list = JmpXml.parseCommand(JmpFixtures.TN_LIST).form
        assertNull(JmpPrefill.providerChoice(list))
        assertNull(JmpPrefill.providerChoice(providerList("Vonage SGX" to "vonage.sgx.soprani.ca")))
        assertNull(JmpPrefill.providerChoice(null))
    }

    // ---- 2. port-in copy ----
    @Test fun port_in_copy_says_temporary_number_is_replaced() {
        // 2.2.33 HOSS P1-5: short copy.
        assertEquals("Get a temporary number first, then move.", PhoneLinkCopy.PORT_NEEDS_LINE)
        for (s in listOf(PhoneLinkCopy.ONB_BRING_NOTE)) {
            assertTrue(s, s.lowercase().contains("temporary jmp number"))
            assertTrue(s, s.contains("1–2 weeks"))
            assertTrue(s, s.contains("replaces it"))
            assertFalse(s, Regex("(?i)your number|\\bown\\b|lifetime").containsMatchIn(s))
        }
    }

    // ---- 3. price next to every number ----
    @Test fun price_label_for_normal_and_premium_numbers() {
        assertEquals("$4.99/mo", JmpPrefill.priceLabel(""))
        assertEquals("$4.99/mo +$50", JmpPrefill.priceLabel("+$50.00"))
        assertEquals("$4.99/mo +$2.50", JmpPrefill.priceLabel(" +$2.50 "))
        assertEquals(GetNumberCosts.JMP_MONTHLY, "$4.99/mo")
    }

    @Test fun browse_rows_show_price_next_to_each_number() {
        val normal = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
        val premium = JmpTel("+12065550100", "(206) 555-0100", "Seattle, WA", "+$50.00")
        val favs = listOf(pc.android.phonelink.jmp.JmpFavorite(normal, 2L), pc.android.phonelink.jmp.JmpFavorite(premium, 1L))
        rule.setContent { KeylineTheme {
            GnPickScreen(search = { emptyList() }, country = "US", region = "", areaCode = "", onPlace = { _, _, _ -> },
                onPick = {}, onBring = {}, onHaveCode = null, onBack = {}, favorites = favs, browse = GnBrowseState())
        } }
        rule.onNodeWithTag("kl-gn-saved-" + normal.e164 + "-price", useUnmergedTree = true).assertTextEquals("$4.99/mo")
        rule.onNodeWithTag("kl-gn-saved-" + premium.e164 + "-price", useUnmergedTree = true).assertTextEquals("$4.99/mo +$50")
    }

    @Test fun older_pick_list_shows_price_next_to_each_number() {
        val normal = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
        val premium = JmpTel("+12065550100", "(206) 555-0100", "Seattle, WA", "+$50.00")
        rule.setContent { KeylineTheme {
            pc.android.phonelink.JmpPickNumberScreen(search = { listOf(normal, premium) }, onPick = {}, onBring = {}, onBack = {}, initialQuery = "202")
        } }
        rule.waitUntil(10_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("kl-pick-price-" + normal.e164), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-pick-price-" + normal.e164, useUnmergedTree = true).assertTextEquals("$4.99/mo")
        rule.onNodeWithTag("kl-pick-price-" + premium.e164, useUnmergedTree = true).assertTextEquals("$4.99/mo +$50")
    }

    // ---- 4. stale-socket retry only for the first request ----
    private class FlakyTransport(val failOnCall: Int) : JmpTransport {
        var isConn = false; var iqCalls = 0; var disconnects = 0
        override val connected: Boolean get() = isConn
        override val ownJid: String = "alice@jabber.fr/kl"
        override var listener: JmpTransport.Listener? = null
        override fun connect(account: JmpAccount, net: JmpNet) { isConn = true; listener?.onConnected(resumed = false) }
        override fun disconnect() { disconnects++; isConn = false }
        override fun send(toJid: String, body: String, id: String) {}
        override fun sendElement(toJid: String, childXml: String, id: String) {}
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String {
            // 2.2.38: the carbons set-up request sent right after connecting is not a command request.
            if (childXml.contains("disco#info") || childXml.startsWith("<enable xmlns='urn:xmpp:carbons")) return ""
            iqCalls++
            if (iqCalls == failOnCall) throw SocketTimeoutException("timed out")
            return if (iqCalls == 1 || failOnCall == 1) JmpFixtures.TN_SEARCH
                   else "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' status='completed'/>"
        }
        override fun setActive(active: Boolean) {}
        override fun ping(): Boolean = false
    }

    private fun client(t: JmpTransport, scope: kotlinx.coroutines.CoroutineScope): JmpClient {
        val wrapper = object : pc.identity.SeedWrapper {
            override val hardwareBacked = false
            override val strongBox = false
            override fun wrap(seed: ByteArray): ByteArray = seed
            override fun unwrap(wrapped: ByteArray): ByteArray = wrapped
        }
        val vault = JmpVault(java.nio.file.Files.createTempDirectory("kl-jmp-227").toFile(), wrapper).apply { saveAccount(JmpAccount("alice@jabber.fr", "pw")) }
        return JmpClient(transport = t, vault = vault, scope = scope, io = Dispatchers.Unconfined, licensed = { true }).apply { externalKeepAlive = true }
    }

    @Test fun form_submission_timeout_is_not_resent() = runBlocking {
        val t = FlakyTransport(failOnCall = 2)
        val c = client(t, this); c.start()
        val first = c.command(JmpNodes.REGISTER)
        val err = runCatching { c.command(JmpNodes.REGISTER, first, CmdAction.NEXT, mapOf("q" to listOf("2025166"))) }.exceptionOrNull()
        assertTrue("got " + err, err is SocketTimeoutException)
        assertEquals("form submission must not be re-sent", 2, t.iqCalls)
        assertEquals(0, t.disconnects)
        c.stop()
    }

    @Test fun first_request_timeout_still_reconnects_and_retries() = runBlocking {
        val t = FlakyTransport(failOnCall = 1)
        val c = client(t, this); c.start()
        c.command(JmpNodes.REGISTER)
        assertEquals(2, t.iqCalls)
        assertEquals(1, t.disconnects)
        c.stop()
    }

    // ---- 4b. Bridges defaults ----
    @Test fun bridges_route_through_tor_defaults_off() {
        // 2.2.55: "Route through Tor" starts OFF on bridge setup.
        assertFalse(BridgesUiState().useTorProxy)
        assertFalse(BridgesUiState().whatsappUseTorProxy)
        assertFalse(BridgesUiState().signalUseTorProxy)
        assertFalse(ExtraBridgeState(BridgeKind.SLACK).useTorProxy)
    }
}

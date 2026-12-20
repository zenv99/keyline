package pc.android

import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.junit.Assert.*
import org.junit.Test
import org.jxmpp.jid.impl.JidCreate
import pc.android.phonelink.jmp.*
import pc.android.phonelink.regEmailOk
import pc.android.phonelink.regPayUrl

/** 2.2.22 vc458: E-REG-INFO / E-REG-SUB root cause. XEP-0077 registration runs before sign-in, so c.user == null. */
class JmpSignupRegInfo458Test {
    private fun conn(): XMPPTCPConnection = XMPPTCPConnection(
        XMPPTCPConnectionConfiguration.builder().setXmppDomain("jabber.fr").setHost("127.0.0.1").setPort(5222).build())

    private fun req(type: IQ.Type, child: String): RawIq =
        RawIq.request(child).apply { to = JidCreate.from("jabber.fr"); this.type = type }

    @Test fun rawIq_requests_build_for_get_and_submit() {
        SmackJmpTransport.setup(null)
        val get = req(IQ.Type.get, JmpIbr.GET)
        assertEquals("query", get.childElementName)
        assertEquals("jabber:iq:register", get.childElementNamespace)
        assertTrue(get.toXML(org.jivesoftware.smack.packet.XmlEnvironment.EMPTY).toString().contains("jabber:iq:register"))
        val set = req(IQ.Type.set, JmpIbr.submit("alice", "secret123"))
        val xml = set.toXML(org.jivesoftware.smack.packet.XmlEnvironment.EMPTY).toString()
        assertTrue(xml, xml.contains("<username>alice</username>") && xml.contains("<password>secret123</password>"))
        assertNotNull(get.stanzaId)
    }

    @Test fun one_arg_collector_throws_before_sending_when_not_signed_in() {
        SmackJmpTransport.setup(null)
        val c = conn()
        assertNull(c.user)
        val e = runCatching { c.createStanzaCollectorAndSend(req(IQ.Type.get, JmpIbr.GET)) }.exceptionOrNull()
        assertTrue("got " + e, e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("local (user) JID"))
    }

    @Test fun reply_filter_works_when_not_signed_in_and_matches_the_reply() {
        SmackJmpTransport.setup(null)
        val c = conn()
        val r = req(IQ.Type.get, JmpIbr.GET)
        val f = SmackJmpRegistrar.replyFilter(r)
        // Not connected: the 2-arg call gets past filter creation and fails only with NotConnected.
        val e = runCatching { c.createStanzaCollectorAndSend(f, r) }.exceptionOrNull()
        assertFalse("got " + e, e is IllegalArgumentException)
        assertTrue("got " + e, e == null || e is org.jivesoftware.smack.SmackException.NotConnectedException)

        val ok = IQ.createResultIQ(r) as IQ; ok.from = JidCreate.from("jabber.fr")
        assertTrue(f.accept(ok))
        val noFrom = IQ.createResultIQ(r)
        assertTrue(f.accept(noFrom))
        val err = IQ.createErrorResponse(r, org.jivesoftware.smack.packet.StanzaError.Condition.conflict)
        assertTrue(f.accept(err))
        val other = IQ.createResultIQ(r).apply { stanzaId = "different-id" }
        assertFalse(f.accept(other))
        val stranger = IQ.createResultIQ(r).apply { from = JidCreate.from("evil.example") }
        assertFalse(f.accept(stranger))
        val submit = req(IQ.Type.set, JmpIbr.submit("bob", "pw"))
        assertTrue(SmackJmpRegistrar.replyFilter(submit).accept(IQ.createResultIQ(submit)))
    }

    @Test fun exception_names_stay_readable_after_delivery_log_redaction() {
        val long = Regex("[A-Za-z0-9+/=_%-]{20,}")   // same rule as KeylineDeliveryLog.LONG_TOKEN
        assertTrue(long.containsMatchIn("err=IllegalArgumentException"))   // the old format was scrubbed to <id>
        for (e in listOf(IllegalArgumentException("x"), IllegalStateException(), java.io.IOException(),
                         java.util.concurrent.ExecutionException(java.net.UnknownHostException("h")), RuntimeException(UnsupportedOperationException()))) {
            val line = "jmp_signup step=reg_info host=jabber.fr err: " + JmpConnect.tag(e)
            assertFalse(line, long.containsMatchIn(line))
        }
        assertEquals("IllegalArgumentEx", JmpConnect.shortName(IllegalArgumentException()))
        assertTrue(JmpConnect.tag(IllegalArgumentException()).contains("IllegalArgumentEx"))
    }

    @Test fun registration_helpers() {
        assertTrue(regEmailOk("me@example.com"))
        assertFalse(regEmailOk("me@example"))
        assertFalse(regEmailOk("nope"))
        assertEquals("https://buy.stripe.com/abc?prefilled_email=me%40example.com", regPayUrl("https://buy.stripe.com/abc", "me@example.com"))
        assertEquals("https://example.com/x", regPayUrl("https://example.com/x", "me@example.com"))
    }
}

package pc.android.phonelink.jmp

import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.SmackException
import org.jivesoftware.smack.XMPPException
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.sasl.SASLErrorException
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jxmpp.jid.impl.JidCreate
import java.io.IOException
import java.net.InetAddress

/**
 * XEP-0077 in-band registration with Smack 4.5 (Ignite Realtime, Apache-2.0): a TLS-only stream to the server, no
 * sign-in, one "get" for the fields and one "set" with the new username and password. Raw IQs (no smack-extensions).
 * With Tor on, the stream goes through KeyLine's SOCKS port by name, like [SmackJmpTransport]. Never logs the password.
 */
class SmackJmpRegistrar(androidContext: android.content.Context?) : JmpRegistrar {
    init { SmackJmpTransport.setup(androidContext) }

    private fun builder(domain: String, net: JmpNet): XMPPTCPConnectionConfiguration.Builder {
        val b = XMPPTCPConnectionConfiguration.builder()
            .setXmppDomain(domain)
            .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
            .setSendPresence(false)
            .setConnectTimeout(30_000)
            .setCompressionEnabled(false)
        if (net.viaTor) {
            b.setHostAddress(InetAddress.getByAddress(domain, byteArrayOf(0, 0, 0, 0))).setPort(5222)
            b.setSocketFactory(SmackJmpTransport.SocksByNameFactory(net.socksHost!!, net.socksPort))
        }
        return b
    }

    private fun rawIq(c: XMPPTCPConnection, to: String, type: IQ.Type, childXml: String): String {
        val req = RawIq.request(childXml).apply { this.to = JidCreate.from(to); this.type = type }
        val res: IQ = c.createStanzaCollectorAndSend(req).nextResultOrThrow(30_000)
        return (res as? RawIq)?.raw ?: ""
    }

    override fun register(domain: String, username: String, password: String, net: JmpNet) {
        val c = XMPPTCPConnection(builder(domain, net).build())
        try {
            try { c.connect() } catch (e: Exception) { throw JmpRegisterException(JmpSignupReason.OFFLINE) }
            val fields = try { rawIq(c, domain, IQ.Type.get, JmpIbr.GET) }
                catch (e: XMPPException.XMPPErrorException) { throw JmpRegisterException(JmpIbr.reasonFor(e.stanzaError?.condition?.toString() ?: "error")) }
                catch (e: Exception) { throw JmpRegisterException(JmpSignupReason.OFFLINE) }
            JmpIbr.check(fields)?.let { throw JmpRegisterException(it) }
            // The one registration of this tap. A lost answer is UNKNOWN: the caller keeps the pending sign-in and checks it next time.
            try { rawIq(c, domain, IQ.Type.set, JmpIbr.submit(username, password)) }
            catch (e: XMPPException.XMPPErrorException) { throw JmpRegisterException(JmpIbr.reasonFor(e.stanzaError?.condition?.toString() ?: "error")) }
            catch (e: Exception) { throw JmpRegisterException(JmpSignupReason.UNKNOWN) }
        } finally { runCatching { if (c.isConnected) c.disconnect() } }
    }

    override fun canSignIn(account: JmpAccount, net: JmpNet): Boolean {
        val c = XMPPTCPConnection(builder(account.domain, net).setUsernameAndPassword(account.jid.substringBefore('@'), account.password).setResource("keyline").build())
        try {
            try { c.connect() } catch (e: Exception) { throw IOException("offline") }
            return try { c.login(); true } catch (e: SASLErrorException) { false } catch (e: SmackException) { throw IOException("offline") } catch (e: XMPPException) { false }
        } finally { runCatching { if (c.isConnected) c.disconnect() } }
    }
}

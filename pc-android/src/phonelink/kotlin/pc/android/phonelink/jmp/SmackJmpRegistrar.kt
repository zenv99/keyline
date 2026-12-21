package pc.android.phonelink.jmp

import org.jivesoftware.smack.XMPPException
import org.jivesoftware.smack.filter.AndFilter
import org.jivesoftware.smack.filter.IQTypeFilter
import org.jivesoftware.smack.filter.OrFilter
import org.jivesoftware.smack.filter.StanzaFilter
import org.jivesoftware.smack.filter.StanzaIdFilter
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.sasl.SASLErrorException
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.SmackException
import org.jxmpp.jid.impl.JidCreate
import java.io.IOException

/**
 * XEP-0077 in-band registration with Smack 4.5 (Ignite Realtime, Apache-2.0): a TLS-only stream to the server, no
 * sign-in, one "get" for the fields and one "set" with the new username and password. Raw IQs (no smack-extensions).
 * With Tor on, the stream goes through KeyLine's SOCKS port by name, like [SmackJmpTransport].
 * Logs step names and error class names only — never logs JIDs, usernames, passwords or tokens.
 */
class SmackJmpRegistrar(androidContext: android.content.Context?) : JmpRegistrar {
    init { SmackJmpTransport.setup(androidContext) }

    private fun rawIq(c: XMPPTCPConnection, to: String, type: IQ.Type, childXml: String): String {
        val req = RawIq.request(childXml).apply { this.to = JidCreate.from(to); this.type = type }
        // 2.2.22: the 1-arg createStanzaCollectorAndSend(req) builds an IQReplyFilter, which throws
        // IllegalArgumentException ("Must have a local (user) JID set") before sending when c.user == null, as on an
        // unauthenticated XEP-0077 stream. Use an explicit reply filter instead (same id + result/error match).
        val res: IQ = c.createStanzaCollectorAndSend(replyFilter(req), req).nextResultOrThrow(30_000)
        return (res as? RawIq)?.raw ?: ""
    }

    companion object {
        /** Reply filter for an unauthenticated IQ: same stanza id, result or error, from the target (or no from). */
        fun replyFilter(req: IQ): StanzaFilter = replyFilter(req, allowNoFrom = true)

        /**
         * Same stanza id, result or error, from the target. With [allowNoFrom] false (2.2.28, authenticated stream in
         * SmackJmpTransport) a reply without a "from" is rejected; the unauthenticated sign-up stream keeps accepting it.
         */
        fun replyFilter(req: IQ, allowNoFrom: Boolean): StanzaFilter = AndFilter(
            StanzaIdFilter(req),
            OrFilter(IQTypeFilter.RESULT, IQTypeFilter.ERROR),
            StanzaFilter { s ->
                val from = s.from
                (from == null && allowNoFrom) || (from != null && (req.to == null || from == req.to || from.asBareJid() == req.to.asBareJid()))
            },
        )
    }

    override fun register(domain: String, username: String, password: String, net: JmpNet) {
        JmpConnect.log("jmp_signup step=connect host=$domain")
        val c = try { JmpConnect.connect("signup", domain, net) { it.setSendPresence(false) } }
            catch (e: Exception) {
                JmpConnect.log("jmp_signup step=connect host=$domain err: " + JmpConnect.tag(e))
                throw JmpRegisterException(JmpSignupReason.OFFLINE, JmpSignupCodes.CONN)
            }
        try {
            JmpConnect.log("jmp_signup step=reg_info host=$domain")
            val fields = try { rawIq(c, domain, IQ.Type.get, JmpIbr.GET) }
                catch (e: XMPPException.XMPPErrorException) {
                    val cond = e.stanzaError?.condition?.toString() ?: "error"
                    val reason = JmpIbr.reasonFor(cond)
                    JmpConnect.log("jmp_signup step=reg_info host=$domain err: XMPPErrorEx:$cond")
                    throw JmpRegisterException(reason, JmpSignupCodes.forReason(reason))
                }
                catch (e: Exception) {
                    JmpConnect.log("jmp_signup step=reg_info host=$domain err: " + JmpConnect.tag(e))
                    throw JmpRegisterException(JmpSignupReason.OFFLINE, JmpSignupCodes.INFO)
                }
            JmpIbr.check(fields)?.let { reason ->
                val code = if (reason == JmpSignupReason.NEEDS_WEB) JmpSignupCodes.WEB else JmpSignupCodes.FORM
                JmpConnect.log("jmp_signup step=reg_form host=$domain err=${reason.name}")
                throw JmpRegisterException(reason, code)
            }
            // The one registration of this tap. A lost answer is UNKNOWN: the caller keeps the pending sign-in and checks it next time.
            JmpConnect.log("jmp_signup step=reg_submit host=$domain")
            try { rawIq(c, domain, IQ.Type.set, JmpIbr.submit(username, password)) }
            catch (e: XMPPException.XMPPErrorException) {
                val cond = e.stanzaError?.condition?.toString() ?: "error"
                val reason = JmpIbr.reasonFor(cond)
                JmpConnect.log("jmp_signup step=reg_submit host=$domain err: XMPPErrorEx:$cond")
                throw JmpRegisterException(reason, JmpSignupCodes.forReason(reason))
            }
            catch (e: Exception) {
                JmpConnect.log("jmp_signup step=reg_submit host=$domain err: " + JmpConnect.tag(e))
                throw JmpRegisterException(JmpSignupReason.UNKNOWN, JmpSignupCodes.SUB)
            }
            JmpConnect.log("jmp_signup step=reg_ok host=$domain")
        } finally { runCatching { if (c.isConnected) c.disconnect() } }
    }

    override fun canSignIn(account: JmpAccount, net: JmpNet): Boolean {
        val c = try { JmpConnect.connect("signup-check", account.domain, net) { it.setSendPresence(false).setUsernameAndPassword(account.jid.substringBefore('@'), account.password).setResource("keyline") } }
            catch (e: Exception) { throw IOException("offline") }
        try {
            return try { c.login(); true } catch (e: SASLErrorException) { false } catch (e: SmackException) { throw IOException("offline") } catch (e: XMPPException) { false }
        } finally { runCatching { if (c.isConnected) c.disconnect() } }
    }
}

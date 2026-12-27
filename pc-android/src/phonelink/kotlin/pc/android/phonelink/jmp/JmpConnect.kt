package pc.android.phonelink.jmp

import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import java.net.InetAddress

/**
 * 2.2.21: how KeyLine opens the XMPP stream to a Jabber server (jabber.fr for in-app sign-up).
 *
 * Without Tor, Smack finds the server with its own DNS client (MiniDNS: SRV, then A/AAAA). MiniDNS asks the network's
 * DNS servers directly, which fails on some phones and networks (Private DNS, blocked DNS port, no DNS server reported),
 * even while normal HTTPS (the jmp.chat number list) works. So when Smack's own lookup/connect fails, KeyLine resolves
 * the host with Android's system DNS and connects straight to host:5222 with setHostAddress, which skips MiniDNS.
 * TLS stays required and the certificate is still checked against the Jabber domain (jabber.fr).
 * With Tor on, nothing changes: the stream goes by name through KeyLine's SOCKS port.
 */
object JmpConnect {
    const val PORT = 5222
    /** Known SRV targets, used if the domain itself does not resolve. jabber.fr -> jabberfr.org (SRV, checked Dec 18, 2026). */
    private val SRV_TARGETS = mapOf("jabber.fr" to listOf("jabberfr.org"))

    /** Hosts to try with the system DNS, in order. */
    fun fallbackHosts(domain: String): List<String> = (listOf(domain) + SRV_TARGETS[domain].orEmpty()).distinct()

    /** Resolves with the system DNS (Android's resolver). Overridable in tests. */
    @Volatile var systemResolve: (String) -> List<InetAddress> = { h -> InetAddress.getAllByName(h).toList() }

    /** Sanitized log sink: step + exception class names only, never a JID, password or message text. */
    @Volatile var log: (String) -> Unit = { s -> runCatching { android.util.Log.w("KeyLineJmp", s) } }

    /**
     * 2.2.33: the XMPP stream error condition (conflict, system-shutdown, not-authorized, ...) in [e] or its causes,
     * as the protocol name with '-' (e.g. "system-shutdown"). Null when [e] is not a stream error. Never includes text.
     */
    fun streamErrorCondition(e: Throwable?): String? {
        for (t in generateSequence(e) { it.cause }.take(6)) {
            if (t is org.jivesoftware.smack.XMPPException.StreamErrorException) {
                val c = t.streamError?.condition?.toString() ?: return "unknown"
                return c.replace('_', '-').filter { it.isLetterOrDigit() || it == '-' }.take(40).ifEmpty { "unknown" }
            }
        }
        return null
    }

    /** [tag] plus " stream=<condition>" when a stream error is involved. */
    fun tagWithStream(e: Throwable): String = tag(e) + (streamErrorCondition(e)?.let { " stream=$it" } ?: "")

    fun tag(e: Throwable): String {
        val root = generateSequence(e) { it.cause }.take(4).last()
        return if (root === e) shortName(e) else shortName(e) + " / " + shortName(root)
    }

    /**
     * 2.2.22: exception class name kept readable in the delivery log. KeylineDeliveryLog.redact turns any token of 20+
     * [A-Za-z0-9+/=_%-] characters into <id>, so "Exception" becomes "Ex" and longer names get "." between words.
     */
    fun shortName(e: Throwable): String {
        var n = e.javaClass.simpleName.ifEmpty { e.javaClass.name.substringAfterLast('.') }.replace("Exception", "Ex")
        if (n.length >= 20) n = n.replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), ".")
        return n
    }

    fun base(domain: String, net: JmpNet): XMPPTCPConnectionConfiguration.Builder {
        val b = XMPPTCPConnectionConfiguration.builder()
            .setXmppDomain(domain)
            .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
            .setConnectTimeout(30_000)
            .setCompressionEnabled(false)
        if (net.viaTor) {
            // Tor: skip SRV/A lookups (they would leak in clear); connect domain:5222 by name through SOCKS.
            b.setHostAddress(InetAddress.getByAddress(domain, byteArrayOf(0, 0, 0, 0))).setPort(PORT)
            b.setSocketFactory(SmackJmpTransport.SocksByNameFactory(net.socksHost!!, net.socksPort))
        }
        return b
    }

    /** Connects. Returns a connected connection; throws the last error if every way fails. Blocking. */
    fun connect(step: String, domain: String, net: JmpNet, configure: (XMPPTCPConnectionConfiguration.Builder) -> Unit = {}): XMPPTCPConnection {
        fun make(b: XMPPTCPConnectionConfiguration.Builder): XMPPTCPConnection { configure(b); return XMPPTCPConnection(b.build()) }
        val first = make(base(domain, net))
        try { first.connect(); return first } catch (e: Exception) {
            runCatching { first.instantShutdown() }
            log("$step srv-connect failed: " + tag(e))
            if (net.viaTor) throw e
            return connectDirect(step, domain, net, e, configure)
        }
    }

    /**
     * System DNS, then host:5222. Does not repeat Smack's own lookup.
     * Used after the first Smack connect already failed, so a second 120 s Smack attempt is not added.
     */
    fun connectDirect(step: String, domain: String, net: JmpNet, previous: Exception, configure: (XMPPTCPConnectionConfiguration.Builder) -> Unit = {}): XMPPTCPConnection {
        fun make(b: XMPPTCPConnectionConfiguration.Builder): XMPPTCPConnection { configure(b); return XMPPTCPConnection(b.build()) }
        if (net.viaTor) throw previous
        var last: Exception = previous
        for (h in fallbackHosts(domain)) {
            val addrs = try { systemResolve(h) } catch (d: Exception) { log("$step system-dns failed: " + tag(d)); continue }
            val ordered = addrs.sortedBy { if (it.address.size == 4) 0 else 1 }
            for (a in ordered) {
                val c = make(base(domain, net).setHostAddress(InetAddress.getByAddress(h, a.address)).setPort(PORT))
                try { c.connect(); log("$step direct-connect ok"); return c } catch (x: Exception) {
                    runCatching { c.instantShutdown() }
                    log("$step direct-connect failed: " + tag(x))
                    last = x
                }
            }
        }
        throw last
    }
}

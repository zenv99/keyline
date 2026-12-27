package pc.android.phonelink.jmp

import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.ConnectionListener
import org.jivesoftware.smack.SmackConfiguration
import org.jivesoftware.smack.XMPPConnection
import org.jivesoftware.smack.XMPPException
import org.jivesoftware.smack.filter.StanzaTypeFilter
import org.jivesoftware.smack.iqrequest.AbstractIqRequestHandler
import org.jivesoftware.smack.iqrequest.IQRequestHandler
import org.jivesoftware.smack.packet.ExtensionElement
import org.jivesoftware.smack.packet.StanzaError
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.packet.IqData
import org.jivesoftware.smack.packet.Message
import org.jivesoftware.smack.packet.Nonza
import org.jivesoftware.smack.packet.XmlEnvironment
import org.jivesoftware.smack.provider.IqProvider
import org.jivesoftware.smack.provider.ProviderManager
import org.jivesoftware.smack.sasl.SASLErrorException
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jivesoftware.smack.util.PacketParserUtils
import org.jivesoftware.smack.xml.XmlPullParser
import org.jxmpp.JxmppContext
import org.jxmpp.jid.impl.JidCreate
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * The real stream: Smack 4.5 (Ignite Realtime, Apache-2.0) over TCP with platform TLS (required), XEP-0198 stream
 * management + resumption, XEP-0352 client state, and XEP-0199 pings run by [JmpClient] on the SMP-aligned schedule.
 * With Tor on, the socket goes through KeyLine's SOCKS port and the hostname is resolved by Tor (no DNS on the phone).
 * Only smack-tcp + smack-android are used; ad-hoc commands go as raw IQs so all XEP-0050/0004 parsing is [JmpXml].
 */
class SmackJmpTransport(private val androidContext: android.content.Context?, private val resource: (() -> String)? = null) : JmpTransport {
    override var listener: JmpTransport.Listener? = null
    @Volatile private var conn: XMPPTCPConnection? = null
    @Volatile private var key: Pair<JmpAccount, JmpNet>? = null
    /** Incremented on every connect() and disconnect(); read and written under synchronized(this). */
    private var connectEpoch = 0L

    init { setup(androidContext) }

    override val connected: Boolean get() = conn?.isAuthenticated == true

    /** 2.2.33: set after a "conflict" stream error; the next connect builds a fresh connection with a new resource. */
    @Volatile private var rotateResource = false
    /** The connection whose connect() is still running. A newer attempt must not reuse it: Smack connect() holds its lock. */
    @Volatile private var connectingConn: XMPPTCPConnection? = null
    /** True while the connection being opened is a resumable stream. A network change must not replace it. */
    @Volatile private var resumeInFlight = false
    /** How long the first Smack attempt may stall before the direct system-DNS path starts beside it. */
    @Volatile var stallBeforeDirectMs: Long = 8_000L

    private fun noteStreamError(e: Throwable, where: String): String? {
        val cond = JmpConnect.streamErrorCondition(e) ?: return null
        JmpConnect.log("$where stream error condition=$cond")
        if (cond == "conflict") rotateResource = true
        return cond
    }

    override fun connect(account: JmpAccount, net: JmpNet) {
        val oldToClose: XMPPTCPConnection?
        val myEpoch: Long
        var c: XMPPTCPConnection
        var joinedResume = false
        synchronized(this) {
            myEpoch = ++connectEpoch
            val cur = conn
            // 2.2.33 HOSS B1: rotate even when the conflict happened at login/connect and left conn == null.
            val conflictReplace = rotateResource
            if (rotateResource) {
                rotateResource = false
                JmpDeviceResource.rotate(androidContext)
                JmpConnect.log("stream resource rotated after conflict")
            }
            val inFlight = cur != null && cur === connectingConn
            // A conflict must replace the stream and use the new resource. Otherwise keep a resumable stream,
            // including one whose resume connect is still running, so a network change does not force a fresh login.
            val resume = !conflictReplace && cur != null && key == account to net &&
                (cur.isDisconnectedButSmResumptionPossible || (inFlight && resumeInFlight))
            if (inFlight && resume) {
                // The running resume keeps this epoch. Do not supersede it and do not open a second stream.
                connectEpoch--
                oldToClose = null
                c = cur!!
                resumeInFlight = true
                joinedResume = true
            } else {
            if (resume) {
                // Keep the old stream so XEP-0198 can resume it. A fresh login would resend unacked texts.
                oldToClose = null
                c = cur!!
            } else if (cur != null) {
                conn = null; key = null
                oldToClose = cur
                c = build(account, net).also { conn = it; key = account to net }
            } else {
                oldToClose = null
                c = build(account, net).also { conn = it; key = account to net }
            }
            connectingConn = c
                resumeInFlight = resume
            }
        }
        if (joinedResume) {
            // Another caller joined the resume already running. Wait until it finishes or fails, without replacing it.
            val deadline = System.currentTimeMillis() + 30_000L
            while (System.currentTimeMillis() < deadline) {
                val done = synchronized(this) { connectingConn !== c }
                if (c.isAuthenticated) return
                if (done) {
                    lastResumeError?.let { throw it }
                    return
                }
                Thread.sleep(50)
            }
            if (!c.isAuthenticated) throw java.io.IOException("resume still running")
            return
        }
        // Close a replaced stream off this thread. instantShutdown is synchronized and waits if the old connect() still holds the lock.
        // The old session is already dropped from conn, and its close listener ignores a stream that is no longer current.
        oldToClose?.let { old ->
            Thread({ runCatching { old.instantShutdown() } }, "jmp-close-old").apply { isDaemon = true; start() }
        }
        fun superseded(): Boolean = synchronized(this) { connectEpoch != myEpoch }
        try {
            if (!c.isConnected) {
                try {
                    val early = if (c.isDisconnectedButSmResumptionPossible || resumeInFlight) { connectResumeKeepingStream(c, account, net); null } else connectOrDirectIfStalled(c, account, net, ::superseded)
                    if (early != null) {
                        val stale = synchronized(this) {
                            if (connectEpoch != myEpoch) true
                            else { conn = early; key = account to net; false }
                        }
                        if (stale) { closeLater(early); throw java.util.concurrent.CancellationException("superseded") }
                        c = early
                    }
                } catch (e: Exception) {
                    if (e is java.util.concurrent.CancellationException) throw e
                    if (superseded()) { closeLater(c); throw java.util.concurrent.CancellationException("superseded") }
                    // 2.2.21: Smack's own DNS lookup failed or the SRV host did not answer: retry straight to host:5222 via system DNS.
                    if (net.viaTor) throw e
                    if (c.isDisconnectedButSmResumptionPossible || resumeInFlight) {
                        JmpConnect.log("stream resume failed: " + JmpConnect.tagWithStream(e))
                        lastResumeError = e
                        throw e
                    }
                    JmpConnect.log("stream connect failed: " + JmpConnect.tagWithStream(e))   // 2.2.33: + stream condition
                    noteStreamError(e, "stream connect")
                    closeLater(c)
                    val fallback = JmpConnect.connectDirect("stream", account.domain, net, e) { configureDirect(it, account, net) }.also { attach(it) }
                    // 2.2.40: a superseded attempt closes its own fallback connection and never replaces a newer one.
                    val stale = synchronized(this) {
                        if (connectEpoch != myEpoch) true
                        else { conn = fallback; key = account to net; false }
                    }
                    if (stale) { closeLater(fallback); throw java.util.concurrent.CancellationException("superseded") }
                    c = fallback
                }
            }
            if (superseded()) { closeLater(c); throw java.util.concurrent.CancellationException("superseded") }
            if (!c.isAuthenticated) c.login()
            if (superseded()) { closeLater(c); throw java.util.concurrent.CancellationException("superseded") }
        } catch (e: SASLErrorException) {
            runCatching { c.disconnect() }
            synchronized(this) { if (conn === c) { conn = null; key = null } }
            throw JmpAuthException("sign-in refused")
        } catch (e: Exception) {
            // 2.2.33: log the stream error condition and drop a failed connection so the retry starts clean.
            if (superseded()) {
                closeLater(c)
            } else if (noteStreamError(e, "stream login") != null) {
                closeLater(c)
                synchronized(this) { if (conn === c) { conn = null; key = null } }
            }
            throw e
        } finally {
            synchronized(this) {
                if (connectEpoch == myEpoch) {
                    connectingConn = null
                    resumeInFlight = false
                }
            }
        }
    }




    /** Resume thread still inside Smack connect(), if a stall close did not finish it. */
    @Volatile private var resumeConnectThread: Thread? = null
    @Volatile private var lastResumeError: Exception? = null
    /** Set when Smack DNS stalled on a resume. The next retry uses system DNS first on the same stream. */
    @Volatile private var resumePreferSystemDns = false
    @Volatile var resumeFallbackLimitMs: Long = 16_000L
    @Volatile var resumeDnsTimeoutMs: Long = 4_000L
    private val maxFallbackAddresses = 4

    /**
     * Resume the same stream. DNS is done outside Smack connect(), with a time limit, so a lookup that never
     * returns does not hold Smack's connect lock. The chosen address is set on this connection only.
     * Tor never uses system DNS and does not change the resolver.
     */
    private fun connectResumeKeepingStream(c: XMPPTCPConnection, account: JmpAccount, net: JmpNet) {
        lastResumeError = null
        waitForPreviousResumeConnect()
        if (net.viaTor) {
            connectResumeWithStallLimit(c)
            return
        }
        val deadline = System.currentTimeMillis() + resumeFallbackLimitMs
        var last: Exception? = null
        if (!resumePreferSystemDns) {
            val smackAddrs = boundedSmackAddresses(account.domain, deadline)
            if (smackAddrs == null) {
                resumePreferSystemDns = true
                JmpConnect.log("stream resume DNS stalled, next try uses system DNS")
            } else {
                for (addr in smackAddrs) {
                    if (System.currentTimeMillis() >= deadline) break
                    try {
                        connectResumeTo(c, addr, deadline)
                        if (c.isConnected) {
                            resumePreferSystemDns = false
                            return
                        }
                    } catch (e: Exception) {
                        last = e
                        if (resumeConnectThread?.isAlive == true) {
                            resumePreferSystemDns = true
                            throw e
                        }
                    }
                }
            }
        }
        if (c.isConnected) return
        if (resumeConnectThread?.isAlive == true) throw last ?: java.io.IOException("previous resume still running")
        JmpConnect.log("stream resume trying system DNS on the same stream")
        val systemAddrs = boundedSystemAddresses(account.domain, deadline)
        for (addr in systemAddrs) {
            if (System.currentTimeMillis() >= deadline) break
            try {
                connectResumeTo(c, addr, deadline)
                if (c.isConnected) {
                    JmpConnect.log("stream resume direct-connect ok")
                    resumePreferSystemDns = false
                    return
                }
            } catch (e: Exception) {
                last = e
                if (resumeConnectThread?.isAlive == true) throw e
            }
        }
        if (resumeConnectThread?.isAlive != true) setHostAddress(c, null)
        throw last ?: java.io.IOException("resume fallback limit reached")
    }

    private fun connectResumeTo(c: XMPPTCPConnection, addr: InetAddress, deadline: Long) {
        waitForPreviousResumeConnect()
        if (!setHostAddress(c, addr)) throw java.io.IOException("resume host address not set")
        try {
            val left = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
            connectResumeWithStallLimit(c, left)
        } finally {
            if (resumeConnectThread?.isAlive != true) setHostAddress(c, null)
        }
    }

    private fun waitForPreviousResumeConnect() {
        val prev = resumeConnectThread ?: return
        if (!prev.isAlive) return
        prev.join(stallBeforeDirectMs + 5_000L)
        if (prev.isAlive) throw java.io.IOException("previous resume still running")
    }

    private fun <T> bounded(timeoutMs: Long, block: () -> T): T? {
        if (timeoutMs <= 0L) return null
        val box = java.util.concurrent.atomic.AtomicReference<T?>()
        val done = java.util.concurrent.CountDownLatch(1)
        Thread({
            try { box.set(block()) } catch (_: Exception) { } finally { done.countDown() }
        }, "jmp-resume-dns").apply { isDaemon = true; start() }
        if (!done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) return null
        return box.get()
    }

    private fun dedupeCap(addrs: List<InetAddress>): List<InetAddress> {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<InetAddress>()
        for (a in addrs.sortedBy { if (it.address.size == 4) 0 else 1 }) {
            val id = a.address.joinToString(".") { (it.toInt() and 0xff).toString() }
            if (seen.add(id)) out += a
            if (out.size >= maxFallbackAddresses) break
        }
        return out
    }

    /** Null means the lookup did not finish in time. Empty means it finished with no address. */
    private fun boundedSmackAddresses(domain: String, deadline: Long): List<InetAddress>? {
        val budget = minOf(resumeDnsTimeoutMs, deadline - System.currentTimeMillis())
        val found = bounded(budget) {
            val resolver = org.jivesoftware.smack.util.DNSUtil.getDNSResolver() ?: return@bounded emptyList()
            val out = mutableListOf<InetAddress>()
            val mode = org.jivesoftware.smack.ConnectionConfiguration.DnssecMode.disabled
            val srv = try {
                resolver.lookupSrvRecords(org.minidns.dnsname.DnsName.from("_xmpp-client._tcp.$domain"), mutableListOf(), mode)
            } catch (_: Exception) { emptyList() }
            val hosts = mutableListOf<String>()
            for (r in srv) hosts += r.target.toString().removeSuffix(".")
            hosts += domain
            for (h in hosts.distinct()) {
                val got = try {
                    resolver.lookupHostAddress(org.minidns.dnsname.DnsName.from(h), mutableListOf(), mode)
                } catch (_: Exception) { emptyList() }
                for (a in got) out += InetAddress.getByAddress(h, a.address)
            }
            out
        } ?: return null
        return dedupeCap(found)
    }

    private fun boundedSystemAddresses(domain: String, deadline: Long): List<InetAddress> {
        val budget = minOf(resumeDnsTimeoutMs, deadline - System.currentTimeMillis())
        val found = bounded(budget) {
            val out = mutableListOf<InetAddress>()
            for (h in JmpConnect.fallbackHosts(domain)) {
                val addrs = try { JmpConnect.systemResolve(h) } catch (_: Exception) { emptyList() }
                for (a in addrs) out += InetAddress.getByAddress(h, a.address)
            }
            out
        } ?: emptyList()
        return dedupeCap(found)
    }

    /** Sets the host address on this connection only. Smack skips DNS when it is set. */
    private fun setHostAddress(c: XMPPTCPConnection, addr: InetAddress?): Boolean = runCatching {
        val cfgField = XMPPTCPConnection::class.java.getDeclaredField("config").apply { isAccessible = true }
        val cfg = cfgField.get(c)
        val hostField = org.jivesoftware.smack.ConnectionConfiguration::class.java.getDeclaredField("hostAddress").apply { isAccessible = true }
        hostField.set(cfg, addr)
        hostField.get(cfg) === addr
    }.getOrDefault(false)

    /**
     * Resume the same stream. If the resume stalls, close only its socket so connect() fails soon.
     * The connection object and its XEP-0198 state stay, so the next try can resume again instead of a fresh login.
     */
    private fun connectResumeWithStallLimit(c: XMPPTCPConnection, budgetMs: Long = stallBeforeDirectMs) {
        val done = java.util.concurrent.CountDownLatch(1)
        var err: Exception? = null
        var ok = false
        val worker = Thread({
            try { c.connect(); ok = true } catch (e: Exception) { err = e } finally { done.countDown() }
        }, "jmp-resume-connect").apply { isDaemon = true; start() }
        resumeConnectThread = worker
        val waitMs = minOf(stallBeforeDirectMs, budgetMs).coerceAtLeast(1L)
        if (!done.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            JmpConnect.log("stream resume stalled, closing socket to retry the same stream")
            closeSocketOnly(c)
            done.await(5, java.util.concurrent.TimeUnit.SECONDS)
            if (!ok) throw err ?: java.io.IOException("resume stalled")
        } else if (!ok) {
            throw err ?: java.io.IOException("resume failed")
        }
    }

    /** Remembers sockets created for this connection, including one still connecting, so a stall can close it. */
    private class TrackingSocketFactory : SocketFactory() {
        val sockets = java.util.concurrent.CopyOnWriteArrayList<Socket>()
        private fun track(s: Socket): Socket {
            sockets.removeAll { it.isClosed }
            sockets += s
            return s
        }
        override fun createSocket(): Socket = track(Socket())
        override fun createSocket(h: String?, p: Int): Socket = track(Socket(h, p))
        override fun createSocket(h: String?, p: Int, la: InetAddress?, lp: Int): Socket = track(Socket(h, p, la, lp))
        override fun createSocket(h: InetAddress?, p: Int): Socket = track(Socket(h, p))
        override fun createSocket(h: InetAddress?, p: Int, la: InetAddress?, lp: Int): Socket = track(Socket(h, p, la, lp))
    }

    private fun closeSocketOnly(c: XMPPTCPConnection) {
        runCatching {
            val cfgField = XMPPTCPConnection::class.java.getDeclaredField("config").apply { isAccessible = true }
            val cfg = cfgField.get(c) as org.jivesoftware.smack.ConnectionConfiguration
            (cfg.getSocketFactory() as? TrackingSocketFactory)?.sockets?.forEach { runCatching { it.close() } }
        }
        for (name in listOf("socket", "secureSocket")) {
            runCatching {
                val f = XMPPTCPConnection::class.java.getDeclaredField(name).apply { isAccessible = true }
                (f.get(c) as? java.net.Socket)?.close()
            }
        }
    }

    private fun closeDirectWhenDone(
        directRef: java.util.concurrent.atomic.AtomicReference<XMPPTCPConnection?>,
        directDone: java.util.concurrent.CountDownLatch,
        keep: XMPPTCPConnection?,
    ) {
        Thread({
            directDone.await()
            val d = directRef.get()
            if (d != null && d !== keep) closeLater(d)
        }, "jmp-close-unused-direct").apply { isDaemon = true; start() }
    }

    private fun closeLater(old: XMPPTCPConnection) {
        Thread({ runCatching { old.instantShutdown() } }, "jmp-close-old").apply { isDaemon = true; start() }
    }

    /**
     * Runs the first Smack connect. If it is still unfinished after [stallBeforeDirectMs], starts the direct
     * system-DNS connection beside it and uses whichever succeeds first. Tor keeps waiting on the first attempt.
     * Returns a replacement connection when the direct path wins, or null when [c] itself connected.
     */
    private fun connectOrDirectIfStalled(
        c: XMPPTCPConnection,
        account: JmpAccount,
        net: JmpNet,
        superseded: () -> Boolean,
    ): XMPPTCPConnection? {
        if (net.viaTor) { c.connect(); return null }
        val done = java.util.concurrent.CountDownLatch(1)
        var firstErr: Exception? = null
        var firstOk = false
        Thread({
            try { c.connect(); firstOk = true } catch (e: Exception) { firstErr = e } finally { done.countDown() }
        }, "jmp-smack-connect").apply { isDaemon = true; start() }
        val finished = done.await(stallBeforeDirectMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (finished) {
            if (firstOk) return null
            throw firstErr ?: java.io.IOException("connect failed")
        }
        if (superseded()) throw java.util.concurrent.CancellationException("superseded")
        JmpConnect.log("stream connect stalled, direct fallback started")
        val directDone = java.util.concurrent.CountDownLatch(1)
        val directRef = java.util.concurrent.atomic.AtomicReference<XMPPTCPConnection?>(null)
        val directErrRef = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
        Thread({
            try { directRef.set(JmpConnect.connectDirect("stream", account.domain, net, java.io.IOException("stalled")) { configureDirect(it, account, net) }.also { attach(it) }) }
            catch (e: Exception) { directErrRef.set(e) }
            finally { directDone.countDown() }
        }, "jmp-direct-connect").apply { isDaemon = true; start() }
        while (true) {
            if (superseded()) {
                closeDirectWhenDone(directRef, directDone, keep = null)
                throw java.util.concurrent.CancellationException("superseded")
            }
            if (directRef.get()?.isConnected == true) {
                closeLater(c)
                return directRef.get()
            }
            if (firstOk) {
                closeDirectWhenDone(directRef, directDone, keep = null)
                return null
            }
            val firstDone = done.count == 0L
            val directFinished = directDone.count == 0L
            if (firstDone && directFinished) {
                if (firstOk) return null
                if (directRef.get()?.isConnected == true) {
                    closeLater(c)
                    return directRef.get()
                }
                throw directErrRef.get() ?: firstErr ?: java.io.IOException("connect failed")
            }
            if (firstDone && !firstOk && !directFinished) {
                directDone.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)
                continue
            }
            done.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)
            directDone.await(1, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }


    private fun configureDirect(b: XMPPTCPConnectionConfiguration.Builder, account: JmpAccount, net: JmpNet) {
        configure(b, account)
        if (!net.viaTor) b.setSocketFactory(TrackingSocketFactory())
    }

    private fun configure(b: XMPPTCPConnectionConfiguration.Builder, account: JmpAccount) {
        b.setXmppAddressAndPassword(account.bareJid, account.password)
            .setResource(resource?.invoke() ?: JmpDeviceResource.forContext(androidContext))
            .setSendPresence(true)                                            // JMP rings only signed-in clients
    }

    private fun build(account: JmpAccount, net: JmpNet): XMPPTCPConnection {
        val b = JmpConnect.base(account.domain, net)
        configure(b, account)
        if (!net.viaTor) b.setSocketFactory(TrackingSocketFactory())
        val c = XMPPTCPConnection(b.build())
        attach(c)
        return c
    }

    /** Stream management, listeners and stanza handlers. Direct fallback connections need the same wiring. */
    private fun attach(c: XMPPTCPConnection) {
        if (!SmackConfiguration.isDisabledSmackClass(SMACK_ROSTER_CLASS)) {
            runCatching { org.jivesoftware.smack.roster.Roster.getInstanceFor(c).isRosterLoadedAtLogin = false }
        }
        c.setUseStreamManagement(true); c.setUseStreamManagementResumption(true); c.setPreferredResumptionTime(600)
        c.addConnectionListener(object : ConnectionListener {
            override fun authenticated(connection: XMPPConnection, resumed: Boolean) { if (conn === c) listener?.onConnected(resumed) }
            override fun connectionClosedOnError(e: Exception) {
                // 2.2.40: a stream that was already let go (stop, or replaced by a newer sign-in) closing late says nothing about the current one.
                if (conn === c) { noteStreamError(e, "stream closed"); listener?.onDisconnected(e) }
            }
        })
        c.addAsyncStanzaListener({ st ->
            val m = st as Message
            val id = m.stanzaId
            if (m.type == Message.Type.error) { listener?.onSendErrorFrom(id, m.error?.condition?.toString(), m.from?.toString(), m.error?.descriptiveText) }
            else {
                val body = m.body; val from = m.from?.toString(); val subject = m.subject
                val extXmls = m.extensions.map { it.toXML().toString() }
                if (from != null) {
                    // 2.2.41: XEP-0184 delivery receipts
                    JmpOob.extractReceiptId(extXmls)?.let { rid -> listener?.onDeliveryReceipt(from, rid) }
                    // 2.2.41: OOB / SIMS / Voicemail / Group texts / normal chat texts
                    val media = JmpOob.extractFromXmlElements(extXmls)
                    val groupAddrs = JmpOob.extractGroupAddresses(extXmls)
                    val isGroup = m.type == Message.Type.groupchat || groupAddrs.isNotEmpty()
                    if (body != null || media != null || subject != null) {
                        listener?.onMediaMessage(
                            fromJid = from,
                            body = body,
                            oobUrl = media?.url,
                            oobDesc = media?.desc,
                            subject = subject,
                            stanzaId = id,
                            mimeHint = media?.mime,
                            sizeHint = media?.size ?: 0L,
                            nameHint = media?.name,
                            isGroup = isGroup,
                            groupAddresses = groupAddrs,
                        )
                    }
                }
                // 2.2.38: carbons (XEP-0280). The client checks the outer sender is our own account; forged ones are dropped there.
                // A stored copy carries a delay stamp on the OUTER message; pass that on so an old call copy can never ring.
                val outerDelayed = m.getExtension(DELAY_QNAME) != null
                m.extensions.filter { it.namespace == JmpCarbons.NS }.forEach { listener?.onCarbon(from, it.toXML().toString(), outerDelayed) }
                // Calls: JMI (XEP-0353). A delayed (offline-stored) propose is stale, so ignore anything with a delay stamp.
                if (from != null && m.getExtension(DELAY_QNAME) == null)
                    m.extensions.filter { it.namespace == JMI_NS }.forEach { listener?.onJmi(from, it.toXML().toString()) }
            }
        }, StanzaTypeFilter.MESSAGE)
        c.registerIQRequestHandler(object : AbstractIqRequestHandler("jingle", JINGLE_NS, IQ.Type.set, IQRequestHandler.Mode.async) {
            override fun handleIQRequest(iq: IQ): IQ {
                val raw = (iq as? RawIq)?.raw; val from = iq.from?.toString()
                val ok = raw != null && from != null && listener?.onJingle(from, raw) == true
                return if (ok) IQ.createResultIQ(iq) else IQ.createErrorResponse(iq, StanzaError.Condition.item_not_found)
            }
        })
    }

    override val ownJid: String? get() = conn?.user?.toString()

    override fun sendElement(toJid: String, childXml: String, id: String) {
        val c = conn ?: throw IllegalStateException("offline")
        val m = c.stanzaFactory.buildMessageStanza().to(JidCreate.from(toJid)).ofType(Message.Type.chat)
            .addExtension(RawElement.of(childXml)).addExtension(RawElement.of("<store xmlns='urn:xmpp:hints'/>")).build()
        c.sendStanza(org.jivesoftware.smack.packet.StanzaBuilder.buildMessageFrom(m, id).build())
    }

    /** An extension element written as given (our own JMI XML). */
    class RawElement private constructor(private val name: String, private val ns: String, private val xml: String) : ExtensionElement {
        override fun getElementName() = name
        override fun getNamespace() = ns
        override fun toXML(env: XmlEnvironment?): CharSequence = xml
        companion object {
            private val START = Regex("^\\s*<([A-Za-z][\\w.-]*)\\s+xmlns='([^']+)'")
            fun of(xml: String): RawElement { val m = START.find(xml) ?: throw IllegalArgumentException("bad element"); return RawElement(m.groupValues[1], m.groupValues[2], xml) }
        }
    }

    /**
     * 2.2.40: lets go of the current stream FIRST (so a newer sign-in, or a late answer from this close, can never be mixed up with it),
     * then closes it. Smack's close can take about 5 s against a server that went silent; it only ever touches the stream it was given.
     */
    /** Closes a dead stream but keeps it if XEP-0198 can resume it, so the next connect can resume instead of logging in again. */
    override fun dropDeadKeepingResume() {
        val c = synchronized(this) { connectEpoch++; conn }
        if (c != null) {
            // Close the socket first so instantShutdown does not sit on a silent server, then record whether resume is still possible.
            closeSocketOnly(c)
            runCatching { c.instantShutdown() }
        }
        val keep = c != null && c.isDisconnectedButSmResumptionPossible
        if (!keep) synchronized(this) { if (conn === c) { conn = null; key = null } }
    }

    override fun disconnect() {
        val c = synchronized(this) { connectEpoch++; val x = conn; conn = null; key = null; x }
        c?.let { runCatching { if (it.isConnected) it.disconnect() } }
    }

    override fun send(toJid: String, body: String, id: String) {
        val c = conn ?: throw IllegalStateException("offline")
        val m = c.stanzaFactory.buildMessageStanza().to(JidCreate.from(toJid)).ofType(Message.Type.chat)
            .setBody(body)
            .addExtension(RawElement.of(JmpOob.buildReceiptRequestXml()))
            .build()
        // Our id instead of Smack's, so acks and errors map back to the text.
        val msg = org.jivesoftware.smack.packet.StanzaBuilder.buildMessageFrom(m, id).build()
        val sm = c.isSmEnabled
        if (sm) c.addStanzaIdAcknowledgedListener(id) { listener?.onAcked(id) }
        c.sendStanza(msg)
        if (!sm) listener?.onAcked(id)
    }

    override fun sendMedia(toJid: String, body: String, oobUrl: String, id: String) {
        val c = conn ?: throw IllegalStateException("offline")
        val m = c.stanzaFactory.buildMessageStanza().to(JidCreate.from(toJid)).ofType(Message.Type.chat)
            .setBody(body)
            .addExtension(RawElement.of(JmpOob.buildOobXml(oobUrl)))
            .addExtension(RawElement.of(JmpOob.buildReceiptRequestXml()))
            .build()
        val msg = org.jivesoftware.smack.packet.StanzaBuilder.buildMessageFrom(m, id).build()
        val sm = c.isSmEnabled
        if (sm) c.addStanzaIdAcknowledgedListener(id) { listener?.onAcked(id) }
        c.sendStanza(msg)
        if (!sm) listener?.onAcked(id)
    }

    override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String {
        val c = conn ?: throw IllegalStateException("offline")
        val req = RawIq.request(childXml).apply { to = JidCreate.from(toJid); this.type = if (type == "get") IQ.Type.get else IQ.Type.set }
        return try {
            // 2.2.27: cheogram.com answers the "jabber:iq:register" command from cheogram.com/CHEOGRAM%jabber:iq:register.
            // Smack's default IQReplyFilter needs an exact from match, so that reply was dropped and the call timed out
            // (NoResponseEx). Match the bare domain instead; other domains are still rejected.
            val res: IQ = c.createStanzaCollectorAndSend(SmackJmpRegistrar.replyFilter(req, allowNoFrom = false, ownAccount = c.user), req).nextResultOrThrow(timeoutMs)   // 2.2.28: reject replies without "from"
            (res as? RawIq)?.raw ?: ""
        } catch (e: XMPPException.XMPPErrorException) {
            val cond = e.stanzaError?.condition?.toString() ?: "error"
            throw JmpIqException(cond, e.stanzaError?.descriptiveText ?: cond)
        }
    }

    override fun setActive(active: Boolean) {
        val c = conn ?: return
        if (c.isAuthenticated && c.hasFeature("csi", CSI_NS)) c.sendNonza(Csi(active))
    }

    override fun ping(): Boolean {
        val c = conn ?: return false
        return runCatching { iq(c.xmppServiceDomain.toString(), "get", "<ping xmlns='urn:xmpp:ping'/>", 20_000); true }.getOrElse { e -> e is JmpIqException }
    }

    private class Csi(val active: Boolean) : Nonza {
        override fun getNamespace() = CSI_NS
        override fun getElementName() = if (active) "active" else "inactive"
        override fun toXML(env: XmlEnvironment?): CharSequence = "<${elementName} xmlns='$CSI_NS'/>"
    }

    /** Socket through a SOCKS5 proxy (Tor) that connects by hostname, so Tor resolves it. */
    class SocksByNameFactory(private val host: String, private val port: Int) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress(InetAddress.getByAddress(host, ipBytes(host)), port))) {
            override fun connect(endpoint: SocketAddress?, timeout: Int) {
                val e = endpoint as InetSocketAddress
                keepAlive = true
                super.connect(InetSocketAddress.createUnresolved(e.address?.hostName ?: e.hostString, e.port), timeout)
            }
        }
        override fun createSocket(h: String?, p: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(h: String?, p: Int, la: InetAddress?, lp: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(h: InetAddress?, p: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(h: InetAddress?, p: Int, la: InetAddress?, lp: Int): Socket = throw UnsupportedOperationException()
        companion object {
            /** KeyLine's SOCKS host is a literal (127.0.0.1 / localhost); never looked up. */
            fun ipBytes(h: String): ByteArray = if (h == "localhost") byteArrayOf(127, 0, 0, 1)
                else h.split('.').takeIf { it.size == 4 }?.map { it.toInt().toByte() }?.toByteArray() ?: throw IllegalArgumentException("SOCKS host must be an IPv4 literal")
        }
    }

    companion object {
        const val CSI_NS = "urn:xmpp:csi:0"
        const val JINGLE_NS = "urn:xmpp:jingle:1"
        const val JMI_NS = "urn:xmpp:jingle-message:0"
        private val DELAY_QNAME = javax.xml.namespace.QName("urn:xmpp:delay", "delay")
        @Volatile private var ready = false
        private const val SMACK_ROSTER_CLASS = "org.jivesoftware.smack.roster.Roster"

        @Synchronized fun setup(ctx: android.content.Context?) {
            if (ready) return
            // 2.2.21: give MiniDNS Android's DNS servers (LinkProperties) before Smack starts, not after.
            if (ctx != null) runCatching { org.jivesoftware.smack.android.AndroidSmackInitializer.initialize(ctx) }
            // KeyLine never uses Smack's Roster; disabling it avoids automatic login roster IQ parse errors + 5s timeout.
            SmackConfiguration.addDisabledSmackClass(SMACK_ROSTER_CLASS)
            runCatching { org.jivesoftware.smack.roster.Roster.setRosterLoadedAtLoginDefault(false) }
            SmackConfiguration.getVersion()   // runs Smack's startup
            ProviderManager.addIQProvider("command", JmpXml.NS_COMMANDS, RawIq.Provider)
            ProviderManager.addIQProvider("query", JmpXml.NS_DISCO_ITEMS, RawIq.Provider)
            ProviderManager.addIQProvider("query", JmpCarbons.DISCO_INFO, RawIq.Provider)   // 2.2.38: does our server offer carbons?
            ProviderManager.addIQProvider("jingle", JINGLE_NS, RawIq.Provider)
            ProviderManager.addIQProvider("services", pc.android.phonelink.jmp.call.ExtDisco.NS, RawIq.Provider)
            ProviderManager.addIQProvider("query", JmpIbr.NS, RawIq.Provider)   // in-app sign-up (XEP-0077)
            ProviderManager.addIQProvider("slot", JmpHttpUpload.NS_UPLOAD, RawIq.Provider)   // 2.2.41: XEP-0363 HTTP upload
            ready = true
        }
    }
}

/** An IQ whose child is carried as raw XML; [JmpXml] parses it. */
class RawIq private constructor(name: String, ns: String, private val attrs: String, private val inner: String?, val raw: String) : IQ(name, ns) {
    override fun getIQChildElementBuilder(xml: IQChildElementXmlStringBuilder): IQChildElementXmlStringBuilder {
        xml.append(attrs)
        if (inner == null) xml.setEmptyElement() else { xml.rightAngleBracket(); xml.append(inner) }
        return xml
    }
    object Provider : IqProvider<RawIq>() {
        override fun parse(parser: XmlPullParser, initialDepth: Int, iqData: IqData, xmlEnvironment: XmlEnvironment?, jxmppContext: JxmppContext?): RawIq {
            val name = parser.name; val ns = parser.namespace
            val raw = PacketParserUtils.parseElement(parser, true).toString()
            return RawIq(name, ns, "", null, raw)
        }
    }
    companion object {
        private val START = Regex("^\\s*<([A-Za-z][\\w.-]*)\\s+xmlns='([^']+)'([^>]*?)(/?)>", RegexOption.DOT_MATCHES_ALL)
        /** Splits our own request XML (from [JmpXml]) into the IQ child's name, namespace, other attributes and content. */
        fun request(childXml: String): RawIq {
            val m = START.find(childXml) ?: throw IllegalArgumentException("bad IQ child")
            val (name, ns, attrs, slash) = m.destructured
            val inner = if (slash == "/") null else childXml.substring(m.range.last + 1).trimEnd().removeSuffix("</$name>")
            return RawIq(name, ns, attrs, inner, childXml)
        }
    }
}

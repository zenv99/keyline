package pc.android

import pc.android.phonelink.jmp.*
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A fake XMPP stream + a scripted JMP gateway for tests. Command replies follow sgx-jmp's shapes (register -> tn_search
 * -> tn_list -> card payment link; lnp form). Nothing goes over a network.
 */
class FakeJmpStream : JmpTransport {
    override var listener: JmpTransport.Listener? = null
    @Volatile override var connected = false
    var failConnects = 0
    var authFails = false
    var resumable = false
    var sessions = 0
    var smEnabled = true
    val sent = mutableListOf<Triple<String, String, String>>()   // to, body, id
    val iqs = mutableListOf<String>()
    val active = mutableListOf<Boolean>()
    var pings = 0
    var pingOk = true
    var connects = 0

    /** Share tests: the passwords this fake server accepts (null = any). Every sign-in attempt's password is kept in [triedPasswords]. */
    @Volatile var acceptPasswords: Set<String>? = null
    val triedPasswords = mutableListOf<String>()
    /** Share tests: runs when a XEP-0077 password change arrives (the raw IQ child). Throw to make the answer fail or get lost. */
    @Volatile var passwordIqHook: ((String) -> Unit)? = null
    val passwordIqs = mutableListOf<Pair<String, String>>()   // to, IQ child

    private var epoch = 0
    /** When true a slow close only ends the stream it was started on (the real transport lets go of its stream first), never a newer one. */
    @Volatile var detachOnClose = false
    override fun connect(account: JmpAccount, net: JmpNet) {
        connects++
        triedPasswords += account.password
        if (acceptPasswords?.contains(account.password) == false) throw JmpAuthException("not-authorized")
        if (authFails) throw JmpAuthException("not-authorized")
        if (failConnects > 0) { failConnects--; throw java.io.IOException("unreachable") }
        val resumed = resumable && sessions > 0
        if (!resumed) sessions++
        epoch++
        connected = true
        listener?.onConnected(resumed)
    }
    /** Share tests: runs first in [disconnect] (a slow close). The close then ends whatever stream is up when it finishes, as the real transport does. */
    @Volatile var disconnectHook: (() -> Unit)? = null
    override fun disconnect() { val e = epoch; disconnectHook?.invoke(); if (!detachOnClose || epoch == e) connected = false }
    /** Simulates a dropped stream (radio lost, NAT timeout). */
    fun drop() { connected = false; listener?.onDisconnected(java.io.IOException("reset")) }
    override fun send(toJid: String, body: String, id: String) {
        if (!connected) throw IllegalStateException("offline")
        sent += Triple(toJid, body, id)
        if (!smEnabled) listener?.onAcked(id)
    }
    fun ackAll() = sent.forEach { listener?.onAcked(it.third) }
    fun incoming(from: String, body: String, id: String? = "in-" + System.nanoTime()) = listener?.onMessage(from, body, id)
    override fun setActive(active: Boolean) { this.active += active }
    override fun ping(): Boolean { pings++; return pingOk }

    // ---- calls (Jingle / JMI) ----
    val elements = mutableListOf<Pair<String, String>>()   // to, JMI child XML
    val jingles = mutableListOf<Pair<String, String>>()    // to, jingle child XML
    var jingleError: String? = null                         // next jingle IQ answers with this error condition
    var extDisco = ""
    var carbonsAdvertised = true
    var carbonsEnabled = 0
    val carbonIqs = mutableListOf<String>()
    /** 2.2.38: lets a test make the carbons requests slow or failing (runs on the caller's thread). */
    @Volatile var carbonIqHook: ((String) -> Unit)? = null
    /** A Message Carbons copy as the server would deliver it: [outerFrom] is the OUTER stanza's sender. */
    fun carbon(outerFrom: String?, xml: String, outerDelayed: Boolean = false) = listener?.onCarbon(outerFrom, xml, outerDelayed)
    /** Who each carbons request (the disco#info check and the enable) was addressed to. */
    val carbonTos = mutableListOf<String>()
    var own = "me@example.com/keyline"
    override val ownJid: String? get() = if (connected) own else null
    override fun sendElement(toJid: String, childXml: String, id: String) { if (!connected) throw IllegalStateException("offline"); elements += toJid to childXml }
    fun jmi(from: String, xml: String) = listener?.onJmi(from, xml)
    fun jingle(from: String, xml: String): Boolean = listener?.onJingle(from, xml) ?: false

    override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String {
        if (!connected) throw IllegalStateException("offline")
        if (childXml.startsWith("<query xmlns='jabber:iq:register'") && childXml.contains("<password>")) { passwordIqs += toJid to childXml; passwordIqHook?.invoke(childXml); return "" }
        // 2.2.38: carbons. Kept apart from [iqs] so older tests that count iqs are unaffected.
        if (childXml.contains(JmpCarbons.DISCO_INFO)) { carbonIqs += childXml; carbonTos += toJid; carbonIqHook?.invoke(childXml)
            return "<query xmlns='" + JmpCarbons.DISCO_INFO + "'><identity category='server' type='im'/>" + (if (carbonsAdvertised) "<feature var='" + JmpCarbons.NS + "'/>" else "") + "</query>" }
        if (childXml.startsWith("<enable xmlns='" + JmpCarbons.NS)) { carbonIqs += childXml; carbonTos += toJid; carbonIqHook?.invoke(childXml); carbonsEnabled++; return "" }
        iqs += childXml
        if (childXml.startsWith("<jingle")) { pc.android.jingleHook?.invoke(); jingles += toJid to childXml; jingleError?.let { jingleError = null; throw JmpIqException(it, it) }; return "" }
        if (childXml.startsWith("<services")) return extDisco
        val e = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(InputSource(StringReader(childXml))).documentElement
        if (e.localName == "query") return "<query xmlns='http://jabber.org/protocol/disco#items' node='http://jabber.org/protocol/commands'>" +
            "<item jid='cheogram.com' node='jabber:iq:register' name='Register'/><item jid='cheogram.com' node='lnp' name='#️⃣ Port in your number from another carrier'/>" +
            "<item jid='cheogram.com' node='configure calls' name='Configure Calls'/></query>"
        val node = e.getAttribute("node"); val action = e.getAttribute("action").ifEmpty { "execute" }
        val values = values(e)
        return when (node) {
            JmpNodes.REGISTER -> register(e.getAttribute("sessionid"), action, values)
            JmpNodes.PORT_IN -> lnp(action, values)
            else -> "<command xmlns='http://jabber.org/protocol/commands' node='$node' status='completed'><note type='error'>Unknown</note></command>"
        }
    }
    private fun values(e: Element): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        val fs = e.getElementsByTagNameNS("jabber:x:data", "field")
        for (i in 0 until fs.length) { val f = fs.item(i) as Element; val vs = f.getElementsByTagNameNS("jabber:x:data", "value")
            out[f.getAttribute("var")] = (0 until vs.length).map { vs.item(it).textContent } }
        return out
    }
    var lastSubmit: Map<String, List<String>> = emptyMap()
    private fun register(sid: String, action: String, v: Map<String, List<String>>): String {
        lastSubmit = v
        return when {
            sid.isEmpty() -> JmpFixtures.TN_SEARCH
            action == "cancel" -> "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' status='canceled'/>"
            v.containsKey("q") -> JmpFixtures.TN_LIST
            v.containsKey("tel") -> JmpFixtures.PAYMENT
            else -> JmpFixtures.DONE
        }
    }
    private fun lnp(action: String, v: Map<String, List<String>>): String { lastSubmit = v
        return if (action == "execute") JmpFixtures.LNP else "<command xmlns='http://jabber.org/protocol/commands' node='lnp' sessionid='p1' status='completed'><note type='info'>Port-in request received.</note></command>" }
}

/** JMP-shaped command replies (field names from sgx-jmp forms; values made up). */
object JmpFixtures {
    const val TN_SEARCH = "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' status='executing'>" +
        "<actions execute='next'><next/></actions>" +
        "<x xmlns='jabber:x:data' type='form'><title>Search Telephone Numbers</title><instructions>Enter an area code, ZIP, or city.</instructions>" +
        "<field type='fixed'><value>Numbers are from JMP.</value></field>" +
        "<field var='q' type='text-single' label='Search'><desc>Area code, ZIP, state or city</desc><required/></field>" +
        "<field var='FORM_TYPE' type='hidden'><value>jabber:iq:register</value></field></x></command>"
    const val TN_LIST = "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' status='executing'>" +
        "<actions execute='next'><prev/><next/></actions>" +
        "<x xmlns='jabber:x:data' type='form'><title>Choose Telephone Number</title>" +
        "<field var='tel' type='list-single' label='Telephone Number'><required/>" +
        "<option label='(305) 555-0142'><value>+13055550142</value></option><option label='(305) 555-0177'><value>+13055550177</value></option></field></x></command>"
    const val PAYMENT = "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' status='executing'>" +
        "<actions execute='next'><prev/><next/></actions>" +
        "<x xmlns='jabber:x:data' type='form'><title>Pay by credit card</title><field type='fixed'><value>Pay by credit card, save, then next here to continue.</value></field></x>" +
        "<x xmlns='jabber:x:oob'><url>https://pay.jmp.chat/example-session</url><desc>Pay by credit card</desc></x></command>"
    const val DONE = "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' status='completed'><note type='info'>Your JMP account is set up.</note></command>"
    const val LNP = "<command xmlns='http://jabber.org/protocol/commands' node='lnp' sessionid='p1' status='executing'>" +
        "<actions execute='complete'><complete/></actions>" +
        "<x xmlns='jabber:x:data' type='form'><title>Port in your number</title>" +
        "<instructions>Your current JMP number will be replaced by the number you are transferring in.</instructions>" +
        "<field var='tel' type='text-single' label='Phone number to port in'><required/></field>" +
        "<field var='first_name' type='text-single' label='Billing first name'><required/></field>" +
        "<field var='last_name' type='text-single' label='Billing last name'><required/></field>" +
        "<field var='street_number' type='text-single' label='Billing street number'/>" +
        "<field var='street_name' type='text-single' label='Billing street name'/>" +
        "<field var='city' type='text-single' label='Billing city'/>" +
        "<field var='state' type='text-single' label='Billing state/province code'/>" +
        "<field var='zip' type='text-single' label='Billing ZIP/postal code'/>" +
        "<field var='account_number' type='text-single' label='Account number'><desc>Required unless carrier is VoIP</desc></field>" +
        "<field var='pin' type='text-private' label='Porting PIN'><desc>Required unless your carrier has none</desc></field>" +
        "</x></command>"
}

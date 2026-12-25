package pc.android.phonelink.jmp

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringWriter
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * 2.2.38: Message Carbons (XEP-0280) for a line shared by two phones. Pure parsing and checks, no network.
 *
 * Rules (HOSS-style, tested in Keyline238CarbonsTest):
 *  - A carbon counts only when the OUTER stanza is from our own bare JID. Anything else is forged and dropped.
 *  - A received carbon is a text (or JMI call element) another phone of ours got; a sent carbon is a text another
 *    phone of ours sent. Sent carbons never alert and never count as unread.
 *  - A delayed (stored) carbon never rings.
 * Texts, numbers and message bodies are never logged here.
 */
object JmpCarbons {
    const val NS = "urn:xmpp:carbons:2"
    const val FWD_NS = "urn:xmpp:forward:0"
    const val DELAY_NS = "urn:xmpp:delay"
    const val DISCO_INFO = "http://jabber.org/protocol/disco#info"

    /** disco#info request to our server. */
    const val DISCO_REQUEST = "<query xmlns='$DISCO_INFO'/>"
    /** The enable request (sent to our server). */
    const val ENABLE = "<enable xmlns='$NS'/>"

    /** True when a disco#info answer lists the carbons feature. */
    fun advertises(discoResult: String): Boolean {
        val el = runCatching { JmpXml.parse(discoResult) }.getOrNull() ?: return false
        val kids = el.childNodes
        for (i in 0 until kids.length) {
            val k = kids.item(i)
            if (k.nodeType == Node.ELEMENT_NODE && ((k.localName ?: k.nodeName) == "feature") && (k as Element).getAttribute("var") == NS) return true
        }
        return false
    }

    /**
     * What another phone of ours received or sent. [from] / [to] are the inner message's JIDs, [jmi] its JMI elements
     * (call signalling) as XML, [delayed] true if either the forward or the inner message has a delay stamp.
     */
    class Carbon(
        val sent: Boolean, val from: String, val to: String, val id: String?, val body: String?, val stampMs: Long?, val delayed: Boolean, val jmi: List<String>,
        val oobUrl: String? = null, val oobDesc: String? = null, val subject: String? = null, val receiptId: String? = null,
    )

    fun bare(jid: String?): String = (jid ?: "").substringBefore('/').lowercase()

    /** True only for a stanza the server sent from our own account. */
    fun fromUs(outerFrom: String?, ownJid: String?): Boolean {
        // XEP-0280 section 7: the outer sender is our BARE JID. A full JID (with /resource) is not accepted.
        val own = bare(ownJid); val f = outerFrom ?: return false
        return own.isNotEmpty() && !f.contains('/') && f.lowercase() == own
    }

    /**
     * Parses one carbons element ([carbonXml], the <received/> or <sent/> child of the outer message). Returns null for a
     * forged carbon (outer sender is not us), a malformed one, or one with nothing to use.
     */
    fun parse(outerFrom: String?, ownJid: String?, carbonXml: String): Carbon? {
        if (!fromUs(outerFrom, ownJid)) return null
        val root = runCatching { JmpXml.parse(carbonXml) }.getOrNull() ?: return null
        if (root.namespaceURI != NS) return null
        val sent = when (root.localName ?: root.nodeName) { "sent" -> true; "received" -> false; else -> return null }
        val fwd = kid(root, "forwarded") ?: return null
        if (fwd.namespaceURI != FWD_NS) return null
        val msg = kid(fwd, "message") ?: return null
        val from = msg.getAttribute("from").takeIf { it.isNotEmpty() } ?: return null
        val to = msg.getAttribute("to").takeIf { it.isNotEmpty() } ?: return null
        // Only chat-ish messages; an error or groupchat copy is not a text.
        val type = msg.getAttribute("type")
        if (type == "error" || type == "groupchat" || type == "headline") return null
        val delay = kids(fwd).firstOrNull { it.namespaceURI == DELAY_NS } ?: kids(msg).firstOrNull { it.namespaceURI == DELAY_NS }
        val stamp = delay?.getAttribute("stamp")?.let { parseStamp(it) }
        val body = kid(msg, "body")?.textContent
        val subject = kid(msg, "subject")?.textContent
        val jmi = kids(msg).filter { it.namespaceURI == pc.android.phonelink.jmp.call.JNs.JMI }.mapNotNull { runCatching { serialize(it) }.getOrNull() }
        val oobEl = kids(msg).firstOrNull { it.namespaceURI == JmpOob.NS_OOB }
        val oobUrl = oobEl?.let { kid(it, "url")?.textContent?.trim()?.takeIf { u -> u.isNotEmpty() } }
        val oobDesc = oobEl?.let { kid(it, "desc")?.textContent?.trim()?.takeIf { d -> d.isNotEmpty() } }
        val receiptEl = kids(msg).firstOrNull { it.namespaceURI == JmpOob.NS_RECEIPTS && (it.localName ?: it.nodeName) == "received" }
        val receiptId = receiptEl?.getAttribute("id")?.trim()?.takeIf { it.isNotEmpty() }
        return Carbon(sent, from, to, msg.getAttribute("id").takeIf { it.isNotEmpty() }, body, stamp, delay != null, jmi, oobUrl, oobDesc, subject, receiptId)
    }

    private fun kids(e: Element): List<Element> {
        val out = ArrayList<Element>(); val n = e.childNodes
        for (i in 0 until n.length) { val c = n.item(i); if (c.nodeType == Node.ELEMENT_NODE) out += c as Element }
        return out
    }
    private fun kid(e: Element, name: String): Element? = kids(e).firstOrNull { (it.localName ?: it.nodeName.substringAfter(':')) == name }

    /** XEP-0082 date-time ("2026-12-23T07:00:00Z", optional fraction / offset) to epoch millis, or null. */
    fun parseStamp(s: String): Long? = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

    private fun serialize(el: Element): String {
        val t = TransformerFactory.newInstance().newTransformer()
        t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes")
        val w = StringWriter(); t.transform(DOMSource(el), StreamResult(w)); return w.toString()
    }
}

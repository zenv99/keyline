package pc.android.phonelink.jmp

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Built-in JMP over XMPP (phase 1). Pure Kotlin, no Android: addresses, the account, XEP-0050 ad-hoc commands with
 * XEP-0004 data forms (parse + submit), and the reconnect / keepalive policy. The network side is [JmpTransport]
 * (Smack in the app, a fake stream in tests). No crypto here: TLS is the platform's, through Smack.
 */
object JmpAddress {
    /** JMP's gateway. A phone number is the JID +1NUMBER@cheogram.com. */
    const val GATEWAY = "cheogram.com"
    /** Thread key for notices from the gateway itself (balance, port status). */
    const val SERVICE_THREAD = "JMP"

    /** E.164 for what a user typed: 10 digits = US/Canada, 11 starting with 1, or + then 8-15 digits. Else null. */
    fun normalize(input: String): String? {
        val t = input.trim()
        if (t.isEmpty() || t.any { !(it.isDigit() || it in "+-(). ") }) return null
        val d = t.filter { it.isDigit() }
        return when {
            t.startsWith("+") && d.length in 8..15 && d[0] != '0' -> "+$d"
            !t.startsWith("+") && d.length == 10 && d[0] in '2'..'9' -> "+1$d"
            !t.startsWith("+") && d.length == 11 && d[0] == '1' && d[1] in '2'..'9' -> "+$d"
            else -> null
        }
    }

    fun jidFor(e164: String): String = "$e164@$GATEWAY"

    /** The E.164 number for a gateway JID (bare or full), [SERVICE_THREAD] for the gateway itself, else null (not JMP). */
    fun threadFor(jid: String): String? {
        val bare = jid.substringBefore('/').lowercase()
        if (bare == GATEWAY) return SERVICE_THREAD
        val at = bare.lastIndexOf('@'); if (at <= 0) return null
        if (bare.substring(at + 1) != GATEWAY) return null
        val local = bare.substring(0, at)
        return local.takeIf { Regex("^\\+[1-9][0-9]{7,14}$").matches(it) }
    }

    /** +15551234567 -> +1 555-123-4567; other numbers unchanged. */
    fun pretty(n: String): String =
        if (Regex("^\\+1[0-9]{10}$").matches(n)) "+1 ${n.substring(2, 5)}-${n.substring(5, 8)}-${n.substring(8)}" else n
}

/** JMP sign-in. [toString] never shows the password. */
class JmpAccount(val jid: String, val password: String) {
    val domain: String get() = jid.substringAfter('@').substringBefore('/')
    val bareJid: String get() = jid.substringBefore('/')
    override fun toString() = "JmpAccount($bareJid)"
    override fun equals(other: Any?) = other is JmpAccount && other.jid == jid && other.password == password
    override fun hashCode() = jid.hashCode()
    companion object {
        /** Basic shape check only (the server decides): one @, non-empty name, a dotted domain, no spaces. */
        fun isValidJid(j: String): Boolean {
            val s = j.trim(); val at = s.indexOf('@')
            if (at <= 0 || at != s.lastIndexOf('@') || s.any { it.isWhitespace() }) return false
            val dom = s.substring(at + 1).substringBefore('/')
            return dom.length in 3..253 && dom.contains('.') && !dom.startsWith('.') && !dom.endsWith('.')
        }
    }
}

// ---------------- XEP-0004 data forms ----------------

enum class FieldType(val xml: String) {
    BOOLEAN("boolean"), FIXED("fixed"), HIDDEN("hidden"), JID_MULTI("jid-multi"), JID_SINGLE("jid-single"),
    LIST_MULTI("list-multi"), LIST_SINGLE("list-single"), TEXT_MULTI("text-multi"), TEXT_PRIVATE("text-private"), TEXT_SINGLE("text-single");
    val multi: Boolean get() = this == JID_MULTI || this == LIST_MULTI || this == TEXT_MULTI
    companion object { fun of(s: String?): FieldType = entries.firstOrNull { it.xml == s } ?: TEXT_SINGLE }
}

data class FormOption(val label: String, val value: String)

data class FormField(
    val name: String?, val type: FieldType, val label: String? = null, val desc: String? = null,
    val required: Boolean = false, val values: List<String> = emptyList(), val options: List<FormOption> = emptyList(),
) {
    /** What the user sees as the field name. */
    val title: String get() = label?.takeIf { it.isNotBlank() } ?: name ?: ""
}

data class DataForm(
    val type: String, val title: String? = null, val instructions: List<String> = emptyList(), val fields: List<FormField> = emptyList(),
    val reported: List<FormField> = emptyList(), val items: List<List<FormField>> = emptyList(),
) {
    /** Starting values for the fields the user can change (and hidden ones, which go back as they came). */
    fun initialValues(): Map<String, List<String>> = fields.filter { it.name != null && it.type != FieldType.FIXED }.associate { f ->
        f.name!! to (if (f.type == FieldType.BOOLEAN) listOf(boolValue(f.values.firstOrNull())) else f.values)
    }
    /** Required fields still empty. */
    fun missing(values: Map<String, List<String>>): List<FormField> = fields.filter { f ->
        f.required && f.name != null && f.type != FieldType.FIXED && f.type != FieldType.HIDDEN && f.type != FieldType.BOOLEAN &&
            (values[f.name] ?: f.values).none { it.isNotBlank() }
    }
    companion object { fun boolValue(v: String?) = if (v == "1" || v.equals("true", true)) "true" else "false" }
}

// ---------------- XEP-0050 ad-hoc commands ----------------

enum class CmdStatus { EXECUTING, COMPLETED, CANCELED }
enum class CmdAction(val xml: String) { EXECUTE("execute"), NEXT("next"), PREV("prev"), COMPLETE("complete"), CANCEL("cancel") }
data class CmdNote(val type: String, val text: String)

/** One step of a command, as the server returned it. [links] are out-of-band URLs (jabber:x:oob), e.g. the card payment page. */
data class CommandStep(
    val node: String, val sessionId: String?, val status: CmdStatus, val form: DataForm?, val notes: List<CmdNote>,
    val actions: Set<CmdAction>, val defaultAction: CmdAction?, val links: List<JmpLink>,
) {
    val done: Boolean get() = status != CmdStatus.EXECUTING
    /** The action for the main button: the server's default, else complete, else next. */
    val primary: CmdAction? get() = when {
        done -> null
        defaultAction != null && defaultAction in actions -> defaultAction
        CmdAction.COMPLETE in actions -> CmdAction.COMPLETE
        CmdAction.NEXT in actions -> CmdAction.NEXT
        actions.isEmpty() -> CmdAction.COMPLETE   // XEP-0050: no <actions/> means a single-stage form, finish with complete
        else -> null
    }
}

data class JmpLink(val url: String, val desc: String?)

class JmpXmlException(msg: String) : Exception(msg)

/** XEP-0050 / XEP-0004 XML. Parses with the platform XML parser, DOCTYPE refused, no entity expansion. */
object JmpXml {
    const val NS_COMMANDS = "http://jabber.org/protocol/commands"
    const val NS_DATA = "jabber:x:data"
    const val NS_OOB = "jabber:x:oob"
    const val NS_DISCO_ITEMS = "http://jabber.org/protocol/disco#items"

    internal fun parse(xml: String): Element {
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) throw JmpXmlException("DOCTYPE not allowed")
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { f.isExpandEntityReferences = false }
        return try { f.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement }
        catch (e: Exception) { throw JmpXmlException("bad XML: ${e.javaClass.simpleName}") }
    }

    private fun Element.kids(name: String? = null): List<Element> {
        val out = ArrayList<Element>(); val n = childNodes
        for (i in 0 until n.length) { val c = n.item(i); if (c.nodeType == Node.ELEMENT_NODE && (name == null || local(c) == name)) out += c as Element }
        return out
    }
    private fun local(n: Node): String = n.localName ?: n.nodeName.substringAfter(':')
    private fun Element.attr(a: String): String? = getAttribute(a).takeIf { hasAttribute(a) }
    private fun Element.text(): String = textContent ?: ""
    private fun Element.kidText(name: String): String? = kids(name).firstOrNull()?.text()

    fun parseCommand(xml: String): CommandStep {
        val c = parse(xml)
        if (local(c) != "command") throw JmpXmlException("not a command")
        val node = c.attr("node") ?: throw JmpXmlException("command without node")
        val status = when (c.attr("status")) { "completed" -> CmdStatus.COMPLETED; "canceled" -> CmdStatus.CANCELED; else -> CmdStatus.EXECUTING }
        val actEl = c.kids("actions").firstOrNull()
        val actions = actEl?.kids()?.mapNotNull { a -> CmdAction.entries.firstOrNull { it.xml == local(a) } }?.toSet() ?: emptySet()
        val def = actEl?.attr("execute")?.let { e -> CmdAction.entries.firstOrNull { it.xml == e } }
        val notes = c.kids("note").map { CmdNote(it.attr("type") ?: "info", it.text().trim()) }
        val forms = c.kids("x").filter { (it.namespaceURI ?: NS_DATA) == NS_DATA && it.kids("url").isEmpty() }
        val links = ArrayList<JmpLink>()
        fun collect(e: Element) {
            if (local(e) == "x" && (e.namespaceURI == NS_OOB || (e.namespaceURI == null && e.kids("url").isNotEmpty()))) {
                e.kidText("url")?.trim()?.takeIf { safeUrl(it) }?.let { links += JmpLink(it, e.kidText("desc")?.trim()?.ifBlank { null }) }
            }
            e.kids().forEach { collect(it) }
        }
        collect(c)
        return CommandStep(node, c.attr("sessionid"), status, forms.firstOrNull()?.let { parseForm(it) }, notes, actions, def, links.distinctBy { it.url })
    }

    /** Only https links are opened (card payment page and similar). */
    fun safeUrl(u: String): Boolean = u.startsWith("https://") && u.length < 2048 && u.none { it.isWhitespace() }

    private fun parseField(f: Element) = FormField(
        name = f.attr("var"), type = FieldType.of(f.attr("type")), label = f.attr("label"), desc = f.kidText("desc")?.trim(),
        required = f.kids("required").isNotEmpty(), values = f.kids("value").map { it.text() },
        options = f.kids("option").map { o -> val v = o.kidText("value") ?: ""; FormOption(o.attr("label") ?: v, v) },
    )

    private fun parseForm(x: Element) = DataForm(
        type = x.attr("type") ?: "form", title = x.kidText("title"), instructions = x.kids("instructions").map { it.text().trim() },
        fields = x.kids("field").map { parseField(it) },
        reported = x.kids("reported").firstOrNull()?.kids("field")?.map { parseField(it) } ?: emptyList(),
        items = x.kids("item").map { it.kids("field").map { f -> parseField(f) } },
    )

    fun esc(s: String): String = buildString(s.length) {
        for (ch in s) when (ch) {
            '<' -> append("&lt;"); '>' -> append("&gt;"); '&' -> append("&amp;"); '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> if (ch == '\t' || ch == '\n' || ch == '\r' || ch >= ' ') append(ch)   // drop characters XML can't carry
        }
    }

    /**
     * The <command/> child for an execute / next / prev / complete / cancel request. With [form] and [values], a submit
     * form goes along: every field the user can change plus hidden fields (fixed fields are never sent back).
     */
    fun commandRequest(node: String, sessionId: String? = null, action: CmdAction? = null, form: DataForm? = null, values: Map<String, List<String>> = emptyMap()): String =
        buildString {
            append("<command xmlns='").append(NS_COMMANDS).append("' node='").append(esc(node)).append('\'')
            if (sessionId != null) append(" sessionid='").append(esc(sessionId)).append('\'')
            if (action != null && action != CmdAction.EXECUTE) append(" action='").append(action.xml).append('\'')
            if (form != null && action != CmdAction.CANCEL && action != CmdAction.PREV) {
                append("><x xmlns='").append(NS_DATA).append("' type='submit'>")
                form.fields.filter { it.name != null && it.type != FieldType.FIXED }.forEach { f ->
                    val vs = values[f.name] ?: f.values
                    val out = when {
                        node == JmpNodes.REGISTER && f.name == "code" && f.type == FieldType.TEXT_SINGLE -> vs.take(1).map { it.trim() }
                        f.type == FieldType.BOOLEAN -> listOf(if (DataForm.boolValue(vs.firstOrNull()) == "true") "1" else "0")
                        f.type.multi -> vs.flatMap { it.split('\n') }.map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
                        else -> vs.take(1)
                    }
                    append("<field var='").append(esc(f.name!!)).append("'>")
                    out.forEach { append("<value>").append(esc(it)).append("</value>") }
                    append("</field>")
                }
                append("</x></command>")
            } else append("/>")
        }

    /** disco#items for the gateway's command list: (node, name). */
    fun parseCommandList(xml: String): List<Pair<String, String>> {
        val q = parse(xml)
        return q.kids("item").mapNotNull { i -> i.attr("node")?.let { n -> n to (i.attr("name") ?: n) } }
    }
    fun commandListRequest(): String = "<query xmlns='$NS_DISCO_ITEMS' node='$NS_COMMANDS'/>"
}

/** JMP command nodes on cheogram.com (sgx-jmp source, commit f11a4a2). */
object JmpNodes {
    const val REGISTER = "jabber:iq:register"
    const val PORT_IN = "lnp"
    const val CALL_SETTINGS = "configure calls"
    const val PORT_OUT_PIN = "set-port-out-pin"
    /** 2.2.31: sgx-jmp "referral codes" (1 free month for friend, 1 month credit after they pay). */
    const val REFERRAL_CODES = "referral codes"
    /** 2.2.31: sgx-jmp "subaccount" (additional line at $2.45/mo USD from same JMP balance). */
    const val SUBACCOUNT = "subaccount"
}

// ---------------- reconnect and keepalive ----------------

/** Reconnect delays: 2, 4, 8 ... up to 5 min. A sign-in error stops retries until the user signs in again. */
object JmpBackoff {
    const val MAX_MS = 300_000L
    fun delayMs(attempt: Int): Long = (2_000L shl attempt.coerceIn(0, 8)).coerceAtMost(MAX_MS)
}

/**
 * Keepalive aligned with SMP. KeyLine's SMP sockets use TCP keepalive every [smpKeepIdleSec] (30 s by default); the XMPP
 * ping runs on a whole multiple of it, kept between 240 and 300 s (Conversations uses up to 300 s), so its radio wake can
 * fall in the same window as an SMP probe instead of adding its own. Off (0) uses 270 s.
 */
object JmpKeepAlive {
    fun pingSec(smpKeepIdleSec: Int): Int {
        if (smpKeepIdleSec <= 0) return 270
        if (smpKeepIdleSec >= 240) return smpKeepIdleSec.coerceAtMost(300)
        var k = 240 / smpKeepIdleSec; if (k * smpKeepIdleSec < 240) k++
        val v = k * smpKeepIdleSec
        return if (v <= 300) v else 270
    }
    /** Ping only if nothing went over the stream for [intervalSec]. */
    fun due(lastTrafficMs: Long, nowMs: Long, intervalSec: Int) = nowMs - lastTrafficMs >= intervalSec * 1000L
}

/** Network settings from KeyLine: SOCKS proxy (Tor) if on, and the SMP keepalive to align with. */
data class JmpNet(val socksHost: String? = null, val socksPort: Int = 0, val smpKeepIdleSec: Int = 30) {
    val viaTor: Boolean get() = socksHost != null && socksPort > 0
}

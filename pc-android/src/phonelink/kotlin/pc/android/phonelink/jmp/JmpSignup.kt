package pc.android.phonelink.jmp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app JMP sign-up (2.2.16): KeyLine makes ONE Jabber account for the user on one user tap (XEP-0077 in-band
 * registration), saves it Keystore-encrypted on the phone and signs in; JMP's own register / lnp forms then run
 * unchanged in [pc.android.phonelink.JmpCommandScreen]. No company server, proxy or relay is involved.
 *
 * Server: jabber.fr (JabberFR volunteers). It is the default "magic create" domain in Cheogram Android
 * (Config.MAGIC_CREATE_DOMAIN) and XMPP Providers lists in-app registration with no email and no CAPTCHA.
 *
 * One account per tap: a tap sends at most one registration. The new sign-in is saved as "pending" before it is sent,
 * so if the answer is lost the next tap first checks whether that account works instead of making another one.
 */
enum class JmpSignupReason { TAKEN, REFUSED, NEEDS_WEB, RATE_LIMIT, OFFLINE, UNKNOWN }

class JmpRegisterException(val reason: JmpSignupReason) : Exception(reason.name)

/** In-band registration on a Jabber server (Smack in the app, a fake in tests). Blocking. */
interface JmpRegistrar {
    /** Registers [username]@[domain]. One get (fields) and at most one set. Throws [JmpRegisterException]. */
    fun register(domain: String, username: String, password: String, net: JmpNet)
    /** True if the sign-in works, false if the server refuses it. Throws on network errors. */
    fun canSignIn(account: JmpAccount, net: JmpNet): Boolean
}

data class JmpSignupState(val phase: Phase = Phase.IDLE, val reason: JmpSignupReason? = null) {
    enum class Phase { IDLE, WORKING, DONE, FAILED }
}

/** XEP-0077 XML. Pure Kotlin; parsing reuses [JmpXml.parse] (DOCTYPE refused, no entities). */
object JmpIbr {
    const val NS = "jabber:iq:register"
    const val GET = "<query xmlns='$NS'/>"

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;").replace("\"", "&quot;")
    fun submit(username: String, password: String) = "<query xmlns='$NS'><username>" + esc(username) + "</username><password>" + esc(password) + "</password></query>"

    /** Fields the server asked for. null = we can fill them (username + password only); else why not. */
    fun check(raw: String): JmpSignupReason? {
        val q = runCatching { JmpXml.parse(raw) }.getOrNull() ?: return JmpSignupReason.REFUSED
        val kids = elements(q)
        if (kids.any { local(it) == "registered" }) return JmpSignupReason.REFUSED
        val legacy = kids.filter { it.namespaceURI == NS || it.namespaceURI == null }.map { local(it) }
            .filterNot { it in setOf("instructions", "x", "registered") }.toSet()
        val form = kids.firstOrNull { local(it) == "x" && it.namespaceURI == JmpXml.NS_DATA }
        if (form != null) {
            val extra = elements(form).filter { local(it) == "field" }.filter { f ->
                val v = f.getAttribute("var"); val type = f.getAttribute("type")
                v !in setOf("username", "password", "FORM_TYPE") && type != "hidden" && type != "fixed" &&
                    (elements(f).any { local(it) == "required" } || v in setOf("ocr", "challenge", "captcha") || elements(f).any { local(it) == "media" })
            }
            if (extra.isNotEmpty()) return JmpSignupReason.NEEDS_WEB
        }
        if ("username" !in legacy || "password" !in legacy) return JmpSignupReason.NEEDS_WEB
        if ((legacy - setOf("username", "password")).isNotEmpty()) return JmpSignupReason.NEEDS_WEB
        return null
    }

    /** XMPP error condition -> what we tell the user. */
    fun reasonFor(condition: String): JmpSignupReason = when (condition.lowercase().replace('_', '-')) {
        "conflict" -> JmpSignupReason.TAKEN
        "policy-violation", "resource-constraint" -> JmpSignupReason.RATE_LIMIT
        "remote-server-timeout", "remote-server-not-found" -> JmpSignupReason.OFFLINE
        else -> JmpSignupReason.REFUSED
    }

    private fun elements(e: org.w3c.dom.Element): List<org.w3c.dom.Element> {
        val out = ArrayList<org.w3c.dom.Element>(); val n = e.childNodes
        for (i in 0 until n.length) { val c = n.item(i); if (c.nodeType == org.w3c.dom.Node.ELEMENT_NODE) out += c as org.w3c.dom.Element }
        return out
    }
    private fun local(n: org.w3c.dom.Node): String = n.localName ?: n.nodeName.substringAfter(':')
}

/** Random sign-in for the new account. Uses the platform's SecureRandom (no crypto of ours). */
object JmpCreds {
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val DIGITS = "0123456789"
    private const val PW = LOWER + "ABCDEFGHIJKLMNOPQRSTUVWXYZ" + DIGITS
    fun username(r: java.util.Random): String = LOWER[r.nextInt(LOWER.length)] + (1 until 12).map { (LOWER + DIGITS)[r.nextInt(36)] }.joinToString("")
    fun password(r: java.util.Random): String = (0 until 24).map { PW[r.nextInt(PW.length)] }.joinToString("")
}

class JmpSignup(
    private val registrar: JmpRegistrar,
    private val vault: JmpVault,
    private val signIn: (JmpAccount) -> Unit,
    private val net: () -> JmpNet,
    private val random: java.util.Random = SecureRandom(),
    val domain: String = DOMAIN,
) {
    private val busy = AtomicBoolean(false)
    private val _state = MutableStateFlow(JmpSignupState())
    val state: StateFlow<JmpSignupState> = _state

    /**
     * One user tap. Blocking (call off the main thread). Returns the account, or null (see [state]). Never more than one
     * registration per call, and none at all while a sign-in is saved or another tap is running.
     */
    fun run(): JmpAccount? {
        if (!busy.compareAndSet(false, true)) return null
        try {
            vault.account()?.let { _state.value = JmpSignupState(JmpSignupState.Phase.DONE); return it }
            _state.value = JmpSignupState(JmpSignupState.Phase.WORKING)
            vault.pending()?.let { p ->
                if (registrar.canSignIn(p, net())) { finish(p); return p }
                vault.clearPending()
            }
            val acc = JmpAccount(JmpCreds.username(random) + "@" + domain, JmpCreds.password(random))
            vault.savePending(acc)
            registrar.register(domain, acc.jid.substringBefore('@'), acc.password, net())
            finish(acc); return acc
        } catch (e: JmpRegisterException) {
            // A clear "no" means nothing was made: forget the pending sign-in. Lost answers keep it for the next tap.
            if (e.reason != JmpSignupReason.UNKNOWN && e.reason != JmpSignupReason.OFFLINE) vault.clearPending()
            _state.value = JmpSignupState(JmpSignupState.Phase.FAILED, e.reason); return null
        } catch (e: Exception) {
            _state.value = JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.OFFLINE); return null
        } finally { busy.set(false) }
    }

    private fun finish(a: JmpAccount) { vault.clearPending(); signIn(a); _state.value = JmpSignupState(JmpSignupState.Phase.DONE) }

    fun reset() { if (!busy.get()) _state.value = JmpSignupState() }

    companion object { const val DOMAIN = "jabber.fr" }
}

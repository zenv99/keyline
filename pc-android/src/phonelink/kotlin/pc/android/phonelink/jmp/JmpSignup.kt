package pc.android.phonelink.jmp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app JMP sign-up (2.2.16, hardened 2.2.22): KeyLine makes ONE Jabber account for the user on one user tap
 * (XEP-0077 in-band registration), saves it Keystore-encrypted on the phone and signs in; JMP's own register / lnp
 * forms then run unchanged in [pc.android.phonelink.JmpCommandScreen]. No company server, proxy or relay is involved.
 *
 * Servers (verified Category A XMPP Providers with open XEP-0077 in-band registration, no email, no CAPTCHA):
 * tried in order — jabber.fr (primary), yax.im (backup 1), xmpp.party (backup 2).
 *
 * One account per tap: a tap registers at most one account. The new sign-in is saved as "pending" before it is sent,
 * so if the answer is lost the next tap first checks whether that account works instead of making another one.
 */
enum class JmpSignupReason { TAKEN, REFUSED, NEEDS_WEB, RATE_LIMIT, OFFLINE, SAVE_FAILED, UNKNOWN }

/** Short, stable error codes shown on the failure screen (never contain personal data). */
object JmpSignupCodes {
    const val CONN = "E-REG-CONN"
    const val INFO = "E-REG-INFO"
    const val FORM = "E-REG-FORM"
    const val WEB = "E-REG-WEB"
    const val SUB = "E-REG-SUB"
    const val TAKEN = "E-REG-TAKEN"
    const val RATE = "E-REG-RATE"
    const val REF = "E-REG-REF"
    const val SAVE = "E-REG-SAVE"
    const val PEND = "E-REG-PEND"

    fun forReason(reason: JmpSignupReason): String = when (reason) {
        JmpSignupReason.OFFLINE -> CONN
        JmpSignupReason.NEEDS_WEB -> WEB
        JmpSignupReason.RATE_LIMIT -> RATE
        JmpSignupReason.REFUSED -> REF
        JmpSignupReason.TAKEN -> TAKEN
        JmpSignupReason.SAVE_FAILED -> SAVE
        JmpSignupReason.UNKNOWN -> SUB
    }
}

class JmpRegisterException(
    val reason: JmpSignupReason,
    val code: String = JmpSignupCodes.forReason(reason),
) : Exception(reason.name)

/** In-band registration on a Jabber server (Smack in the app, a fake in tests). Blocking. */
interface JmpRegistrar {
    /** Registers [username]@[domain]. One get (fields) and at most one set. Throws [JmpRegisterException]. */
    fun register(domain: String, username: String, password: String, net: JmpNet)
    /** True if the sign-in works, false if the server refuses it. Throws on network errors. */
    fun canSignIn(account: JmpAccount, net: JmpNet): Boolean
}

data class JmpSignupState(
    val phase: Phase = Phase.IDLE,
    val reason: JmpSignupReason? = null,
    val code: String? = null,
) {
    enum class Phase { IDLE, WORKING, DONE, FAILED }
    val errorCode: String? get() = code ?: reason?.let { JmpSignupCodes.forReason(it) }
}

/** XEP-0077 XML. Pure Kotlin; parsing reuses [JmpXml.parse] (DOCTYPE refused, no entities). */
object JmpIbr {
    const val NS = "jabber:iq:register"
    const val GET = "<query xmlns='$NS'/>"

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;").replace("\"", "&quot;")
    /** Error answers to a password change that mean "not done" for sure (RFC 6120 / XEP-0077). Any other error can still have been applied. */
    fun refusedForSure(condition: String): Boolean = condition.lowercase().replace('_', '-') in setOf(
        "bad-request", "forbidden", "not-allowed", "not-acceptable", "not-authorized", "feature-not-implemented", "service-unavailable",
        "policy-violation", "item-not-found", "jid-malformed", "registration-required")
    /** XEP-0077 shows the change sent to the server's own address; Prosody and ejabberd also take the account's address. Retry there when it is "not a service". */
    fun tryServerAddress(condition: String): Boolean = condition.lowercase().replace('_', '-') in setOf("service-unavailable", "feature-not-implemented", "item-not-found")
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
    val domains: List<String> = if (domain == DOMAIN) DOMAINS else listOf(domain),
    private val log: (String) -> Unit = { JmpConnect.log(it) },
) {
    private val busy = AtomicBoolean(false)
    private val _state = MutableStateFlow(JmpSignupState())
    val state: StateFlow<JmpSignupState> = _state

    /**
     * One user tap. Blocking (call off the main thread). Returns the account, or null (see [state]). Never more than one
     * registered account per call, and none at all while a sign-in is saved or another tap is running.
     */
    fun run(): JmpAccount? {
        if (!busy.compareAndSet(false, true)) return null
        try {
            vault.account()?.let { _state.value = JmpSignupState(JmpSignupState.Phase.DONE); return it }
            _state.value = JmpSignupState(JmpSignupState.Phase.WORKING)
            vault.pending()?.let { p ->
                log("jmp_signup step=pending_check host=${p.domain}")
                val ok = try {
                    registrar.canSignIn(p, net())
                } catch (e: Exception) {
                    log("jmp_signup step=pending_check host=${p.domain} err: ${JmpConnect.tag(e)}")
                    _state.value = JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.OFFLINE, JmpSignupCodes.PEND)
                    return null
                }
                if (ok) return finishOrFail(p)
                runCatching { vault.clearPending() }
            }
            val list = domains.ifEmpty { listOf(domain) }
            var lastErr = JmpRegisterException(JmpSignupReason.OFFLINE, JmpSignupCodes.CONN)
            for (idx in list.indices) {
                val d = list[idx]
                val acc = JmpAccount(JmpCreds.username(random) + "@" + d, JmpCreds.password(random))
                try {
                    vault.savePending(acc)
                } catch (e: Exception) {
                    log("jmp_signup step=save_pending host=$d err: ${JmpConnect.tag(e)}")
                    _state.value = JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.SAVE_FAILED, JmpSignupCodes.SAVE)
                    return null
                }
                try {
                    registrar.register(d, acc.jid.substringBefore('@'), acc.password, net())
                    return finishOrFail(acc)
                } catch (e: JmpRegisterException) {
                    lastErr = e
                    if (e.reason == JmpSignupReason.UNKNOWN) {
                        // Answer lost after submit: keep pending so the next tap checks it first instead of making another account.
                        _state.value = JmpSignupState(JmpSignupState.Phase.FAILED, e.reason, e.code)
                        return null
                    }
                    // Clear "no" or never submitted: nothing was created on this server.
                    val hasNext = idx + 1 < list.size
                    if (e.reason != JmpSignupReason.OFFLINE || hasNext) runCatching { vault.clearPending() }
                    if (hasNext) {
                        log("jmp_signup step=fallback from=$d next=${list[idx + 1]} code=${e.code}")
                    }
                } catch (e: Exception) {
                    log("jmp_signup step=register host=$d err: ${JmpConnect.tag(e)}")
                    lastErr = JmpRegisterException(JmpSignupReason.OFFLINE, JmpSignupCodes.CONN)
                    val hasNext = idx + 1 < list.size
                    if (hasNext) {
                        runCatching { vault.clearPending() }
                        log("jmp_signup step=fallback from=$d next=${list[idx + 1]} code=${lastErr.code}")
                    }
                }
            }
            _state.value = JmpSignupState(JmpSignupState.Phase.FAILED, lastErr.reason, lastErr.code)
            return null
        } finally { busy.set(false) }
    }

    private fun finishOrFail(a: JmpAccount): JmpAccount? {
        try {
            vault.clearPending()
            signIn(a)
        } catch (e: Exception) {
            log("jmp_signup step=save_account host=${a.domain} err: ${JmpConnect.tag(e)}")
            _state.value = JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.SAVE_FAILED, JmpSignupCodes.SAVE)
            return null
        }
        log("jmp_signup step=ok host=${a.domain}")
        _state.value = JmpSignupState(JmpSignupState.Phase.DONE)
        return a
    }

    fun reset() { if (!busy.get()) _state.value = JmpSignupState() }

    companion object {
        const val DOMAIN = "jabber.fr"
        /** Verified Category A XMPP servers with open XEP-0077 IBR (no email, no CAPTCHA), tried in order. */
        val DOMAINS = listOf("jabber.fr", "yax.im", "xmpp.party")
    }
}

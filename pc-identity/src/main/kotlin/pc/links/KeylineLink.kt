package pc.links

import java.net.URI
import java.net.URLDecoder

/**
 * One-click "Connect on Keyline" / "Join group" links (A+ Social connector, docs/aplus-social-connector.md).
 *
 *   keyline://connect?handle=@alice&pubkey=<hex|b64>&link=<url-encoded simplex: or https contact link>&source=aplussocial
 *   keyline://group?id=<id>&name=<name>&link=<url-encoded group link>&source=aplussocial
 *   keyline://plus?key=KL-PLUS-...     (Unlock Plus; key is prefilled, never unlocked until the user confirms)
 *   https://keyline.tech/u/<handle>?link=...&source=...        https://keyline.tech/g/<id>?name=...&link=...
 *
 * Parsing never connects or unlocks anything: the app shows a confirmation screen and only acts on the user's tap.
 * Plus keys must not be logged. Plus.toString() redacts the key.
 * Without a `link` the app can show who it is but can't connect (no public directory yet), and says so.
 */
sealed class KeylineLink {
    abstract val source: String?
    abstract val link: String?
    data class Connect(val handle: String?, val pubkey: String?, override val link: String?, override val source: String?) : KeylineLink()
    data class Group(val id: String?, val name: String?, override val link: String?, override val source: String?) : KeylineLink()
    /** A Plus license key carried in a deep link. [key] is present only if it looks like a KL-PLUS token. */
    data class Plus(val key: String?, override val source: String?) : KeylineLink() {
        override val link: String? get() = null
        override fun toString(): String = "Plus(key=${if (key.isNullOrEmpty()) "none" else "redacted"}, source=$source)"
    }

    val connectable: Boolean get() = link != null

    companion object {
        const val SCHEME = "keyline"
        const val WEB_HOST = "keyline.tech"
        private val HANDLE = Regex("^@?[A-Za-z0-9_.]{2,32}$")
        private val SAFE_TEXT = Regex("[\\p{Cntrl}<>]")
        /** Connection links we hand to the chat core: SimpleX-protocol URIs or https invitation links only. */
        private fun safeLink(s: String?): String? = s?.trim()?.takeIf {
            it.length <= 4096 && (it.startsWith("simplex:", true) || it.startsWith("https://", true) || it.startsWith("keyline://c#", true)) && !it.contains(' ')
        }
        private fun clean(s: String?, max: Int) = s?.replace(SAFE_TEXT, "")?.trim()?.take(max)?.takeIf { it.isNotEmpty() }
        private fun handle(s: String?) = s?.trim()?.takeIf { HANDLE.matches(it) }?.let { if (it.startsWith("@")) it else "@$it" }

        fun isKeylineLink(uri: String): Boolean = runCatching {
            val u = URI(uri.trim())
            val host = u.host
            u.scheme.equals(SCHEME, true) && (host.equals("connect", true) || host.equals("group", true) || host.equals("plus", true)) ||
                (u.scheme.equals("https", true) && u.host.equals(WEB_HOST, true) &&
                (u.rawPath.startsWith("/u/") || u.rawPath.startsWith("/g/")))
        }.getOrDefault(false)

        fun parse(uri: String): KeylineLink? = runCatching {
            val u = URI(uri.trim())
            val q = query(u.rawQuery)
            val src = clean(q["source"], 40)
            when {
                u.scheme.equals(SCHEME, true) && u.host.equals("connect", true) ->
                    Connect(handle(q["handle"]), clean(q["pubkey"], 128), safeLink(q["link"]), src)
                u.scheme.equals(SCHEME, true) && u.host.equals("group", true) ->
                    Group(clean(q["id"], 64), clean(q["name"], 64), safeLink(q["link"]), src)
                u.scheme.equals(SCHEME, true) && u.host.equals("plus", true) ->
                    Plus(plusKey(q["key"]), src)
                u.scheme.equals("https", true) && u.host.equals(WEB_HOST, true) -> {
                    val parts = u.rawPath.trim('/').split('/')
                    val seg = parts.getOrNull(1)?.let { URLDecoder.decode(it, "UTF-8") }
                    when (parts.firstOrNull()) {
                        "u" -> Connect(handle(seg), clean(q["pubkey"], 128), safeLink(q["link"]), src)
                        "g" -> Group(clean(seg, 64), clean(q["name"], 64), safeLink(q["link"]), src)
                        else -> null
                    }
                }
                else -> null
            }?.takeIf { it !is Connect || it.handle != null || it.link != null }
        }.getOrNull()

        /** Accepts only a KL-PLUS- token (base64url body). Never logs. Returns null if the parameter is missing or malformed. */
        fun plusKey(s: String?): String? {
            val t = s?.trim()?.replace("\r", "")?.replace("\n", "") ?: return null
            if (!t.startsWith("KL-PLUS-") || t.length > 1024) return null
            val body = t.removePrefix("KL-PLUS-")
            if (body.isEmpty() || body.any { c -> c !in 'A'..'Z' && c !in 'a'..'z' && c !in '0'..'9' && c != '-' && c != '_' }) return null
            return t
        }

        private fun query(raw: String?): Map<String, String> = raw?.split('&')?.mapNotNull { kv ->
            val i = kv.indexOf('='); if (i <= 0) null else URLDecoder.decode(kv.substring(0, i), "UTF-8") to URLDecoder.decode(kv.substring(i + 1), "UTF-8")
        }?.toMap() ?: emptyMap()
    }
}

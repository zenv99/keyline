package pc.android.phonelink.jmp

import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder

/** One number from JMP's public list. [e164] like +15715125647, [pretty] like (571) 512-5647, [place] like "Fairfax, VA". */
data class JmpTel(val e164: String, val pretty: String, val place: String)

/**
 * 2.2.18 in-app number search. Reads JMP's own public list (https://jmp.chat/tels?q=...) straight from the phone, through
 * KeyLine's Tor SOCKS proxy when it is on. No company server or proxy in between. One request per search the user makes;
 * nothing is reserved or signed up here.
 */
object JmpTels {
    const val SEARCH_URL = "https://jmp.chat/tels?q="
    /** Suggested area codes shown as chips (no phone permission, no SIM or locale read). */
    val SUGGESTED_AREA_CODES = listOf("212", "415", "305", "312", "206", "512")
    private val ITEM = Regex("""<a href="/register\?tel=%2B(\d{11,15})"[^>]*>([^<]+)</a>\s*\(([^)]*)\)""")

    fun url(q: String): String = SEARCH_URL + URLEncoder.encode(q.trim(), "UTF-8")

    /** Parses JMP's page. Unknown layout = empty list. */
    fun parse(html: String): List<JmpTel> = ITEM.findAll(html).map { m ->
        JmpTel("+" + m.groupValues[1], m.groupValues[2].trim(), titleCase(m.groupValues[3].trim()))
    }.distinctBy { it.e164 }.toList()

    private fun titleCase(s: String): String {
        val comma = s.lastIndexOf(',')
        val (city, st) = if (comma > 0) s.substring(0, comma) to s.substring(comma) else s to ""
        return city.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } + st.uppercase()
    }

    /** Worth searching: 3+ characters (area code, city or digits). */
    fun searchable(q: String) = q.trim().length >= 3

    /** Blocking; call off the main thread. */
    fun fetch(q: String, net: JmpNet, timeoutMs: Int = 20_000): List<JmpTel> {
        if (!searchable(q)) return emptyList()
        val proxy = if (net.viaTor) Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(net.socksHost, net.socksPort)) else Proxy.NO_PROXY
        val c = URL(url(q)).openConnection(proxy) as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.instanceFollowRedirects = false
            if (c.responseCode != 200) return emptyList()
            val body = c.inputStream.use { s -> String(s.readBytes(), Charsets.UTF_8).take(512 * 1024) }
            return parse(body)
        } finally { c.disconnect() }
    }
}

/**
 * 2.2.18: puts the number the user picked into JMP's register form, so they don't type it again. Only fills an empty
 * field; the user still reads and submits each JMP form. UNCONFIRMED: JMP's exact field names (needs a real sign-up).
 */
object JmpPrefill {
    private fun digits(s: String) = s.filter { it.isDigit() }
    private fun last10(s: String) = digits(s).takeLast(10)
    private val TEL_WORDS = listOf("tel", "number", "phone", "search", "q")

    fun apply(form: DataForm?, e164: String?, values: MutableMap<String, List<String>>) {
        if (form == null || e164.isNullOrBlank() || last10(e164).length != 10) return
        val want = last10(e164)
        form.fields.forEach { f ->
            val name = f.name ?: return@forEach
            if (values[name].orEmpty().any { it.isNotBlank() }) return@forEach
            when (f.type) {
                FieldType.LIST_SINGLE -> f.options.firstOrNull { last10(it.value) == want || last10(it.label) == want }?.let { values[name] = listOf(it.value) }
                FieldType.TEXT_SINGLE -> {
                    val key = (name + " " + f.title).lowercase()
                    if (TEL_WORDS.any { w -> Regex("\\b" + w + "\\b").containsMatchIn(key) }) values[name] = listOf(e164)
                }
                else -> {}
            }
        }
    }
}

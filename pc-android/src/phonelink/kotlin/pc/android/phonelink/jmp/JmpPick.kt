package pc.android.phonelink.jmp

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder

/** One number from JMP's public list. [e164] like +15715125647, [pretty] like (571) 512-5647, [place] like "Fairfax, VA".
 *  [extra] is JMP's extra price for a premium number, like "+$50.00", or "" for a normal number. */
data class JmpTel(val e164: String, val pretty: String, val place: String, val extra: String = "")

/**
 * 2.2.18 in-app number search. Reads JMP's own public list (https://jmp.chat/tels?q=...) straight from the phone, through
 * KeyLine's Tor SOCKS proxy when it is on. No company server or proxy in between. One request per search the user makes;
 * nothing is reserved or signed up here.
 */
object JmpTels {
    const val SEARCH_URL = "https://jmp.chat/tels?q="
    /** Suggested area codes shown as chips (no phone permission, no SIM or locale read). 2.2.19: codes that had numbers on
     *  JMP's list on Dec 17, 2026 (212, 305, 312 and 512 had none; 415 and 206 were all +$50 premium numbers). */
    val SUGGESTED_AREA_CODES = listOf("571", "323", "510", "302", "218", "408")
    private val ITEM = Regex("""<a href="/register\?tel=%2B(\d{11,15})"[^>]*>([^<]+)</a>\s*\(([^)]*)\)\s*(\+\$\s*[\d.,]+)?""")

    /**
     * 2.2.19 / 2.2.30: JMP's search takes an area code, ZIP, 2-letter state/province, city, vanity pattern (~777, ~KEY),
     * or a 6–7 digit prefix. Full state/province names ("Texas", "Ontario") normalize to their 2-letter code ("TX", "ON"),
     * and full phone numbers normalize to their 7-digit prefix.
     */
    fun normalizeQuery(q: String): String {
        val t = q.trim()
        if (t.isEmpty()) return ""
        if (t.startsWith("~")) return "~" + t.drop(1).trim()
        regionCodeFor(t)?.let { return it }
        if (!t.all { it.isDigit() || it in "+()-. " }) return t
        val d = t.filter { it.isDigit() }
        val n = if (d.length == 11 && d.startsWith("1")) d.drop(1) else d
        return if (n.length >= 8) n.take(7) else t
    }

    /** 2.2.30: matches a US state or Canadian province 2-letter code or full name -> 2-letter uppercase code. */
    fun regionCodeFor(q: String): String? {
        val t = q.trim()
        if (t.length < 2) return null
        val collapsed = t.replace(Regex("\\s+"), " ")
        for (c in JmpRegions.COUNTRIES) {
            for (r in c.regions) {
                if (r.code.equals(collapsed, ignoreCase = true) || r.name.equals(collapsed, ignoreCase = true)) {
                    return r.code
                }
            }
        }
        return null
    }

    fun url(q: String): String = SEARCH_URL + URLEncoder.encode(normalizeQuery(q), "UTF-8")

    /** Parses JMP's page. Unknown layout = empty list. */
    fun parse(html: String): List<JmpTel> = ITEM.findAll(html).map { m ->
        JmpTel("+" + m.groupValues[1], m.groupValues[2].trim(), titleCase(m.groupValues[3].trim()), m.groupValues[4].replace(" ", ""))
    }.distinctBy { it.e164 }.toList()

    private fun titleCase(s: String): String {
        val comma = s.lastIndexOf(',')
        val (city, st) = if (comma > 0) s.substring(0, comma) to s.substring(comma) else s to ""
        return city.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } + st.uppercase()
    }

    /** 2.2.30: worth searching: 3+ chars, a 2-letter US state/Canadian province code (TX, ON), or ~ vanity (2+ chars after ~). */
    fun searchable(q: String): Boolean {
        val t = q.trim()
        if (t.startsWith("~")) return t.drop(1).trim().length >= 2
        return t.length >= 3 || stateCode(t)
    }

    /** 2.2.24: a known 2-letter state / province code (from a state tap) can be fetched too. Free-typed text keeps 3+. */
    fun stateCode(q: String): Boolean {
        val t = q.trim()
        return t.length == 2 && JmpRegions.COUNTRIES.any { c -> c.regions.any { it.code.equals(t, ignoreCase = true) } }
    }

    /** 2.2.24: may be sent to JMP: searchable text, or a known state / province code. */
    fun fetchable(q: String) = searchable(q) || stateCode(q)

    /** 2.2.24: a JMP answer other than 200 is an error, not "no numbers". */
    fun checkStatus(code: Int) {
        if (code != 200) throw java.io.IOException("JMP HTTP " + code)
    }

    /** 2.2.25: resolves IPv4/localhost SOCKS proxy literals instead of passing an unresolved proxy address to HttpURLConnection. */
    internal fun socksProxy(host: String, port: Int): Proxy {
        val addr = if (host == "localhost") InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1))
        else host.split('.').takeIf { it.size == 4 }?.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 }?.toByte() }
            ?.takeIf { it.size == 4 }?.toByteArray()?.let { InetAddress.getByAddress(host, it) }
            ?: InetAddress.getByName(host)
        return Proxy(Proxy.Type.SOCKS, InetSocketAddress(addr, port))
    }

    /** Blocking; call off the main thread. */
    @Volatile internal var fetchForTest: ((String) -> String)? = null
    fun fetchHtml(q: String, net: JmpNet, timeoutMs: Int = 20_000): String {
        fetchForTest?.let { return it(q) }
        if (!fetchable(q)) return ""
        val proxy = if (net.viaTor) socksProxy(net.socksHost!!, net.socksPort) else Proxy.NO_PROXY
        val c = URL(url(q)).openConnection(proxy) as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.instanceFollowRedirects = true
            checkStatus(c.responseCode)
            return c.inputStream.use { s -> String(s.readBytes(), Charsets.UTF_8).take(512 * 1024) }
        } catch (e: Exception) {
            JmpConnect.log("jmp_tels err=" + JmpConnect.tag(e))
            throw e
        } finally { c.disconnect() }
    }

    /** Blocking; call off the main thread. */
    fun fetch(q: String, net: JmpNet, timeoutMs: Int = 20_000): List<JmpTel> =
        if (!fetchable(q)) emptyList() else parse(fetchHtml(q, net, timeoutMs))

    /** 2.2.26: true when [html] looks like a recognised JMP number list/search page (not an unknown error or captive portal). */
    fun isRecognizedListPage(html: String): Boolean {
        if (ITEM.containsMatchIn(html)) return true
        val lc = html.lowercase()
        return "please choose one of the following numbers" in lc ||
            "action=\"/tels\"" in lc ||
            "action='/tels'" in lc ||
            "/register?tel=" in lc ||
            ("jmp.chat" in lc && ("search" in lc || "numbers" in lc))
    }

    /**
     * 2.2.26: evaluates [e164] against raw JMP HTML.
     * Returns true if present, false if a recognised JMP page omits it, or null if the page layout is unrecognised.
     */
    fun stillListedFromHtml(e164: String, html: String): Boolean? {
        val d = e164.filter { it.isDigit() }.let { if (it.length == 11 && it.startsWith("1")) it.drop(1) else it }
        if (d.length != 10) return null
        val list = parse(html)
        if (list.any { it.e164.filter(Char::isDigit).takeLast(10) == d }) return true
        if (!isRecognizedListPage(html)) return null
        return false
    }

    /** 2.2.30 HOSS B1: JMP's public list stops at this many numbers per page, so a missing number on a full page proves nothing. */
    const val PAGE_CAP = 500

    /** 2.2.30 HOSS B1: second lookup for a capped prefix page: "~" vanity search on the number's last 7 digits
     *  (live Dec 22, 2026: q=~4607580 lists (415) 460-7580, which the capped q=4154607 page omits). */
    fun confirmQuery(d10: String): String = "~" + d10.takeLast(7)

    /**
     * 2.2.25 / 2.2.26 / 2.2.30: checks whether [e164] is still on JMP's live number list (via its 7-digit prefix).
     * Returns true if still available, false only if confirmed missing, or null when unknown (keep the number).
     *
     * 2.2.30 HOSS B1: a prefix page with [PAGE_CAP] or more numbers may be cut off, so a missing number there is NOT
     * "gone". Then a second lookup (~ + last 7 digits) decides: present -> true; recognised, under the cap and missing
     * -> false; anything else (error, unrecognised page, again capped) -> null.
     */
    fun stillListed(
        e164: String,
        net: JmpNet,
        timeoutMs: Int = 15_000,
        htmlFetcher: ((String, JmpNet, Int) -> String)? = null,
        fetcher: ((String, JmpNet, Int) -> List<JmpTel>)? = null,
    ): Boolean? {
        val d = e164.filter { it.isDigit() }.let { if (it.length == 11 && it.startsWith("1")) it.drop(1) else it }
        if (d.length != 10) return null
        val prefix = d.take(7)
        if (!fetchable(prefix)) return null
        fun has(list: List<JmpTel>) = list.any { it.e164.filter(Char::isDigit).takeLast(10) == d }
        // (contains number?, item count, recognised page?)
        fun look(q: String): Triple<Boolean, Int, Boolean> = when {
            fetcher != null -> fetcher(q, net, timeoutMs).let { Triple(has(it), it.size, true) }
            else -> {
                val html = if (htmlFetcher != null) htmlFetcher(q, net, timeoutMs) else fetchHtml(q, net, timeoutMs)
                Triple(stillListedFromHtml(e164, html) == true, parse(html).size, isRecognizedListPage(html))
            }
        }
        return runCatching {
            val (found, count, recognised) = look(prefix)
            when {
                found -> true
                !recognised -> null
                count < PAGE_CAP -> false
                else -> {
                    val (found2, count2, recognised2) = look(confirmQuery(d))
                    when {
                        found2 -> true
                        recognised2 && count2 < PAGE_CAP -> false
                        else -> null
                    }
                }
            }
        }.getOrNull()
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
                    // 2.2.19: JMP's first register form is a search (field q). A full number finds nothing there, so search
                    // its seven digit prefix; the picked number is then selected in the list JMP returns.
                    if (isSearchField(f)) values[name] = listOf(searchPrefix(e164))
                    else {
                        val key = (name + " " + f.title).lowercase()
                        if (TEL_WORDS.any { w -> Regex("\\b" + w + "\\b").containsMatchIn(key) }) values[name] = listOf(e164)
                    }
                }
                else -> {}
            }
        }
    }

    private fun searchPrefix(e164: String) = last10(e164).take(7)
    private fun isSearchField(f: FormField) = f.name == "q" || f.title.lowercase().contains("search")

    /** 2.2.19: JMP's register starts with a search form (a q / Search text field and no number list yet). */
    fun isSearchStep(form: DataForm?): Boolean = form != null &&
        form.fields.any { it.type == FieldType.TEXT_SINGLE && isSearchField(it) } &&
        // 2.2.28: JMP's real search form (sgx-jmp forms/tn_search.rb) also has the list-single "Action" field
        // (var "jabber.org/protocol/commands#actions"); it is not a number list.
        form.fields.none { it.type == FieldType.LIST_SINGLE && it.options.isNotEmpty() && it.name != JmpChosenRegister.ACTIONS_VAR }

    private val DEFINITE_UNAVAILABLE = listOf("no longer available", "no numbers found")
    private val NUMBER_CUES = listOf("number", "tel", "phone", "selection", "chosen", "selected")
    private val UNAVAILABLE_WORD = Regex("""\b(?:not available|unavailable)\b""")

    /**
     * 2.2.19 / 2.2.25 / 2.2.26: true when JMP's number list does not contain the picked number, OR JMP returned
     * a number-specific unavailable/empty-search message in form instructions or notes.
     */
    fun pickedMissing(form: DataForm?, e164: String?, notes: List<CmdNote> = emptyList()): Boolean {
        if (e164.isNullOrBlank() || last10(e164).length != 10) return false
        val want = last10(e164)
        val texts = form?.instructions.orEmpty() + notes.map { it.text }
        if (texts.any { t ->
            val lc = t.lowercase()
            DEFINITE_UNAVAILABLE.any { it in lc } ||
                (UNAVAILABLE_WORD.containsMatchIn(lc) && (NUMBER_CUES.any { it in lc } || want in digits(lc)))
        }) return true
        if (form == null) return false
        val lists = form.fields.filter { it.type == FieldType.LIST_SINGLE && it.options.isNotEmpty() && (it.name == "tel" || it.title.lowercase().contains("number")) }
        if (lists.isEmpty()) return false
        return lists.none { l -> l.options.any { last10(it.value) == want || last10(it.label) == want } }
    }

    /**
     * 2.2.27: price shown on every number row: "$4.99/mo" for a normal number, "$4.99/mo +$50" for a premium number
     * (JMP's extra, e.g. "+$50.00", without the ".00").
     */
    fun priceLabel(extra: String, extraLine: Boolean = false): String {
        val e = extra.trim().replace(Regex("""\.00$"""), "")
        val monthly = pc.android.phonelink.GetNumberCosts.jmpMonthly(extraLine)
        return if (e.isEmpty()) monthly else monthly + " " + e
    }

    /**
     * 2.2.27: Cheogram's register command can open with a provider choice ("Gateway JID" / backend) before JMP's search.
     * Returns (field name, JMP value) when [form] is that step, so KeyLine can pick JMP itself. Null otherwise, and null
     * when JMP is not one of the listed options (then the form is shown as sent).
     */
    fun providerChoice(form: DataForm?): Pair<String, String>? {
        if (form == null || isSearchStep(form)) return null
        val ask = form.fields.filter { it.name != null && it.type != FieldType.HIDDEN && it.type != FieldType.FIXED }
        if (ask.size != 1) return null
        val f = ask[0]
        val key = (f.name + " " + f.title + " " + form.title.orEmpty() + " " + form.instructions.joinToString(" ")).lowercase()
        if (listOf("gateway", "backend", "provider").none { it in key }) return null
        return when (f.type) {
            FieldType.LIST_SINGLE -> f.options.firstOrNull { o ->
                listOf(o.value, o.label).any { v -> val t = v.trim().lowercase(); t == "jmp.chat" || t == "jmp" || t.startsWith("jmp") }
            }?.let { f.name!! to it.value }
            FieldType.TEXT_SINGLE, FieldType.JID_SINGLE ->
                if (f.values.firstOrNull { it.isNotBlank() }?.let { !it.trim().lowercase().startsWith("jmp") } == true) null else f.name!! to "jmp.chat"
            else -> null
        }
    }
}

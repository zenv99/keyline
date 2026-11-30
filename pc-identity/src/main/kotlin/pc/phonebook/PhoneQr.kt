package pc.phonebook

/**
 * Reads a phone number from a scanned QR code: `tel:` URIs, vCard 3.0 / 4.0 TEL (+ FN), MECARD TEL (+ N) and plain E.164 text.
 * No phone-number library is a dependency of the app, so validation is a strict E.164 check: the number must carry its
 * country code ("+" or the international "00" prefix), then 7 to 15 digits, the first digit not 0. Local numbers without a
 * country code are rejected rather than guessed. Visual separators (spaces, dashes, dots, brackets) are removed.
 */
object PhoneQr {
    data class Result(val e164: String, val name: String?)

    private val SEPARATORS = Regex("[\\s\\-.()/\\u00A0]")
    private val E164 = Regex("^\\+[1-9][0-9]{6,14}$")

    /** "+1 202-555-0100" / "0044 20 7946 0000" -> "+12025550100" / "+442079460000"; null if not a valid international number. */
    fun normalize(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty() || s.length > 40) return null
        s = s.replace(SEPARATORS, "")
        if (s.startsWith("00")) s = "+" + s.substring(2)
        return if (E164.matches(s)) s else null
    }

    fun parse(text: String): Result? {
        val t = text.trim().removePrefix("\uFEFF")
        if (t.isEmpty() || t.length > 4096) return null
        return when {
            t.startsWith("tel:", ignoreCase = true) -> parseTel(t)?.let { Result(it, null) }
            t.startsWith("BEGIN:VCARD", ignoreCase = true) -> parseVCard(t)
            t.startsWith("MECARD:", ignoreCase = true) -> parseMeCard(t)
            else -> numberInOtherScheme(t)?.let { n -> (if (n.startsWith("+")) normalize(n) else null)?.let { Result(it, null) } }
                ?: normalize(t)?.let { Result(it, null) }
        }
    }

    /**
     * 2.2.6: the raw number in other common phone-number QR codes that generators and messaging apps make:
     * "SMSTO:+15551234567:hi" / "SMS:..." (zxing style), "sms:+1555...?body=hi" / "smsto:" (RFC 5724), "callto:+1555...",
     * "https://wa.me/15551234567" and "https://api.whatsapp.com/send?phone=15551234567" (always international, digits only,
     * so a "+" is added). Null when the text is not one of these. The number is returned as written (may lack a country code).
     */
    internal fun numberInOtherScheme(t: String): String? {
        val lower = t.lowercase()
        fun clean(v: String) = runCatching { java.net.URLDecoder.decode(v.replace("+", "%2B"), "UTF-8") }.getOrDefault(v).trim()
        return when {
            lower.startsWith("smsto:") || lower.startsWith("sms:") -> {
                val body = t.substringAfter(':')
                // SMSTO:<number>:<message> or sms:<number>?body=... ; several recipients -> the first
                clean(body.substringBefore('?').substringBefore(':').substringBefore(',').substringBefore(';')).ifEmpty { null }
            }
            lower.startsWith("callto:") -> clean(t.substringAfter(':').substringBefore('?').substringBefore(';')).ifEmpty { null }
            else -> {
                val m = WHATSAPP.find(t.trim()) ?: return null
                "+" + m.groupValues[1].ifEmpty { m.groupValues[2] }
            }
        }
    }

    private val WHATSAPP = Regex(
        "^(?:https?://)?(?:wa\\.me/\\+?([0-9]{6,15})(?:[/?#].*)?|(?:api|web)\\.whatsapp\\.com/send/?\\?(?:.*&)?phone=\\+?([0-9]{6,15})(?:&.*)?)$",
        RegexOption.IGNORE_CASE)

    /** 2.2.6: a scanned number without a country code, with the name from the card if any (see [localNumberIn]). */
    data class Local(val number: String, val name: String?)

    /** Like [localNumberIn] but also returns the card's name, so the save sheet can prefill it. */
    fun localIn(text: String): Local? {
        val n = localNumberIn(text) ?: return null
        val t = text.trim().removePrefix("\uFEFF")
        val name = when {
            t.startsWith("BEGIN:VCARD", true) -> parseVCard(t, requireNumber = false)?.name
            t.startsWith("MECARD:", true) -> parseMeCard(t, requireNumber = false)?.name
            else -> null
        }
        return Local(n, name)
    }

    /**
     * 1.1.0: the number in a phone-number QR code that [parse] rejected only because it has no country code
     * (e.g. a contacts-app card with "TEL:(415) 555-0123"). Returned as written so the app can explain; never saved or guessed.
     */
    fun localNumberIn(text: String): String? {
        val t = text.trim().removePrefix("\uFEFF")
        if (t.isEmpty() || t.length > 4096 || parse(t) != null) return null
        val candidates: List<String> = when {
            t.startsWith("tel:", ignoreCase = true) -> listOf(t.substring(4).substringBefore(';').substringBefore('?'))
            t.startsWith("BEGIN:VCARD", ignoreCase = true) -> t.replace("\r\n", "\n").split("\n").mapNotNull { l ->
                val c = l.indexOf(':'); if (c <= 0) null else if (l.substring(0, c).substringBefore(';').substringAfterLast('.').equals("TEL", true)) l.substring(c + 1).removePrefix("tel:") else null }
            t.startsWith("MECARD:", ignoreCase = true) -> splitUnescaped(t.substring(7), ';').mapNotNull { f -> if (f.startsWith("TEL:", true)) unescape(f.substring(4)) else null }
            else -> listOf(numberInOtherScheme(t) ?: t)
        }
        return candidates.map { it.trim() }.firstOrNull { c ->
            c.isNotEmpty() && c.length <= 30 && c.all { it.isDigit() || it in " -.()/\u00A0" } && c.count { it.isDigit() } in 6..15
        }
    }

    /** RFC 3966: tel:+1-202-555-0100;ext=1 -> parameters are dropped; only global numbers (with "+") are accepted. */
    private fun parseTel(uri: String): String? {
        val body = runCatching { java.net.URLDecoder.decode(uri.substring(4).replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null
        val number = body.substringBefore(';').substringBefore('?')
        if (!number.trimStart().startsWith("+")) return null
        return normalize(number)
    }

    private fun parseVCard(card: String, requireNumber: Boolean = true): Result? {
        // unfold continuation lines (RFC 6350 3.2), then read property lines
        val lines = card.replace("\r\n", "\n").replace("\r", "\n").replace(Regex("\n[ \t]"), "").split("\n")
        if (!lines.any { it.trim().equals("END:VCARD", ignoreCase = true) }) return null
        var name: String? = null
        var nField: String? = null
        val tels = mutableListOf<Pair<Boolean, String>>() // preferred?, value
        for (line in lines) {
            val colon = line.indexOf(':'); if (colon <= 0) continue
            val head = line.substring(0, colon); val value = line.substring(colon + 1)
            val prop = head.substringBefore(';').substringAfterLast('.').uppercase()
            val params = head.uppercase()
            when (prop) {
                "FN" -> if (name == null) name = unescape(value).trim().ifEmpty { null }
                "N" -> if (nField == null) nField = value
                "TEL" -> tels += (params.contains("PREF") to value.trim())
            }
        }
        if (name == null) nField?.let { n ->
            val parts = n.split(';').map { unescape(it).trim() }
            name = listOfNotNull(parts.getOrNull(1)?.ifEmpty { null }, parts.getOrNull(0)?.ifEmpty { null }).joinToString(" ").ifEmpty { null }
        }
        val ordered = tels.sortedByDescending { it.first }.map { it.second }
        val number = ordered.firstNotNullOfOrNull { v -> if (v.startsWith("tel:", ignoreCase = true)) parseTel(v) else normalize(v) }
            ?: if (requireNumber) return null else ""
        return Result(number, name?.take(MAX_NAME))
    }

    /** MECARD:N:Doe,Jane;TEL:+12025550100;; (fields separated by unescaped ";", values escape \ ; : ,). */
    private fun parseMeCard(card: String, requireNumber: Boolean = true): Result? {
        val body = card.substring("MECARD:".length)
        val fields = splitUnescaped(body, ';')
        var name: String? = null; var number: String? = null
        for (f in fields) {
            val c = f.indexOf(':'); if (c <= 0) continue
            val key = f.substring(0, c).uppercase(); val value = f.substring(c + 1)
            when (key) {
                "N" -> if (name == null) {
                    val parts = splitUnescaped(value, ',').map { unescape(it).trim() }.filter { it.isNotEmpty() }
                    name = (if (parts.size >= 2) "${parts[1]} ${parts[0]}" else parts.firstOrNull())?.ifEmpty { null }
                }
                "TEL" -> if (number == null) number = normalize(unescape(value))
            }
        }
        return (number ?: if (requireNumber) null else "")?.let { Result(it, name?.take(MAX_NAME)) }
    }

    private fun splitUnescaped(s: String, sep: Char): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder(); var esc = false
        for (ch in s) {
            when {
                esc -> { cur.append('\\').append(ch); esc = false }
                ch == '\\' -> esc = true
                ch == sep -> { out += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    private fun unescape(s: String): String =
        s.replace("\\n", " ").replace("\\N", " ").replace(Regex("\\\\(.)"), "$1")

    const val MAX_NAME = 64
}

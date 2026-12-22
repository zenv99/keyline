package pc.android.phonelink.jmp

/**
 * 2.2.21 / 2.2.30: live refine over the numbers JMP returned (all of them, no small cap).
 * - digits (or a typed number like (937) 555): match anywhere in the 10 digits, so "777", "0000" or "420" all work
 * - ending digits: "-420" or "420$" matches numbers ending in 420
 * - vanity / keypad word: "LOVE" or "~LOVE" matches 5683 in the 10 digits (as well as city/state text for plain words)
 * - city / state: "Dayton", "Troy", "OH"
 * - multiple terms, e.g. "dayton 55": every part must match
 */
object JmpNumberFilter {
    fun refine(list: List<JmpTel>, text: String): List<JmpTel> {
        val t = text.trim()
        if (t.isEmpty()) return list
        val parts = t.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        return list.filter { tel -> parts.all { p -> matches(tel, p) } }
    }

    /** 2.2.30: maps phone-keypad letters (A-Z) to digits (2-9) and keeps digits 0-9. */
    fun keypadDigits(word: String): String = buildString(word.length) {
        for (ch in word) {
            when (ch.uppercaseChar()) {
                in '0'..'9' -> append(ch)
                'A', 'B', 'C' -> append('2')
                'D', 'E', 'F' -> append('3')
                'G', 'H', 'I' -> append('4')
                'J', 'K', 'L' -> append('5')
                'M', 'N', 'O' -> append('6')
                'P', 'Q', 'R', 'S' -> append('7')
                'T', 'U', 'V' -> append('8')
                'W', 'X', 'Y', 'Z' -> append('9')
            }
        }
    }

    private fun tenDigits(e164: String): String =
        e164.filter { it.isDigit() }.let { if (it.length == 11 && it.startsWith("1")) it.drop(1) else it }

    private fun matches(tel: JmpTel, part: String): Boolean {
        val n = tenDigits(tel.e164)
        // Explicit vanity pattern (~777, ~LOVE, ~2026): match keypad digits in the phone number.
        if (part.startsWith("~")) {
            val kd = keypadDigits(part.drop(1))
            return kd.isNotEmpty() && n.contains(kd)
        }
        // Explicit ending-digits (-420 or 420$): match suffix of the 10-digit number.
        if ((part.startsWith("-") && part.drop(1).all { it.isDigit() } && part.length > 1) ||
            (part.endsWith("$") && part.dropLast(1).all { it.isDigit() } && part.length > 1)
        ) {
            val suffix = part.trimStart('-').trimEnd('$')
            return n.endsWith(suffix)
        }
        val digits = part.filter { it.isDigit() }
        val letters = part.filter { it.isLetter() }
        if (letters.isNotEmpty() && digits.isEmpty()) {
            if (tel.place.contains(part, ignoreCase = true)) return true
            // 2.2.30: phone-keypad word match (e.g. LOVE -> 5683) for 3+ letter words.
            if (letters.length >= 3) {
                val kd = keypadDigits(part)
                if (kd.isNotEmpty() && n.contains(kd)) return true
            }
            return false
        }
        if (letters.isNotEmpty() && digits.isNotEmpty()) {
            if (tel.place.contains(part, ignoreCase = true)) return true
            val kd = keypadDigits(part)
            return kd.isNotEmpty() && n.contains(kd)
        }
        if (digits.isEmpty()) return tel.place.contains(part, ignoreCase = true)
        val d = if (digits.length == 11 && digits.startsWith("1")) digits.drop(1) else digits
        return n.contains(d)
    }

    /** 2.2.30: true if any number in [list] carries a premium surcharge (e.g. +$50.00). */
    fun hasPremium(list: List<JmpTel>): Boolean = list.any { it.extra.isNotBlank() }

    /** 2.2.30: hides premium-surcharge numbers when [onlyStandard] is true. */
    fun standardOnly(list: List<JmpTel>, onlyStandard: Boolean): List<JmpTel> =
        if (onlyStandard) list.filter { it.extra.isBlank() } else list

    /** Middle 3 digits (NXX) of a +1 number, or "" if not a 10-digit North American number. */
    fun prefixOf(t: JmpTel): String {
        val d = tenDigits(t.e164)
        return if (d.length == 10) d.substring(3, 6) else ""
    }

    /** Prefixes with how many numbers have each, most numbers first, then by prefix. */
    fun prefixes(list: List<JmpTel>): List<Pair<String, Int>> =
        list.map { prefixOf(it) }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
            .toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

    fun byPrefix(list: List<JmpTel>, prefix: String): List<JmpTel> =
        if (prefix.isEmpty()) list else list.filter { prefixOf(it) == prefix }

    /** "Showing 50 of 487"; when all are shown, "487 numbers". */
    fun showingLabel(shown: Int, total: Int): String = when {
        shown < total -> "Showing $shown of $total"
        total == 1 -> "1 number"
        else -> "$total numbers"
    }

    /** "487 numbers", or "42 of 487 numbers" when refined. */
    fun countLabel(shown: Int, total: Int): String = when {
        shown == total && total == 1 -> "1 number"
        shown == total -> "$total numbers"
        else -> "$shown of $total numbers"
    }
}


/**
 * 2.2.34: more numbers for one search. JMP's list is sorted by number and stops at [JmpTels.PAGE_CAP], and it only takes
 * an area code, a 6 or 7 digit prefix, or a state / province (4 and 5 digit queries return nothing, checked live Dec 23, 2026).
 * So a state continues through its area codes, and a capped area code continues through its exchanges: first the 6 digit
 * prefix of the last exchange it reached, then the 6 digit prefixes above it. A capped exchange splits into 7 digit prefixes.
 */
object JmpMoreNumbers {
    /** A first page this big (or bigger) was cut by JMP's cap, so there can be more. */
    const val EXPAND_MIN = 450
    /** Follow-up searches sent at once. */
    const val WINDOW = 6
    /** Most follow-up searches for one tap. */
    const val MAX_PER_TAP = 48

    /** Exchange (NXX): first digit 2-9, and N11 is reserved. */
    private fun isExchange(n: Int) = n in 200..999 && n % 100 != 11

    private fun exchangeOf(t: JmpTel, ac: String): Int? {
        val d = t.e164.filter { it.isDigit() }
        if (d.length != 11 || !d.startsWith("1") || d.substring(1, 4) != ac) return null
        return d.substring(4, 7).toIntOrNull()
    }

    /** Follow-up searches still to try for [q], given the first page [base]. Empty = nothing more to look for. */
    fun plan(q: String, base: List<JmpTel>, tried: Set<String>, capped: Set<String> = emptySet()): List<String> {
        val n = JmpTels.normalizeQuery(q)
        val region = JmpRegions.COUNTRIES.firstNotNullOfOrNull { c -> c.regions.firstOrNull { it.code == n } }
        val out = LinkedHashSet<String>()
        if (region != null) {
            out.addAll(region.areaCodes)
        } else if (n.length == 3 && n.all { it.isDigit() } && base.size >= EXPAND_MIN) {
            val last = base.mapNotNull { exchangeOf(it, n) }.maxOrNull() ?: return emptyList()
            capped.filter { it.length == 6 && it.startsWith(n) }.sorted().forEach { p -> for (d in 0..9) out.add(p + d) }
            out.add(n + last)
            for (x in last + 1..999) if (isExchange(x)) out.add(n + x)
        }
        return out.filter { it !in tried }
    }

    /** [existing] first, then the numbers of [extra] it does not have yet (by number). */
    fun merge(existing: List<JmpTel>, extra: List<JmpTel>): List<JmpTel> {
        val seen = existing.mapTo(HashSet()) { it.e164 }
        return existing + extra.filter { seen.add(it.e164) }
    }
}

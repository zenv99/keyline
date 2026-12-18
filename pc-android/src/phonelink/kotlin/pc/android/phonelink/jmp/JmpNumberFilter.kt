package pc.android.phonelink.jmp

/**
 * 2.2.21: live refine over the numbers JMP returned (all of them, no small cap).
 * - digits (or a typed number like (937) 555): match anywhere in the 10 digits, so "777", "0000" or an ending "420" all work
 * - letters: match the city / rate center or state, e.g. "Dayton", "Troy", "OH"
 * - both, e.g. "dayton 55": every part must match
 */
object JmpNumberFilter {
    fun refine(list: List<JmpTel>, text: String): List<JmpTel> {
        val t = text.trim()
        if (t.isEmpty()) return list
        val parts = t.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        return list.filter { tel -> parts.all { p -> matches(tel, p) } }
    }

    private fun matches(tel: JmpTel, part: String): Boolean {
        val digits = part.filter { it.isDigit() }
        val letters = part.filter { it.isLetter() }
        if (letters.isNotEmpty()) {
            if (!tel.place.contains(part, ignoreCase = true)) return false
            if (digits.isEmpty()) return true
        }
        if (digits.isEmpty()) return tel.place.contains(part, ignoreCase = true)
        val n = tel.e164.filter { it.isDigit() }.let { if (it.length == 11 && it.startsWith("1")) it.drop(1) else it }
        val d = if (digits.length == 11 && digits.startsWith("1")) digits.drop(1) else digits
        return n.contains(d)
    }

    /** Middle 3 digits (NXX) of a +1 number, or "" if not a 10-digit North American number. */
    fun prefixOf(t: JmpTel): String {
        val d = t.e164.filter { it.isDigit() }.let { if (it.length == 11 && it.startsWith("1")) it.drop(1) else it }
        return if (d.length == 10) d.substring(3, 6) else ""
    }

    /** Prefixes with how many numbers have each, most numbers first, then by prefix. */
    fun prefixes(list: List<JmpTel>): List<Pair<String, Int>> =
        list.map { prefixOf(it) }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
            .toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

    fun byPrefix(list: List<JmpTel>, prefix: String): List<JmpTel> =
        if (prefix.isEmpty()) list else list.filter { prefixOf(it) == prefix }

    /** "Showing 100 of 487"; when all are shown, "487 numbers". */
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

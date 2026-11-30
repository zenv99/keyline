package pc.android.home

import java.text.Normalizer

/** A–Z, then '#' last for names that start with a digit, symbol, emoji, or other non-letter. */
val CONTACT_INDEX_LETTERS: List<Char> = ('A'..'Z').toList() + '#'

data class ContactLetterGroup(val letter: Char, val contacts: List<ContactUi>)

/** Accent-free uppercase first letter, e.g. "émile" -> 'E', "😀 Sam" / "007" / "@maya" -> '#'. */
fun contactIndexLetter(name: String): Char {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return '#'
    val first = String(Character.toChars(trimmed.codePointAt(0)))
    val c = Normalizer.normalize(first, Normalizer.Form.NFD)
        .firstOrNull { !it.isCombiningMark() }
        ?.uppercaseChar()
        ?: '#'
    return if (c in 'A'..'Z') c else '#'
}

private fun Char.isCombiningMark(): Boolean {
    val type = Character.getType(this)
    return type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt()
}

fun contactLetterSortKey(letter: Char): Int = if (letter == '#') CONTACT_INDEX_LETTERS.size - 1 else letter - 'A'

/** Groups [contacts] under A–Z then '#', each group sorted by accent-folded name. Empty letters are omitted. */
fun groupContactsByLetter(contacts: List<ContactUi>): List<ContactLetterGroup> {
    val sorted = contacts.sortedWith(
        compareBy<ContactUi> { contactLetterSortKey(contactIndexLetter(it.name)) }
            .thenBy { Normalizer.normalize(it.name.trim(), Normalizer.Form.NFD).lowercase() }
            .thenBy { it.key },
    )
    val grouped = sorted.groupBy { contactIndexLetter(it.name) }
    return CONTACT_INDEX_LETTERS.mapNotNull { ch ->
        grouped[ch]?.let { ContactLetterGroup(ch, it) }
    }
}

/**
 * Maps each present letter to the LazyColumn item index of its section header.
 * [prefixItems] is the count of items emitted before the first letter header.
 */
fun contactLetterToIndex(groups: List<ContactLetterGroup>, prefixItems: Int): Map<Char, Int> {
    val m = LinkedHashMap<Char, Int>()
    var i = prefixItems
    for (g in groups) {
        m[g.letter] = i
        i += 1 + g.contacts.size
    }
    return m
}

/** The letter itself if it has contacts, else the next later letter that does (or the last one). */
fun resolveContactLetter(letter: Char, available: Set<Char>): Char? {
    if (available.isEmpty()) return null
    val order = CONTACT_INDEX_LETTERS
    val start = order.indexOf(letter).let { if (it < 0) 0 else it }
    return order.drop(start).firstOrNull { it in available }
        ?: order.lastOrNull { it in available }
}

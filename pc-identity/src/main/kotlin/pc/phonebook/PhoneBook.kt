package pc.phonebook

/**
 * Keyline's own phone-number book (numbers saved from a scanned QR code). It never touches the phone's contacts.
 * Plain model + line encoding; the Android store wraps the encoded bytes with the app's Keystore AES-GCM key (no new crypto).
 */
data class PhoneEntry(val id: String, val name: String, val e164: String, val addedAt: Long)

class PhoneBook(initial: List<PhoneEntry> = emptyList()) {
    private val list = initial.toMutableList()
    val entries: List<PhoneEntry> get() = list.sortedBy { it.name.lowercase() }

    /** Adds the number, or renames the existing entry with the same number. Returns the saved entry. */
    fun add(name: String, e164: String, now: Long): PhoneEntry {
        val n = PhoneQr.normalize(e164) ?: throw IllegalArgumentException("not an international phone number")
        val clean = name.replace(Regex("[\\t\\r\\n]"), " ").trim().take(PhoneQr.MAX_NAME).ifEmpty { n }
        val i = list.indexOfFirst { it.e164 == n }
        val e = if (i >= 0) list[i].copy(name = clean) else PhoneEntry(n.removePrefix("+") + "-" + now, clean, n, now)
        if (i >= 0) list[i] = e else list += e
        return e
    }

    fun remove(id: String): Boolean = list.removeAll { it.id == id }

    fun encode(): String = list.joinToString("\n") { "v1\t${it.id}\t${it.e164}\t${it.addedAt}\t${it.name}" }

    companion object {
        fun decode(s: String): PhoneBook = PhoneBook(s.lineSequence().mapNotNull { l ->
            val p = l.split('\t', limit = 5)
            if (p.size == 5 && p[0] == "v1" && PhoneQr.normalize(p[2]) == p[2]) PhoneEntry(p[1], p[4], p[2], p[3].toLongOrNull() ?: 0) else null
        }.toList())
    }
}

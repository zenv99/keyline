package pc.pstn

import java.security.SecureRandom
import java.text.Normalizer

/**
 * Local list of numbers the user recorded from a partner. Keyline does not sell numbers
 * and does not collect payment for them. Withdrawn first-party plan tables live in
 * docs/internal/legacy-plans.md and pc-identity/src/legacy-telecom (tests only, not the APK).
 */

enum class NumberOrderStatus(val title: String) {
    ACTIVATION_PENDING("Order received · Activation pending"),
    SAVED("On this list"),
    CANCELLED("Cancelled"),
    BURNED("Removed from this list");
    val isHeld: Boolean get() = this == ACTIVATION_PENDING || this == SAVED
}

/**
 * A number order placed in the app. It is NOT an active number: nothing can be called or texted from it until a carrier
 * connection exists and activation completes. [exampleNumber] is only the example the user tapped; the real number in the
 * same area/city code is assigned at activation.
 */
data class NumberOrder(
    val id: String,
    val countryIso: String,
    val countryName: String,
    val dial: String,
    val areaCode: String,
    val city: String,
    val exampleNumber: String?,
    val monthlyCents: Int,
    val createdAtSec: Long,
    val status: NumberOrderStatus = NumberOrderStatus.ACTIVATION_PENDING,
    val tierId: String = "standard",
    val payMethod: String = "affiliate",
    val partnerId: String? = null,
    val partnerName: String? = null,
    val label: String? = null,
) {
    val isPartner: Boolean get() = !partnerId.isNullOrBlank()
    val displayArea: String get() {
        val n = exampleNumber?.takeIf { it.isNotBlank() }
        if (n != null) return if (!label.isNullOrBlank()) "$label · $n" else n
        return (dial + " " + areaCode).trim() + (if (city.isNotBlank()) " · $city" else "")
    }
    val poweredBy: String? get() = partnerName?.takeIf { it.isNotBlank() }?.let { "Powered by $it" }
    val canCall: Boolean get() = false // never true until a carrier activates the number (no carrier contracted)
    val canBurn: Boolean get() = status.isHeld
    val isHeld: Boolean get() = status.isHeld

    fun encode(): String = listOf(id, countryIso, countryName, dial, areaCode, city, exampleNumber ?: "", monthlyCents.toString(), createdAtSec.toString(), status.name, tierId, payMethod, partnerId ?: "", partnerName ?: "", label ?: "")
        .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }

    companion object {
        fun decode(line: String): NumberOrder? = runCatching {
            val p = line.split('\t'); if (p.size !in 10..15) return null // 10 pre-tiers, 11 tiers, 12 pay, 13-15 partner fields
            NumberOrder(p[0], p[1], p[2], p[3], p[4], p[5], p[6].ifEmpty { null }, p[7].toInt(), p[8].toLong(), NumberOrderStatus.valueOf(p[9]), p.getOrNull(10) ?: "standard", p.getOrNull(11) ?: "affiliate", p.getOrNull(12)?.ifEmpty { null }, p.getOrNull(13)?.ifEmpty { null }, p.getOrNull(14)?.ifEmpty { null })
        }.getOrNull()

        private val rnd = SecureRandom()
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        fun newId(): String = "KN-" + (1..8).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("")
    }
}

/** Storage-agnostic order list (the Android layer persists the encoded text). */
class NumberOrderBook(initial: List<NumberOrder> = emptyList()) {
    private val list = initial.toMutableList()
    val orders: List<NumberOrder> get() = list.toList()
    val open: List<NumberOrder> get() = list.filter { it.isHeld }
    /** Every number still on the account (not cancelled, not burned). Several are allowed. */
    val held: List<NumberOrder> get() = open

    /** Test/legacy hook: appends a record already built. Production code uses [recordPartner]. */
    internal fun add(o: NumberOrder) { list += o }

    /**
     * Records a number the user bought from a partner. Keyline is not the seller and collects no payment.
     * The record is only a local list entry so they can find the number again in the app.
     */
    fun recordPartner(number: String, partnerId: String, partnerName: String, nowSec: Long, label: String = ""): NumberOrder {
        val cleaned = number.trim()
        require(cleaned.isNotEmpty()) { "Enter the number to save" }
        val o = NumberOrder(
            id = NumberOrder.newId(),
            countryIso = "",
            countryName = partnerName,
            dial = "",
            areaCode = "",
            city = "",
            exampleNumber = cleaned,
            monthlyCents = 0,
            createdAtSec = nowSec,
            status = NumberOrderStatus.SAVED,
            tierId = "partner",
            payMethod = "affiliate",
            partnerId = partnerId,
            partnerName = partnerName,
            label = label.trim().ifEmpty { null },
        )
        list += o; return o
    }

    fun cancel(id: String): Boolean {
        val i = list.indexOfFirst { it.id == id && it.status == NumberOrderStatus.ACTIVATION_PENDING }; if (i < 0) return false
        list[i] = list[i].copy(status = NumberOrderStatus.CANCELLED); return true
    }

    /**
     * Permanently removes a held number from the account. This cannot be undone and the same order cannot be reused.
     * Because no carrier is contracted, nothing is released on a phone network — the record is only deleted from this book.
     */
    fun burn(id: String): Boolean {
        val i = list.indexOfFirst { it.id == id && it.canBurn }; if (i < 0) return false
        list[i] = list[i].copy(status = NumberOrderStatus.BURNED); return true
    }

    fun encode(): String = list.joinToString("\n") { it.encode() }

    companion object {
        fun decode(text: String): NumberOrderBook = NumberOrderBook(text.lineSequence().filter { it.isNotBlank() }.mapNotNull { NumberOrder.decode(it) }.toList())
    }
}

/** Country picker layout: US, Canada, a short Popular group, then every country A-Z with letter headers. */
object CountryPicker {
    val PRIORITY = listOf("US", "CA")
    val POPULAR = listOf("GB", "AU", "PH", "IN", "MX")

    /** Accent-free uppercase first letter, e.g. "Île" -> 'I'. Non-letters go under '#'. */
    fun letterOf(name: String): Char {
        val c = Normalizer.normalize(name.trim().take(1), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: '#'
        return if (c in 'A'..'Z') c else '#'
    }

    fun pinned(countries: List<CountryCoverage>): List<CountryCoverage> =
        (PRIORITY + POPULAR).mapNotNull { iso -> countries.firstOrNull { it.iso == iso } }

    fun alphabetical(countries: List<CountryCoverage>): List<CountryCoverage> =
        countries.sortedWith(compareBy({ Normalizer.normalize(it.name, Normalizer.Form.NFD).lowercase() }, { it.iso }))

    /** Letter -> countries, in A-Z order (only letters that have countries). */
    fun byLetter(countries: List<CountryCoverage>): LinkedHashMap<Char, List<CountryCoverage>> {
        val out = LinkedHashMap<Char, List<CountryCoverage>>()
        alphabetical(countries).groupBy { letterOf(it.name) }.toSortedMap().forEach { (k, v) -> out[k] = v }
        return out
    }

    /** Index letter target: the letter itself if it has countries, else the next letter that does (or the last one). */
    fun resolveLetter(letter: Char, available: Set<Char>): Char? =
        ('A'..'Z').filter { it >= letter }.firstOrNull { it in available } ?: available.filter { it in 'A'..'Z' }.maxOrNull()
}

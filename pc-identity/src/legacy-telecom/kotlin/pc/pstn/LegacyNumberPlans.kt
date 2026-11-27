package pc.pstn

/**
 * WITHDRAWN first-party number plans, checkout, and Stripe/crypto payment types.
 * Compiled only into unit tests (pc-identity/src/legacy-telecom, pc-android/src/legacyTelecom).
 * Not part of the customer APK. Record: docs/internal/legacy-plans.md.
 */

/**
 * One price table for customer number prices (retail only; wholesale/admin costs never ship in the app).
 * Base prices: docs/deals-plan-v1.md §A.4 recommended retail (24 Nov 2026). Change prices and tiers HERE only;
 * every screen reads from this table. Countries without an entry use the band defaults below (UNCONFIRMED until their cost is known).
 */
object NumberPriceTable {
    /** Base (Standard) monthly price in US cents per ISO country. null = not sold in the app. */
    val BASE_CENTS: Map<String, Int?> = linkedMapOf(
        "US" to 2_99, "CA" to 2_99, "GB" to 2_99,
        "AU" to 6_49, "MX" to 9_99, "PH" to 29_99,
        "IN" to null,
    )
    /** Band defaults for countries not in [BASE_CENTS] (deals plan: $6.49 mid band until a PAYG cost <= $1.25 is confirmed). */
    const val DEFAULT_CENTS = 6_49

    /**
     * Optional higher tiers. Price = base + [NumberTier.addCents]. Customers may always pick the cheaper Standard tier.
     * Included minutes/texts (and Premium picture messages) are the customer perks; reasoning and margins: docs/tier-perks-v1.md.
     */
    val TIERS: List<NumberTier> = listOf(
        NumberTier("standard", "Standard", 0, 100, 50, 0, listOf("Your own number in this area code", "Calls and texts to it ring in Keyline")),
        NumberTier("plus", "Plus", 3_00, 300, 100, 0, listOf("Everything in Standard", "Priority activation")),
        NumberTier("premium", "Premium", 7_00, 600, 200, 25, listOf("Everything in Plus", "Choose a memorable number when one is available", "Priority porting — first in line to bring your number")),
    )
    /** Per-country tier list override (ids from [TIERS]); default = every tier. */
    val TIERS_BY_COUNTRY: Map<String, List<String>> = mapOf("PH" to listOf("standard", "premium"))
    /** Per-country extra line shown on the order screen. */
    val COUNTRY_NOTES: Map<String, String> = mapOf("PH" to "Incoming calls from regular phones are billed per minute at cost, itemized on your bill.")
    /** Countries where E911 is itemized as its own line (like USF). */
    val E911_COUNTRIES = setOf("US", "CA")
}

data class NumberTier(
    val id: String,
    val name: String,
    val addCents: Int,
    val includedMinutes: Int,
    val includedTexts: Int,
    val includedMms: Int = 0,
    val extras: List<String> = emptyList(),
) {
    /** First customer-facing perk: included PSTN minutes and SMS, plus picture messages when the tier includes them. */
    val usagePerk: String get() {
        val base = "${NumberPricing.comma(includedMinutes)} minutes + ${NumberPricing.comma(includedTexts)} texts a month"
        return if (includedMms > 0) "$base · ${NumberPricing.comma(includedMms)} picture messages" else base
    }
    val perks: List<String> get() = listOf(usagePerk) + extras
}
data class TierPrice(val tier: NumberTier, val monthlyCents: Int)

/** How the customer prefers to pay. Crypto is the default and the recommended option on every tier. */
enum class NumberPayMethod(val id: String, val label: String) {
    CRYPTO("crypto", "Crypto"),
    CARD("card", "Card via Stripe");
    companion object {
        const val RECOMMENDED_BADGE = "Recommended: lower fees"
        const val CRYPTO_LINE = "Bitcoin or Monero. We'll send the exact amount when your number is ready."
        const val CARD_LINE = "Debit or credit card, processed by Stripe."
        fun fromId(id: String): NumberPayMethod = entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CRYPTO
    }
}

object NumberPricing {
    /** Prepaid minutes to regular phones, US/Canada. Shown as a secondary line, never folded into the number price. */
    const val MINUTES_LINE = "After your included minutes, calls to regular phones are $0.007/min in prepaid packs from $10"
    const val SURCHARGE_LINE = "Plus required taxes and fees (US: USF), itemized before you pay"
    const val E911_LINE = "E911 emergency calling fee: itemized on its own line before you pay, like USF"

    /** Standard (lowest) monthly price in US cents, or null when the country is not sold (restricted / quote only, e.g. India). */
    fun monthlyCents(co: CountryCoverage): Int? = when {
        co.availability.quoteOnly -> null
        NumberPriceTable.BASE_CENTS.containsKey(co.iso) -> NumberPriceTable.BASE_CENTS[co.iso]
        else -> NumberPriceTable.DEFAULT_CENTS
    }

    /** Selectable tiers for a country, cheapest first. Empty when not sold. */
    fun tiers(co: CountryCoverage): List<TierPrice> {
        val base = monthlyCents(co) ?: return emptyList()
        val ids = NumberPriceTable.TIERS_BY_COUNTRY[co.iso]
        return NumberPriceTable.TIERS.filter { ids == null || it.id in ids }.map { TierPrice(it, base + it.addCents) }.sortedBy { it.monthlyCents }
    }
    fun tier(co: CountryCoverage, id: String): TierPrice? = tiers(co).firstOrNull { it.tier.id == id }
    fun tierName(id: String): String = NumberPriceTable.TIERS.firstOrNull { it.id == id }?.name ?: "Standard"
    fun itemizesE911(co: CountryCoverage): Boolean = co.iso in NumberPriceTable.E911_COUNTRIES
    fun countryNote(co: CountryCoverage): String? = NumberPriceTable.COUNTRY_NOTES[co.iso]

    fun format(cents: Int): String = "$" + (cents / 100) + "." + "%02d".format(cents % 100)
    fun monthlyLabel(cents: Int): String = format(cents) + "/mo"
    fun comma(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
    /** e.g. "Premium: 600 minutes + 200 texts a month · 25 picture messages" — used on the plan picker and checkout summary. */
    fun summaryLine(tp: TierPrice): String = "${tp.tier.name}: ${tp.tier.usagePerk}"
    fun summaryLine(tierId: String): String = NumberPriceTable.TIERS.firstOrNull { it.id == tierId }?.let { "${it.name}: ${it.usagePerk}" } ?: ""
    fun perks(tierId: String): List<String> = NumberPriceTable.TIERS.firstOrNull { it.id == tierId }?.perks ?: emptyList()
    /** Smallest price in the catalog: the headline on the Numbers screens. */
    fun fromCents(countries: List<CountryCoverage> = GlobalCoverage.countries): Int? = countries.mapNotNull { monthlyCents(it) }.minOrNull()

    /** What the customer must provide at activation, from the honest regulatory badge. */
    fun activationRequirement(co: CountryCoverage): String = when (co.availability) {
        Availability.AVAILABLE -> "No documents needed for a local number."
        Availability.AVAILABLE_KYC -> "Name, ID and address (any country) are checked at activation."
        Availability.LOCAL_ADDRESS -> "A local address and ID are checked at activation."
        Availability.RESTRICTED, Availability.LIMITED -> "Needs a local business entity. Not sold in the app."
    }
}

/**
 * Number checkout. Payment for numbers is taken by the hosted checkout once it is live (PC-16, after go-live approval).
 * Until then [CHECKOUT_BASE] is null: orders are saved with nothing charged, and payment is requested at activation.
 */
object NumberCheckout {
    val CHECKOUT_BASE: String? = null
    /** Hosted crypto checkout, when one exists. Null = not live. Never put wallet secrets here. */
    val CRYPTO_CHECKOUT_BASE: String? = null
    val isLive: Boolean get() = CHECKOUT_BASE != null || StripePaymentLinks.anyLive || CRYPTO_CHECKOUT_BASE != null
    fun isReady(countryIso: String, tierId: String, payMethod: String): Boolean = when (NumberPayMethod.fromId(payMethod)) {
        NumberPayMethod.CARD -> StripePaymentLinks.url(countryIso, tierId) != null
        NumberPayMethod.CRYPTO -> CRYPTO_CHECKOUT_BASE != null || CHECKOUT_BASE != null
    }
    fun url(order: NumberOrder): String? = when (order.pay) {
        NumberPayMethod.CARD -> StripePaymentLinks.url(order.countryIso, order.tierId)?.let { StripePaymentLinks.withOrder(it, order) }
        NumberPayMethod.CRYPTO -> CRYPTO_CHECKOUT_BASE?.let { base ->
            val sep = if (base.contains('?')) '&' else '?'
            "$base${sep}order=${order.id}&country=${order.countryIso}&area=${order.areaCode}&tier=${order.tierId}"
        } ?: CHECKOUT_BASE?.let { "$it?order=${order.id}&country=${order.countryIso}&area=${order.areaCode}&tier=${order.tierId}&pay=crypto" }
    }
}

/**
 * Published Stripe Payment Links for number plans (card). Fill [LIVE] with `https://buy.stripe.com/…` URLs after the
 * objects in docs/stripe-setup-v1.md are created. Never put a Stripe secret key, restricted key, or webhook secret here.
 */
object StripePaymentLinks {
    const val HOST = "https://buy.stripe.com/"
    /** key = "{{ISO}}_{{tier}}", e.g. "US_standard". Empty until links are pasted in. */
    val LIVE: Map<String, String> = emptyMap()
    fun key(countryIso: String, tierId: String): String = countryIso.uppercase() + "_" + tierId.lowercase()
    fun url(countryIso: String, tierId: String): String? {
        val u = LIVE[key(countryIso, tierId)] ?: return null
        return u.takeIf { it.startsWith(HOST) && !it.contains("REPLACE", ignoreCase = true) && it.length > HOST.length }
    }
    val anyLive: Boolean get() = NumberPriceTable.TIERS.any { t ->
        GlobalCoverage.countries.any { co -> NumberPricing.monthlyCents(co) != null && url(co.iso, t.id) != null }
    }
    fun withOrder(link: String, order: NumberOrder): String {
        val sep = if (link.contains('?')) '&' else '?'
        return "$link${sep}client_reference_id=${order.id}"
    }
}


/** Test-only helper: places a Keyline-priced order using the withdrawn table. Not in the customer APK. */
fun NumberOrderBook.place(co: CountryCoverage, city: CityCode, exampleNumber: String?, nowSec: Long, tierId: String = "standard", payMethod: String = NumberPayMethod.CRYPTO.id): NumberOrder {
    NumberPricing.monthlyCents(co) ?: throw IllegalArgumentException("${co.name} numbers are not sold in the app")
    val tp = NumberPricing.tier(co, tierId) ?: throw IllegalArgumentException("$tierId is not offered for ${co.name}")
    val o = NumberOrder(NumberOrder.newId(), co.iso, co.name, co.dial, city.code, city.city, exampleNumber, tp.monthlyCents, nowSec, tierId = tierId, payMethod = NumberPayMethod.fromId(payMethod).id)
    add(o); return o
}

val NumberOrder.tierName: String get() = NumberPricing.tierName(tierId)
val NumberOrder.pay: NumberPayMethod get() = NumberPayMethod.fromId(payMethod)
val NumberOrder.perkSummary: String get() = NumberPricing.summaryLine(tierId)

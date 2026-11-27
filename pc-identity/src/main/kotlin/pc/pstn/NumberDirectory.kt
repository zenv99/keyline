package pc.pstn

import kotlinx.serialization.json.*
import java.net.URLEncoder

/**
 * PSTN number directory (preview). Finds available US local numbers by area code so a user can pick one.
 *
 * Fits the M7 bring-your-own SIP number plan: whichever provider sells the number also terminates it on SIP
 * ([NumberDirectoryProvider.sipDomain]); the M7 SIP client registers there. PSTN numbers are NEVER private (red badge).
 *
 * Hard limits for this build: no live carrier calls, no credentials, no ordering. The real-API adapters build the exact
 * documented request and parse the documented response shape, but their default [HttpTransport] refuses to send.
 * Wholesale research figures live only in docs/global-numbers-v1.md and admin/; they are not compiled into this catalog.
 */
enum class Feature { VOICE, SMS, MMS, FAX }

data class AvailableNumber(
    val e164: String,                 // +12125550142
    val areaCode: String,
    val locality: String?,            // city / rate centre as the carrier reports it
    val region: String?,              // state, e.g. NY
    val carrier: String,              // internal route id of the provider that would sell it (never shown to customers)
    val features: Set<Feature> = setOf(Feature.VOICE),
    val reservable: Boolean = false,
) {
    /** PSTN is never private; the UI must show the red "Not private" badge for every number. */
    val private: Boolean get() = false
    val national: String get() = e164.removePrefix("+1").let { if (it.length == 10) "(${it.substring(0, 3)}) ${it.substring(3, 6)}-${it.substring(6)}" else e164 }
}

data class NumberQuery(val areaCode: String, val country: String = "US", val contains: String? = null, val features: Set<Feature> = setOf(Feature.VOICE))

data class NumberPage(val numbers: List<AvailableNumber>, val nextCursor: String?, val totalEstimate: Int?, val source: String, val exampleData: Boolean)

class OrderingDisabledException : IllegalStateException("Carrier ordering is disabled until M8/M9 approval")

interface NumberDirectoryProvider {
    val id: String
    val displayName: String
    /** true only for adapters that would talk to a real carrier (all disabled in this build). */
    val live: Boolean
    /** SIP registrar/termination domain the M7 BYO-SIP client would use for numbers from this provider. */
    val sipDomain: String?
    fun search(q: NumberQuery, cursor: String? = null, pageSize: Int = 25): NumberPage
    /** Countries this provider can show, with honest regulatory badges (offline catalog for now). */
    fun coverage(): List<CountryCoverage> = GlobalCoverage.countries
    /** Ordering is out of scope until M8/M9: always throws. */
    fun order(number: AvailableNumber): Nothing = throw OrderingDisabledException()
}

object AreaCodes {
    /** NANP area code: NXX with N = 2-9, not an N11 service code, not 37X/96X (reserved), not 555. */
    fun valid(ac: String): Boolean = ac.length == 3 && ac.all { it.isDigit() } && ac[0] in '2'..'9' &&
        !(ac[1] == '1' && ac[2] == '1') && !ac.startsWith("37") && !ac.startsWith("96") && ac != "555" && ac[1] != '9'
    /** A few well-known US area codes for nicer example data; others get a generic label. */
    val known = mapOf(
        "212" to ("New York" to "NY"), "646" to ("New York" to "NY"), "718" to ("Brooklyn" to "NY"), "305" to ("Miami" to "FL"),
        "310" to ("Los Angeles" to "CA"), "213" to ("Los Angeles" to "CA"), "415" to ("San Francisco" to "CA"), "408" to ("San Jose" to "CA"),
        "512" to ("Austin" to "TX"), "214" to ("Dallas" to "TX"), "713" to ("Houston" to "TX"), "312" to ("Chicago" to "IL"),
        "206" to ("Seattle" to "WA"), "617" to ("Boston" to "MA"), "202" to ("Washington" to "DC"), "702" to ("Las Vegas" to "NV"),
        "808" to ("Honolulu" to "HI"), "303" to ("Denver" to "CO"), "404" to ("Atlanta" to "GA"), "602" to ("Phoenix" to "AZ"),
        // Canada (also NANP)
        "416" to ("Toronto" to "ON"), "647" to ("Toronto" to "ON"), "604" to ("Vancouver" to "BC"), "514" to ("Montréal" to "QC"),
        "403" to ("Calgary" to "AB"), "613" to ("Ottawa" to "ON"))
    private val canada = setOf("204", "226", "236", "249", "250", "289", "306", "343", "365", "403", "416", "418", "431", "437", "438", "450", "506",
        "514", "519", "548", "579", "581", "587", "604", "613", "639", "647", "672", "705", "709", "778", "780", "782", "807", "819", "825", "867", "873", "902", "905")
    /** Which NANP country an area code belongs to (only US and Canada are modelled). */
    fun countryOf(ac: String): String = if (ac in canada) "CA" else "US"
}

// ------------------------------------------------------------------------------------------------------------------
// Offline example data (works now, no network). Numbers are in the 555-0100..0199 block, which NANPA reserves for
// fiction, so none of them belongs to a real person. No wholesale prices are compiled into this catalog.
// ------------------------------------------------------------------------------------------------------------------
class MockNumberDirectoryProvider(private val perAreaCode: Int = 100, private val latencyMs: Long = 0) : NumberDirectoryProvider {
    override val id = "mock"; override val displayName = "Example data (offline)"; override val live = false; override val sipDomain: String? = null

    private data class Carrier(val name: String, val mms: Boolean)
    private val carriers = listOf(Carrier("route-a", true), Carrier("route-b", true), Carrier("route-c", true),
        Carrier("route-d", false), Carrier("route-e", false))

    fun all(ac: String): List<AvailableNumber> {
        if (!AreaCodes.valid(ac)) return emptyList()
        val (city, st) = AreaCodes.known[ac] ?: ("${AreaCodes.countryOf(ac)} area code $ac" to null)
        val rnd = java.util.Random(ac.toLong() * 7919)
        return (0 until perAreaCode.coerceAtMost(100)).map { i ->
            val c = carriers[rnd.nextInt(carriers.size)]
            val feats = buildSet { add(Feature.VOICE); if (rnd.nextInt(10) < 9) add(Feature.SMS); if (c.mms && rnd.nextBoolean()) add(Feature.MMS) }
            AvailableNumber("+1" + ac + "555" + "%04d".format(100 + i), ac, city, st, c.name, feats, reservable = c.name == "route-b")
        }.sortedBy { it.e164 }
    }

    override fun search(q: NumberQuery, cursor: String?, pageSize: Int): NumberPage {
        if (latencyMs > 0) Thread.sleep(latencyMs)
        // Offline example inventory exists only for +1 (NANP 555-01xx fiction block). Other countries: coverage + city codes only;
        // live inventory needs a carrier account (M8/M9). Never invent non-NANP numbers that could belong to real people.
        if (q.country !in setOf("US", "CA")) return NumberPage(emptyList(), null, 0, displayName, exampleData = true)
        val list = all(q.areaCode).filter { AreaCodes.countryOf(q.areaCode) == q.country }.filter { n -> q.features.all { it in n.features } && (q.contains == null || n.e164.contains(q.contains)) }
        val from = cursor?.toIntOrNull() ?: 0; val to = (from + pageSize).coerceAtMost(list.size)
        return NumberPage(if (from < list.size) list.subList(from, to) else emptyList(), if (to < list.size) to.toString() else null, list.size, displayName, exampleData = true)
    }
}

// ------------------------------------------------------------------------------------------------------------------
// Real carrier adapters (request builder + response parser). Disabled transport: nothing is sent in this build.
// ------------------------------------------------------------------------------------------------------------------
data class HttpRequest(val method: String, val url: String, val headers: Map<String, String> = emptyMap())

fun interface HttpTransport { fun get(req: HttpRequest): String }

/** Default transport for every real adapter: refuses to send. Replacing it needs M8/M9 approval and real credentials. */
object DisabledTransport : HttpTransport {
    override fun get(req: HttpRequest): String = throw IllegalStateException("Live carrier API calls are disabled in this build (${req.url.substringBefore('?')})")
}

// Named carrier adapters live in src/carrier-adapters (pc-identity build only). They are never compiled into the customer app,
// which only knows the generic NumberDirectoryProvider interface.

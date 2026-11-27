package pc.pstn

import kotlinx.serialization.json.*
import java.net.URLEncoder

/** Real carrier adapters (request builder + response parser). NOT shipped in the app: pc-android compiles only src/main. Transport stays disabled. */
private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false

/** Telnyx v2: GET https://api.telnyx.com/v2/available_phone_numbers (Bearer API key). Price is in the response. */
class TelnyxNumberDirectory(private val transport: HttpTransport = DisabledTransport, private val apiKeyRef: String = "<TELNYX_API_KEY>") : NumberDirectoryProvider {
    override val id = "telnyx"; override val displayName = "Telnyx"; override val live = true; override val sipDomain = "sip.telnyx.com"
    fun request(q: NumberQuery, pageSize: Int) = HttpRequest("GET", "https://api.telnyx.com/v2/available_phone_numbers?" + listOfNotNull(
        "filter[country_code]=${enc(q.country)}", "filter[national_destination_code]=${enc(q.areaCode)}", "filter[limit]=${pageSize.coerceIn(1, 250)}",
        q.contains?.let { "filter[phone_number][contains]=${enc(it)}" }) .plus(q.features.map { "filter[features][]=${it.name.lowercase()}" }).joinToString("&"),
        mapOf("Authorization" to "Bearer $apiKeyRef", "Accept" to "application/json"))
    fun parse(body: String, ac: String): NumberPage {
        val root = Json.parseToJsonElement(body).jsonObject
        val list = root["data"]!!.jsonArray.map { it.jsonObject }.map { o ->
            val regions = o["region_information"]?.jsonArray?.associate { r -> r.jsonObject.str("region_type") to r.jsonObject.str("region_name") } ?: emptyMap()
            val feats = o["features"]?.jsonArray?.mapNotNull { f -> Feature.entries.firstOrNull { it.name.equals(f.jsonObject.str("name"), true) } }?.toSet() ?: emptySet()
            AvailableNumber(o.str("phone_number")!!, ac, regions["rate_center"], regions["state"], "Telnyx", feats, o.bool("reservable"))
        }
        val total = root["metadata"]?.jsonObject?.str("total_results")?.toIntOrNull()
        return NumberPage(list, null, total, displayName, exampleData = false) // Telnyx returns one page (filter[limit]); no cursor
    }
    override fun search(q: NumberQuery, cursor: String?, pageSize: Int) = parse(transport.get(request(q, pageSize)), q.areaCode)
}

/**
 * Twilio: GET https://api.twilio.com/2010-04-01/Accounts/{AccountSid}/AvailablePhoneNumbers/US/Local.json (Basic auth).
 * The search response is parsed for number + capabilities only; wholesale prices are not compiled into the customer catalog.
 */
class TwilioNumberDirectory(private val transport: HttpTransport = DisabledTransport, private val accountSidRef: String = "<TWILIO_ACCOUNT_SID>") : NumberDirectoryProvider {
    override val id = "twilio"; override val displayName = "Twilio"; override val live = true; override val sipDomain = "pstn.twilio.com"
    fun request(q: NumberQuery, pageSize: Int) = HttpRequest("GET", "https://api.twilio.com/2010-04-01/Accounts/$accountSidRef/AvailablePhoneNumbers/${enc(q.country)}/Local.json?" + listOfNotNull(
        "AreaCode=${enc(q.areaCode)}", "PageSize=${pageSize.coerceIn(1, 1000)}", q.contains?.let { "Contains=${enc(it)}" },
        if (Feature.VOICE in q.features) "VoiceEnabled=true" else null, if (Feature.SMS in q.features) "SmsEnabled=true" else null, if (Feature.MMS in q.features) "MmsEnabled=true" else null)
        .joinToString("&"), mapOf("Authorization" to "Basic <base64(AccountSid:AuthToken)>", "Accept" to "application/json"))
    fun parse(body: String, ac: String): NumberPage {
        val root = Json.parseToJsonElement(body).jsonObject
        val list = root["available_phone_numbers"]!!.jsonArray.map { it.jsonObject }.map { o ->
            val cap = o["capabilities"]?.jsonObject
            val feats = buildSet { if (cap?.bool("voice") == true) add(Feature.VOICE); if (cap?.bool("SMS") == true) add(Feature.SMS); if (cap?.bool("MMS") == true) add(Feature.MMS); if (cap?.bool("fax") == true) add(Feature.FAX) }
            AvailableNumber(o.str("phone_number")!!, ac, o.str("locality") ?: o.str("rate_center"), o.str("region"), "Twilio", feats, false)
        }
        return NumberPage(list, root.str("next_page_uri"), null, displayName, exampleData = false)
    }
    override fun search(q: NumberQuery, cursor: String?, pageSize: Int) = parse(transport.get(cursor?.let { HttpRequest("GET", "https://api.twilio.com$it") } ?: request(q, pageSize)), q.areaCode)
}

/** Plivo: GET https://api.plivo.com/v1/Account/{auth_id}/PhoneNumber/ (Basic auth). Price + offset pagination in the response. */
class PlivoNumberDirectory(private val transport: HttpTransport = DisabledTransport, private val authIdRef: String = "<PLIVO_AUTH_ID>") : NumberDirectoryProvider {
    override val id = "plivo"; override val displayName = "Plivo"; override val live = true; override val sipDomain = "phone.plivo.com"
    fun request(q: NumberQuery, pageSize: Int, offset: Int = 0) = HttpRequest("GET", "https://api.plivo.com/v1/Account/$authIdRef/PhoneNumber/?" + listOfNotNull(
        "country_iso=${enc(q.country)}", "type=local", "pattern=${enc("1" + q.areaCode + (q.contains ?: ""))}",
        if (Feature.VOICE in q.features) "voice_enabled=true" else null, if (Feature.SMS in q.features) "sms_enabled=true" else null,
        "limit=${pageSize.coerceIn(1, 20)}", "offset=$offset").joinToString("&"), mapOf("Authorization" to "Basic <base64(auth_id:auth_token)>"))
    fun parse(body: String, ac: String): NumberPage {
        val root = Json.parseToJsonElement(body).jsonObject; val meta = root["meta"]?.jsonObject
        val list = root["objects"]!!.jsonArray.map { it.jsonObject }.map { o ->
            val feats = buildSet { if (o.bool("voice_enabled")) add(Feature.VOICE); if (o.bool("sms_enabled")) add(Feature.SMS); if (o.bool("mms_enabled")) add(Feature.MMS) }
            AvailableNumber("+" + o.str("number")!!, ac, o.str("city") ?: o.str("rate_center"), o.str("region")?.substringBefore(','), "Plivo",
                feats, false)
        }
        val next = meta?.str("next")?.let { Regex("offset=(\\d+)").find(it)?.groupValues?.get(1) }
        return NumberPage(list, next, meta?.str("total_count")?.toIntOrNull(), displayName, exampleData = false)
    }
    override fun search(q: NumberQuery, cursor: String?, pageSize: Int) = parse(transport.get(request(q, pageSize, cursor?.toIntOrNull() ?: 0)), q.areaCode)
}

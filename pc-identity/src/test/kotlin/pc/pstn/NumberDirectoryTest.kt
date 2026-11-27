package pc.pstn

import org.junit.jupiter.api.Test
import kotlin.test.*

class NumberDirectoryTest {
    private fun fixture(n: String) = javaClass.getResource("/pstn/$n")!!.readText()

    @Test fun area_codes() {
        listOf("212", "310", "415", "512", "808", "646").forEach { assertTrue(AreaCodes.valid(it), it) }
        listOf("011", "123", "911", "411", "555", "370", "961", "290", "21", "2123", "abc").forEach { assertFalse(AreaCodes.valid(it), it) }
    }

    @Test fun customer_catalog_has_no_admin_price_strings_or_cent_fields() {
        val forbidden = setOf("adminFromCents", "wholesaleMonthlyCents", "wholesaleSetupCents", "priceSource", "cheapestCarrier")
        assertTrue(forbidden.none { n -> n in AvailableNumber::class.java.declaredFields.map { it.name } })
        GlobalCoverage.countries.forEach { co ->
            assertFalse(co.customerLabel.contains("Admin:"), co.iso)
            assertFalse(co.customerLabel.contains("/mo"), co.iso)
        }
    }

    @Test fun mock_has_many_numbers_with_pagination_and_is_fictional() {
        val p = MockNumberDirectoryProvider(); val q = NumberQuery("212")
        val first = p.search(q, null, 25); assertEquals(25, first.numbers.size); assertTrue(first.exampleData); assertEquals(100, first.totalEstimate)
        val seen = mutableListOf<AvailableNumber>(); var cur: String? = null
        do { val pg = p.search(q, cur, 25); seen += pg.numbers; cur = pg.nextCursor } while (cur != null)
        assertEquals(100, seen.size); assertEquals(100, seen.map { it.e164 }.toSet().size)
        assertTrue(seen.all { it.e164.matches(Regex("\\+121255501\\d\\d")) }, "555-01xx fiction block only")
        assertTrue(seen.all { !it.private && Feature.VOICE in it.features })
        assertTrue(seen.map { it.carrier }.toSet().size >= 3); assertEquals("New York", seen.first().locality)
        assertEquals("(212) 555-0100", seen.first().national)
        assertTrue(p.search(NumberQuery("808")).numbers.all { it.region == "HI" })
        assertTrue(p.search(NumberQuery("911")).numbers.isEmpty())
        assertEquals(p.search(q).numbers, p.search(q).numbers) // deterministic
        assertFailsWith<OrderingDisabledException> { p.order(first.numbers[0]) }
    }

    @Test fun telnyx_request_and_parse() {
        val t = TelnyxNumberDirectory()
        val r = t.request(NumberQuery("212"), 50)
        assertTrue(r.url.startsWith("https://api.telnyx.com/v2/available_phone_numbers?"))
        assertTrue("filter[national_destination_code]=212" in r.url && "filter[country_code]=US" in r.url && "filter[limit]=50" in r.url && "filter[features][]=voice" in r.url)
        assertEquals("Bearer <TELNYX_API_KEY>", r.headers["Authorization"])
        val pg = t.parse(fixture("telnyx-available.json"), "212")
        assertEquals(2, pg.numbers.size); val n = pg.numbers[0]
        assertEquals("+12125550142", n.e164); assertEquals("NY", n.region); assertEquals("Telnyx", n.carrier)
        assertEquals(setOf(Feature.SMS, Feature.MMS, Feature.VOICE), n.features); assertTrue(n.reservable); assertNull(pg.nextCursor); assertEquals(2, pg.totalEstimate)
        assertFailsWith<IllegalStateException> { t.search(NumberQuery("212")) } // live calls disabled
    }

    @Test fun twilio_request_and_parse() {
        val t = TwilioNumberDirectory()
        val r = t.request(NumberQuery("415", contains = "555"), 50)
        assertTrue(r.url.startsWith("https://api.twilio.com/2010-04-01/Accounts/<TWILIO_ACCOUNT_SID>/AvailablePhoneNumbers/US/Local.json?"))
        assertTrue("AreaCode=415" in r.url && "PageSize=50" in r.url && "VoiceEnabled=true" in r.url && "Contains=555" in r.url)
        val pg = t.parse(fixture("twilio-local.json"), "415")
        assertEquals(listOf("+14155550123", "+14155550188"), pg.numbers.map { it.e164 })
        assertEquals("San Francisco", pg.numbers[0].locality); assertEquals("SNFC CNTRL", pg.numbers[1].locality) // falls back to rate centre
        assertEquals("Twilio", pg.numbers[0].carrier); assertEquals(setOf(Feature.VOICE), pg.numbers[1].features)
        assertFailsWith<IllegalStateException> { t.search(NumberQuery("415")) }
    }

    @Test fun plivo_request_parse_and_offset_pagination() {
        var sent: HttpRequest? = null
        val p = PlivoNumberDirectory(transport = { req -> sent = req; fixture("plivo-search.json") }) // recorded-shape fixture, no network
        val pg = p.search(NumberQuery("512"), null, 20)
        assertTrue(sent!!.url.startsWith("https://api.plivo.com/v1/Account/<PLIVO_AUTH_ID>/PhoneNumber/?") && "pattern=1512" in sent!!.url && "type=local" in sent!!.url && "offset=0" in sent!!.url)
        assertEquals("+15125550101", pg.numbers[0].e164); assertEquals("Plivo", pg.numbers[0].carrier); assertEquals("TEXAS", pg.numbers[0].region)
        assertEquals("2", pg.nextCursor); assertEquals(57, pg.totalEstimate)
        p.search(NumberQuery("512"), pg.nextCursor, 20); assertTrue("offset=2" in sent!!.url)
        assertEquals("phone.plivo.com", p.sipDomain)
    }
}

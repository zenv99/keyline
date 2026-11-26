package pc.pstn

import org.junit.jupiter.api.Test
import kotlin.test.*

class NumberOrdersTest {
    @Test fun retail_prices_follow_approved_bands_and_india_not_sold() {
        // docs/deals-plan-v1.md §A.4 recommended retail
        fun c(iso: String) = NumberPricing.monthlyCents(GlobalCoverage.byIso(iso)!!)
        assertEquals(299, c("US")); assertEquals(299, c("CA")); assertEquals(299, c("GB"))
        assertEquals(649, c("AU")); assertEquals(999, c("MX")); assertEquals(2999, c("PH"))
        assertEquals(649, c("DE")) // band default
        assertNull(NumberPricing.monthlyCents(GlobalCoverage.byIso("IN")!!))
        assertEquals(299, NumberPricing.fromCents())
        assertEquals("$2.99/mo", NumberPricing.monthlyLabel(299))
    }

    @Test fun order_round_trips_and_is_never_active() {
        val book = NumberOrderBook()
        val us = GlobalCoverage.byIso("US")!!
        val o = book.place(us, CityCode("212", "New York"), "(212) 555-0100", 1_700_000_000)
        assertTrue(o.id.matches(Regex("KN-[A-Z2-9]{8}")))
        assertEquals(NumberOrderStatus.ACTIVATION_PENDING, o.status)
        assertFalse(o.canCall)
        assertEquals("Order received · Activation pending", o.status.title)
        val back = NumberOrderBook.decode(book.encode())
        assertEquals(book.orders, back.orders)
        assertTrue(back.cancel(o.id)); assertTrue(back.open.isEmpty()); assertFalse(back.cancel(o.id))
        assertFailsWith<IllegalArgumentException> { book.place(GlobalCoverage.byIso("IN")!!, CityCode("22", "Mumbai"), null, 0) }
        assertTrue(NumberOrderBook.decode("garbage\n\n").orders.isEmpty())
    }

    @Test fun checkout_not_live_yields_no_url() {
        assertFalse(NumberCheckout.isLive)
        val o = NumberOrderBook().place(GlobalCoverage.byIso("CA")!!, CityCode("416", "Toronto"), null, 0)
        assertNull(NumberCheckout.url(o))
    }

    @Test fun picker_pins_us_canada_then_popular_and_sorts_rest() {
        val pinned = CountryPicker.pinned(GlobalCoverage.countries).map { it.iso }
        assertEquals(listOf("US", "CA", "GB", "AU", "PH", "IN", "MX"), pinned)
        val letters = CountryPicker.byLetter(GlobalCoverage.countries)
        assertEquals(letters.keys.toList(), letters.keys.sorted())
        assertEquals(GlobalCoverage.countries.size, letters.values.sumOf { it.size })
        letters.forEach { (ch, list) -> list.forEach { assertEquals(ch, CountryPicker.letterOf(it.name)) }; assertEquals(list.map { it.name }, list.map { it.name }.sortedBy { it.lowercase() }) }
        assertEquals('I', CountryPicker.letterOf("Île-de-France"))
        // Letters with no country jump to the next available one.
        val avail = letters.keys
        assertFalse('Q' in avail)
        assertEquals('R', CountryPicker.resolveLetter('Q', avail))
        assertEquals('A', CountryPicker.resolveLetter('A', avail))
    }

    @Test fun tiers_are_optional_upgrades_from_one_table_cheapest_first() {
        val us = GlobalCoverage.byIso("US")!!
        val t = NumberPricing.tiers(us)
        assertEquals(listOf("standard", "plus", "premium"), t.map { it.tier.id })
        assertEquals(listOf(299, 599, 999), t.map { it.monthlyCents })
        assertEquals(NumberPricing.monthlyCents(us), t.first().monthlyCents) // headline = lowest
        assertTrue(NumberPricing.itemizesE911(us)); assertTrue(NumberPricing.itemizesE911(GlobalCoverage.byIso("CA")!!))
        assertFalse(NumberPricing.itemizesE911(GlobalCoverage.byIso("GB")!!))
        val ph = GlobalCoverage.byIso("PH")!!
        assertEquals(listOf("standard", "premium"), NumberPricing.tiers(ph).map { it.tier.id })
        assertNotNull(NumberPricing.countryNote(ph))
        assertTrue(NumberPricing.tiers(GlobalCoverage.byIso("IN")!!).isEmpty())
        // every sold country: tiers sorted ascending and Standard is the headline
        GlobalCoverage.countries.forEach { co -> val ts = NumberPricing.tiers(co)
            if (ts.isNotEmpty()) { assertEquals(ts.sortedBy { it.monthlyCents }, ts, co.iso); assertEquals(NumberPricing.monthlyCents(co), ts.first().monthlyCents, co.iso) } }
    }

    @Test fun tier_orders_round_trip_and_old_orders_read_as_standard() {
        val book = NumberOrderBook(); val mx = GlobalCoverage.byIso("MX")!!
        val o = book.place(mx, CityCode("55", "Mexico City"), null, 0, "premium")
        assertEquals(1699, o.monthlyCents); assertEquals("Premium", o.tierName)
        assertEquals(o, NumberOrderBook.decode(book.encode()).orders.single())
        assertFailsWith<IllegalArgumentException> { book.place(GlobalCoverage.byIso("PH")!!, CityCode("2", "Manila"), null, 0, "plus") }
        val old = "KN-ABCDEFGH\tUS\tUnited States\t+1\t212\tNew York\t\t299\t0\tACTIVATION_PENDING"
        assertEquals("standard", NumberOrderBook.decode(old).orders.single().tierId)
    }


    @Test fun perks_are_concrete_minutes_and_texts_and_hide_wholesale() {
        val us = NumberPricing.tiers(GlobalCoverage.byIso("US")!!)
        assertEquals("Standard: 100 minutes + 50 texts a month", NumberPricing.summaryLine(us[0]))
        assertEquals("Plus: 300 minutes + 100 texts a month", NumberPricing.summaryLine(us[1]))
        assertEquals("Premium: 600 minutes + 200 texts a month · 25 picture messages", NumberPricing.summaryLine(us[2]))
        assertEquals(100, us[0].tier.includedMinutes); assertEquals(50, us[0].tier.includedTexts)
        assertEquals(300, us[1].tier.includedMinutes); assertEquals(100, us[1].tier.includedTexts)
        assertEquals(600, us[2].tier.includedMinutes); assertEquals(200, us[2].tier.includedTexts); assertEquals(25, us[2].tier.includedMms)
        val banned = listOf("Telnyx", "SignalWire", "Plivo", "Twilio", "wholesale", "SimpleX", "10DLC", "admin")
        (us.flatMap { it.tier.perks } + listOf(NumberPricing.MINUTES_LINE, NumberPricing.E911_LINE, NumberPayMethod.CRYPTO_LINE, NumberPayMethod.CARD_LINE)).forEach { line ->
            banned.forEach { w -> assertFalse(line.contains(w, ignoreCase = true), "$w in $line") }
        }
    }

    @Test fun crypto_is_default_on_every_tier_and_stripe_links_are_not_live() {
        val book = NumberOrderBook(); val us = GlobalCoverage.byIso("US")!!
        val std = book.place(us, CityCode("212", "New York"), null, 0, "standard")
        val plus = book.place(us, CityCode("310", "Los Angeles"), null, 0, "plus")
        val pre = book.place(us, CityCode("415", "San Francisco"), null, 0, "premium", NumberPayMethod.CARD.id)
        assertEquals(3, book.held.size) // multiple numbers on one account
        assertEquals(NumberPayMethod.CRYPTO, std.pay)
        assertEquals(NumberPayMethod.CRYPTO, plus.pay)
        assertEquals(NumberPayMethod.CARD, pre.pay)
        assertEquals("Recommended: lower fees", NumberPayMethod.RECOMMENDED_BADGE)
        assertTrue(NumberPayMethod.CARD.label.contains("Stripe"))
        assertFalse(NumberCheckout.isLive)
        assertFalse(NumberCheckout.isReady("US", "standard", "card"))
        assertFalse(NumberCheckout.isReady("US", "standard", "crypto"))
        assertTrue(StripePaymentLinks.LIVE.isEmpty())
        assertNull(StripePaymentLinks.url("US", "standard"))
        assertNull(NumberCheckout.url(std)); assertNull(NumberCheckout.url(pre))
        // old 11-field rows have no pay column; current books default the missing field to affiliate
        val old = "KN-ABCDEFGH\tUS\tUnited States\t+1\t212\tNew York\t\t299\t0\tACTIVATION_PENDING\tstandard"
        assertEquals("affiliate", NumberOrderBook.decode(old).orders.single().payMethod)
        val back = NumberOrderBook.decode(book.encode())
        assertEquals(listOf("crypto", "crypto", "card"), back.orders.map { it.payMethod })
    }

    @Test fun burn_is_permanent_and_leaves_other_numbers() {
        val book = NumberOrderBook(); val us = GlobalCoverage.byIso("US")!!
        val a = book.place(us, CityCode("212", "New York"), null, 0, "standard")
        val b = book.place(us, CityCode("310", "Los Angeles"), null, 0, "plus")
        assertTrue(a.canBurn); assertEquals(2, book.held.size)
        assertTrue(book.burn(a.id))
        assertEquals(NumberOrderStatus.BURNED, book.orders.first { it.id == a.id }.status)
        assertEquals(listOf(b.id), book.held.map { it.id })
        assertFalse(book.burn(a.id)) // already burned, cannot undo or burn twice
        assertFalse(book.cancel(a.id))
        val again = NumberOrderBook.decode(book.encode())
        assertEquals(NumberOrderStatus.BURNED, again.orders.first { it.id == a.id }.status)
        assertEquals(1, again.held.size)
    }


    @Test fun record_partner_number_has_no_keyline_price_and_round_trips() {
        val book = NumberOrderBook()
        val o = book.recordPartner("+1 212 555 0100", "maya", "Maya Mobile", 0, "Work")
        assertEquals("maya", o.partnerId)
        assertEquals("Powered by Maya Mobile", o.poweredBy)
        assertEquals("Work · +1 212 555 0100", o.displayArea)
        assertEquals(0, o.monthlyCents)
        assertEquals(NumberOrderStatus.SAVED, o.status)
        assertTrue(o.isPartner); assertTrue(o.canBurn)
        val back = NumberOrderBook.decode(book.encode()).held.single()
        assertEquals(o.id, back.id)
        assertEquals("Work", back.label)
        assertEquals("Maya Mobile", back.partnerName)
        assertTrue(book.burn(o.id))
        assertTrue(book.held.isEmpty())
    }
}

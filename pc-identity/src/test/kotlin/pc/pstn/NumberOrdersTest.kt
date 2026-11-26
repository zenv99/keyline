package pc.pstn

import org.junit.jupiter.api.Test
import kotlin.test.*

class NumberOrdersTest {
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

    @Test fun burn_is_permanent_and_leaves_other_numbers() {
        val book = NumberOrderBook()
        val a = book.recordPartner("+1 212 555 0100", "maya", "Maya Mobile", 0, "Work")
        val b = book.recordPartner("+1 310 555 0101", "saily", "Saily", 0, "Home")
        assertTrue(a.canBurn); assertEquals(2, book.held.size)
        assertTrue(book.burn(a.id))
        assertEquals(NumberOrderStatus.BURNED, book.orders.first { it.id == a.id }.status)
        assertEquals(listOf(b.id), book.held.map { it.id })
        assertFalse(book.burn(a.id)) // already burned, cannot undo or burn twice
        assertFalse(book.cancel(a.id))
        val again = NumberOrderBook.decode(book.encode())
        assertEquals(NumberOrderStatus.BURNED, again.orders.first { it.id == a.id }.status)
        assertEquals(1, again.held.size)
        assertTrue(NumberOrderBook.decode("garbage\n\n").orders.isEmpty())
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

package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.*

/** 2.2.39: contact lookup matching, number checks and copy helpers (pure). Made-up 555 numbers. */
class Keyline239LookupTest {
    private fun c(id: Long, name: String, raw: String, label: String = "Mobile") = PhoneContact(id, name, raw, label)

    @Test fun name_match_ignores_case_accents_and_matches_any_part() {
        val e = c(1, "Émile Öztürk", "+1 555 555 0101")
        assertTrue(ContactLookup.matches(e, "emile"))
        assertTrue(ContactLookup.matches(e, "OZTURK"))
        assertTrue(ContactLookup.matches(e, "ztü"))
        assertFalse(ContactLookup.matches(e, "bob"))
    }

    @Test fun number_match_any_format() {
        val e = c(1, "Ann", "(555) 555-0142")
        for (q in listOf("5550142", "555-0142", "(555) 555", "0142", "+1 555 555 0142", "1 555 555 0142")) assertTrue(q, ContactLookup.matches(e, q))
        assertFalse(ContactLookup.matches(e, "9999"))
    }

    @Test fun several_numbers_each_shown_and_duplicates_removed() {
        val all = listOf(c(1, "Ann", "555 555 0101", "Mobile"), c(1, "Ann", "555-555-0102", "Home"), c(1, "Ann", "(555) 555 0101", "Mobile"), c(2, "Bob", "555 555 0103"))
        val r = ContactLookup.search(all, "ann")
        assertEquals(2, r.size)
        assertEquals(listOf("Mobile", "Home"), r.map { it.label })
        val dedup = ContactLookup.withoutRecent(r, setOf(PhoneNumbers.key("+15555550101")))
        assertEquals(listOf("Home"), dedup.map { it.label })
    }

    @Test fun sorted_a_to_z_ignoring_accents() {
        val r = ContactLookup.search(listOf(c(1, "Zed", "5555550101"), c(2, "émile", "5555550102"), c(3, "Abe", "5555550103")), "")
        assertEquals(listOf("Abe", "émile", "Zed"), r.map { it.name })
    }

    @Test fun two_thousand_contacts_search_is_quick() {
        val all = (1..2000).map { c(it.toLong(), "Person $it", "555%07d".format(1000000 + it)) }
        val t = System.nanoTime()
        repeat(20) { ContactLookup.search(all, "person 19") }
        val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("search took $ms ms", ms < 4000)
        assertEquals(2000, ContactLookup.search(all, "").size)
    }

    @Test fun international_short_codes_extensions_and_emergency() {
        assertEquals(NumberCheck.Ok("+442079460123"), PhoneNumbers.check("+44 20 7946 0123"))
        assertEquals(NumberCheck.Ok("+442079460123"), PhoneNumbers.check("0044 20 7946 0123"))
        assertEquals(NumberCheck.Ok("+15555550142"), PhoneNumbers.check("(555) 555-0142"))
        assertEquals(NumberCheck.Emergency, PhoneNumbers.check("911"))
        assertEquals(NumberCheck.Emergency, PhoneNumbers.check("112"))
        assertEquals(NumberCheck.ShortCode, PhoneNumbers.check("12345"))
        assertEquals(NumberCheck.Extension, PhoneNumbers.check("555 555 0142 x12"))
        assertEquals(NumberCheck.Extension, PhoneNumbers.check("555 555 0142 ext. 9"))
        assertEquals(NumberCheck.Extension, PhoneNumbers.check("555 555 0142;12"))
        assertEquals(NumberCheck.NoCountryCode, PhoneNumbers.check("020 7946 0123"))
        // every accepted number is one the existing JMP parser accepts
        for (q in listOf("+44 20 7946 0123", "0044 20 7946 0123", "(555) 555-0142"))
            assertEquals((PhoneNumbers.check(q) as NumberCheck.Ok).e164, pc.android.phonelink.jmp.JmpAddress.normalize(if (q.startsWith("00")) "+" + q.substring(2) else q))
    }

    @Test fun login_codes_are_detected_and_ordinary_text_is_not() {
        assertTrue(PhoneTextClip.looksLikeLoginCode("123456"))
        assertTrue(PhoneTextClip.looksLikeLoginCode("Your verification code is 483920"))
        assertTrue(PhoneTextClip.looksLikeLoginCode("G-483920 is your code"))
        assertFalse(PhoneTextClip.looksLikeLoginCode("See you at 7 pm"))
        assertFalse(PhoneTextClip.looksLikeLoginCode("Call me when you land, flight 1234"))
        assertFalse(PhoneTextClip.looksLikeLoginCode("Thanks!"))
    }

    // 2.2.44: fold no longer compiles a regex, and names are folded once per contact.
    @Test fun fold_handles_ascii_and_accented_names() {
        assertEquals("emile ozturk", ContactLookup.fold("Émile Öztürk"))
        assertEquals("cafe", ContactLookup.fold("CAFÉ"))
        assertEquals("ann lee 2", ContactLookup.fold("Ann Lee 2"))
        assertEquals("", ContactLookup.fold(""))
        val e = c(1, "Émile Öztürk", "+1 555 555 0101")
        assertEquals("emile ozturk", e.foldedName)
        assertEquals("15555550101", e.rawDigits)
        assertEquals("5555550101", e.key)
    }

    @Test fun five_thousand_contacts_search_is_fast() {
        val all = (1..5000).map { c(it.toLong(), if (it % 7 == 0) "Émile $it" else "Person $it", "555%07d".format(1000000 + it)) }
        ContactLookup.search(all, "") // warm up
        val t = System.nanoTime()
        val empty = ContactLookup.search(all, "")
        val named = ContactLookup.search(all, "emile")
        val digits = ContactLookup.search(all, "5551")
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals(5000, empty.size)
        assertEquals((1..5000).count { it % 7 == 0 }, named.size)
        assertTrue(digits.isNotEmpty())
        assertTrue("search took $ms ms", ms < 500)
    }
}

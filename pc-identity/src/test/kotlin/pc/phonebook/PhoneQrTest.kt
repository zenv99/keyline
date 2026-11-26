package pc.phonebook

import kotlin.test.*

/** Phone-number QR parsing (fictional numbers only: NANP 555-01xx, UK Ofcom drama ranges). */
class PhoneQrTest {
    @Test fun telUri() {
        assertEquals(PhoneQr.Result("+12025550100", null), PhoneQr.parse("tel:+1-202-555-0100"))
        assertEquals("+12025550100", PhoneQr.parse("TEL:+1(202)555.0100")?.e164)
        assertEquals("+12025550100", PhoneQr.parse("tel:+1-202-555-0100;ext=12")?.e164)
        assertEquals("+12025550100", PhoneQr.parse("tel:%2B1%20202%20555%200100")?.e164)
        assertNull(PhoneQr.parse("tel:2025550100"), "local tel: without country code is rejected, not guessed")
        assertNull(PhoneQr.parse("tel:"))
    }

    @Test fun vcard3() {
        val c = "BEGIN:VCARD\r\nVERSION:3.0\r\nN:Rivera;Ana;;;\r\nFN:Ana Rivera\r\nTEL;TYPE=WORK,VOICE:+44 20 7946 0000\r\nTEL;TYPE=CELL,PREF:+1 202 555 0100\r\nEND:VCARD"
        assertEquals(PhoneQr.Result("+12025550100", "Ana Rivera"), PhoneQr.parse(c))
    }

    @Test fun vcard4_telUriValue_andFolding() {
        val c = "BEGIN:VCARD\nVERSION:4.0\nFN:Sam\n  Example\nTEL;VALUE=uri;TYPE=\"voice,cell\":tel:+1-202-555-0123\nEND:VCARD\n"
        assertEquals(PhoneQr.Result("+12025550123", "Sam Example"), PhoneQr.parse(c))
    }

    @Test fun vcard_nameFromN_whenNoFn_andEscapes() {
        val c = "BEGIN:VCARD\nVERSION:3.0\nN:O\\,Neil;Pat;;;\nTEL:+12025550111\nEND:VCARD"
        assertEquals(PhoneQr.Result("+12025550111", "Pat O,Neil"), PhoneQr.parse(c))
    }

    @Test fun vcard_withoutValidNumber_isRejected() {
        assertNull(PhoneQr.parse("BEGIN:VCARD\nVERSION:3.0\nFN:No Number\nEMAIL:a@example.com\nEND:VCARD"))
        assertNull(PhoneQr.parse("BEGIN:VCARD\nVERSION:3.0\nFN:Local\nTEL:555-0100\nEND:VCARD"))
        assertNull(PhoneQr.parse("BEGIN:VCARD\nFN:Cut off\nTEL:+12025550100"), "truncated card (no END) is rejected")
    }

    @Test fun mecard() {
        assertEquals(PhoneQr.Result("+12025550100", "Ana Rivera"), PhoneQr.parse("MECARD:N:Rivera,Ana;TEL:+12025550100;EMAIL:ana@example.com;;"))
        assertEquals(PhoneQr.Result("+447700900123", "Jo"), PhoneQr.parse("MECARD:N:Jo;TEL:+44 7700 900123;;"))
        assertEquals(PhoneQr.Result("+12025550100", "A;B"), PhoneQr.parse("MECARD:N:A\\;B;TEL:+12025550100;;"))
        assertNull(PhoneQr.parse("MECARD:N:Nobody;EMAIL:x@example.com;;"))
    }

    @Test fun plainE164() {
        assertEquals(PhoneQr.Result("+12025550100", null), PhoneQr.parse("+1 202 555 0100"))
        assertEquals("+442079460000", PhoneQr.parse("0044 20 7946 0000")?.e164)
        assertEquals("+4915112345678", PhoneQr.parse(" +49-151-1234-5678 ")?.e164)
    }

    @Test fun invalidInput() {
        listOf("", "   ", "hello", "2025550100", "+0 1234 5678 9012 3456", "+1 202", "+1234567890123456", "+1 202 555 01OO",
            "https://keyline.tech/c#abc", "pcinv1:abc", "pc1qqqqqqq", "+12025550100abc", "tel:+1-202-555-01x0", "BEGIN:VCARD", "MECARD:")
            .forEach { assertNull(PhoneQr.parse(it), "should reject: '$it'") }
        assertNull(PhoneQr.parse("+1".padEnd(60, '2')))
    }

    @Test fun normalize() {
        assertEquals("+12025550100", PhoneQr.normalize("+1 (202) 555-0100"))
        assertNull(PhoneQr.normalize("+0123456789"))
        assertEquals("+1234567", PhoneQr.normalize("+1234567"))   // 7 digits: shortest accepted
        assertNull(PhoneQr.normalize("+123456"))
        assertEquals("+123456789012345", PhoneQr.normalize("+123456789012345")) // 15 digits: E.164 maximum
    }

    @Test fun phoneBook_roundTrip_dedupe_remove() {
        val b = PhoneBook()
        val a = b.add("Ana Rivera", "+1 202 555 0100", 1000)
        b.add("Ana R.", "+12025550100", 2000)                 // same number: renamed, not duplicated
        b.add("", "+447700900123", 3000)                       // empty name falls back to the number
        assertEquals(2, b.entries.size)
        assertEquals("Ana R.", b.entries.first { it.e164 == "+12025550100" }.name)
        assertEquals("+447700900123", b.entries.first { it.e164 == "+447700900123" }.name)
        val decoded = PhoneBook.decode(b.encode())
        assertEquals(b.entries, decoded.entries)
        assertTrue(decoded.remove(a.id)); assertEquals(1, decoded.entries.size)
        assertFailsWith<IllegalArgumentException> { b.add("x", "555-0100", 1) }
        // tabs/newlines in a name can't break the line format
        b.add("Evil\tName\nX", "+12025550199", 4000)
        assertEquals("Evil Name X", PhoneBook.decode(b.encode()).entries.first { it.e164 == "+12025550199" }.name)
    }
}

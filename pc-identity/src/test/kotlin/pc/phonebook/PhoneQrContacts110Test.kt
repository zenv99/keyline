package pc.phonebook

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.Test

/** 1.1.0: the QR payloads the owner's test set uses, including what phone contacts apps share. */
class PhoneQrContacts110Test {
    private val n = "+14155550123"

    @Test fun telUri() = assertEquals(PhoneQr.Result(n, null), PhoneQr.parse("tel:+14155550123"))
    @Test fun telUriDashes() = assertEquals(n, PhoneQr.parse("TEL:+1-415-555-0123")?.e164)
    @Test fun plainE164() = assertEquals(PhoneQr.Result(n, null), PhoneQr.parse("+14155550123"))
    @Test fun plainSpaced() = assertEquals(n, PhoneQr.parse("+1 415 555 0123\n")?.e164)

    @Test fun vcard30() {
        val r = PhoneQr.parse("BEGIN:VCARD\nVERSION:3.0\nFN:Maya Demo\nTEL;TYPE=CELL:+14155550123\nEND:VCARD")
        assertEquals(PhoneQr.Result(n, "Maya Demo"), r)
    }
    @Test fun mecard() = assertEquals(PhoneQr.Result(n, "Maya Demo"), PhoneQr.parse("MECARD:N:Demo,Maya;TEL:+14155550123;;"))

    /** Google Contacts / Android contacts share: vCard 3.0, CRLF, N + FN, formatted TEL with a TYPE, EMAIL. */
    @Test fun androidGoogleContactsVcard() {
        val card = "BEGIN:VCARD\r\nVERSION:3.0\r\nN:Demo;Maya;;;\r\nFN:Maya Demo\r\nTEL;TYPE=CELL:+1 415-555-0123\r\nEMAIL;TYPE=INTERNET:maya@example.invalid\r\nEND:VCARD\r\n"
        assertEquals(PhoneQr.Result(n, "Maya Demo"), PhoneQr.parse(card))
    }
    /** iOS-style export: PRODID, item1.TEL grouping, type=pref, brackets, a second TEL. */
    @Test fun iosStyleVcard() {
        val card = "BEGIN:VCARD\r\nVERSION:3.0\r\nPRODID:-//Apple Inc.//iPhone OS 17.5//EN\r\nN:Demo;Maya;;;\r\nFN:Maya Demo\r\n" +
            "TEL;type=HOME;type=VOICE:+1 (650) 555-0199\r\nitem1.TEL;type=pref:+1 (415) 555-0123\r\nitem1.X-ABLabel:_\$!<Mobile>!\$_\r\nEND:VCARD"
        assertEquals(PhoneQr.Result(n, "Maya Demo"), PhoneQr.parse(card))
    }
    /** vCard 4.0 with a tel: URI value. */
    @Test fun vcard40Uri() = assertEquals(n, PhoneQr.parse("BEGIN:VCARD\nVERSION:4.0\nFN:Maya\nTEL;VALUE=uri;TYPE=cell:tel:+1-415-555-0123\nEND:VCARD")?.e164)

    @Test fun localNumberIsExplainedNotSaved() {
        val card = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Maya Demo\r\nTEL;TYPE=CELL:(415) 555-0123\r\nEND:VCARD"
        assertNull(PhoneQr.parse(card))
        assertEquals("(415) 555-0123", PhoneQr.localNumberIn(card))
        assertEquals("415 555 0123", PhoneQr.localNumberIn("415 555 0123"))
        assertEquals("4155550123", PhoneQr.localNumberIn("MECARD:N:Demo,Maya;TEL:4155550123;;"))
        assertNull(PhoneQr.localNumberIn("+14155550123")) // valid -> parse handles it
        assertNull(PhoneQr.localNumberIn("https://keyline.tech/c#abc"))
        assertNull(PhoneQr.localNumberIn("hello 12"))
    }
}

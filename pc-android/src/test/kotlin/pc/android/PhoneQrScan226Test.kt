package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.phonebook.PhoneBook
import pc.phonebook.PhoneQr

/**
 * Keyline 2.2.6: "the scanner doesn't scan phone numbers". Parser (tel:, vCard, MECARD, plain E.164, SMS/WhatsApp codes,
 * numbers without a country code), the country-code suggestion, the save sheet and the saved toast. Demo people Ava and Sam,
 * fictional 555 numbers. (The pc-identity standalone build can't resolve its Kotlin plugin offline, so the parser tests
 * live here, where pc-android compiles the pc-identity sources.)
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class PhoneQrScan226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ava = "+15551234567"
    private val sam = "+15559876543"

    @Test fun telUri() {
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("tel:+15551234567"))
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("TEL:+1-555-123-4567"))
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("tel:%2B15551234567"))
    }

    @Test fun vCard30_withName() {
        val card = "BEGIN:VCARD\r\nVERSION:3.0\r\nN:Demo;Ava;;;\r\nFN:Ava Demo\r\nTEL;TYPE=CELL:+1 555 123 4567\r\nEND:VCARD"
        assertEquals(PhoneQr.Result(ava, "Ava Demo"), PhoneQr.parse(card))
    }

    @Test fun vCard40_telUri_andMeCard() {
        val v4 = "BEGIN:VCARD\nVERSION:4.0\nFN:Sam Demo\nTEL;VALUE=uri;TYPE=cell:tel:+1-555-987-6543\nEND:VCARD"
        assertEquals(PhoneQr.Result(sam, "Sam Demo"), PhoneQr.parse(v4))
        assertEquals(PhoneQr.Result(sam, "Sam Demo"), PhoneQr.parse("MECARD:N:Demo,Sam;TEL:+15559876543;;"))
        assertEquals(PhoneQr.Result(ava, "Ava"), PhoneQr.parse("MECARD:N:Ava;TEL:+1 (555) 123-4567;EMAIL:ava@example.com;;"))
    }

    @Test fun plainE164() {
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("+15551234567"))
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse(" +1 555 123 4567\n"))
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("0015551234567"))
    }

    @Test fun smsCallAndWhatsAppCodes() {
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("SMSTO:+15551234567:Hi Ava"))
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("smsto:+15551234567"))
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("sms:+15551234567?body=hello"))
        assertEquals(PhoneQr.Result(ava, null), PhoneQr.parse("callto:+15551234567"))
        assertEquals(PhoneQr.Result(sam, null), PhoneQr.parse("https://wa.me/15559876543"))
        assertEquals(PhoneQr.Result(sam, null), PhoneQr.parse("https://wa.me/15559876543?text=hi"))
        assertEquals(PhoneQr.Result(sam, null), PhoneQr.parse("https://api.whatsapp.com/send?phone=15559876543&text=hi"))
    }

    @Test fun numbersWithoutCountryCode_areFoundWithName_notSaved() {
        assertNull(PhoneQr.parse("tel:5551234567"))
        assertEquals(PhoneQr.Local("5551234567", null), PhoneQr.localIn("tel:5551234567"))
        assertEquals(PhoneQr.Local("(555) 123-4567", "Ava Demo"),
            PhoneQr.localIn("BEGIN:VCARD\nVERSION:3.0\nFN:Ava Demo\nTEL;TYPE=CELL:(555) 123-4567\nEND:VCARD"))
        assertEquals(PhoneQr.Local("5559876543", "Sam Demo"), PhoneQr.localIn("MECARD:N:Demo,Sam;TEL:5559876543;;"))
        assertEquals(PhoneQr.Local("555-123-4567", null), PhoneQr.localIn("SMSTO:555-123-4567:hi"))
        assertEquals(PhoneQr.Local("0812 3456 7890", null), PhoneQr.localIn("0812 3456 7890"))
    }

    @Test fun nonPhoneCodes_areIgnored() {
        listOf("https://example.com/", "https://wa.me/message/ABCDEF", "hello", "WIFI:S:demo;T:WPA;P:secret;;", "sms:", "SMSTO::hi",
            "https://keyline.tech/c#abc").forEach {
            assertNull(it, PhoneQr.parse(it)); assertNull(it, PhoneQr.localIn(it))
        }
    }

    // ---- country-code suggestion (Android's own number rules, no permission) ----
    @Test fun guess_usesPhoneCountry() {
        assertEquals("+12025550123", guessE164("(202) 555-0123", listOf("us")))
        assertEquals("+12025550123", guessE164("(202) 555-0123", listOf(null, "", "US")))
        assertNull(guessE164("(202) 555-0123", listOf(null, "")))
    }

    // ---- toast + save sheet ----
    @Test fun savedToast() = assertEquals("Saved +1 555 123 4567", phoneSavedToast(ava))

    @Test fun sheet_international_savesAsScanned() {
        var saved: Pair<String, String>? = null
        rule.setContent { KeylineTheme { PhoneQrSaveSheet(PhoneQr.parse("tel:+15551234567")!!, onSave = { n, e -> saved = n to e }, onDismiss = {}) } }
        rule.onNodeWithText("+1 555 123 4567").assertExists()
        rule.onNodeWithTag("kl-phoneqr-name").performTextInput("Ava")
        rule.onNodeWithTag("kl-phoneqr-save").performClick()
        assertEquals("Ava" to ava, saved)
    }

    @Test fun sheet_noCountryCode_prefilledSuggestion_canSave() {
        var saved: Pair<String, String>? = null
        val l = PhoneQr.localIn("MECARD:N:Demo,Sam;TEL:5559876543;;")!!
        rule.setContent { KeylineTheme { PhoneQrSaveSheet(PhoneQr.Result(sam, l.name), onSave = { n, e -> saved = n to e }, onDismiss = {},
            scannedWithoutCountryCode = l.number) } }
        rule.onNodeWithTag("kl-phoneqr-no-cc").assertExists()
        rule.onNodeWithTag("kl-phoneqr-number-edit").assert(hasText(sam))
        rule.onNodeWithTag("kl-phoneqr-save").assertIsEnabled().performClick()
        assertEquals("Sam Demo" to sam, saved)
    }

    @Test fun sheet_noCountryCode_noSuggestion_saveWaitsForPlus() {
        var saved: Pair<String, String>? = null
        rule.setContent { KeylineTheme { PhoneQrSaveSheet(PhoneQr.Result("", "Ava Demo"), onSave = { n, e -> saved = n to e }, onDismiss = {},
            scannedWithoutCountryCode = "555 123 4567") } }
        rule.onNodeWithTag("kl-phoneqr-number-edit").assert(hasText("555 123 4567"))
        rule.onNodeWithTag("kl-phoneqr-save").assertIsNotEnabled()
        rule.onNodeWithTag("kl-phoneqr-number-edit").performTextClearance()
        rule.onNodeWithTag("kl-phoneqr-number-edit").performTextInput("+1 555 123 4567")
        rule.onNodeWithTag("kl-phoneqr-save").assertIsEnabled().performClick()
        assertEquals("Ava Demo" to ava, saved)
    }

    @Test fun savedNumberGoesIntoKeylinesOwnBook() {
        val b = PhoneBook(); b.add("Ava", ava, 1); b.add("Sam", sam, 2)
        val back = PhoneBook.decode(b.encode())
        assertEquals(listOf(ava, sam), back.entries.map { it.e164 })
    }
}

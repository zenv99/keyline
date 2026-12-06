package pc.android

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.phonebook.PhoneEntry

/**
 * KeyLine 2.2.11 (qr-2211): a scanned phone number can be texted and called without a KeyLine number.
 * Message = the phone's text app (ACTION_SENDTO smsto:, no SMS permission, KeyLine sends nothing); Call = the phone's dialer
 * (ACTION_DIAL, no permission). Same two actions on the Saved numbers screen, in the Contacts tab, and on the sheet shown
 * right after a scan is saved. Fictional 555 numbers.
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class PhoneQrActions2211Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ava = PhoneEntry("a", "Ava Demo", "+15551234567", 1)
    private val sam = PhoneEntry("b", "Sam Demo", "+15559876543", 2)

    // ---- intents ----
    @Test fun smsIntent_isSendtoSmsto_withBodyAndNoSend() {
        val i = smsIntent(ava.e164, "hello")
        assertEquals(Intent.ACTION_SENDTO, i.action)
        assertEquals("smsto:+15551234567", i.data.toString())
        assertEquals("hello", i.getStringExtra("sms_body"))
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertNull("no auto-send extra", i.extras?.get("exit_on_sent"))
    }

    @Test fun dialerIntent_isActionDial_notCall() {
        val i = dialerIntent(ava.e164)
        assertEquals(Intent.ACTION_DIAL, i.action)
        assertNotEquals(Intent.ACTION_CALL, i.action)
        assertEquals("tel:%2B15551234567", i.data.toString())
    }

    @Test fun inviteBody_usesOwnLink_elseSite_andIsShort() {
        assertEquals("Chat with me on KeyLine: https://keyline.tech/c#a/s6/abc", inviteSmsBody("https://keyline.tech/c#a/s6/abc"))
        assertEquals("Chat with me on KeyLine: https://keyline.tech", inviteSmsBody(null))
        assertEquals("Chat with me on KeyLine: https://keyline.tech", inviteSmsBody("  "))
        assertTrue(inviteSmsBody(null).length < 60)
        assertFalse(inviteSmsBody(null).contains("simplex", ignoreCase = true))
    }

    @Test fun messageViaSms_and_dialPhoneNumber_startTheRightActivities() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(messageViaSms(app, ava.e164, "hi"))
        val sms = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, sms.action); assertEquals("smsto:+15551234567", sms.data.toString()); assertEquals("hi", sms.getStringExtra("sms_body"))
        assertTrue(dialPhoneNumber(app, sam.e164))
        val dial = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, dial.action); assertEquals("tel:%2B15559876543", dial.data.toString())
        assertNull("nothing else started", shadowOf(app).nextStartedActivity)
    }

    // ---- Saved phone numbers screen ----
    @Test fun savedScreen_message_and_call_work_without_a_keyline_number() {
        var msg: PhoneEntry? = null; var call: PhoneEntry? = null
        rule.setContent { KeylineTheme { SavedNumbersScreen(listOf(ava, sam), onMessage = { msg = it }, onCall = { call = it }, onRemove = {}, onBack = {}) } }
        rule.onAllNodesWithTag("kl-saved-number-message")[0].performClick(); assertEquals(ava, msg)
        rule.onAllNodesWithTag("kl-saved-number-call")[1].performClick(); assertEquals(sam, call)
        rule.onNodeWithText("Get a KeyLine number to call this").assertDoesNotExist()
        rule.onAllNodesWithTag("kl-need-number-sheet").assertCountEquals(0)
    }

    // ---- Contacts tab ----
    @Test fun contactsTab_phoneSection_below_contacts_with_actions() {
        var msg: PhoneEntry? = null; var call: PhoneEntry? = null
        rule.setContent { KeylineTheme { ContactsTab(listOf(ContactUi(1, "Ava Keyline")), "", phoneNumbers = listOf(ava, sam),
            onPhoneMessage = { msg = it }, onPhoneCall = { call = it }) } }
        val contactTop = rule.onNodeWithTag("kl-contact-row").fetchSemanticsNode().boundsInRoot.top
        rule.onNodeWithTag("kl-phone-section").performScrollTo().assertExists()
        rule.onAllNodesWithTag("kl-phone-row").assertCountEquals(2)
        assertTrue("phone section is below KeyLine contacts", rule.onNodeWithTag("kl-phone-section").fetchSemanticsNode().boundsInRoot.top >= contactTop)
        rule.onAllNodesWithTag("kl-phone-message")[0].performClick(); assertEquals(ava, msg)
        rule.onAllNodesWithTag("kl-phone-call")[1].performClick(); assertEquals(sam, call)
        rule.onNodeWithText("Ava Demo").assertExists(); rule.onNodeWithText("+1 555 123 4567").assertExists()
    }

    @Test fun contactsTab_noPhoneSection_whenNothingSaved() {
        rule.setContent { KeylineTheme { ContactsTab(listOf(ContactUi(1, "Ava Keyline")), "") } }
        rule.onAllNodesWithTag("kl-phone-section").assertCountEquals(0)
        rule.onAllNodesWithTag("kl-phone-row").assertCountEquals(0)
    }

    @Test fun contactsTab_phoneNumbers_follow_the_search() {
        rule.setContent { KeylineTheme { ContactsTab(emptyList(), "sam", phoneNumbers = listOf(ava, sam)) } }
        rule.onAllNodesWithTag("kl-phone-row").assertCountEquals(1)
        rule.onNodeWithText("Sam Demo").assertExists(); rule.onNodeWithText("Ava Demo").assertDoesNotExist()
    }

    // ---- sheet right after a scan is saved ----
    @Test fun savedSheet_offers_message_and_call_at_once() {
        var msg = 0; var call = 0; var done = 0
        rule.setContent { KeylineTheme { PhoneSavedSheet("Ava Demo", ava.e164, onMessage = { msg++ }, onCall = { call++ }, onDone = { done++ }) } }
        rule.onNodeWithText("Saved").assertExists()
        rule.onNodeWithTag("kl-phonesaved-number").assert(hasText("+1 555 123 4567"))
        rule.onNodeWithTag("kl-phonesaved-message").performClick()
        rule.onNodeWithTag("kl-phonesaved-call").performClick()
        rule.onNodeWithTag("kl-phonesaved-done").performClick()
        assertEquals(listOf(1, 1, 1), listOf(msg, call, done))
    }

    @Test fun savedSheet_without_a_name_still_works() {
        rule.setContent { KeylineTheme { PhoneSavedSheet("", ava.e164, onMessage = {}, onCall = {}, onDone = {}) } }
        rule.onAllNodesWithTag("kl-phonesaved-name").assertCountEquals(0)
        rule.onNodeWithTag("kl-phonesaved-message").assertExists()
    }

    // ---- wiring (source check, same style as GetANumberHidden20Test) ----
    @Test fun appWiring_noSmsPermission_noAutoCall_noOneTimeInviteInText() {
        val mp = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "pc-android").isDirectory && java.io.File(it, "src/simplex-chat").isDirectory }
        val manifest = java.io.File(mp, "src/simplex-chat/apps/multiplatform/android/src/main/AndroidManifest.xml").readText()
        assertFalse(manifest.contains("SEND_SMS")); assertFalse(manifest.contains("CALL_PHONE")); assertFalse(manifest.contains("READ_SMS"))
        val ui = java.io.File(mp, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        assertTrue(ui.contains("inviteSmsBody(permanentLinkText())"))
        assertFalse(ui.contains("NeedKeylineNumberSheet"))
        val book = java.io.File(mp, "pc-android/src/main/kotlin/pc/android/home/KeylinePhoneBook.kt").readText()
        assertFalse(book.contains("ACTION_CALL,")); assertFalse(book.contains("SmsManager"))
    }
}

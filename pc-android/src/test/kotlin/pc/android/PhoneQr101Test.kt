package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
import pc.android.ui.PcTheme
import pc.identity.SeedWrapper
import pc.phonebook.PhoneBook
import pc.phonebook.PhoneEntry
import pc.phonebook.PhoneQr
import java.io.File

/** Keyline 1.0.1-test: phone-number QR -> save sheet -> Keyline's own number list -> call / "Get a Keyline number" prompt. Fictional data only. */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class PhoneQr101Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val me = MeUi("Maya Demo", "@maya.demo", "+0 1111 2222 3333 4444", null)
    private val scanned = PhoneQr.parse("BEGIN:VCARD\nVERSION:3.0\nFN:Ana Rivera\nTEL;TYPE=CELL:+1 202 555 0100\nEND:VCARD")!!
    private val entries = listOf(PhoneEntry("a", "Ana Rivera", "+12025550100", 1), PhoneEntry("b", "Leo Martin", "+12025550142", 2))

    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun set(content: @Composable () -> Unit) =
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }

    @Test fun s01_scanTab_offersSavedNumbers() {
        var opened = false
        set { KeylineTheme { ProfileQrSheet(me, ProfileSheetTab.SCAN, onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
            onSavedNumbers = { opened = true }) {} } }
        rule.onNodeWithText("Point your camera at someone's KeyLine QR code").assertExists()
        rule.onNodeWithTag("kl-scan-phone-hint").assertDoesNotExist()
        capture("1.0.1-phone-01-scan-tab")
        rule.onNodeWithTag("kl-scan-saved-numbers").performClick(); assertTrue(opened)
    }

    @Test fun s02_scanResult_saveSheet_prefilledName() {
        var saved: String? = null
        set { KeylineTheme { PhoneQrSaveSheet(scanned, onSave = { n, _ -> saved = n }, onDismiss = {}) } }
        rule.onNodeWithText("+1 202 555 0100").assertExists()
        rule.onNodeWithTag("kl-phoneqr-name").assert(hasText("Ana Rivera"))
        capture("1.0.1-phone-02-scan-result-save-sheet")
        rule.onNodeWithTag("kl-phoneqr-save").performClick(); assertEquals("Ana Rivera", saved)
    }

    @Test fun s03_savedEntry_withKeylineNumber_calls() {
        var called: PhoneEntry? = null; var needed = false
        set { KeylineTheme { SavedNumbersScreen(entries, hasKeylineNumber = true, onCall = { called = it }, onNeedNumber = { needed = true }, onRemove = {}, onBack = {}) } }
        capture("1.0.1-phone-03-saved-entries")
        rule.onAllNodesWithTag("kl-saved-number-call")[0].performClick()
        assertEquals("+12025550100", called?.e164); assertFalse(needed)
    }

    @Test fun s04_noKeylineNumber_showsGetNumberPrompt() {
        var needed = false; var called = false; var getNumber = false
        set { KeylineTheme {
            var show by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxSize()) {
                SavedNumbersScreen(entries, hasKeylineNumber = false, onCall = { called = true }, onNeedNumber = { needed = true; show = true }, onRemove = {}, onBack = {})
                if (show) NeedKeylineNumberSheet(onGetNumber = { getNumber = true }, onDismiss = { show = false }, showGetNumber = true) // Keyline 2.0: hidden in the app
            }
        } }
        rule.onAllNodesWithTag("kl-saved-number-call")[0].performClick()
        assertTrue(needed); assertFalse(called)
        rule.onNodeWithText(PHONE_CALL_NEEDS_NUMBER_TITLE).assertExists()
        capture("1.0.1-phone-04-call-needs-keyline-number")
        rule.onNodeWithTag("kl-need-number-get").performClick(); assertTrue(getNumber)
    }

    @Test fun store_isEncryptedAtRest_andRoundTrips() {
        // test wrapper standing in for the Android Keystore AES-GCM key (Robolectric has no AndroidKeyStore)
        val w = object : SeedWrapper {
            override fun wrap(plain: ByteArray) = byteArrayOf(1) + plain.map { (it.toInt() xor 0x5A).toByte() }
            override fun unwrap(wrapped: ByteArray) = wrapped.drop(1).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            override val hardwareBacked = false; override val strongBox = false
        }
        val f = File.createTempFile("pc-phonebook", ".bin")
        val store = PhoneBookStore(f) { w }
        val b = PhoneBook(); b.add("Ana Rivera", "+12025550100", 1); store.save(b)
        val raw = String(f.readBytes(), Charsets.ISO_8859_1)
        assertFalse(raw.contains("12025550100")); assertFalse(raw.contains("Ana"))
        assertEquals(b.entries, store.load().entries)
    }

    @Test fun displayPhone_formats() {
        assertEquals("+1 202 555 0100", displayPhone("+12025550100"))
        assertEquals("+44 770 090 0123", displayPhone("+447700900123"))
        assertEquals("+62 812 345 6789", displayPhone("+628123456789"))
        assertEquals("+7 912 345 6789", displayPhone("+79123456789"))
        assertEquals("+351 912 345 678", displayPhone("+351912345678"))
    }
}

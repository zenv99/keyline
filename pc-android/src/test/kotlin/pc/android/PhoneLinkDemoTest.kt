package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.promo.HouseAdSource
import pc.android.phonelink.promo.PromoSession
import pc.android.ui.PcTheme
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneLinkDemoTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private var exited = 0
    private fun flow(start: List<DemoStep> = listOf(DemoStep.GET_NUMBER), paid: Boolean = false, session: PromoSession = PromoSession(MapPromoPrefs(), "demo")) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            PhoneLinkDemoFlow(onExit = { exited++ }, promoSource = HouseAdSource(null), promoSession = session, start = start, startPaid = paid)
        } } }
    }
    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    @Test fun new_number_flow_end_to_end_with_back_navigation() {
        flow(); capture("demo-01-get-number")
        listOf("kl-demo-paid-to-jmp", "kl-demo-us-ca", "kl-demo-no-911", "kl-demo-personal", "kl-demo-codes").forEach { rule.onNodeWithTag(it).assertExists() }
        tap("kl-demo-new-number"); rule.onNodeWithTag("kl-demo-banner").assertExists(); capture("demo-02-jmp-signup-mock")
        tap("kl-demo-pick-1"); tap("kl-demo-pay-jmp")
        rule.onNodeWithTag("kl-demo-number").assertTextEquals("+1 555-010-0177"); capture("demo-03-number-received")
        // Owner 6:24 PM: texting and calling happen in KeyLine's own UI (all DEMO), no Cheogram handoff.
        rule.onAllNodesWithText("Cheogram", substring = true).assertCountEquals(0)
        tap("kl-demo-text"); rule.onNodeWithTag("kl-demo-banner").assertExists(); capture("demo-04a-keyline-chats")
        rule.onNodeWithText(DemoCopy.SAM).performClick(); rule.onNodeWithTag("kl-demo-banner").assertExists(); capture("demo-04b-keyline-thread")
        rule.onNodeWithTag("kl-demo-send").assertIsNotEnabled()
        rule.onNodeWithTag("kl-demo-composer").performTextInput("See you at 7"); rule.onNodeWithTag("kl-demo-send").performClick()
        rule.onNodeWithText("See you at 7").assertExists(); capture("demo-04c-keyline-thread-sent")
        rule.onNodeWithTag("kl-demo-thread-call").performClick(); rule.onNodeWithTag("kl-demo-banner").assertExists()
        rule.onNodeWithTag("kl-promo-slot").assertDoesNotExist(); capture("demo-05-keyline-call")
        rule.onNodeWithTag("kl-demo-end").performClick(); rule.onNodeWithTag("kl-demo-thread").assertExists()
        rule.onNodeWithTag("kl-demo-thread-back").performClick(); rule.onNodeWithTag("kl-demo-chats").assertExists()
        rule.onNodeWithText("See you at 7").assertExists()                     // chat row preview updated
        back(); rule.onNodeWithTag("kl-demo-received").assertExists()
        tap("kl-demo-upgrade"); rule.onNodeWithTag("kl-pl-checkout").assertExists()
        rule.onNodeWithTag("kl-promo-slot").performScrollTo(); capture("demo-06-upgrade-free-with-banner")
        rule.onNodeWithTag("kl-pl-test-mode", useUnmergedTree = true).assertExists()
        tap("kl-pl-pay"); capture("demo-07-stripe-test-mock")
        tap("kl-demo-stripe-pay")
        rule.onNodeWithTag("kl-pl-receipt").assertExists(); rule.onNodeWithTag("kl-demo-paid-banner").assertExists(); rule.onNodeWithTag("kl-pl-ad-free").assertExists()
        rule.onNodeWithTag("kl-promo-slot").assertDoesNotExist(); capture("demo-08-paid-ad-free")
        back(); rule.onNodeWithTag("kl-demo-received").assertExists()       // Stripe mock is not left on the back stack
        back(); back(); rule.onNodeWithTag("kl-demo-get").assertExists()
        back(); assertEquals(1, exited)
    }

    @Test fun port_in_flow_end_to_end_with_back_navigation() {
        flow(); tap("kl-demo-move"); capture("demo-10-port-temp")
        rule.onNodeWithText(PhoneLinkCopy.MOVE_INTRO).assertExists()
        rule.onNodeWithTag("kl-pl-from-carrier").assertIsSelected()               // same order and default as Move my number
        rule.onNodeWithTag("kl-pl-from-other").performClick()
        tap("kl-demo-port-get-temp"); tap("kl-demo-pay-jmp")
        rule.onNodeWithTag("kl-demo-port-keep").assertExists()
        rule.onNodeWithText(PhoneLinkCopy.MOVE_OTHER).performScrollTo().assertExists(); capture("demo-11-port-keep")
        tap("kl-demo-port-next"); capture("demo-12-port-lnp")
        rule.onNodeWithTag("kl-demo-field-pin").performScrollTo().performClick(); capture("demo-12b-port-lnp-keyboard")
        rule.onNodeWithTag("kl-demo-field-pin").performTextClearance()
        rule.onNodeWithTag("kl-demo-send-lnp").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("kl-demo-field-pin").performTextInput("0000")
        tap("kl-demo-send-lnp"); rule.onNodeWithText(PhoneLinkCopy.MOVE_TIME).assertExists(); capture("demo-13-port-wait")
        tap("kl-demo-show-done"); rule.onNodeWithTag("kl-demo-moved-number").assertTextEquals("+1 555-010-0123"); capture("demo-14-port-done")
        back(); back(); back(); back(); rule.onNodeWithTag("kl-demo-port-temp").assertExists()
        back(); rule.onNodeWithTag("kl-demo-get").assertExists()
    }

    @Test fun header_back_buttons_work() {
        flow(listOf(DemoStep.GET_NUMBER, DemoStep.RECEIVED))
        rule.onNodeWithTag("kl-demo-received-back").performClick(); rule.onNodeWithTag("kl-demo-get").assertExists()
        rule.onNodeWithTag("kl-demo-get-back").performClick(); assertEquals(1, exited)
    }

    @Test fun demo_screens_are_labelled_and_use_only_fictional_data() {
        val all = listOf(DemoCopy.NEW_NUMBERS.joinToString(), DemoCopy.SAM_NUMBER, DemoCopy.OLD_NUMBER)
        all.joinToString().split(", ").forEach { assertTrue(it, it.startsWith("+1 555-01")) }
        listOf(DemoCopy.BANNER_PAID, DemoCopy.BANNER_JMP, DemoCopy.BANNER_CHATS, DemoCopy.BANNER_CHAT, DemoCopy.BANNER_CALL, DemoCopy.BANNER_LNP, DemoCopy.BANNER_STRIPE, DemoCopy.TEXT_SUB, DemoCopy.CALL_SUB, DemoCopy.RECEIVED_DEMO)
            .forEach { assertTrue(it, it.startsWith("DEMO")) }
        assertFalse(Regex("works (for|with) (bank|2fa|verification)", RegexOption.IGNORE_CASE).containsMatchIn(DemoCopy.CODES))
        assertTrue(DemoCopy.PAID_TO_JMP.contains("not collected or kept by Archon"))
    }

    @Test fun demo_never_opens_a_provider_site() {
        // The demo hands JMP and Stripe links to in-app DEMO mocks; the source has no browser call.
        val src = File("src/phonelink/demo/kotlin/pc/android/phonelink/PhoneLinkDemoFlow.kt").readText()
        assertFalse(src.contains("openInSystemBrowser") || src.contains("Intent(") || src.contains("rememberBrowser"))
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("keyline.phonelinkDemo is for test builds only"))
    }
}

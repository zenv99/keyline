package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.phonelink.*
import pc.android.phonelink.jmp.JmpTel
import pc.android.ui.PcTheme
import java.io.File

/** KeyLine 2.2.18 renders (Robolectric, not a phone): My Number tab + badges, Done, short upgrade page, Details, pick a number. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class MyNumber2218RenderBase(private val w: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val noop = LinkOpener { }
    private fun show(body: @Composable () -> Unit) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme { body() } } }
    }
    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {
            val cv = android.graphics.Canvas(bmp); v.draw(cv)
            // Dialogs live in their own windows: draw them on top, centred, over a dim layer.
            val roots = runCatching { val g = Class.forName("android.view.WindowManagerGlobal"); val inst = g.getMethod("getInstance").invoke(null)
                val f = g.getDeclaredField("mViews"); f.isAccessible = true; @Suppress("UNCHECKED_CAST") (f.get(inst) as List<android.view.View>) }.getOrDefault(emptyList())
            roots.filter { it !== v && it.width > 0 }.forEach { d ->
                cv.drawColor(0x99000000.toInt())
                cv.save(); cv.translate((v.width - d.width) / 2f, (v.height - d.height) / 2f); d.draw(cv); cv.restore()
            }
        }
        File(out, "2218-$w-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val sample = listOf(
        JmpTel("+15715125647", "(571) 512-5647", "Fairfax, VA"), JmpTel("+15715125648", "(571) 512-5648", "Fairfax, VA"),
        JmpTel("+15715125649", "(571) 512-5649", "Fairfax, VA"), JmpTel("+15715694331", "(571) 569-4331", "Manassas, VA"),
        JmpTel("+15715722887", "(571) 572-2887", "Occoquan, VA"), JmpTel("+15715776176", "(571) 577-6176", "Ashburn, VA"))

    @Test fun r1_home_bottom_bar() {
        show {
            var tab by remember { mutableStateOf(HomeTab.CHATS) }; var q by remember { mutableStateOf("") }
            KeylineHomeScreen(KeylineSamples.me, tab, { tab = it }, q, { q = it }, onProfile = {}, onNewAction = {}, unreadChats = 3, missedCalls = 1,
                chats = { query -> ChatRowsList(KeylineSamples.chats, query, {}, onSearchAction = {}) },
                calls = { query -> CallsTab(KeylineSamples.calls, KeylineSamples.contacts, query) { _, _ -> } },
                numbers = { NumbersTab() }, contacts = { query -> ContactsTab(KeylineSamples.contacts, query) }, settings = {},
                showGetANumber = false, showMyNumber = true, myNumberUnread = 2)
        }
        rule.onNodeWithTag("kl-tab-my-number").assertExists()
        capture("1-home-my-number-tab")
    }
    @Test fun r2_done() {
        show { JmpDoneScreen("(571) 512-5647") {} }
        rule.onNodeWithTag("kl-done-ready").assertExists(); rule.onNodeWithTag("kl-done-button").assertExists()
        capture("2-done")
    }
    @Test fun r3_upgrade_short() {
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop) }
        rule.onNodeWithTag("kl-pl-jmp-once-text").assertTextEquals(PhoneLinkCopy.JMP_ONE_LINE)
        capture("3-upgrade-top")
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo(); capture("3b-upgrade-bottom")
    }
    @Test fun r4_details() {
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop) }
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-details").assertExists()
        capture("4-details-top")
        rule.onNodeWithTag("kl-pl-terms").performScrollTo(); capture("4b-details-bottom")
    }
    @Test fun r5_pick_number() {
        show { JmpPickNumberScreen(search = { sample }, onPick = {}, onBring = {}, onBack = {}, opener = noop, initialQuery = "571") }
        rule.mainClock.advanceTimeBy(2000); rule.waitForIdle()
        rule.onNodeWithTag("kl-pick-tel-+15715125647").assertExists()
        capture("5-pick-number")
    }
    @Test fun r6_pick_empty() {
        show { JmpPickNumberScreen(search = { sample }, onPick = {}, onBring = {}, onBack = {}, opener = noop) }
        rule.onNodeWithTag("kl-pick-chip-212").assertExists()
        capture("6-pick-start")
    }
    @Test fun r8_texts_choose_contact() {
        val now = System.currentTimeMillis()
        val texts = listOf(pc.android.phonelink.jmp.JmpText("1", "+15715125647", false, "See you at 8", now - 60_000, pc.android.phonelink.jmp.JmpText.State.RECEIVED),
            pc.android.phonelink.jmp.JmpText("2", "+12125550100", true, "Thanks!", now - 3_600_000, pc.android.phonelink.jmp.JmpText.State.SENT))
        show { CompositionLocalProvider(LocalContactNames provides mapOf("5715125647" to "Maya Chen")) {
            JmpTextsScreen(texts, pc.android.phonelink.jmp.JmpClient.Status.ONLINE, {}, {}, onCall = {}, chooseContact = { fill -> ChooseContactRow(onNumber = fill) })
        } }
        rule.onNodeWithTag("kl-contacts-choose").assertExists(); rule.onNodeWithText("Maya Chen").assertExists()
        capture("8-texts-choose-contact")
    }
    @Test fun r9_contacts_explainer() {
        show { JmpTextsScreen(emptyList(), pc.android.phonelink.jmp.JmpClient.Status.ONLINE, {}, {}, onCall = {},
            chooseContact = { fill -> ChooseContactRow(onNumber = fill, explainerOpenInitially = true) }) }
        rule.onNodeWithTag("kl-contacts-explainer-text").assertExists()
        capture("9-contacts-explainer")
    }
    @Test fun r7_confirm() {
        show { JmpConfirmNumberScreen(sample[0], working = false, error = null, onContinue = {}, onBack = {}, opener = noop) }
        rule.onNodeWithTag("kl-jmp-consent").assertExists()
        capture("7-confirm")
    }
}

@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class MyNumber2218Render320 : MyNumber2218RenderBase("w320")
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class MyNumber2218Render360 : MyNumber2218RenderBase("w360")

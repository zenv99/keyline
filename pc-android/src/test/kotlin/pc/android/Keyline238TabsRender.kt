package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme
import java.io.File

/**
 * 2.2.38 renders of the tabbed Phone Link page (Robolectric, not a phone). Calls, Texts and Setup in three states (no number yet,
 * set up, set up but offline) plus two lines. One PNG each when PC_SCREENSHOT_DIR is set. Made-up contacts, 555 numbers.
 * KeyLine's own home uses one dark colour set; the "light" runs show the same page on a device in light mode.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Keyline238TabsRenderBase(private val tag: String, private val night: Boolean, private val font: Float) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L), now, pc.license.PremiumLicense.publicKeyOf(seed))

    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        assertTrue(v.width > 0 && v.height > 0)
        if (out == null) return
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "tabs-" + name + "-" + tag + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun page(state: String, tab: PhoneTab) {
        val none = state == "nonumber"
        val offline = state == "offline"
        val status = when { none -> JmpClient.Status.SIGNED_OUT; offline -> JmpClient.Status.OFFLINE; else -> JmpClient.Status.ONLINE }
        val chips = when { none -> emptyList(); state == "twolines" -> TabsFixture.twoLines; else -> TabsFixture.oneLine }
        val setupLines = if (none) emptyList() else listOf(TabsFixture.lineUi(status)) + (if (state == "twolines") listOf(JmpLineUi("l2", "(555) 010-0102", "", JmpClient.Status.ONLINE, unread = 2, onOpen = {}, onMenu = {}, onSignOut = {}, onSettings = {})) else emptyList())
        rule.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font)) {
                PcTheme(dark = night, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                    CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
                        var cur by remember { mutableStateOf(tab) }
                        PhoneLinkTabsScreen(
                            cur, { cur = it }, {}, status, chips, {}, if (none) null else chips.firstOrNull { it.selected }?.label, none, {},
                            if (none) emptyList() else TabsFixture.texts, TabsFixture.marks, if (none) emptyList() else TabsFixture.calls,
                            if (none) 0 else 1, if (none) 0 else if (state == "twolines") 3 else 1, {}, {}, {}, null,
                            setup = { JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener { }, onGetNumber = {}, lines = setupLines, onAddNumber = {}, onRefer = if (none) null else ({}),
                                jmp = JmpStepUi(status, null, { _, _ -> }, {}, {}, {}), embedded = true) },
                        )
                    }
                } } }
            }
        }
        capture(state + "-" + tab.name.lowercase())
    }

    @Test fun nonumber_calls() = page("nonumber", PhoneTab.CALLS)
    @Test fun nonumber_texts() = page("nonumber", PhoneTab.TEXTS)
    @Test fun nonumber_setup() = page("nonumber", PhoneTab.SETUP)
    @Test fun setup_calls() = page("setup", PhoneTab.CALLS)
    @Test fun setup_texts() = page("setup", PhoneTab.TEXTS)
    @Test fun setup_setup() = page("setup", PhoneTab.SETUP)
    @Test fun offline_calls() = page("offline", PhoneTab.CALLS)
    @Test fun offline_texts() = page("offline", PhoneTab.TEXTS)
    @Test fun offline_setup() = page("offline", PhoneTab.SETUP)
    @Test fun twolines_calls() = page("twolines", PhoneTab.CALLS)
    @Test fun twolines_texts() = page("twolines", PhoneTab.TEXTS)
}

@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class Keyline238TabsRenderDark : Keyline238TabsRenderBase("dark", true, 1.0f)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-notnight-xxhdpi") class Keyline238TabsRenderLight : Keyline238TabsRenderBase("light", false, 1.0f)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class Keyline238TabsRenderNarrowLargeDark : Keyline238TabsRenderBase("dark-320-large", true, 1.5f)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-notnight-xhdpi") class Keyline238TabsRenderNarrowLargeLight : Keyline238TabsRenderBase("light-320-large", false, 1.5f)

/** Refer card at 320dp with a large font (the longer line must wrap inside the card). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi")
class Keyline238ReferRender {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private fun go(name: String, font: Float) {
        rule.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font)) {
                PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                    Column(Modifier.padding(16.dp)) { ReferFriendCard(listOf("ABC123")) }
                } } }
            }
        }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        if (out == null) return
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "refer-" + name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun refer_320_normal() = go("320-normal", 1.0f)
    @Test fun refer_320_large() = go("320-large", 1.5f)
    @Test fun refer_320_largest() = go("320-largest", 2.0f)
}

/** The card-charges line on the two JMP card places, and the old (2.2.36-style) page for the before/after picture. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class Keyline238CardAndBeforeRender {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L), now, pc.license.PremiumLicense.publicKeyOf(seed))
    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        if (out == null) return
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val noop = LinkOpener { }
    private val tel = JmpTel("+15555550142", "(555) 555-0142", "Example, ST")
    @Composable private fun signup(step: CommandStep) = GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {}, run = { _, _, _ -> error("preview") },
        savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, previewStep = step)

    @Test fun card_pay_step() {
        val step = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
            listOf(CmdNote("info", "Pay by credit card, save, then next here to continue: https://pay.jmp.chat/example/credit_cards?amount=15")),
            setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme { signup(step) } } } }
        capture("card-pay-step")
    }

    @Test fun card_choice_step() {
        val step = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
            DataForm("form", "Activate JMP", listOf("To activate your account, deposit $15.00 to your balance."),
                listOf(FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"),
                    FormOption("Bitcoin", "bitcoin"), FormOption("Mail or Interac e-Transfer", "mail"))))),
            emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme { signup(step) } } } }
        capture("card-choice-step")
    }

    /** The page as 2.2.36 showed it: one long page, no tabs. */
    @Test fun before_old_page() {
        val status = JmpClient.Status.ONLINE
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener { }, onGetNumber = {}, lines = listOf(TabsFixture.lineUi(status)), onAddNumber = {}, onRefer = {},
                    jmp = JmpStepUi(status, null, { _, _ -> }, {}, {}, {}))
            }
        } } } }
        capture("before-old-page")
    }
}

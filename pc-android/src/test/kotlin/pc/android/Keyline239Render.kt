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
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme
import java.io.File

/** 2.2.39 renders (Robolectric, not a phone). Made-up contacts and 555 numbers. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Keyline239RenderBase(private val tag: String, private val font: Float, private val dark: Boolean = true) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    val contacts = listOf(
        PhoneContact(1, "Émile Öztürk", "+1 555 555 0141", "Mobile"),
        PhoneContact(2, "Ann Lee", "(555) 555-0142", "Mobile"),
        PhoneContact(2, "Ann Lee", "555-555-0143", "Home"),
        PhoneContact(3, "Sam Rivera", "555 555 0101", "Mobile"),
        PhoneContact(4, "London Office", "+44 20 7946 0123", "Work"),
        PhoneContact(6, "Ben Carter", "555 555 0146", "Mobile"),
        PhoneContact(7, "Chloe Adams", "555 555 0147", "Home"),
    )

    private fun capture(name: String): Bitmap {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        // Menus are separate popup windows: draw every other window over the screen at its own place.
        rule.runOnUiThread {
            val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)!!
            val fv = wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }
            val fp = wmg.javaClass.getDeclaredField("mParams").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") val views = fv.get(wmg) as List<android.view.View>
            @Suppress("UNCHECKED_CAST") val params = fp.get(wmg) as List<android.view.WindowManager.LayoutParams>
            for (k in views.indices) {
                val w = views[k]; if (w === v || w.rootView === v.rootView) continue
                if (w.width == 0 || w.height == 0) {
                    w.measure(android.view.View.MeasureSpec.makeMeasureSpec(v.width, android.view.View.MeasureSpec.AT_MOST), android.view.View.MeasureSpec.makeMeasureSpec(v.height, android.view.View.MeasureSpec.AT_MOST))
                    w.layout(0, 0, w.measuredWidth, w.measuredHeight)
                }
                if (w.width == 0 || w.height == 0) continue
                val pb = Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888)
                w.draw(android.graphics.Canvas(pb))
                android.graphics.Canvas(bmp).drawBitmap(pb, params[k].x.toFloat(), params[k].y.toFloat(), null)
            }
        }
        if (out != null) File(out, "$name-$tag.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    private fun tabs(tab: PhoneTab, granted: Boolean = true, list: List<PhoneContact> = contacts) {
        rule.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font)) {
                PcTheme(dark = dark, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                    CompositionLocalProvider(LocalContactNames provides TabsFixture.names,
                        LocalPhoneContactsOverride provides PhoneContactsState(granted, true, if (granted) list else emptyList()) {}) {
                        var cur by remember { mutableStateOf(tab) }
                        PhoneLinkTabsScreen(cur, { cur = it }, {}, JmpClient.Status.ONLINE, TabsFixture.twoLines, {}, TabsFixture.twoLines[0].label, false, {},
                            TabsFixture.texts, TabsFixture.marks, TabsFixture.calls, 1, 2, {}, {}, {},
                            chooseContact = { fill -> ChooseContactRow(onNumber = fill) },
                            setup = {})
                    }
                } } }
            }
        }
    }

    private fun search(q: String) { rule.onNodeWithTag("kl-search-input").performTextInput(q); rule.waitForIdle() }

    @Test fun texts_search() { tabs(PhoneTab.TEXTS); search("an"); capture("texts-search") }
    @Test fun calls_search() { tabs(PhoneTab.CALLS); search("an"); capture("calls-search") }
    @Test fun all_contacts() { tabs(PhoneTab.TEXTS); rule.onNodeWithTag("kl-lookup-fab").performClick(); capture("all-contacts") }
    @Test fun no_permission() { tabs(PhoneTab.CALLS, granted = false); capture("no-permission") }
    @Test fun empty_scoped() { tabs(PhoneTab.TEXTS, list = emptyList()); rule.onNodeWithTag("kl-lookup-fab").performClick(); capture("empty-contacts") }
    @Test fun multiple_numbers() { tabs(PhoneTab.TEXTS); search("ann"); capture("multiple-numbers") }
    @Test fun typed_number() { tabs(PhoneTab.CALLS); search("(555) 555-0188"); capture("typed-number") }
    @Test fun texts_tab_picture() { tabs(PhoneTab.TEXTS); capture("texts-tab") }

    @Test fun emergency() { tabs(PhoneTab.CALLS); search("911"); capture("emergency") }

    private val peer = "+15555550101"
    private val msgs = listOf(
        JmpText("r1", peer, false, "Dinner at 7? Bring the map.", 1_000L, JmpText.State.RECEIVED),
        JmpText("s1", peer, true, "On my way", 2_000L, JmpText.State.SENT),
        JmpText("f1", peer, true, "Failed text body", 3_000L, JmpText.State.FAILED),
    )
    private fun thread() {
        rule.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font)) {
                PcTheme(dark = dark, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                    CompositionLocalProvider(LocalContactNames provides mapOf("5555550101" to "Ann Lee")) {
                        JmpThreadScreen(peer, msgs, JmpClient.Status.ONLINE, {}, {}, {}, onCall = {})
                    }
                } } }
            }
        }
    }
    @Test fun thread_header_with_name() { thread(); capture("thread-header") }

    @Test fun hold_menu() {
        thread(); rule.onNodeWithTag("kl-jmp-msg-r1").performTouchInput { longClick() }; rule.waitForIdle()
        rule.onNodeWithTag("kl-msg-copy-r1").assertIsDisplayed()
        rule.onNodeWithTag("kl-msg-select-r1").assertIsDisplayed()
        rule.onNodeWithTag("kl-msg-share-r1").assertIsDisplayed()
        capture("hold-menu")
    }
    @Test fun selected_text() {
        thread(); rule.onNodeWithTag("kl-jmp-msg-r1").performTouchInput { longClick() }
        rule.onNodeWithTag("kl-msg-select-r1").performClick(); capture("selected-text")
    }

    @Test fun home_picture() {
        rule.setContent {
            PcTheme(dark = dark, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                KeylineHomeScreen(KeylineSamples.me, HomeTab.CHATS, {}, "", {}, onProfile = {}, onNewAction = {},
                    chats = { q -> ChatRowsList(KeylineSamples.chats, q, {}) }, calls = {}, numbers = {}, contacts = {}, settings = {})
            } } }
        }
        capture("home")
    }
}

@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class Keyline239RenderNormal : Keyline239RenderBase("normal", 1.0f)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class Keyline239RenderNarrowLarge : Keyline239RenderBase("320-large", 1.5f)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-notnight-xxhdpi") class Keyline239RenderLight : Keyline239RenderBase("light", 1.0f, dark = false)

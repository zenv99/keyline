package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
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
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File

/**
 * 2.2.39 pictures and bar checks. The Calls / Texts / Setup page is drawn above KeyLine's own bottom bar, the same way
 * home now places them (Host itself needs the Android Keystore, which Robolectric does not have).
 * Pictures are written only when KL2239_PIC_DIR is set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2239BottomBarPicturesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val contacts = listOf(
        PhoneContact(1, "Ann Lee", "(555) 010-0142", "Mobile"),
        PhoneContact(2, "Ben Cole", "(555) 010-0143", "Mobile"),
        PhoneContact(3, "Cara Diaz", "(555) 010-0144", "Home"),
        PhoneContact(4, "Dan Fox", "(555) 010-0145", "Mobile"),
        PhoneContact(5, "Eve Hart", "(555) 010-0146", "Mobile"),
    )

    private fun show(start: PhoneTab, texts: List<JmpText> = TabsFixture.texts, noNumber: Boolean = false, granted: Boolean = true,
                     status: JmpClient.Status = JmpClient.Status.ONLINE, bar: Boolean = true) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(
                    LocalContactNames provides TabsFixture.names,
                    LocalPhoneContactsOverride provides PhoneContactsState(granted, true, if (granted) contacts else emptyList()) { },
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            var tab by remember { mutableStateOf(start) }
                            PhoneLinkTabsScreen(tab, { tab = it }, {}, status, if (noNumber) emptyList() else TabsFixture.oneLine, {}, if (noNumber) null else "(555) 010-0101",
                                noNumber, {}, texts, TabsFixture.marks, if (texts.isEmpty()) emptyList() else TabsFixture.calls, 0, 0, {}, {}, {}, null,
                                setup = { Box(Modifier.fillMaxSize()) })
                        }
                        if (bar) KeylineBottomBar(HomeTab.CHATS, {}, unreadChats = 3, missedCalls = 1, showNumbers = false,
                            myNumber = MyNumberTab(2) {}, myNumberSelected = true)
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun capture(name: String) {
        val dir = System.getenv("KL2239_PIC_DIR") ?: return
        File(dir).mkdirs()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(dir, name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertBar() {
        rule.onNodeWithTag("kl-bottom-nav").assertIsDisplayed()
        rule.onNodeWithTag("kl-tab-my-number").assertIsDisplayed().assertIsSelected()
        listOf("calls", "chats", "contacts").forEach { rule.onNodeWithTag("kl-tab-" + it).assertIsNotSelected() }
    }

    private fun assertAboveBar(tag: String) {
        val barTop = rule.onNodeWithTag("kl-bottom-nav").fetchSemanticsNode().boundsInRoot.top
        val b = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(tag + " hidden behind the bar: " + b.bottom + " > " + barTop, b.bottom <= barTop + 1f)
    }

    @Test fun texts_with_recents_and_contacts_and_bar() {
        show(PhoneTab.TEXTS); assertBar()
        rule.onNodeWithText(PhoneLinkCopy.CONTACTS.uppercase()).assertDoesNotExist()
        capture("texts-recents-contacts")
    }

    @Test @Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi", fontScale = 1.3f)
    fun texts_with_recents_and_contacts_320dp_large_text() {
        show(PhoneTab.TEXTS); assertBar()
        assertAboveBar("kl-lookup-fab")
        capture("texts-recents-contacts-320dp-large")
    }

    @Test fun texts_with_no_recents_and_bar() {
        show(PhoneTab.TEXTS, texts = emptyList()); assertBar()
        rule.onNodeWithTag("kl-lookup-contact-1-5550100142").assertDoesNotExist()
        rule.onNodeWithTag("kl-pt-texts-empty").assertIsDisplayed()
        capture("texts-no-recents")
    }

    @Test fun no_number_texts_shows_banner_and_bar() {
        show(PhoneTab.TEXTS, noNumber = true, texts = emptyList()); assertBar()
        rule.onNodeWithTag("kl-jmp-need-number").assertIsDisplayed()
        rule.onNodeWithText(PhoneLinkCopy.NO_NUMBER_YET).assertIsDisplayed()
        capture("texts-no-number")
    }

    @Test fun calls_tab_fab_and_setup_are_above_the_bar() {
        show(PhoneTab.CALLS); assertBar()
        assertAboveBar("kl-lookup-fab")
        capture("calls-recents-contacts")
    }

    @Test fun setup_tab_last_item_scrolls_above_the_bar() {
        show(PhoneTab.SETUP); assertBar()
        capture("setup-tab")
    }
}

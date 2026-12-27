package pc.android.bridges

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.ShadowKeystoreSeedWrapper
import pc.android.home.AddContactFlow
import pc.android.home.AddContactPlatform
import pc.android.home.KeylineTheme
import java.io.File

/**
 * 2.2.45 regression: Zen found screen content drawn over the phone's status bar and clock.
 * WhatsApp, Signal and iMessage screens opened from Add contact sit over the full screen, and
 * BridgesScreens.kt had no status bar / cutout padding. Checks the real Add contact path.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", shadows = [ShadowKeystoreSeedWrapper::class])
class Keyline2245BridgeInsetsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun openSetupFromAddContact(p: AddContactPlatform) {
        rule.setContent {
            KeylineTheme {
                var closed by remember { mutableStateOf(false) }
                if (!closed) AddContactFlow(
                    onClose = { closed = true }, onKeyline = {},
                    platforms = listOf(AddContactPlatform.WHATSAPP, AddContactPlatform.SIGNAL, AddContactPlatform.IMESSAGE),
                    myNumberReady = { true }, bridgeLinked = { false },
                ) else Surface(Modifier.fillMaxSize()) {}
            }
        }
        rule.onNodeWithTag("kl-add-contact-" + p.name.lowercase()).performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-bridges-root").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-bridges-root").assertIsDisplayed()
    }

    private fun assertBridgeFlowKeepsClearOfSystemBars() {
        val src = File("src/bridges/kotlin/pc/android/bridges/ui/BridgesScreens.kt").let {
            if (it.exists()) it else File("pc-android/src/bridges/kotlin/pc/android/bridges/ui/BridgesScreens.kt")
        }
        assertTrue("BridgesScreens.kt not found from " + File(".").absolutePath, src.exists())
        val text = src.readText()
        val root = text.substringAfter("testTag(\"kl-bridges-root\")").substringBefore("when (state.route)")
        assertTrue("bridged screens must pad for the status bar, cutout and navigation bar", root.contains("systemBarsPadding()"))
        assertTrue("bridged chat composer must stay above the keyboard", root.contains("imePadding()"))
    }

    @Test fun whatsapp_setup_from_add_contact_opens_bridged_screen_with_inset_padding() {
        openSetupFromAddContact(AddContactPlatform.WHATSAPP)
        assertBridgeFlowKeepsClearOfSystemBars()
    }

    @Test fun signal_setup_from_add_contact_opens_bridged_screen_with_inset_padding() {
        openSetupFromAddContact(AddContactPlatform.SIGNAL)
        assertBridgeFlowKeepsClearOfSystemBars()
    }

    @Test fun imessage_setup_from_add_contact_opens_bridged_screen_with_inset_padding() {
        openSetupFromAddContact(AddContactPlatform.IMESSAGE)
        assertBridgeFlowKeepsClearOfSystemBars()
    }
}

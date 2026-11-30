package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

/** KeyLine 2.2: Profile & QR has a One-time / Forever switch above the QR code. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineQrToggle22Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val oneTime = "https://keyline.tech/i#one-time-sample"
    private val forever = "https://keyline.tech/a#forever-sample"

    @Test fun one_time_is_the_default_and_forever_shows_the_permanent_link() {
        val copied = mutableListOf<Pair<String, String>>()
        var foreverLink by mutableStateOf<String?>(null)
        var turnedOn = 0
        rule.setContent { KeylineTheme { ProfileQrSheet(KeylineSamples.me.copy(link = oneTime), onCopy = { l, v -> copied += l to v }, onShare = {},
            onCreateLink = {}, onClose = {}, foreverLink = foreverLink, onTurnOnForever = { turnedOn++; foreverLink = forever }) { } } }
        rule.onNodeWithTag("kl-link-kind").assertExists()
        rule.onNodeWithTag("kl-onetime-hint").assertExists()
        rule.onNodeWithTag("kl-link-forever").performClick()
        rule.onNodeWithTag("kl-onetime-hint").assertDoesNotExist()
        rule.onNodeWithTag("kl-turn-on-forever").performScrollTo().performClick()
        assertEquals(1, turnedOn)
        rule.onNodeWithTag("kl-forever-hint").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-copy-forever").performScrollTo().performClick()
        assertEquals("Permanent contact link" to forever, copied.last())
        rule.onNodeWithTag("kl-link-onetime").performScrollTo().performClick()
        rule.onNodeWithTag("kl-onetime-hint").performScrollTo().assertExists()
    }

    @Test fun no_switch_when_the_app_doesnt_offer_it() {
        rule.setContent { KeylineTheme { ProfileQrSheet(KeylineSamples.me.copy(link = oneTime), onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {}) { } } }
        rule.onNodeWithTag("kl-link-kind").assertDoesNotExist()
        rule.onNodeWithTag("kl-onetime-hint").assertExists()
    }

    @Test fun initial_forever_opens_permanent_option() {
        rule.setContent { KeylineTheme { ProfileQrSheet(KeylineSamples.me.copy(link = oneTime), onCopy = { _, _ -> }, onShare = {},
            onCreateLink = {}, onClose = {}, foreverLink = forever, onTurnOnForever = {}, initialForever = true) { } } }
        rule.onNodeWithTag("kl-forever-hint").assertExists()
        rule.onNodeWithTag("kl-onetime-hint").assertDoesNotExist()
    }

}

package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.EXTRA_TOR_SUB
import pc.android.home.EXTRA_TOR_TITLE
import pc.android.home.HideIpCopy
import pc.android.home.HideIpRelayState
import pc.android.home.HideIpVpnPromptContent
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions
import pc.android.home.SettingsUi

/**
 * hide-my-IP: relay toggle in Network under Extra security: Tor, off by default, one-time VPN prompt,
 * Legal-final copy, and the affiliate plug hidden while SHOW_VPN_PLUG is false.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineHideIp226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val version = "KeyLine 2.2.6"
    private fun ui(relay: Boolean = false) = KeylineSamples.settings.copy(version = version, hideIpRelay = relay)

    @Test fun relay_is_off_by_default_and_prompt_shows_once() {
        val s = HideIpRelayState()
        assertFalse(s.relayOn)
        assertFalse(s.promptShown)
        assertTrue(s.shouldShow())
        assertFalse("call gate skips while Tor is on", s.shouldShow(torOn = true))

        s.acceptUseVpn()
        assertFalse("VPN-yes leaves relay off", s.relayOn)
        assertTrue(s.promptShown)
        assertFalse("never shows again after VPN-yes", s.shouldShow())

        val on = HideIpRelayState()
        on.acceptTurnOnRelay()
        assertTrue(on.relayOn)
        assertTrue(on.promptShown)
        assertFalse("never shows again after turning relay on", on.shouldShow())

        val already = HideIpRelayState(relayOn = true)
        assertFalse("no prompt when relay is already on", already.shouldShow())
    }

    @Test fun copy_is_exact_and_avoids_forbidden_words() {
        assertEquals("I don't have a VPN, turn on relay to protect my IP.", HideIpCopy.TOGGLE_LABEL)
        assertEquals("Calls go through a relay, so the person you call shouldn't see your IP. The relay operator still can.", HideIpCopy.TOGGLE_SUBTITLE)
        assertEquals("We recommend keeping a VPN on at all times.", HideIpCopy.VPN_RECOMMEND)
        assertEquals("Do you use a VPN?", HideIpCopy.PROMPT_TITLE)
        assertEquals(
            "If not, turn on relay so the person you call shouldn't see your IP. The relay operator still can, and calls may be a little slower. You can change this in Settings.",
            HideIpCopy.PROMPT_BODY,
        )
        assertEquals("Turn on relay", HideIpCopy.PROMPT_PRIMARY)
        assertEquals("I use a VPN", HideIpCopy.PROMPT_SECONDARY)
        assertEquals("Support KeyLine, get your VPN here from our affiliate.", HideIpCopy.VPN_PLUG_TEXT)
        assertFalse(HideIpCopy.SHOW_VPN_PLUG)
        val all = listOf(
            HideIpCopy.TOGGLE_LABEL, HideIpCopy.TOGGLE_SUBTITLE, HideIpCopy.VPN_RECOMMEND,
            HideIpCopy.PROMPT_TITLE, HideIpCopy.PROMPT_BODY, HideIpCopy.PROMPT_PRIMARY,
            HideIpCopy.PROMPT_SECONDARY, HideIpCopy.VPN_PLUG_TEXT,
        ).joinToString(" ").lowercase()
        for (w in listOf("anonymous", "untraceable", "invisible")) {
            assertFalse("$w must not appear in hide-IP copy", all.contains(w))
        }
    }

    @Test fun settings_order_toggle_persists_and_plug_is_hidden() {
        val store = HideIpRelayState()
        rule.setContent {
            KeylineTheme {
                var relay by remember { mutableStateOf(store.relayOn) }
                KeylineSettingsTab(
                    ui(relay),
                    SettingsActions(onHideIpRelay = { on -> store.setRelay(on); relay = on }),
                )
            }
        }
        rule.onNodeWithTag("kl-settings-tab").assertExists()
        rule.onNodeWithTag("kl-set-profile").assertExists()
        rule.onNodeWithTag("kl-hide-ip-header").assertDoesNotExist() // old standalone card is gone
        rule.onNodeWithText(HideIpCopy.TOGGLE_LABEL).assertExists()
        rule.onNodeWithText(HideIpCopy.TOGGLE_SUBTITLE).assertExists()
        rule.onNodeWithText(HideIpCopy.VPN_RECOMMEND).assertExists()
        rule.onNodeWithTag(HideIpCopy.RELAY_ROW_TAG).assertIsOff()
        rule.onNodeWithTag(HideIpCopy.PLUG_TAG).assertDoesNotExist()
        rule.onNodeWithText(HideIpCopy.VPN_PLUG_TEXT).assertDoesNotExist()

        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        val iProfile = tree.indexOf(KeylineSamples.settings.displayName)
        val iPrivacy = tree.indexOf("PRIVACY & SECURITY")
        val iNetwork = tree.indexOf("NETWORK")
        val iTor = tree.indexOf(EXTRA_TOR_TITLE)
        val iLabel = tree.indexOf(HideIpCopy.TOGGLE_LABEL)
        val iSub = tree.indexOf(HideIpCopy.TOGGLE_SUBTITLE)
        val iRec = tree.indexOf(HideIpCopy.VPN_RECOMMEND)
        val iNotif = tree.indexOf("NOTIFICATIONS")
        val iVersion = tree.indexOf(version)
        assertTrue("profile card should be present", iProfile >= 0)
        assertTrue("version is at the top, before the profile", iVersion >= 0 && iVersion < iProfile)
        assertTrue("profile card should come before Privacy", iProfile < iPrivacy)
        assertTrue("Tor and relay belong in Network, after Privacy", iPrivacy < iNetwork && iNetwork < iTor && iTor < iLabel)
        assertTrue("subtitle should follow the label", iLabel < iSub)
        assertTrue("recommend footer should be under the toggle", iSub < iRec)
        assertTrue("recommend footer stays in Network, before Notifications", iRec < iNotif)

        rule.onNodeWithTag(HideIpCopy.RELAY_ROW_TAG).performScrollTo()
        rule.onNodeWithTag(HideIpCopy.RELAY_ROW_TAG).performClick()
        rule.waitForIdle()
        assertTrue("toggle should persist relay on", store.relayOn)
        rule.onNodeWithTag(HideIpCopy.RELAY_ROW_TAG).assertIsOn()

        rule.onNodeWithTag(HideIpCopy.RELAY_ROW_TAG).performClick()
        rule.waitForIdle()
        assertFalse("turning off restores the default policy", store.relayOn)
        rule.onNodeWithTag(HideIpCopy.RELAY_ROW_TAG).assertIsOff()
    }

    @Test fun prompt_turns_relay_on_or_leaves_it_off_and_hides_the_plug() {
        val store = HideIpRelayState()
        rule.setContent {
            KeylineTheme {
                HideIpVpnPromptContent(version, onTurnOnRelay = { store.acceptTurnOnRelay() }, onUseVpn = { store.acceptUseVpn() })
            }
        }
        rule.onNodeWithTag(HideIpCopy.PROMPT_TAG).assertExists()
        rule.onNodeWithText(version).assertExists()
        rule.onNodeWithText(HideIpCopy.PROMPT_TITLE).assertExists()
        rule.onNodeWithText(HideIpCopy.PROMPT_BODY).assertExists()
        rule.onNodeWithText(HideIpCopy.PROMPT_PRIMARY).assertExists()
        rule.onNodeWithText(HideIpCopy.PROMPT_SECONDARY).assertExists()
        rule.onNodeWithText(HideIpCopy.VPN_RECOMMEND).assertExists()
        rule.onNodeWithTag(HideIpCopy.PLUG_TAG).assertDoesNotExist()
        rule.onNodeWithText(HideIpCopy.VPN_PLUG_TEXT).assertDoesNotExist()

        rule.onNodeWithTag(HideIpCopy.PROMPT_PRIMARY_TAG).performClick()
        rule.waitForIdle()
        assertTrue(store.relayOn)
        assertTrue(store.promptShown)
        assertFalse(store.shouldShow())
    }

    @Test fun prompt_vpn_yes_leaves_relay_off() {
        val store = HideIpRelayState()
        rule.setContent {
            KeylineTheme {
                HideIpVpnPromptContent(version, onTurnOnRelay = { store.acceptTurnOnRelay() }, onUseVpn = { store.acceptUseVpn() })
            }
        }
        rule.onNodeWithTag(HideIpCopy.PROMPT_SECONDARY_TAG).performClick()
        rule.waitForIdle()
        assertFalse(store.relayOn)
        assertTrue(store.promptShown)
        assertFalse(store.shouldShow())
    }

    @Test fun extra_tor_subtitle_is_complete() {
        rule.setContent {
            KeylineTheme { KeylineSettingsTab(ui(), SettingsActions()) }
        }
        rule.onNodeWithTag("kl-set-extra-tor").performScrollTo().assertExists()
        rule.onNodeWithText(EXTRA_TOR_SUB, substring = false).assertExists()
        rule.onNodeWithText("Video calls never use Tor.", substring = true).assertExists()
        // SettingRow ignores subMaxLines and wraps in full (2.2.5); the Legal sentence must not be cut.
        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        assertTrue("full Extra security: Tor subtitle should be in the tree", tree.contains(EXTRA_TOR_SUB))
    }
}

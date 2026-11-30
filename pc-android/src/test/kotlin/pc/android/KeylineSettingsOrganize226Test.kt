package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions

/**
 * 2.2.6: Settings is grouped by topic (most-used first, Advanced then About last).
 * The permanent contact link row stays, because Settings is the only KeyLine
 * control that turns the forever link off / deletes it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineSettingsOrganize226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun sections_are_grouped_and_permanent_link_stays() {
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onPermanentLink = {}))
            }
        }
        rule.onNodeWithTag("kl-settings-tab").assertExists()
        rule.onNodeWithTag("kl-set-permanent-link").performScrollTo().assertExists()
        rule.onNodeWithText("Permanent contact link").assertExists()

        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        // SectionHeader uppercases its label.
        val headers = listOf(
            "PRIVACY & SECURITY",
            "NOTIFICATIONS",
            "CHATS",
            "BACKUP & DATA",
            "NETWORK",
            "APPEARANCE",
            "ADVANCED",
            "ABOUT",
        )
        val idxs = headers.map { h ->
            val i = tree.indexOf(h)
            assertTrue("missing section header $h", i >= 0)
            i
        }
        assertTrue("section headers should appear in order", idxs.zipWithNext().all { (a, b) -> a < b })
        // No standalone Account header (BACKUP & DATA / PRIVACY & SECURITY remain).
        assertFalse(Regex("\\bACCOUNT\\b").containsMatchIn(tree))

        rule.onNodeWithTag("kl-set-biometric-unlock").assertExists()
        rule.onNodeWithText("Biometric unlock").assertExists()
        val bioIdx = tree.indexOf("Biometric unlock")
        val privacyIdx = tree.indexOf("App lock, screen protection, delivery receipts")
        assertTrue("biometric unlock should be near the top, before the Privacy & security row", bioIdx >= 0 && bioIdx < privacyIdx)

        for (tag in listOf(
            "kl-set-biometric-unlock", "kl-set-privacy", "kl-set-extra-tor", "kl-set-hide-ip-relay", "kl-set-previews", "kl-set-notifications",
            "kl-set-disappearing", "kl-set-backup", "kl-set-transfer", "kl-set-restore",
            "kl-set-chat-data", "kl-set-get-connected", "kl-set-network", "kl-set-satellite",
            "kl-set-appearance", "kl-set-all", "kl-set-about", "kl-set-check-updates", "kl-set-legal",
        )) {
            rule.onNodeWithTag(tag).performScrollTo().assertExists()
        }
    }
}

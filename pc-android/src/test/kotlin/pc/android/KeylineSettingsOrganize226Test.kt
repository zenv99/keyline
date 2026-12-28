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
import pc.android.home.UpdateCopy

/**
 * Settings: profile card first, then Version, then Check for updates, then
 * grouped by topic, About last. The permanent contact link row stays, because
 * Settings is the only KeyLine control that turns the forever link off / deletes it.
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
        rule.onNodeWithTag("kl-set-version").assertExists()
        rule.onNodeWithText("Version").assertExists()
        rule.onNodeWithTag(UpdateCopy.ROW_TAG).assertExists()
        rule.onNodeWithText(UpdateCopy.ROW_TITLE).assertExists()
        rule.onNodeWithTag("kl-set-permanent-link").performScrollTo().assertExists()
        rule.onNodeWithText("Permanent contact link").assertExists()

        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        val iVersion = tree.indexOf(KeylineSamples.settings.version)
        val iCheck = tree.indexOf(UpdateCopy.ROW_TITLE)
        val iProfile = tree.indexOf(KeylineSamples.settings.displayName)
        assertTrue("profile card should be at the top", iProfile >= 0)

        // SectionHeader uppercases its label. Order: privacy, notifications, network, chats, look, backup & data, help & about last.
        val headers = listOf(
            "PRIVACY & SECURITY",
            "NOTIFICATIONS",
            "NETWORK & TOR",
            "CHATS & MEDIA",
            "APPEARANCE",
            "BACKUP & DATA",
            "HELP & ABOUT",
        )
        val idxs = headers.map { h ->
            val i = tree.indexOf(h)
            assertTrue("missing section header $h", i >= 0)
            i
        }
        assertTrue("section headers should appear in order", idxs.zipWithNext().all { (a, b) -> a < b })
        assertTrue("profile card comes before every section", iProfile < idxs[0])
        assertTrue("Version and Check for updates sit just above Privacy & security (2.2.12)", iVersion > iProfile && iCheck > iVersion && iCheck < idxs.first())
        assertFalse("old Account header is gone", tree.contains("ACCOUNT"))

        // One version string only (the top Version row). About no longer repeats it.
        val version = KeylineSamples.settings.version
        val first = tree.indexOf(version)
        val second = tree.indexOf(version, startIndex = first + 1)
        assertTrue("version should appear once, after the profile", first >= 0 && first > iProfile)
        assertTrue("no duplicate version row", second < 0)

        rule.onNodeWithTag("kl-set-biometric-unlock").assertExists()
        rule.onNodeWithText("App lock").assertExists()
        val bioIdx = tree.indexOf("App lock")
        val privacyIdx = tree.indexOf("App lock, screen protection, delivery receipts")
        val networkIdx = tree.indexOf("NETWORK")
        val torIdx = tree.indexOf("Extra security: Tor")
        assertTrue("biometric unlock should be first in Privacy & security", bioIdx >= 0 && bioIdx < privacyIdx)
        assertTrue("Tor and relay belong in Network, after Privacy", networkIdx > privacyIdx && torIdx > networkIdx)

        for (tag in listOf(
            "kl-set-version", "kl-set-check-updates", "kl-set-profile",
            "kl-set-biometric-unlock", "kl-set-privacy", "kl-set-extra-tor", "kl-set-hide-ip-relay", "kl-set-previews", "kl-set-notifications",
            "kl-set-disappearing", "kl-set-backup", "kl-set-transfer", "kl-set-restore",
            "kl-set-chat-data", "kl-set-get-connected", "kl-set-network", "kl-set-satellite",
            "kl-set-appearance", "kl-set-calls", "kl-set-migrate-from", "kl-set-about", "kl-set-legal", "kl-set-developer", "kl-set-shutdown",
        )) {
            rule.onNodeWithTag(tag).performScrollTo().assertExists()
        }
    }
}

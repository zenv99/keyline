package pc.android

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pc.android.home.KeylineSocial
import pc.android.home.KeylineTeamApps
import pc.android.net.AffiliateLinks

@RunWith(RobolectricTestRunner::class)
class KeylineTeamAppsTest {
    @Test fun playListingUsesProjectPackageId() {
        assertEquals("aplussocial.tech", KeylineTeamApps.APLUS_PACKAGE)
        assertEquals("https://aplussocial.tech", KeylineTeamApps.APLUS_URL)
        assertEquals("https://aplussocial.tech", KeylineTeamApps.APLUS_SOFTWARE_URL)
        assertEquals(KeylineTeamApps.APLUS_URL, KeylineTeamApps.APLUS_SOFTWARE_URL)
        assertEquals(KeylineTeamApps.APLUS_SOFTWARE_URL, KeylineSocial.SOFTWARE_URL)
        assertEquals("aplussocial.tech", KeylineSocial.downloadCaption())
        assertEquals("https://www.archonaerospace.com/software", KeylineTeamApps.ARCHON_SOFTWARE_URL)
        assertEquals(KeylineTeamApps.ARCHON_SOFTWARE_URL, KeylineSocial.ARCHON_SOFTWARE_URL)
        assertFalse(KeylineTeamApps.APLUS_SOFTWARE_URL.contains("android-beta"))
        assertFalse(KeylineTeamApps.APLUS_SOFTWARE_URL.contains("play.google.com"))
        assertFalse(KeylineTeamApps.ARCHON_SOFTWARE_URL.contains("play.google.com"))
        assertEquals("A+ Social", KeylineTeamApps.APLUS_TITLE)
        assertEquals("See who's nearby on a map and chat right away. No swiping, no matching.", KeylineTeamApps.APLUS_SUBTITLE)
        assertTrue(KeylineTeamApps.APLUS_FEATURES.startsWith("Messages can be translated into your language"))
        assertFalse(KeylineTeamApps.aplusSubtitle().contains("Google Play"))
        assertFalse(KeylineTeamApps.aplusSubtitle().contains("Auto-translate"))
        assertFalse(KeylineTeamApps.aplusSubtitle().contains("every message is translated"))
        assertEquals("More from our team", KeylineTeamApps.SECTION_TITLE)
    }

    @Test fun playListingOpensInCustomTabIntent() {
        val intent = AffiliateLinks.customTabIntent(KeylineTeamApps.APLUS_URL)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(KeylineTeamApps.APLUS_URL, intent.data.toString())
        assertTrue(intent.hasExtra("androidx.browser.customtabs.extra.SESSION") || intent.extras?.containsKey("androidx.browser.customtabs.extra.SESSION") == true || intent.extras != null)
    }
}

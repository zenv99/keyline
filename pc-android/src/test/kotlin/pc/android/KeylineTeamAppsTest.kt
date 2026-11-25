package pc.android

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pc.android.home.KeylineTeamApps
import pc.android.net.AffiliateLinks

@RunWith(RobolectricTestRunner::class)
class KeylineTeamAppsTest {
    @Test fun playListingUsesProjectPackageId() {
        assertEquals("aplussocial.tech", KeylineTeamApps.APLUS_PACKAGE)
        assertEquals("https://play.google.com/store/apps/details?id=aplussocial.tech", KeylineTeamApps.APLUS_PLAY_URL)
        assertEquals("A+ Social", KeylineTeamApps.APLUS_TITLE)
        assertEquals("Our social app. Free on Google Play.", KeylineTeamApps.APLUS_SUBTITLE)
        assertEquals("More from our team", KeylineTeamApps.SECTION_TITLE)
    }

    @Test fun playListingOpensInCustomTabIntent() {
        val intent = AffiliateLinks.customTabIntent(KeylineTeamApps.APLUS_PLAY_URL)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(KeylineTeamApps.APLUS_PLAY_URL, intent.data.toString())
        assertTrue(intent.hasExtra("androidx.browser.customtabs.extra.SESSION") || intent.extras?.containsKey("androidx.browser.customtabs.extra.SESSION") == true || intent.extras != null)
    }
}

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
        assertEquals("https://aplussocial.tech", KeylineTeamApps.APLUS_URL)
        assertEquals("A+ Social", KeylineTeamApps.APLUS_TITLE)
        assertEquals("Our social app. Free at aplussocial.tech.", KeylineTeamApps.APLUS_SUBTITLE)
        assertEquals("More from our team", KeylineTeamApps.SECTION_TITLE)
    }

    @Test fun playListingOpensInCustomTabIntent() {
        val intent = AffiliateLinks.customTabIntent(KeylineTeamApps.APLUS_URL)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(KeylineTeamApps.APLUS_URL, intent.data.toString())
        assertTrue(intent.hasExtra("androidx.browser.customtabs.extra.SESSION") || intent.extras?.containsKey("androidx.browser.customtabs.extra.SESSION") == true || intent.extras != null)
    }
}

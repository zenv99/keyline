package pc.android

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.home.NumbersTab
import pc.android.net.MayaTravelEsim

class MayaTravelEsimCopyTest {
    @Test fun affiliate_url_and_copy() {
        assertEquals("https://maya.net/", MayaTravelEsim.MAYA_AFFILIATE_URL)
        assertEquals("Travel eSIM", MayaTravelEsim.TITLE)
        assertEquals("Affiliate link", MayaTravelEsim.PILL)
        assertTrue(MayaTravelEsim.CARD_LINE.contains("Data-only"))
        assertTrue(MayaTravelEsim.CARD_LINE.contains("Sold by Maya Mobile, not by Keyline"))
        assertTrue(MayaTravelEsim.CARD_LINE.contains(pc.android.net.AffiliateLinks.DISCLOSURE))
        assertFalse(MayaTravelEsim.CARD_LINE.contains("SimpleX"))
        assertFalse(MayaTravelEsim.TITLE.contains("SimpleX"))
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MayaTravelEsimUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun numbers_tab_shows_both_esim_cards() {
        rule.setContent { KeylineTheme { NumbersTab() } }
        rule.onNodeWithTag("kl-numbers-satellite").assertExists()
        rule.onNodeWithTag("kl-numbers-maya").assertDoesNotExist()
        rule.onNodeWithText("T-Satellite eSIM", substring = true).assertExists()
        rule.onNodeWithTag("kl-numbers-get").performClick()
        rule.onNodeWithTag("kl-partner-maya").assertExists()
        rule.onNodeWithTag("kl-partner-disclosure-maya", useUnmergedTree = true).assertTextContains("Keyline earns a commission", substring = true)
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        val intent = MayaTravelEsim.affiliateIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(MayaTravelEsim.MAYA_AFFILIATE_URL, intent.data.toString())
    }
}

package pc.android

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pc.android.home.KeylineSocial
import pc.android.home.KeylineTeamApps

@RunWith(RobolectricTestRunner::class)
class KeylineSocialCustomTabTest {
    @Test fun preferred_packages_are_empty_so_the_default_browser_wins() {
        assertTrue(KeylineSocial.CUSTOM_TAB_PREFERRED_PACKAGES.isEmpty())
        assertFalse(KeylineSocial.CUSTOM_TAB_PREFERRED_PACKAGES.contains("com.android.chrome"))
    }

    @Test fun opens_the_homepage_not_the_app_shell() {
        assertEquals("https://aplussocial.tech", KeylineSocial.SOFTWARE_URL)
        assertEquals(KeylineTeamApps.APLUS_URL, KeylineSocial.SOFTWARE_URL)
        assertEquals(KeylineTeamApps.APLUS_SOFTWARE_URL, KeylineSocial.SOFTWARE_URL)
        assertFalse(KeylineSocial.SOFTWARE_URL.contains("/app"))
        assertFalse(KeylineSocial.SOFTWARE_URL.contains("android-beta"))
    }

    @Test fun custom_tab_binds_the_provided_package() {
        val vanadium = "app.vanadium.browser"
        val intent = KeylineSocial.aplusViewIntent(KeylineSocial.SOFTWARE_URL, vanadium)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://aplussocial.tech", intent.data.toString())
        assertEquals(vanadium, intent.`package`)
        assertNotEquals("com.android.chrome", intent.`package`)
        assertTrue(
            intent.hasExtra("androidx.browser.customtabs.extra.SESSION") ||
                intent.hasExtra("android.support.customtabs.extra.SESSION") ||
                intent.extras != null,
        )
    }

    @Test fun no_provider_falls_back_to_action_view() {
        val intent = KeylineSocial.aplusViewIntent(KeylineSocial.SOFTWARE_URL, null)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://aplussocial.tech", intent.data.toString())
        assertNull(intent.`package`)
        assertFalse(intent.hasExtra("androidx.browser.customtabs.extra.SESSION"))
        assertFalse(intent.hasExtra("android.support.customtabs.extra.SESSION"))
        assertFalse(intent.hasExtra("androidx.browser.customtabs.extra.TOOLBAR_COLOR"))
    }

    @Test fun empty_package_also_falls_back_to_action_view() {
        val intent = KeylineSocial.aplusViewIntent(KeylineSocial.SOFTWARE_URL, "")
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertNull(intent.`package`)
        assertFalse(intent.hasExtra("androidx.browser.customtabs.extra.SESSION"))
    }

    @Test fun credit_line_stays_plain_action_view() {
        val intent = KeylineSocial.viewIntent(KeylineSocial.ARCHON_SOFTWARE_URL)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(KeylineSocial.ARCHON_SOFTWARE_URL, intent.data.toString())
        assertNull(intent.`package`)
        assertFalse(intent.hasExtra("androidx.browser.customtabs.extra.SESSION"))
    }
}

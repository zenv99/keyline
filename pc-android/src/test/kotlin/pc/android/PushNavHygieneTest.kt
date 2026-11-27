package pc.android

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.CountryCount
import pc.android.home.HomeTab
import pc.android.home.NotifChoice
import pc.pstn.GlobalCoverage

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class PushNavHygieneTest {

    @Test fun always_on_background_is_the_recommended_default() {
        assertEquals(NotifChoice.INSTANT, NotifChoice.entries.first { it.recommended })
        assertEquals("Instant", NotifChoice.INSTANT.title)
        assertTrue(pc.android.home.NOTIF_SETUP_INTRO.contains("uses some extra battery"))
        assertFalse(pc.android.home.NOTIF_SETUP_INTRO.contains("few percent"))
        assertEquals("Messages and calls usually arrive right away. No Google push service.", NotifChoice.INSTANT.line)
        assertTrue(NotifChoice.INSTANT.line.contains("No Google"))
        assertFalse(NotifChoice.INSTANT.line.contains("UnifiedPush"))
        assertFalse(NotifChoice.BATTERY_SAVER.recommended)
        assertFalse(NotifChoice.OFF.recommended)
    }

    @Test fun bottom_nav_is_exactly_calls_numbers_chats_contacts() {
        assertEquals(listOf("Calls", "Numbers", "Chats", "More"), HomeTab.entries.map { it.label }) // 2.1: Contacts tab renamed More
        assertFalse(HomeTab.entries.any { it.name == "SETTINGS" })
    }

    @Test fun country_count_label_is_plain_and_has_no_plus_prefix() {
        assertEquals("68 countries", CountryCount.LABEL)
        assertEquals(68, GlobalCoverage.countries.size)
        assertEquals("68 countries", CountryCount.label())
        assertFalse(CountryCount.LABEL.contains("+"))
        assertFalse(CountryCount.label().startsWith("+"))
    }
}

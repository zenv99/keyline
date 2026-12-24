package pc.android

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 2.2.39: wiring for the bottom bar under My Number and for landing on Texts. Source checks: Host needs the Android Keystore, which Robolectric lacks. */
class Keyline2239WiringTest {
    private fun src(path: String): String =
        listOf(File(path), File("../" + path), File("pc-android/" + path)).first { it.exists() }.readText()

    @Test fun fresh_open_of_my_number_starts_on_texts_when_a_number_is_saved() {
        val host = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertTrue(host.contains("var seenOpenSeq by rememberSaveable { mutableStateOf(openSeq) }"))
        assertTrue(host.contains("phoneTabIx = PhoneLinkLanding.initialTab(runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false)).ordinal"))
        assertTrue("notification target wins", host.contains("if (pendingOpen.value == null) {"))
        val home = src("src/main/kotlin/pc/android/home/KeylineHome.kt")
        assertTrue(home.contains("var myNumberOpenSeq by rememberSaveable { mutableStateOf(0) }"))
        assertTrue(home.contains("openSeq = myNumberOpenSeq"))
    }

    @Test fun bottom_bar_under_my_number_reuses_the_same_bar_and_selects_my_number() {
        val home = src("src/main/kotlin/pc/android/home/KeylineHome.kt")
        assertEquals("one bar composable", 1, Regex("fun KeylineBottomBar\\(").findAll(home).count())
        assertTrue(home.contains("myNumber = myNumber, myNumberSelected = true"))
        assertTrue("other tab closes My Number and goes there", home.contains("KeylineBottomBar(tab, { myNumberOpen = false; onTab(it) }"))
        assertTrue("bar only on the Calls / Texts / Setup page", home.contains("val barUnderMyNumber = showMyNumber && myNumberOpen && myNumberTabsPage"))
        assertTrue("no double bottom inset", home.contains("Modifier.consumeWindowInsets(WindowInsets.navigationBars)"))
    }

    @Test fun no_saved_line_counts_as_no_number_on_the_tabs_page() {
        val host = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertTrue(host.contains("noNumber = numbered.isEmpty(),"))
        assertEquals("No number yet", pc.android.phonelink.PhoneLinkCopy.NO_NUMBER_YET)
    }
}

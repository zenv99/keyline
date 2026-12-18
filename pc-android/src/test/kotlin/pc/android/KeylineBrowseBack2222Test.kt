package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.GnBrowseState
import pc.android.phonelink.JmpPickBrowseState
import java.io.File

/** 2.2.22: Back from a picked number returns to the same place in the number list. */
class KeylineBrowseBack2222Test {
    @Test fun same_list_keeps_filters_and_new_list_starts_clean() {
        val b = GnBrowseState()
        b.onQuery("TX")
        b.refineState.value = "555"; b.prefixState.value = "555"; b.shownCountState.value = 300
        b.resultsQ = "TX"
        // leaving for the picked number and coming back to the same list: nothing is reset
        b.onQuery("TX")
        assertEquals("555", b.refineState.value)
        assertEquals("555", b.prefixState.value)
        assertEquals(300, b.shownCountState.value)
        assertEquals("TX", b.resultsQ)
        // moving to another list starts clean
        b.onQuery("512")
        assertEquals("", b.refineState.value)
        assertEquals("", b.prefixState.value)
        assertEquals(100, b.shownCountState.value)
        assertNull(b.resultsQ)
    }

    @Test fun browse_state_is_hoisted_above_the_screen_switch() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "src/phonelink").isDirectory }
        val entry = File(root, "src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt").readText()
        val sw = entry.indexOf("when (screen) {")
        assertTrue(entry.indexOf("val gnBrowse = remember { pc.android.phonelink.GnBrowseState() }") in 0 until sw)
        assertTrue(entry.indexOf("val pickBrowse = remember { pc.android.phonelink.JmpPickBrowseState() }") in 0 until sw)
        assertTrue(entry.contains("browse = gnBrowse)"))
        assertTrue(entry.contains("browse = pickBrowse)"))
        val pick = File(root, "src/phonelink/kotlin/pc/android/phonelink/GetNumberScreens.kt").readText()
        assertFalse("list scroll must not be recreated inside the pick screen", pick.contains("val listState = rememberLazyListState()"))
        val old = JmpPickBrowseState("571")
        assertEquals("571", old.queryState.value)
    }

    @Test fun starring_keeps_the_row_in_place() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "src/phonelink").isDirectory }
        val pick = File(root, "src/phonelink/kotlin/pc/android/phonelink/GetNumberScreens.kt").readText()
        assertFalse("starring must not move the row", pick.contains("JmpFavorites.pinToTop("))
        assertTrue(pick.contains("kl-gn-saved-chip"))
    }
}

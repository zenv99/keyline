package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.GnBrowseState
import pc.android.phonelink.GnPickScreen
import pc.android.phonelink.InAppPages
import pc.android.phonelink.LinkOpener
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*

/** KeyLine 2.2.34 (vc469): automatic Load more numbers, and hostless in-app page URLs are refused. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class Keyline234LoadMoreNumbersTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun tel(ac: String, nxx: Int, line: Int): JmpTel {
        val l = line.toString().padStart(4, '0')
        return JmpTel("+1$ac$nxx$l", "($ac) $nxx-$l", "Somewhere, ST")
    }

    private fun capped571(): List<JmpTel> = (0 until JmpTels.PAGE_CAP).map { i -> tel("571", 393 + i / 100, 5000 + i % 100) }
        .dropLast(1) + tel("571", 418, 5609)

    // ---- 1. state query: expands through its area codes, merged without duplicates ----
    @Test fun state_query_expands_through_area_codes_and_merges_without_duplicates() = runBlocking {
        val tx = JmpRegions.US.region("TX")!!
        val base = listOf(tel("214", 555, 1000), tel("214", 555, 1001), tel("214", 555, 1002))
        assertEquals(tx.areaCodes, JmpMoreNumbers.plan("TX", base, emptySet()))
        assertEquals(tx.areaCodes.drop(2), JmpMoreNumbers.plan("TX", base, setOf(tx.areaCodes[0], tx.areaCodes[1])))
        // typed full name plans the same way
        assertEquals(tx.areaCodes, JmpMoreNumbers.plan("Texas", base, emptySet()))

        val b = GnBrowseState()
        b.onQuery("TX"); b.startResults("TX", base)
        val asked = mutableListOf<String>()
        b.loadMore("TX") { q ->
            asked += q
            when (q) {
                tx.areaCodes[0] -> base + tel("214", 556, 2000) + tel("214", 556, 2001) // repeats the 3 it has
                tx.areaCodes[1] -> listOf(tel("469", 600, 1), tel("469", 600, 2))
                else -> emptyList()
            }
        }
        val got = b.results!!
        assertEquals(7, got.size)
        assertEquals(got.size, got.map { it.e164 }.toSet().size)
        assertEquals(base, got.take(3)) // loaded numbers stay first
        assertEquals(tx.areaCodes.take(JmpMoreNumbers.WINDOW), asked)
        assertEquals(tx.areaCodes.take(JmpMoreNumbers.WINDOW).toSet(), b.triedSubQueries)
        assertEquals(100, b.shownCountState.value)
        assertFalse(b.moreLoading); assertFalse(b.moreError); assertFalse(b.moreExhausted)

        // nothing new anywhere else: keeps going until every area code was tried, then says exhausted
        b.loadMore("TX") { emptyList() }
        assertEquals(7, b.results!!.size)
        assertEquals(tx.areaCodes.toSet(), b.triedSubQueries)
        assertTrue(b.moreExhausted)
        assertTrue(b.remaining("TX").isEmpty())
    }

    // ---- 2. capped area code: continues through the exchanges above the last one reached (JMP takes 6-7 digits only) ----
    @Test fun capped_area_code_expands_through_exchanges_and_merges_without_duplicates() = runBlocking {
        val base = capped571()
        assertEquals(JmpTels.PAGE_CAP, base.size)
        val plan = JmpMoreNumbers.plan("571", base, emptySet())
        assertEquals("571418", plan[0])           // the exchange the first page stopped in
        assertEquals("571419", plan[1])
        assertTrue("no 4-digit prefixes, JMP returns nothing for them", plan.all { it.length == 6 })
        assertTrue(plan.none { it.drop(3).startsWith("0") || it.drop(3).startsWith("1") })       // exchange starts 2-9
        assertFalse(plan.contains("571511")); assertFalse(plan.contains("571911"))             // N11 is reserved
        assertEquals("571999", plan.last())
        // a first page below the cap was not cut: nothing to expand
        assertTrue(JmpMoreNumbers.plan("571", base.take(100), emptySet()).isEmpty())
        // an exchange JMP cut again splits into 7-digit prefixes first
        assertEquals((0..9).map { "571418$it" }, JmpMoreNumbers.plan("571", base, emptySet(), setOf("571418")).take(10))

        val b = GnBrowseState()
        b.onQuery("571"); b.startResults("571", base)
        val asked = mutableListOf<String>()
        b.loadMore("571") { q ->
            asked += q
            when (q) {
                "571418" -> listOf(base.last(), base[0], tel("571", 418, 7001), tel("571", 418, 7002)) // 2 duplicates, 2 new
                else -> emptyList()
            }
        }
        assertEquals(502, b.results!!.size)
        assertEquals(502, b.results!!.map { it.e164 }.toSet().size)
        assertEquals("571418", asked.first())
        assertTrue(b.shownCountState.value > 50)
        assertFalse(b.moreExhausted)

        // sparse area code: empty exchanges are skipped over until one has numbers (bounded per tap)
        val b2 = GnBrowseState()
        b2.onQuery("571"); b2.startResults("571", base)
        val asked2 = mutableListOf<String>()
        b2.loadMore("571") { q -> asked2 += q; if (q == "571432") listOf(tel("571", 432, 1234), tel("571", 432, 1235)) else emptyList() }
        assertEquals(502, b2.results!!.size)
        assertTrue(asked2.size <= JmpMoreNumbers.MAX_PER_TAP)
        assertTrue(asked2.all { it.length in 6..7 })
        assertTrue(asked2.contains("571432"))

        // a failed fetch keeps everything loaded, shows the error and can retry
        val b3 = GnBrowseState()
        b3.onQuery("571"); b3.startResults("571", base)
        b3.loadMore("571") { throw java.io.IOException("offline") }
        assertTrue(b3.moreError); assertFalse(b3.moreLoading); assertFalse(b3.moreExhausted)
        assertEquals(JmpTels.PAGE_CAP, b3.results!!.size)
        assertTrue(b3.triedSubQueries.isEmpty())
    }

    // ---- 3. exhausted: short note shown, Load more hidden ----
    private fun setPick(region: String, ac: String, search: suspend (String) -> List<JmpTel>) {
        rule.setContent {
            KeylineTheme {
                GnPickScreen(search = search, country = "US", region = region, areaCode = ac,
                    onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {}, payOpener = LinkOpener {})
            }
        }
    }

    @Test fun exhausted_search_shows_no_more_note_and_hides_load_more() {
        val wy = listOf(tel("307", 200, 1000), tel("307", 200, 1001), tel("307", 200, 1002))
        val extra = tel("307", 201, 2000)
        setPick("WY", "") { q -> if (q == "307") wy + extra else wy }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-count").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-load-more"))
        rule.onNodeWithTag("kl-gn-load-more").assertExists()
        rule.onNodeWithText(PhoneLinkCopy.GN_LOAD_MORE).assertExists()
        rule.onNodeWithTag("kl-gn-end").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-load-more").performClick()
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-end").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-end").assertTextEquals("No more numbers for this search.")
        rule.onNodeWithTag("kl-gn-load-more").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("4 numbers")
    }

    @Test fun small_area_code_list_shows_the_end_note_without_load_more() {
        setPick("WY", "307") { listOf(tel("307", 200, 1000), tel("307", 200, 1001)) }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-count").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-end"))
        rule.onNodeWithTag("kl-gn-end").assertExists()
        rule.onNodeWithTag("kl-gn-load-more").assertDoesNotExist()
    }

    @Test fun copy_is_short_and_free_of_banned_words() {
        val all = listOf(PhoneLinkCopy.GN_LOAD_MORE, PhoneLinkCopy.GN_LOADING_MORE, PhoneLinkCopy.GN_MORE_ERR, PhoneLinkCopy.GN_NO_MORE)
        all.forEach { s ->
            listOf("your " + "number", "ow" + "n", "life" + "time", "chee" + "ogram", "number" + "barn").forEach { w -> assertFalse(s, s.split(Regex("\\W+")).any { it.equals(w, true) } || s.contains(w, true) && w != "ow" + "n") }
            assertTrue(s, s.length <= 34)
        }
    }

    // ---- 4. a new search starts clean ----
    @Test fun on_query_resets_the_expansion_state() {
        val b = GnBrowseState()
        b.onQuery("TX"); b.startResults("TX", listOf(tel("214", 555, 1)))
        b.triedSubQueries = setOf("214"); b.cappedSubQueries = setOf("571418")
        b.moreLoading = true; b.moreError = true; b.moreExhausted = true
        b.onQuery("TX") // same list: kept
        assertEquals(setOf("214"), b.triedSubQueries); assertTrue(b.moreExhausted)
        b.onQuery("571")
        assertTrue(b.triedSubQueries.isEmpty()); assertTrue(b.cappedSubQueries.isEmpty())
        assertFalse(b.moreLoading); assertFalse(b.moreError); assertFalse(b.moreExhausted)
        assertNull(b.results); assertNull(b.resultsQ); assertTrue(b.base.isEmpty())
        assertEquals(50, b.shownCountState.value)
    }

    @Test fun a_late_answer_for_the_old_search_is_dropped() = runBlocking {
        val b = GnBrowseState()
        b.onQuery("TX"); b.startResults("TX", listOf(tel("214", 555, 1)))
        b.loadMore("TX") { _ -> b.onQuery("OH"); listOf(tel("214", 999, 9)) }
        assertNull(b.results); assertTrue(b.triedSubQueries.isEmpty()); assertFalse(b.moreLoading)
    }

    // ---- 5. in-app pages: https with a real host only ----
    @Test fun in_app_pages_reject_hostless_https_urls() {
        InAppPages.close()
        InAppPages.show("https:///terms"); assertNull(InAppPages.url.value)
        InAppPages.show("https://"); assertNull(InAppPages.url.value)
        InAppPages.show("http://example.com/x"); assertNull(InAppPages.url.value)
        InAppPages.show("https://example.com/terms")
        assertEquals("https://example.com/terms", InAppPages.url.value)
        InAppPages.show("https:///evil")
        assertEquals("https://example.com/terms", InAppPages.url.value)
        InAppPages.close()
    }
}

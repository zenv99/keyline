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
import pc.android.phonelink.GnPickScreen
import pc.android.phonelink.LinkOpener
import pc.android.phonelink.NumberBarnLinks
import pc.android.phonelink.NumberLockCard
import pc.android.phonelink.NumberLockUi
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*
import java.security.SecureRandom

/**
 * KeyLine 2.2.30 (vc465):
 * 1. 50 numbers/page + Load more
 * 2. Floating ↑ (kl-gn-top) and ↓ (kl-gn-bottom) buttons
 * 3. Saved numbers persistence + confirmed-gone auto-purge + offline/error retention
 * 4. Number Lock (SecureRandom PIN -> set-port-out-pin -> persist only on JMP confirm -> honest OFF behavior)
 * 5. NumberBarn "More numbers" card & verified search URL
 * 6. Improved number search (state names/codes, ~ vanity, keypad word refine, ending digits, Standard-only chip, clear ×)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class Keyline230PickerAndLockTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleList(count: Int = 120): List<JmpTel> = (0 until count).map { i ->
        val pfx = if (i % 3 == 0) "568" else if (i % 3 == 1) "539" else "555"
        val line = (3000 + i).toString().padStart(4, '0')
        val extra = if (i % 5 == 0) "+$50.00" else ""
        JmpTel("+1305$pfx$line", "+1 (305) $pfx-$line", if (i % 2 == 0) "Miami, FL" else "Orlando, FL", extra)
    }

    // ---- 1 & 2. 50/page + floating ↑ and ↓ arrows ----
    @Test fun picker_shows_50_per_page_and_top_bottom_arrows() {
        val all = sampleList(120)
        rule.setContent {
            KeylineTheme {
                GnPickScreen(
                    search = { all }, country = "US", region = "FL", areaCode = "305",
                    onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {},
                    payOpener = LinkOpener {},
                )
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-count").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("Showing 50 of 120")

        // At top of 50-item list: ↓ exists, ↑ does not
        rule.onNodeWithTag("kl-gn-bottom").assertExists()
        rule.onNodeWithTag("kl-gn-top").assertDoesNotExist()

        // Tap ↓ to jump to bottom: ↑ appears
        rule.onNodeWithTag("kl-gn-bottom").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-top").assertExists()

        // Tap Show more -> loads next 50 (Showing 100 of 120)
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-show-more"))
        rule.onNodeWithTag("kl-gn-show-more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-top").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-count"))
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("Showing 100 of 120")
    }

    // ---- 3. Saved numbers persistence + confirmed-gone auto-purge + offline retention ----
    @Test fun saved_numbers_auto_purge_confirmed_gone_and_retain_offline() {
        val tAvail = JmpTel("+13055550101", "+1 (305) 555-0101", "Miami, FL", "")
        val tGone = JmpTel("+13055550102", "+1 (305) 555-0102", "Miami, FL", "")
        val tOffline = JmpTel("+13055550103", "+1 (305) 555-0103", "Miami, FL", "")

        val tmp = createTempDir("kl-fav-230")
        try {
            val w = SoftWrapper()
            val store = JmpFavoritesStore(tmp, w)
            store.toggle(tAvail, 1000L)
            store.toggle(tGone, 2000L)
            store.toggle(tOffline, 3000L)
            assertEquals(3, JmpFavoritesStore(tmp, w).load().size)

            val checked = mutableSetOf<String>()
            val gone1 = JmpFavorites.findUnavailable(store.load(), checked) { e164 ->
                when (e164) {
                    tAvail.e164 -> true
                    tGone.e164 -> false
                    else -> null // network error / offline
                }
            }
            assertEquals(listOf(tGone.e164), gone1)
            gone1.forEach { store.remove(it) }
            val remaining = JmpFavoritesStore(tmp, w).load().map { it.tel.e164 }
            assertEquals(listOf(tOffline.e164, tAvail.e164), remaining)

            // Re-checking after reconnect (clearing checked set, as Saved view does) purges tOffline once confirmed gone
            checked.clear()
            val gone2 = JmpFavorites.findUnavailable(store.load(), checked) { e164 ->
                if (e164 == tOffline.e164) false else true
            }
            assertEquals(listOf(tOffline.e164), gone2)
            gone2.forEach { store.remove(it) }
            assertEquals(listOf(tAvail.e164), JmpFavoritesStore(tmp, w).load().map { it.tel.e164 })
        } finally {
            tmp.deleteRecursively()
        }
    }

    // ---- 4. Number Lock (PIN generation, JMP set-port-out-pin, persistence, UI) ----
    @Test fun number_lock_generates_valid_pin_and_persists_only_on_jmp_confirm() = runBlocking {
        repeat(20) {
            val pin = JmpNumberLock.generatePin()
            assertEquals(8, pin.length)
            assertTrue("PIN must match JMP regex: $pin", Regex("^[A-Za-z0-9_]{4,10}$").matches(pin))
        }

        val tmp = createTempDir("kl-numlock-230")
        try {
            val w = SoftWrapper()
            val store = JmpNumberLockStore(tmp, w)
            val jid = "alice@jabber.fr"

            // Failure case: JMP returns error note -> MUST NOT persist
            val failRes = JmpNumberLock.enableOrRotate(jid, store, runCommand = { prev, _, _ ->
                if (prev == null) CommandStep(JmpNodes.PORT_OUT_PIN, "s1", CmdStatus.EXECUTING, null, emptyList(), setOf(CmdAction.COMPLETE), CmdAction.COMPLETE, emptyList())
                else CommandStep(JmpNodes.PORT_OUT_PIN, "s1", CmdStatus.COMPLETED, null, listOf(CmdNote("error", "Service unavailable")), emptySet(), null, emptyList())
            })
            assertTrue(failRes is NumberLockResult.Failed)
            assertNull(store.get(jid))

            // Success case: verifies exact form fields pin == confirm_pin and persists after COMPLETED
            var submittedPin = ""
            var submittedConfirm = ""
            val okRes = JmpNumberLock.enableOrRotate(jid, store, runCommand = { prev, action, values ->
                if (prev == null) {
                    CommandStep(JmpNodes.PORT_OUT_PIN, "s2", CmdStatus.EXECUTING, null, emptyList(), setOf(CmdAction.COMPLETE), CmdAction.COMPLETE, emptyList())
                } else {
                    assertEquals(CmdAction.COMPLETE, action)
                    submittedPin = values["pin"]?.firstOrNull().orEmpty()
                    submittedConfirm = values["confirm_pin"]?.firstOrNull().orEmpty()
                    CommandStep(JmpNodes.PORT_OUT_PIN, "s2", CmdStatus.COMPLETED, null, listOf(CmdNote("info", "Your port-out PIN has been set.")), emptySet(), null, emptyList())
                }
            }, random = SecureRandom())
            assertTrue(okRes is NumberLockResult.Locked)
            assertEquals(submittedPin, submittedConfirm)
            assertTrue(JmpNumberLock.isValidPin(submittedPin))
            val reloaded = JmpNumberLockStore(tmp, w).get(jid)
            assertNotNull(reloaded)
            assertTrue(reloaded!!.locked)
            assertEquals(submittedPin, reloaded.pin)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun number_lock_card_toggle_on_reveal_and_honest_off_behavior() {
        val fakeLocked = JmpNumberLockState("alice@jabber.fr", locked = true, pin = "K7M9P2X4", updatedAtMs = 1234L)
        rule.setContent {
            KeylineTheme {
                NumberLockCard(
                    NumberLockUi(
                        state = null,
                        onEnableOrRotate = { NumberLockResult.Locked(fakeLocked) },
                    )
                )
            }
        }
        rule.onNodeWithTag("kl-numlock-switch").assertIsOff()
        rule.onNodeWithTag("kl-numlock-pin").assertDoesNotExist()

        // Turn ON -> calls JMP, becomes locked with masked PIN
        rule.onNodeWithTag("kl-numlock-switch").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-numlock-switch").assertIsOn()
        rule.onNodeWithTag("kl-numlock-pin").assertTextEquals("PIN: ••••••••")

        // Reveal -> shows actual PIN, Hide -> masks again
        rule.onNodeWithTag("kl-numlock-reveal").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-numlock-pin").assertTextEquals("PIN: K7M9P2X4")
        rule.onNodeWithTag("kl-numlock-reveal").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-numlock-pin").assertTextEquals("PIN: ••••••••")

        // Attempt to turn OFF -> stays ON and shows honest JMP note (never fakes server state)
        rule.onNodeWithTag("kl-numlock-switch").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-numlock-switch").assertIsOn()
        rule.onNodeWithTag("kl-numlock-note").assertExists()
    }

    // ---- 5. NumberBarn card & verified search URL ----
    @Test fun numberbarn_url_and_picker_card() {
        assertEquals("https://www.numberbarn.com/search?type=local&npa=305", NumberBarnLinks.searchUrl("305"))
        assertEquals("https://www.numberbarn.com/search", NumberBarnLinks.searchUrl(""))
        assertEquals("https://www.numberbarn.com/search", NumberBarnLinks.searchUrl(null))
        assertEquals("https://www.numberbarn.com/search", NumberBarnLinks.searchUrl("TX"))

        val opened = mutableListOf<String>()
        rule.setContent {
            KeylineTheme {
                GnPickScreen(
                    search = { emptyList() }, country = "US", region = "FL", areaCode = "305",
                    onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {},
                    payOpener = LinkOpener { opened.add(it) },
                )
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-numberbarn").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-numberbarn-open").performClick()
        assertEquals(listOf("https://www.numberbarn.com/search?type=local&npa=305"), opened)
    }

    // ---- 6. Improved number search (state names/codes, ~ vanity, keypad refine, ending digits, Standard-only, clear ×) ----
    @Test fun search_state_names_codes_and_vanity_patterns() {
        assertEquals("TX", JmpTels.normalizeQuery("Texas"))
        assertEquals("FL", JmpTels.normalizeQuery("florida"))
        assertEquals("OH", JmpTels.normalizeQuery("OHIO"))
        assertEquals("ON", JmpTels.normalizeQuery("Ontario"))
        assertEquals("NY", JmpTels.normalizeQuery("New   York"))
        assertEquals("TX", JmpTels.normalizeQuery("tx"))
        assertEquals("~777", JmpTels.normalizeQuery("~777"))
        assertEquals("~KEY", JmpTels.normalizeQuery("~ KEY"))

        assertTrue(JmpTels.searchable("TX"))
        assertTrue(JmpTels.searchable("FL"))
        assertTrue(JmpTels.searchable("ON"))
        assertTrue(JmpTels.searchable("~77"))
        assertTrue(JmpTels.searchable("~777"))
        assertTrue(JmpTels.searchable("~KEY"))
        assertFalse(JmpTels.searchable("~7"))
        assertFalse(JmpTels.searchable("ZZ"))
    }

    @Test fun refine_keypad_words_ending_digits_and_standard_only() {
        val loveTel = JmpTel("+13055683101", "+1 (305) 568-3101", "Miami, FL", "") // 5683 = LOVE
        val keyTel = JmpTel("+13055390420", "+1 (305) 539-0420", "Orlando, FL", "+$50.00") // 539 = KEY, ends in 0420
        val plainTel = JmpTel("+13052229999", "+1 (305) 222-9999", "Tampa, FL", "")
        val list = listOf(loveTel, keyTel, plainTel)

        assertEquals("5683", JmpNumberFilter.keypadDigits("LOVE"))
        assertEquals("539", JmpNumberFilter.keypadDigits("KEY"))
        assertEquals(listOf(loveTel), JmpNumberFilter.refine(list, "LOVE"))
        assertEquals(listOf(keyTel), JmpNumberFilter.refine(list, "~KEY"))
        assertEquals(listOf(keyTel), JmpNumberFilter.refine(list, "-0420"))
        assertEquals(listOf(keyTel), JmpNumberFilter.refine(list, "0420$"))
        assertEquals(listOf(plainTel), JmpNumberFilter.refine(list, "Tampa"))

        assertTrue(JmpNumberFilter.hasPremium(list))
        assertEquals(listOf(loveTel, plainTel), JmpNumberFilter.standardOnly(list, true))
        assertEquals(list, JmpNumberFilter.standardOnly(list, false))
    }

    @Test fun standard_only_chip_and_clear_buttons_work_in_picker() {
        val loveTel = JmpTel("+13055683101", "+1 (305) 568-3101", "Miami, FL", "")
        val premTel = JmpTel("+13055390420", "+1 (305) 539-0420", "Miami, FL", "+$50.00")
        rule.setContent {
            KeylineTheme {
                GnPickScreen(
                    search = { listOf(loveTel, premTel) }, country = "US", region = "FL", areaCode = "305",
                    onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {},
                    payOpener = LinkOpener {},
                )
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-count").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("2 numbers")
        rule.onNodeWithTag("kl-gn-standard-only").assertExists().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("1 number")
        rule.onNodeWithTag("kl-gn-standard-only").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("2 numbers")

        // Refine + clear × button
        rule.onNodeWithTag("kl-gn-refine").performTextInput("LOVE")
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("1 number")
        rule.onNodeWithTag("kl-gn-refine-clear").assertExists().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("2 numbers")
    }
}

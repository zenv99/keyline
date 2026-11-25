package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineSearchScreen
import pc.android.home.isDirectoryQuery
import pc.android.home.searchActionLabel
import pc.android.net.RelayUsernameDirectory
import pc.discovery.KeylineSearch
import pc.discovery.KeylineSearch.Result
import pc.identity.*
import java.io.File

/** Search-to-connect on the phone: listing publish/withdraw over fake relays, then the search screen and its buttons. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SearchToConnectTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun repo() = IdentityRepository(File(ctx.noBackupFilesDir, "s" + System.nanoTime()), SoftWrapper())
    private fun dir(vararg r: FakeRelay) = RelayUsernameDirectory(r.indices.map { "wss://fake$it" }, null, attempts = 1, backoffMs = 1, deadlineMs = 5_000,
        connect = { url, _ -> r[url.removePrefix("wss://fake").toInt()].session() })
    private val now get() = System.currentTimeMillis() / 1000
    private val link = "simplex:/contact#/?v=2-7&smp=smp%3A%2F%2Fexample%2Fz"

    @Test fun public_profile_is_listed_found_and_withdrawn_when_anonymous() {
        val relay = FakeRelay(); val d = dir(relay); val repo = repo(); val s = repo.create()
        UsernameSync.onAppOpen(null, repo, publicProfile = true, handle = "zen.357", contactLink = link, dirFactory = { d })
        val search = KeylineSearch({ f -> d.query(f) })
        val p = (search.search("@zen.357", now) as Result.Found).people.single()
        assertEquals(s.publicKey, p.identity); assertEquals(link, p.contactLink); assertTrue(p.canConnect)
        assertEquals(NumberFormat.displayHint(s.hint), p.keylineId)
        // Same person by Keyline ID, with their name.
        assertEquals("zen.357", (search.search(NumberFormat.displayHint(s.hint), now) as Result.Found).people.single().username)

        // Unchanged link: the listing isn't re-signed on the next open (the username claim is re-sent every open while Public).
        val before = relay.publishes; val listedAt = repo.listing()!!.publishedAt
        UsernameSync.onAppOpen(null, repo, true, "zen.357", contactLink = link, dirFactory = { d })
        assertEquals(listedAt, repo.listing()!!.publishedAt)
        // Renewed after RENEW_AFTER.
        UsernameSync.onAppOpen(null, repo, true, "zen.357", now = now + UsernameSync.RENEW_AFTER + 60, contactLink = link, dirFactory = { d })
        assertTrue(relay.publishes > before)

        // Anonymous: a newer empty record replaces it; search no longer offers Message/Call.
        UsernameSync.onAppOpen(null, repo, publicProfile = false, handle = null, now = now + UsernameSync.RENEW_AFTER + 120, dirFactory = { d })
        val w = (search.search("@zen.357", now + UsernameSync.RENEW_AFTER + 180) as Result.Found).people.single()
        assertEquals(KeylineSearch.Listing.WITHDRAWN, w.listing); assertFalse(w.canConnect)
        assertEquals("", repo.listing()!!.link)
        // Public again: listed again.
        UsernameSync.onAppOpen(null, repo, true, "zen.357", now = now + UsernameSync.RENEW_AFTER + 240, contactLink = link, dirFactory = { d })
        assertTrue((search.search("@zen.357", now + UsernameSync.RENEW_AFTER + 300) as Result.Found).people.single().canConnect)
    }

    @Test fun offline_relays_queue_the_listing_and_search_reports_offline() {
        val down = FakeRelay(up = false); val d = dir(down); val repo = repo(); repo.create()
        UsernameSync.onAppOpen(null, repo, true, "zen.357", contactLink = link, dirFactory = { d })
        assertTrue(repo.outbox().any { it.tag("d")!!.startsWith("pc-reach:") })
        assertEquals(Result.Offline, KeylineSearch({ f -> d.query(f) }).search("@zen.357", now))
        // Relay back: the next open delivers the queued listing.
        down.up = true
        UsernameSync.onAppOpen(null, repo, true, "zen.357", contactLink = link, dirFactory = { d })
        assertTrue(down.events.any { it.tag("d")!!.startsWith("pc-reach:") })
    }

    @Test fun no_address_link_means_nothing_listed() {
        val relay = FakeRelay(); val d = dir(relay); val repo = repo(); repo.create()
        UsernameSync.onAppOpen(null, repo, true, "zen.357", contactLink = null, dirFactory = { d })
        assertTrue(relay.events.none { it.tag("d")!!.startsWith("pc-reach:") })
        assertNull(repo.listing())
    }

    @Test fun directory_queries_are_recognised() {
        assertTrue(isDirectoryQuery("@zen.357")); assertTrue(isDirectoryQuery("+0 1234 5678 9012 3456")); assertTrue(isDirectoryQuery("1234567890123456"))
        assertFalse(isDirectoryQuery("zen")); assertFalse(isDirectoryQuery("@")); assertFalse(isDirectoryQuery("mom 2"))
        assertEquals("Find @zen.357 in the directory", searchActionLabel("@zen.357"))
        assertEquals("Find Keyline ID +0 1234 5678 9012 3456", searchActionLabel("+0 1234 5678 9012 3456"))
    }

    private fun person(listing: KeylineSearch.Listing = KeylineSearch.Listing.OK, name: String = "zen.357"): KeylineSearch.Person {
        val id = IdentityKeyPair.generate().publicKey
        return KeylineSearch.Person(id, "+0 1234 5678 9012 3452", name, if (listing == KeylineSearch.Listing.OK) link else null, listing, now - 3600, now + 30 * 86_400)
    }

    @Test fun found_person_offers_message_and_call() {
        val p = person(); var messaged: KeylineSearch.Person? = null; var called: KeylineSearch.Person? = null
        rule.setContent { KeylineSearchScreen("@zen.357", { Result.Found("@zen.357", listOf(p), false) }, { messaged = it }, { called = it }, {}) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-dir-person").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-dir-name").assertTextContains("@zen.357", substring = true)
        rule.onNodeWithTag("kl-dir-id").assertTextContains("+0 1234 5678 9012 3452", substring = true)
        rule.onNodeWithTag("kl-dir-message").performClick(); assertSame(p, messaged)
        rule.onNodeWithTag("kl-dir-call").performClick(); assertSame(p, called)
        assertTrue(rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty()) // link text never shown
    }

    @Test fun withdrawn_person_has_no_buttons_and_contested_is_flagged() {
        rule.setContent { KeylineSearchScreen("@same.name", { Result.Found("@same.name", listOf(person(KeylineSearch.Listing.WITHDRAWN, "same.name"), person(name = "same.name")), true) }, {}, {}, {}) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-dir-person").fetchSemanticsNodes().size == 2 }
        rule.onNodeWithTag("kl-dir-contested").assertExists()
        rule.onNodeWithTag("kl-dir-cant-connect").assertExists()
        assertEquals(1, rule.onAllNodesWithTag("kl-dir-message").fetchSemanticsNodes().size)
    }

    @Test fun superseded_offline_and_not_found_states() {
        val asked = mutableListOf<String>(); var offlineOnce = true
        rule.setContent { KeylineSearchScreen("@zen.357", { q -> asked += q
            when {
                q == "@zen.357" -> Result.Superseded("zen.357", "zen.keyline")
                q == "@zen.keyline" && offlineOnce -> { offlineOnce = false; Result.Offline }
                else -> Result.NotFound(q)
            } }, {}, {}, {}) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-dir-superseded").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-dir-new-name").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-dir-offline").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-dir-retry").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-dir-notfound").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("@zen.357", "@zen.keyline", "@zen.keyline"), asked)
    }

    @Test fun stale_and_invalid_states() {
        rule.setContent { KeylineSearchScreen("@old.name", { q -> if (q == "@old.name") Result.Stale("@old.name") else Result.Invalid("That Keyline ID isn't valid.") }, {}, {}, {}) }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-dir-stale").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-dir-input").performTextClearance(); rule.onNodeWithTag("kl-dir-input").performTextInput("+0 1111")
        rule.onNodeWithTag("kl-dir-go").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-dir-invalid").fetchSemanticsNodes().isNotEmpty() }
    }
}

package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineUsernameScreen
import pc.android.net.RelaySession
import pc.android.net.RelayUsernameDirectory
import pc.discovery.Directory
import pc.identity.*
import java.io.File

/** In-memory NIP-01/NIP-33 relay: addressable events are replaced per (pubkey, kind, d). No network. */
class FakeRelay(var up: Boolean = true, val replaces: Boolean = true) {
    val events = mutableListOf<NostrEvent>(); var publishes = 0
    fun session() = object : RelaySession {
        init { if (!up) throw pc.discovery.RelayException("down") }
        override fun publish(ev: NostrEvent): Boolean { publishes++
            if (replaces) events.removeAll { it.pubkey == ev.pubkey && it.kind == ev.kind && it.tag("d") == ev.tag("d") }
            events += ev; return true }
        override fun query(filter: JsonObject): List<NostrEvent> {
            val d = filter["#d"]?.jsonArray?.map { it.jsonPrimitive.content }; val t = filter["#t"]?.jsonArray?.map { it.jsonPrimitive.content }
            val a = filter["authors"]?.jsonArray?.map { it.jsonPrimitive.content }
            return events.filter { e -> (d == null || e.tag("d") in d) && (t == null || e.tags.any { it[0] == "t" && it[1] in t }) && (a == null || e.pubkey in a) }
        }
        override fun close() {}
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class EditableUsernameTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun repo() = IdentityRepository(File(ctx.noBackupFilesDir, "u" + System.nanoTime()), SoftWrapper())
    private fun dir(vararg r: FakeRelay) = RelayUsernameDirectory(r.indices.map { "wss://fake$it" }, null, attempts = 2, backoffMs = 1, deadlineMs = 5_000,
        connect = { url, _ -> r[url.removePrefix("wss://fake").toInt()].session() })
    private val now get() = System.currentTimeMillis() / 1000

    @Test fun change_publishes_new_then_releases_old() {
        val a = FakeRelay(); val b = FakeRelay(); val d = dir(a, b); val repo = repo(); val s = repo.load() ?: repo.create()
        assertTrue(repo.changeUsername(s, "@Zen.357", d) is IdentityRepository.UsernameChange.Changed) // first claim (onboarding path)
        assertEquals(UsernameResolver.Status.UNIQUE, d.lookup("zen.357", now).status)
        val r = repo.changeUsername(s, "zen.keyline", d) as IdentityRepository.UsernameChange.Changed
        assertTrue(r.published); assertEquals(true, r.oldReleased); assertFalse(r.queued)
        assertEquals("zen.keyline", repo.settings().username!!.username)
        assertEquals(UsernameResolver.Status.NOT_FOUND, d.lookup("zen.357", now).status)
        assertEquals(s.publicKey, d.lookup("zen.keyline", now).claimants.single().identity)
        // the old name is reserved for 30 days: nobody else can take it straight away
        val other = repo(); val o = other.create()
        val refused = other.changeUsername(o, "zen.357", d)
        assertTrue(refused is IdentityRepository.UsernameChange.Failed); assertTrue((refused as IdentityRepository.UsernameChange.Failed).why.contains("reserved"))
        assertEquals(UsernameResolver.Status.NOT_FOUND, d.lookup("zen.357", now).status)
    }

    @Test fun taken_or_unreachable_keeps_old_name() {
        val a = FakeRelay(); val d = dir(a)
        val other = repo(); other.changeUsername(other.create(), "maya.k", d)
        val repo = repo(); val s = repo.create(); repo.changeUsername(s, "zen.357", d)
        val t = repo.changeUsername(s, "maya.k", d)
        assertTrue(t is IdentityRepository.UsernameChange.Failed); assertTrue((t as IdentityRepository.UsernameChange.Failed).why.contains("taken"))
        a.up = false
        assertTrue(repo.changeUsername(s, "zen.new", d) is IdentityRepository.UsernameChange.Failed)
        assertEquals("zen.357", repo.settings().username!!.username)
        assertTrue(repo.changeUsername(s, "a", d) is IdentityRepository.UsernameChange.Failed)       // same rules as onboarding
        assertTrue(repo.changeUsername(s, "admin", d) is IdentityRepository.UsernameChange.Failed)
    }

    @Test fun failed_release_is_queued_and_flushed_later() {
        val a = FakeRelay(); val d = dir(a); val repo = repo(); val s = repo.create()
        repo.changeUsername(s, "zen.357", d)
        // publish of the new claim works, then the relay drops before the release goes out
        var calls = 0
        val flaky = object : UsernameDirectory by d { override fun publish(ev: NostrEvent): Int = if (++calls == 1) d.publish(ev) else 0 }
        val r = repo.changeUsername(s, "zen.keyline", flaky) as IdentityRepository.UsernameChange.Changed
        assertEquals(false, r.oldReleased); assertTrue(r.queued); assertEquals(1, repo.outbox().size)
        assertEquals("pc-release", repo.outbox().single().tags.first { it[0] == "pc-release" }[0])
        assertEquals(0, repo.flushOutbox(d)); assertTrue(repo.outbox().isEmpty())
        assertEquals(UsernameResolver.Status.NOT_FOUND, d.lookup("zen.357", now).status)
    }

    @Test fun no_relay_acks_on_first_claim_is_queued() {
        val a = FakeRelay(up = false); val d = dir(a); val repo = repo(); val s = repo.create()
        repo.claimUsername(s, "zen.357")
        assertEquals(false, repo.publishCurrentUsername(s, d)); assertEquals(1, repo.outbox().size)
        a.up = true; assertEquals(0, repo.flushOutbox(d)); assertEquals(UsernameResolver.Status.UNIQUE, d.lookup("zen.357", now).status)
    }

    @Test fun onboarding_claims_shown_handle_only_when_public() {
        val a = FakeRelay(); val d = dir(a); val repo = repo(); val s = repo.create()
        UsernameSync.onAppOpen(null, repo, publicProfile = false, handle = "zen")
        assertNull(repo.settings().username); assertEquals(0, a.publishes)
        assertEquals("zen", repo.ensureUsername(s, "zen", d)); assertEquals(1, a.events.size)
    }

    @Test fun anonymous_change_is_local_only() {
        val repo = repo(); val s = repo.create(); repo.claimUsername(s, "zen.357")
        val r = repo.changeUsername(s, "zen.keyline", null) as IdentityRepository.UsernameChange.Changed
        assertFalse(r.published); assertNull(r.oldReleased); assertTrue(repo.outbox().isEmpty())
    }

    @Test fun lookup_merges_relays_newest_claim_wins() {
        val a = FakeRelay(replaces = false); val b = FakeRelay(); val repo = repo(); val s = repo.create()
        repo.changeUsername(s, "zen.357", dir(a, b)); repo.changeUsername(s, "zen.keyline", dir(a, b))
        assertEquals(2, a.events.count { it.tag("d") == "pc-user:zen.357" }) // non-replacing relay keeps both
        assertEquals(UsernameResolver.Status.NOT_FOUND, dir(a).lookup("zen.357", now).status)
        assertEquals(UsernameResolver.Status.NOT_FOUND, dir(b).lookup("zen.357", now).status)
    }

    @Test fun edit_screen_validates_and_confirms() {
        var saved: String? = null
        rule.setContent { KeylineUsernameScreen("zen.357", publishing = true, busy = false, error = null, done = null, onSave = { saved = it }, onBack = {}) }
        rule.onNodeWithTag("kl-username-current").assertTextContains("@zen.357", substring = true)
        rule.onNodeWithTag("kl-username-save").assertIsNotEnabled() // unchanged
        rule.onNodeWithTag("kl-username-input").performTextClearance(); rule.onNodeWithTag("kl-username-input").performTextInput("9zen")
        rule.onNodeWithText("Start with a letter.").assertExists(); rule.onNodeWithTag("kl-username-save").assertIsNotEnabled()
        rule.onNodeWithTag("kl-username-input").performTextClearance(); rule.onNodeWithTag("kl-username-input").performTextInput("Zen.Keyline")
        rule.onNodeWithTag("kl-username-save").performClick()
        rule.onNodeWithText("someone else may claim it", substring = true).assertExists()
        rule.onNodeWithText("will need your new name", substring = true).assertExists()
        rule.onNodeWithTag("kl-username-confirm").performClick()
        assertEquals("zen.keyline", saved)
    }
}

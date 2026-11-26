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
import pc.android.UsernameSync.Status
import pc.android.home.KeylineUsernameScreen
import pc.android.net.RelayUsernameDirectory
import pc.discovery.Directory
import pc.identity.*
import java.io.File

/** Zen's "search for my username fails" bug (25 Nov 2026): publish on Public, confirm on 2 relays, show status, duplicates. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class DirectoryStatusTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun repo() = IdentityRepository(File(ctx.noBackupFilesDir, "d" + System.nanoTime()), SoftWrapper())
    private fun dir(vararg r: FakeRelay) = RelayUsernameDirectory(r.indices.map { "wss://fake$it" }, null, attempts = 1, backoffMs = 1, deadlineMs = 5_000,
        connect = { url, _ -> r[url.removePrefix("wss://fake").toInt()].session() })
    private val now get() = System.currentTimeMillis() / 1000

    @Test fun unit_tests_never_reach_the_public_relays() {
        assertEquals(0, UsernameSync.directory(repo().also { it.create() }).relayCount)
    }

    @Test fun name_set_while_anonymous_is_published_as_soon_as_profile_is_public() {
        val a = FakeRelay(); val b = FakeRelay(); val d = dir(a, b); val repo = repo(); val s = repo.create()
        assertTrue(repo.changeUsername(s, "ada.local", null) is IdentityRepository.UsernameChange.Changed) // Anonymous: local only
        UsernameSync.onAppOpen(null, repo, publicProfile = false, handle = "@ada.local", dirFactory = { d })
        assertEquals(Status.Anonymous, UsernameSync.status.value); assertEquals(UsernameResolver.Status.NOT_FOUND, d.lookup("ada.local", now).status)
        UsernameSync.onAppOpen(null, repo, publicProfile = true, handle = "@ada.local", dirFactory = { d })
        assertEquals(Status.Discoverable("ada.local", 2), UsernameSync.status.value)
        assertEquals(s.publicKey, d.lookup("ada.local", now).winner!!.identity)
        assertEquals(1, a.events.count { it.tag("d") == "pc-user:ada.local" }); assertEquals(1, b.events.count { it.tag("d") == "pc-user:ada.local" })
    }

    @Test fun relay_drop_is_repaired_on_next_open() {
        val a = FakeRelay(); val b = FakeRelay(); val d = dir(a, b); val repo = repo(); val s = repo.create()
        repo.changeUsername(s, "ada.repair", d)
        a.events.clear(); b.events.clear() // relays lost the claim
        UsernameSync.onAppOpen(null, repo, publicProfile = true, handle = "@ada.repair", dirFactory = { d })
        assertEquals(Status.Discoverable("ada.repair", 2), UsernameSync.status.value)
        assertEquals(UsernameResolver.Status.UNIQUE, d.lookup("ada.repair", now).status)
    }

    @Test fun offline_or_one_relay_is_reported_and_retried() {
        val a = FakeRelay(up = false); val b = FakeRelay(up = false); val d = dir(a, b); val repo = repo(); val s = repo.create()
        repo.changeUsername(s, "ada.retry", null)
        UsernameSync.onAppOpen(null, repo, publicProfile = true, handle = "@ada.retry", dirFactory = { d })
        assertTrue(UsernameSync.status.value is Status.Failed); assertTrue(repo.outbox().isNotEmpty())
        a.up = true
        UsernameSync.retry()
        assertTrue((UsernameSync.status.value as Status.Failed).why.contains("Only 1"))
        b.up = true
        UsernameSync.retry()
        assertEquals(Status.Discoverable("ada.retry", 2), UsernameSync.status.value)
        assertTrue(repo.outbox().isEmpty())
    }

    @Test fun taken_name_is_reported_never_silently() {
        val a = FakeRelay(); val b = FakeRelay(); val d = dir(a, b)
        val first = repo(); val f = first.create(); first.changeUsername(f, "ada.taken", d)
        val me = repo(); val s = me.create()
        // Settings refuses the change...
        assertTrue(me.changeUsername(s, "ada.taken", d) is IdentityRepository.UsernameChange.Failed)
        // ...and if the profile shows that handle (onboarding derived it), status says it is taken instead of failing silently.
        UsernameSync.onAppOpen(null, me, publicProfile = true, handle = "@ada.taken", dirFactory = { d })
        assertEquals(Status.Taken("ada.taken"), UsernameSync.status.value)
        assertNull(me.settings().username)
    }

    @Test fun two_keys_same_name_earliest_wins_and_later_is_ignored() {
        val a = FakeRelay(); val b = FakeRelay(); val d = dir(a, b)
        val first = repo(); val f = first.create(); first.changeUsername(f, "ada.dup", d)
        // A racing/malicious key publishes a later claim straight to the relays (skipping the app's refusal).
        val evil = repo(); val e = evil.create(); val bind = KeyBinding.create(e.identity, e.nostrSecret, SeqCounter(), now)
        val late = Directory.usernameEvent(e.nostrSecret, UsernameClaim.create(e.identity, "ada.dup", SeqCounter(), now + 5), bind, now + 5)
        d.publish(late)
        val r = d.lookup("ada.dup", now + 10)
        assertEquals(f.publicKey, r.winner!!.identity); assertEquals(1, r.ignoredCount)
        UsernameSync.onAppOpen(null, first, publicProfile = true, handle = "@ada.dup", dirFactory = { d })
        assertEquals(Status.Discoverable("ada.dup", 2), UsernameSync.status.value) // the first owner keeps it
        UsernameSync.onAppOpen(null, evil, publicProfile = true, handle = "@ada.dup", dirFactory = { d })
        assertEquals(Status.Taken("ada.dup"), UsernameSync.status.value)
    }

    @Test fun username_screen_shows_status_and_retry() {
        var retried = 0
        rule.setContent { KeylineUsernameScreen("ada.retry", publishing = true, busy = false, error = null, done = null, onSave = {}, onBack = {},
            directoryStatus = Status.Failed("ada.retry", "Couldn't reach the directory servers."), onRetry = { retried++ }) }
        rule.onNodeWithTag("kl-dir-status-text").assertTextContains("Couldn't reach", substring = true)
        rule.onNodeWithTag("kl-dir-status-retry").performClick(); assertEquals(1, retried)
    }

    @Test fun username_screen_says_discoverable() {
        rule.setContent { KeylineUsernameScreen("ada.ok", publishing = true, busy = false, error = null, done = null, onSave = {}, onBack = {},
            directoryStatus = Status.Discoverable("ada.ok", 3)) }
        rule.onNodeWithTag("kl-dir-status-text").assertTextContains("@ada.ok is discoverable", substring = true)
    }
}

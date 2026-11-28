package pc.android

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.identity.*
import java.io.File
import java.nio.file.Files

/**
 * 1.1.0 (27 Nov 2026): usernames removed. Upgrades from builds that had a @username keep working, nothing about the old
 * name is kept or sent, and invites/backups from older builds still open.
 */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], application = android.app.Application::class)
class UsernamesRemoved110Test {
    private object Plain : SeedWrapper { override fun wrap(plain: ByteArray) = plain; override fun unwrap(wrapped: ByteArray) = wrapped
        override val hardwareBacked = false; override val strongBox = false }
    private fun dir() = Files.createTempDirectory("kl110").toFile()

    @Test fun legacy_settings_with_a_username_slot_still_load_and_the_slot_is_dropped_on_save() {
        val d = dir(); val repo = IdentityRepository(d, Plain); repo.create()
        // settings.v1 as written by 1.0.x with a claim in the first slot (opaque here: it is skipped, never decoded).
        File(d, "settings.v1").writeBytes(CanonicalWriter("pc-android-settings-v1").opt("bGVnYWN5LWNsYWlt").strList(listOf("wss://relay.example.invalid"))
            .opt(null).u8(0).opt("simplex:/contact#x").opt(null).opt(null).opt(null).opt("123").toByteArray())
        val st = repo.settings()
        assertEquals(123L, st.backupDoneAt)
        repo.saveSettings(st)
        val text = String(File(d, "settings.v1").readBytes(), Charsets.ISO_8859_1)
        assertFalse(text.contains("bGVnYWN5LWNsYWlt"))
        assertFalse(text.contains("wss://relay.example.invalid"))
        assertFalse(text.contains("simplex:/contact#x"))
        assertEquals(st, repo.settings())
        assertEquals(123L, repo.settings().backupDoneAt)
    }

    @Test fun leftover_outbox_and_listing_from_username_builds_are_deleted_never_sent() {
        val d = dir(); val repo = IdentityRepository(d, Plain); repo.create()
        File(d, "outbox.v1").writeText("old signed claim"); File(d, "listing.v1").writeText("old listing")
        assertNotNull(repo.load())
        assertFalse(File(d, "outbox.v1").exists()); assertFalse(File(d, "listing.v1").exists())
    }

    @Test fun restoring_an_old_backup_with_a_username_keeps_the_identity_and_drops_the_name() {
        val a = IdentityRepository(dir(), Plain); val s = a.create()
        val seed = s.identity.exportSeed()
        val pass = "a long passphrase 42".toCharArray()
        val file = BackupCodec.encrypt(pass, BackupPayload(seed, s.nostrSecret.copyOf(), s.counter.current, s.createdAt, emptyList(), username = "maya_demo"))
        val bd = dir(); val b = IdentityRepository(bd, Plain)
        assertEquals(s.publicKey, b.restore(file, pass).publicKey)
        bd.listFiles()!!.forEach { f -> assertFalse(f.name, String(f.readBytes(), Charsets.ISO_8859_1).contains("maya_demo")) }
    }

    @Test fun new_backups_carry_no_username() {
        val a = IdentityRepository(dir(), Plain); val s = a.create(); val pass = "a long passphrase 42".toCharArray()
        assertNull(BackupCodec.decrypt(pass, a.exportBackup(s, pass)).username)
    }

    @Test fun old_invite_text_with_a_trailing_name_still_parses_and_the_name_is_ignored() {
        val k = IdentityKeyPair.generate(); val inv = pc.inbox.Invite.create(k, System.currentTimeMillis() / 1000)
        val p = pc.inbox.Invite.parse(inv.toText() + ":maya_demo")!!
        assertEquals(k.publicKey, p.first); assertNotNull(p.second)
        assertFalse(inv.toText().contains("maya"))
    }

    // Found on the emulator 27 Nov (REAL-a-06-contacts.png): the search box still said "Search public @users".
    @Test fun search_placeholder_does_not_mention_usernames() {
        val p = pc.android.home.SEARCH_PLACEHOLDER
        assertFalse(p, p.contains("@")); assertFalse(p, p.contains("user", ignoreCase = true)); assertFalse(p, p.contains("public", ignoreCase = true))
    }
}

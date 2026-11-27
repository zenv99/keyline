package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.identity.BackupException
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Keyline 1.3.7: back stack (tabs, Numbers sub-pages, modal over home) and the single-file backup round trip. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Keyline137Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    // Keyline 2.0: Get a number is hidden in the app (KeylineFeatures.GET_A_NUMBER off); these tests still cover the hidden code.
    @org.junit.Before fun showHiddenGetANumber() { pc.android.KeylineFeatures.getANumberForTests = true }
    @org.junit.After fun hideGetANumberAgain() { pc.android.KeylineFeatures.getANumberForTests = false }
    private fun back() = rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
    private fun handled() = rule.runOnIdle { rule.activity.onBackPressedDispatcher.hasEnabledCallbacks() }

    @Test fun back_targets() {
        assertNull(homeBackTarget(HomeTab.CHATS))
        listOf(HomeTab.CALLS, HomeTab.NUMBERS, HomeTab.CONTACTS).forEach { assertEquals(HomeTab.CHATS, homeBackTarget(it)) }
        assertNull(numbersBackTarget(NumbersPage.HOME))
        NumbersPage.values().filter { it != NumbersPage.HOME }.forEach { assertEquals(NumbersPage.HOME, numbersBackTarget(it)) }
    }

    @Test fun numbers_subpage_back_goes_to_numbers_home_then_not_consumed() {
        rule.setContent { KeylineTheme { NumbersTab(initialPage = "partners", orderStore = NumberOrderStore(File(rule.activity.cacheDir, "n" + System.nanoTime()))) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-get-number").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(handled())
        back()
        rule.onNodeWithTag("kl-numbers-tab").assertExists()
        assertFalse("Numbers home must not consume back", handled())
    }

    /** Same wiring as HomeHost: tab BackHandler + a modal stack whose top entry registers its own handler. */
    @Test fun tabs_back_to_chats_modal_first_root_exits() {
        var tab by mutableStateOf(HomeTab.CALLS)
        val modals = mutableStateListOf<String>()
        rule.setContent {
            androidx.activity.compose.BackHandler(enabled = homeBackTarget(tab) != null) { tab = homeBackTarget(tab) ?: HomeTab.CHATS }
            Text("tab:" + tab.name)
            modals.forEach { m -> key(m) { androidx.activity.compose.BackHandler { modals.remove(m) }; Text("modal:$m") } }
        }
        rule.runOnIdle { modals.add("profile") }
        back()   // the modal is on top: it closes, the tab stays
        rule.onNodeWithText("modal:profile").assertDoesNotExist(); rule.onNodeWithText("tab:CALLS").assertExists()
        back()   // Calls -> Chats
        rule.onNodeWithText("tab:CHATS").assertExists()
        assertFalse("root Chats lets the app close", handled())
        rule.runOnIdle { tab = HomeTab.CONTACTS }; back(); rule.onNodeWithText("tab:CHATS").assertExists()
    }

    @Test fun backup_roundtrip_identity_chats_contacts_media() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val base = File(ctx.noBackupFilesDir, "b" + System.nanoTime()); base.mkdirs()
        val repo = IdentityRepository(File(base, "id"), SoftWrapper())
        val s = repo.create()
        // A chat archive shaped like the core's export: both databases, a large media file, wallpapers.
        val chatDb = Random(1).nextBytes(300_000); val agentDb = Random(2).nextBytes(120_000); val media = Random(3).nextBytes(6 * 1024 * 1024)
        val archive = File(base, "simplex-chat.zip")
        ZipOutputStream(archive.outputStream()).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("simplex_v1_chat.db", chatDb); put("simplex_v1_agent.db", agentDb); put("simplex_v1_files/photo.jpg", media); put("simplex_v1_assets/wallpapers/w.png", byteArrayOf(1, 2, 3))
        }
        val pass = "Correct-Horse-Battery-Staple-42!"
        KeylineFullBackup.addIdentityInPlace(archive, KeylineFullBackup.identityBlob(repo, pass.toCharArray())!!)
        assertEquals(listOf("simplex_v1_chat.db", "simplex_v1_agent.db", "simplex_v1_files/photo.jpg", "simplex_v1_assets/wallpapers/w.png", KeylineFullBackup.IDENTITY_ENTRY),
            KeylineFullBackup.entries(archive))
        ZipFile(archive).use { z ->
            assertArrayEquals(chatDb, z.getInputStream(z.getEntry("simplex_v1_chat.db")).readBytes())
            assertArrayEquals(agentDb, z.getInputStream(z.getEntry("simplex_v1_agent.db")).readBytes())
            assertArrayEquals(media, z.getInputStream(z.getEntry("simplex_v1_files/photo.jpg")).readBytes())
        }
        // identity entry is not readable without the password
        val blob = KeylineFullBackup.readIdentity(archive)!!
        assertFalse(String(blob, Charsets.ISO_8859_1).contains(s.publicKey.fullNumber))
        // new phone
        val repo2 = IdentityRepository(File(base, "id2"), SoftWrapper())
        try { KeylineFullBackup.restoreIdentity(repo2, archive, "wrong-password-123456".toCharArray()); fail() } catch (e: BackupException) {}
        val r = KeylineFullBackup.restoreIdentity(repo2, archive, pass.toCharArray())
        assertTrue(r.identity)
        assertEquals(s.publicKey, repo2.load()!!.publicKey)
        // adding again replaces the entry (no duplicates)
        KeylineFullBackup.addIdentityInPlace(archive, KeylineFullBackup.identityBlob(repo2, pass.toCharArray())!!)
        assertEquals(1, KeylineFullBackup.entries(archive).count { it == KeylineFullBackup.IDENTITY_ENTRY })
        // an older backup (no identity entry) still restores chats; identity reports false
        val old = File(base, "old.zip"); ZipOutputStream(old.outputStream()).use { z -> z.putNextEntry(ZipEntry("simplex_v1_chat.db")); z.write(chatDb); z.closeEntry() }
        assertFalse(KeylineFullBackup.restoreIdentity(IdentityRepository(File(base, "id3"), SoftWrapper()), old, pass.toCharArray()).identity)
    }
}

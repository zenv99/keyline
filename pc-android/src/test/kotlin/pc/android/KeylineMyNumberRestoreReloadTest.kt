package pc.android

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineCompleteBackup
import pc.android.home.KeylineFullBackup
import pc.android.phonelink.jmp.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Next release: My Number texts and calls are restored from a backup, but a line already loaded in memory (fresh install
 * that reached home, or the background service) kept the empty lists it read before the restore. My Number then showed no
 * texts or calls, and the next new text or call saved that old list over the restored history.
 */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class KeylineMyNumberRestoreReloadTest {
    private val pass = "synthetic-backup-pass"

    private class Phone(val root: File) {
        val nb = File(root, "no_backup").also { it.mkdirs() }
        val jmp = SoftWrapper(); val pl = SoftWrapper(); val plus = SoftWrapper(); val book = SoftWrapper(); val mesh = SoftWrapper(); val bridge = SoftWrapper()
        fun backup() = KeylineCompleteBackup(nb, { jmp }, { pl }, { plus }, { book }, { mesh }, { bridge })
    }

    private fun phone(name: String): Phone {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Phone(File(ctx.noBackupFilesDir, "mnr-$name-" + System.nanoTime()).also { it.mkdirs() })
    }

    private fun chatArchive(dir: File): File {
        val a = File(dir, "backup.zip")
        ZipOutputStream(a.outputStream()).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("simplex_v1_chat.db", ByteArray(2000) { 1 }); put("simplex_v1_agent.db", ByteArray(800) { 2 })
        }
        return a
    }

    private fun client(dir: File, w: SoftWrapper) =
        JmpClient(FakeJmpStream(), JmpVault(dir, w), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true })

    /** Old phone: My Number sign-in, texts, calls, a picture, and a second line with its own texts and calls. */
    private fun fillOldPhone(p: Phone) {
        val jmpDir = File(p.nb, "jmp").also { it.mkdirs() }
        val acc = JmpAccount("synthuser@jabber.fr", "synthetic-pass-123")
        val v = JmpVault(jmpDir, p.jmp)
        v.saveAccount(acc)
        v.saveTexts(listOf(
            JmpText("t1", "+15550001111", false, "hello synthetic", 1_000, JmpText.State.RECEIVED),
            JmpText("t2", "+15550001111", true, "reply synthetic", 2_000, JmpText.State.SENT),
        ))
        v.saveCalls(listOf(
            JmpCallEntry("c1", "+15550001111", JmpCallEntry.Dir.MISSED, 3_000),
            JmpCallEntry("c2", "+15550001111", JmpCallEntry.Dir.OUT, 4_000, 42),
        ))
        val two = JmpVault(File(jmpDir, "line-two").also { it.mkdirs() }, p.jmp)
        two.saveTexts(listOf(JmpText("t3", "+15550002222", true, "second line", 5_000, JmpText.State.SENT)))
        two.saveCalls(listOf(JmpCallEntry("c3", "+15550002222", JmpCallEntry.Dir.IN, 6_000, 7)))
        JmpMultiVault(jmpDir, p.jmp).saveLines(listOf(JmpLine("primary", acc, "+15559990000"), JmpLine("two", JmpAccount("second@jabber.fr", "synthetic-pass-456"), "+15559990001")))
        File(jmpDir, "jmp-media").mkdirs(); File(jmpDir, "jmp-media/dl_t1.img").writeBytes(byteArrayOf(9, 8, 7))
    }

    /** Backup as 2.2.49 writes it: chat archive plus the encrypted data entry, appended in place. */
    private fun backupOf(p: Phone): File {
        val archive = chatArchive(p.root)
        val data = p.backup().exportBlob(pass.toCharArray())
        assertNotNull(data.blob)
        KeylineFullBackup.addEntriesInPlace(archive, mapOf(KeylineCompleteBackup.DATA_ENTRY to data.blob!!))
        assertTrue(KeylineFullBackup.entries(archive).contains(KeylineCompleteBackup.DATA_ENTRY))
        return archive
    }

    private fun restoreInto(p: Phone, archive: File) {
        val staged = p.backup().stage(archive, pass.toCharArray())
        assertTrue(staged.present)
        p.backup().commitStagedAndInvalidate(staged)
    }

    @Test fun loaded_line_shows_restored_texts_and_calls_and_a_new_text_keeps_them() {
        val old = phone("old")
        fillOldPhone(old)
        val archive = backupOf(old)

        // Fresh install that already opened home: the line is loaded while My Number is still empty.
        val new = phone("new")
        val jmpDir = File(new.nb, "jmp").also { it.mkdirs() }
        val c = client(jmpDir, new.jmp)
        val two = client(File(jmpDir, "line-two"), new.jmp)
        assertEquals(0, c.texts.value.size)
        assertEquals(0, c.callLog.value.size)

        restoreInto(new, archive)
        // Disk has the restored history right after the restore.
        assertEquals(2, JmpVault(jmpDir, new.jmp).texts().size)

        c.reloadAfterRestore()
        two.reloadAfterRestore()
        assertEquals(listOf("t1", "t2"), c.texts.value.map { it.id })
        assertEquals(listOf("c1", "c2"), c.callLog.value.map { it.id })
        assertEquals(listOf("t3"), two.texts.value.map { it.id })
        assertEquals(listOf("c3"), two.callLog.value.map { it.id })
        assertNotNull(JmpVault(jmpDir, new.jmp).account())
        assertArrayEquals(byteArrayOf(9, 8, 7), File(jmpDir, "jmp-media/dl_t1.img").readBytes())

        // A new text after the restore is added to the restored history, not written over it.
        c.onMessage("+15550001111@cheogram.com", "new after restore", "t9")
        c.reloadAfterRestore()
        JmpVault(jmpDir, new.jmp).flush()
        val saved = JmpVault(jmpDir, new.jmp).texts().map { it.id }
        assertTrue(saved.toString(), saved.containsAll(listOf("t1", "t2", "t9")))
        // Reopening the app reads the same history from disk.
        assertEquals(3, client(jmpDir, new.jmp).texts.value.size)
        assertEquals(2, client(jmpDir, new.jmp).callLog.value.size)
    }

    @Test fun new_text_before_the_reload_still_keeps_the_restored_history() {
        val old = phone("old2")
        fillOldPhone(old)
        val archive = backupOf(old)
        val new = phone("new2")
        val jmpDir = File(new.nb, "jmp").also { it.mkdirs() }
        val c = client(jmpDir, new.jmp)
        restoreInto(new, archive)
        // No explicit reload: the next change itself must not save the old empty list over the restored texts.
        c.onMessage("+15550001111@cheogram.com", "new after restore", "t9")
        assertTrue(c.texts.value.map { it.id }.toString(), c.texts.value.map { it.id }.containsAll(listOf("t1", "t2", "t9")))
        JmpVault(jmpDir, new.jmp).flush()
        assertTrue(JmpVault(jmpDir, new.jmp).texts().map { it.id }.containsAll(listOf("t1", "t2", "t9")))
        assertEquals(2, c.callLog.value.size)
    }

    @Test fun restore_flow_reloads_my_number_after_commit_and_after_rollback() {
        val root = File(System.getProperty("user.dir"))
        val ui = listOf(
            File(root, "../src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt"),
            File(root, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt"),
        ).first { it.isFile }.readText()
        val commit = ui.indexOf("commitStagedAndInvalidate(stagedData)")
        assertTrue(commit > 0)
        val after = ui.substring(commit, commit + 300)
        assertTrue(after.contains("JmpRuntime.reloadAfterRestore()"))
        assertEquals(2, Regex("journal\\?\\.rollback\\(\\)\\n\\s*runCatching \\{ pc\\.android\\.phonelink\\.jmp\\.JmpRuntime\\.reloadAfterRestore\\(\\) \\}").findAll(ui).count())
    }
}

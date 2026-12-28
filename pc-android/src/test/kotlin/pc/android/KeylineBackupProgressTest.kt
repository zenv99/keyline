package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.home.KeylineBackupRun
import java.io.File

class KeylineBackupProgressTest {
    @Test fun second_tap_is_ignored_until_the_backup_ends() {
        KeylineBackupRun.finish()
        assertTrue(KeylineBackupRun.tryStart())
        assertFalse("a second tap must not start another backup", KeylineBackupRun.tryStart())
        assertTrue(KeylineBackupRun.isRunning())
        KeylineBackupRun.finish()
        assertFalse(KeylineBackupRun.isRunning())
        assertTrue("after it ends a new backup can start", KeylineBackupRun.tryStart())
        KeylineBackupRun.finish()
    }

    @Test fun backup_shows_progress_at_once_and_chat_stop_cannot_hide_it() {
        val root = generateSequence(File(".").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory }
        val ui = File(root, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        val export = ui.substring(ui.indexOf("private fun exportKeylineBackup("), ui.indexOf("private fun importKeylineBackupAndStart("))
        val start = export.indexOf("KeylineBackupRun.tryStart()")
        val shown = export.indexOf("progress.value = true")
        val stop = export.indexOf("stopChatRunBlockStartChat(")
        assertTrue(start in 0 until shown && shown < stop)
        assertTrue("chat stop and start must not control the backup progress", export.contains("stopChatRunBlockStartChat(stopped, chatLastStart, mutableStateOf(false))"))
        val after = export.substring(export.indexOf("val report")).replace("onError(msg)", "")
        assertFalse("every backup error must clear progress", Regex("(?<![A-Za-z])onError\\(").containsMatchIn(after))
        val launcher = ui.substring(ui.indexOf("val saveBackupLauncher"), ui.indexOf("// Plus unlock UI"))
        assertTrue(launcher.contains("backupProgress.value = false") && launcher.contains("KeylineBackupRun.finish()"))
        val db = File(root, "src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views/database/DatabaseView.kt").readText()
        val auth = db.substring(db.indexOf("fun authStopChat"), db.indexOf("private fun stopChat("))
        assertEquals("cancelled unlock clears the backup progress", 2, Regex("KeylineBackupRun\\.finish\\(\\)").findAll(auth).count())
    }

    @Test fun repeated_taps_log_only_one_backup_start() {
        // 2.2.49 log: two "backup start ok" lines per attempt. The guard must run before the start is logged.
        KeylineBackupRun.finish()
        var starts = 0
        repeat(5) { if (KeylineBackupRun.tryStart()) starts++ }
        assertEquals("five taps start one backup", 1, starts)
        KeylineBackupRun.finish()
        val root = generateSequence(File(".").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory }
        val ui = File(root, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        val export = ui.substring(ui.indexOf("private fun exportKeylineBackup("), ui.indexOf("private fun importKeylineBackupAndStart("))
        assertTrue(export.indexOf("KeylineBackupRun.tryStart()") < export.indexOf("KeylineBackupLog.step(\"backup\", \"start\", true)"))
        assertEquals("only one backup entry point", 1, Regex("""exportKeylineBackup\(""").findAll(ui).count() - 1)
    }
}

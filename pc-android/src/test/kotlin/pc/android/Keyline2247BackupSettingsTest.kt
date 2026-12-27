package pc.android

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.home.KeylineBackupSettings
import java.io.File

/** KeyLine 2.2.47: a backup saves the current app settings before it changes the database password. */
class Keyline2247BackupSettingsTest {
    @Test fun settings_are_saved_before_the_password_changes() { runBlocking {
        val steps = mutableListOf<String>()
        val ok = KeylineBackupSettings.saveBeforePasswordChange(dbChanged = false) { steps += "save-settings" }
        if (ok) steps += "change-password"
        assertTrue(ok)
        assertEquals(listOf("save-settings", "change-password"), steps)
    } }

    @Test fun failed_settings_save_stops_before_the_password_changes() { runBlocking {
        val steps = mutableListOf<String>()
        val ok = KeylineBackupSettings.saveBeforePasswordChange(dbChanged = false) { steps += "save-settings"; throw java.io.IOException("closed") }
        if (ok) steps += "change-password"
        assertFalse(ok)
        assertEquals(listOf("save-settings"), steps)
    } }

    @Test fun already_changed_database_is_not_written() { runBlocking {
        var saved = false
        assertTrue(KeylineBackupSettings.saveBeforePasswordChange(dbChanged = true) { saved = true })
        assertFalse(saved)
    } }

    @Test fun backup_screen_saves_settings_before_changing_the_password() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        val src = File(root, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        val b = src.substring(src.indexOf("private fun exportKeylineBackup("), src.indexOf("private fun importKeylineBackupAndStart("))
        val save = b.indexOf("KeylineBackupSettings.saveBeforePasswordChange(chatModel.chatDbChanged.value)")
        val stop = b.indexOf("if (!settingsSaved) {")
        val change = b.indexOf("apiStorageEncryption(current, passphrase)")
        assertTrue(save in 0 until change)
        assertTrue(stop in (save + 1) until change)
        assertTrue(b.substring(stop, change).contains("return@stopChatRunBlockStartChat true"))
        assertTrue(b.contains("apiSaveAppSettings(AppSettings.current.prepareForExport())"))
    }
}

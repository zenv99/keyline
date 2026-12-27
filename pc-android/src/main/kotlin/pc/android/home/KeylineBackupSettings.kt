package pc.android.home

import kotlinx.coroutines.CancellationException

/**
 * KeyLine 2.2.47: before a backup changes the chat database password (which closes the database), save the current
 * app settings into the database, as the normal password change does. Returns false if saving failed; the caller
 * must then stop before changing the password.
 */
object KeylineBackupSettings {
    suspend fun saveBeforePasswordChange(dbChanged: Boolean, saveSettings: suspend () -> Unit): Boolean {
        if (dbChanged) return true
        return try {
            saveSettings()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }
}

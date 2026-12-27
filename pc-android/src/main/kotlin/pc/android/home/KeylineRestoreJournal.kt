package pc.android.home

import java.io.File

/**
 * KeyLine 2.2.47: keeps the data already on this phone while a backup restore replaces it, and puts it back if the
 * restore fails or the app stops midway.
 *
 * Layout under [root] (app-private, not in any backup):
 *   prev/<name>   copy of each managed item as it was before the restore
 *   absent/<name> marker when the item did not exist before the restore
 *   state         PREPARED (copies made, nothing replaced yet) or SWAPPING (replacement started)
 *
 * Recovery on the next app start: if the journal exists, the previous data is put back, unless the restore had fully
 * finished and only cleanup was left (state DONE).
 */
class KeylineRestoreJournal(private val root: File, private val items: Map<String, File>) {
    private val prev = File(root, "prev")
    private val absent = File(root, "absent")
    private val state = File(root, "state")

    /** Copies current data aside. Throws if a copy fails, before anything is replaced. */
    fun prepare() {
        if (root.exists()) recover()
        prev.mkdirs(); absent.mkdirs()
        for ((name, f) in items) {
            if (f.exists()) copyRec(f, File(prev, name)) else File(absent, name).also { it.parentFile?.mkdirs() }.writeText("")
        }
        writeState("PREPARED")
    }

    fun markSwapping() = writeState("SWAPPING")
    fun markDone() = writeState("DONE")

    /** Puts the previous data back and removes the journal. */
    fun rollback() {
        // 2.2.47: previous files come back and cached vault reads are dropped as one step against vault reads and writes.
        pc.android.phonelink.jmp.VaultFileStore.replacingFilesForRestore { rollbackFiles() }
    }

    private fun rollbackFiles() {
        // 2.2.47: a restore that fully finished (state DONE) is kept; only its leftover copies are removed.
        if (runCatching { state.readText().trim() }.getOrDefault("") == "DONE") { discard(); return }
        for ((name, f) in items) {
            val saved = File(prev, name)
            if (saved.exists()) {
                deleteRec(f)
                copyRec(saved, f)
            } else if (File(absent, name).exists()) {
                deleteRec(f)
            }
        }
        discard()
    }

    /** Restore finished. Previous copies are no longer needed. */
    fun discard() { deleteRec(root) }

    fun pending(): Boolean = root.exists() && state.exists()

    /** True when the restore fully finished and only cleanup of the copies was left. */
    fun finished(): Boolean = root.exists() && runCatching { state.readText().trim() }.getOrDefault("") == "DONE"

    /** Called at app start, before the chat database is opened. */
    fun recover() {
        if (!root.exists()) return
        val s = runCatching { state.readText().trim() }.getOrDefault("")
        if (s == "SWAPPING" || s == "PREPARED") rollback() else discard()
    }

    private fun writeState(s: String) {
        root.mkdirs()
        val tmp = File(root, "state.tmp")
        tmp.writeText(s)
        if (!tmp.renameTo(state)) { state.writeText(s); tmp.delete() }
    }

    companion object {
        fun copyRec(from: File, to: File) {
            if (from.isDirectory) {
                to.mkdirs()
                from.listFiles()?.forEach { copyRec(it, File(to, it.name)) }
            } else if (from.isFile) {
                to.parentFile?.mkdirs()
                from.copyTo(to, overwrite = true)
            }
        }
        fun deleteRec(f: File) { if (f.exists()) f.deleteRecursively() }
    }
}

/**
 * Checks the backup before anything on this phone changes. Returns null when the backup can be restored,
 * otherwise a short message to show. Nothing is stopped or deleted here.
 */
object KeylineRestoreGuard {
    const val WRONG_PASSWORD = "Check the password and try again."
    const val NOT_A_BACKUP = "This is not a KeyLine backup."

    fun checkBackup(archive: File, passphrase: CharArray, identityRepo: pc.android.IdentityRepository): String? {
        val entries = try { KeylineFullBackup.entries(archive) } catch (e: Exception) { return NOT_A_BACKUP }
        if (entries.none { it == "simplex_v1_chat.db" || it == "simplex_v1_agent.db" }) return NOT_A_BACKUP
        when (KeylineBackupPasswordCheck.check(archive, passphrase)) {
            KeylineBackupPasswordCheck.Result.NOT_A_BACKUP -> return NOT_A_BACKUP
            KeylineBackupPasswordCheck.Result.WRONG_PASSWORD -> return WRONG_PASSWORD
            KeylineBackupPasswordCheck.Result.OK -> {}
        }
        val id = try { KeylineFullBackup.readIdentity(archive) } catch (e: Exception) { return NOT_A_BACKUP }
        if (id != null) {
            try { pc.identity.BackupCodec.decrypt(passphrase, id).wipe() } catch (e: Exception) { return WRONG_PASSWORD }
        }
        val data = try { KeylineFullBackup.readEntry(archive, KeylineCompleteBackup.DATA_ENTRY) } catch (e: Exception) { return NOT_A_BACKUP }
        if (data != null) {
            try { pc.identity.BackupBytesCodec.decrypt(passphrase, data) } catch (e: Exception) { return WRONG_PASSWORD }
        }
        return null
    }
}

/** Journal covering chats, identity and the phone-only data. */
fun keylineRestoreJournalFor(ctx: android.content.Context, root: File): KeylineRestoreJournal {
    val app = ctx.applicationContext
    val data = app.dataDir
    val files = File(data, "files")
    val nb = app.noBackupFilesDir
    val items = LinkedHashMap<String, File>()
    for (n in listOf("files_chat.db", "files_chat.db-wal", "files_chat.db-shm", "files_agent.db", "files_agent.db-wal", "files_agent.db-shm")) items["db/$n"] = File(data, n)
    items["app_files"] = File(files, "app_files")
    items["wallpapers"] = File(files, "assets/wallpapers")
    items["prefs"] = File(data, "shared_prefs")
    items["pc-identity"] = File(nb, "pc-identity")
    for (n in KeylineCompleteBackup.MANAGED) items["nb/$n"] = File(nb, n)
    return KeylineRestoreJournal(root, items)
}

/** App start: if a restore was interrupted, put the previous data back before the chat database is opened. */
fun keylineRecoverInterruptedRestore(ctx: android.content.Context) {
    runCatching {
        val app = ctx.applicationContext
        keylineRestoreJournalFor(app, File(app.dataDir, "kl-restore-journal")).recover()
        KeylineRestoreJournal(File(app.noBackupFilesDir, KeylineCompleteBackup.JOURNAL), KeylineCompleteBackup.MANAGED.associateWith { File(app.noBackupFilesDir, it) }).recover()
        File(app.noBackupFilesDir, KeylineCompleteBackup.STAGE).deleteRecursively()
    }
}

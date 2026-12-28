package pc.android.home

import pc.identity.BackupBytesCodec
import pc.identity.SeedWrapper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * KeyLine 2.2.47 complete backup. Adds one zip entry, [DATA_ENTRY], to the existing backup file, next to the chat archive
 * and the identity entry. It holds the phone-only data that Android Keystore keys lock on this phone:
 * My Number sign-ins, numbers, texts, calls, deletion marks and media; the Phone Link unlock; Meshtastic data and keys;
 * and the WhatsApp, Signal and iMessage bridge links.
 *
 * Keystore-wrapped files are opened with this phone's key and the plain content is sealed with the backup password
 * ([BackupBytesCodec], the same Argon2id + ChaCha20-Poly1305 format as the identity entry). Files already encrypted with a
 * random data key (Meshtastic, bridges) are stored as they are, together with that data key. On restore every
 * Keystore-wrapped file is wrapped again with the new phone's keys. Older backups have no data entry and still restore.
 */
class KeylineCompleteBackup(
    private val noBackupDir: File,
    private val jmpWrapper: () -> SeedWrapper,
    private val phoneLinkWrapper: () -> SeedWrapper,
    private val plusWrapper: () -> SeedWrapper,
    private val phoneBookWrapper: () -> SeedWrapper,
    private val meshWrapper: () -> SeedWrapper,
    private val bridgeWrapper: () -> SeedWrapper,
) {
    class Entry(val path: String, val kind: Int, val data: ByteArray)
    class ExportResult(val blob: ByteArray?, val files: Int, val skipped: List<String>)
    class RestoreResult(val present: Boolean, val files: Int, val failed: Int = 0)

    /** A required file could not be read. The backup must not be reported as complete. */
    class IncompleteBackupException(val files: List<String>) : Exception("backup incomplete")

    /**
     * Builds the encrypted data entry, or null when this phone has none of this data.
     * Throws [IncompleteBackupException] if any stored file could not be read or opened.
     */
    fun exportBlob(passphrase: CharArray): ExportResult {
        val entries = ArrayList<Entry>()
        val skipped = ArrayList<String>()
        fun wrapped(f: File, kind: Int, rel: String, w: () -> SeedWrapper) {
            val bytes = try { f.readBytes() } catch (e: Throwable) { skipped.add(rel); return }
            // 2.2.48: a file that is not in the Keystore-wrapped format (0x01 || IV || ciphertext) was stored plain.
            // Keep it as plain so it is backed up and restored unchanged, instead of failing the whole backup.
            if (!looksWrapped(bytes)) { entries.add(Entry(rel, PLAIN, bytes)); return }
            val plain = try { w().unwrap(bytes) } catch (first: Throwable) {
                // One retry, in case the Keystore failed for a moment.
                try { w().unwrap(bytes) } catch (e: Throwable) { skipped.add(rel); return }
            }
            entries.add(Entry(rel, kind, plain))
        }
        fun raw(f: File, rel: String) { entries.add(Entry(rel, PLAIN, f.readBytes())) }

        fun walk(dir: File, onFile: (File, String) -> Unit) {
            if (!dir.isDirectory) return
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(noBackupDir).path.replace(File.separatorChar, '/')
                if (!f.name.endsWith(".tmp") && !f.name.endsWith(".strongbox")) onFile(f, rel)
            }
        }
        // My Number: vault files are Keystore-wrapped; media and the XMPP resource id are plain app-private files.
        walk(File(noBackupDir, "jmp")) { f, rel ->
            if (rel.startsWith("jmp/jmp-media/") || rel.contains("/jmp-media/") || f.name == "resource-id") raw(f, rel) else wrapped(f, WRAP_JMP, rel, jmpWrapper)
        }
        walk(File(noBackupDir, "jmp-media")) { f, rel -> raw(f, rel) }
        // Phone Link unlock, favorites, Number Lock, setup progress, profile; the referral code is plain.
        walk(File(noBackupDir, "phonelink")) { f, rel -> if (f.name == "invite-code") raw(f, rel) else wrapped(f, WRAP_PHONELINK, rel, phoneLinkWrapper) }
        walk(File(noBackupDir, "pc-plus")) { f, rel -> wrapped(f, WRAP_PLUS, rel, plusWrapper) }
        File(noBackupDir, "pc-phonebook.bin").takeIf { it.isFile }?.let { wrapped(it, WRAP_PHONEBOOK, "pc-phonebook.bin", phoneBookWrapper) }
        // Meshtastic and bridges: data key wrapped by Keystore, everything else encrypted with that data key.
        walk(File(noBackupDir, "pc-mesh")) { f, rel -> if (f.name == "dek.wrap" && rel == "pc-mesh/dek.wrap") wrapped(f, DEK_MESH, rel, meshWrapper) else raw(f, rel) }
        walk(File(noBackupDir, "pc-bridges")) { f, rel -> if (rel == "pc-bridges/dek.wrap") wrapped(f, DEK_BRIDGE, rel, bridgeWrapper) else raw(f, rel) }

        // Meshtastic or bridge data without its data key could not be opened after restore.
        for (d in listOf("pc-mesh", "pc-bridges")) {
            val hasData = entries.any { it.path.startsWith("$d/") && it.path != "$d/dek.wrap" }
            if (hasData && entries.none { it.path == "$d/dek.wrap" }) skipped.add("$d/dek.wrap")
        }
        if (skipped.isNotEmpty()) throw IncompleteBackupException(skipped.toList())
        if (entries.isEmpty()) return ExportResult(null, 0, skipped)
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeBytes(MAGIC); d.writeInt(VERSION); d.writeInt(entries.size)
            for (e in entries.sortedBy { it.path }) {
                val p = e.path.toByteArray(Charsets.UTF_8)
                d.writeShort(p.size); d.write(p); d.writeByte(e.kind); d.writeInt(e.data.size); d.write(e.data)
            }
        }
        val plain = out.toByteArray()
        try { return ExportResult(BackupBytesCodec.encrypt(passphrase, plain), entries.size, skipped) } finally { plain.fill(0) }
    }

    fun readEntries(blob: ByteArray, passphrase: CharArray): List<Entry> {
        val plain = BackupBytesCodec.decrypt(passphrase, blob)
        try {
            val d = DataInputStream(ByteArrayInputStream(plain))
            val magic = ByteArray(MAGIC.length).also { d.readFully(it) }
            if (String(magic, Charsets.US_ASCII) != MAGIC || d.readInt() != VERSION) throw pc.identity.BackupException("unknown backup data")
            val n = d.readInt()
            if (n < 0 || n > MAX_FILES) throw pc.identity.BackupException("damaged backup data")
            return List(n) {
                val pl = d.readUnsignedShort(); val p = ByteArray(pl).also { d.readFully(it) }
                val kind = d.readUnsignedByte(); val len = d.readInt()
                if (len < 0) throw pc.identity.BackupException("damaged backup data")
                Entry(String(p, Charsets.UTF_8), kind, ByteArray(len).also { d.readFully(it) })
            }
        } catch (e: pc.identity.BackupException) { throw e }
        catch (e: Exception) { throw pc.identity.BackupException("damaged backup data") }
        finally { plain.fill(0) }
    }

    class Staged(val present: Boolean, val files: Int, val stageDir: File?)

    /** Decrypts and checks the data entry and writes every restored file into a staging folder. Live data is not touched. */
    fun stage(archive: File, passphrase: CharArray): Staged {
        val blob = KeylineFullBackup.readEntry(archive, DATA_ENTRY) ?: return Staged(false, 0, null)
        val entries = readEntries(blob, passphrase)
        val stage = File(noBackupDir, STAGE)
        KeylineRestoreJournal.deleteRec(stage)
        stage.mkdirs()
        var n = 0
        try {
            for (e in entries) {
                if (!safePath(e.path)) throw pc.identity.BackupException("damaged backup data")
                val target = File(stage, e.path)
                if (!target.canonicalFile.path.startsWith(stage.canonicalFile.path + File.separator)) throw pc.identity.BackupException("damaged backup data")
                val bytes = when (e.kind) {
                    PLAIN -> e.data
                    WRAP_JMP -> jmpWrapper().wrap(e.data)
                    WRAP_PHONELINK -> phoneLinkWrapper().wrap(e.data)
                    WRAP_PLUS -> plusWrapper().wrap(e.data)
                    WRAP_PHONEBOOK -> phoneBookWrapper().wrap(e.data)
                    DEK_MESH -> meshWrapper().wrap(e.data)
                    DEK_BRIDGE -> bridgeWrapper().wrap(e.data)
                    else -> throw pc.identity.BackupException("damaged backup data")
                }
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
                n++
            }
        } catch (e: Throwable) {
            KeylineRestoreJournal.deleteRec(stage)
            throw e
        }
        return Staged(true, n, stage)
    }

    /** Replaces live data with the staged files, one managed item at a time. The journal holds the previous data. */
    fun commitStaged(staged: Staged) {
        val stage = staged.stageDir ?: return
        for (name in MANAGED) {
            val from = File(stage, name)
            if (!from.exists()) continue
            val live = File(noBackupDir, name)
            KeylineRestoreJournal.deleteRec(live)
            KeylineRestoreJournal.copyRec(from, live)
        }
        KeylineRestoreJournal.deleteRec(stage)
    }

    /** Replaces live data with the staged files, and drops cached vault reads, as one step against vault reads and writes. */
    fun commitStagedAndInvalidate(staged: Staged) {
        pc.android.phonelink.jmp.VaultFileStore.replacingFilesForRestore { commitStaged(staged) }
    }

    fun dropStaged() { KeylineRestoreJournal.deleteRec(File(noBackupDir, STAGE)) }

    /** Restores the data entry if the backup has one. Stages first, then swaps. Throws before live data changes if anything is wrong. */
    fun restore(archive: File, passphrase: CharArray): RestoreResult {
        val staged = stage(archive, passphrase)
        if (!staged.present) return RestoreResult(false, 0)
        val journal = KeylineRestoreJournal(File(noBackupDir, JOURNAL), managedItems())
        journal.prepare()
        try {
            journal.markSwapping()
            commitStagedAndInvalidate(staged)
            journal.markDone()
            journal.discard()
        } catch (e: Throwable) {
            journal.rollback()
            dropStaged()
            throw e
        }
        return RestoreResult(true, staged.files, 0)
    }

    fun managedItems(): Map<String, File> = MANAGED.associateWith { File(noBackupDir, it) }

    companion object {
        const val DATA_ENTRY = "keyline_data.pcbak"
        const val STAGE = "kl-restore-stage"
        const val JOURNAL = "kl-restore-journal"
        val MANAGED = listOf("jmp", "jmp-media", "phonelink", "pc-plus", "pc-phonebook.bin", "pc-mesh", "pc-bridges")
        private const val MAGIC = "kldata1"
        private const val VERSION = 1
        private const val MAX_FILES = 200_000
        const val PLAIN = 0
        const val WRAP_JMP = 1
        const val WRAP_PHONELINK = 2
        const val WRAP_PLUS = 3
        const val WRAP_PHONEBOOK = 4
        const val DEK_MESH = 5
        const val DEK_BRIDGE = 6

        /** Same format check as KeystoreSeedWrapper.unwrap: longer than 13 bytes and first byte 1. */
        internal fun looksWrapped(b: ByteArray): Boolean = b.size > 13 && b[0] == 1.toByte()

        internal fun safePath(p: String): Boolean {
            if (p == "pc-phonebook.bin") return true
            if (p.isEmpty() || p.startsWith("/") || p.contains('\\') || p.split('/').any { it.isEmpty() || it == "." || it == ".." }) return false
            return listOf("jmp/", "jmp-media/", "phonelink/", "pc-plus/", "pc-mesh/", "pc-bridges/").any { p.startsWith(it) }
        }
    }
}

/** Android wiring: the same Keystore aliases each store uses. */
fun keylineCompleteBackupFor(ctx: android.content.Context): KeylineCompleteBackup {
    val app = ctx.applicationContext
    fun w(alias: String) = { pc.android.KeystoreSeedWrapper(app, alias = alias) as SeedWrapper }
    return KeylineCompleteBackup(
        noBackupDir = app.noBackupFilesDir,
        jmpWrapper = w("pc-jmp-wrap-v1"),
        phoneLinkWrapper = w("pc-phonelink-wrap-v1"),
        plusWrapper = w("pc-plus-wrap-v1"),
        phoneBookWrapper = w("pc-phonebook-wrap-v1"),
        meshWrapper = w("pc-mesh-store-v1"),
        bridgeWrapper = w("pc-bridge-store-v1"),
    )
}

/** Saves pending My Number and Phone Link writes before a backup reads the files. */
fun keylineFlushBeforeBackup(ctx: android.content.Context) {
    pc.android.phonelink.jmp.JmpRuntime.flushPendingWrites(ctx.applicationContext)
}

/** 2.2.47: decides whether a backup or restore may be reported as complete, with short plain messages. */
object KeylineBackupCheck {
    const val EXPORT_FAILED = "Backup not saved. My Number could not be added. Try again."
    const val RESTORE_DATA_FAILED = "Chats restored. My Number was not restored."
    const val RESTORE_DATA_PARTIAL = "Chats restored. Some of My Number was not restored."
    const val RESTORE_NO_DATA = "Chats restored. This backup has no My Number."
    const val RESTORE_ID_FAILED = "Chats restored. Your KeyLine ID was not restored."

    /** Returns null when the backup is complete, otherwise the message to show. Nothing is offered for saving on failure. */
    fun exportProblem(
        identityExpected: Boolean,
        identity: () -> ByteArray?,
        data: () -> ByteArray?,
        write: (Map<String, ByteArray>) -> Unit,
        readBack: (String) -> ByteArray?,
    ): String? {
        val extra = LinkedHashMap<String, ByteArray>()
        val id = try { identity() } catch (e: Throwable) { KeylineBackupLog.fail("backup", "identity", e, "identity"); return EXPORT_FAILED }
        if (identityExpected && id == null) { KeylineBackupLog.step("backup", "identity", false, "identity"); return EXPORT_FAILED }
        KeylineBackupLog.step("backup", "identity", true, "identity")
        if (id != null) extra[KeylineFullBackup.IDENTITY_ENTRY] = id
        val d = try { data() } catch (e: Throwable) { KeylineBackupLog.fail("backup", "data", e); return EXPORT_FAILED }
        KeylineBackupLog.step("backup", "data", true, "My Number")
        if (d != null) extra[KeylineCompleteBackup.DATA_ENTRY] = d
        try { write(extra) } catch (e: Throwable) { KeylineBackupLog.fail("backup", "write", e, "chats"); return EXPORT_FAILED }
        KeylineBackupLog.step("backup", "write", true, "chats")
        for ((name, bytes) in extra) {
            val back = try { readBack(name) } catch (e: Throwable) { KeylineBackupLog.fail("backup", "read-back", e, if (name == KeylineFullBackup.IDENTITY_ENTRY) "identity" else "My Number"); return EXPORT_FAILED }
            if (back == null || !back.contentEquals(bytes)) {
                KeylineBackupLog.step("backup", "read-back", false, if (name == KeylineFullBackup.IDENTITY_ENTRY) "identity" else "My Number")
                return EXPORT_FAILED
            }
        }
        KeylineBackupLog.step("backup", "read-back", true)
        KeylineBackupLog.step("backup", "done", true)
        return null
    }

    /** [dataPresent] null means the restore of My Number failed. */
    fun restoreNote(identityOk: Boolean, dataPresent: Boolean?, dataFailed: Int): String? {
        val parts = ArrayList<String>()
        if (!identityOk) parts.add(RESTORE_ID_FAILED)
        when {
            dataPresent == null -> parts.add(RESTORE_DATA_FAILED)
            !dataPresent -> parts.add(RESTORE_NO_DATA)
            dataFailed > 0 -> parts.add(RESTORE_DATA_PARTIAL)
        }
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }
}

package pc.android.home

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * KeyLine 2.2.48: local log of backup and restore steps. Stays on this phone in noBackupFilesDir, is never uploaded,
 * and is size limited. Only safe fields are written: time, backup or restore, stage, result, exception class name,
 * and a data category. Never file names, paths, exception messages, passwords, keys, numbers, contacts or messages.
 */
object KeylineBackupLog {
    const val FILE = "keyline-backup-log.txt"
    const val MAX_BYTES = 32 * 1024

    @Volatile private var dir: File? = null

    fun bind(noBackupDir: File) { dir = noBackupDir }

    fun bind(ctx: android.content.Context) { dir = ctx.applicationContext.noBackupFilesDir }

    private val STAGES = setOf(
        "start", "settings", "password", "archive", "identity", "data", "write", "read-back", "done", "save",
        "copy-file", "check", "stage", "stop-chat", "rollback-copy", "replace", "restore-identity", "restore-data",
    )
    private val CATEGORIES = setOf("My Number", "Phone Link", "identity", "Meshtastic", "bridge", "Plus", "saved numbers", "chats", "none")

    /** Safe category for a stored path. The path itself is never written. */
    fun categoryOfPath(path: String): String = when {
        path.startsWith("jmp/") || path == "jmp" || path.startsWith("jmp-media/") || path == "jmp-media" -> "My Number"
        path.startsWith("phonelink/") || path == "phonelink" -> "Phone Link"
        path.startsWith("pc-identity") -> "identity"
        path.startsWith("pc-mesh") -> "Meshtastic"
        path.startsWith("pc-bridges") -> "bridge"
        path.startsWith("pc-plus") -> "Plus"
        path.startsWith("pc-phonebook") -> "saved numbers"
        else -> "none"
    }

    fun categoryOf(e: Throwable?): String {
        if (e is KeylineCompleteBackup.IncompleteBackupException) {
            val cats = e.files.map { categoryOfPath(it) }.distinct()
            return if (cats.isEmpty()) "My Number" else cats.joinToString(" | ")
        }
        return "none"
    }

    private fun safeType(e: Throwable?): String {
        if (e == null) return "-"
        val n = e.javaClass.simpleName.ifEmpty { e.javaClass.name.substringAfterLast('.') }
        val clean = n.filter { it.isLetterOrDigit() || it == '_' }
        return clean.ifEmpty { "Throwable" }.take(60)
    }

    private fun safeStage(stage: String) = if (stage in STAGES) stage else "other"

    private fun safeCategory(c: String): String {
        val parts = c.split(" | ").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "none"
        return parts.joinToString(" | ") { if (it in CATEGORIES) it else "none" }
    }

    @Synchronized
    fun step(op: String, stage: String, ok: Boolean, category: String = "none", error: Throwable? = null) {
        val d = dir ?: return
        try {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val kind = if (op == "restore") "restore" else "backup"
            val line = "$time $kind ${safeStage(stage)} ${if (ok) "ok" else "failed"} ${safeType(error)} ${safeCategory(category)}\n"
            val f = File(d, FILE)
            f.appendText(line)
            trim(f)
        } catch (_: Throwable) {
            // Logging must never break a backup or restore.
        }
    }

    private val NOTE_WORDS = setOf(
        "entries", "size", "under-1MB", "under-100MB", "under-1GB", "under-4GB", "4GB-or-more", "no-chat-db",
        "deflate", "stored", "method-other", "descriptor", "zip64-local", "bad-local", "read-failed", "read-ok",
        "unreadable-zip", "not-a-backup", "wrong-password", "ok",
    )

    /** Writes a structure note. Only known words and small numbers are kept; anything else is dropped. */
    @Synchronized
    fun note(op: String, stage: String, text: String) {
        val d = dir ?: return
        try {
            val words = text.split(" ").filter { it in NOTE_WORDS || (it.length <= 6 && it.isNotEmpty() && it.all { c -> c.isDigit() }) }
            if (words.isEmpty()) return
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val kind = if (op == "restore") "restore" else "backup"
            File(d, FILE).appendText("$time $kind ${safeStage(stage)} note ${words.joinToString(" ")}\n")
            trim(File(d, FILE))
        } catch (_: Throwable) {
        }
    }

    fun fail(op: String, stage: String, error: Throwable?, category: String = categoryOf(error)) = step(op, stage, false, category, error)

    private fun trim(f: File) {
        if (f.length() <= MAX_BYTES) return
        val text = f.readText()
        val keep = text.takeLast(MAX_BYTES / 2)
        val cut = keep.indexOf('\n')
        f.writeText(if (cut >= 0) keep.substring(cut + 1) else keep)
    }

    fun read(): String {
        val d = dir ?: return ""
        return try { File(d, FILE).takeIf { it.isFile }?.readText().orEmpty() } catch (_: Throwable) { "" }
    }
}

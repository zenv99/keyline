package pc.android.home

import pc.android.IdentityRepository
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Keyline 1.3.7 backup: one file with everything needed to come back on a new phone.
 *
 * The file is the chat archive the core exports (chats, contacts, groups, settings and media; its databases are encrypted
 * with the backup password), plus one extra entry with the Keyline identity, encrypted with the existing
 * BackupCodec (Argon2id + ChaCha20-Poly1305) under the same password. No new crypto. Large media is streamed entry by
 * entry, never loaded into memory. The core's archive import ignores the extra entry.
 */
object KeylineFullBackup {
    const val IDENTITY_ENTRY = "keyline_identity.pcbak"

    /** Encrypted identity blob, or null when this phone has no Keyline identity yet. */
    fun identityBlob(repo: IdentityRepository, passphrase: CharArray): ByteArray? = repo.load()?.let { repo.exportBackup(it, passphrase) }

    /** Copies [archive] into [out], streaming every entry, and adds the identity entry (replacing an older one). */
    fun addIdentity(archive: File, identity: ByteArray, out: File) {
        ZipInputStream(archive.inputStream().buffered()).use { zin ->
            ZipOutputStream(out.outputStream().buffered()).use { zout ->
                var e = zin.nextEntry
                val buf = ByteArray(64 * 1024)
                while (e != null) {
                    val cur: ZipEntry = e
                    if (cur.name != IDENTITY_ENTRY) {
                        zout.putNextEntry(ZipEntry(cur.name).also { n -> n.time = cur.time })
                        if (!cur.isDirectory) { while (true) { val r = zin.read(buf); if (r < 0) break; zout.write(buf, 0, r) } }
                        zout.closeEntry()
                    }
                    e = zin.nextEntry
                }
                zout.putNextEntry(ZipEntry(IDENTITY_ENTRY)); zout.write(identity); zout.closeEntry()
            }
        }
    }

    /** In place: rewrites the archive with the identity entry added. */
    fun addIdentityInPlace(archive: File, identity: ByteArray) {
        val tmp = File(archive.parentFile, archive.name + ".kl-tmp")
        try { addIdentity(archive, identity, tmp); if (!tmp.renameTo(archive)) tmp.copyTo(archive, overwrite = true) }
        finally { tmp.delete() }
    }

    fun readIdentity(archive: File): ByteArray? = readEntry(archive, IDENTITY_ENTRY)

    fun readEntry(archive: File, name: String): ByteArray? = ZipFile(archive).use { z -> z.getEntry(name)?.let { e -> z.getInputStream(e).use(InputStream::readBytes) } }

    /** 2.2.47: adds the identity entry and the complete-backup data entry (each replaces an older copy of itself). */
    fun addEntriesInPlace(archive: File, entries: Map<String, ByteArray>) {
        if (entries.isEmpty()) return
        val tmp = File(archive.parentFile, archive.name + ".kl-tmp")
        try {
            // 2.2.48: read through the central directory (ZipFile). ZipInputStream refuses stored entries that carry a
            // data descriptor ("only DEFLATED entries can have EXT descriptor"), which made adding My Number fail.
            ZipFile(archive).use { zin ->
                ZipOutputStream(tmp.outputStream().buffered()).use { zout ->
                    val all = zin.entries()
                    val buf = ByteArray(64 * 1024)
                    while (all.hasMoreElements()) {
                        val cur: ZipEntry = all.nextElement()
                        if (cur.name !in entries) {
                            zout.putNextEntry(ZipEntry(cur.name).also { n -> n.time = cur.time })
                            if (!cur.isDirectory) zin.getInputStream(cur).use { ins -> while (true) { val r = ins.read(buf); if (r < 0) break; zout.write(buf, 0, r) } }
                            zout.closeEntry()
                        }
                    }
                    for ((name, bytes) in entries) { zout.putNextEntry(ZipEntry(name)); zout.write(bytes); zout.closeEntry() }
                }
            }
            if (!tmp.renameTo(archive)) tmp.copyTo(archive, overwrite = true)
        } finally { tmp.delete() }
    }

    /** Restores the identity from the backup. Throws on a wrong password. */
    fun restoreIdentity(repo: IdentityRepository, archive: File, passphrase: CharArray): RestoreResult {
        val blob = readIdentity(archive) ?: return RestoreResult(identity = false)
        repo.restore(blob, passphrase)
        return RestoreResult(identity = true)
    }

    data class RestoreResult(val identity: Boolean)

    /** Names of every entry, for the restore round-trip test. */
    fun entries(archive: File): List<String> = ZipFile(archive).use { z -> z.entries().toList().map { it.name } }
}

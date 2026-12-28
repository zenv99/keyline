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

    fun readEntry(archive: File, name: String): ByteArray? = rawRead(archive, name)

    /**
     * 2.2.49: adds entries by appending them to the zip and rewriting only the central directory.
     * The original local headers and compressed bytes are copied unchanged, so nothing is decompressed
     * or recompressed. The core archive writer (Haskell zip) puts a Zip64 extra field in every local header.
     * Why the phone failed with EOFException at the write step is not confirmed; this avoids ZipFile entirely.
     */
    fun addEntriesInPlace(archive: File, entries: Map<String, ByteArray>) {
        if (entries.isEmpty()) return
        val tmp = File(archive.parentFile, archive.name + ".kl-tmp")
        try {
            appendEntries(archive, entries, tmp)
            if (!tmp.renameTo(archive)) tmp.copyTo(archive, overwrite = true)
        } finally { tmp.delete() }
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)
    private fun p16(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte() }
    private fun p32(b: ByteArray, o: Int, v: Long) { p16(b, o, (v and 0xffff).toInt()); p16(b, o + 2, ((v shr 16) and 0xffff).toInt()) }
    private fun p64(b: ByteArray, o: Int, v: Long) { p32(b, o, v and 0xffffffffL); p32(b, o + 4, v ushr 32) }

    private class Cd(val raw: ByteArray, val name: String, val offset: Long)

    internal fun appendEntries(archive: File, entries: Map<String, ByteArray>, out: File) {
        java.io.RandomAccessFile(archive, "r").use { raf ->
            val len = raf.length()
            if (len < 22) throw java.io.IOException("not a zip")
            val tailLen = minOf(len, 22L + 65535L).toInt()
            val tail = ByteArray(tailLen)
            raf.seek(len - tailLen); raf.readFully(tail)
            var e = -1
            for (i in tailLen - 22 downTo 0) {
                if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() && tail[i + 2] == 5.toByte() && tail[i + 3] == 6.toByte() &&
                    (len - tailLen + i) + 22 + u16(tail, i + 20) == len) { e = i; break }
            }
            if (e < 0) throw java.io.IOException("zip end not found")
            val eocdPos = len - tailLen + e
            var count = u16(tail, e + 10).toLong()
            var cdSize = u32(tail, e + 12)
            var cdOff = u32(tail, e + 16)
            val comment = tail.copyOfRange(e + 22, tailLen)
            var zip64End = -1L
            if (eocdPos >= 20) {
                val loc = ByteArray(20); raf.seek(eocdPos - 20); raf.readFully(loc)
                if (loc[0] == 0x50.toByte() && loc[1] == 0x4b.toByte() && loc[2] == 6.toByte() && loc[3] == 7.toByte()) {
                    val z64 = ByteArray(56); val p = u32(loc, 8).let { if (it == 0xffffffffL) -1L else it }
                    // locator offset is relative to start; archives are single disk
                    val off = java.nio.ByteBuffer.wrap(loc, 8, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
                    if (off >= 0 && off + 56 <= len) {
                        raf.seek(off); raf.readFully(z64)
                        if (z64[0] == 0x50.toByte() && z64[1] == 0x4b.toByte() && z64[2] == 6.toByte() && z64[3] == 6.toByte()) {
                            zip64End = off
                            val bb = java.nio.ByteBuffer.wrap(z64).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            count = bb.getLong(32); cdSize = bb.getLong(40); cdOff = bb.getLong(48)
                        }
                    }
                }
            }
            if (cdOff + cdSize > eocdPos) throw java.io.IOException("bad zip directory")
            val cd = ByteArray(cdSize.toInt())
            raf.seek(cdOff); raf.readFully(cd)
            val kept = ArrayList<Cd>()
            var p = 0
            while (p + 46 <= cd.size) {
                if (u32(cd, p) != 0x02014b50L) throw java.io.IOException("bad zip directory entry")
                val nl = u16(cd, p + 28); val xl = u16(cd, p + 30); val cl = u16(cd, p + 32)
                val end = p + 46 + nl + xl + cl
                if (end > cd.size) throw java.io.IOException("bad zip directory entry")
                val name = String(cd, p + 46, nl, Charsets.UTF_8)
                var off = u32(cd, p + 42)
                if (off == 0xffffffffL) {
                    var q = p + 46 + nl; val qe = q + xl
                    while (q + 4 <= qe) {
                        val id = u16(cd, q); val sz = u16(cd, q + 2)
                        if (id == 1) {
                            var r = q + 4
                            if (u32(cd, p + 24) == 0xffffffffL) r += 8
                            if (u32(cd, p + 20) == 0xffffffffL) r += 8
                            off = java.nio.ByteBuffer.wrap(cd, r, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
                            break
                        }
                        q += 4 + sz
                    }
                }
                if (name !in entries) kept.add(Cd(cd.copyOfRange(p, end), name, off))
                p = end
            }
            // Copy original local records unchanged: everything before the central directory, minus nothing.
            // Entries removed (replaced) would leave unused bytes, which is allowed; KeyLine never replaces here on export.
            val prefixEnd = cdOff
            out.outputStream().buffered().use { os ->
                raf.seek(0)
                var left = prefixEnd
                val buf = ByteArray(64 * 1024)
                while (left > 0) { val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) throw java.io.EOFException("zip truncated"); os.write(buf, 0, n); left -= n }
                var pos = prefixEnd
                val added = ArrayList<ByteArray>()
                for ((name, bytes) in entries) {
                    val nb = name.toByteArray(Charsets.UTF_8)
                    val crc = java.util.zip.CRC32().apply { update(bytes) }.value
                    val lh = ByteArray(30 + nb.size)
                    p32(lh, 0, 0x04034b50L); p16(lh, 4, 20); p16(lh, 6, 0x800); p16(lh, 8, 0)
                    p32(lh, 14, crc); p32(lh, 18, bytes.size.toLong()); p32(lh, 22, bytes.size.toLong()); p16(lh, 26, nb.size)
                    System.arraycopy(nb, 0, lh, 30, nb.size)
                    os.write(lh); os.write(bytes)
                    // Offset of 4 GiB or more: store 0xffffffff and put the real offset in a Zip64 extra field.
                    val big = pos >= 0xffffffffL
                    val c = ByteArray(46 + nb.size + if (big) 12 else 0)
                    p32(c, 0, 0x02014b50L); p16(c, 4, 45); p16(c, 6, if (big) 45 else 20); p16(c, 8, 0x800); p16(c, 10, 0)
                    p32(c, 16, crc); p32(c, 20, bytes.size.toLong()); p32(c, 24, bytes.size.toLong()); p16(c, 28, nb.size)
                    p16(c, 30, if (big) 12 else 0)
                    p32(c, 42, if (big) 0xffffffffL else pos)
                    System.arraycopy(nb, 0, c, 46, nb.size)
                    if (big) { val x = 46 + nb.size; p16(c, x, 1); p16(c, x + 2, 8); p64(c, x + 4, pos) }
                    added.add(c)
                    pos += lh.size + bytes.size
                }
                val newCdOff = pos
                var newCdSize = 0L
                for (k in kept) { os.write(k.raw); newCdSize += k.raw.size }
                for (c in added) { os.write(c); newCdSize += c.size }
                val total = kept.size + added.size
                val need64 = total >= 0xffff || newCdSize >= 0xffffffffL || newCdOff >= 0xffffffffL
                if (need64) {
                    val z = ByteArray(56)
                    p32(z, 0, 0x06064b50L); p64(z, 4, 44); p16(z, 12, 45); p16(z, 14, 45)
                    p64(z, 24, total.toLong()); p64(z, 32, total.toLong()); p64(z, 40, newCdSize); p64(z, 48, newCdOff)
                    os.write(z)
                    val l = ByteArray(20)
                    p32(l, 0, 0x07064b50L); p64(l, 8, newCdOff + newCdSize); p32(l, 16, 1)
                    os.write(l)
                }
                val end = ByteArray(22)
                p32(end, 0, 0x06054b50L)
                p16(end, 8, if (need64) 0xffff else total); p16(end, 10, if (need64) 0xffff else total)
                p32(end, 12, if (need64) 0xffffffffL else newCdSize); p32(end, 16, if (need64) 0xffffffffL else newCdOff)
                p16(end, 20, comment.size)
                os.write(end); os.write(comment)
            }
        }
    }

    /**
     * 2.2.49 (HOSS): reads zip entries from the central directory and local headers directly, without java.util.zip.ZipFile.
     * Supports stored and deflate entries, Zip64 sizes and offsets, and data descriptors. Used by restore and by the
     * save read-back, so neither depends on ZipFile reading the core archive.
     */
    internal class RawEntry(val name: String, val flags: Int, val method: Int, val crc: Long, var csize: Long, var usize: Long, var offset: Long)

    private fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, o: Int): Long = le16(b, o).toLong() or (le16(b, o + 2).toLong() shl 16)
    private fun le64(b: ByteArray, o: Int): Long = java.nio.ByteBuffer.wrap(b, o, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long

    private fun readAt(raf: java.io.RandomAccessFile, pos: Long, n: Int): ByteArray {
        if (pos < 0 || n < 0 || pos + n > raf.length()) throw java.io.IOException("zip truncated")
        val b = ByteArray(n); raf.seek(pos); raf.readFully(b); return b
    }

    internal fun rawEntries(archive: File): List<RawEntry> = java.io.RandomAccessFile(archive, "r").use { raf ->
        val len = raf.length()
        if (len < 22) throw java.io.IOException("not a zip")
        val tailLen = minOf(len, 22L + 65535L).toInt()
        val tail = readAt(raf, len - tailLen, tailLen)
        var e = -1
        for (i in tailLen - 22 downTo 0) {
            if (le32(tail, i) == 0x06054b50L && (len - tailLen + i) + 22 + le16(tail, i + 20) == len) { e = i; break }
        }
        if (e < 0) throw java.io.IOException("zip end not found")
        val eocdPos = len - tailLen + e
        var count = le16(tail, e + 10).toLong()
        var cdSize = le32(tail, e + 12)
        var cdOff = le32(tail, e + 16)
        if (eocdPos >= 20) {
            val loc = readAt(raf, eocdPos - 20, 20)
            if (le32(loc, 0) == 0x07064b50L) {
                val off = le64(loc, 8)
                if (off >= 0 && off + 56 <= len) {
                    val z = readAt(raf, off, 56)
                    if (le32(z, 0) == 0x06064b50L) { count = le64(z, 32); cdSize = le64(z, 40); cdOff = le64(z, 48) }
                }
            }
        }
        if (cdOff < 0 || cdSize < 0 || cdOff + cdSize > eocdPos || cdSize > 64L * 1024 * 1024) throw java.io.IOException("bad zip directory")
        val cd = readAt(raf, cdOff, cdSize.toInt())
        val out = ArrayList<RawEntry>()
        var p = 0
        while (p + 46 <= cd.size && out.size < count + 1) {
            if (le32(cd, p) != 0x02014b50L) throw java.io.IOException("bad zip directory entry")
            val nl = le16(cd, p + 28); val xl = le16(cd, p + 30); val cl = le16(cd, p + 32)
            val end = p + 46 + nl + xl + cl
            if (end > cd.size) throw java.io.IOException("bad zip directory entry")
            val en = RawEntry(String(cd, p + 46, nl, Charsets.UTF_8), le16(cd, p + 8), le16(cd, p + 10), le32(cd, p + 16), le32(cd, p + 20), le32(cd, p + 24), le32(cd, p + 42))
            if (en.usize == 0xffffffffL || en.csize == 0xffffffffL || en.offset == 0xffffffffL) {
                var q = p + 46 + nl; val qe = q + xl
                while (q + 4 <= qe) {
                    val id = le16(cd, q); val sz = le16(cd, q + 2)
                    if (id == 1) {
                        var r = q + 4; val re = minOf(qe, q + 4 + sz)
                        if (en.usize == 0xffffffffL && r + 8 <= re) { en.usize = le64(cd, r); r += 8 }
                        if (en.csize == 0xffffffffL && r + 8 <= re) { en.csize = le64(cd, r); r += 8 }
                        if (en.offset == 0xffffffffL && r + 8 <= re) { en.offset = le64(cd, r) }
                        break
                    }
                    q += 4 + sz
                }
            }
            out.add(en)
            p = end
        }
        out
    }

    /** Start of the entry data, from its local header (name then extra field). */
    private fun dataStart(raf: java.io.RandomAccessFile, en: RawEntry): Long {
        val lh = readAt(raf, en.offset, 30)
        if (le32(lh, 0) != 0x04034b50L) throw java.io.IOException("bad zip local header")
        return en.offset + 30 + le16(lh, 26) + le16(lh, 28)
    }

    /** Reads up to [limit] uncompressed bytes of [name] (all when limit < 0), or null when the entry is absent. */
    internal fun rawRead(archive: File, name: String, limit: Int = -1): ByteArray? {
        val en = rawEntries(archive).lastOrNull { it.name == name } ?: return null
        if (en.flags and 1 != 0) throw java.io.IOException("encrypted zip entry")
        val out = java.io.ByteArrayOutputStream()
        java.io.RandomAccessFile(archive, "r").use { raf ->
            var pos = dataStart(raf, en)
            var left = en.csize
            val buf = ByteArray(64 * 1024)
            when (en.method) {
                0 -> while (left > 0 && (limit < 0 || out.size() < limit)) {
                    val n = minOf(buf.size.toLong(), left).toInt()
                    val b = readAt(raf, pos, n); out.write(b, 0, n); pos += n; left -= n
                }
                8 -> {
                    val inf = java.util.zip.Inflater(true)
                    try {
                        val ob = ByteArray(64 * 1024)
                        while (!inf.finished() && (limit < 0 || out.size() < limit)) {
                            if (inf.needsInput()) {
                                if (left <= 0) throw java.io.EOFException("zip entry truncated")
                                val n = minOf(buf.size.toLong(), left).toInt()
                                val b = readAt(raf, pos, n); inf.setInput(b, 0, n); pos += n; left -= n
                            }
                            val n = inf.inflate(ob)
                            if (n > 0) out.write(ob, 0, n)
                            else if (!inf.finished() && !inf.needsInput() && n == 0) throw java.io.IOException("zip entry stalled")
                        }
                    } finally { inf.end() }
                }
                else -> throw java.io.IOException("unsupported zip method")
            }
        }
        val all = out.toByteArray()
        return if (limit in 0 until all.size) all.copyOf(limit) else all
    }

    /** Non-sensitive structure summary of the chat database entry, for the local backup log. */
    fun zipSummary(archive: File): String = try {
        val list = rawEntries(archive)
        val en = list.firstOrNull { it.name == "simplex_v1_chat.db" } ?: list.firstOrNull { it.name == "simplex_v1_agent.db" }
        val size = archive.length()
        val sb = StringBuilder("entries ").append(list.size).append(" size ")
        sb.append(when { size < 1L shl 20 -> "under-1MB"; size < 100L shl 20 -> "under-100MB"; size < 1L shl 30 -> "under-1GB"; size < 4L shl 30 -> "under-4GB"; else -> "4GB-or-more" })
        if (en == null) sb.append(" no-chat-db") else {
            sb.append(if (en.method == 8) " deflate" else if (en.method == 0) " stored" else " method-other")
            if (en.flags and 8 != 0) sb.append(" descriptor")
            java.io.RandomAccessFile(archive, "r").use { raf ->
                val lh = readAt(raf, en.offset, 30)
                val xl = le16(lh, 28)
                var zip64 = false
                if (xl > 0) {
                    val ex = readAt(raf, en.offset + 30 + le16(lh, 26), xl)
                    var q = 0
                    while (q + 4 <= ex.size) { val sz = le16(ex, q + 2); if (le16(ex, q) == 1) zip64 = true; q += 4 + sz }
                }
                if (zip64) sb.append(" zip64-local")
                if (le32(lh, 0) != 0x04034b50L) sb.append(" bad-local")
            }
            val readable = try { rawRead(archive, en.name, 4096)?.size ?: 0 } catch (x: Throwable) { -1 }
            sb.append(if (readable < 0) " read-failed" else " read-ok")
        }
        sb.toString()
    } catch (x: Throwable) { "unreadable-zip" }

    /** Restores the identity from the backup. Throws on a wrong password. */
    fun restoreIdentity(repo: IdentityRepository, archive: File, passphrase: CharArray): RestoreResult {
        val blob = readIdentity(archive) ?: return RestoreResult(identity = false)
        repo.restore(blob, passphrase)
        return RestoreResult(identity = true)
    }

    data class RestoreResult(val identity: Boolean)

    /** Names of every entry, for the restore round-trip test. */
    fun entries(archive: File): List<String> = rawEntries(archive).map { it.name }
}

package pc.android

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineBackupLog
import pc.android.home.KeylineCompleteBackup
import pc.android.home.KeylineFullBackup
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class Keyline2248BackupFixAndLogTest {
    private val pass = "synthetic-backup-pass"

    private class Phone(val root: File) {
        val nb = File(root, "no_backup").also { it.mkdirs() }
        val jmp = SoftWrapper(); val pl = SoftWrapper(); val plus = SoftWrapper(); val book = SoftWrapper(); val mesh = SoftWrapper(); val bridge = SoftWrapper()
        fun backup() = KeylineCompleteBackup(nb, { jmp }, { pl }, { plus }, { book }, { mesh }, { bridge })
    }

    private fun phone(name: String): Phone {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Phone(File(ctx.noBackupFilesDir, "b48-$name-" + System.nanoTime()).also { it.mkdirs() })
    }

    private fun chatArchive(dir: File): File {
        val a = File(dir, "backup.zip")
        ZipOutputStream(a.outputStream()).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("simplex_v1_chat.db", ByteArray(2000) { 1 }); put("simplex_v1_agent.db", ByteArray(800) { 2 })
        }
        return a
    }

    /** Zip with a stored directory entry that has a data descriptor (flag bit 3). ZipInputStream rejects it. */
    private fun storedDescriptorArchive(dir: File): File {
        fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        val name = "simplex_v1_files/".toByteArray()
        val db = "simplex_v1_chat.db".toByteArray()
        val dbData = ByteArray(300) { 7 }
        val crcDb = CRC32().apply { update(dbData) }.value.toInt()
        val out = java.io.ByteArrayOutputStream()
        // stored directory entry, sizes 0 in local header, data descriptor after
        out.write(le32(0x04034b50)); out.write(le16(20)); out.write(le16(0x8)); out.write(le16(0)); out.write(le16(0)); out.write(le16(0))
        out.write(le32(0)); out.write(le32(0)); out.write(le32(0)); out.write(le16(name.size)); out.write(le16(0)); out.write(name)
        out.write(le32(0x08074b50)); out.write(le32(0)); out.write(le32(0)); out.write(le32(0))
        val dbOff = out.size()
        out.write(le32(0x04034b50)); out.write(le16(20)); out.write(le16(0)); out.write(le16(0)); out.write(le16(0)); out.write(le16(0))
        out.write(le32(crcDb)); out.write(le32(dbData.size)); out.write(le32(dbData.size)); out.write(le16(db.size)); out.write(le16(0)); out.write(db); out.write(dbData)
        val cdStart = out.size()
        fun cd(n: ByteArray, flag: Int, crc: Int, size: Int, off: Int) {
            out.write(le32(0x02014b50)); out.write(le16(20)); out.write(le16(20)); out.write(le16(flag)); out.write(le16(0)); out.write(le16(0)); out.write(le16(0))
            out.write(le32(crc)); out.write(le32(size)); out.write(le32(size)); out.write(le16(n.size)); out.write(le16(0)); out.write(le16(0))
            out.write(le16(0)); out.write(le16(0)); out.write(le32(0)); out.write(le32(off)); out.write(n)
        }
        cd(name, 0x8, 0, 0, 0)
        cd(db, 0, crcDb, dbData.size, dbOff)
        val cdSize = out.size() - cdStart
        out.write(le32(0x06054b50)); out.write(le16(0)); out.write(le16(0)); out.write(le16(2)); out.write(le16(2)); out.write(le32(cdSize)); out.write(le32(cdStart)); out.write(le16(0))
        val f = File(dir, "dd.zip")
        f.writeBytes(out.toByteArray())
        return f
    }

    @Test fun plain_file_in_my_number_folder_is_kept_and_backup_completes() {
        val p = phone("plain")
        val jmpDir = File(p.nb, "jmp").also { it.mkdirs() }
        File(jmpDir, "jmp-account.v1").writeBytes(p.jmp.wrap("ACCT".toByteArray()))
        // A plain file that is not resource-id. 2.2.47 tried to unwrap it and failed the whole backup.
        File(jmpDir, "legacy-note").writeText("plain legacy content")
        File(p.nb, "phonelink").mkdirs()
        File(p.nb, "phonelink/plain-old").writeBytes(byteArrayOf(5, 6))
        val archive = chatArchive(p.root)
        val problem = pc.android.home.KeylineBackupCheck.exportProblem(
            identityExpected = false, identity = { null },
            data = { p.backup().exportBlob(pass.toCharArray()).blob },
            write = { KeylineFullBackup.addEntriesInPlace(archive, it) },
            readBack = { KeylineFullBackup.readEntry(archive, it) },
        )
        assertNull(problem)
        val blob = KeylineFullBackup.readEntry(archive, KeylineCompleteBackup.DATA_ENTRY)!!
        val entries = p.backup().readEntries(blob, pass.toCharArray()).associateBy { it.path }
        assertEquals("plain legacy content", String(entries["jmp/legacy-note"]!!.data))
        assertEquals(KeylineCompleteBackup.PLAIN, entries["jmp/legacy-note"]!!.kind)
        assertArrayEquals(byteArrayOf(5, 6), entries["phonelink/plain-old"]!!.data)
        assertEquals(KeylineCompleteBackup.WRAP_JMP, entries["jmp/jmp-account.v1"]!!.kind)
        assertEquals("ACCT", String(entries["jmp/jmp-account.v1"]!!.data))
    }

    @Test fun wrapped_file_this_phone_cannot_open_still_fails_and_is_not_dropped() {
        val p = phone("bad")
        File(p.nb, "jmp").mkdirs()
        File(p.nb, "jmp/jmp-texts.v1").writeBytes(SoftWrapper().wrap("secret".toByteArray()))
        try { p.backup().exportBlob(pass.toCharArray()); fail("must fail") } catch (e: KeylineCompleteBackup.IncompleteBackupException) {
            assertEquals(listOf("jmp/jmp-texts.v1"), e.files)
        }
    }

    @Test fun archive_with_stored_data_descriptor_gets_my_number_added() {
        val p = phone("zip")
        val archive = storedDescriptorArchive(p.root)
        // Confirm the old reader fails on this archive.
        val oldFails = try {
            java.util.zip.ZipInputStream(archive.inputStream()).use { z -> while (z.nextEntry != null) { while (z.read(ByteArray(64)) >= 0) {} } }
            false
        } catch (e: java.util.zip.ZipException) { true }
        assertTrue("test archive should trip ZipInputStream", oldFails)
        val extra = mapOf(KeylineCompleteBackup.DATA_ENTRY to byteArrayOf(4, 5, 6), KeylineFullBackup.IDENTITY_ENTRY to byteArrayOf(7))
        KeylineFullBackup.addEntriesInPlace(archive, extra)
        assertArrayEquals(byteArrayOf(4, 5, 6), KeylineFullBackup.readEntry(archive, KeylineCompleteBackup.DATA_ENTRY))
        assertArrayEquals(byteArrayOf(7), KeylineFullBackup.readEntry(archive, KeylineFullBackup.IDENTITY_ENTRY))
        ZipFile(archive).use { z ->
            assertArrayEquals(ByteArray(300) { 7 }, z.getInputStream(z.getEntry("simplex_v1_chat.db")).readBytes())
            assertNotNull(z.getEntry("simplex_v1_files/"))
        }
    }

    @Test fun failure_is_recorded_with_stage_type_and_category_and_survives_restart() {
        val p = phone("log")
        KeylineBackupLog.bind(p.nb)
        File(p.nb, "jmp").mkdirs()
        File(p.nb, "jmp/jmp-texts.v1").writeBytes(SoftWrapper().wrap("x".toByteArray()))
        val archive = chatArchive(p.root)
        val problem = pc.android.home.KeylineBackupCheck.exportProblem(
            identityExpected = false, identity = { null },
            data = { p.backup().exportBlob(pass.toCharArray()).blob },
            write = { KeylineFullBackup.addEntriesInPlace(archive, it) },
            readBack = { KeylineFullBackup.readEntry(archive, it) },
        )
        assertEquals(pc.android.home.KeylineBackupCheck.EXPORT_FAILED, problem)
        val log = KeylineBackupLog.read()
        assertTrue(log, log.contains("backup data failed IncompleteBackupException My Number"))
        assertFalse(log.contains("jmp-texts"))
        // Restart: bind again and read the same file.
        KeylineBackupLog.bind(p.nb)
        assertEquals(log, KeylineBackupLog.read())
    }

    @Test fun log_never_keeps_sensitive_text() {
        val p = phone("safe")
        KeylineBackupLog.bind(p.nb)
        val secret = IllegalStateException("password=hunter2 phone=+15551234567 key=AAAA token=xyz contact=Alice message=hello")
        KeylineBackupLog.fail("backup", "identity", secret, "identity")
        KeylineBackupLog.fail("restore", "stage", secret, "jmp/line-+15551234567/jmp-texts.v1")
        KeylineBackupLog.step("backup", "password is hunter2", false, "Alice +15551234567")
        val log = KeylineBackupLog.read()
        for (bad in listOf("hunter2", "15551234567", "AAAA", "xyz", "Alice", "hello", "password=", "jmp-texts")) assertFalse(bad, log.contains(bad))
        assertTrue(log, log.contains("backup identity failed IllegalStateException identity"))
        assertTrue(log, log.contains("restore stage failed IllegalStateException none"))
    }

    @Test fun log_size_is_limited() {
        val p = phone("size")
        KeylineBackupLog.bind(p.nb)
        repeat(2000) { KeylineBackupLog.step("backup", "start", true) }
        val f = File(p.nb, KeylineBackupLog.FILE)
        assertTrue(f.length() <= KeylineBackupLog.MAX_BYTES)
        assertTrue(KeylineBackupLog.read().contains("backup start ok"))
    }
}

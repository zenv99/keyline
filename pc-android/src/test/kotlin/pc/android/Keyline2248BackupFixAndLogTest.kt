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

    /** Same checks as KeystoreSeedWrapper.unwrap: longer than 13 bytes and first byte 1, then AES-GCM. */
    private class FormatWrapper(private val inner: SoftWrapper = SoftWrapper()) : pc.identity.SeedWrapper {
        override val hardwareBacked = false; override val strongBox = false
        override fun wrap(plain: ByteArray) = inner.wrap(plain)
        override fun unwrap(w: ByteArray): ByteArray {
            require(w.size > 13 && w[0] == 1.toByte()) { "bad wrapped key" }
            return inner.unwrap(w)
        }
    }

    private class Phone(val root: File) {
        val nb = File(root, "no_backup").also { it.mkdirs() }
        val jmp = FormatWrapper(); val pl = FormatWrapper(); val plus = SoftWrapper(); val book = SoftWrapper(); val mesh = SoftWrapper(); val bridge = SoftWrapper()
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

    @Test fun known_plain_files_are_kept_and_backup_completes() {
        val p = phone("plain")
        val jmpDir = File(p.nb, "jmp").also { it.mkdirs() }
        File(jmpDir, "jmp-account.v1").writeBytes(p.jmp.wrap("ACCT".toByteArray()))
        // Known plain files the app writes: resource id, media, referral code.
        File(jmpDir, "resource-id").writeText("keyline-0a1b2c3d")
        File(jmpDir, "jmp-media").mkdirs(); File(jmpDir, "jmp-media/dl_t1.img").writeBytes(byteArrayOf(9, 8, 7))
        File(jmpDir, "line-two/jmp-media").mkdirs(); File(jmpDir, "line-two/jmp-media/dl_t2.img").writeBytes(byteArrayOf(1, 2))
        File(p.nb, "jmp-media").mkdirs(); File(p.nb, "jmp-media/img_1.jpg").writeBytes(byteArrayOf(3))
        File(p.nb, "phonelink").mkdirs()
        File(p.nb, "phonelink/invite-code").writeText("abc123\n")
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
        assertEquals("keyline-0a1b2c3d", String(entries["jmp/resource-id"]!!.data))
        assertEquals(KeylineCompleteBackup.PLAIN, entries["jmp/resource-id"]!!.kind)
        assertArrayEquals(byteArrayOf(9, 8, 7), entries["jmp/jmp-media/dl_t1.img"]!!.data)
        assertArrayEquals(byteArrayOf(1, 2), entries["jmp/line-two/jmp-media/dl_t2.img"]!!.data)
        assertArrayEquals(byteArrayOf(3), entries["jmp-media/img_1.jpg"]!!.data)
        assertEquals("abc123\n", String(entries["phonelink/invite-code"]!!.data))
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

    @Test fun empty_truncated_or_header_damaged_wrapped_files_fail_the_backup() {
        fun failsWith(name: String, path: String, bytes: ByteArray) {
            val p = phone(name)
            File(p.nb, "jmp").mkdirs(); File(p.nb, "phonelink").mkdirs()
            File(p.nb, "jmp/jmp-account.v1").writeBytes(p.jmp.wrap("ACCT".toByteArray()))
            File(p.nb, path).writeBytes(bytes)
            val archive = chatArchive(p.root)
            KeylineBackupLog.bind(p.nb)
            File(p.nb, KeylineBackupLog.FILE).delete()
            val problem = pc.android.home.KeylineBackupCheck.exportProblem(
                identityExpected = false, identity = { null },
                data = { p.backup().exportBlob(pass.toCharArray()).blob },
                write = { KeylineFullBackup.addEntriesInPlace(archive, it) },
                readBack = { KeylineFullBackup.readEntry(archive, it) },
            )
            assertEquals(path, pc.android.home.KeylineBackupCheck.EXPORT_FAILED, problem)
            assertFalse(path, KeylineFullBackup.entries(archive).contains(KeylineCompleteBackup.DATA_ENTRY))
            val cat = if (path.startsWith("phonelink/")) "Phone Link" else "My Number"
            assertTrue(path + " " + KeylineBackupLog.read(), KeylineBackupLog.read().contains("backup data failed IncompleteBackupException " + cat))
        }
        val good = FormatWrapper()
        // Empty file on a wrapped path.
        failsWith("empty", "jmp/jmp-texts.v1", ByteArray(0))
        // Wrapped file truncated to 13 bytes or fewer.
        val wrappedTexts = good.wrap("texts".toByteArray())
        failsWith("trunc", "phonelink/phonelink.v1", wrappedTexts.copyOf(10))
        // Wrapped file whose first byte is no longer 0x01.
        val damaged = good.wrap("calls".toByteArray()).also { it[0] = 2 }
        failsWith("damaged", "jmp/jmp-calls.v1", damaged)
    }
}

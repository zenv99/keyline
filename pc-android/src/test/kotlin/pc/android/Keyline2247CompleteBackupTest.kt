package pc.android

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.bridge.api.BridgeAccount
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.home.KeylineCompleteBackup
import pc.android.home.KeylineFullBackup
import pc.android.mesh.AesGcmMeshCipher
import pc.android.mesh.EncryptedMeshStore
import pc.android.mesh.PersistedMeshState
import pc.android.phonelink.PhoneLinkStore
import pc.android.phonelink.jmp.*
import pc.bridge.api.BridgeKind
import pc.identity.BackupException
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class Keyline2247CompleteBackupTest {
    private val pass = "synthetic-backup-pass"

    private class Phone(val root: File) {
        val nb = File(root, "no_backup").also { it.mkdirs() }
        val jmp = SoftWrapper(); val pl = SoftWrapper(); val plus = SoftWrapper(); val book = SoftWrapper(); val mesh = SoftWrapper(); val bridge = SoftWrapper()
        fun backup() = KeylineCompleteBackup(nb, { jmp }, { pl }, { plus }, { book }, { mesh }, { bridge })
    }

    private fun phone(name: String): Phone {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Phone(File(ctx.noBackupFilesDir, "cb-$name-" + System.nanoTime()).also { it.mkdirs() })
    }

    private fun chatArchive(dir: File): File {
        val a = File(dir, "backup.zip")
        ZipOutputStream(a.outputStream()).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("simplex_v1_chat.db", ByteArray(2000) { 1 }); put("simplex_v1_agent.db", ByteArray(800) { 2 })
        }
        return a
    }

    private fun fillOldPhone(p: Phone): Triple<JmpAccount, ByteArray, ByteArray> {
        val jmpDir = File(p.nb, "jmp").also { it.mkdirs() }
        val acc = JmpAccount("synthuser@jabber.fr", "synthetic-pass-123")
        val v = JmpVault(jmpDir, p.jmp)
        v.saveAccount(acc)
        v.saveTexts(listOf(JmpText("t1", "+15550001111", false, "hello synthetic", 1_000, JmpText.State.RECEIVED)))
        v.saveCalls(listOf(JmpCallEntry("c1", "+15550001111", JmpCallEntry.Dir.MISSED, 2_000)))
        v.saveHidden(listOf("D|i|abc|def"))
        JmpMultiVault(jmpDir, p.jmp).saveLines(listOf(JmpLine("primary", acc, "+15559990000")))
        val second = JmpAccount("second@jabber.fr", "synthetic-pass-456")
        JmpVault(File(jmpDir, "line-two").also { it.mkdirs() }, p.jmp).saveTexts(listOf(JmpText("t2", "+15550002222", true, "second line", 3_000, JmpText.State.SENT)))
        JmpMultiVault(jmpDir, p.jmp).saveLines(listOf(JmpLine("primary", acc, "+15559990000"), JmpLine("two", second, "+15559990001")))
        File(jmpDir, "resource-id").writeText("keyline-0a1b2c3d")
        File(jmpDir, "jmp-media").mkdirs(); File(jmpDir, "jmp-media/dl_t1.img").writeBytes(byteArrayOf(9, 8, 7))
        // Phone Link unlock and Plus: wrapped raw content, as stored.
        File(p.nb, "phonelink").mkdirs()
        File(p.nb, "phonelink/phonelink.v1").writeBytes(p.pl.wrap("PLC1|SYNTHETIC".toByteArray()))
        File(p.nb, "pc-plus").mkdirs()
        File(p.nb, "pc-plus/plus.v1").writeBytes(p.plus.wrap("PLUS-SYNTHETIC".toByteArray()))
        File(p.nb, "pc-phonebook.bin").writeBytes(p.book.wrap("BOOK".toByteArray()))
        // Meshtastic and bridges: random data key wrapped by Keystore.
        val meshDek = ByteArray(32) { 5 }
        File(p.nb, "pc-mesh").mkdirs(); File(p.nb, "pc-mesh/dek.wrap").writeBytes(p.mesh.wrap(meshDek))
        EncryptedMeshStore(File(p.nb, "pc-mesh"), AesGcmMeshCipher(meshDek)).save(PersistedMeshState(myNodeNum = 4242L))
        val brDek = ByteArray(32) { 0x11 }
        val brDir = File(p.nb, "pc-bridges").also { it.mkdirs() }
        File(brDir, "dek.wrap").writeBytes(p.bridge.wrap(brDek))
        val bs = EncryptedBridgeStore(brDir, AesGcmBridgeCipher(brDek))
        bs.saveAccount(BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "1555@s.whatsapp.net", useTorProxy = false), "wa-secret")
        bs.saveAccount(BridgeAccount("signal-primary", BridgeKind.SIGNAL, "Signal", "1555", useTorProxy = false), "sig-secret")
        bs.saveAccount(BridgeAccount("bluebubbles-primary", BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "https://mac.local", useTorProxy = false), "bb-secret")
        bs.saveSessionBlob("whatsapp-primary", ByteArray(32) { 7 })
        File(brDir, "wa-db").mkdirs(); File(brDir, "wa-db/wa-session-abc.xtsdb").writeBytes(byteArrayOf(1, 1, 2))
        File(brDir, "signal-db").mkdirs(); File(brDir, "signal-db/sig-session-abc.sqlcipher").writeBytes(byteArrayOf(3, 3, 4))
        return Triple(acc, meshDek, brDek)
    }

    @Test fun full_export_and_restore_onto_fresh_phone_with_new_keystore_keys() {
        val old = phone("old")
        val (acc, _, _) = fillOldPhone(old)
        val repo = IdentityRepository(File(old.nb, "pc-identity"), SoftWrapper())
        val ident = repo.create()
        val archive = chatArchive(old.root)
        val data = old.backup().exportBlob(pass.toCharArray())
        assertNotNull(data.blob)
        assertEquals(emptyList<String>(), data.skipped)
        val extra = LinkedHashMap<String, ByteArray>()
        extra[KeylineFullBackup.IDENTITY_ENTRY] = KeylineFullBackup.identityBlob(repo, pass.toCharArray())!!
        extra[KeylineCompleteBackup.DATA_ENTRY] = data.blob!!
        KeylineFullBackup.addEntriesInPlace(archive, extra)
        val entries = KeylineFullBackup.entries(archive)
        assertTrue(entries.containsAll(listOf("simplex_v1_chat.db", "simplex_v1_agent.db", KeylineFullBackup.IDENTITY_ENTRY, KeylineCompleteBackup.DATA_ENTRY)))
        assertEquals(1, entries.count { it == KeylineCompleteBackup.DATA_ENTRY })
        val rawZip = archive.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(rawZip.contains("synthetic-pass-123"))
        assertFalse(data.blob!!.toString(Charsets.ISO_8859_1).contains("hello synthetic"))

        // Fresh phone: empty, every Keystore key is new.
        val new = phone("new")
        val newIdWrapper = SoftWrapper()
        assertTrue(KeylineFullBackup.restoreIdentity(IdentityRepository(File(new.nb, "pc-identity"), newIdWrapper), archive, pass.toCharArray()).identity)
        assertEquals(ident.publicKey, IdentityRepository(File(new.nb, "pc-identity"), newIdWrapper).load()!!.publicKey)
        val r = new.backup().restore(archive, pass.toCharArray())
        assertTrue(r.present)
        assertEquals(data.files, r.files)

        val jmpDir = File(new.nb, "jmp")
        val v = JmpVault(jmpDir, new.jmp)
        assertEquals(acc, v.account())
        assertEquals("hello synthetic", v.texts().single().body)
        assertEquals(1, v.calls().size)
        assertEquals(listOf("D|i|abc|def"), v.hidden())
        assertEquals(listOf("+15559990000", "+15559990001"), JmpMultiVault(jmpDir, new.jmp).lines().map { it.number })
        assertEquals("second line", JmpVault(File(jmpDir, "line-two"), new.jmp).texts().single().body)
        assertEquals("keyline-0a1b2c3d", File(jmpDir, "resource-id").readText())
        assertArrayEquals(byteArrayOf(9, 8, 7), File(jmpDir, "jmp-media/dl_t1.img").readBytes())
        assertEquals("PLC1|SYNTHETIC", String(new.pl.unwrap(File(new.nb, "phonelink/phonelink.v1").readBytes())))
        assertEquals("PLUS-SYNTHETIC", String(new.plus.unwrap(File(new.nb, "pc-plus/plus.v1").readBytes())))
        assertEquals("BOOK", String(new.book.unwrap(File(new.nb, "pc-phonebook.bin").readBytes())))
        // Old phone's keys cannot open the restored files; the new keys can.
        assertNull(runCatching { JmpVault(jmpDir, old.jmp).account() }.getOrNull())
        val meshDek = new.mesh.unwrap(File(new.nb, "pc-mesh/dek.wrap").readBytes())
        assertEquals(4242L, EncryptedMeshStore(File(new.nb, "pc-mesh"), AesGcmMeshCipher(meshDek)).load().myNodeNum)
        val brDek = new.bridge.unwrap(File(new.nb, "pc-bridges/dek.wrap").readBytes())
        val bs = EncryptedBridgeStore(File(new.nb, "pc-bridges"), AesGcmBridgeCipher(brDek))
        assertEquals(setOf("whatsapp-primary", "signal-primary", "bluebubbles-primary"), bs.loadAccounts().map { it.id }.toSet())
        assertEquals("bb-secret", bs.loadSecret("bluebubbles-primary"))
        assertArrayEquals(ByteArray(32) { 7 }, bs.loadSessionBlob("whatsapp-primary"))
        assertArrayEquals(byteArrayOf(1, 1, 2), File(new.nb, "pc-bridges/wa-db/wa-session-abc.xtsdb").readBytes())
        assertArrayEquals(byteArrayOf(3, 3, 4), File(new.nb, "pc-bridges/signal-db/sig-session-abc.sqlcipher").readBytes())
        ZipFile(archive).use { z -> assertNotNull(z.getEntry("simplex_v1_chat.db")) }
    }

    @Test fun wrong_password_restores_nothing() {
        val old = phone("old")
        fillOldPhone(old)
        val archive = chatArchive(old.root)
        KeylineFullBackup.addEntriesInPlace(archive, mapOf(KeylineCompleteBackup.DATA_ENTRY to old.backup().exportBlob(pass.toCharArray()).blob!!))
        val new = phone("new")
        try { new.backup().restore(archive, "wrong-password-123".toCharArray()); fail() } catch (e: BackupException) {}
        assertFalse(File(new.nb, "jmp").exists())
        assertFalse(File(new.nb, "pc-bridges").exists())
        // An identity blob is not accepted as a data blob.
        val repo = IdentityRepository(File(old.nb, "pc-identity"), SoftWrapper()); repo.create()
        try { new.backup().readEntries(KeylineFullBackup.identityBlob(repo, pass.toCharArray())!!, pass.toCharArray()); fail() } catch (e: BackupException) {}
    }

    @Test fun old_2246_backup_without_data_entry_still_restores_chats_and_identity() {
        val old = phone("old")
        val repo = IdentityRepository(File(old.nb, "pc-identity"), SoftWrapper())
        val ident = repo.create()
        val archive = chatArchive(old.root)
        KeylineFullBackup.addIdentityInPlace(archive, KeylineFullBackup.identityBlob(repo, pass.toCharArray())!!)
        assertFalse(KeylineFullBackup.entries(archive).contains(KeylineCompleteBackup.DATA_ENTRY))
        val new = phone("new")
        val repo2 = IdentityRepository(File(new.nb, "pc-identity"), SoftWrapper())
        assertTrue(KeylineFullBackup.restoreIdentity(repo2, archive, pass.toCharArray()).identity)
        assertEquals(ident.publicKey, repo2.load()!!.publicKey)
        val r = new.backup().restore(archive, pass.toCharArray())
        assertFalse(r.present)
        assertEquals(0, r.files)
        ZipFile(archive).use { z -> assertNotNull(z.getEntry("simplex_v1_chat.db")); assertNotNull(z.getEntry("simplex_v1_agent.db")) }
    }

    @Test fun unsafe_paths_in_backup_are_ignored() {
        val p = phone("paths")
        assertFalse(KeylineCompleteBackup.safePath("../x"))
        assertFalse(KeylineCompleteBackup.safePath("jmp/../../x"))
        assertFalse(KeylineCompleteBackup.safePath("/jmp/a"))
        assertFalse(KeylineCompleteBackup.safePath("pc-identity/identity.v1"))
        assertTrue(KeylineCompleteBackup.safePath("jmp/line-two/jmp-texts.v1"))
        assertTrue(KeylineCompleteBackup.safePath("pc-phonebook.bin"))
        assertNotNull(p)
    }

    @Test fun export_failure_is_reported_and_backup_is_not_complete() {
        val old = phone("old")
        fillOldPhone(old)
        // One My Number file that this phone's key cannot open.
        File(old.nb, "jmp/jmp-texts.v1").writeBytes(SoftWrapper().wrap("x".toByteArray()))
        try { old.backup().exportBlob(pass.toCharArray()); fail("unreadable store must fail the export") } catch (e: KeylineCompleteBackup.IncompleteBackupException) {
            assertEquals(listOf("jmp/jmp-texts.v1"), e.files)
        }
        val archive = chatArchive(old.root)
        val problem = pc.android.home.KeylineBackupCheck.exportProblem(
            identityExpected = false, identity = { null },
            data = { old.backup().exportBlob(pass.toCharArray()).blob },
            write = { KeylineFullBackup.addEntriesInPlace(archive, it) },
            readBack = { KeylineFullBackup.readEntry(archive, it) },
        )
        assertEquals(pc.android.home.KeylineBackupCheck.EXPORT_FAILED, problem)
        assertFalse(KeylineFullBackup.entries(archive).contains(KeylineCompleteBackup.DATA_ENTRY))
        // Data key missing for bridge data is also incomplete.
        val old2 = phone("old2")
        fillOldPhone(old2)
        File(old2.nb, "pc-bridges/dek.wrap").delete()
        try { old2.backup().exportBlob(pass.toCharArray()); fail() } catch (e: KeylineCompleteBackup.IncompleteBackupException) {
            assertTrue(e.files.contains("pc-bridges/dek.wrap"))
        }
        // Writing the entry fails, or the saved file does not contain it: not complete.
        assertEquals(pc.android.home.KeylineBackupCheck.EXPORT_FAILED, pc.android.home.KeylineBackupCheck.exportProblem(false, { null }, { byteArrayOf(1) }, { throw java.io.IOException() }, { null }))
        assertEquals(pc.android.home.KeylineBackupCheck.EXPORT_FAILED, pc.android.home.KeylineBackupCheck.exportProblem(false, { null }, { byteArrayOf(1) }, { }, { null }))
        // Identity expected but missing: not complete.
        assertEquals(pc.android.home.KeylineBackupCheck.EXPORT_FAILED, pc.android.home.KeylineBackupCheck.exportProblem(true, { null }, { null }, { }, { null }))
        // Everything saved and read back: complete.
        val ok = phone("ok"); fillOldPhone(ok)
        val a2 = chatArchive(ok.root)
        assertNull(pc.android.home.KeylineBackupCheck.exportProblem(false, { null }, { ok.backup().exportBlob(pass.toCharArray()).blob }, { KeylineFullBackup.addEntriesInPlace(a2, it) }, { KeylineFullBackup.readEntry(a2, it) }))
        assertTrue(KeylineFullBackup.entries(a2).contains(KeylineCompleteBackup.DATA_ENTRY))
    }

    @Test fun restore_failure_is_reported_to_the_user() {
        val c = pc.android.home.KeylineBackupCheck
        assertNull(c.restoreNote(identityOk = true, dataPresent = true, dataFailed = 0))
        assertEquals(c.RESTORE_DATA_FAILED, c.restoreNote(true, null, 0))
        assertEquals(c.RESTORE_DATA_PARTIAL, c.restoreNote(true, true, 2))
        assertEquals(c.RESTORE_NO_DATA, c.restoreNote(true, false, 0))
        assertEquals(c.RESTORE_ID_FAILED, c.restoreNote(false, true, 0))
        // A damaged data entry makes restore throw, which the screen reports.
        val old = phone("old"); fillOldPhone(old)
        val archive = chatArchive(old.root)
        val blob = old.backup().exportBlob(pass.toCharArray()).blob!!
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 1).toByte()
        KeylineFullBackup.addEntriesInPlace(archive, mapOf(KeylineCompleteBackup.DATA_ENTRY to blob))
        val new = phone("new")
        val thrown = runCatching { new.backup().restore(archive, pass.toCharArray()) }.isFailure
        assertTrue(thrown)
        assertEquals(c.RESTORE_DATA_FAILED, c.restoreNote(true, null, 0))
    }
}

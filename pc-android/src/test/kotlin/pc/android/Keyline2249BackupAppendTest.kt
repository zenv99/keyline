package pc.android

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.home.KeylineCompleteBackup
import pc.android.home.KeylineFullBackup
import pc.android.phonelink.jmp.*
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class Keyline2249BackupAppendTest {
    private val pass = "synthetic-backup-pass"

    private class Phone(val root: File) {
        val nb = File(root, "no_backup").also { it.mkdirs() }
        val jmp = SoftWrapper(); val pl = SoftWrapper(); val plus = SoftWrapper(); val book = SoftWrapper(); val mesh = SoftWrapper(); val bridge = SoftWrapper()
        fun backup() = KeylineCompleteBackup(nb, { jmp }, { pl }, { plus }, { book }, { mesh }, { bridge })
    }

    private fun phone(name: String): Phone {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Phone(File(ctx.noBackupFilesDir, "b49-$name-" + System.nanoTime()).also { it.mkdirs() })
    }

    private fun le(out: ByteArrayOutputStream, v: Long, n: Int) { for (i in 0 until n) out.write(((v shr (8 * i)) and 0xff).toInt()) }

    /** Archive in the format of the Haskell zip writer used by the core: deflate, Zip64 extra field in every local header. */
    private fun coreArchive(dir: File, files: Map<String, ByteArray>): File {
        val out = ByteArrayOutputStream()
        data class C(val name: ByteArray, val crc: Long, val cs: Int, val us: Int, val off: Int)
        val cds = ArrayList<C>()
        for ((name, data) in files) {
            val nb = name.toByteArray()
            val crc = CRC32().apply { update(data) }.value
            val d = Deflater(9, true); d.setInput(data); d.finish()
            val bo = ByteArrayOutputStream(); val buf = ByteArray(8192)
            while (!d.finished()) { val n = d.deflate(buf); bo.write(buf, 0, n) }
            val comp = bo.toByteArray()
            val off = out.size()
            le(out, 0x04034b50, 4); le(out, 45, 2); le(out, 0, 2); le(out, 8, 2); le(out, 0, 2); le(out, 0, 2)
            le(out, crc, 4); le(out, comp.size.toLong(), 4); le(out, data.size.toLong(), 4); le(out, nb.size.toLong(), 2); le(out, 20, 2)
            out.write(nb); le(out, 1, 2); le(out, 16, 2); le(out, data.size.toLong(), 8); le(out, comp.size.toLong(), 8)
            out.write(comp)
            cds.add(C(nb, crc, comp.size, data.size, off))
        }
        val cdOff = out.size()
        for (c in cds) {
            le(out, 0x02014b50, 4); le(out, 0x031e, 2); le(out, 45, 2); le(out, 0, 2); le(out, 8, 2); le(out, 0, 2); le(out, 0, 2)
            le(out, c.crc, 4); le(out, c.cs.toLong(), 4); le(out, c.us.toLong(), 4); le(out, c.name.size.toLong(), 2); le(out, 0, 2); le(out, 0, 2)
            le(out, 0, 2); le(out, 0, 2); le(out, 0, 4); le(out, c.off.toLong(), 4); out.write(c.name)
        }
        val cdSize = out.size() - cdOff
        le(out, 0x06054b50, 4); le(out, 0, 2); le(out, 0, 2); le(out, cds.size.toLong(), 2); le(out, cds.size.toLong(), 2); le(out, cdSize.toLong(), 4); le(out, cdOff.toLong(), 4); le(out, 0, 2)
        val f = File(dir, "keyline.core.zip")
        f.writeBytes(out.toByteArray())
        return f
    }

    private fun fillOldPhone(p: Phone) {
        val jmpDir = File(p.nb, "jmp").also { it.mkdirs() }
        val acc = JmpAccount("synthuser@jabber.fr", "synthetic-pass-123")
        val v = JmpVault(jmpDir, p.jmp)
        v.saveAccount(acc)
        v.saveTexts(listOf(JmpText("t1", "+15550001111", false, "hello synthetic", 1_000, JmpText.State.RECEIVED)))
        v.saveCalls(listOf(JmpCallEntry("c1", "+15550001111", JmpCallEntry.Dir.MISSED, 2_000)))
        JmpMultiVault(jmpDir, p.jmp).saveLines(listOf(JmpLine("primary", acc, "+15559990000")))
        val second = JmpAccount("second@jabber.fr", "synthetic-pass-456")
        JmpVault(File(jmpDir, "line-two").also { it.mkdirs() }, p.jmp).saveTexts(listOf(JmpText("t2", "+15550002222", true, "second line", 3_000, JmpText.State.SENT)))
        JmpMultiVault(jmpDir, p.jmp).saveLines(listOf(JmpLine("primary", acc, "+15559990000"), JmpLine("two", second, "+15559990001")))
        File(jmpDir, "resource-id").writeText("keyline-0a1b2c3d")
        File(jmpDir, "jmp-media").mkdirs(); File(jmpDir, "jmp-media/dl_t1.img").writeBytes(byteArrayOf(9, 8, 7))
        File(p.nb, "jmp-media").mkdirs(); File(p.nb, "jmp-media/voice_1.m4a").writeBytes(byteArrayOf(4, 4, 4))
        File(p.nb, "phonelink").mkdirs()
        File(p.nb, "phonelink/phonelink.v1").writeBytes(p.pl.wrap("PLC1|SYNTHETIC".toByteArray()))
        JmpNumberLockStore(File(p.nb, "phonelink"), p.pl).put(JmpNumberLockState("synthuser@jabber.fr", true, "4321", 5_000))
        JmpFavoritesStore(File(p.nb, "phonelink"), p.pl).save(emptyList())
        File(p.nb, "phonelink/invite-code").writeText("abc123\n")
        val brDek = ByteArray(32) { 0x11 }
        val brDir = File(p.nb, "pc-bridges").also { it.mkdirs() }
        File(brDir, "dek.wrap").writeBytes(p.bridge.wrap(brDek))
        val bs = EncryptedBridgeStore(brDir, AesGcmBridgeCipher(brDek))
        bs.saveAccount(BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "1555@s.whatsapp.net", useTorProxy = false), "wa-secret")
        bs.saveMediaBlob("whatsapp-primary", "m1", byteArrayOf(6, 6, 6))
    }

    @Test fun round_trip_through_core_format_archive_with_chat_media_and_jmp_data() {
        val old = phone("old")
        fillOldPhone(old)
        val photo = ByteArray(5000) { (it % 251).toByte() }
        val video = ByteArray(70000) { (it % 199).toByte() }
        val voice = ByteArray(3000) { (it % 97).toByte() }
        val doc = "file contents".toByteArray()
        val chatDb = ByteArray(4000) { 1 }
        val archive = coreArchive(old.root, linkedMapOf(
            "simplex_v1_chat.db" to chatDb,
            "simplex_v1_agent.db" to ByteArray(1500) { 2 },
            "simplex_v1_files/img_photo.jpg" to photo,
            "simplex_v1_files/video_clip.mp4" to video,
            "simplex_v1_files/voice_note.m4a" to voice,
            "simplex_v1_files/file_doc.pdf" to doc,
        ))
        val before = archive.readBytes()
        val cdOffBefore = java.nio.ByteBuffer.wrap(before, before.size - 6, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int

        val repo = IdentityRepository(File(old.nb, "pc-identity"), SoftWrapper())
        val ident = repo.create()
        val problem = pc.android.home.KeylineBackupCheck.exportProblem(
            identityExpected = true,
            identity = { KeylineFullBackup.identityBlob(repo, pass.toCharArray()) },
            data = { old.backup().exportBlob(pass.toCharArray()).blob },
            write = { KeylineFullBackup.addEntriesInPlace(archive, it) },
            readBack = { KeylineFullBackup.readEntry(archive, it) },
        )
        assertNull(problem)
        val after = archive.readBytes()
        // Original local headers and compressed chat data, including chat media, are byte-for-byte unchanged.
        assertArrayEquals(before.copyOfRange(0, cdOffBefore), after.copyOfRange(0, cdOffBefore))

        ZipFile(archive).use { z ->
            fun read(n: String) = z.getInputStream(z.getEntry(n)).readBytes()
            assertArrayEquals(chatDb, read("simplex_v1_chat.db"))
            assertArrayEquals(photo, read("simplex_v1_files/img_photo.jpg"))
            assertArrayEquals(video, read("simplex_v1_files/video_clip.mp4"))
            assertArrayEquals(voice, read("simplex_v1_files/voice_note.m4a"))
            assertArrayEquals(doc, read("simplex_v1_files/file_doc.pdf"))
            assertNotNull(z.getEntry(KeylineFullBackup.IDENTITY_ENTRY))
            assertNotNull(z.getEntry(KeylineCompleteBackup.DATA_ENTRY))
        }

        // Fresh phone with new keys.
        val new = phone("new")
        val newId = SoftWrapper()
        assertTrue(KeylineFullBackup.restoreIdentity(IdentityRepository(File(new.nb, "pc-identity"), newId), archive, pass.toCharArray()).identity)
        assertEquals(ident.publicKey, IdentityRepository(File(new.nb, "pc-identity"), newId).load()!!.publicKey)
        val r = new.backup().restore(archive, pass.toCharArray())
        assertTrue(r.present)

        val jmpDir = File(new.nb, "jmp")
        val v = JmpVault(jmpDir, new.jmp)
        assertEquals(JmpAccount("synthuser@jabber.fr", "synthetic-pass-123"), v.account())
        assertEquals("hello synthetic", v.texts().single().body)
        assertEquals(1, v.calls().size)
        assertEquals(listOf("+15559990000", "+15559990001"), JmpMultiVault(jmpDir, new.jmp).lines().map { it.number })
        assertEquals("second line", JmpVault(File(jmpDir, "line-two"), new.jmp).texts().single().body)
        assertEquals("keyline-0a1b2c3d", File(jmpDir, "resource-id").readText())
        assertArrayEquals(byteArrayOf(9, 8, 7), File(jmpDir, "jmp-media/dl_t1.img").readBytes())
        assertArrayEquals(byteArrayOf(4, 4, 4), File(new.nb, "jmp-media/voice_1.m4a").readBytes())
        assertEquals("PLC1|SYNTHETIC", String(new.pl.unwrap(File(new.nb, "phonelink/phonelink.v1").readBytes())))
        val lock = JmpNumberLockStore(File(new.nb, "phonelink"), new.pl).loadAll().single()
        assertTrue(lock.locked); assertEquals("4321", lock.pin)
        assertEquals("abc123\n", File(new.nb, "phonelink/invite-code").readText())
        val brDek = new.bridge.unwrap(File(new.nb, "pc-bridges/dek.wrap").readBytes())
        val bs = EncryptedBridgeStore(File(new.nb, "pc-bridges"), AesGcmBridgeCipher(brDek))
        assertEquals("wa-secret", bs.loadSecret("whatsapp-primary"))
        assertArrayEquals(byteArrayOf(6, 6, 6), bs.loadMediaBlob("whatsapp-primary", "m1"))
        assertNull(runCatching { JmpVault(jmpDir, old.jmp).account() }.getOrNull())
    }

    @Test fun truncated_archive_fails_and_is_not_changed() {
        val p = phone("trunc")
        val archive = coreArchive(p.root, linkedMapOf("simplex_v1_chat.db" to ByteArray(100) { 3 }))
        val bytes = archive.readBytes()
        archive.writeBytes(bytes.copyOf(bytes.size - 10))
        val broken = archive.readBytes()
        try { KeylineFullBackup.addEntriesInPlace(archive, mapOf(KeylineCompleteBackup.DATA_ENTRY to byteArrayOf(1))); fail("must fail") } catch (e: java.io.IOException) { }
        assertArrayEquals(broken, archive.readBytes())
    }
}

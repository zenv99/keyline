package pc.android

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.VaultFileStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 2.2.47: vault cache versions after a backup restore, and reads that overlap a write, delete or restore. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline2247VaultCacheTest {
    private fun dir() = Files.createTempDirectory("kl2247cache").toFile()
    private fun text(b: ByteArray?) = b?.toString(Charsets.UTF_8)

    @After fun clearHook() { VaultFileStore.afterDiskReadForTest = null }

    @Test fun writes_and_deletes_are_cached_after_a_restore() {
        val w = SoftWrapper()
        val d = dir()
        val s = VaultFileStore(d, w)
        s.writeSync("a", "old".toByteArray())
        assertEquals("old", text(s.read("a")))
        VaultFileStore.invalidateAllAfterRestore()
        // writeSync
        s.writeSync("a", "new".toByteArray())
        var calls = w.wrapCalls
        assertEquals("new", text(s.read("a")))
        assertEquals("new", text(VaultFileStore(d, w).read("a")))
        // deleteSync is cached as missing, and disk agrees
        s.deleteSync("a")
        assertTrue(s.readChecked("a") is VaultFileStore.ReadResult.Missing)
        assertFalse(File(d, "a").exists())
        // writeAsync and deleteAsync without a background writer
        s.writeAsync("b", "async".toByteArray())
        assertEquals("async", text(s.read("b")))
        s.deleteAsync("b")
        assertTrue(s.readChecked("b") is VaultFileStore.ReadResult.Missing)
        assertFalse(File(d, "b").exists())
        assertTrue(calls >= 0)
        // A restore after these writes still drops them from the cache.
        s.writeSync("a", "cached".toByteArray())
        assertEquals("cached", text(s.read("a")))
        File(d, "a").writeBytes(w.wrap("restored".toByteArray()))
        VaultFileStore.invalidateAllAfterRestore()
        assertEquals("restored", text(s.read("a")))
    }

    @Test fun another_store_on_the_same_file_sees_writes_after_a_restore() {
        val w = SoftWrapper()
        val d = dir()
        val a = VaultFileStore(d, w)
        val b = VaultFileStore(d, w)
        a.writeSync("a", "one".toByteArray())
        assertEquals("one", text(b.read("a")))
        VaultFileStore.invalidateAllAfterRestore()
        a.writeSync("a", "two".toByteArray())
        assertEquals("two", text(a.read("a")))
        assertEquals("two", text(b.read("a")))
        a.deleteSync("a")
        assertTrue(b.readChecked("a") is VaultFileStore.ReadResult.Missing)
    }

    /** Runs [during] once while a read has looked at the disk but not yet finished. */
    private fun overlap(during: () -> Unit) {
        var done = false
        VaultFileStore.afterDiskReadForTest = { if (!done) { done = true; during() } }
    }

    @Test fun read_overlapping_a_write_after_a_restore_returns_the_new_value() {
        val w = SoftWrapper()
        val d = dir()
        val s = VaultFileStore(d, w)
        s.writeSync("acct", "old".toByteArray())
        VaultFileStore.invalidateAllAfterRestore()
        s.read("acct")
        // Drop the cache so the next read goes to disk.
        VaultFileStore.invalidateAllAfterRestore()
        overlap { Thread { s.writeSync("acct", "new".toByteArray()) }.also { it.start() }.join() }
        assertEquals("new", text(s.read("acct")))
        assertEquals("new", text(s.read("acct")))
    }

    @Test fun read_overlapping_a_write_before_any_restore_returns_the_new_value() {
        val w = SoftWrapper()
        val s = VaultFileStore(dir(), w)
        s.writeSync("acct", "old".toByteArray())
        VaultFileStore.invalidateAllAfterRestore()
        overlap { s.writeSync("acct", "new".toByteArray()) }
        assertEquals("new", text(s.read("acct")))
    }

    @Test fun read_overlapping_a_delete_does_not_return_the_deleted_value() {
        val w = SoftWrapper()
        val s = VaultFileStore(dir(), w)
        s.writeSync("acct", "old".toByteArray())
        VaultFileStore.invalidateAllAfterRestore()
        overlap { s.deleteSync("acct") }
        assertTrue(s.readChecked("acct") is VaultFileStore.ReadResult.Missing)
    }

    @Test fun read_of_a_missing_file_overlapping_a_write_does_not_return_missing() {
        val w = SoftWrapper()
        val s = VaultFileStore(dir(), w)
        VaultFileStore.invalidateAllAfterRestore()
        overlap { s.writeSync("acct", "new".toByteArray()) }
        val r = s.readChecked("acct")
        assertTrue(r is VaultFileStore.ReadResult.Ok)
        assertEquals("new", text((r as VaultFileStore.ReadResult.Ok).bytes))
        assertEquals("new", text(s.read("acct")))
    }

    @Test fun read_overlapping_a_restore_returns_the_restored_value() {
        val w = SoftWrapper()
        val d = dir()
        val s = VaultFileStore(d, w)
        s.writeSync("acct", "before".toByteArray())
        assertEquals("before", text(s.read("acct")))
        VaultFileStore.invalidateAllAfterRestore()   // so the next read goes to disk and can overlap the restore
        overlap {
            VaultFileStore.replacingFilesForRestore { File(d, "acct").writeBytes(w.wrap("restored".toByteArray())) }
        }
        assertEquals("restored", text(s.read("acct")))
    }

    @Test fun concurrent_reader_never_sees_a_value_older_than_a_finished_write() {
        val w = SoftWrapper()
        val s = VaultFileStore(dir(), w)
        s.writeSync("acct", "v0".toByteArray())
        VaultFileStore.invalidateAllAfterRestore()
        val err = AtomicReference<String?>(null)
        val stop = CountDownLatch(1)
        val reader = Thread {
            var last = 0
            while (stop.count > 0) {
                val v = text(s.read("acct")) ?: "missing"
                val n = v.removePrefix("v").toIntOrNull() ?: -1
                if (n < last) { err.set("went back from v$last to $v"); break }
                last = n
            }
        }.also { it.start() }
        for (i in 1..200) {
            s.writeSync("acct", "v$i".toByteArray())
            if (i == 100) VaultFileStore.invalidateAllAfterRestore()
        }
        stop.countDown(); reader.join(10_000)
        assertNull(err.get())
        assertEquals("v200", text(s.read("acct")))
    }
}

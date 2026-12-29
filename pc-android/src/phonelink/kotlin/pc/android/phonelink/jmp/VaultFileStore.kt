package pc.android.phonelink.jmp

import android.content.Context
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.GetNumberProgressStore
import pc.android.phonelink.PhoneLinkLicense
import pc.android.phonelink.PhoneLinkProfileStore
import pc.android.phonelink.PhoneLinkStore
import pc.identity.SeedWrapper
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory cache and ordered atomic file writer for Keystore-wrapped files.
 *
 * Keeps the on-disk format 100% unchanged (atomic .tmp + renameTo) while avoiding repeated
 * hardware Keystore / StrongBox operations on redraws and moving background-safe saves off the main thread.
 *
 * Data-safety invariant: if an existing file on disk fails to decrypt (e.g. transient Keystore error),
 * it is NEVER cached as empty and read-modify-write saves refuse to overwrite it.
 */
class VaultFileStore(
    private val dir: File,
    private val wrapper: SeedWrapper,
    private val asyncWrites: Boolean = false,
    sharedExecutor: ExecutorService? = null,
) {
    sealed class ReadResult {
        object Missing : ReadResult()
        class Ok(val bytes: ByteArray) : ReadResult()
        object Failed : ReadResult()
    }

    private sealed class Entry {
        object Missing : Entry()
        class Data(val bytes: ByteArray) : Entry()
    }

    private sealed class PendingOp {
        class Write(val bytes: ByteArray, val epoch: Long) : PendingOp()
        class Delete(val epoch: Long) : PendingOp()
    }

    private class CachedEntry(val entry: Entry, val version: Long)

    private val canonDir: String = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
    private fun fileKey(name: String): String = "$canonDir\u0000$name"

    private val cacheLock = Any()
    private val ioLock = Any()
    private val cache = HashMap<String, CachedEntry>()
    private val unreadable = HashSet<String>()
    private val pending = HashMap<String, PendingOp>()
    private val scheduled = HashSet<String>()
    private val executor: ExecutorService? = if (asyncWrites) sharedExecutor ?: newWriterExecutor("kl-vault-io") else null

    /** Reads [name], decrypting at most once into memory. A failed decrypt is never cached as empty. */
    fun readChecked(name: String): ReadResult {
        val key = fileKey(name)
        while (true) {
            awaitRestore()
            val ver = versionOf(key)
            synchronized(cacheLock) {
                cachedLocked(name, ver)?.let { return it }
            }
            val step = readDisk(name, key, ver)
            if (step != null) return step
            // A write, delete or restore happened while this read was looking at the disk: read again.
        }
    }

    /** The cached value if it is current for [ver]. Call under [cacheLock]. */
    private fun cachedLocked(name: String, ver: Long): ReadResult? {
        val c = cache[name] ?: return null
        if (c.version != ver) return null
        return when (val e = c.entry) {
            is Entry.Missing -> ReadResult.Missing
            is Entry.Data -> ReadResult.Ok(e.bytes)
        }
    }

    /** One disk read. Returns null when the file changed during the read. */
    private fun readDisk(name: String, key: String, ver: Long): ReadResult? {
        synchronized(cacheLock) {
            val cur = versionOf(key)
            cachedLocked(name, cur)?.let { return it }
            if (cur != ver) return null
        }
        // Only this file's own disk lock is taken, never a lock held by another file's slow write.
        // A restore replacing files is waited for above; one that starts meanwhile changes the version, and the read is retried.
        var missing = false
        var bytes: ByteArray? = null
        synchronized(ioLock) {
            val f = File(dir, name)
            if (!f.exists()) missing = true else bytes = f.readBytes()
        }
        if (missing) {
            afterDiskReadForTest?.invoke()
            synchronized(cacheLock) {
                val curVer = versionOf(key)
                cachedLocked(name, curVer)?.let { return it }
                if (curVer != ver || inFlight(key)) return null
                cache[name] = CachedEntry(Entry.Missing, ver)
                unreadable.remove(name)
                return ReadResult.Missing
            }
        }
        val plain = try {
            wrapper.unwrap(bytes!!)
        } catch (_: Throwable) {
            afterDiskReadForTest?.invoke()
            synchronized(cacheLock) {
                val curVer = versionOf(key)
                // The file was replaced while it was read: not a decrypt failure, read again.
                if (curVer != ver || inFlight(key)) return null
                cachedLocked(name, curVer)?.let { return it }
                unreadable.add(name)
            }
            return ReadResult.Failed
        }
        afterDiskReadForTest?.invoke()
        synchronized(cacheLock) {
            unreadable.remove(name)
            val curVer = versionOf(key)
            cachedLocked(name, curVer)?.let { return it }
            // A write or delete of this file is still on its way to disk, or finished and changed it: read again.
            if (curVer != ver || inFlight(key)) return null
            cache[name] = CachedEntry(Entry.Data(plain), ver)
            return ReadResult.Ok(plain)
        }
    }

    fun read(name: String): ByteArray? = (readChecked(name) as? ReadResult.Ok)?.bytes

    fun isUnreadable(name: String): Boolean = synchronized(cacheLock) { name in unreadable }

    /**
     * Updates the in-memory cache immediately and writes [data] atomically to disk.
     * When [asyncWrites] is true, the hardware wrap + rename runs on the single-threaded background writer
     * (ordered, coalescing so latest state wins, never blocking the caller on hardware I/O).
     * When [guardUnreadable] is true and an existing file previously failed to decrypt, refuses to overwrite it.
     */
    fun writeAsync(name: String, data: ByteArray, guardUnreadable: Boolean = true): Boolean {
        val copy = data.copyOf()
        val epoch: Long
        synchronized(cacheLock) {
            if (guardUnreadable && name in unreadable) return false
            val key = fileKey(name)
            epoch = restoreEpoch.get()
            cache[name] = CachedEntry(Entry.Data(copy), bumpVersion(key))
            unreadable.remove(name)
            if (asyncWrites) {
                // A replaced queued op is still one op for the writer, so it is counted once.
                if (pending.put(name, PendingOp.Write(copy, epoch)) == null) beginFlight(key)
                if (scheduled.add(name)) {
                    executor?.execute { drain(name) }
                }
                return true
            }
        }
        val key = fileKey(name)
        beginFlight(key)
        try {
            writeUnlessRestored(name, copy, epoch)
        } finally {
            endFlight(key)
        }
        return true
    }

    /**
     * Updates the in-memory cache and writes [data] atomically to disk synchronously (ordered after any
     * earlier queued async write to [name]). Use for credentials/sign-in saves that must be durable before
     * a network step. Throws on disk/wrap failure (invalidating the cache entry on failure).
     */
    fun writeSync(name: String, data: ByteArray, guardUnreadable: Boolean = false) {
        val copy = data.copyOf()
        val epoch: Long
        val key = fileKey(name)
        var tookQueued = false
        var began = false
        synchronized(cacheLock) {
            if (guardUnreadable && name in unreadable) {
                throw IllegalStateException("Refusing to overwrite unreadable encrypted file: $name")
            }
            epoch = restoreEpoch.get()
            cache[name] = CachedEntry(Entry.Data(copy), bumpVersion(key))
            unreadable.remove(name)
            tookQueued = pending.remove(name) != null
            beginFlight(key)
            began = true
        }
        // A restore that replaced the file after this save was asked for wins: the older bytes are not written over it.
        val disk = { writeUnlessRestored(name, copy, epoch) }
        try {
            val ex = executor
            if (ex != null) {
                ex.submit(Callable { disk() }).get()
            } else {
                disk()
            }
        } catch (e: ExecutionException) {
            synchronized(cacheLock) { cache.remove(name) }
            throw e.cause ?: e
        } catch (t: Throwable) {
            synchronized(cacheLock) { cache.remove(name) }
            throw t
        } finally {
            if (began) {
                endFlight(key)
                if (tookQueued) endFlight(key)   // this save wrote the disk in place of the queued op
            }
        }
    }

    fun deleteAsync(name: String) {
        val key = fileKey(name)
        val epoch: Long
        synchronized(cacheLock) {
            epoch = restoreEpoch.get()
            cache[name] = CachedEntry(Entry.Missing, bumpVersion(key))
            unreadable.remove(name)
            if (asyncWrites) {
                if (pending.put(name, PendingOp.Delete(epoch)) == null) beginFlight(key)
                if (scheduled.add(name)) {
                    executor?.execute { drain(name) }
                }
                return
            }
        }
        beginFlight(key)
        try {
            deleteUnlessRestored(name, epoch)
        } finally {
            endFlight(key)
        }
    }

    fun deleteSync(name: String) {
        val epoch: Long
        val key = fileKey(name)
        var tookQueued = false
        synchronized(cacheLock) {
            epoch = restoreEpoch.get()
            cache[name] = CachedEntry(Entry.Missing, bumpVersion(key))
            unreadable.remove(name)
            tookQueued = pending.remove(name) != null
            beginFlight(key)
        }
        val disk = { deleteUnlessRestored(name, epoch) }
        try {
            val ex = executor
            if (ex != null) {
                runCatching { ex.submit(Callable { disk() }).get() }
            } else {
                disk()
            }
        } finally {
            endFlight(key)
            if (tookQueued) endFlight(key)   // this delete removed the disk in place of the queued op
        }
    }

    private fun deleteUnlessRestored(name: String, epoch: Long) {
        synchronized(restoreLock) {
            if (restoreEpoch.get() == epoch) deleteDisk(name)
        }
    }

    private fun inFlight(key: String): Boolean = (flights[key]?.get() ?: 0) > 0
    private fun beginFlight(key: String) { flights.computeIfAbsent(key) { java.util.concurrent.atomic.AtomicInteger(0) }.incrementAndGet() }
    private fun endFlight(key: String) {
        flights[key]?.decrementAndGet()
        bumpVersion(key)
    }
    private fun awaitRestore() {
        if (restoresRunning.get() == 0) return
        synchronized(restoreLock) { }
    }

    /** Waits for all queued async writes to finish on disk. Safe to call from background/stop or tests. */
    fun flush(timeoutMs: Long = 10_000L) {
        val ex = executor ?: return
        runCatching { ex.submit(Runnable {}).get(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    private fun drain(name: String) {
        while (true) {
            val op = synchronized(cacheLock) {
                val next = pending.remove(name)
                if (next == null) {
                    scheduled.remove(name)
                    return
                }
                next
            }
            try {
                // Queued before a restore replaced the files: do not write the old data back over the restored data.
                when (op) {
                    is PendingOp.Write -> writeUnlessRestored(name, op.bytes, op.epoch)
                    is PendingOp.Delete -> deleteUnlessRestored(name, op.epoch)
                }
            } catch (_: Throwable) {
            } finally {
                endFlight(fileKey(name))
            }
        }
    }

    private fun writeAtomic(name: String, data: ByteArray) = synchronized(ioLock) {
        dir.mkdirs()
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(wrapper.wrap(data))
        check(tmp.renameTo(File(dir, name)))
    }

    /**
     * Writes unless a restore replaced the files after [epoch]. The slow wrap runs outside [restoreLock]; only the rename
     * takes it, so a restore never lands between the epoch check and the rename, and other files' writes are not held up.
     */
    private fun writeUnlessRestored(name: String, data: ByteArray, epoch: Long) {
        // Its own temp file, so another writer of this file cannot replace it before the rename.
        dir.mkdirs()
        val tmp = File.createTempFile("kl-", ".tmp", dir)
        try {
            tmp.writeBytes(wrapper.wrap(data))
            synchronized(restoreLock) {
                synchronized(ioLock) {
                    if (restoreEpoch.get() == epoch) check(tmp.renameTo(File(dir, name)))
                }
            }
        } finally {
            tmp.delete()
        }
    }

    private fun deleteDisk(name: String) = synchronized(ioLock) {
        File(dir, name).delete()
        File(dir, "$name.tmp").delete()
    }

    companion object {
        private val fileVersions = ConcurrentHashMap<String, AtomicLong>()
        /** Held only while a restore replaces vault files, and by disk writes so they never land in the middle of that. Reads do not take it. */
        private val restoreLock = Any()
        private val restoresRunning = java.util.concurrent.atomic.AtomicInteger(0)
        private val flights = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        private fun versionOf(key: String): Long = (fileVersions[key]?.get() ?: 0L) + restoreEpoch.get()
        private val restoreEpoch = AtomicLong(0L)
        /** 2.2.47: backup restore replaced vault files on disk. Every cached read is dropped on its next use. */
        fun invalidateAllAfterRestore() { restoreEpoch.incrementAndGet() }
        /** Restore counter. It changes while a restore replaces vault files, so in-memory copies can tell they are stale. */
        fun restoreEpochNow(): Long = restoreEpoch.get()
        /**
         * 2.2.47: runs a restore's replacement of vault files (commit or rollback) and then drops every cached read.
         * Disk writes wait for it, so an older write never lands on top of the restored files. Reads wait for it too.
         */
        fun <T> replacingFilesForRestore(replace: () -> T): T = synchronized(restoreLock) {
            restoresRunning.incrementAndGet()
            restoreEpoch.incrementAndGet()
            try { replace() } finally {
                restoreEpoch.incrementAndGet()
                restoresRunning.decrementAndGet()
            }
        }
        /** Same combined version that [versionOf] reads, so a value cached by a write or delete is found after a restore too. */
        private fun bumpVersion(key: String): Long = fileVersions.computeIfAbsent(key) { AtomicLong(0L) }.incrementAndGet() + restoreEpoch.get()
        /** Test only: runs after the disk was looked at and before the version is checked again. */
        @Volatile internal var afterDiskReadForTest: (() -> Unit)? = null
        fun newWriterExecutor(threadName: String): ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, threadName).apply { isDaemon = true }
        }
    }
}

/**
 * Process-wide cached Phone Link stores sharing one KeystoreSeedWrapper ("pc-phonelink-wrap-v1")
 * and one background writer, so opening My Number never constructs 5 separate Keystore wrappers
 * or re-decrypts license/favorites/progress/profile files on the main thread.
 */
object PhoneLinkStores {
    class Holder(
        val dir: File,
        val license: PhoneLinkStore,
        val favorites: JmpFavoritesStore,
        val numberLock: JmpNumberLockStore,
        val progress: GetNumberProgressStore,
        val profile: PhoneLinkProfileStore,
        private val writer: ExecutorService,
    ) {
        @Volatile var warmedUp = false
        fun warmUp() {
            runCatching { license.current() }
            runCatching { favorites.load() }
            runCatching { numberLock.loadAll() }
            runCatching { progress.load() }
            runCatching { profile.load() }
            warmedUp = true
        }
        fun flush(timeoutMs: Long = 10_000L) {
            runCatching { writer.submit(Runnable {}).get(timeoutMs, TimeUnit.MILLISECONDS) }
        }
    }

    private val holders = ConcurrentHashMap<String, Holder>()

    @Volatile internal var wrapperFactory: (Context) -> SeedWrapper = { app ->
        KeystoreSeedWrapper(app, alias = "pc-phonelink-wrap-v1")
    }
    @Volatile internal var licensePublicKey: ByteArray = PhoneLinkLicense.PUBLIC_KEY

    internal fun orderWrapper(ctx: Context): pc.identity.SeedWrapper = wrapperFactory(ctx.applicationContext)

    fun of(ctx: Context): Holder {
        val app = ctx.applicationContext
        val dir = File(app.noBackupFilesDir, "phonelink")
        return holders.computeIfAbsent(dir.absolutePath) {
            val w = wrapperFactory(app)
            val ex = VaultFileStore.newWriterExecutor("kl-phonelink-io")
            Holder(
                dir = dir,
                license = PhoneLinkStore(dir, w, publicKey = licensePublicKey, asyncWrites = true, executor = ex),
                favorites = JmpFavoritesStore(dir, w, asyncWrites = true, executor = ex),
                numberLock = JmpNumberLockStore(dir, w),
                progress = GetNumberProgressStore(dir, w, asyncWrites = true, executor = ex),
                profile = PhoneLinkProfileStore(dir, w, asyncWrites = true, executor = ex),
                writer = ex,
            )
        }
    }

    fun isWarmedUp(ctx: Context): Boolean {
        val dir = File(ctx.applicationContext.noBackupFilesDir, "phonelink")
        return holders[dir.absolutePath]?.warmedUp == true
    }

    fun warmUp(ctx: Context): Holder = of(ctx).also { it.warmUp() }

    fun flush(ctx: Context, timeoutMs: Long = 10_000L) {
        val dir = File(ctx.applicationContext.noBackupFilesDir, "phonelink")
        holders[dir.absolutePath]?.flush(timeoutMs)
    }

    internal fun resetForTest() {
        holders.clear()
        wrapperFactory = { app -> KeystoreSeedWrapper(app, alias = "pc-phonelink-wrap-v1") }
        licensePublicKey = PhoneLinkLicense.PUBLIC_KEY
    }
}

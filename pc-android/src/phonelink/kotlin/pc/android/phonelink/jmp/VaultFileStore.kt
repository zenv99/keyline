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
        class Write(val bytes: ByteArray) : PendingOp()
        object Delete : PendingOp()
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
        val ver = versionOf(key)
        synchronized(cacheLock) {
            val c = cache[name]
            if (c != null && c.version == ver) {
                return when (val e = c.entry) {
                    is Entry.Missing -> ReadResult.Missing
                    is Entry.Data -> ReadResult.Ok(e.bytes)
                }
            }
        }
        val f = File(dir, name)
        if (!f.exists()) {
            synchronized(cacheLock) {
                val curVer = versionOf(key)
                val c = cache[name]
                if (c != null && c.version == curVer) {
                    return when (val e = c.entry) {
                        is Entry.Data -> ReadResult.Ok(e.bytes)
                        is Entry.Missing -> ReadResult.Missing
                    }
                }
                if (curVer == ver) {
                    cache[name] = CachedEntry(Entry.Missing, ver)
                    unreadable.remove(name)
                }
                return ReadResult.Missing
            }
        }
        val plain = try {
            wrapper.unwrap(f.readBytes())
        } catch (_: Throwable) {
            synchronized(cacheLock) {
                if (cache[name]?.version != versionOf(key)) unreadable.add(name)
            }
            return ReadResult.Failed
        }
        synchronized(cacheLock) {
            unreadable.remove(name)
            val curVer = versionOf(key)
            val c = cache[name]
            if (c != null && c.version == curVer) {
                return when (val e = c.entry) {
                    is Entry.Data -> ReadResult.Ok(e.bytes)
                    is Entry.Missing -> ReadResult.Missing
                }
            }
            if (curVer == ver) {
                cache[name] = CachedEntry(Entry.Data(plain), ver)
            }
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
        synchronized(cacheLock) {
            if (guardUnreadable && name in unreadable) return false
            cache[name] = CachedEntry(Entry.Data(copy), bumpVersion(fileKey(name)))
            unreadable.remove(name)
            if (asyncWrites) {
                pending[name] = PendingOp.Write(copy)
                if (scheduled.add(name)) {
                    executor?.execute { drain(name) }
                }
                return true
            }
        }
        writeAtomic(name, copy)
        return true
    }

    /**
     * Updates the in-memory cache and writes [data] atomically to disk synchronously (ordered after any
     * earlier queued async write to [name]). Use for credentials/sign-in saves that must be durable before
     * a network step. Throws on disk/wrap failure (invalidating the cache entry on failure).
     */
    fun writeSync(name: String, data: ByteArray, guardUnreadable: Boolean = false) {
        val copy = data.copyOf()
        synchronized(cacheLock) {
            if (guardUnreadable && name in unreadable) {
                throw IllegalStateException("Refusing to overwrite unreadable encrypted file: $name")
            }
            cache[name] = CachedEntry(Entry.Data(copy), bumpVersion(fileKey(name)))
            unreadable.remove(name)
            pending.remove(name)
        }
        try {
            val ex = executor
            if (ex != null) {
                ex.submit(Callable { writeAtomic(name, copy) }).get()
            } else {
                writeAtomic(name, copy)
            }
        } catch (e: ExecutionException) {
            synchronized(cacheLock) { cache.remove(name) }
            throw e.cause ?: e
        } catch (t: Throwable) {
            synchronized(cacheLock) { cache.remove(name) }
            throw t
        }
    }

    fun deleteAsync(name: String) {
        synchronized(cacheLock) {
            cache[name] = CachedEntry(Entry.Missing, bumpVersion(fileKey(name)))
            unreadable.remove(name)
            if (asyncWrites) {
                pending[name] = PendingOp.Delete
                if (scheduled.add(name)) {
                    executor?.execute { drain(name) }
                }
                return
            }
        }
        deleteDisk(name)
    }

    fun deleteSync(name: String) {
        synchronized(cacheLock) {
            cache[name] = CachedEntry(Entry.Missing, bumpVersion(fileKey(name)))
            unreadable.remove(name)
            pending.remove(name)
        }
        val ex = executor
        if (ex != null) {
            runCatching { ex.submit(Callable { deleteDisk(name) }).get() }
        } else {
            deleteDisk(name)
        }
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
            runCatching {
                when (op) {
                    is PendingOp.Write -> writeAtomic(name, op.bytes)
                    is PendingOp.Delete -> deleteDisk(name)
                }
            }
        }
    }

    private fun writeAtomic(name: String, data: ByteArray) = synchronized(ioLock) {
        dir.mkdirs()
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(wrapper.wrap(data))
        check(tmp.renameTo(File(dir, name)))
    }

    private fun deleteDisk(name: String) = synchronized(ioLock) {
        File(dir, name).delete()
        File(dir, "$name.tmp").delete()
    }

    companion object {
        private val fileVersions = ConcurrentHashMap<String, AtomicLong>()
        private fun versionOf(key: String): Long = (fileVersions[key]?.get() ?: 0L) + restoreEpoch.get()
        private val restoreEpoch = AtomicLong(0L)
        /** 2.2.47: backup restore replaced vault files on disk. Every cached read is dropped on its next use. */
        fun invalidateAllAfterRestore() { restoreEpoch.incrementAndGet() }
        private fun bumpVersion(key: String): Long = fileVersions.computeIfAbsent(key) { AtomicLong(0L) }.incrementAndGet()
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

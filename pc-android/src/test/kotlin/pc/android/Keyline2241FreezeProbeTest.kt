package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.phonelinkentry.PhoneLinkEntry
import pc.identity.SeedWrapper
import java.io.File
import java.security.*
import java.security.spec.KeySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactorySpi
import javax.crypto.spec.SecretKeySpec

/** Software AndroidKeyStore for Robolectric: in-memory AES keys, same JCA calls KeystoreSeedWrapper makes. */
object FakeAndroidKeyStore {
    val keys = java.util.concurrent.ConcurrentHashMap<String, SecretKey>()
    class Spi : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?) = keys[alias]
        override fun engineGetCertificateChain(alias: String) = null
        override fun engineGetCertificate(alias: String) = null
        override fun engineGetCreationDate(alias: String) = java.util.Date()
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out java.security.cert.Certificate>?) { keys[alias] = key as SecretKey }
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out java.security.cert.Certificate>?) {}
        override fun engineSetCertificateEntry(alias: String, cert: java.security.cert.Certificate) {}
        override fun engineDeleteEntry(alias: String) { keys.remove(alias) }
        override fun engineAliases() = java.util.Collections.enumeration(keys.keys)
        override fun engineContainsAlias(alias: String) = keys.containsKey(alias)
        override fun engineSize() = keys.size
        override fun engineIsKeyEntry(alias: String) = keys.containsKey(alias)
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: java.security.cert.Certificate?) = null
        override fun engineStore(stream: java.io.OutputStream?, password: CharArray?) {}
        override fun engineLoad(stream: java.io.InputStream?, password: CharArray?) {}
        override fun engineGetEntry(alias: String, prot: KeyStore.ProtectionParameter?): KeyStore.Entry? = keys[alias]?.let { KeyStore.SecretKeyEntry(it) }
    }
    class Gen : KeyGeneratorSpi() {
        override fun engineInit(random: SecureRandom?) {}
        override fun engineInit(params: java.security.spec.AlgorithmParameterSpec?, random: SecureRandom?) {
            alias = (params as? android.security.keystore.KeyGenParameterSpec)?.keystoreAlias
        }
        override fun engineInit(keysize: Int, random: SecureRandom?) {}
        private var alias: String? = null
        override fun engineGenerateKey(): SecretKey {
            val k = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val sk = SecretKeySpec(k.encoded, "AES")
            alias?.let { keys[it] = sk }
            return sk
        }
    }
    class Fac : SecretKeyFactorySpi() {
        override fun engineGenerateSecret(keySpec: KeySpec?) = null
        override fun engineGetKeySpec(key: SecretKey?, keySpec: Class<*>?): KeySpec? {
            if (keySpec != android.security.keystore.KeyInfo::class.java) return null
            val c = android.security.keystore.KeyInfo::class.java.getDeclaredConstructor().apply { isAccessible = true }
            val info = c.newInstance()
            runCatching { android.security.keystore.KeyInfo::class.java.getDeclaredField("mSecurityLevel").apply { isAccessible = true }.setInt(info, 0) }
            return info
        }
        override fun engineTranslateKey(key: SecretKey?) = key
    }
    class Prov : Provider("AndroidKeyStore", 1.0, "fake") {
        init {
            put("KeyStore.AndroidKeyStore", Spi::class.java.name)
            put("KeyGenerator.AES", Gen::class.java.name)
            put("SecretKeyFactory.AES", Fac::class.java.name)
        }
    }
    fun install() { if (Security.getProvider("AndroidKeyStore") == null) Security.addProvider(Prov()) }
}

/**
 * Configurable StrongBox-modelled SeedWrapper for tests (MODELLED, not real hardware).
 * Model basis: KeyDroid paper (arXiv 2507.07927) Pixel 8 StrongBox AES-GCM ~1.59 s per 0.1 MiB (~15.16 ms/KiB),
 * plus an optional per-op base overhead (default 50 ms). [realSleepScale] scales the modelled delay into actual
 * Thread.sleep() so lock contention can be measured in wall-clock time without sleeping for minutes.
 */
class ModelStrongBoxWrapper(
    private val delegate: SeedWrapper = SoftWrapper(),
    @Volatile var mainThreadId: Long = Thread.currentThread().id,
    @Volatile var realSleepScale: Double = 0.0,
    val modelBaseMsPerOp: Double = 50.0,
    val modelMsPerByte: Double = 1590.0 / 104857.6,
) : SeedWrapper {
    override val hardwareBacked = true
    override val strongBox = true

    val mainWrapOps = AtomicInteger(0)
    val mainWrapBytes = AtomicLong(0)
    val mainUnwrapOps = AtomicInteger(0)
    val mainUnwrapBytes = AtomicLong(0)
    val bgWrapOps = AtomicInteger(0)
    val bgWrapBytes = AtomicLong(0)
    val bgUnwrapOps = AtomicInteger(0)
    val bgUnwrapBytes = AtomicLong(0)

    fun reset() {
        mainWrapOps.set(0); mainWrapBytes.set(0); mainUnwrapOps.set(0); mainUnwrapBytes.set(0)
        bgWrapOps.set(0); bgWrapBytes.set(0); bgUnwrapOps.set(0); bgUnwrapBytes.set(0)
    }

    private fun delay(bytes: Int) {
        val scale = realSleepScale
        if (scale <= 0.0) return
        val sleepMs = ((modelBaseMsPerOp + bytes * modelMsPerByte) * scale).toLong()
        if (sleepMs > 0) Thread.sleep(sleepMs)
    }

    override fun wrap(plain: ByteArray): ByteArray {
        val onMain = Thread.currentThread().id == mainThreadId
        if (onMain) { mainWrapOps.incrementAndGet(); mainWrapBytes.addAndGet(plain.size.toLong()) }
        else { bgWrapOps.incrementAndGet(); bgWrapBytes.addAndGet(plain.size.toLong()) }
        delay(plain.size)
        return delegate.wrap(plain)
    }

    override fun unwrap(wrapped: ByteArray): ByteArray {
        val onMain = Thread.currentThread().id == mainThreadId
        if (onMain) { mainUnwrapOps.incrementAndGet(); mainUnwrapBytes.addAndGet(wrapped.size.toLong()) }
        else { bgUnwrapOps.incrementAndGet(); bgUnwrapBytes.addAndGet(wrapped.size.toLong()) }
        delay(wrapped.size)
        return delegate.unwrap(wrapped)
    }

    fun mainOps(): Int = mainWrapOps.get() + mainUnwrapOps.get()
    fun mainBytes(): Long = mainWrapBytes.get() + mainUnwrapBytes.get()
    fun bgOps(): Int = bgWrapOps.get() + bgUnwrapOps.get()
    fun bgBytes(): Long = bgWrapBytes.get() + bgUnwrapBytes.get()

    fun modelMainMs(withBase: Boolean = true): Double =
        (if (withBase) mainOps() * modelBaseMsPerOp else 0.0) + mainBytes() * modelMsPerByte

    fun summary(label: String): String =
        (label + ": main wrap=%d (%d B) unwrap=%d (%d B) | bg wrap=%d (%d B) unwrap=%d (%d B) | MODELLED Pixel 8 StrongBox main=%.1f ms (byte-only %.1f ms)").format(
            mainWrapOps.get(), mainWrapBytes.get(), mainUnwrapOps.get(), mainUnwrapBytes.get(),
            bgWrapOps.get(), bgWrapBytes.get(), bgUnwrapOps.get(), bgUnwrapBytes.get(),
            modelMainMs(true), modelMainMs(false)
        )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Keyline2241FreezeProbeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("/workspace/kl2241-freeze/probe-before-after.txt")
    private fun log(s: String) { println(s); out.appendText(s + "\n") }
    private val ctx: android.content.Context get() = ApplicationProvider.getApplicationContext()

    private fun makeTexts(n: Int) = (0 until n).map { i ->
        JmpText("id" + i, "+1555555%04d".format(i % 300), i % 2 == 0, "hello there message number " + i + " with some text", 1_700_000_000_000L + i * 1000L,
            if (i % 2 == 0) JmpText.State.SENT else JmpText.State.RECEIVED)
    }

    /** Exact uncached baseline mirroring the pre-fix code (every call unwraps from disk; every save wraps synchronously under client lock). */
    private fun runBeforeBaseline(nTexts: Int, jmpDir: File, plDir: File, w: ModelStrongBoxWrapper, plPub: ByteArray) {
        val id = JmpMultiVault.PRIMARY_ID
        val lock = Any()
        fun rawUnwrap(dir: File, name: String) {
            val f = File(dir, name); if (f.exists()) w.unwrap(f.readBytes())
        }
        fun rawWrap(dir: File, name: String, data: ByteArray) {
            val t = File(dir, name + ".tmp"); t.writeBytes(w.wrap(data)); check(t.renameTo(File(dir, name)))
        }
        fun unfixedHasPhoneNumber() {
            rawUnwrap(jmpDir, JmpMultiVault.LINES)
            rawUnwrap(jmpDir, JmpMultiVault.MARKS)
            rawUnwrap(jmpDir, JmpVault.TEXTS)
        }
        fun unfixedRedraw() { unfixedHasPhoneNumber(); unfixedHasPhoneNumber() }

        // 1. OPEN My Number (cold, unfixed)
        w.reset()
        rawUnwrap(plDir, PhoneLinkStore.FILE)
        rawUnwrap(plDir, JmpFavoritesStore.FILE)
        rawUnwrap(plDir, GetNumberProgressStore.FILE)
        rawUnwrap(plDir, "profile.enc")
        rawUnwrap(jmpDir, JmpMultiVault.ACTIVE)
        rawUnwrap(jmpDir, JmpMultiVault.LINES)
        // JmpClient init on main thread
        rawUnwrap(jmpDir, JmpVault.TEXTS)
        rawUnwrap(jmpDir, JmpVault.READ)
        rawUnwrap(jmpDir, JmpVault.CALLS)
        rawUnwrap(jmpDir, JmpVault.FAIL)
        rawUnwrap(jmpDir, JmpVault.ACCOUNT)
        // selectLine writes activeLine + jmp.account + 2x anyPhoneNumber + lineCounts + initial tabs redraw
        rawWrap(jmpDir, JmpMultiVault.ACTIVE, id.toByteArray(Charsets.US_ASCII))
        rawUnwrap(jmpDir, JmpVault.ACCOUNT)
        repeat(2) { rawUnwrap(jmpDir, JmpMultiVault.LINES); unfixedHasPhoneNumber() }
        rawUnwrap(jmpDir, JmpMultiVault.LINES)
        unfixedRedraw()
        log(w.summary("BEFORE 1. OPEN My Number (cold, unfixed)"))

        // 2. 20 tab switches (Calls/Texts/Setup)
        w.reset()
        val tabs = listOf(PhoneTab.CALLS, PhoneTab.TEXTS, PhoneTab.SETUP)
        for (i in 0 until 20) {
            val tab = tabs[i % 3]
            unfixedRedraw()
            if (tab == PhoneTab.CALLS) {
                rawUnwrap(jmpDir, JmpMultiVault.LINES)
                synchronized(lock) { rawWrap(jmpDir, JmpVault.READ, "R1|I2NhbGxz|1700000000000".toByteArray(Charsets.US_ASCII)) }
                unfixedRedraw() // _readMarks emission recomposes Host
            }
        }
        log(w.summary("BEFORE 2. 20 tab switches (unfixed)"))

        // 3. Text arrives during tab switch to Calls (1/30th real StrongBox sleep to measure lock contention)
        w.reset()
        w.realSleepScale = 1.0 / 30.0
        val textsRaw = File(jmpDir, JmpVault.TEXTS).readBytes()
        val plainTexts = SoftWrapper().let { w.unwrap(textsRaw) }
        w.reset()
        val started = CountDownLatch(1)
        val bg = Thread {
            started.countDown()
            synchronized(lock) { rawWrap(jmpDir, JmpVault.TEXTS, plainTexts) }
        }
        bg.start()
        started.await(5, TimeUnit.SECONDS)
        Thread.sleep(25)
        val t0 = System.nanoTime()
        rawUnwrap(jmpDir, JmpMultiVault.LINES)
        synchronized(lock) { rawWrap(jmpDir, JmpVault.READ, "R1|I2NhbGxz|1700000000001".toByteArray(Charsets.US_ASCII)) }
        val waitScaledMs = (System.nanoTime() - t0) / 1e6
        w.realSleepScale = 0.0
        unfixedRedraw()
        bg.join(15_000)
        log(w.summary("BEFORE 3. Text arrives + switch to Calls (unfixed)"))
        log("   BEFORE markCallsViewed main-thread lock wait at 1/30x StrongBox: %.1f ms -> MODELLED 1x Pixel 8 StrongBox: ~%.1f ms".format(waitScaledMs, waitScaledMs * 30.0))
    }

    @Test fun probe_before_and_after_strongbox_model() {
        FakeAndroidKeyStore.install()
        out.writeText("KeyLine 2.2.41 My Number freeze BEFORE vs AFTER (MODELLED Pixel 8 StrongBox AES-GCM).\n" +
            "Model: 1.59 s per 0.1 MiB (~15.16 ms/KiB) + 50 ms/op base (KeyDroid arXiv 2507.07927; byte-only also shown).\n\n")

        val plSeed = ByteArray(32) { (it * 7 + 3).toByte() }
        val plPub = pc.license.PremiumLicense.publicKeyOf(plSeed)
        val nowSec = System.currentTimeMillis() / 1000L
        val code = PhoneLinkLicense.mint(plSeed, PhoneLinkLicense.Plan.ONE_YEAR, nowSec + 365 * 86_400L)
        val id = JmpMultiVault.PRIMARY_ID

        for (nTexts in listOf(500, 5000)) {
            JmpRuntime.resetForTest()
            PhoneLinkStores.resetForTest()
            val jmpDir = File(ctx.noBackupFilesDir, "jmp").apply { deleteRecursively(); mkdirs() }
            val plDir = File(ctx.noBackupFilesDir, "phonelink").apply { deleteRecursively(); mkdirs() }
            val w = ModelStrongBoxWrapper(SoftWrapper(), mainThreadId = Thread.currentThread().id, realSleepScale = 0.0)

            // Seed files on disk (same format as production)
            val seedMv = JmpMultiVault(jmpDir, w, asyncWrites = false)
            seedMv.saveLines(listOf(JmpLine(id, JmpAccount("probe1@example.invalid", "pw1"), "+15555550100", "Main")))
            seedMv.setActiveLine(id)
            seedMv.vaultFor(id).saveTexts(makeTexts(nTexts))
            seedMv.vaultFor(id).saveReadMarks(mapOf(JmpUnread.ALL to 1_700_000_000_000L))
            PhoneLinkStore(plDir, w, publicKey = plPub).unlock(code)
            JmpFavoritesStore(plDir, w).save(emptyList())
            GetNumberProgressStore(plDir, w).save(GetNumberProgress())
            PhoneLinkProfileStore(plDir, w).save(PhoneLinkProfile("Alice", ""))

            val textsBytes = File(jmpDir, JmpVault.TEXTS).length()
            log("================ " + nTexts + " saved texts (jmp-texts.v1 = " + textsBytes + " bytes) ================")

            // --- BEFORE (unfixed baseline) ---
            runBeforeBaseline(nTexts, jmpDir, plDir, w, plPub)

            // --- AFTER (fixed JmpRuntime + PhoneLinkStores) ---
            JmpRuntime.resetForTest()
            PhoneLinkStores.resetForTest()
            JmpRuntime.jmpWrapperFactory = { w }
            PhoneLinkStores.wrapperFactory = { w }
            PhoneLinkStores.licensePublicKey = plPub

            // 1. OPEN My Number (warmUp runs on background IO thread; main thread does 0 hardware ops)
            w.reset()
            val warmDone = CountDownLatch(1)
            Thread { JmpRuntime.warmUp(ctx); warmDone.countDown() }.start()
            assertTrue(warmDone.await(15, TimeUnit.SECONDS))
            // Main thread composition calls after warmUp
            val stores = PhoneLinkStores.of(ctx)
            stores.license.current()
            stores.favorites.load()
            stores.progress.load()
            stores.profile.load()
            val activeId = JmpRuntime.activeLineId(ctx)
            val savedLines = JmpRuntime.linesWithNumbers(ctx)
            val jmp = JmpRuntime.selectLine(ctx, activeId)
            jmp.account?.bareJid
            JmpRuntime.anyPhoneNumber(ctx)
            JmpRuntime.anyPhoneNumber(ctx)
            JmpRuntime.lineCounts(ctx)
            savedLines.forEach { JmpRuntime.clientFor(ctx, it.id); JmpRuntime.hasPhoneNumber(ctx, it.id) }
            savedLines.filter { JmpRuntime.hasPhoneNumber(ctx, it.id) }
            log(w.summary("AFTER  1. OPEN My Number (cold, fixed)"))
            assertEquals("0 main-thread hardware ops on open", 0, w.mainOps())

            // 2. 20 tab switches (Calls/Texts/Setup)
            w.reset()
            val tabs = listOf(PhoneTab.CALLS, PhoneTab.TEXTS, PhoneTab.SETUP)
            for (i in 0 until 20) {
                val tab = tabs[i % 3]
                savedLines.forEach { JmpRuntime.clientFor(ctx, it.id); JmpRuntime.hasPhoneNumber(ctx, it.id) }
                savedLines.filter { JmpRuntime.hasPhoneNumber(ctx, it.id) }
                if (tab == PhoneTab.CALLS) {
                    JmpRuntime.markCallsViewed(ctx, activeId)
                    savedLines.forEach { JmpRuntime.clientFor(ctx, it.id); JmpRuntime.hasPhoneNumber(ctx, it.id) }
                    savedLines.filter { JmpRuntime.hasPhoneNumber(ctx, it.id) }
                }
            }
            JmpRuntime.flushPendingWrites(ctx)
            log(w.summary("AFTER  2. 20 tab switches (fixed)"))
            assertEquals("0 main-thread hardware ops on 20 tab switches", 0, w.mainOps())

            // 3. Text arrives during tab switch to Calls (1/30th real StrongBox sleep on background writer)
            w.reset()
            w.realSleepScale = 1.0 / 30.0
            val started = CountDownLatch(1)
            val bg = Thread {
                started.countDown()
                jmp.onMessage("+15555550142@cheogram.com", "incoming fixed", "inc-fix-" + nTexts + "-" + System.nanoTime())
            }
            bg.start()
            started.await(5, TimeUnit.SECONDS)
            Thread.sleep(25)
            val t0 = System.nanoTime()
            JmpRuntime.markCallsViewed(ctx, activeId)
            val waitScaledMs = (System.nanoTime() - t0) / 1e6
            savedLines.forEach { JmpRuntime.clientFor(ctx, it.id); JmpRuntime.hasPhoneNumber(ctx, it.id) }
            savedLines.filter { JmpRuntime.hasPhoneNumber(ctx, it.id) }
            bg.join(15_000)
            JmpRuntime.flushPendingWrites(ctx)
            w.realSleepScale = 0.0
            log(w.summary("AFTER  3. Text arrives + switch to Calls (fixed)"))
            log("   AFTER  markCallsViewed main-thread wait at 1/30x StrongBox: %.2f ms (bg StrongBox write did NOT block main thread)".format(waitScaledMs))
            assertEquals("0 main-thread hardware ops when text arrives + switch", 0, w.mainOps())
            assertTrue("main thread did not block on background StrongBox write", waitScaledMs < 50.0)
        }
    }

    /** Renders the REAL PhoneLinkEntry.Host unlocked with a throwaway test key and clicks Calls/Texts/Setup 20 times. */
    @Test fun probe_real_screen_20_tab_switches_zero_main_thread_hardware_ops() {
        FakeAndroidKeyStore.install()
        JmpRuntime.resetForTest()
        PhoneLinkStores.resetForTest()

        val plSeed = ByteArray(32) { (it * 11 + 5).toByte() }
        val plPub = pc.license.PremiumLicense.publicKeyOf(plSeed)
        val nowSec = System.currentTimeMillis() / 1000L
        val code = PhoneLinkLicense.mint(plSeed, PhoneLinkLicense.Plan.ONE_YEAR, nowSec + 365 * 86_400L)
        val id = JmpMultiVault.PRIMARY_ID

        val jmpDir = File(ctx.noBackupFilesDir, "jmp").apply { deleteRecursively(); mkdirs() }
        val plDir = File(ctx.noBackupFilesDir, "phonelink").apply { deleteRecursively(); mkdirs() }
        val w = ModelStrongBoxWrapper(SoftWrapper(), mainThreadId = Thread.currentThread().id, realSleepScale = 0.0)

        val seedMv = JmpMultiVault(jmpDir, w, asyncWrites = false)
        seedMv.saveLines(listOf(JmpLine(id, JmpAccount("real@example.invalid", "pw1"), "+15555550100", "Main")))
        seedMv.setActiveLine(id)
        seedMv.vaultFor(id).saveTexts(makeTexts(5000))
        seedMv.vaultFor(id).saveReadMarks(mapOf(JmpUnread.ALL to 1_700_000_000_000L))
        PhoneLinkStore(plDir, w, publicKey = plPub).unlock(code)

        JmpRuntime.jmpWrapperFactory = { w }
        PhoneLinkStores.wrapperFactory = { w }
        PhoneLinkStores.licensePublicKey = plPub

        // Render real PhoneLinkEntry.Host (cold start: warmUp happens on Dispatchers.IO!)
        w.reset()
        rule.setContent { pc.android.ui.PcTheme { PhoneLinkEntry.Host(onBack = {}) } }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-pt-screen").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        log(w.summary("REAL SCREEN OPEN PhoneLinkEntry.Host (5000 texts, cold)"))
        assertEquals("0 main-thread hardware ops on real Host open", 0, w.mainOps())

        // Switch Calls / Texts / Setup 20 times on the REAL screen
        w.reset()
        val tabTags = listOf("kl-pt-tab-calls", "kl-pt-tab-texts", "kl-pt-tab-setup")
        for (i in 0 until 20) {
            rule.onNodeWithTag(tabTags[i % 3]).performClick()
            rule.waitForIdle()
        }
        JmpRuntime.flushPendingWrites(ctx)
        log(w.summary("REAL SCREEN 20 tab switches on PhoneLinkEntry.Host (5000 texts)"))
        assertEquals("0 main-thread hardware ops across 20 real tab switches", 0, w.mainOps())
    }
}

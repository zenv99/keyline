package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.JMP_CAPTION_SUFFIX
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.PhoneLinkLicense
import pc.android.phonelink.PhoneLinkStore
import pc.android.phonelink.previewSnippet
import pc.android.phonelink.summarizeThreads
import pc.android.phonelink.threadUnread
import pc.android.phonelink.jmp.JmpAccount
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpMedia
import pc.android.phonelink.jmp.JmpMultiVault
import pc.android.phonelink.jmp.JmpNet
import pc.android.phonelink.jmp.JmpText
import pc.android.phonelink.jmp.JmpTransport
import pc.android.phonelink.jmp.JmpUnread
import pc.android.phonelink.jmp.JmpVault
import pc.android.phonelink.jmp.VaultFileStore
import pc.identity.SeedWrapper
import pc.license.PremiumLicense
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 2.2.42 My Number ANR / main-thread freeze regression tests:
 * - Saved-lines writes (saveDiscoveredNumber, setPhoneMark) never hold the lock across disk I/O
 *   and use a dedicated writer queue separate from jmp-texts.v1.
 * - JmpClient post-connect sign-in vault writes never hold JmpClient.lock.
 * - summarizeThreads precomputes previews and unread counts matching previewSnippet + threadUnread.
 * - PhoneLinkStore async unlock returns immediately without blocking on hardware wrap.
 */
class Keyline2242FreezeFixTest {

    private class BlockingPrefixWrapper(
        private val blockPrefix: String,
        private val delegate: SeedWrapper,
    ) : SeedWrapper {
        override val hardwareBacked = true
        override val strongBox = true
        val armed = AtomicBoolean(false)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)

        override fun wrap(plain: ByteArray): ByteArray {
            if (armed.get() && plain.toString(Charsets.US_ASCII).startsWith(blockPrefix)) {
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
            return delegate.wrap(plain)
        }

        override fun unwrap(wrapped: ByteArray): ByteArray = delegate.unwrap(wrapped)
    }

    @Test
    fun saveDiscoveredNumber_and_setPhoneMark_never_block_reads_behind_slow_texts_write() {
        val dir = Files.createTempDirectory("kl-2242-mv-").toFile()
        val base = SoftWrapper()
        val wrapper = BlockingPrefixWrapper(blockPrefix = "T1|", delegate = base)
        try {
            val mv = JmpMultiVault(dir, wrapper, asyncWrites = true)
            val line = mv.addLine(JmpAccount("user1@example.invalid", "pw1"), number = "", label = "Line 1")
            mv.warmUp()
            mv.flush()

            // Arm blocking on jmp-texts.v1 re-encryption to simulate a slow Keystore write in flight.
            wrapper.armed.set(true)
            mv.vaultFor(line.id).saveTexts(
                listOf(JmpText("t1", "+15555550199", false, "hello", 1_700_000_001_000L, JmpText.State.RECEIVED))
            )
            assertTrue("slow jmp-texts.v1 write should start on vault writer", wrapper.started.await(5, TimeUnit.SECONDS))

            // While jmp-texts.v1 is stuck in flight, run saved-lines writes and simulated main-thread reads.
            val t0 = System.nanoTime()
            mv.saveDiscoveredNumber(line.id, "+15555550199")
            mv.setPhoneMark(line.id, JmpMultiVault.MARK_ACTIVE)
            val readLines = mv.lines()
            val readMarks = mv.phoneMarks()
            val readNums = mv.discoveredNumbers()
            val readActive = mv.activeLineId()
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

            assertTrue("saved-lines writes + reads must complete < 50ms while texts write is blocked, took ${elapsedMs}ms", elapsedMs < 50L)
            assertEquals(1, readLines.size)
            assertEquals(JmpMultiVault.MARK_ACTIVE, readMarks[line.id])
            assertEquals("+15555550199", readNums[line.id])
            assertEquals(line.id, readActive)

            // Prove manifest writer is genuinely separate from jmp-texts.v1 writer:
            // NUMS and MARKS must hit disk even while jmp-texts.v1 is still blocked!
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline &&
                (!File(dir, JmpMultiVault.NUMS).exists() || !File(dir, JmpMultiVault.MARKS).exists())
            ) {
                Thread.sleep(10)
            }
            assertTrue("jmp-phone-numbers.v1 must persist on its own writer while jmp-texts.v1 is blocked", File(dir, JmpMultiVault.NUMS).exists())
            assertTrue("jmp-phone-marks.v1 must persist on its own writer while jmp-texts.v1 is blocked", File(dir, JmpMultiVault.MARKS).exists())

            wrapper.release.countDown()
            mv.flush()

            // Reload fresh from disk with the same key and verify durability.
            val fresh = JmpMultiVault(dir, base, asyncWrites = false)
            assertEquals("+15555550199", fresh.discoveredNumbers()[line.id])
            assertEquals(JmpMultiVault.MARK_ACTIVE, fresh.phoneMarks()[line.id])
            assertEquals(1, fresh.vaultFor(line.id).texts().size)
        } finally {
            wrapper.release.countDown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun jmpClient_postConnect_signIn_write_does_not_hold_client_lock() {
        val dir = Files.createTempDirectory("kl-2242-client-").toFile()
        val base = SoftWrapper()
        val wrapper = BlockingPrefixWrapper(blockPrefix = "JA1|", delegate = base)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val vault = JmpVault(dir, wrapper, asyncWrites = true)
            val saved = JmpAccount("alice@example.invalid", "old-pw")
            val candidate = JmpAccount("alice@example.invalid", "new-pw")
            vault.saveAccount(saved)
            vault.saveCandidate(candidate)
            vault.flush()

            val fakeTransport = object : JmpTransport {
                override var listener: JmpTransport.Listener? = null
                @Volatile override var connected: Boolean = false
                override fun connect(account: JmpAccount, net: JmpNet) {
                    // Accept candidate password -> triggers signedIn() -> vault.saveAccount(used)
                    connected = true
                }
                override fun disconnect() { connected = false }
                override fun send(toJid: String, body: String, id: String) {}
                override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String = ""
                override fun setActive(active: Boolean) {}
                override fun ping(): Boolean = true
            }

            val client = JmpClient(
                transport = fakeTransport,
                vault = vault,
                scope = scope,
                io = Dispatchers.IO,
                licensed = { true },
            )

            // Block vault.saveAccount inside signedIn() right after connect succeeds.
            wrapper.armed.set(true)
            client.start()
            assertTrue("post-connect vault.saveAccount should start", wrapper.started.await(5, TimeUnit.SECONDS))

            // While signedIn() is blocked in disk I/O, methods requiring JmpClient.lock must not block.
            val t0 = System.nanoTime()
            client.markRead("+15555550123")
            client.markCallsViewed()
            val unread = client.unreadCount
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

            assertTrue("JmpClient.lock callers must complete < 50ms during post-connect vault write, took ${elapsedMs}ms", elapsedMs < 50L)
            assertEquals(0, unread)

            wrapper.release.countDown()
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline && client.status.value != JmpClient.Status.ONLINE) {
                Thread.sleep(10)
            }
            assertEquals(JmpClient.Status.ONLINE, client.status.value)
            assertEquals("new-pw", vault.account()?.password)
            assertNull(vault.candidate())
        } finally {
            wrapper.release.countDown()
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun summarizeThreads_matches_previewSnippet_and_threadUnread() {
        val texts = listOf(
            JmpText("m1", "+15555550101", false, "older", 1_000L, JmpText.State.RECEIVED),
            JmpText("m2", "+15555550101", false, "newest in", 3_000L, JmpText.State.RECEIVED),
            JmpText("m3", "+15555550102", true, "", 2_000L, JmpText.State.SENT, JmpMedia(JmpMedia.Kind.IMAGE, url = "https://example.invalid/a.jpg")),
            JmpText("m3" + JMP_CAPTION_SUFFIX, "+15555550102", true, "caption text", 2_500L, JmpText.State.SENT),
            JmpText("m4", "+15555550103", false, "unread 1", 1_500L, JmpText.State.RECEIVED),
            JmpText("m5", "+15555550103", false, "unread 2", 4_000L, JmpText.State.RECEIVED),
            JmpText("m6", "+15555550104", true, "", 1_800L, JmpText.State.SENT, JmpMedia(JmpMedia.Kind.IMAGE, url = "https://example.invalid/b.jpg")),
        )
        val marks = mapOf(
            JmpUnread.ALL to 1_200L,
            "+15555550101" to 2_000L,
        )

        val summaries = summarizeThreads(texts, marks)
        assertEquals(listOf("+15555550103", "+15555550101", "+15555550102", "+15555550104"), summaries.map { it.thread })

        for (s in summaries) {
            val expectedPreview = (if (s.last.out) "You: " else "") + s.last.previewSnippet(texts)
            val expectedUnread = threadUnread(texts, marks, s.thread)
            assertEquals("preview for ${s.thread}", expectedPreview, s.preview)
            assertEquals("unread for ${s.thread}", expectedUnread, s.unread)
        }
        assertEquals(2, summaries.first { it.thread == "+15555550103" }.unread)
        assertEquals(1, summaries.first { it.thread == "+15555550101" }.unread)
        assertEquals(0, summaries.first { it.thread == "+15555550102" }.unread)
        assertEquals("You: " + PhoneLinkCopy.MEDIA_PHOTO, summaries.first { it.thread == "+15555550104" }.preview)
    }

    @Test
    fun phoneLinkStore_asyncWrites_unlock_does_not_block_caller() {
        val dir = Files.createTempDirectory("kl-2242-license-").toFile()
        val base = SoftWrapper()
        val wrapper = BlockingPrefixWrapper(blockPrefix = "PLC1|", delegate = base)
        val ex = VaultFileStore.newWriterExecutor("kl-test-license-io")
        try {
            val now = 1_797_552_000L
            val seed = ByteArray(32) { (it + 33).toByte() }
            val pub = PremiumLicense.publicKeyOf(seed)
            val code = PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.MONTHLY, now + 30 * 86_400L)

            val store = PhoneLinkStore(dir, wrapper, clock = { now }, publicKey = pub, asyncWrites = true, executor = ex)
            // Warm up Ed25519 provider classloading so timing measures only unlock/cache path (not JVM cold start).
            assertTrue(PhoneLinkLicense.verify(code, now, pub) is PhoneLinkLicense.Result.Valid)
            wrapper.armed.set(true)

            val t0 = System.nanoTime()
            val res = store.unlock(code)
            val cur = store.current()
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

            assertTrue("unlock result should be Valid, got $res", res is PhoneLinkLicense.Result.Valid)
            assertTrue("current() should immediately reflect Valid", cur is PhoneLinkLicense.Result.Valid)
            assertTrue("async unlock must complete < 50ms while wrap is blocked, took ${elapsedMs}ms", elapsedMs < 50L)
            assertTrue("background wrap should start on executor", wrapper.started.await(5, TimeUnit.SECONDS))

            wrapper.release.countDown()
            ex.submit(Runnable {}).get(5, TimeUnit.SECONDS)

            val reloaded = PhoneLinkStore(dir, base, clock = { now }, publicKey = pub)
            assertTrue("reloaded store must persist license", reloaded.current() is PhoneLinkLicense.Result.Valid)
        } finally {
            wrapper.release.countDown()
            ex.shutdownNow()
            dir.deleteRecursively()
        }
    }
}

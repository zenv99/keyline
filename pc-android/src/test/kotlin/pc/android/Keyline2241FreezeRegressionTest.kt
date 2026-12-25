package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.PhoneBookStore
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.identity.SeedWrapper
import pc.phonebook.PhoneBook
import pc.phonebook.PhoneEntry
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 2.2.41 My Number freeze & data-safety regression tests:
 * - Zero hardware Keystore ops on main thread during tab switches.
 * - hasPhoneNumber answers identical to before for every case.
 * - Number, sign-in, texts, call log, read marks and small stores survive restart.
 * - Process-kill between .tmp write and renameTo keeps the old file intact.
 * - Failed decrypt is NEVER cached as empty and NEVER overwrites a good file.
 * - Concurrent incoming texts + markCallsViewed + markRead lose nothing and never deadlock.
 * - Duplicate call IDs / duplicate contacts do not crash LazyColumn on Calls/Texts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Keyline2241FreezeRegressionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ctx: android.content.Context get() = ApplicationProvider.getApplicationContext()

    private class FlakyWrapper(private val delegate: SeedWrapper = SoftWrapper()) : SeedWrapper {
        override val hardwareBacked = true
        override val strongBox = true
        val failUnwrap = AtomicBoolean(false)
        val failWrap = AtomicBoolean(false)
        override fun wrap(plain: ByteArray): ByteArray {
            if (failWrap.get()) throw java.security.ProviderException("Simulated StrongBox write failure")
            return delegate.wrap(plain)
        }
        override fun unwrap(wrapped: ByteArray): ByteArray {
            if (failUnwrap.get()) throw java.security.ProviderException("Simulated StrongBox transient read failure")
            return delegate.unwrap(wrapped)
        }
    }

    @Test fun hasPhoneNumber_answers_identical_for_all_cases() {
        FakeAndroidKeyStore.install()
        JmpRuntime.resetForTest()
        PhoneLinkStores.resetForTest()
        val w = SoftWrapper()
        JmpRuntime.jmpWrapperFactory = { w }
        PhoneLinkStores.wrapperFactory = { w }

        val dir = File(ctx.noBackupFilesDir, "jmp").apply { deleteRecursively(); mkdirs() }
        val mv = JmpMultiVault(dir, w, asyncWrites = false)
        val id = JmpMultiVault.PRIMARY_ID
        val rxTexts = listOf(JmpText("t1", "+15555550199", false, "hi", 1_700_000_001_000L, JmpText.State.RECEIVED))
        val txOnly = listOf(JmpText("t2", "+15555550199", true, "yo", 1_700_000_002_000L, JmpText.State.SENT))

        // Case 1: stored E.164 number -> true
        mv.saveLines(listOf(JmpLine(id, JmpAccount("c1@example.invalid", "pw"), "+15555550100", "")))
        mv.setPhoneMark(id, JmpMultiVault.MARK_PENDING)
        mv.vaultFor(id).saveTexts(emptyList())
        JmpRuntime.resetForTest(); JmpRuntime.jmpWrapperFactory = { w }
        assertTrue(JmpRuntime.hasPhoneNumber(ctx, id))

        // Case 2: no stored number, MARK_ACTIVE -> true
        mv.saveLines(listOf(JmpLine(id, JmpAccount("c1@example.invalid", "pw"), "", "")))
        mv.setPhoneMark(id, JmpMultiVault.MARK_ACTIVE)
        mv.vaultFor(id).saveTexts(emptyList())
        JmpRuntime.resetForTest(); JmpRuntime.jmpWrapperFactory = { w }
        assertTrue(JmpRuntime.hasPhoneNumber(ctx, id))

        // Case 3: no stored number, MARK_PENDING, received phone texts -> true
        mv.setPhoneMark(id, JmpMultiVault.MARK_PENDING)
        mv.vaultFor(id).saveTexts(rxTexts)
        JmpRuntime.resetForTest(); JmpRuntime.jmpWrapperFactory = { w }
        assertTrue(JmpRuntime.hasPhoneNumber(ctx, id))

        // Case 4: no stored number, MARK_PENDING, sent-only texts -> false
        mv.vaultFor(id).saveTexts(txOnly)
        JmpRuntime.resetForTest(); JmpRuntime.jmpWrapperFactory = { w }
        assertFalse(JmpRuntime.hasPhoneNumber(ctx, id))

        // Case 5: no stored number, MARK_PENDING, empty texts -> false
        mv.vaultFor(id).saveTexts(emptyList())
        JmpRuntime.resetForTest(); JmpRuntime.jmpWrapperFactory = { w }
        assertFalse(JmpRuntime.hasPhoneNumber(ctx, id))

        // Case 6: no stored number, null mark (unprobed legacy line), empty texts -> true
        mv.setPhoneMark(id, null)
        JmpRuntime.resetForTest(); JmpRuntime.jmpWrapperFactory = { w }
        assertTrue(JmpRuntime.hasPhoneNumber(ctx, id))
    }

    @Test fun restart_survival_across_all_write_paths() {
        val root = Files.createTempDirectory("kl241restart").toFile()
        val jmpDir = File(root, "jmp")
        val plDir = File(root, "pl")
        val w = SoftWrapper()

        val mv1 = JmpMultiVault(jmpDir, w, asyncWrites = true)
        val line = mv1.addLine(JmpAccount("user1@example.invalid", "pw1"), "+15555550101", "Work")
        mv1.updateNumber(line.id, "+15555550102")
        mv1.saveDiscoveredNumber(line.id, "+15555550103")
        mv1.setPhoneMark(line.id, JmpMultiVault.MARK_ACTIVE)
        mv1.setActiveLine(line.id)
        mv1.setPassword(line.id, "pw2")
        val v1 = mv1.vaultFor(line.id)
        v1.saveTexts(listOf(JmpText("m1", "+15555550199", false, "hello", 1_700_000_010_000L, JmpText.State.RECEIVED)))
        v1.saveCalls(listOf(JmpCallEntry("call-1", "+15555550199", JmpCallEntry.Dir.MISSED, 1_700_000_020_000L, 0)))
        v1.saveReadMarks(mapOf(JmpCallLog.CALLS_MARK to 1_700_000_030_000L, "+15555550199" to 1_700_000_040_000L))
        mv1.flush()

        val fav1 = JmpFavoritesStore(plDir, w, asyncWrites = true)
        fav1.save(listOf(JmpFavorite(JmpTel("+15555550155", "(555) 555-0155", "US", ""), 1_700_000_050_000L)))
        fav1.flush()
        val gn1 = GetNumberProgressStore(plDir, w, asyncWrites = true)
        gn1.save(GetNumberProgress(step = GetNumberStep.PAY_JMP, e164 = "+15555550155", pretty = "(555) 555-0155"))
        gn1.flush()
        val prof1 = PhoneLinkProfileStore(plDir, w, asyncWrites = true)
        prof1.save(PhoneLinkProfile("Alice", "alice@example.invalid"))
        prof1.flush()
        val lock1 = JmpNumberLockStore(plDir, w)
        lock1.put(JmpNumberLockState("user1@example.invalid", true, "ABCD1234", 1_700_000_060_000L))
        val pbFile = File(root, "pc-phonebook.bin")
        PhoneBookStore(pbFile) { w }.save(PhoneBook(listOf(PhoneEntry("b", "Bob", "+15555550188", 1_700_000_070_000L))))

        // Simulate full app restart with brand-new instances
        val mv2 = JmpMultiVault(jmpDir, w, asyncWrites = true)
        val lines2 = mv2.lines()
        assertEquals(1, lines2.size)
        assertEquals("+15555550102", lines2[0].number)
        assertEquals("pw2", lines2[0].account.password)
        assertEquals("pw2", mv2.vaultFor(line.id).account()?.password)
        assertEquals("+15555550103", mv2.discoveredNumbers()[line.id])
        assertEquals(JmpMultiVault.MARK_ACTIVE, mv2.phoneMarks()[line.id])
        assertEquals(line.id, mv2.activeLineId())
        assertEquals(1, mv2.vaultFor(line.id).texts().size)
        assertEquals("hello", mv2.vaultFor(line.id).texts()[0].body)
        assertEquals(1, mv2.vaultFor(line.id).calls().size)
        assertEquals("call-1", mv2.vaultFor(line.id).calls()[0].id)
        assertEquals(1_700_000_030_000L, mv2.vaultFor(line.id).readMarks()?.get(JmpCallLog.CALLS_MARK))

        assertEquals(1, JmpFavoritesStore(plDir, w).load().size)
        assertEquals(GetNumberStep.PAY_JMP, GetNumberProgressStore(plDir, w).load()?.step)
        assertEquals("Alice", PhoneLinkProfileStore(plDir, w).load().name)
        assertEquals("ABCD1234", JmpNumberLockStore(plDir, w).get("user1@example.invalid")?.pin)
        assertEquals("Bob", PhoneBookStore(pbFile) { w }.load().entries.firstOrNull()?.name)
    }

    @Test fun process_kill_between_tmp_write_and_rename_keeps_old_file() {
        val dir = Files.createTempDirectory("kl241kill").toFile()
        val w = FlakyWrapper()
        val v1 = JmpVault(dir, w, asyncWrites = false)
        val original = listOf(JmpText("orig", "+15555550100", false, "keep me", 1_700_000_000_000L, JmpText.State.RECEIVED))
        v1.saveTexts(original)

        // Simulate a partial .tmp left behind by a kill mid-write, plus a failing wrap
        File(dir, JmpVault.TEXTS + ".tmp").writeBytes(byteArrayOf(0, 1, 2, 3))
        w.failWrap.set(true)
        runCatching { v1.saveAccount(JmpAccount("x@example.invalid", "pw")) }
        w.failWrap.set(false)

        // Restart: old texts file is completely intact
        val v2 = JmpVault(dir, w, asyncWrites = false)
        assertEquals(original, v2.texts())
    }

    @Test fun failed_decrypt_is_not_cached_as_empty_and_never_overwrites_good_file() {
        val dir = Files.createTempDirectory("kl241faildec").toFile()
        val w = FlakyWrapper()
        val id = JmpMultiVault.PRIMARY_ID

        // Seed good data
        val mvSeed = JmpMultiVault(dir, w, asyncWrites = false)
        mvSeed.saveLines(listOf(JmpLine(id, JmpAccount("good@example.invalid", "goodpw"), "+15555550111", "Good")))
        mvSeed.vaultFor(id).saveTexts(listOf(JmpText("t1", "+15555550122", false, "precious", 1_700_000_000_000L, JmpText.State.RECEIVED)))
        JmpNumberLockStore(dir, w).put(JmpNumberLockState("good@example.invalid", true, "PIN12345", 1_700_000_000_000L))

        // Transient Keystore failure on fresh instances
        w.failUnwrap.set(true)
        val mv = JmpMultiVault(dir, w, asyncWrites = true)
        assertTrue(mv.lines().isEmpty())
        assertTrue(mv.vaultFor(id).texts().isEmpty())
        // Attempting writes while unreadable must NOT clobber the good files on disk
        mv.updateNumber(id, "+15555559999")
        mv.saveLines(emptyList())
        mv.vaultFor(id).saveTexts(emptyList())
        mv.flush()
        val lockStore = JmpNumberLockStore(dir, w)
        assertTrue(lockStore.loadAll().isEmpty())
        var lockPutThrew = false
        try { lockStore.put(JmpNumberLockState("other@example.invalid", true, "ZZZZ9999", 1_700_000_001_000L)) } catch (_: IllegalStateException) { lockPutThrew = true }
        assertTrue("JmpNumberLockStore.put must refuse to overwrite unreadable file", lockPutThrew)

        // Keystore recovers: SAME instances must now decrypt and return the original good data!
        w.failUnwrap.set(false)
        assertEquals(1, mv.lines().size)
        assertEquals("+15555550111", mv.lines()[0].number)
        assertEquals(1, mv.vaultFor(id).texts().size)
        assertEquals("precious", mv.vaultFor(id).texts()[0].body)
        assertEquals("PIN12345", lockStore.get("good@example.invalid")?.pin)
    }

    @Test fun concurrent_texts_and_read_marks_lose_nothing_and_do_not_block_main_thread() {
        val dir = Files.createTempDirectory("kl241conc").toFile()
        val w = ModelStrongBoxWrapper(SoftWrapper(), mainThreadId = Thread.currentThread().id, realSleepScale = 0.0)
        val mv = JmpMultiVault(dir, w, asyncWrites = true)
        val id = JmpMultiVault.PRIMARY_ID
        mv.saveLines(listOf(JmpLine(id, JmpAccount("conc@example.invalid", "pw"), "+15555550100", "")))
        val vault = mv.vaultFor(id)
        val client = JmpClient(FakeJmpStream(), vault, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, licensed = { true })

        val nPerThread = 40
        val go = CountDownLatch(1)
        val done = CountDownLatch(2)
        for (t in 0 until 2) {
            Thread {
                go.await()
                for (i in 0 until nPerThread) {
                    client.onMessage("+15555550142@cheogram.com", "msg-" + t + "-" + i, "c-" + t + "-" + i)
                }
                done.countDown()
            }.start()
        }
        w.reset()
        go.countDown()
        for (i in 0 until 20) {
            client.markCallsViewed()
            client.markRead("+15555550142")
        }
        assertTrue(done.await(30, TimeUnit.SECONDS))
        assertEquals("0 main-thread hardware ops during concurrent marks", 0, w.mainOps())
        mv.flush(15_000)

        // Restart from disk: every single text and read mark must be present
        val restarted = JmpVault(dir, SoftWrapper().let { w }, asyncWrites = false)
        assertEquals(2 * nPerThread, restarted.texts().size)
        assertNotNull(restarted.readMarks()?.get(JmpCallLog.CALLS_MARK))
        assertNotNull(restarted.readMarks()?.get("+15555550142"))
    }

    @Test fun duplicate_call_ids_and_contacts_do_not_crash_tabs_screen() {
        val dupCalls = listOf(
            JmpCallEntry("same-id", "+15555550100", JmpCallEntry.Dir.MISSED, 1_700_000_001_000L),
            JmpCallEntry("same-id", "+15555550100", JmpCallEntry.Dir.IN, 1_700_000_002_000L),
        )
        val dupContacts = PhoneContactsState(
            granted = true, loaded = true,
            contacts = listOf(
                PhoneContact(1L, "Alice", "+15555550100", "Mobile"),
                PhoneContact(1L, "Alice", "+15555550100", "Mobile"),
            ),
            ask = {}
        )
        rule.setContent {
            pc.android.ui.PcTheme {
                CompositionLocalProvider(LocalPhoneContactsOverride provides dupContacts) {
                    PhoneLinkTabsScreen(
                        tab = PhoneTab.CALLS, onTab = {}, onBack = {}, status = JmpClient.Status.ONLINE,
                        lines = listOf(PhoneLineChip("primary", "(555) 555-0100", true, 0)),
                        onSelectLine = {}, lineLabel = "(555) 555-0100", noNumber = false, onPickNumber = null,
                        texts = emptyList(), readMarks = emptyMap(), calls = dupCalls,
                        badgeCalls = 0, badgeTexts = 0, onOpenThread = {}, onCall = {}, onCallsViewed = {},
                        chooseContact = null, setup = {}
                    )
                }
            }
        }
        rule.waitForIdle()
    }
}

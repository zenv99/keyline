package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * KeyLine 2.2.40 round 5 regression tests:
 * 1. A superseded connect attempt blocked in transport.connect must never overwrite status, wanted, attempts,
 *    candidate, or saved account — in either completion order (before or after the new attempt finishes).
 * 2. Entering a share code with the same dead password must not say "Shared line added."; it uses neutral copy
 *    and keeps any waiting candidate on disk.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline240R5SupersededAndSameTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val OLD = "old-Password-0001"
    private val NEW = "new-Password-0002"
    private val closers = mutableListOf<() -> Unit>()

    @After fun tearDown() {
        closers.reversed().forEach { runCatching { it() } }
        closers.clear()
        @Suppress("UNCHECKED_CAST")
        val clients = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }.get(JmpRuntime) as ConcurrentHashMap<String, JmpClient>
        clients.values.forEach { runCatching { it.stop() } }
        clients.clear()
        JmpRuntime::class.java.getDeclaredField("multiVault").apply { isAccessible = true }.set(JmpRuntime, null)
    }

    private class BlockingTransport : JmpTransport {
        override var listener: JmpTransport.Listener? = null
        @Volatile override var connected = false
        @Volatile var accept: Set<String> = emptySet()
        val calls = AtomicInteger()
        val tried = CopyOnWriteArrayList<String>()
        val entered = ConcurrentHashMap<Int, CountDownLatch>()
        val gates = ConcurrentHashMap<Int, CountDownLatch>()
        fun hold(n: Int) { gates[n] = CountDownLatch(1); entered[n] = CountDownLatch(1) }
        fun release(n: Int) { gates[n]?.countDown() }
        fun awaitEntered(n: Int) { assertTrue("connect #$n never started", entered[n]!!.await(10, TimeUnit.SECONDS)) }
        override fun connect(account: JmpAccount, net: JmpNet) {
            val n = calls.incrementAndGet()
            tried += account.password
            entered[n]?.countDown()
            gates[n]?.await(30, TimeUnit.SECONDS)
            if (account.password !in accept) throw JmpAuthException("not-authorized")
            connected = true
            listener?.onConnected(false)
        }
        override fun disconnect() { connected = false }
        fun drop() { connected = false; listener?.onDisconnected(java.io.IOException("reset")) }
        override fun send(toJid: String, body: String, id: String) {}
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String = ""
        override fun setActive(active: Boolean) {}
        override fun ping(): Boolean = true
    }

    private fun wanted(c: JmpClient): Boolean =
        JmpClient::class.java.getDeclaredField("wanted").apply { isAccessible = true }.get(c) as Boolean

    private fun until(what: String, ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(10) }
        fail("timed out: $what")
    }

    private class Rig(val t: BlockingTransport, val mv: JmpMultiVault, val line: JmpLine, val c: JmpClient)

    @Suppress("UNCHECKED_CAST")
    private fun rigInMidDeadRetry(): Rig {
        val mv = JmpMultiVault(Files.createTempDirectory("kl240r5").toFile(), SoftWrapper())
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Desk")
        val t = BlockingTransport().apply { accept = setOf(OLD) }
        val c = JmpClient(t, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true })
            .also { it.externalKeepAlive = true; it.onPasswordCommit = { a -> mv.setPassword(line.id, a.password) } }
        closers += { c.stop() }
        val clients = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }.get(JmpRuntime) as ConcurrentHashMap<String, JmpClient>
        clients.values.forEach { runCatching { it.stop() } }; clients.clear()
        JmpRuntime::class.java.getDeclaredField("multiVault").apply { isAccessible = true }.set(JmpRuntime, mv)
        clients[line.id] = c
        c.start(JmpNet())
        until("online with OLD") { c.status.value == JmpClient.Status.ONLINE }
        t.accept = setOf(NEW)
        t.hold(2)
        t.drop()
        t.awaitEntered(2)
        return Rig(t, mv, line, c)
    }

    private fun invite(pw: String) =
        JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite("line1@example.com", pw, "+15555550142", "Desk")))!!

    /** Item 1, order A: superseded dead attempt fails BEFORE the new attempt finishes. */
    @Test fun superseded_old_attempt_failing_before_new_does_not_clobber_replace_or_wanted() {
        val r = rigInMidDeadRetry()
        r.t.hold(3)
        val ctx: android.content.Context = ApplicationProvider.getApplicationContext()
        var res: JmpRuntime.ReplaceResult? = null
        val th = Thread { res = JmpRuntime.replaceFromCode(ctx, invite(NEW), 8_000L) }.apply { start() }
        r.t.awaitEntered(3)
        r.t.release(2)
        Thread.sleep(300)
        assertNotEquals("old attempt must not set BAD_LOGIN", JmpClient.Status.BAD_LOGIN, r.c.status.value)
        assertTrue("old attempt must not clear wanted", wanted(r.c))
        r.t.release(3)
        th.join(15_000)
        assertEquals("valid new code must be reported REPLACED", JmpRuntime.ReplaceResult.REPLACED, res)
        assertEquals(JmpClient.Status.ONLINE, r.c.status.value)
        assertTrue("wanted must stay true after replace", wanted(r.c))
        assertEquals(NEW, r.mv.vaultFor(r.line.id).account()!!.password)
        assertEquals(NEW, r.mv.lines().single().account.password)
        assertNull(r.mv.vaultFor(r.line.id).candidate())
        r.t.drop()
        until("reconnects after drop") { r.c.status.value == JmpClient.Status.ONLINE && r.t.connected }
        assertTrue(wanted(r.c))
    }

    /** Item 1, order B: superseded dead attempt fails AFTER the new attempt finished and replaced the sign-in. */
    @Test fun superseded_old_attempt_failing_after_new_does_not_clobber_online_or_wanted() {
        val r = rigInMidDeadRetry()
        val ctx: android.content.Context = ApplicationProvider.getApplicationContext()
        var res: JmpRuntime.ReplaceResult? = null
        val th = Thread { res = JmpRuntime.replaceFromCode(ctx, invite(NEW), 8_000L) }.apply { start() }
        th.join(15_000)
        assertEquals(JmpRuntime.ReplaceResult.REPLACED, res)
        assertEquals(JmpClient.Status.ONLINE, r.c.status.value)
        assertTrue(wanted(r.c))
        r.t.release(2)
        Thread.sleep(500)
        assertEquals("late old failure must not overwrite ONLINE with BAD_LOGIN", JmpClient.Status.ONLINE, r.c.status.value)
        assertTrue("late old failure must not clear wanted", wanted(r.c))
        assertEquals(NEW, r.mv.vaultFor(r.line.id).account()!!.password)
        r.t.drop()
        until("reconnects after drop") { r.c.status.value == JmpClient.Status.ONLINE && r.t.connected }
        assertTrue(wanted(r.c))
    }

    /** Item 2: entering the same dead password returns SAME, keeps any waiting candidate, and screen does NOT say "Shared line added." */
    @Test fun same_dead_password_keeps_candidate_and_screen_shows_neutral_copy() {
        val mv = JmpMultiVault(Files.createTempDirectory("kl240r5same").toFile(), SoftWrapper())
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Desk")
        mv.vaultFor(line.id).saveCandidate(JmpAccount("line1@example.com", NEW))
        val t = BlockingTransport().apply { accept = emptySet() }
        val c = JmpClient(t, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true })
            .also { it.externalKeepAlive = true }
        closers += { c.stop() }
        @Suppress("UNCHECKED_CAST")
        val clients = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }.get(JmpRuntime) as ConcurrentHashMap<String, JmpClient>
        clients.values.forEach { runCatching { it.stop() } }; clients.clear()
        JmpRuntime::class.java.getDeclaredField("multiVault").apply { isAccessible = true }.set(JmpRuntime, mv)
        clients[line.id] = c

        t.hold(1)
        val ctx: android.content.Context = ApplicationProvider.getApplicationContext()
        val r = JmpRuntime.replaceFromCode(ctx, invite(OLD), 2_000L)
        assertEquals(JmpRuntime.ReplaceResult.SAME, r)
        assertEquals("old candidate must be kept on SAME", NEW, mv.vaultFor(line.id).candidate()?.password)
        t.release(1)

        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        val code = JmpSharedLine.encode(SharedLineInvite("desk@jabber.fr", OLD, "+15555550142", "Front desk"))
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(
                    license = active, onGetPhoneLink = {}, onMoveNumber = {}, onBack = {},
                    lines = listOf(JmpLineUi("p1", "+1 (555) 555-0142", "desk@jabber.fr", onOpen = {})),
                    savedLineJids = listOf("desk@jabber.fr"),
                    onAddNumber = {},
                    onJoinSharedLine = { _, _ ->
                        JmpRuntime.lastReplaceResult = JmpRuntime.ReplaceResult.SAME
                        false
                    },
                )
            }
        }
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextInput(code)
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-replace-check").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-pl-join-shared-ok").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-pl-join-shared-ok").assertTextEquals("Already saved. Nothing changed.")
        val entrySrc = listOf(java.io.File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"), java.io.File("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"), java.io.File("../pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")).first { it.exists() }.readText()
        assertFalse("SAME must not be treated as ok (Shared line added.)", entrySrc.contains("|| r == JmpRuntime.ReplaceResult.SAME"))
    }
}

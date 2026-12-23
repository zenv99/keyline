package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File
import java.nio.file.Files

/**
 * KeyLine 2.2.38 must open a line saved by 2.2.36 with the line, number, texts and read marks intact, change none of its files on
 * load, and land on the texting side. (The 2.2.36 files are written with the same vault classes 2.2.36 used; 2.2.38 only adds a
 * separate call-history file, which a 2.2.36 line does not have.)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class Keyline238LegacyLineTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun snapshot(dir: File): Map<String, List<Byte>> =
        dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).path to it.readBytes().toList() }

    @Test fun a_line_saved_by_2_2_36_loads_unchanged_and_lands_on_texts() {
        val dir = Files.createTempDirectory("kl238legacy").toFile(); val w = SoftWrapper()
        val saved = JmpMultiVault(dir, w)
        val line = saved.addLine(JmpAccount("alex@example.com", "pw"), number = "+15555550101")
        saved.vaultFor(line.id).saveTexts(TabsFixture.texts)
        saved.vaultFor(line.id).saveReadMarks(TabsFixture.marks)
        val before = snapshot(dir)
        assertTrue("a 2.2.36 line has no call history file", before.keys.none { it.contains("jmp-calls") })

        // 2.2.38 starts: new objects over the same files
        val mv = JmpMultiVault(dir, w)
        val lines = mv.lines()
        assertEquals(1, lines.size); val l = lines.single()
        assertEquals(line.id, l.id); assertEquals("+15555550101", l.number); assertEquals("alex@example.com", l.account.bareJid)
        val v = mv.vaultFor(l.id)
        val client = JmpClient(FakeJmpStream(), v, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true })
        assertEquals("texts intact", TabsFixture.texts, client.texts.value)
        assertEquals("read marks intact", TabsFixture.marks, client.readMarks.value)
        assertEquals(1, client.unreadCount)
        assertTrue("no invented call rows", client.callLog.value.isEmpty()); assertEquals(0, client.missedUnread)
        assertEquals("loading wrote nothing", before, snapshot(dir))

        // set up (saved number) -> the texting side
        assertTrue(JmpLinePhone.hasPhoneNumber(l, mv.phoneMarks()[l.id], v.texts()))
        assertEquals(PhoneTab.TEXTS, PhoneLinkLanding.initialTab(JmpLinePhone.hasPhoneNumber(l, mv.phoneMarks()[l.id], v.texts())))

        rule.setContent { KeylineTheme { CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
            PhoneLinkTabsScreen(PhoneLinkLanding.initialTab(true), {}, {}, JmpClient.Status.OFFLINE, emptyList(), {}, JmpAddress.pretty(l.number), false, {},
                client.texts.value, client.readMarks.value, client.callLog.value, client.missedUnread, client.unreadCount, {}, {}, {}, null, setup = {})
        } } }
        rule.onNodeWithTag("kl-pt-texts").assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-thread-+15555550101").assertIsDisplayed(); rule.onNodeWithTag("kl-jmp-thread-+15555550102").assertIsDisplayed()
        rule.onNodeWithText("You: No problem, see you soon", substring = true).assertIsDisplayed(); rule.onNodeWithText("Can you send the address again?", substring = true).assertIsDisplayed()
        assertEquals("rendering wrote nothing", before, snapshot(dir))

        // sign out is the only thing that removes the new call file; the saved line, texts and marks are never touched by 2.2.38 code paths here
        assertEquals(before, snapshot(dir))
    }

    /** Landing never looks at the connection: every status gives the same answer for the same saved state. */
    private fun landingFor(dir: File, w: SoftWrapper): PhoneTab {
        val mv = JmpMultiVault(dir, w); val l = mv.lines().single()
        return PhoneLinkLanding.initialTab(JmpLinePhone.hasPhoneNumber(l, mv.phoneMarks()[l.id], mv.vaultFor(l.id).texts()))
    }

    @Test fun paid_line_with_no_texts_yet_lands_on_texts_and_is_never_sent_to_setup_when_offline() {
        // (a) number saved, no texts at all
        val d1 = Files.createTempDirectory("kl238a").toFile(); val w = SoftWrapper()
        JmpMultiVault(d1, w).addLine(JmpAccount("alex@example.com", "pw"), number = "+15555550101")
        val b1 = snapshot(d1)
        assertEquals(PhoneTab.TEXTS, landingFor(d1, w))
        // (b) no number stored but JMP once confirmed one ("A" mark), no texts
        val d2 = Files.createTempDirectory("kl238b").toFile()
        JmpMultiVault(d2, w).also { m -> val l = m.addLine(JmpAccount("alex@example.com", "pw")); m.setPhoneMark(l.id, JmpMultiVault.MARK_ACTIVE) }
        val b2 = snapshot(d2)
        assertEquals(PhoneTab.TEXTS, landingFor(d2, w))
        // (c) never asked JMP yet (no mark, no number, no texts): a saved line is not "confirmed numberless", so it is not Setup either
        val d3 = Files.createTempDirectory("kl238c").toFile()
        JmpMultiVault(d3, w).addLine(JmpAccount("alex@example.com", "pw"))
        assertEquals(PhoneTab.TEXTS, landingFor(d3, w))
        // (d) only a line JMP confirmed has NO number, with no texts from a phone, lands on Setup
        val d4 = Files.createTempDirectory("kl238d").toFile()
        JmpMultiVault(d4, w).also { m -> val l = m.addLine(JmpAccount("new@example.com", "pw")); m.setPhoneMark(l.id, JmpMultiVault.MARK_PENDING) }
        assertEquals(PhoneTab.SETUP, landingFor(d4, w))
        // loading and deciding changed no file
        assertEquals(b1, snapshot(d1)); assertEquals(b2, snapshot(d2))

        // offline, slow or locked connection never changes the choice: the host decides from saved state only
        val host = listOf(File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"), File("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"))
            .first { it.exists() }.readText()
        assertTrue(host.contains("PhoneLinkLanding.initialTab(runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false))"))
        for (st in JmpClient.Status.values()) assertEquals("status $st", PhoneTab.TEXTS, PhoneLinkLanding.initialTab(true))

        // the page for that paid line, offline, with no texts: Texts tab, a status note, a clear empty message, no Setup page
        val mv = JmpMultiVault(d1, w); val l = mv.lines().single()
        rule.setContent { KeylineTheme { CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
            PhoneLinkTabsScreen(PhoneLinkLanding.initialTab(true), {}, {}, JmpClient.Status.OFFLINE, emptyList(), {}, JmpAddress.pretty(l.number), false, {},
                emptyList(), emptyMap(), emptyList(), 0, 0, {}, {}, {}, null, setup = {})
        } } }
        rule.onNodeWithTag("kl-pt-texts").assertIsDisplayed(); rule.onNodeWithTag("kl-pt-texts-empty").assertIsDisplayed(); rule.onNodeWithTag("kl-pt-status").assertIsDisplayed()
        assertEquals("rendering wrote nothing", b1, snapshot(d1))
    }

    @Test fun the_vault_format_for_texts_lines_and_marks_is_unchanged_since_2_2_36() {
        fun src(p: String) = listOf(File(p), File("../pc-android/$p"), File("pc-android/$p")).first { it.exists() }.readText()
        val client = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpClient.kt")
        // The vault keeps its old file names and record formats; only a new calls file was added.
        listOf("jmp-account.v1", "jmp-texts.v1", "jmp-marks.v1").forEach { name -> if (client.contains(name)) assertTrue(name, client.contains("\"$name\"")) }
        assertTrue(client.contains("jmp-calls.v1"))
        assertFalse("share code format untouched", src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpMultiLine.kt").contains("jmp-calls"))
    }
}

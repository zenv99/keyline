package pc.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*
import java.io.File
import java.nio.file.Files
import java.util.Base64

/**
 * KeyLine 2.2.40 round 3: where a line came from (origin record from 2.2.40 on), the extra Stop sharing warning for lines of
 * unknown origin, and upgrades from vaults and line lists as 2.2.38 and 2.2.39 wrote them. Made-up accounts only.
 */
@RunWith(RobolectricTestRunner::class)
class Keyline240R3OriginAndUpgradeTest {
    /** Source file relative to pc-android, wherever the repo is checked out. */
    private fun srcFile(rel: String): File = listOf(File(rel), File("pc-android/" + rel), File("../pc-android/" + rel)).first { it.exists() }
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    @Test fun a_line_made_or_signed_in_here_from_2_2_40_is_recorded_as_created_and_needs_no_extra_warning() {
        val dir = Files.createTempDirectory("kl240o1").toFile()
        val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val l = mv.addLine(JmpAccount("mine@example.com", "pw"))
        assertTrue("not recorded yet = unknown", mv.originNotCreated(l.id))
        mv.setOriginIfUnknown(l.id, JmpMultiVault.ORIGIN_CREATED)
        assertFalse(mv.originNotCreated(l.id))
        assertEquals("C", JmpMultiVault(dir, w).origins()[l.id])
    }

    @Test fun a_line_joined_from_a_code_from_2_2_40_is_recorded_as_joined() {
        val mv = JmpMultiVault(Files.createTempDirectory("kl240o2").toFile(), SoftWrapper())
        val l = mv.addLine(JmpAccount("team@example.com", "pw"), replaceExisting = false)
        mv.setJoined(l.id, true); mv.setOriginIfUnknown(l.id, JmpMultiVault.ORIGIN_JOINED)
        assertTrue(mv.originNotCreated(l.id))
    }

    @Test fun an_origin_already_recorded_is_never_changed_so_an_owner_line_never_becomes_joined() {
        val mv = JmpMultiVault(Files.createTempDirectory("kl240o3").toFile(), SoftWrapper())
        val l = mv.addLine(JmpAccount("mine@example.com", "pw"))
        mv.setOriginIfUnknown(l.id, JmpMultiVault.ORIGIN_CREATED)
        mv.setOriginIfUnknown(l.id, JmpMultiVault.ORIGIN_JOINED)
        assertEquals("C", mv.origins()[l.id])
        assertFalse(mv.originNotCreated(l.id))
    }

    @Test fun a_removed_line_leaves_no_origin_behind() {
        val mv = JmpMultiVault(Files.createTempDirectory("kl240o4").toFile(), SoftWrapper())
        val l = mv.addLine(JmpAccount("mine@example.com", "pw"))
        mv.setOriginIfUnknown(l.id, JmpMultiVault.ORIGIN_CREATED)
        mv.removeLine(l.id)
        assertNull(mv.origins()[l.id])
    }

    @Test fun the_runtime_records_origin_and_never_marks_an_existing_line_joined() {
        val src = srcFile("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt").readText()
        assertTrue(src.contains("if (!existed && joined) vault(ctx).setJoined(line.id, true)"))
        assertTrue(src.contains("if (!existed) vault(ctx).setOriginIfUnknown("))
        assertFalse("no unconditional joined mark", src.contains("\n        if (joined) vault(ctx).setJoined(line.id, true)"))
    }

    @Test fun the_extra_stop_sharing_warning_is_short_and_says_it_locks_out_the_person_who_shared() {
        assertEquals("If someone else shared this line with you, this will lock them out.", PhoneLinkCopy.STOP_SHARING_Q_UNKNOWN)
        val ui = srcFile("src/phonelink/kotlin/pc/android/phonelink/JmpScreens.kt").readText()
        assertTrue(ui.contains("if (originUnknown) Text(PhoneLinkCopy.STOP_SHARING_Q_UNKNOWN"))
        val entry = srcFile("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt").readText()
        assertTrue("Stop sharing stays reachable: only joined lines lose it, as before", entry.contains("onStopSharing = activeLine?.takeIf { !JmpRuntime.isJoined(ctx, it.id) }"))
        assertTrue(entry.contains("stopSharingOriginUnknown = activeLine?.let { JmpRuntime.stopSharingNeedsOriginWarning(ctx, it.id) }"))
    }

    @Test fun a_code_address_with_a_resource_is_refused_and_a_plain_one_still_opens() {
        assertNull(JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite("line1@example.com/keyline-1234abcd", "pw", "+15555550142", "Desk"))))
        assertNull(JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite("line1@example.com/", "pw", "+15555550142", "Desk"))))
        assertNotNull(JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite("line1@example.com", "pw", "+15555550142", "Desk"))))
    }

    /** Writes vault and list files exactly as 2.2.38 / 2.2.39 did (JA1 account, T1 texts, L1 list), then opens them with this version. */
    private fun upgradeCase(tag: String) {
        val dir = Files.createTempDirectory("kl240up$tag").toFile()
        val w = SoftWrapper()
        val old = JmpVault(dir, w)
        old.saveAccount(JmpAccount("bought@example.com", "bought-Password-1"))
        old.saveTexts(listOf(JmpText("t1", "+15555550100", false, "hello from $tag", 1_700_000_000_000L, JmpText.State.RECEIVED)))
        // 2.2.38/2.2.39 multi-line list with the primary line and one more line in its own folder
        val second = File(dir, "line-abc123").apply { mkdirs() }
        JmpVault(second, w).saveAccount(JmpAccount("team@example.com", "team-Password-2"))
        JmpVault(second, w).saveTexts(listOf(JmpText("t2", "+15555550101", true, "second line text", 1_700_000_000_100L, JmpText.State.SENT)))
        val list = listOf(
            listOf("L1", b64("primary"), b64("bought@example.com"), b64("bought-Password-1"), b64("+15555550142"), b64("")).joinToString("|"),
            listOf("L1", b64("abc123"), b64("team@example.com"), b64("team-Password-2"), b64("+15555550143"), b64("Team")).joinToString("|"),
        ).joinToString("\n")
        File(dir, JmpMultiVault.LINES).writeBytes(w.wrap(list.toByteArray(Charsets.US_ASCII)))

        val mv = JmpMultiVault(dir, w)
        val lines = mv.lines()
        assertEquals(2, lines.size)
        assertEquals("bought-Password-1", mv.vaultFor("primary").account()!!.password)
        assertEquals("bought-Password-1", lines.first { it.id == "primary" }.account.password)
        assertEquals("hello from $tag", mv.vaultFor("primary").texts().single().body)
        assertEquals("second line text", mv.vaultFor("abc123").texts().single().body)
        assertEquals("team-Password-2", mv.currentAccount("abc123")!!.password)
        assertNull("no candidate from older versions", mv.vaultFor("primary").candidate())
        assertNull(mv.vaultFor("primary").passwordChange())
        // Older lines carry no origin record and no joined mark: unknown origin, Stop sharing stays reachable with the extra warning.
        assertTrue(mv.origins().isEmpty())
        assertFalse("primary" in mv.joinedLines())
        assertTrue(mv.originNotCreated("primary"))
        assertTrue(mv.originNotCreated("abc123"))
        // Opening a code for the bought line does not change what is stored.
        mv.addLine(JmpAccount("bought@example.com", "dead-Password-9"), "", "", true)
        assertEquals("bought-Password-1", mv.vaultFor("primary").account()!!.password)
        assertEquals("bought-Password-1", mv.lines().first { it.id == "primary" }.account.password)
    }

    @Test fun upgrade_from_2_2_38_keeps_lines_texts_and_sign_in() = upgradeCase("2.2.38")
    @Test fun upgrade_from_2_2_39_keeps_lines_texts_and_sign_in() = upgradeCase("2.2.39")

    @Test fun upgrade_from_a_single_line_vault_before_multi_line_keeps_the_sign_in() {
        val dir = Files.createTempDirectory("kl240up1").toFile()
        val w = SoftWrapper()
        JmpVault(dir, w).saveAccount(JmpAccount("legacy@example.com", "legacy-Password"))
        val mv = JmpMultiVault(dir, w)
        assertEquals("legacy-Password", mv.lines().single().account.password)
        assertTrue(mv.originNotCreated("primary"))
    }
}

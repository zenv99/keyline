package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.JmpClient.PasswordChangeResult
import java.nio.file.Files

/**
 * Stop sharing (change the line's sign-in password) and the decline fix. Fake stream; all data made up (example.com).
 * The same flows run against a real local XMPP server in Keyline239LocalServerShareTest.
 */
class Keyline239StopSharingTest {
    private val OLD = "old-Password-0001"
    private val NEW = "new-Password-0002"

    private class Rig(val stream: FakeJmpStream = FakeJmpStream(), val dir: java.io.File = Files.createTempDirectory("kl239").toFile(), val wrapper: SoftWrapper = SoftWrapper()) {
        val vault = JmpVault(dir, wrapper)
        val order = mutableListOf<String>()
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        var n = 0
        val client: JmpClient
        init {
            stream.own = "line1@example.com/keyline"
            if (vault.account() == null) vault.saveAccount(JmpAccount("line1@example.com", "old-Password-0001"))
            client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
                sleep = { _ -> val g = CompletableDeferred<Unit>(); gates += g; g.await() }, newId = { "id" + (n++) }).also { it.externalKeepAlive = true }
        }
        fun online(): Rig { client.start(JmpNet()); check(client.status.value == JmpClient.Status.ONLINE); return this }
    }

    @Test fun happy_path_new_password_proven_then_saved_old_dropped() {
        val r = Rig(); r.stream.acceptPasswords = setOf("old-Password-0001")
        r.online()
        r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW) }   // the server applies it
        r.client.onPasswordCommit = { a -> r.order += "list:" + a.password; assertEquals("the line vault already holds the new password when the list copy is written", NEW, r.vault.account()!!.password) }
        val res = runBlocking { r.client.changePassword(NEW) }
        assertEquals(PasswordChangeResult.DONE, res)
        assertEquals(NEW, r.vault.account()!!.password)
        assertNull("nothing left to try once the new password is proven and no newer request is open", r.vault.passwordChange())
        assertEquals(listOf("list:$NEW"), r.order)
        assertEquals("first sign-in after the change uses the new password", NEW, r.stream.triedPasswords[1])
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(1, r.stream.passwordIqs.size)
        assertTrue(r.stream.passwordIqs[0].second.contains("<username>line1</username>"))
        assertEquals("the change is addressed to our own account", "line1@example.com", r.stream.passwordIqs[0].first.substringBefore('/'))
    }

    @Test fun both_passwords_are_saved_before_the_change_is_sent() {
        val r = Rig().online(); var seen: JmpVault.PasswordChange? = null
        r.stream.passwordIqHook = { seen = r.vault.passwordChange(); r.stream.acceptPasswords = setOf(NEW) }
        runBlocking { r.client.changePassword(NEW) }
        assertEquals(OLD, seen!!.old); assertEquals(NEW, seen!!.new)
    }

    @Test fun server_refuses_nothing_changes_and_no_reconnect() {
        val r = Rig().online()
        r.stream.passwordIqHook = { throw JmpIqException("service-unavailable", "no") }
        val connectsBefore = r.stream.connects
        assertEquals(PasswordChangeResult.UNSUPPORTED, runBlocking { r.client.changePassword(NEW) })
        assertEquals(OLD, r.vault.account()!!.password); assertFalse("the request stays as a quiet fallback (2.2.40 review)", r.vault.passwordChange()!!.unsettled)
        assertEquals(connectsBefore, r.stream.connects); assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }

    @Test fun lost_answer_and_the_server_did_change_it_new_password_wins() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW); throw java.io.IOException("answer lost") }
        assertEquals(PasswordChangeResult.DONE, runBlocking { r.client.changePassword(NEW) })
        assertEquals(NEW, r.vault.account()!!.password); assertNull(r.vault.passwordChange())
    }

    @Test fun lost_answer_and_the_server_did_not_change_it_old_password_kept() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { throw java.io.IOException("answer lost") }
        assertEquals(PasswordChangeResult.UNCHANGED, runBlocking { r.client.changePassword(NEW) })
        assertEquals(OLD, r.vault.account()!!.password); assertFalse("kept as a quiet fallback: the server may still apply it", r.vault.passwordChange()!!.unsettled)
        assertEquals("the saved sign-in first, and it works", listOf(OLD, OLD), r.stream.triedPasswords)
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }

    @Test fun app_dies_after_the_change_was_sent_next_start_signs_in_with_new_and_saves_it() {
        val r = Rig(); r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
        r.stream.acceptPasswords = setOf(NEW)   // the server did change it
        val committed = mutableListOf<String>(); r.client.onPasswordCommit = { committed += it.password }
        r.client.start(JmpNet())
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(NEW, r.vault.account()!!.password); assertNull(r.vault.passwordChange()); assertEquals(listOf(NEW), committed)
    }

    @Test fun app_dies_before_the_change_was_sent_next_start_signs_in_with_old_and_clears() {
        val r = Rig(); r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
        r.stream.acceptPasswords = setOf(OLD)
        r.client.start(JmpNet())
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(OLD, r.vault.account()!!.password); assertFalse(r.vault.passwordChange()!!.unsettled)
        assertEquals("the saved sign-in first, and it works", listOf(OLD), r.stream.triedPasswords)
    }

    @Test fun neither_password_works_keeps_both_saved_and_shows_sign_in_failed() {
        val r = Rig(); r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
        r.stream.acceptPasswords = setOf("somebody-changed-it")
        r.client.start(JmpNet())
        assertEquals(JmpClient.Status.BAD_LOGIN, r.client.status.value)
        assertNotNull(r.vault.passwordChange()); assertEquals(OLD, r.vault.account()!!.password)
    }

    @Test fun offline_sends_nothing_and_saves_nothing() {
        val r = Rig()   // never started
        assertEquals(PasswordChangeResult.OFFLINE, runBlocking { r.client.changePassword(NEW) })
        assertNull(r.vault.passwordChange()); assertTrue(r.stream.passwordIqs.isEmpty())
    }

    @Test fun same_or_empty_password_is_refused_without_sending() {
        val r = Rig().online()
        assertEquals(PasswordChangeResult.UNCHANGED, runBlocking { r.client.changePassword(OLD) })
        assertEquals(PasswordChangeResult.UNCHANGED, runBlocking { r.client.changePassword("") })
        assertTrue(r.stream.passwordIqs.isEmpty())
    }

    @Test fun a_phone_with_the_old_password_gets_sign_in_failed_and_keeps_its_texts() {
        // The joined phone: same line, old password, texts already saved on it.
        val joined = Rig(); joined.stream.acceptPasswords = setOf(OLD); joined.online()
        joined.stream.incoming("+15555550142@cheogram.com/gw", "hello before", "m1")
        assertEquals(1, joined.client.texts.value.size)
        joined.stream.acceptPasswords = setOf(NEW)   // the owner stopped sharing
        joined.stream.drop()
        joined.gates.toList().forEach { it.complete(Unit) }
        assertEquals(JmpClient.Status.BAD_LOGIN, joined.client.status.value)
        assertEquals("saved texts stay on the phone", "hello before", JmpVault(joined.dir, joined.wrapper).texts().single().body)
        assertEquals("saved sign-in is not touched by a refusal", OLD, joined.vault.account()!!.password)
    }

    @Test fun the_vault_sign_out_removes_a_pending_change() {
        val r = Rig(); r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW)); r.vault.clear(); assertNull(r.vault.passwordChange())
    }

    // ------------------------------------------------------------------ line list: joined marks and the password in both places

    @Test fun the_new_password_goes_into_the_line_list_and_the_line_vault() {
        val dir = Files.createTempDirectory("kl239m").toFile(); val mv = JmpMultiVault(dir, SoftWrapper())
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Shop")
        mv.setPassword(line.id, NEW)
        assertEquals(NEW, mv.lines().single().account.password)
        assertEquals(NEW, mv.vaultFor(line.id).account()!!.password)
        assertEquals("number and label kept", "+15555550142" to "Shop", mv.lines().single().let { it.number to it.label })
        val second = mv.addLine(JmpAccount("line2@example.com", "other-Password-3"), "+15555550199", "B")
        mv.setPassword(line.id, "another-Password-4")
        assertEquals("other-Password-3", mv.lines().first { it.id == second.id }.account.password)
    }

    @Test fun joined_marks_are_kept_per_line_and_cleared_on_remove() {
        val dir = Files.createTempDirectory("kl239j").toFile(); val mv = JmpMultiVault(dir, SoftWrapper())
        val a = mv.addLine(JmpAccount("a@example.com", "pw-a-123456")); val b = mv.addLine(JmpAccount("b@example.com", "pw-b-123456"))
        assertTrue(mv.joinedLines().isEmpty())
        mv.setJoined(b.id, true); assertEquals(setOf(b.id), mv.joinedLines())
        mv.removeLine(b.id); assertTrue(mv.joinedLines().isEmpty())
        assertEquals(listOf(a.id), mv.lines().map { it.id })
    }

}

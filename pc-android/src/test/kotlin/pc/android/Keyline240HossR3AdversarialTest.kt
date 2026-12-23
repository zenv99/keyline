package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.JmpClient.PasswordChangeResult
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

/**
 * HOSS 2.2.40 round 3 adversarial QA tests.
 * Fake stream, made-up example.com accounts, no network or live servers.
 */
class Keyline240HossR3AdversarialTest {
    private val OLD = "old-Password-0001"
    private val NEW = "new-Password-0002"
    private val THIRD = "third-Password-0003"
    private val BAD = "bad-Password-9999"
    private val DAY = 24L * 60 * 60 * 1000

    private fun until(label: String, timeoutMs: Long = 5000L, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(10)
        }
        fail("timed out waiting for: $label")
    }

    /**
     * B1 candidate: Joined phone was kicked off by Stop sharing (Status.BAD_LOGIN), then receives the owner's NEW valid
     * share code and taps "Replace saved sign-in".
     * JmpClient.signIn() calls stop() which does NOT clear Status.BAD_LOGIN, then launches connectLoop() asynchronously on IO.
     * JmpRuntime.replaceFromCode() immediately checks c.status.value == BAD_LOGIN and breaks -> returns false ("Not replaced. The saved sign-in was kept.")
     * even though connectLoop() succeeds milliseconds later and actually replaces the saved sign-in!
     */
    @Test fun r3_bad_login_race_replaceFromCode_reports_false_even_when_new_code_succeeds() {
        val dir = Files.createTempDirectory("hoss240r3_badlogin").toFile()
        val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Desk")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val s = FakeJmpStream().apply {
                own = "line1@example.com/keyline"
                acceptPasswords = setOf(NEW) // Owner already rotated password to NEW
            }
            val c = JmpClient(s, mv.vaultFor(line.id), scope, Dispatchers.IO, { true },
                sleep = { _ -> CompletableDeferred<Unit>().await() }).also {
                it.externalKeepAlive = true
                it.onPasswordCommit = { a -> mv.setPassword(line.id, a.password) }
            }
            c.start(JmpNet())
            until("joined phone hits BAD_LOGIN after Stop sharing") { c.status.value == JmpClient.Status.BAD_LOGIN }

            // Now user opens the NEW valid share code and confirms Replace saved sign-in.
            // Exact logic of JmpRuntime.replaceFromCode (JmpRuntime.kt:155-174):
            val want = JmpAccount("line1@example.com", NEW)
            c.signIn(want)
            var replaceReturned = false
            val end = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < end) {
                val st = c.status.value
                val cand = mv.vaultFor(line.id).candidate()
                if (st == JmpClient.Status.ONLINE && cand == null) {
                    replaceReturned = (mv.vaultFor(line.id).account()?.password == want.password)
                    break
                }
                if (st == JmpClient.Status.BAD_LOGIN || st == JmpClient.Status.SIGNED_OUT || st == JmpClient.Status.LOCKED) break
                Thread.sleep(100)
            }

            // Wait for background IO connectLoop to finish
            until("background connectLoop actually signs in with NEW") {
                c.status.value == JmpClient.Status.ONLINE && mv.vaultFor(line.id).account()?.password == NEW
            }
            println("R3_BAD_LOGIN_RACE replaceReturned=$replaceReturned finalStatus=${c.status.value} finalVault=${mv.vaultFor(line.id).account()?.password} finalList=${mv.lines().single().account.password}")
            assertTrue("replaceFromCode MUST return true when the new share code is valid and signs in (not break on stale BAD_LOGIN)", replaceReturned)
        } finally {
            scope.cancel()
        }
    }

    /**
     * Candidate with a DIFFERENT bareJid can never sign in to another account/line even if written on disk.
     */
    @Test fun r3_foreign_jid_candidate_cannot_sign_in_different_account() {
        val dir = Files.createTempDirectory("hoss240r3_foreign").toFile()
        val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val line = mv.addLine(JmpAccount("victim@example.com", OLD), "+15555550142", "Mine")
        mv.vaultFor(line.id).saveCandidate(JmpAccount("attacker@evil.example", BAD))
        val triedJids = mutableListOf<String>()
        val s = FakeJmpStream().apply {
            own = "victim@example.com/keyline"
            acceptPasswords = setOf(OLD, BAD)
        }
        val c = JmpClient(s, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            sleep = { _ -> CompletableDeferred<Unit>().await() }).also {
            it.externalKeepAlive = true
            it.onPasswordCommit = { a -> mv.setPassword(line.id, a.password) }
        }
        c.start(JmpNet())
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
        assertEquals("victim@example.com", mv.vaultFor(line.id).account()!!.bareJid)
        assertEquals(OLD, mv.vaultFor(line.id).account()!!.password)
        assertEquals("foreign-JID candidate must never be tried", listOf(OLD), s.triedPasswords)
    }

    /**
     * Candidate file on disk is encrypted (no plaintext password or JID) and deleted on signOut and removeLine.
     */
    @Test fun r3_candidate_encrypted_on_disk_and_cleaned_on_signout_and_removeLine() {
        val dir = Files.createTempDirectory("hoss240r3_enc").toFile()
        val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Desk")
        val v = mv.vaultFor(line.id)
        v.saveCandidate(JmpAccount("line1@example.com", "SuperSecretCandPw-777"))
        val candFile = File(dir, JmpVault.CANDIDATE)
        assertTrue("candidate file exists", candFile.exists())
        val raw = candFile.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("plaintext password must not appear in candidate file", raw.contains("SuperSecretCandPw-777"))
        assertFalse("plaintext jid must not appear in candidate file", raw.contains("line1@example.com"))

        // signOut clears candidate
        val s = FakeJmpStream()
        val c = JmpClient(s, v, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            sleep = { _ -> CompletableDeferred<Unit>().await() })
        c.signOut()
        assertFalse("signOut must delete candidate file", candFile.exists())
        assertNull(v.candidate())

        // removeLine clears candidate + origin + joined
        val line2 = mv.addLine(JmpAccount("line2@example.com", OLD), "+15555550143", "Desk2")
        mv.setOriginIfUnknown(line2.id, JmpMultiVault.ORIGIN_CREATED)
        mv.vaultFor(line2.id).saveCandidate(JmpAccount("line2@example.com", BAD))
        assertNotNull(mv.vaultFor(line2.id).candidate())
        mv.removeLine(line2.id)
        assertNull("removeLine must delete candidate", mv.vaultFor(line2.id).candidate())
        assertNull("removeLine must clear origin", mv.origins()[line2.id])
    }

    /**
     * Candidate refused while Stop sharing password change is still pending:
     * (A) server applied NEW -> NEW wins, saved to vault & list, candidate cleared, pc settled.
     * (B) server did NOT apply NEW (OLD live) -> OLD wins, saved to vault & list, candidate cleared, pc kept unsettled=false.
     * (C) 24h fallback expiry -> OLD wins, saved back to vault & list, pc cleared.
     * (D) candidate is THIRD (out-of-band valid password) while pc pending -> THIRD wins, saved to vault & list, candidate cleared.
     */
    @Test fun r3_candidate_vs_pending_stop_sharing_all_orderings_and_24h_expiry() {
        fun runCase(serverLive: String, candPw: String, ageMs: Long, expectPw: String, expectPcNull: Boolean) {
            val dir = Files.createTempDirectory("hoss240r3_pc").toFile()
            val w = SoftWrapper()
            val mv = JmpMultiVault(dir, w)
            val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Desk")
            val v = mv.vaultFor(line.id)
            var now = 1_000_000L
            v.savePasswordChange(JmpVault.PasswordChange(old = OLD, new = NEW, unsettled = true, atMs = now))
            now += ageMs
            val s = FakeJmpStream().apply { own = "line1@example.com/keyline"; acceptPasswords = setOf(serverLive) }
            val c = JmpClient(s, v, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
                clock = { now }, sleep = { _ -> CompletableDeferred<Unit>().await() }).also {
                it.externalKeepAlive = true
                it.onPasswordCommit = { a -> mv.setPassword(line.id, a.password) }
            }
            c.signIn(JmpAccount("line1@example.com", candPw))
            assertEquals(JmpClient.Status.ONLINE, c.status.value)
            assertEquals(expectPw, v.account()!!.password)
            assertEquals(expectPw, mv.lines().single().account.password)
            assertNull("candidate must be cleared after sign-in", v.candidate())
            if (expectPcNull) assertNull("pc should be cleared", v.passwordChange())
            else assertNotNull("pc fallback should remain before 24h", v.passwordChange())
        }
        runCase(serverLive = NEW, candPw = BAD, ageMs = 1000L, expectPw = NEW, expectPcNull = true)
        runCase(serverLive = OLD, candPw = BAD, ageMs = 1000L, expectPw = OLD, expectPcNull = false)
        runCase(serverLive = OLD, candPw = BAD, ageMs = DAY + 1000L, expectPw = OLD, expectPcNull = true)
        runCase(serverLive = THIRD, candPw = THIRD, ageMs = 1000L, expectPw = THIRD, expectPcNull = false)
    }

    /**
     * Stale candidate left on disk after offline replace, then user signs in with the SAME saved password:
     * signIn(samePassword) clears candidate.
     */
    @Test fun r3_signIn_with_saved_password_clears_stale_candidate() {
        val dir = Files.createTempDirectory("hoss240r3_stale").toFile()
        val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Desk")
        val v = mv.vaultFor(line.id)
        val s = FakeJmpStream().apply { own = "line1@example.com/keyline"; acceptPasswords = setOf(OLD); failConnects = 100 }
        val c = JmpClient(s, v, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }
        c.signIn(JmpAccount("line1@example.com", BAD))
        assertNotNull("candidate saved while offline", v.candidate())
        c.signIn(JmpAccount("line1@example.com", OLD))
        assertNull("signIn with saved password clears stale candidate", v.candidate())
    }

    /**
     * Passwords and candidates must never appear in JmpConnect.log during auth failure or password change.
     */
    @Test fun r3_no_password_or_candidate_leaked_in_logs() {
        val logs = CopyOnWriteArrayList<String>()
        val prevLog = JmpConnect.log
        JmpConnect.log = { logs += it }
        try {
            val dir = Files.createTempDirectory("hoss240r3_log").toFile()
            val w = SoftWrapper()
            val mv = JmpMultiVault(dir, w)
            val line = mv.addLine(JmpAccount("line1@example.com", "SecretSavedPw-111"), "+15555550142", "Desk")
            val s = FakeJmpStream().apply { own = "line1@example.com/keyline"; acceptPasswords = setOf("SecretSavedPw-111") }
            val c = JmpClient(s, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
                sleep = { _ -> CompletableDeferred<Unit>().await() }).also {
                it.externalKeepAlive = true
                it.onPasswordCommit = { a -> mv.setPassword(line.id, a.password) }
            }
            c.start(JmpNet())
            c.signIn(JmpAccount("line1@example.com", "SecretCandPw-222"))
            s.passwordIqHook = { s.acceptPasswords = setOf("SecretNewPw-333") }
            runBlocking { c.changePassword("SecretNewPw-333") }
            val joined = logs.joinToString(" | ")
            assertFalse("saved password leaked", joined.contains("SecretSavedPw-111"))
            assertFalse("candidate password leaked", joined.contains("SecretCandPw-222"))
            assertFalse("new password leaked", joined.contains("SecretNewPw-333"))
        } finally {
            JmpConnect.log = prevLog
        }
    }
}

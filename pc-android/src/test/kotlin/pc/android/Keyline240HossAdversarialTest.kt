package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelink.jmp.call.JmpCallManager
import pc.android.phonelink.jmp.call.JmpCallSignaling
import pc.identity.SeedWrapper
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * HOSS 2.2.40 adversarial QA tests (Checks B, D, E, F, I).
 * Fakes and temp dirs only — zero live network, made-up 555 numbers only.
 */
class Keyline240HossAdversarialTest {
    private fun tmpDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    private fun makeClient(stream: FakeJmpStream, dir: File = tmpDir("kl240"), wrapper: SeedWrapper = SoftWrapper(), now: () -> Long = { System.currentTimeMillis() }): Pair<JmpClient, JmpVault> {
        stream.own = "line1@jabber.fr/keyline-11111111"
        val vault = JmpVault(dir, wrapper)
        val c = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true }, clock = now, sleep = { _ -> delay(20) }).also { it.externalKeepAlive = true }
        return c to vault
    }

    private fun until(what: String, ms: Long = 3_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(15) }
        fail("timed out waiting for " + what)
    }

    // ---- CHECK F: Sign-in race fix hang repro (BLOCKER) ----

    @Test fun checkF_hung_disconnect_blocks_reconnect_forever_even_after_onNetworkAvailable() {
        val stream = FakeJmpStream()
        val (c, _) = makeClient(stream)
        val neverRelease = CountDownLatch(1)
        val closeStarted = CountDownLatch(1)
        stream.disconnectHook = { closeStarted.countDown(); neverRelease.await(30, TimeUnit.SECONDS) }

        c.signIn(JmpAccount("line1@jabber.fr", "made-up-Pw-0001"))
        assertTrue("stop() launched disconnect", closeStarted.await(2, TimeUnit.SECONDS))

        // Wait 1.2s, trigger onNetworkAvailable() as if airplane mode turned off, wait another 1.2s.
        Thread.sleep(1200)
        c.onNetworkAvailable()
        Thread.sleep(1200)

        // Prove the bug: connect() was NEVER called because connectLoop() is stuck forever on pendingDisconnect?.join()!
        assertEquals("connect() was never reached while disconnect hung", 0, stream.connects)
        assertNotEquals("client never reached ONLINE", JmpClient.Status.ONLINE, c.status.value)
        assertNotEquals("client never even reached CONNECTING", JmpClient.Status.CONNECTING, c.status.value)
        neverRelease.countDown()
    }

    // ---- CHECK B: Stop sharing / owner lockout ----

    @Test fun checkB_storage_failure_on_savePasswordChange_sends_nothing_to_server() {
        val dir = tmpDir("kl240b_fail")
        val failWrapper = object : SeedWrapper {
            override val hardwareBacked = false
            override val strongBox = false
            @Volatile var failWrap = false
            override fun wrap(plaintext: ByteArray): ByteArray {
                if (failWrap) throw IllegalStateException("simulated keystore/disk failure")
                return plaintext
            }
            override fun unwrap(ciphertext: ByteArray): ByteArray = ciphertext
        }
        val stream = FakeJmpStream()
        val (c, vault) = makeClient(stream, dir, failWrapper)
        c.signIn(JmpAccount("line1@jabber.fr", "old-Pw-0001"))
        until("online") { c.status.value == JmpClient.Status.ONLINE }

        var iqSent = false
        stream.passwordIqHook = { iqSent = true }
        failWrapper.failWrap = true

        val threw = runCatching { runBlocking { c.changePassword("new-Pw-0002", waitMs = 1500) } }.isFailure
        assertTrue("storage failure threw before sending IQ", threw)
        assertFalse("ZERO IQ sent to server when storage failed", iqSent)
        failWrapper.failWrap = false
        assertEquals("old password preserved", "old-Pw-0001", vault.account()!!.password)
        assertNull("no partial pwchange file", vault.passwordChange())
    }

    @Test fun checkB_onPasswordCommit_failure_leaves_multivault_and_vault_out_of_sync() {
        val dir = tmpDir("kl240b_sync")
        val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val line = mv.addLine(JmpAccount("line1@jabber.fr", "old-Pw-0001"), "+15555550101", "Work")
        val stream = FakeJmpStream()
        val c = JmpClient(stream, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true }, sleep = { _ -> delay(20) }).also { it.externalKeepAlive = true }
        stream.own = "line1@jabber.fr/keyline-11111111"
        c.onPasswordCommit = { _ -> throw IllegalStateException("simulated jmp-lines.v1 write failure") }
        c.start()
        until("online") { c.status.value == JmpClient.Status.ONLINE }

        stream.passwordIqHook = { stream.acceptPasswords = setOf("new-Pw-0002") }
        val res = runBlocking { c.changePassword("new-Pw-0002", waitMs = 3000) }
        assertEquals(JmpClient.PasswordChangeResult.DONE, res)
        // Vault has new password, pwchange is deleted, BUT JmpMultiVault (jmp-lines.v1) STILL has old password!
        assertEquals("new-Pw-0002", mv.vaultFor(line.id).account()!!.password)
        assertNull(mv.vaultFor(line.id).passwordChange())
        assertEquals("JmpMultiVault silently kept stale old password", "old-Pw-0001", mv.lines().single().account.password)
    }

    @Test fun checkB_concurrent_changePassword_does_not_overwrite_pending_or_send_second_iq() {
        val stream = FakeJmpStream()
        val (c, vault) = makeClient(stream)
        c.signIn(JmpAccount("line1@jabber.fr", "old-Pw-0001"))
        until("online") { c.status.value == JmpClient.Status.ONLINE }

        val iqCount = java.util.concurrent.atomic.AtomicInteger(0)
        val iqEntered = CountDownLatch(1)
        val releaseIq = CountDownLatch(1)
        stream.passwordIqHook = {
            iqCount.incrementAndGet()
            iqEntered.countDown()
            releaseIq.await(3, TimeUnit.SECONDS)
            stream.acceptPasswords = setOf("new-Pw-FIRST")
        }

        runBlocking {
            val d1 = async(Dispatchers.IO) { c.changePassword("new-Pw-FIRST", waitMs = 4000) }
            assertTrue(iqEntered.await(2, TimeUnit.SECONDS))
            val d2 = async(Dispatchers.IO) { c.changePassword("new-Pw-SECOND", waitMs = 4000) }
            delay(150)
            releaseIq.countDown()
            val r1 = d1.await()
            val r2 = d2.await()
            assertEquals("only one password-change IQ sent", 1, iqCount.get())
            assertEquals("first new password committed", "new-Pw-FIRST", vault.account()!!.password)
            assertNull(vault.passwordChange())
            assertTrue("at least one call saw DONE", r1 == JmpClient.PasswordChangeResult.DONE || r2 == JmpClient.PasswordChangeResult.DONE)
        }
    }

    @Test fun checkB_lost_reply_and_restart_recovers_both_changed_and_unchanged_server_states() {
        // Case 1: server changed password, reply lost, app killed & restarted -> recovers new password
        run {
            val dir = tmpDir("kl240b_rec1")
            val w = SoftWrapper()
            val v = JmpVault(dir, w)
            v.saveAccount(JmpAccount("line1@jabber.fr", "old-Pw-1"))
            v.savePasswordChange(JmpVault.PasswordChange("old-Pw-1", "new-Pw-2"))
            val stream = FakeJmpStream().apply { acceptPasswords = setOf("new-Pw-2") }
            val (c, _) = makeClient(stream, dir, w)
            c.start()
            until("online with new pw") { c.status.value == JmpClient.Status.ONLINE && v.passwordChange() == null }
            assertEquals("new-Pw-2", v.account()!!.password)
        }
        // Case 2: server did NOT change password, reply lost, app killed & restarted -> recovers old password
        run {
            val dir = tmpDir("kl240b_rec2")
            val w = SoftWrapper()
            val v = JmpVault(dir, w)
            v.saveAccount(JmpAccount("line1@jabber.fr", "old-Pw-1"))
            v.savePasswordChange(JmpVault.PasswordChange("old-Pw-1", "new-Pw-2"))
            val stream = FakeJmpStream().apply { acceptPasswords = setOf("old-Pw-1") }
            val (c, _) = makeClient(stream, dir, w)
            c.start()
            until("online with old pw") { c.status.value == JmpClient.Status.ONLINE }
            // Updated for 2.2.40: the requested password stays a fallback for 24 h after the request.
            assertNotNull("fallback kept for 24 h", v.passwordChange())
            assertEquals("old-Pw-1", v.account()!!.password)
        }
        // Case 3: other phone changed password to unknown -> BAD_LOGIN, account & texts NOT wiped
        run {
            val dir = tmpDir("kl240b_rec3")
            val w = SoftWrapper()
            val v = JmpVault(dir, w)
            v.saveAccount(JmpAccount("line1@jabber.fr", "old-Pw-1"))
            v.saveTexts(listOf(JmpText("m1", "+15555550199", false, "keep me", 1000L, JmpText.State.RECEIVED)))
            v.savePasswordChange(JmpVault.PasswordChange("old-Pw-1", "new-Pw-2"))
            val stream = FakeJmpStream().apply { acceptPasswords = setOf("hijacked-Pw-9") }
            val (c, _) = makeClient(stream, dir, w)
            c.start()
            until("bad login") { c.status.value == JmpClient.Status.BAD_LOGIN }
            assertEquals("account not wiped", "old-Pw-1", v.account()!!.password)
            assertEquals("texts not wiped", 1, v.texts().size)
        }
    }

    // ---- CHECK D: Receiving side ----

    @Test fun checkD_receiving_side_guards_and_edge_cases() {
        // Huge & malformed codes refused
        assertNull(JmpSharedLine.decode("keyline://share-line#v1." + "A".repeat(4100)))
        val valid = JmpSharedLine.encode(SharedLineInvite("user@jabber.fr", "pw-1234", "+15555550142", "Team"))
        assertNull("1-char truncation refused", JmpSharedLine.decode(valid.dropLast(1)))

        // Control char / BiDi RLO / slash in JID edge case check
        val hostile = JmpSharedLine.encode(SharedLineInvite("user@jabber.fr/res", "pw-1234", "+15555550142", "Desk‮Evil"))
        val dec = JmpSharedLine.decode(hostile)
        // Updated for 2.2.40: an address with a slash (a resource) is refused.
        assertNull("slash in JID refused", dec)

        // Never silently replaces an existing paid line
        val dir = tmpDir("kl240d_noreplace")
        val mv = JmpMultiVault(dir, SoftWrapper())
        val orig = mv.addLine(JmpAccount("owner@jabber.fr", "real-paid-pw"), "+15555550100", "My Paid Line")
        val kept = mv.addLine(JmpAccount("owner@jabber.fr", "attacker-pw"), "+15555550999", "Fake", replaceExisting = false)
        assertEquals(orig.id, kept.id)
        assertEquals("real-paid-pw", mv.lines().single().account.password)
        assertEquals("+15555550100", mv.lines().single().number)

        // Foreign server and existing JID require explicit checkboxes
        val foreignInv = SharedLineInvite("x@evil.example.org", "pw", "+15555550142", "X")
        assertFalse(JmpSharedLineJoin.canJoin(foreignInv, replacesExisting = false, confirmed = true, foreignConfirmed = false, replaceConfirmed = false))
        assertTrue(JmpSharedLineJoin.canJoin(foreignInv, replacesExisting = false, confirmed = true, foreignConfirmed = true, replaceConfirmed = false))
        val knownInv = SharedLineInvite("owner@jabber.fr", "pw", "+15555550100", "X")
        assertFalse(JmpSharedLineJoin.canJoin(knownInv, replacesExisting = true, confirmed = true, foreignConfirmed = false, replaceConfirmed = false))
        assertTrue(JmpSharedLineJoin.canJoin(knownInv, replacesExisting = true, confirmed = true, foreignConfirmed = false, replaceConfirmed = true))
    }

    // ---- CHECK E: Dedupe & call decline ----

    @Test fun checkE_two_identical_texts_with_distinct_ids_not_merged_and_decline_leaves_no_missed_call() {
        val stream = FakeJmpStream()
        var now = 10_000L
        val (c, _) = makeClient(stream, now = { now })
        c.onMessage("+15555550142@cheogram.com", "ok", "id-1")
        now += 500L
        c.onMessage("+15555550142@cheogram.com", "ok", "id-2")
        assertEquals("two identical real texts with distinct stanza IDs are both kept", 2, c.texts.value.size)

        // Same stanza ID (carbon + direct) IS deduplicated
        c.onMessage("+15555550142@cheogram.com", "ok", "id-2")
        assertEquals("duplicate stanza ID merged", 2, c.texts.value.size)

        // No-id identical texts within 10s ARE merged (documented fallback)
        c.onMessage("+15555550142@cheogram.com", "ping", null)
        now += 1000L
        c.onMessage("+15555550142@cheogram.com", "ping", null)
        assertEquals("no-id identical texts within 10s merged to 1", 3, c.texts.value.size)

        // Decline on phone A -> phone B stops ringing with NO missed call entry
        val sigB = object : JmpCallSignaling {
            override val ownJid = "line1@jabber.fr/keyline-bbbbbbbb"
            override fun sendJmi(toJid: String, childXml: String) {}
            override fun jingle(toJid: String, childXml: String) {}
        }
        val mgrB = JmpCallManager(sigB, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, sleep = { _ -> CompletableDeferred<Unit>().await() })
        val recorded = mutableListOf<JmpCallEntry>()
        mgrB.recorder = pc.android.phonelink.jmp.call.JmpCallListener { cur, prev ->
            cur?.let { JmpCallLog.entryFor(it, prev, 20_000L) }?.let { recorded += it }
        }
        mgrB.onJmi("+15555550142@cheogram.com/CHEOGRAM%gw", "<propose xmlns='urn:xmpp:jingle-message:0' id='call-1'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'/></propose>")
        mgrB.onJmi("line1@jabber.fr/keyline-aaaaaaaa", "<reject xmlns='urn:xmpp:jingle-message:0' id='call-1'/>")
        assertEquals(JmpCall.State.ENDED, mgrB.call.value!!.state)
        assertTrue("no missed-call row recorded when declined on other phone", recorded.isEmpty())
    }

    // ---- CHECK I: Upgrade over 2.2.38/2.2.39 data ----

    @Test fun checkI_upgrade_over_2238_2239_data_preserves_everything() {
        val dir = tmpDir("kl240i_upgrade")
        val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val line = mv.addLine(JmpAccount("legacy@jabber.fr", "legacy-pw-123"), "+15555550177", "Main")
        val v = mv.vaultFor(line.id)
        v.saveTexts(listOf(JmpText("t1", "+15555550199", false, "old text", 5000L, JmpText.State.RECEIVED)))
        v.saveCalls(listOf(JmpCallEntry("c1", "+15555550199", JmpCallEntry.Dir.MISSED, 6000L, 0)))
        v.saveReadMarks(mapOf(JmpUnread.ALL to 1000L, "+15555550199" to 5000L))
        // Confirm no 2.2.40 files exist yet
        assertFalse(File(dir, JmpMultiVault.JOINED).exists())
        assertFalse(File(mv.vaultDirFor(line.id), JmpVault.PWCHANGE).exists())

        // Re-open fresh with 2.2.40 classes
        val mv2 = JmpMultiVault(dir, w)
        assertEquals(1, mv2.lines().size)
        assertEquals("legacy-pw-123", mv2.lines().single().account.password)
        assertEquals("+15555550177", mv2.lines().single().number)
        assertTrue("pre-2.2.40 lines default to not joined", mv2.joinedLines().isEmpty())
        val v2 = mv2.vaultFor(line.id)
        assertEquals(1, v2.texts().size)
        assertEquals("old text", v2.texts().single().body)
        assertEquals(1, v2.calls().size)
        assertEquals(5000L, v2.readMarks()!!["+15555550199"])
        assertNull(v2.passwordChange())
    }
}

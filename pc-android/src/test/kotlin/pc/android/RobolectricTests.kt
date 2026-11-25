package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.ui.*
import pc.identity.*
import pc.security.*
import java.io.File
import androidx.compose.runtime.*
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** Software stand-in for Android Keystore (Robolectric has no AndroidKeyStore provider). Same format as KeystoreSeedWrapper. */
class SoftWrapper : SeedWrapper {
    private val k = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    var wrapCalls = 0
    override val hardwareBacked = false; override val strongBox = false
    override fun wrap(plain: ByteArray): ByteArray { wrapCalls++; val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, k); return byteArrayOf(1) + c.iv + c.doFinal(plain) }
    override fun unwrap(w: ByteArray): ByteArray { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, w, 1, 12)); return c.doFinal(w, 13, w.size - 13) }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class IdentityRepositoryTest {
    private val dir = File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "t" + System.nanoTime())

    @Test fun create_load_rotate_backup_restore() {
        val w = SoftWrapper(); val repo = IdentityRepository(dir, w)
        assertNull(repo.load())
        val s = repo.create(); assertTrue(repo.exists())
        val raw = File(dir, "identity.v1").readBytes()
        assertFalse("seed must not be stored in clear", containsSub(raw, s.identity.exportSeed()))
        assertFalse(containsSub(raw, s.nostrSecret))
        val l = repo.load()!!; assertEquals(s.publicKey, l.publicKey); assertEquals(s.hint, l.hint); assertTrue(NumberFormat.matchesHint(l.publicKey, l.hint))
        // rotation
        val (r, move) = repo.rotate(l, "device-change")
        assertEquals(Verdict.VALID, move.verify(System.currentTimeMillis() / 1000 + 1)); assertEquals(l.publicKey, move.old); assertEquals(r.publicKey, move.new)
        val l2 = repo.load()!!; assertEquals(r.publicKey, l2.publicKey); assertEquals(listOf(l.publicKey), l2.previous); assertEquals(1, l2.moves.size)
        // backup -> wipe -> restore on "new phone" (new wrapper)
        val pass = "a long passphrase 42".toCharArray(); val file = repo.exportBackup(l2, pass)
        val repo2 = IdentityRepository(File(dir.path + "-new"), SoftWrapper())
        try { repo2.restore(file, "wrong passphrase!!".toCharArray()); fail() } catch (e: BackupException) {}
        val back = repo2.restore(file, pass); assertEquals(l2.publicKey, back.publicKey); assertContentEquals(l2.nostrSecret, back.nostrSecret)
        assertTrue(back.counter.current >= l2.counter.current)
        // wrapped blobs from one wrapper can't be read by another (keystore key is per device)
        try { IdentityRepository(dir, SoftWrapper()).load(); fail("other device key must not unwrap") } catch (e: Exception) {}
    }

    @Test fun contacts_trust_and_key_move() {
        val repo = IdentityRepository(dir, SoftWrapper()); val now = System.currentTimeMillis() / 1000
        val ana = IdentityKeyPair.generate()
        assertEquals(Tofu.Observation.FIRST_USE, repo.observeKey("Ana", ana.publicKey))
        assertEquals(Tofu.Observation.SAME_KEY, repo.observeKey("Ana", ana.publicKey))
        assertFalse(repo.contacts().single().trust.keyChanged)
        val evil = IdentityKeyPair.generate().publicKey
        assertEquals(Tofu.Observation.KEY_CHANGED, repo.observeKey("Ana", evil))
        assertTrue(repo.contacts().single().trust.keyChanged)
        val accepted = repo.acceptNewKey("Ana")!!; assertEquals(evil, accepted.trust.key); assertFalse(accepted.trust.keyChanged)
        repo.markVerified("Ana", ana.publicKey, VerifyMethod.QR_IN_PERSON)
        assertTrue(repo.contacts().single().trust.verified); assertEquals(VerifyMethod.QR_IN_PERSON, repo.contacts().single().trust.method)
        val (_, move) = KeyMove.rotate(ana, SeqCounter(), now)
        val moved = TrustRules.applyMove(repo.contacts().single().trust, move, now + 1)
        repo.saveContact(IdentityRepository.Contact("Ana", moved, null))
        val c = repo.contacts().single(); assertFalse(c.trust.verified); assertTrue(c.trust.keyChanged); assertEquals(ana.publicKey, c.trust.rotatedFrom)
    }

    private fun containsSub(h: ByteArray, n: ByteArray) = (0..h.size - n.size).any { i -> n.indices.all { h[i + it] == n[it] } }
    private fun assertContentEquals(a: ByteArray, b: ByteArray) = assertArrayEquals(a, b)
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ComposeScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    class CountingAlert : AlertSignal { var n = 0; override fun fire() { n++ } }

    @Test fun badge_tap_to_explain_no_banner_when_fine() {
        val partial = BadgeEngine.evaluate(CallSecurityInputs(Transport.RELAY, true, null, true, false, false, millisSinceStart = 5000))
        rule.setContent { PcTheme { Column { SecurityBadge(partial, "Mike"); AnomalyBanner(partial, "Mike", {}, {}, {}) } } }
        rule.onNodeWithText("Partially secure").assertIsDisplayed()
        rule.onNodeWithTag("pc-anomaly-banner").assertDoesNotExist()
        rule.onNodeWithTag("pc-badge").performClick()
        rule.onNodeWithTag("pc-badge-sheet").assertExists()
        rule.onNodeWithTag("pc-badge-sentence").assertTextEquals(BadgeEngine.Copy.sentence(partial, "Mike"))
        assertEquals(1, rule.onAllNodesWithTag("pc-badge-sentence").fetchSemanticsNodes().size) // one plain sentence, no reason list
    }

    @Test fun call_preview_states_secure_without_manual_verification() {
        val a = CountingAlert()
        rule.setContent { PcTheme { CallPreviewScreen("Mike", verified = false, keyChanged = false, alert = a, onAcceptNewKey = {}, onBack = {}) } }
        rule.onNodeWithText("Partially secure").assertExists()
        rule.onNodeWithTag("pc-scn-2").performClick(); rule.mainClock.advanceTimeBy(2000); rule.waitForIdle()
        rule.onNodeWithText("Secure").assertExists(); rule.onNodeWithTag("pc-anomaly-banner").assertDoesNotExist()
        rule.onNodeWithTag("pc-scn-3").performClick(); rule.mainClock.advanceTimeBy(2000); rule.waitForIdle(); rule.onNodeWithText("Not secure").assertExists()
        rule.onNodeWithTag("pc-scn-0").performClick(); rule.mainClock.advanceTimeBy(2000); rule.waitForIdle(); rule.onNodeWithText("Checking…").assertExists()
        assertEquals(0, a.n)
        rule.onNodeWithTag("pc-check-line").assertDoesNotExist()
    }

    @Test fun key_change_red_banner_beep_and_buttons() {
        val a = CountingAlert(); var accepted = 0
        rule.setContent { PcTheme { CallPreviewScreen("Mike", verified = true, keyChanged = false, alert = a, onAcceptNewKey = { accepted++ }, onBack = {}) } }
        rule.onNodeWithTag("pc-scn-4").performClick(); rule.mainClock.advanceTimeBy(2000); rule.waitForIdle()
        rule.onNodeWithText("Warning").assertExists()
        rule.onNodeWithText(BadgeEngine.Copy.banner(Anomaly.KEY_CHANGED, "Mike")).assertExists()
        rule.onNodeWithTag("pc-end-call").assertExists(); rule.onNodeWithText("I know, they got a new phone").assertExists()
        assertEquals(1, a.n)
        rule.onNodeWithTag("pc-accept-key").performClick(); rule.waitForIdle()
        assertEquals(1, accepted); rule.onNodeWithTag("pc-anomaly-banner").assertDoesNotExist()
        rule.onNodeWithTag("pc-scn-5").performClick(); rule.mainClock.advanceTimeBy(2000); rule.waitForIdle()
        rule.onNodeWithText(BadgeEngine.Copy.banner(Anomaly.DOWNGRADE, "Mike")).assertExists(); assertEquals(2, a.n)
        rule.onNodeWithTag("pc-end-call").performClick(); rule.waitForIdle(); rule.onNodeWithTag("pc-call-status").assertTextEquals("Call ended")
    }

    @Test fun verify_in_person_qr_match_and_mismatch() {
        val repo = IdentityRepository(File(rule.activity.noBackupFilesDir, "v" + System.nanoTime()), SoftWrapper())
        val me = IdentityKeyPair.generate().publicKey; val them = IdentityKeyPair.generate().publicKey
        repo.observeKey("@mike", them)
        var done: PublicIdentity? = null
        rule.setContent { PcTheme { VerifyInPersonScreen(me, repo.contacts(), onVerified = { _, k -> done = k }, onBack = {}) } }
        rule.onNodeWithContentDescription("Your check code for @mike").assertExists()
        rule.onNodeWithTag("pc-scanned").performTextInput(SafetyCode.qrPayload(them, IdentityKeyPair.generate().publicKey))
        rule.onNodeWithTag("pc-mismatch").assertExists(); rule.onNodeWithTag("pc-mark-verified").assertDoesNotExist()
        rule.onNodeWithTag("pc-scanned").performTextClearance(); rule.onNodeWithTag("pc-scanned").performTextInput(SafetyCode.qrPayload(them, me))
        rule.onNodeWithTag("pc-match").assertExists(); rule.onNodeWithTag("pc-mark-verified").performScrollTo().performClick()
        assertEquals(them, done)
    }

    @Test fun username_screen_ascii_only_and_disclaimer() {
        var claimed: String? = null
        rule.setContent { PcTheme { UsernameScreen(null, onClaim = { claimed = it }, onBack = {}) } }
        rule.onNodeWithTag("pc-username-disclaimer").assertTextContains("doesn't prove who anyone is", substring = true)
        rule.onNodeWithTag("pc-username-input").performTextInput("zеn.357") // Cyrillic е
        rule.onNodeWithTag("pc-username-claim").assertIsNotEnabled()
        rule.onNodeWithTag("pc-username-input").performTextClearance(); rule.onNodeWithTag("pc-username-input").performTextInput("Zen.357")
        rule.onNodeWithTag("pc-username-claim").performClick(); assertEquals("Zen.357", claimed)
        assertEquals("zen.357", Username.normalize(claimed!!))
    }

    @Test fun username_lookup_result_contested_and_lookalikes() {
        val now = System.currentTimeMillis() / 1000; val a = IdentityKeyPair.generate(); val b = IdentityKeyPair.generate(); val c = IdentityKeyPair.generate()
        val r = UsernameResolver.resolve("zen.357", listOf(UsernameClaim.create(a, "zen.357", SeqCounter(), now - 9), UsernameClaim.create(b, "zen.357", SeqCounter(), now)), now,
            pinned = a.publicKey, lookalikeClaims = listOf(UsernameClaim.create(c, "zen_357", SeqCounter(), now)))
        rule.setContent { PcTheme { UsernameResultView(r) {} } }
        rule.onNodeWithTag("pc-contested").assertExists(); rule.onNodeWithTag("pc-pin-changed").assertDoesNotExist(); rule.onNodeWithTag("pc-lookalikes").assertTextContains("@zen_357", substring = true)
        assertEquals(2, rule.onAllNodesWithTag("pc-claimant").fetchSemanticsNodes().size)
    }

    @Test fun onboarding_username_only_then_card_without_hint() {
        val repo = IdentityRepository(File(rule.activity.noBackupFilesDir, "ui" + System.nanoTime()), SoftWrapper())
        alertFactory = { CountingAlert() }
        rule.setContent { PcTheme { PrivateNumberApp(repo) } }
        rule.onNodeWithTag("pc-create").assertIsNotEnabled()
        rule.onNodeWithTag("pc-username-input").performTextInput("zen.357")
        val t0 = System.nanoTime()
        rule.onNodeWithTag("pc-create").performClick()
        rule.waitUntil(60_000) { rule.onAllNodesWithTag("pc-username").fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithTag("pc-error").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithTag("pc-error").fetchSemanticsNodes().firstOrNull()?.let { fail("create failed: " + it.config.toString()) }
        assertTrue("setup must be well under 10 s", (System.nanoTime() - t0) / 1e9 < 10)
        val s = repo.load()!!
        rule.onNodeWithTag("pc-username").assertTextEquals("@zen.357")
        rule.onNodeWithTag("pc-hint").assertDoesNotExist()
        rule.onNodeWithText(NumberFormat.displayHint(s.hint), substring = true).assertDoesNotExist()
        rule.onNodeWithText(s.publicKey.fullNumber, substring = true).assertDoesNotExist()
        rule.onNodeWithTag("pc-backup-prompt").assertDoesNotExist() // backup offered later, not at signup
        // QR = invite (full key hidden underneath); scanning it gives the key + invite + username
        val p = pc.inbox.Invite.parse(decodeQr(Qr.matrix(repo.currentInvite(s).toText("zen.357"))))!!
        assertEquals(s.publicKey, p.first); assertTrue(p.second!!.valid(s.publicKey, System.currentTimeMillis() / 1000)); assertEquals("zen.357", p.third)
        rule.onNodeWithTag("pc-open-settings").performClick()
        listOf("pc-open-username", "pc-open-backup", "pc-open-verify", "pc-open-rotate").forEach { rule.onNodeWithTag(it).assertExists() }
    }

    @Test fun skip_username_and_backup_prompt_later() {
        var now = 1_800_000_000L
        val repo = IdentityRepository(File(rule.activity.noBackupFilesDir, "bp" + System.nanoTime()), SoftWrapper(), clock = { now })
        val s = repo.create()
        assertFalse(repo.showBackupPrompt(s, now))
        assertTrue(repo.showBackupPrompt(s, now + Time.DAY))
        repo.saveSettings(repo.settings().copy(backupPromptDismissedAt = now + Time.DAY)); assertFalse(repo.showBackupPrompt(s, now + 2 * Time.DAY))
        assertTrue(repo.showBackupPrompt(s, now + 9 * Time.DAY))
        repo.saveSettings(repo.settings().copy(backupDoneAt = now)); assertFalse(repo.showBackupPrompt(s, now + 99 * Time.DAY))
    }

    @Test fun request_inbox_accept_block_report() {
        val me = IdentityKeyPair.generate(); var now = 1_800_000_000L
        val ib = pc.inbox.RequestInbox(pc.inbox.PowParams(8192, 1, 2), me = me.publicKey, clock = { now })
        val a = IdentityKeyPair.generate(); val b = IdentityKeyPair.generate(); val c = IdentityKeyPair.generate()
        listOf(a to "Ana", b to "Spam Co", c to "Carl").forEach { (k, n) -> assertEquals(pc.inbox.RequestInbox.Outcome.ADDED,
            ib.receive(pc.inbox.ContactRequest.create(k, me.publicKey, ib.params, n, "hi", "addr", now)!!.first.encode()).outcome) }
        ib.setLiveness(c.publicKey, Liveness.INACTIVE)
        var tick by mutableStateOf(0)
        rule.setContent { PcTheme { key(tick) { RequestInboxScreen(ib.all(), ib.params, onAccept = { ib.accept(it); tick++ }, onBlock = { ib.block(it); tick++ },
            onReport = { ib.report(it, "t"); tick++ }, onBack = {}) } } }
        assertEquals(3, rule.onAllNodesWithTag("pc-request").fetchSemanticsNodes().size)
        rule.onNodeWithTag("pc-liveness-INACTIVE").assertTextEquals("Inactive number")
        rule.onAllNodesWithTag("pc-accept")[0].performClick(); rule.waitForIdle()
        rule.onAllNodesWithTag("pc-block")[0].performClick(); rule.waitForIdle()
        rule.onNodeWithTag("pc-report").performClick(); rule.onNodeWithTag("pc-report-confirm").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("pc-inbox-empty").assertExists()
        assertEquals(1, ib.all().count { it.state == pc.inbox.RequestInbox.State.ACCEPTED })
        assertEquals(1, ib.all().count { it.state == pc.inbox.RequestInbox.State.BLOCKED })
        assertEquals(1, ib.all().count { it.state == pc.inbox.RequestInbox.State.REPORTED })
        // blocked/reported senders are dropped silently next time
        val blockedSender = ib.all().first { it.state != pc.inbox.RequestInbox.State.ACCEPTED }.request
        assertEquals(pc.inbox.RequestInbox.Outcome.DROPPED_BLOCKED, ib.receive(blockedSender.encode()).outcome)
    }

    @Test fun liveness_chip_hidden_when_active() {
        rule.setContent { PcTheme { Column { LivenessChip(Liveness.ACTIVE); LivenessChip(null); LivenessChip(Liveness.RENEW_DUE) } } }
        rule.onNodeWithTag("pc-liveness-ACTIVE").assertDoesNotExist(); rule.onNodeWithText("Check-in overdue").assertExists()
    }

    @Test fun onion_call_badge_states_secure_fallback_downgrade() {
        val a = CountingAlert()
        val st = pc.voice.PrivateCallState()
        var inputs by mutableStateOf(st.inputs(false, 500))
        rule.setContent { PcTheme { PcCallSecurityOverlay(inputs, "Mike", a, onEndCall = {}, onAcceptNewKey = {}) } }
        rule.onNodeWithText("Checking…").assertExists()
        st.onionResult(1800); inputs = st.inputs(false, 4000); rule.waitForIdle()
        rule.onNodeWithText("Secure").assertExists(); rule.onNodeWithTag("pc-anomaly-banner").assertDoesNotExist(); assertEquals(0, a.n)
        rule.onNodeWithTag("pc-badge").performClick(); rule.onNodeWithTag("pc-badge-sentence").assertTextEquals("Private: encrypted end to end and routed through Tor.")
        val relay = WebRtcCallMapping.inputs(true, WebRtcCallMapping.Candidate.RELAY, WebRtcCallMapping.Candidate.RELAY, true, false, 9000)
        st.streamDropped("io"); st.reconnectResult(false); inputs = st.inputs(false, 9000, relay); rule.waitForIdle()
        rule.onNode(hasText(BadgeEngine.Copy.banner(Anomaly.DOWNGRADE, "Mike")) and hasAnyAncestor(hasTestTag("pc-anomaly-banner"))).assertExists(); assertEquals(1, a.n)
        val fb = pc.voice.PrivateCallState(); fb.onionResult(null)
        assertTrue(BadgeEngine.Copy.sentence(BadgeEngine.evaluate(fb.inputs(false, 6000, relay)), "Mike").contains("Tor couldn't connect"))
    }

    @Test fun real_call_overlay_red_banner_alert_and_buttons() {
        val a = CountingAlert(); var ended = 0; var accepted = 0
        var keyChanged by mutableStateOf<Boolean?>(false)
        rule.setContent { PcTheme { PcCallSecurityOverlay(WebRtcCallMapping.inputs(true, WebRtcCallMapping.Candidate.RELAY, WebRtcCallMapping.Candidate.RELAY, true, keyChanged, 6000)
            .copy(onionFellBack = true), "Mike", a, onEndCall = { ended++ }, onAcceptNewKey = { accepted++; keyChanged = false }) } }
        rule.onNodeWithText("Partially secure").assertExists(); rule.onNodeWithTag("pc-anomaly-banner").assertDoesNotExist(); assertEquals(0, a.n)
        rule.onNodeWithTag("pc-badge").performClick()
        rule.onNodeWithTag("pc-badge-sentence").assertTextContains("Tor couldn't connect", substring = true)
        keyChanged = true; rule.waitForIdle()
        rule.onNode(hasText(BadgeEngine.Copy.banner(Anomaly.KEY_CHANGED, "Mike")) and hasAnyAncestor(hasTestTag("pc-anomaly-banner"))).assertExists(); assertEquals(1, a.n)
        rule.onNodeWithTag("pc-end-call").performClick(); assertEquals(1, ended)
        rule.onNodeWithTag("pc-accept-key").performClick(); rule.waitForIdle()
        assertEquals(1, accepted); rule.onNodeWithTag("pc-anomaly-banner").assertDoesNotExist()
    }

    private fun decodeQr(m: com.google.zxing.common.BitMatrix, k: Int = 4): String {
        val w = m.width * k; val h = m.height * k
        val px = IntArray(w * h) { i -> if (m[(i % w) / k, (i / w) / k]) 0xFF000000.toInt() else -1 }
        return com.google.zxing.qrcode.QRCodeReader().decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(
            com.google.zxing.RGBLuminanceSource(w, h, px))), mapOf(com.google.zxing.DecodeHintType.PURE_BARCODE to true)).text
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class GlueAndWorkerTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun webrtc_mapping_and_onion_first_policy() {
        val m = WebRtcCallMapping
        assertEquals(Transport.RELAY, m.inputs(true, WebRtcCallMapping.Candidate.RELAY, WebRtcCallMapping.Candidate.RELAY, true, false, 5000).transport)
        assertEquals(Transport.DIRECT, m.inputs(true, WebRtcCallMapping.Candidate.HOST, WebRtcCallMapping.Candidate.SRFLX, true, false, 5000).transport)
        assertNull(m.inputs(false, null, null, false, null, 0).transport)
        assertEquals(setOf(Anomaly.DOWNGRADE), m.inputs(true, WebRtcCallMapping.Candidate.HOST, WebRtcCallMapping.Candidate.HOST, true, false, 5000, startedRelayOnly = true).anomalies)
        val d = CallPathPolicy.choose(onionAvailable = false, onionConnectMs = null); assertTrue(d.fellBack)
        assertFalse(CallPathPolicy.choose(onionAvailable = true, onionConnectMs = 1500).fellBack)
        assertTrue(CallPathPolicy.choose(onionAvailable = true, onionConnectMs = CallPathPolicy.ONION_TIMEOUT_MS + 1).fellBack)
    }

    @Test fun code_pin_store_tofu() {
        val st = CodePinStore(File(ctx.filesDir, "pins" + System.nanoTime()))
        assertEquals(CodePinStore.Observation.FIRST_USE, st.observe("0:7", "12345 67890"))
        assertEquals(CodePinStore.Observation.SAME, st.observe("0:7", "1234567890"))
        assertEquals(CodePinStore.Observation.CHANGED, st.observe("0:7", "99999 67890"))
        st.accept("0:7", "99999 67890"); assertEquals(CodePinStore.Observation.SAME, st.observe("0:7", "9999967890"))
    }

    @Test fun qr_decoder_reads_camera_luma_plane() {
        val text = pc.inbox.Invite.create(IdentityKeyPair.generate(), 1_800_000_000L).toText("ana")
        val m = Qr.matrix(text); val k = 6; val pad = 40; val w = m.width * k + 2 * pad; val h = m.height * k + 2 * pad; val stride = w + 16
        val y = ByteArray(stride * h) { 0xF0.toByte() }
        for (yy in 0 until m.height * k) for (xx in 0 until m.width * k) if (m[xx / k, yy / k]) y[(yy + pad) * stride + xx + pad] = 0x10
        assertEquals(text, QrDecoder.decode(y, w, h, stride))
        assertNull(QrDecoder.decode(ByteArray(w * h) { 0x80.toByte() }, w, h))
    }

    @Test fun heartbeat_worker_skips_without_relays_and_publishes_with_them() = kotlinx.coroutines.runBlocking {
        val repo = IdentityRepository(File(ctx.noBackupFilesDir, "hb" + System.nanoTime()), SoftWrapper()); repo.create()
        HeartbeatWorker.repoFactory = { repo }
        val sent = mutableListOf<String>(); HeartbeatWorker.publisher = { url, _, ev -> sent += url; ev.isNotEmpty() }
        val w = androidx.work.testing.TestListenableWorkerBuilder<HeartbeatWorker>(ctx).build()
        assertEquals("skipped: no relays configured", w.doWork().outputData.getString("status")); assertTrue(sent.isEmpty())
        repo.saveSettings(repo.settings().copy(relays = listOf("ws://127.0.0.1:4747/"), contactAddress = "simplex:/contact#test"))
        assertTrue(w.doWork().outputData.getString("status")!!.startsWith("ok: 1/1"))
        assertEquals(listOf("ws://127.0.0.1:4747/"), sent)
        assertEquals("not-due", w.doWork().outputData.getString("status")); assertEquals(1, sent.size)
    }
}

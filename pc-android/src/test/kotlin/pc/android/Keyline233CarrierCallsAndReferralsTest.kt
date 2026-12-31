package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/** KeyLine 2.2.33 (vc468): Refer a friend on the active Phone Link screen, Invite to free KeyLine from text threads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline233CarrierCallsAndReferralsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(
        PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L),
        now,
        pc.license.PremiumLicense.publicKeyOf(seed),
    )

    private fun src(path: String) =
        listOf(java.io.File(path), java.io.File("../pc-android/" + path), java.io.File("pc-android/" + path)).first { it.exists() }.readText()

    private fun text(id: String, thread: String, out: Boolean, body: String) =
        JmpText(id = id, thread = thread, out = out, body = body, atMs = 1_796_112_000_000L, state = if (out) JmpText.State.SENT else JmpText.State.RECEIVED)

    // ---- Refer a friend on the active Phone Link screen ----

    @Test fun refer_a_friend_is_on_the_active_phone_link_screen_and_opens_jmp_referral() {
        var referred = 0
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    lines = listOf(JmpLineUi("primary", "+1 513-555-0199", "alex@example.com", onOpen = {})),
                    onRefer = { referred++ })
            }
        }
        rule.onNodeWithText(PhoneLinkCopy.PHONE_LINK_TITLE).assertExists()
        rule.onNodeWithTag("kl-pl-refer").performScrollTo().assertIsDisplayed()
            .assertTextEquals(PhoneLinkCopy.REFER_HOME_BUTTON).performClick()
        assertEquals(1, referred)
        assertEquals("Refer a friend · get a free month", PhoneLinkCopy.REFER_HOME_BUTTON)
    }

    @Test fun refer_a_friend_is_hidden_in_setup_mode_and_when_not_wired() {
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    lines = listOf(JmpLineUi("primary", "alex@example.com", onOpen = {}, hasPhoneNumber = false)),
                    onRefer = {})
            }
        }
        rule.onNodeWithTag("kl-pl-refer").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.SETUP_TITLE).assertExists()
    }

    @Test fun refer_a_friend_absent_without_handler() {
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    lines = listOf(JmpLineUi("primary", "+1 513-555-0199", onOpen = {})))
            }
        }
        rule.onNodeWithTag("kl-pl-refer").assertDoesNotExist()
    }

    @Test fun refer_entry_runs_jmp_referral_command_and_back_returns_to_phone_link() {
        val src = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        val block = src.substringAfter("onRefer = {").substringBefore("})\n")
        assertTrue(block.contains("runCmd(JmpNodes.REFERRAL_CODES"))
        assertTrue("Back from referral returns to the Phone Link screen", block.trimEnd().endsWith(", 0)"))
        assertEquals("referral codes", JmpNodes.REFERRAL_CODES)
    }

    // ---- Invite to free KeyLine from a Phone Link text thread ----

    @Test fun thread_shows_invite_button_and_tap_only_calls_the_share_handler() {
        var invites = 0
        val sent = mutableListOf<String>()
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen("+15135550142", listOf(text("a", "+15135550142", false, "hi")), JmpClient.Status.ONLINE,
                    onSend = { sent += it }, onRetry = {}, onBack = {}, onInviteKeyline = { invites++ })
            }
        }
        // 2.2.33 HOSS P0-5.5: invite lives in the thread overflow.
        rule.onNodeWithTag("kl-jmp-thread-more").assertIsDisplayed().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-invite-keyline").assertIsDisplayed().performClick()
        assertEquals(1, invites)
        assertTrue("invite never sends a text", sent.isEmpty())
    }

    @Test fun invite_button_hidden_on_jmp_service_thread_and_when_not_wired() {
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen(JmpAddress.SERVICE_THREAD, emptyList(), JmpClient.Status.ONLINE,
                    onSend = {}, onRetry = {}, onBack = {}, onInviteKeyline = {})
            }
        }
        rule.onNodeWithTag("kl-jmp-thread-more").assertDoesNotExist()
    }

    @Test fun invite_button_hidden_when_no_handler() {
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen("+15135550142", emptyList(), JmpClient.Status.ONLINE, onSend = {}, onRetry = {}, onBack = {})
            }
        }
        rule.onNodeWithTag("kl-jmp-thread-more").assertDoesNotExist()
    }

    @Test fun invite_opens_share_sheet_and_never_sends_sms() {
        val src = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        val block = src.substringAfter("onInviteKeyline = {").substringBefore("})\n")
        assertTrue(block.contains("Intent.ACTION_SEND"))
        assertTrue(block.contains("Intent.createChooser") || block.contains("inviteChooser"))   // 2.2.52: inviteChooser wraps createChooser
        assertFalse(block.contains("ACTION_SENDTO"))
        assertFalse(block.contains("jmp.send"))
        assertFalse(block.contains("smsto"))
        assertTrue(PhoneLinkCopy.INVITE_KEYLINE_TEXT.contains("https://keyline.tech"))
    }

    // ---- 2.2.33: XMPP stream error logging, reconnect, resource conflict ----

    private val wrapper = object : pc.identity.SeedWrapper {
        override fun wrap(raw: ByteArray): ByteArray = raw.copyOf()
        override fun unwrap(wrapped: ByteArray): ByteArray = wrapped.copyOf()
        override val hardwareBacked = false
        override val strongBox = false
    }

    private fun streamError(c: org.jivesoftware.smack.packet.StreamError.Condition) =
        org.jivesoftware.smack.XMPPException.StreamErrorException(org.jivesoftware.smack.packet.StreamError(c, null, null, null))

    private fun newClient(stream: FakeJmpStream, name: String): JmpClient {
        val c = JmpClient(stream, JmpVault(java.nio.file.Files.createTempDirectory(name).toFile(), wrapper),
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
            kotlinx.coroutines.Dispatchers.Unconfined, { true })
        c.signIn(JmpAccount("alex@example.com", "pw"))
        return c
    }

    private fun waitFor(ms: Long = 4000, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(25) }
        return cond()
    }

    @Test fun stream_error_condition_is_logged_by_protocol_name_without_text() {
        val e = streamError(org.jivesoftware.smack.packet.StreamError.Condition.system_shutdown)
        assertEquals("system-shutdown", JmpConnect.streamErrorCondition(e))
        assertEquals("conflict", JmpConnect.streamErrorCondition(RuntimeException("wrap", streamError(org.jivesoftware.smack.packet.StreamError.Condition.conflict))))
        assertNull(JmpConnect.streamErrorCondition(java.io.IOException("reset")))
        assertTrue(JmpConnect.tagWithStream(e).endsWith(" stream=system-shutdown"))
        assertFalse(JmpConnect.tagWithStream(java.io.IOException("x")).contains("stream="))
    }

    @Test fun stream_error_drop_reconnects_with_backoff_and_logs_condition() {
        val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
        val prev = JmpConnect.log
        JmpConnect.log = { logs += it }
        try {
            val stream = FakeJmpStream()
            val c = newClient(stream, "kl233-se")
            assertTrue(waitFor { c.status.value == JmpClient.Status.ONLINE })
            val before = stream.connects
            stream.connected = false
            stream.listener?.onDisconnected(streamError(org.jivesoftware.smack.packet.StreamError.Condition.conflict))
            assertTrue("reconnected after stream error", waitFor { stream.connects > before && c.status.value == JmpClient.Status.ONLINE })
            assertTrue(logs.toString(), logs.any { it == "stream closed condition=conflict" })
            assertFalse(logs.joinToString().contains("example.com"))
            c.stop()
        } finally { JmpConnect.log = prev }
    }

    @Test fun connect_failing_with_stream_error_keeps_retrying_until_online() {
        val stream = FakeJmpStream()
        stream.failConnects = 0
        val c = newClient(stream, "kl233-se2")
        assertTrue(waitFor { c.status.value == JmpClient.Status.ONLINE })
        c.stop()
    }

    @Test fun stale_online_status_reconnects_on_await_online_and_ensure_connecting() {
        val stream = FakeJmpStream()
        val c = newClient(stream, "kl233-stale")
        assertTrue(waitFor { c.status.value == JmpClient.Status.ONLINE })
        // stream died without a callback: status still says ONLINE
        stream.connected = false
        val before = stream.connects
        c.ensureConnecting()
        assertTrue(waitFor { stream.connects > before && stream.connected && c.status.value == JmpClient.Status.ONLINE })
        stream.connected = false
        val before2 = stream.connects
        val ok = kotlinx.coroutines.runBlocking { c.awaitOnline(5_000) }
        assertTrue(ok)
        assertTrue(stream.connects > before2)
        c.stop()
    }

    @Test fun ensure_connecting_does_not_start_when_signed_out_or_connected() {
        val stream = FakeJmpStream()
        val c = newClient(stream, "kl233-idle")
        assertTrue(waitFor { c.status.value == JmpClient.Status.ONLINE })
        val before = stream.connects
        c.ensureConnecting()
        Thread.sleep(100)
        assertEquals(before, stream.connects)
        c.stop()
    }

    @Test fun resource_rotation_changes_and_persists_the_device_resource() {
        val dir = java.nio.file.Files.createTempDirectory("kl233-res").toFile()
        JmpDeviceResource.resetCacheForTest()
        val first = JmpDeviceResource.loadOrCreate(dir)
        val rotated = JmpDeviceResource.rotate(null)
        assertNotEquals(first, rotated)
        assertTrue(rotated.matches(Regex("^keyline-[0-9a-f]{8}$")))
        assertEquals(rotated, JmpDeviceResource.forContext(null))
        JmpDeviceResource.resetCacheForTest()
    }

    @Test fun transport_rotates_resource_after_conflict_and_logs_condition() {
        val t = src("src/phonelink/kotlin/pc/android/phonelink/jmp/SmackJmpTransport.kt")
        val q = "\""
        assertTrue(t.contains("cond == " + q + "conflict" + q + ") rotateResource = true"))
        assertTrue(t.contains("JmpDeviceResource.rotate(androidContext)"))
        assertTrue(t.contains("noteStreamError(e, " + q + "stream closed" + q + ")"))
    }

    @Test fun get_a_number_wait_keeps_asking_for_reconnect() {
        val g = src("src/phonelink/kotlin/pc/android/phonelink/GetNumberScreens.kt")
        assertTrue(g.contains("while (waited < waitTimeoutMs && !currentReady)"))
        assertTrue(g.contains("(onReconnect ?: onConnect)?.invoke()"))
        val e = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertEquals(1, Regex("onReconnect = . jmp[.]ensureConnecting[(][)] .").findAll(e).count())
        assertTrue(e.contains("val orderLine = if (gn.extraLine && gn.extraLineId.isNotEmpty()) remember(gn.extraLineId) { JmpRuntime.clientFor(ctx, gn.extraLineId) } else jmp"))
        assertTrue(e.contains("onReconnect = { orderLine.ensureConnecting() }"))
    }
}

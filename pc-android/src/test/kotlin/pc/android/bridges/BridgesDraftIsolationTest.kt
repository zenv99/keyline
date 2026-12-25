package pc.android.bridges

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesRoute
import pc.android.bridges.ui.KeylineBridgeInvite
import pc.android.bridgesentry.BridgeInviteLink
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import pc.bridge.api.LinkedDeviceConnector
import java.nio.file.Files

/** Text or an invite in one bridged chat must never show in, or be sent to, another chat. Made-up contacts only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BridgesDraftIsolationTest {

    private val link = "https://keyline.tech/c#F/aHR0cHM6Ly9leGFtcGxlLmludmFsaWQvYSNtYWRlLXVwLWFkZHJlc3M"
    private val invite = KeylineBridgeInvite.text(link)

    private class Fake(override val kind: BridgeKind) : BridgeConnector {
        override val state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Connected("ok"))
        private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 16)
        override val events: Flow<BridgeEvent> = _events
        val sent = mutableListOf<Pair<String, String>>()
        var failSends = false
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("ok")
        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok(Unit)
        override suspend fun disconnect() {}
        override suspend fun listChats(limit: Int) = BridgeResult.Ok(emptyList<BridgeChat>())
        override suspend fun listMessages(chatId: String, limit: Int) = BridgeResult.Ok(emptyList<BridgeMessage>())
        override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> {
            gate?.await()
            sent += chatId to text
            return if (failSends) BridgeResult.Err(BridgeError.NetworkUnavailable("Not sent."))
            else BridgeResult.Ok(BridgeMessage("sent-" + sent.size, chatId, "acc", kind, "You", text, 200L, true))
        }
    }

    private class FakeLinked(inner: Fake) : LinkedDeviceConnector, BridgeConnector by inner {
        override suspend fun startQrPairing(account: BridgeAccount, socksProxy: Pair<String, Int>?) = BridgeResult.Ok(Unit)
        override suspend fun requestPairingCode(account: BridgeAccount, phoneNumber: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("")
        override suspend fun reconnect() = BridgeResult.Ok(Unit)
    }

    private inner class Rig(val scope: TestScope, provider: suspend () -> BridgeInviteLink = { BridgeInviteLink(link) }) {
        val dir = Files.createTempDirectory("kl-draft-test").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val im = Fake(BridgeKind.IMESSAGE_BLUEBUBBLES)
        val wa = Fake(BridgeKind.WHATSAPP)
        val sig = Fake(BridgeKind.SIGNAL)
        val ctrl = BridgesController(
            store = store, blueBubbles = im, whatsapp = FakeLinked(wa), signal = FakeLinked(sig),
            scope = scope, inviteLinkProvider = provider,
        )

        fun start() {
            store.saveAccount(BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "linked", true), secret = "")
            store.saveAccount(BridgeAccount("signal-primary", BridgeKind.SIGNAL, "Signal", "linked", false), secret = "")
            store.saveAccount(BridgeAccount(BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID, BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "mac", false), secret = "")
            ctrl.loadSaved()
            scope.advanceUntilIdle()
        }

        fun card(kind: BridgeKind) {
            while (ctrl.ui.value.route != BridgesRoute.Hub && ctrl.ui.value.route != BridgesRoute.ChatList) ctrl.navigateBack()
            if (ctrl.ui.value.route == BridgesRoute.ChatList) ctrl.navigateBack()
            when (kind) {
                BridgeKind.WHATSAPP -> ctrl.openWhatsAppCard()
                BridgeKind.SIGNAL -> ctrl.openSignalCard()
                else -> ctrl.openBlueBubblesCard()
            }
        }

        fun go(kind: BridgeKind, chatId: String) {
            if (ctrl.ui.value.activeKind != kind || ctrl.ui.value.route !is BridgesRoute.Conversation && ctrl.ui.value.route != BridgesRoute.ChatList) card(kind)
            if (ctrl.ui.value.route is BridgesRoute.Conversation) ctrl.navigateBack()
            ctrl.openChat(chatId)
            scope.advanceUntilIdle()
            check(ctrl.ui.value.route == BridgesRoute.Conversation(chatId) && ctrl.ui.value.activeKind == kind) {
                "not in " + kind + " " + chatId + ": " + ctrl.ui.value.route
            }
        }

        val box get() = ctrl.ui.value.composerText
        fun sends() = im.sent + wa.sent + sig.sent
    }

    private fun rig(scope: TestScope, provider: suspend () -> BridgeInviteLink = { BridgeInviteLink(link) }) =
        Rig(scope, provider).also { it.start() }
    private fun scope(t: kotlinx.coroutines.test.TestCoroutineScheduler) = TestScope(StandardTestDispatcher(t))

    @Test
    fun textTypedInOneChatIsAbsentInAnotherAndBackAgainInTheFirst() = runTest {
        val r = rig(scope(testScheduler))
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.go(BridgeKind.WHATSAPP, "wa-sam")
        assertEquals("", r.box)
        r.ctrl.onComposerChanged("For Sam")
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        assertEquals("For Alex", r.box)
        r.go(BridgeKind.WHATSAPP, "wa-sam")
        assertEquals("For Sam", r.box)
        // Another network: nothing carries over, and each chat still has its own text.
        r.go(BridgeKind.SIGNAL, "sig-sam")
        assertEquals("", r.box)
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-sam")
        assertEquals("", r.box)
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        assertEquals("For Alex", r.box)
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        assertEquals(listOf("wa-alex" to "For Alex"), r.sends())
    }

    @Test
    fun sendInAnotherChatNeverSendsTheFirstChatsText() = runTest {
        val r = rig(scope(testScheduler))
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-sam")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        assertEquals(0, r.sends().size)
    }

    @Test
    fun inviteFinishingAfterAChatSwitchLandsInTheFirstChatOnly() = runTest {
        val gate = CompletableDeferred<Unit>()
        val r = rig(scope(testScheduler)) { gate.await(); BridgeInviteLink(link, autoAcceptOn = true, madePermanentLink = true) }
        r.go(BridgeKind.SIGNAL, "sig-alex")
        r.ctrl.onComposerChanged("Hi Alex")
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertTrue(r.ctrl.ui.value.inviteMaking)
        r.go(BridgeKind.SIGNAL, "sig-sam")
        assertFalse("making shows only where Invite was tapped", r.ctrl.ui.value.inviteMaking)
        gate.complete(Unit)
        r.scope.advanceUntilIdle()
        assertEquals("", r.box)
        assertFalse(r.ctrl.ui.value.inviteMadeNote)
        assertFalse(r.ctrl.ui.value.inviteAutoAcceptNote)
        r.ctrl.onComposerChanged("Hi Sam")
        r.go(BridgeKind.SIGNAL, "sig-alex")
        assertEquals("Hi Alex\n" + invite, r.box)
        assertTrue(r.ctrl.ui.value.inviteMadeNote)
        assertTrue(r.ctrl.ui.value.inviteAutoAcceptNote)
        r.go(BridgeKind.SIGNAL, "sig-sam")
        assertEquals("Hi Sam", r.box)
        assertEquals(0, r.sends().size)
    }

    @Test
    fun failedSendAfterASwitchRestoresToTheChatItCameFromOnly() = runTest {
        val r = rig(scope(testScheduler))
        r.wa.failSends = true
        r.wa.gate = CompletableDeferred()
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.go(BridgeKind.WHATSAPP, "wa-sam")
        r.ctrl.onComposerChanged("For Sam")
        r.wa.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        assertEquals("For Sam", r.box)
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        assertEquals("For Alex", r.box)
    }

    @Test
    fun failedSendNeverOverwritesNewerTextInTheSameChat() = runTest {
        val r = rig(scope(testScheduler))
        r.im.failSends = true
        r.im.gate = CompletableDeferred()
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-alex")
        r.ctrl.onComposerChanged("First try")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-sam")
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-alex")
        r.ctrl.onComposerChanged("Newer text")
        r.im.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        assertEquals("Newer text", r.box)
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-sam")
        assertEquals("", r.box)
    }

    @Test
    fun failedSendInTheSameChatStillPutsTheTextBack() = runTest {
        val r = rig(scope(testScheduler))
        r.sig.failSends = true
        r.go(BridgeKind.SIGNAL, "sig-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        assertEquals("For Alex", r.box)
    }

    @Test
    fun sameChatIdOnTwoNetworksStaysSeparate() = runTest {
        val r = rig(scope(testScheduler))
        r.go(BridgeKind.WHATSAPP, "same-id")
        r.ctrl.onComposerChanged("WhatsApp text")
        r.go(BridgeKind.SIGNAL, "same-id")
        assertEquals("", r.box)
        r.ctrl.onComposerChanged("Signal text")
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "same-id")
        assertEquals("", r.box)
        r.go(BridgeKind.WHATSAPP, "same-id")
        assertEquals("WhatsApp text", r.box)
        r.go(BridgeKind.SIGNAL, "same-id")
        assertEquals("Signal text", r.box)
    }

    @Test
    fun inviteNotesShowOnlyInTheChatWhereInviteWasTapped() = runTest {
        val r = rig(scope(testScheduler)) { BridgeInviteLink(link, autoAcceptOn = true, madePermanentLink = true) }
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertTrue(r.ctrl.ui.value.inviteMadeNote)
        assertTrue(r.ctrl.ui.value.inviteAutoAcceptNote)
        r.go(BridgeKind.WHATSAPP, "wa-sam")
        assertFalse(r.ctrl.ui.value.inviteMadeNote)
        assertFalse(r.ctrl.ui.value.inviteAutoAcceptNote)
        assertEquals("", r.box)
        r.ctrl.navigateBack()
        assertFalse(r.ctrl.ui.value.inviteMadeNote)
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        assertTrue(r.ctrl.ui.value.inviteMadeNote)
        assertTrue(r.ctrl.ui.value.inviteAutoAcceptNote)
        assertEquals(invite, r.box)
    }

    @Test
    fun unlinkingAnAccountDropsItsDraftsOnly() = runTest {
        val r = rig(scope(testScheduler))
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.go(BridgeKind.SIGNAL, "sig-alex")
        r.ctrl.onComposerChanged("Signal Alex")
        r.ctrl.navigateBack()
        r.ctrl.unlinkWhatsApp()
        r.scope.advanceUntilIdle()
        r.store.saveAccount(BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "linked", true), secret = "")
        r.ctrl.loadSaved()
        r.scope.advanceUntilIdle()
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        assertEquals("", r.box)
        r.go(BridgeKind.SIGNAL, "sig-alex")
        assertEquals("Signal Alex", r.box)
    }

    @Test
    fun failedSendAfterLeavingKeepsItsErrorForThatChatOnly() = runTest {
        val r = rig(scope(testScheduler))
        r.wa.failSends = true
        r.wa.gate = CompletableDeferred()
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.go(BridgeKind.WHATSAPP, "wa-sam")
        r.wa.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        // Same chat id on another network does not get the error.
        r.go(BridgeKind.SIGNAL, "wa-alex")
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        assertEquals("For Alex", r.box)
        assertEquals("Not sent.", r.ctrl.ui.value.errorMessage)
        // Still shown after leaving and coming back, until the user sends again there.
        r.ctrl.navigateBack()
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.ctrl.openChat("wa-alex")
        r.scope.advanceUntilIdle()
        assertEquals("Not sent.", r.ctrl.ui.value.errorMessage)
        r.go(BridgeKind.WHATSAPP, "wa-sam")
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        r.wa.failSends = false
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.go(BridgeKind.WHATSAPP, "wa-sam")
        r.go(BridgeKind.WHATSAPP, "wa-alex")
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        assertEquals(listOf("wa-alex" to "For Alex", "wa-alex" to "For Alex"), r.sends())
    }

    @Test
    fun keptSendErrorClearsWhenThatAccountIsUnlinked() = runTest {
        val r = rig(scope(testScheduler))
        r.im.failSends = true
        r.im.gate = CompletableDeferred()
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.ctrl.navigateBack()
        r.im.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        r.ctrl.disconnectBlueBubbles()
        r.scope.advanceUntilIdle()
        r.store.saveAccount(BridgeAccount(BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID, BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "mac", false), secret = "")
        r.ctrl.loadSaved()
        r.scope.advanceUntilIdle()
        r.go(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-alex")
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        assertEquals("", r.box)
    }
}

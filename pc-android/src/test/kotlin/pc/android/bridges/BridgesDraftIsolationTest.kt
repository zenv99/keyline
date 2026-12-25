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
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.bluebubbles.BlueBubblesHttpClient
import pc.android.bridges.bluebubbles.BlueBubblesHttpResponse
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesRoute
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import java.nio.file.Files

/** Unsent text in one iMessage chat must never show in, or be sent to, another chat. Made-up contacts and 555-01xx numbers only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BridgesDraftIsolationTest {

    private val accId = BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID

    private inner class Fake : BridgeConnector {
        override val kind = BridgeKind.IMESSAGE_BLUEBUBBLES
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
            return if (failSends) BridgeResult.Err(BridgeError.NetworkUnavailable("No reply from your Mac. Check it before you send again."))
            else BridgeResult.Ok(BridgeMessage("sent-" + sent.size, chatId, accId, kind, "You", text, 200L, true))
        }
    }

    private inner class Rig(val scope: TestScope) {
        val dir = Files.createTempDirectory("kl-draft-test").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 5 }))
        val fake = Fake()
        val ctrl = BridgesController(store = store, blueBubbles = fake, scope = scope)

        fun start() {
            store.saveAccount(BridgeAccount(accId, BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "https://mac.example.invalid", false), secret = "")
            ctrl.loadSaved()
            scope.advanceUntilIdle()
            ctrl.openBlueBubblesCard()
        }

        fun go(chatId: String) {
            if (ctrl.ui.value.route is BridgesRoute.Conversation) ctrl.navigateBack()
            ctrl.openChat(chatId)
            scope.advanceUntilIdle()
            check(ctrl.ui.value.route == BridgesRoute.Conversation(chatId)) { "not in " + chatId }
        }

        val box get() = ctrl.ui.value.composerText
    }

    private fun rig(scope: TestScope) = Rig(scope).also { it.start() }
    private fun scope(t: kotlinx.coroutines.test.TestCoroutineScheduler) = TestScope(StandardTestDispatcher(t))

    @Test
    fun textTypedInOneChatIsAbsentInAnotherAndBackAgainInTheFirst() = runTest {
        val r = rig(scope(testScheduler))
        r.go("im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.go("im-sam")
        assertEquals("", r.box)
        r.ctrl.onComposerChanged("For Sam")
        r.go("im-alex")
        assertEquals("For Alex", r.box)
        r.go("im-sam")
        assertEquals("For Sam", r.box)
        // Leaving to the chat list and coming back keeps each chat's own text.
        r.ctrl.navigateBack()
        r.ctrl.openChat("im-alex")
        r.scope.advanceUntilIdle()
        assertEquals("For Alex", r.box)
        assertEquals(0, r.fake.sent.size)
    }

    @Test
    fun sendInAnotherChatNeverSendsTheFirstChatsText() = runTest {
        val r = rig(scope(testScheduler))
        r.go("im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.go("im-sam")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        assertEquals(0, r.fake.sent.size)
    }

    @Test
    fun failedSendAfterASwitchRestoresToTheChatItCameFromOnly() = runTest {
        val r = rig(scope(testScheduler))
        r.fake.failSends = true
        r.fake.gate = CompletableDeferred()
        r.go("im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.go("im-sam")
        r.ctrl.onComposerChanged("For Sam")
        r.fake.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        assertEquals("For Sam", r.box)
        r.go("im-alex")
        assertEquals("For Alex", r.box)
    }

    @Test
    fun failedSendNeverOverwritesNewerTextInTheSameChat() = runTest {
        val r = rig(scope(testScheduler))
        r.fake.failSends = true
        r.fake.gate = CompletableDeferred()
        r.go("im-alex")
        r.ctrl.onComposerChanged("First try")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.go("im-sam")
        r.go("im-alex")
        r.ctrl.onComposerChanged("Newer text")
        r.fake.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        assertEquals("Newer text", r.box)
        r.go("im-sam")
        assertEquals("", r.box)
    }

    @Test
    fun failedSendInTheSameChatStillPutsTheTextBack() = runTest {
        val r = rig(scope(testScheduler))
        r.fake.failSends = true
        r.go("im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        assertEquals("For Alex", r.box)
        assertEquals("No reply from your Mac. Check it before you send again.", r.ctrl.ui.value.errorMessage)
    }

    @Test
    fun disconnectingDropsTheDrafts() = runTest {
        val r = rig(scope(testScheduler))
        r.go("im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.navigateBack()
        r.ctrl.disconnectBlueBubbles()
        r.scope.advanceUntilIdle()
        r.store.saveAccount(BridgeAccount(accId, BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "https://mac.example.invalid", false), secret = "")
        r.ctrl.loadSaved()
        r.scope.advanceUntilIdle()
        r.ctrl.openBlueBubblesCard()
        r.go("im-alex")
        assertEquals("", r.box)
    }

    private class NewChatHttp : BlueBubblesHttpClient {
        val gate = CompletableDeferred<Unit>()
        val posts = mutableListOf<String>()
        override suspend fun get(baseUrl: String, path: String, password: String, query: Map<String, String>, socksProxy: Pair<String, Int>?): BlueBubblesHttpResponse =
            if (path.endsWith("/message")) BlueBubblesHttpResponse(404, """{"status":404}""")
            else BlueBubblesHttpResponse(200, """{"status":200,"data":"pong"}""")
        override suspend fun post(baseUrl: String, path: String, password: String, jsonBody: String, socksProxy: Pair<String, Int>?): BlueBubblesHttpResponse {
            posts += path
            return when (path) {
                "/api/v1/chat/new" -> { gate.await(); throw java.io.InterruptedIOException("timeout") }
                "/api/v1/chat/query" -> BlueBubblesHttpResponse(200, """{"status":200,"data":[]}""")
                "/api/v1/message/text" -> BlueBubblesHttpResponse(200, """{"status":200,"data":{"guid":"m-next","dateCreated":5000}}""")
                else -> BlueBubblesHttpResponse(404, "")
            }
        }
    }

    @Test
    fun newChatNoReplyAfterASwitchPutsTheTextBackInTheNewChatOnly() = runTest {
        val scope = scope(testScheduler)
        val dir = Files.createTempDirectory("kl-draft-newchat").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val http = NewChatHttp()
        val bb = BlueBubblesConnector(http = http, pollIntervalMs = 0L)
        val ctrl = BridgesController(store = store, blueBubbles = bb, scope = scope)
        ctrl.onUseTorChanged(false)
        ctrl.onServerUrlChanged("https://mac.example.invalid")
        ctrl.onPasswordChanged("secret")
        ctrl.testAndConnect()
        scope.advanceUntilIdle()

        ctrl.openImessageChatFromAddContact("iMessage;-;+15550100142")
        scope.advanceUntilIdle()
        ctrl.onComposerChanged("Hello")
        ctrl.sendCurrentMessage()
        scope.advanceUntilIdle()
        ctrl.navigateBack()
        ctrl.openChat("im-sam")
        scope.advanceUntilIdle()
        http.gate.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(1, http.posts.count { it == "/api/v1/chat/new" })
        assertEquals("", ctrl.ui.value.composerText)
        ctrl.navigateBack()
        ctrl.openImessageChatFromAddContact("iMessage;-;+15550100142")
        scope.advanceUntilIdle()
        assertEquals("Hello", ctrl.ui.value.composerText)
        assertFalse(ctrl.ui.value.isSending)
    }

    private val noReply = "No reply from your Mac. Check it before you send again."

    @Test
    fun failedSendAfterLeavingKeepsItsErrorForThatChatOnly() = runTest {
        val r = rig(scope(testScheduler))
        r.fake.failSends = true
        r.fake.gate = CompletableDeferred()
        r.go("im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.go("im-sam")
        r.fake.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.go("im-alex")
        assertEquals("For Alex", r.box)
        assertEquals(noReply, r.ctrl.ui.value.errorMessage)
        // Still shown after leaving and coming back, until the user sends again there.
        r.ctrl.navigateBack()
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.ctrl.openChat("im-alex")
        r.scope.advanceUntilIdle()
        assertEquals(noReply, r.ctrl.ui.value.errorMessage)
        r.go("im-sam")
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.go("im-alex")
        r.fake.failSends = false
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        r.go("im-sam")
        r.go("im-alex")
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        assertEquals(listOf("im-alex" to "For Alex", "im-alex" to "For Alex"), r.fake.sent)
    }

    @Test
    fun keptSendErrorClearsWhenDisconnected() = runTest {
        val r = rig(scope(testScheduler))
        r.fake.failSends = true
        r.fake.gate = CompletableDeferred()
        r.go("im-alex")
        r.ctrl.onComposerChanged("For Alex")
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.ctrl.navigateBack()
        r.fake.gate!!.complete(Unit)
        r.scope.advanceUntilIdle()
        r.ctrl.disconnectBlueBubbles()
        r.scope.advanceUntilIdle()
        r.store.saveAccount(BridgeAccount(accId, BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "https://mac.example.invalid", false), secret = "")
        r.ctrl.loadSaved()
        r.scope.advanceUntilIdle()
        r.ctrl.openBlueBubblesCard()
        r.go("im-alex")
        assertEquals(null, r.ctrl.ui.value.errorMessage)
        assertEquals("", r.box)
    }

    @Test
    fun newChatNoReplyAfterLeavingShowsItsErrorWhenOpenedAgain() = runTest {
        val scope = scope(testScheduler)
        val dir = Files.createTempDirectory("kl-draft-newchat-err").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val http = NewChatHttp()
        val bb = BlueBubblesConnector(http = http, pollIntervalMs = 0L)
        val ctrl = BridgesController(store = store, blueBubbles = bb, scope = scope)
        ctrl.onUseTorChanged(false)
        ctrl.onServerUrlChanged("https://mac.example.invalid")
        ctrl.onPasswordChanged("secret")
        ctrl.testAndConnect()
        scope.advanceUntilIdle()

        ctrl.openImessageChatFromAddContact("iMessage;-;+15550100142")
        scope.advanceUntilIdle()
        ctrl.onComposerChanged("Hello")
        ctrl.sendCurrentMessage()
        scope.advanceUntilIdle()
        ctrl.navigateBack()
        ctrl.openChat("im-sam")
        scope.advanceUntilIdle()
        http.gate.complete(Unit)
        scope.advanceUntilIdle()
        // This made-up Mac answers 404 for im-sam's messages, so Sam's chat shows its own load error; the send error must not land here.
        assertTrue(ctrl.ui.value.errorMessage != noReply)
        ctrl.navigateBack()
        ctrl.openImessageChatFromAddContact("iMessage;-;+15550100142")
        scope.advanceUntilIdle()
        assertEquals("Hello", ctrl.ui.value.composerText)
        assertEquals(noReply, ctrl.ui.value.errorMessage)
        assertEquals(1, http.posts.count { it == "/api/v1/chat/new" })
    }
}

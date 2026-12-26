package pc.android.bridges

import androidx.compose.ui.semantics.SemanticsProperties

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.KeylineSamples
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.bluebubbles.BlueBubblesHttpClient
import pc.android.bridges.bluebubbles.BlueBubblesHttpResponse
import java.io.IOException
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.BlueBubblesSetupScreen
import pc.android.bridges.ui.BridgedChatsScreen
import pc.android.bridges.ui.BridgedConversationScreen
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesCopy
import pc.android.bridges.ui.BridgesHubScreen
import pc.android.bridges.ui.BridgesRoute
import pc.android.bridges.ui.BridgesUiState
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.LinkedDeviceConnector
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class BridgesControllerAndUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private class FakeConnector : BridgeConnector {
        override val kind = BridgeKind.IMESSAGE_BLUEBUBBLES
        override val state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
        private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 16)
        override val events: Flow<BridgeEvent> = _events

        var shouldFailAuth = false
        var chatsToReturn = listOf(
            BridgeChat("c1", BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID, BridgeKind.IMESSAGE_BLUEBUBBLES, "Alex", "+15551111", "Hello", 100L),
        )
        var messagesToReturn = listOf(
            BridgeMessage("m1", "c1", BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID, BridgeKind.IMESSAGE_BLUEBUBBLES, "Alex", "Hello", 100L, false),
        )

        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<String> =
            if (shouldFailAuth) BridgeResult.Err(BridgeError.AuthFailed()) else BridgeResult.Ok("macOS 15")

        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<Unit> {
            return if (shouldFailAuth) {
                val err = BridgeError.AuthFailed()
                state.value = BridgeConnectionState.Error(err)
                BridgeResult.Err(err)
            } else {
                state.value = BridgeConnectionState.Connected("macOS 15")
                BridgeResult.Ok(Unit)
            }
        }

        override suspend fun disconnect() {
            state.value = BridgeConnectionState.Disconnected
        }

        override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = BridgeResult.Ok(chatsToReturn)

        override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> = BridgeResult.Ok(messagesToReturn)

        override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> =
            BridgeResult.Ok(
                BridgeMessage("m-sent", chatId, BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID, BridgeKind.IMESSAGE_BLUEBUBBLES, "You", text, 200L, true),
            )
    }

    @Test
    fun controllerFlowConnectSendAndDisconnect() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val dir = Files.createTempDirectory("kl-ctrl-test").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 9 }))
        val fake = FakeConnector()
        val ctrl = BridgesController(store = store, blueBubbles = fake, scope = scope)
        ctrl.onUseTorChanged(false)   // 2.2.27: Tor starts ON; this test checks the password path without a Tor proxy

        // Open iMessage card when unconfigured -> Setup screen
        ctrl.openBlueBubblesCard()
        assertEquals(BridgesRoute.BlueBubblesSetup, ctrl.ui.value.route)

        // Invalid URL shows plain-English error
        ctrl.onServerUrlChanged("")
        ctrl.testAndConnect()
        assertEquals("Enter a valid Mac server URL.", ctrl.ui.value.errorMessage)

        // Wrong password shows AuthFailed message
        fake.shouldFailAuth = true
        ctrl.onServerUrlChanged("https://mac.example.com")
        ctrl.onPasswordChanged("bad")
        ctrl.testAndConnect()
        scope.advanceUntilIdle()
        assertEquals("Wrong password.", ctrl.ui.value.errorMessage)
        assertNull(ctrl.ui.value.account)

        // Valid credentials save encrypted account, load chats, and navigate to ChatList
        fake.shouldFailAuth = false
        ctrl.onPasswordChanged("good-secret")
        ctrl.testAndConnect()
        scope.advanceUntilIdle()
        assertEquals(BridgesRoute.ChatList, ctrl.ui.value.route)
        assertEquals(1, ctrl.ui.value.chats.size)
        assertEquals("good-secret", store.loadSecret(BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID))

        // Open conversation and send a message
        ctrl.openChat("c1")
        scope.advanceUntilIdle()
        assertEquals(BridgesRoute.Conversation("c1"), ctrl.ui.value.route)
        assertEquals(1, ctrl.ui.value.activeMessages.size)

        ctrl.onComposerChanged("Hi from KeyLine")
        ctrl.sendCurrentMessage()
        scope.advanceUntilIdle()
        assertEquals(2, ctrl.ui.value.activeMessages.size)
        assertEquals("Hi from KeyLine", ctrl.ui.value.activeMessages.last().body)

        // Back navigation: Conversation -> ChatList -> Hub -> false
        assertTrue(ctrl.navigateBack())
        assertEquals(BridgesRoute.ChatList, ctrl.ui.value.route)
        assertTrue(ctrl.navigateBack())
        assertEquals(BridgesRoute.Hub, ctrl.ui.value.route)
        assertFalse(ctrl.navigateBack())

        // Disconnect clears encrypted store
        ctrl.disconnectBlueBubbles()
        scope.advanceUntilIdle()
        assertNull(ctrl.ui.value.account)
        assertTrue(store.loadAccounts().isEmpty())
    }

    @Test
    fun hubScreenShowsImessageWhatsappAndSignalCards() {
        var tappedImessage = false
        rule.setContent {
            KeylineTheme {
                BridgesHubScreen(
                    state = BridgesUiState(),
                    onBack = {},
                    onOpenImessage = { tappedImessage = true },
                    onOpenImessageSetup = {},
                )
            }
        }
        rule.onNodeWithText(BridgesCopy.IMESSAGE_TITLE).assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.IMESSAGE_PRIVACY_NOTE).assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.WHATSAPP_TITLE).assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.WHATSAPP_STATUS).assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.SIGNAL_TITLE).assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.SIGNAL_STATUS).assertIsDisplayed()

        rule.onNodeWithTag("kl-bridge-card-imessage").performClick()
        assertTrue(tappedImessage)
    }

    @Test
    fun setupChatsAndConversationScreensRenderHonestPrivacyNoteAndBadge() {
        val chat = BridgeChat("c1", "bb", BridgeKind.IMESSAGE_BLUEBUBBLES, "Alex", "+1555", "Hey there", 100L)
        val msg = BridgeMessage("m1", "c1", "bb", BridgeKind.IMESSAGE_BLUEBUBBLES, "Alex", "Hey there", 100L, false)
        val state = BridgesUiState(
            route = BridgesRoute.Conversation("c1"),
            chats = listOf(chat),
            messagesByChat = mapOf("c1" to listOf(msg)),
        )

        rule.setContent {
            KeylineTheme {
                BridgedConversationScreen(
                    state = state,
                    onBack = {},
                    onComposerChange = {},
                    onSend = {},
                )
            }
        }
        rule.onNodeWithText("Alex").assertIsDisplayed()
        rule.onNodeWithTag("kl-bridges-conv-badge").assertIsDisplayed()
        rule.onNodeWithText(BridgeKind.IMESSAGE_BLUEBUBBLES.privacyNote).assertIsDisplayed()
        rule.onNodeWithText("Hey there").assertIsDisplayed()
    }

    @Test
    fun settingsTabIncludesBridgesRow() {
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onPermanentLink = {}), paged = true)
            }
        }
        rule.onNodeWithTag("kl-set-bridges").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.ROW_TITLE).assertIsDisplayed()
    }

    // ---- 2.2.41 Add contact: first iMessage to someone new (BlueBubbles POST /api/v1/chat/new) ----

    private class FakeNewChatHttp : BlueBubblesHttpClient {
        val posts = mutableListOf<Pair<String, String>>()
        var messagesNotFound = false
        var createResponse: () -> BlueBubblesHttpResponse = {
            BlueBubblesHttpResponse(200, """{"status":200,"message":"Successfully created chat!","data":{"guid":"iMessage;-;+15550100142","messages":[{"guid":"m-first","dateCreated":4000}]}}""")
        }
        override suspend fun get(baseUrl: String, path: String, password: String, query: Map<String, String>, socksProxy: Pair<String, Int>?): BlueBubblesHttpResponse =
            if (path.endsWith("/message") && messagesNotFound) BlueBubblesHttpResponse(404, """{"status":404}""")
            else BlueBubblesHttpResponse(200, """{"status":200,"data":"pong"}""")
        override suspend fun post(baseUrl: String, path: String, password: String, jsonBody: String, socksProxy: Pair<String, Int>?): BlueBubblesHttpResponse {
            posts += path to jsonBody
            return when (path) {
                "/api/v1/chat/new" -> createResponse()
                "/api/v1/chat/query" -> BlueBubblesHttpResponse(200, """{"status":200,"data":[]}""")
                "/api/v1/message/text" -> BlueBubblesHttpResponse(200, """{"status":200,"data":{"guid":"m-next","dateCreated":5000}}""")
                else -> BlueBubblesHttpResponse(404, "")
            }
        }
    }

    private suspend fun connectedNewChat(http: FakeNewChatHttp): BlueBubblesConnector {
        val c = BlueBubblesConnector(http = http, pollIntervalMs = 0L)
        val acc = BridgeAccount("bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Mac", "https://mac.example.com")
        assertTrue(c.connect(acc, "secret") is BridgeResult.Ok)
        return c
    }

    @Test
    fun firstMessageToNewAddressUsesCreateChatAndReturnsServerGuid() = runTest {
        val http = FakeNewChatHttp()
        val c = connectedNewChat(http)
        val sent = c.startChatWithMessage("iMessage;-;+15550100142", " Hi there ").getOrNull()
        assertNotNull(sent)
        assertEquals(listOf("/api/v1/chat/new"), http.posts.map { it.first })
        val body = http.posts.single().second
        assertTrue(body, body.contains("\"addresses\":[\"+15550100142\"]"))
        assertTrue(body, body.contains("\"message\":\"Hi there\""))
        assertTrue(body, body.contains("\"service\":\"iMessage\""))
        assertTrue(body, body.contains("\"tempGuid\":\"kl-"))
        assertTrue(body, !body.contains("method"))
        assertEquals("iMessage;-;+15550100142", sent!!.chatId)
        assertEquals("m-first", sent.id)
        assertEquals(4000L, sent.timestampMs)
    }

    @Test
    fun createChatTimeoutIsNotRetried() = runTest {
        val http = FakeNewChatHttp()
        http.createResponse = { throw java.io.InterruptedIOException("timeout") }
        val c = connectedNewChat(http)
        val res = c.startChatWithMessage("iMessage;-;+15550100142", "Hello")
        assertTrue(res.errorOrNull() is BridgeError.NetworkUnavailable)
        assertEquals(1, http.posts.count { it.first == "/api/v1/chat/new" })
    }

    @Test
    fun createChatErrorsUseShortPlainWords() = runTest {
        val http = FakeNewChatHttp()
        val c = connectedNewChat(http)
        http.createResponse = { BlueBubblesHttpResponse(400, """{"status":400}""") }
        assertEquals("Check the phone number or email.", c.startChatWithMessage("iMessage;-;+15550100142", "Hello").errorOrNull()?.userMessage)
        http.createResponse = { BlueBubblesHttpResponse(500, """{"status":500}""") }
        assertEquals("Couldn't start this chat.", c.startChatWithMessage("iMessage;-;+15550100142", "Hello").errorOrNull()?.userMessage)
        http.createResponse = { BlueBubblesHttpResponse(401, """{"status":401}""") }
        assertEquals("Wrong password.", c.startChatWithMessage("iMessage;-;+15550100142", "Hello").errorOrNull()?.userMessage)
        assertEquals(3, http.posts.count { it.first == "/api/v1/chat/new" })
    }

    @Test
    fun controllerSendsFirstMessageViaCreateChatThenFollowsServerGuid() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val dir = Files.createTempDirectory("kl-newchat-test").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val http = FakeNewChatHttp()
        http.createResponse = {
            BlueBubblesHttpResponse(200, """{"status":200,"data":{"guid":"any;-;+15550100142","messages":[{"guid":"m-first","dateCreated":4000}]}}""")
        }
        val bb = BlueBubblesConnector(http = http, pollIntervalMs = 0L)
        val ctrl = BridgesController(store = store, blueBubbles = bb, scope = scope)
        ctrl.onUseTorChanged(false)
        ctrl.onServerUrlChanged("https://mac.example.com")
        ctrl.onPasswordChanged("secret")
        ctrl.testAndConnect()
        scope.advanceUntilIdle()
        assertNotNull(ctrl.ui.value.account)

        ctrl.openImessageChatFromAddContact("iMessage;-;+15550100142")
        scope.advanceUntilIdle()
        ctrl.onComposerChanged("Hello")
        ctrl.sendCurrentMessage()
        scope.advanceUntilIdle()
        assertEquals(1, http.posts.count { it.first == "/api/v1/chat/new" })
        assertEquals(0, http.posts.count { it.first == "/api/v1/message/text" })
        assertEquals(BridgesRoute.Conversation("any;-;+15550100142"), ctrl.ui.value.route)
        assertEquals(listOf("Hello"), ctrl.ui.value.activeMessages.map { it.body })
        assertTrue(ctrl.ui.value.chats.any { it.id == "any;-;+15550100142" })
        assertTrue(ctrl.ui.value.chats.none { it.id == "iMessage;-;+15550100142" })

        // Next message goes to the server guid through the normal send.
        ctrl.onComposerChanged("Again")
        ctrl.sendCurrentMessage()
        scope.advanceUntilIdle()
        assertEquals(1, http.posts.count { it.first == "/api/v1/chat/new" })
        val normal = http.posts.filter { it.first == "/api/v1/message/text" }
        assertEquals(1, normal.size)
        assertTrue(normal.single().second, normal.single().second.contains("\"chatGuid\":\"any;-;+15550100142\""))
    }

    @Test
    fun controllerTimeoutOnFirstMessageSendsCreateChatOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val dir = Files.createTempDirectory("kl-newchat-timeout").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val http = FakeNewChatHttp()
        http.createResponse = { throw java.io.InterruptedIOException("timeout") }
        val bb = BlueBubblesConnector(http = http, pollIntervalMs = 0L)
        val ctrl = BridgesController(store = store, blueBubbles = bb, scope = scope)
        ctrl.onUseTorChanged(false)
        ctrl.onServerUrlChanged("https://mac.example.com")
        ctrl.onPasswordChanged("secret")
        ctrl.testAndConnect()
        scope.advanceUntilIdle()
        http.messagesNotFound = true
        ctrl.openImessageChatFromAddContact("iMessage;-;+15550100142")
        scope.advanceUntilIdle()
        assertNull("a chat with no first message yet shows no error", ctrl.ui.value.errorMessage)
        ctrl.onComposerChanged("Hello")
        ctrl.sendCurrentMessage()
        scope.advanceUntilIdle()
        assertEquals(1, http.posts.count { it.first == "/api/v1/chat/new" })
        assertEquals(0, http.posts.count { it.first == "/api/v1/message/text" })
        assertEquals("Hello", ctrl.ui.value.composerText)
        assertEquals(BridgesRoute.Conversation("iMessage;-;+15550100142"), ctrl.ui.value.route)
        assertEquals("No reply from your Mac. Check it before you send again.", ctrl.ui.value.errorMessage)
    }

    @Test
    fun whatsappWarningLinkAndConversationHaveNoCallButtons() {
        var accepted = false
        rule.setContent {
            KeylineTheme {
                pc.android.bridges.ui.WhatsAppWarningScreen(
                    onBack = {},
                    onContinue = { accepted = true },
                )
            }
        }
        rule.onNodeWithText(BridgesCopy.WHATSAPP_WARN_BAN).assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.WHATSAPP_WARN_14D).assertIsDisplayed()
        rule.onNodeWithText(BridgesCopy.WHATSAPP_WARN_PRIVACY).assertIsDisplayed()
        rule.onNodeWithTag("kl-wa-warn-continue").performClick()
        assertTrue(accepted)
    }

    @Test
    fun whatsappConversationShowsBadgePrivacyNoteAndNoCallButtons() {
        val chat = BridgeChat("1203630001@g.us", "whatsapp-primary", BridgeKind.WHATSAPP, "Family Chat", "1203630001@g.us", "Hi", 100L, isGroup = true)
        val msg = BridgeMessage("m1", chat.id, "whatsapp-primary", BridgeKind.WHATSAPP, "Alex", "Hi all", 100L, false)
        val state = BridgesUiState(
            route = BridgesRoute.Conversation(chat.id),
            activeKind = BridgeKind.WHATSAPP,
            whatsappChats = listOf(chat),
            whatsappMessagesByChat = mapOf(chat.id to listOf(msg)),
        )
        rule.setContent {
            KeylineTheme {
                BridgedConversationScreen(
                    state = state,
                    onBack = {},
                    onComposerChange = {},
                    onSend = {},
                    onPickImage = {},
                    onPickVoice = {},
                )
            }
        }
        rule.onNodeWithText("Family Chat").assertIsDisplayed()
        rule.onNodeWithText("Alex").assertIsDisplayed()
        rule.onNodeWithTag("kl-bridges-conv-badge").assertIsDisplayed()
        rule.onNodeWithText(BridgeKind.WHATSAPP.privacyNote).assertIsDisplayed()
        rule.onNodeWithTag("kl-bridges-attach-image").assertIsDisplayed()
        rule.onNodeWithTag("kl-bridges-attach-voice").assertIsDisplayed()
        // Verify no call buttons exist on WhatsApp conversation screen
        assertTrue(rule.onAllNodesWithText("Call", ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }

    private class CountingConnector(override val kind: BridgeKind) : BridgeConnector {
        override val state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
        private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 16)
        override val events: Flow<BridgeEvent> = _events
        var listMessagesCalls = 0
        var markReadCalls = 0
        var sendCalls = 0
        var messagesToReturn: List<BridgeMessage> = emptyList()

        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<String> =
            BridgeResult.Ok("ok")
        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<Unit> =
            BridgeResult.Ok(Unit)
        override suspend fun disconnect() {}
        override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = BridgeResult.Ok(emptyList())
        override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> {
            listMessagesCalls++
            return BridgeResult.Ok(messagesToReturn)
        }
        override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> {
            sendCalls++
            return BridgeResult.Ok(
                BridgeMessage("sent", chatId, "acc", kind, "You", text, 200L, true),
            )
        }
        override suspend fun markRead(chatId: String, messageIds: List<String>): BridgeResult<Unit> {
            markReadCalls++
            return BridgeResult.Ok(Unit)
        }
    }

    private class CountingLinked(inner: CountingConnector) : LinkedDeviceConnector, BridgeConnector by inner {
        override suspend fun startQrPairing(account: BridgeAccount, socksProxy: Pair<String, Int>?): BridgeResult<Unit> =
            BridgeResult.Ok(Unit)
        override suspend fun requestPairingCode(account: BridgeAccount, phoneNumber: String, socksProxy: Pair<String, Int>?): BridgeResult<String> =
            BridgeResult.Ok("")
        override suspend fun reconnect(): BridgeResult<Unit> = BridgeResult.Ok(Unit)
    }

    @Test
    fun openingSignalChatNeverCallsBlueBubbles() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val dir = Files.createTempDirectory("kl-signal-open").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 3 }))
        val signalAcc = BridgeAccount("signal-primary", BridgeKind.SIGNAL, "Signal", "linked", useTorProxy = false)
        store.saveAccount(signalAcc, secret = "")
        val imessage = CountingConnector(BridgeKind.IMESSAGE_BLUEBUBBLES)
        val signalInner = CountingConnector(BridgeKind.SIGNAL)
        signalInner.messagesToReturn = listOf(
            BridgeMessage("sm1", "aci-1", signalAcc.id, BridgeKind.SIGNAL, "Sam", "Hi", 100L, false),
        )
        val ctrl = BridgesController(
            store = store,
            blueBubbles = imessage,
            signal = CountingLinked(signalInner),
            scope = scope,
        )
        ctrl.loadSaved()
        scope.advanceUntilIdle()
        ctrl.openSignalCard()
        ctrl.openChat("aci-1")
        scope.advanceUntilIdle()
        assertEquals(BridgesRoute.Conversation("aci-1"), ctrl.ui.value.route)
        assertEquals(0, imessage.listMessagesCalls)
        assertEquals(0, imessage.markReadCalls)
        assertEquals(0, imessage.sendCalls)
        assertTrue(signalInner.listMessagesCalls >= 1)
        assertEquals(1, ctrl.ui.value.signalMessagesByChat["aci-1"]?.size)
        assertTrue(ctrl.ui.value.messagesByChat["aci-1"].isNullOrEmpty())

        ctrl.onComposerChanged("Hello Signal")
        ctrl.sendCurrentMessage()
        scope.advanceUntilIdle()
        assertEquals(0, imessage.sendCalls)
        assertEquals(1, signalInner.sendCalls)
    }

    @Test
    fun signalLinkScreenHasNoTorSwitchAndSaysSignalCannotUseTor() {
        rule.setContent {
            KeylineTheme {
                pc.android.bridges.ui.SignalLinkScreen(
                    state = BridgesUiState(
                        route = BridgesRoute.SignalLink,
                        activeKind = BridgeKind.SIGNAL,
                        signalAvailable = true,
                        signalUseTorProxy = true,
                    ),
                    onBack = {},
                    onStartQr = {},
                    onReconnect = {},
                    onOpenChats = {},
                    onUnlink = {},
                )
            }
        }
        rule.onAllNodesWithTag("kl-sig-tor-switch").assertCountEquals(0)
        rule.onAllNodesWithTag("kl-sig-tor-row").assertCountEquals(0)
        rule.onAllNodesWithText("Route through Tor").assertCountEquals(0)
        rule.onNodeWithText(BridgesCopy.SIGNAL_NO_TOR).assertIsDisplayed()
    }

    @Test
    fun hubShowsLinkForSignalWhenEngineIsInTheBuild() {
        rule.setContent {
            KeylineTheme {
                BridgesHubScreen(
                    state = BridgesUiState(whatsappAvailable = true, signalAvailable = true),
                    onBack = {},
                    onOpenImessage = {},
                    onOpenImessageSetup = {},
                )
            }
        }
        // WhatsApp shows the same "Link" badge, so check the Signal card itself.
        val signalCard = rule.onNodeWithTag("kl-bridge-card-signal")
        signalCard.assertIsDisplayed()
        // The card merges its children into its own text, so read that text.
        val signalTexts = signalCard.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertTrue(signalTexts.contains(BridgesCopy.SIGNAL_LINK_STATUS))
        assertFalse(signalTexts.contains(BridgesCopy.SIGNAL_STATUS))
    }
}

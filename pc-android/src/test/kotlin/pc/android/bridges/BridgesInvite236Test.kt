package pc.android.bridges

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.bridgesentry.BridgeInviteLink
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.BridgedConversationScreen
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesRoute
import pc.android.bridges.ui.BridgesUiState
import pc.android.bridges.ui.KeylineBridgeInvite
import pc.android.home.KeylineTheme
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import pc.bridge.api.LinkedDeviceConnector
import java.nio.file.Files

/** 2.2.42: "Invite to KeyLine" in bridged chats. Made-up names and links only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class BridgesInvite236Test {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    // A made-up permanent address in the full keyline.tech/c#F/... form.
    private val link = "https://keyline.tech/c#F/aHR0cHM6Ly9leGFtcGxlLmludmFsaWQvYSNtYWRlLXVwLWFkZHJlc3M"
    private val invite = KeylineBridgeInvite.text(link)

    private class Fake(override val kind: BridgeKind) : BridgeConnector {
        override val state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Connected("ok"))
        private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 16)
        override val events: Flow<BridgeEvent> = _events
        val sent = mutableListOf<Pair<String, String>>()
        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("ok")
        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok(Unit)
        override suspend fun disconnect() {}
        override suspend fun listChats(limit: Int) = BridgeResult.Ok(emptyList<BridgeChat>())
        override suspend fun listMessages(chatId: String, limit: Int) = BridgeResult.Ok(emptyList<BridgeMessage>())
        override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> {
            sent += chatId to text
            return BridgeResult.Ok(BridgeMessage("sent-" + sent.size, chatId, "acc", kind, "You", text, 200L, true))
        }
    }

    private class FakeLinked(inner: Fake) : LinkedDeviceConnector, BridgeConnector by inner {
        override suspend fun startQrPairing(account: BridgeAccount, socksProxy: Pair<String, Int>?) = BridgeResult.Ok(Unit)
        override suspend fun requestPairingCode(account: BridgeAccount, phoneNumber: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("")
        override suspend fun reconnect() = BridgeResult.Ok(Unit)
    }

    private class Rig(val scope: TestScope, provider: suspend () -> BridgeInviteLink) {
        val dir = Files.createTempDirectory("kl-invite-test").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val im = Fake(BridgeKind.IMESSAGE_BLUEBUBBLES)
        val wa = Fake(BridgeKind.WHATSAPP)
        val sig = Fake(BridgeKind.SIGNAL)
        val ctrl = BridgesController(
            store = store, blueBubbles = im, whatsapp = FakeLinked(wa), signal = FakeLinked(sig),
            scope = scope, inviteLinkProvider = provider,
        )

        fun open(kind: BridgeKind) {
            val (id, acc) = when (kind) {
                BridgeKind.WHATSAPP -> "wa-sam" to BridgeAccount("whatsapp-primary", kind, "WhatsApp", "linked", true)
                BridgeKind.SIGNAL -> "sig-sam" to BridgeAccount("signal-primary", kind, "Signal", "linked", false)
                else -> "im-sam" to BridgeAccount(BridgesController.DEFAULT_IMESSAGE_ACCOUNT_ID, kind, "iMessage", "mac", false)
            }
            store.saveAccount(acc, secret = "")
            ctrl.loadSaved()
            scope.advanceUntilIdle()
            when (kind) {
                BridgeKind.WHATSAPP -> ctrl.openWhatsAppCard()
                BridgeKind.SIGNAL -> ctrl.openSignalCard()
                else -> ctrl.openBlueBubblesCard()
            }
            ctrl.openChat(id)
            scope.advanceUntilIdle()
            check(ctrl.ui.value.route == BridgesRoute.Conversation(id)) { "not in conversation: " + ctrl.ui.value.route }
        }

        fun sends() = im.sent.size + wa.sent.size + sig.sent.size
    }

    private fun rig(scope: TestScope, provider: suspend () -> BridgeInviteLink) = Rig(scope, provider)

    private fun str(scope: TestScope, provider: suspend () -> String?) =
        Rig(scope) { BridgeInviteLink(provider()) }

    @Test
    fun inviteTextIsShortAndPlain() {
        assertEquals(
            "Let's talk on KeyLine. It's more private. Android only for now.\nGet the app, then tap this link again.\n" + link,
            invite,
        )
        for (banned in listOf("your number", "own", "lifetime", "$")) assertFalse(banned, invite.lowercase().contains(banned))
    }

    @Test
    fun tapFillsTheBoxAndSendsNothing_thenSendSendsExactlyOnce() = runTest {
        val r = str(TestScope(StandardTestDispatcher(testScheduler))) { link }
        r.open(BridgeKind.WHATSAPP)
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertEquals(invite, r.ctrl.ui.value.composerText)
        assertEquals(0, r.sends())
        assertFalse(r.ctrl.ui.value.inviteMaking)
        r.ctrl.sendCurrentMessage()
        r.ctrl.sendCurrentMessage() // second press while sending does nothing
        r.scope.advanceUntilIdle()
        assertEquals(1, r.wa.sent.size)
        assertEquals(invite, r.wa.sent[0].second)
        assertEquals("", r.ctrl.ui.value.composerText)
    }

    @Test
    fun draftIsKeptAndInviteAddedAfterIt() = runTest {
        val r = str(TestScope(StandardTestDispatcher(testScheduler))) { link }
        r.open(BridgeKind.SIGNAL)
        r.ctrl.onComposerChanged("Hi Sam, ")
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertEquals("Hi Sam,\n" + invite, r.ctrl.ui.value.composerText)
        assertEquals(0, r.sends())
    }

    @Test
    fun doubleTapAddsTheInviteOnce_andAsksForTheLinkOnce() = runTest {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val r = str(TestScope(StandardTestDispatcher(testScheduler))) { calls++; gate.await(); link }
        r.open(BridgeKind.IMESSAGE_BLUEBUBBLES)
        r.ctrl.inviteToKeyLine()
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertTrue(r.ctrl.ui.value.inviteMaking)
        gate.complete(Unit)
        r.scope.advanceUntilIdle()
        r.ctrl.inviteToKeyLine() // later tap, invite already in the box
        r.scope.advanceUntilIdle()
        assertEquals(invite, r.ctrl.ui.value.composerText)
        assertEquals(1, r.ctrl.ui.value.composerText.split(KeylineBridgeInvite.LINE_1).size - 1)
        assertEquals(1, calls)
        assertEquals(0, r.sends())
    }

    @Test
    fun samePermanentLinkOnEveryUse_andASecondPersonGetsTheSameLink() = runTest {
        var calls = 0
        val r = str(TestScope(StandardTestDispatcher(testScheduler))) { calls++; link }
        r.open(BridgeKind.WHATSAPP)
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        // Same chat again later, then another chat (a second person).
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        val again = r.ctrl.ui.value.composerText
        r.ctrl.sendCurrentMessage()
        r.scope.advanceUntilIdle()
        r.ctrl.navigateBack()
        r.ctrl.openChat("wa-alex")
        r.scope.advanceUntilIdle()
        r.ctrl.onComposerChanged("")
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertEquals(invite, again)
        assertEquals(invite, r.ctrl.ui.value.composerText)
        assertEquals(3, calls)
        assertEquals(2, r.wa.sent.size)
    }

    @Test
    fun failureLeavesTheBoxUnchanged() = runTest {
        val bads = listOf<suspend () -> String?>({ null }, { "" }, { "https://example.invalid/x" },
            { "https://keyline.tech/c#a/s6/short-form-not-full" }, { "https://keyline.tech/c#F/" }, { throw IllegalStateException("x") })
        for (bad in bads) {
            val r = str(TestScope(StandardTestDispatcher(testScheduler)), bad)
            r.open(BridgeKind.WHATSAPP)
            r.ctrl.onComposerChanged("draft text")
            r.ctrl.inviteToKeyLine()
            r.scope.advanceUntilIdle()
            assertEquals("draft text", r.ctrl.ui.value.composerText)
            assertEquals(KeylineBridgeInvite.FAILED, r.ctrl.ui.value.errorMessage)
            assertFalse(r.ctrl.ui.value.inviteMaking)
            assertEquals(0, r.sends())
        }
    }

    @Test
    fun linkReadAgainAfterRestartGivesTheSameText() = runTest {
        // "Restart": a new store on the same folder and a new controller; the provider reads the same saved address.
        val saved = link
        val r1 = str(TestScope(StandardTestDispatcher(testScheduler))) { saved }
        r1.open(BridgeKind.SIGNAL)
        r1.ctrl.inviteToKeyLine()
        r1.scope.advanceUntilIdle()
        val before = r1.ctrl.ui.value.composerText
        val scope2 = TestScope(StandardTestDispatcher(testScheduler))
        val store2 = EncryptedBridgeStore(r1.dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val c2 = BridgesController(store = store2, blueBubbles = Fake(BridgeKind.IMESSAGE_BLUEBUBBLES), signal = FakeLinked(Fake(BridgeKind.SIGNAL)),
            scope = scope2, inviteLinkProvider = { BridgeInviteLink(saved) })
        c2.loadSaved()
        scope2.advanceUntilIdle()
        c2.openSignalCard()
        c2.openChat("sig-sam")
        scope2.advanceUntilIdle()
        c2.inviteToKeyLine()
        scope2.advanceUntilIdle()
        assertEquals(before, c2.ui.value.composerText)
    }

    @Test
    fun buttonShowsOnAllThreeNetworks_andFillsTheBoxOnlyWhenTapped() {
        // One setContent per test: the network is switched through state instead.
        val kind = mutableStateOf(BridgeKind.WHATSAPP)
        var taps = 0
        var sends = 0
        var box = ""
        rule.setContent {
            KeylineTheme {
                var st by remember(kind.value) { mutableStateOf(BridgesUiState(route = BridgesRoute.Conversation("c"), activeKind = kind.value)) }
                box = st.composerText
                BridgedConversationScreen(
                    state = st, onBack = {}, onComposerChange = { st = st.copy(composerText = it) }, onSend = { sends++ },
                    onInvite = { taps++; st = st.copy(composerText = KeylineBridgeInvite.append(st.composerText, link)) },
                )
            }
        }
        for (k in listOf(BridgeKind.WHATSAPP, BridgeKind.SIGNAL, BridgeKind.IMESSAGE_BLUEBUBBLES)) {
            taps = 0
            rule.runOnUiThread { kind.value = k }
            rule.waitForIdle()
            assertEquals(k.name, "", box)
            rule.onNodeWithTag("kl-bridges-invite-btn").assertIsDisplayed()
            rule.onNodeWithText("Invite to KeyLine").assertIsDisplayed()
            rule.onNodeWithTag("kl-bridges-invite-btn").performClick()
            rule.waitForIdle()
            assertEquals(k.name, 1, taps)
            assertEquals(k.name, invite, box)
            assertEquals(k.name, 0, sends)
        }
    }

    @Test
    fun notesShowTheirPlainTextOnlyWhenTheirFlagIsSet() {
        val made = mutableStateOf(false)
        val auto = mutableStateOf(false)
        rule.setContent {
            KeylineTheme {
                BridgedConversationScreen(
                    state = BridgesUiState(route = BridgesRoute.Conversation("c"), activeKind = BridgeKind.SIGNAL,
                        inviteMadeNote = made.value, inviteAutoAcceptNote = auto.value),
                    onBack = {}, onComposerChange = {}, onSend = {}, onInvite = {},
                )
            }
        }
        rule.onNodeWithTag("kl-bridges-invite-made").assertDoesNotExist()
        rule.onNodeWithTag("kl-bridges-invite-autoaccept").assertDoesNotExist()
        rule.runOnUiThread { made.value = true; auto.value = true }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-bridges-invite-made").assertIsDisplayed()
        rule.onNodeWithTag("kl-bridges-invite-autoaccept").assertIsDisplayed()
        rule.onNodeWithText("Your permanent link is now on.").assertIsDisplayed()
        rule.onNodeWithText("Auto-accept is on. People who tap this link get in without your OK.").assertIsDisplayed()
        assertEquals("Your permanent link is now on.", KeylineBridgeInvite.MADE_NOTE)
        assertEquals("Auto-accept is on. People who tap this link get in without your OK.", KeylineBridgeInvite.AUTO_ACCEPT_NOTE)
    }

    @Test
    fun noInviteActionWhenTheScreenIsNotGivenOne() {
        rule.setContent {
            KeylineTheme {
                BridgedConversationScreen(state = BridgesUiState(route = BridgesRoute.Conversation("c")), onBack = {}, onComposerChange = {}, onSend = {})
            }
        }
        rule.onNodeWithTag("kl-bridges-invite-btn").assertDoesNotExist()
    }

    @Test
    fun autoAcceptNoteOnlyWhenAutoAcceptIsOn() = runTest {
        val on = str(TestScope(StandardTestDispatcher(testScheduler))) { link }
        on.open(BridgeKind.WHATSAPP)
        on.ctrl.inviteToKeyLine()
        on.scope.advanceUntilIdle()
        assertFalse(on.ctrl.ui.value.inviteAutoAcceptNote)
        val r = rig(TestScope(StandardTestDispatcher(testScheduler))) { BridgeInviteLink(link, autoAcceptOn = true) }
        r.open(BridgeKind.WHATSAPP)
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertTrue(r.ctrl.ui.value.inviteAutoAcceptNote)
        assertFalse(r.ctrl.ui.value.inviteMadeNote)
        assertEquals(invite, r.ctrl.ui.value.composerText)
        assertEquals(0, r.sends())
    }

    @Test
    fun madePermanentLinkNoteOnlyWhenInviteMadeIt() = runTest {
        val r = rig(TestScope(StandardTestDispatcher(testScheduler))) { BridgeInviteLink(link, madePermanentLink = true) }
        r.open(BridgeKind.SIGNAL)
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertTrue(r.ctrl.ui.value.inviteMadeNote)
        assertEquals(invite, r.ctrl.ui.value.composerText)
        assertEquals(0, r.sends())
    }

    @Test
    fun notesStayHiddenWhenTheLinkFails() = runTest {
        val r = rig(TestScope(StandardTestDispatcher(testScheduler))) { BridgeInviteLink("https://keyline.tech/c#a/s6/x", autoAcceptOn = true, madePermanentLink = true) }
        r.open(BridgeKind.SIGNAL)
        r.ctrl.inviteToKeyLine()
        r.scope.advanceUntilIdle()
        assertFalse(r.ctrl.ui.value.inviteAutoAcceptNote)
        assertFalse(r.ctrl.ui.value.inviteMadeNote)
        assertEquals(KeylineBridgeInvite.FAILED, r.ctrl.ui.value.errorMessage)
        assertEquals("", r.ctrl.ui.value.composerText)
    }

    @Test
    fun onlyTheFullLinkFormIsAccepted() {
        assertTrue(KeylineBridgeInvite.isKeylineLink(link))
        assertFalse(KeylineBridgeInvite.isKeylineLink("https://keyline.tech/c#a/s6/abc"))
        assertFalse(KeylineBridgeInvite.isKeylineLink("https://keyline.tech/c#F/"))
        assertFalse(KeylineBridgeInvite.isKeylineLink(null))
    }
}

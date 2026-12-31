package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.bridges.gmessages.GoogleMessagesConnector
import pc.android.bridges.gmessages.GoogleMessagesEngine
import pc.android.bridges.gmessages.GoogleMessagesEngineFactory
import pc.android.bridges.gmessages.GoogleMessagesEventListener
import pc.android.bridges.signal.SignalConnector
import pc.android.bridges.signal.SignalEngine
import pc.android.bridges.signal.SignalEngineFactory
import pc.android.bridges.signal.SignalEventListener
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.*
import pc.android.bridges.whatsapp.WhatsAppConnector
import pc.android.home.OtherAppLine
import pc.android.home.OtherAppsScreen
import pc.android.home.otherAppLogoResource
import pc.bridge.api.*
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2256BridgeFixTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val d get() = rule.activity.resources.displayMetrics.density
    private val statusPx get() = (48 * d).toInt()
    private val navPx get() = (24 * d).toInt()
    private val shotDir = File("/workspace/qa/keyline_2256").apply { mkdirs() }

    private fun applyInsets() {
        rule.waitForIdle()
        val wi = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
            .build()
        rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun saveShot(filename: String) {
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        c.drawRect(
            0f, 0f, bmp.width.toFloat(), statusPx.toFloat(),
            android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) },
        )
        c.drawText(
            "9:41",
            16 * d,
            statusPx * 0.68f,
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 14 * d
            },
        )
        val out = File(shotDir, filename)
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Screenshot missing: $filename", out.length() > 0)
    }

    private fun newStore(): EncryptedBridgeStore =
        EncryptedBridgeStore(Files.createTempDirectory("kl-bfix").toFile(), AesGcmBridgeCipher(ByteArray(32) { 7 }))

    private open class FakeConnector(override val kind: BridgeKind) : BridgeConnector {
        val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
        override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()
        val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 32)
        override val events: Flow<BridgeEvent> = _events.asSharedFlow()
        var lastSecret: String? = null
        var lastProxy: Pair<String, Int>? = null
        var connectCalls = 0
        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("ok")
        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<Unit> {
            connectCalls++
            lastSecret = secret
            lastProxy = socksProxy
            _state.value = BridgeConnectionState.Connected(kind.displayName)
            return BridgeResult.Ok(Unit)
        }
        override suspend fun disconnect() { _state.value = BridgeConnectionState.Disconnected }
        override suspend fun listChats(limit: Int) = BridgeResult.Ok(emptyList<BridgeChat>())
        override suspend fun listMessages(chatId: String, limit: Int) = BridgeResult.Ok(emptyList<BridgeMessage>())
        override suspend fun sendMessage(chatId: String, text: String) = BridgeResult.Err(BridgeError.Unsupported("test"))
    }

    private class FakeWhatsApp : FakeConnector(BridgeKind.WHATSAPP), LinkedDeviceConnector {
        var lastPhonePassed: String? = null
        var qrCounter = 0
        var emitQrDuringPhonePair = false
        override suspend fun startQrPairing(account: BridgeAccount, socksProxy: Pair<String, Int>?): BridgeResult<Unit> {
            qrCounter++
            _events.tryEmit(BridgeEvent.PairingUpdated(account.id, BridgePairingEvent.QrCode("WA-QR-CODE-$qrCounter", 60)))
            return BridgeResult.Ok(Unit)
        }
        override suspend fun requestPairingCode(account: BridgeAccount, phoneNumber: String, socksProxy: Pair<String, Int>?): BridgeResult<String> {
            lastPhonePassed = phoneNumber
            if (emitQrDuringPhonePair) {
                _events.tryEmit(BridgeEvent.PairingUpdated(account.id, BridgePairingEvent.QrCode("WA-QR-BG", 60)))
            }
            return BridgeResult.Ok("ABCD-1234")
        }
        override suspend fun reconnect() = BridgeResult.Ok(Unit)
        override suspend fun unlink() = BridgeResult.Ok(Unit)
    }

    // ---- 1. Logos on cold open ----

    @Test
    fun otherAppsScreen_rendersAllLogosOnColdOpen_belowStatusBar() {
        val allLines = listOf(
            OtherAppLine("whatsapp", "WhatsApp", "", 0, false),
            OtherAppLine("signal", "Signal", "", 0, false),
            OtherAppLine("imessage", "iMessage", "", 0, false),
            OtherAppLine("google_messages", "Google Messages", "", 0, false),
            OtherAppLine("messenger", "Messenger", "", 0, false),
            OtherAppLine("instagram", "Instagram", "", 0, false),
            OtherAppLine("slack", "Slack", "", 0, false),
            OtherAppLine("x", "X", "", 0, false),
            OtherAppLine("discord", "Discord", "", 0, false),
            OtherAppLine("linkedin", "LinkedIn", "", 0, false),
            OtherAppLine("meshtastic", "Meshtastic", "", 0, true),
        )
        // Verify every drawable-backed bridge key resolves to a real drawable resource
        listOf("whatsapp", "signal", "imessage", "google_messages", "messenger", "instagram", "x", "discord").forEach { key ->
            assertNotNull("Expected drawable logo for $key", otherAppLogoResource(key))
        }

        rule.setContent {
            OtherAppsScreen(lines = allLines, onBack = {}, onOpen = {})
        }
        applyInsets()

        val backNode = rule.onNodeWithTag("kl-other-apps-back", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("Other apps header overlaps status bar", backNode.positionInRoot.y >= statusPx - 1)

        allLines.forEach { line ->
            rule.onNodeWithTag("kl-other-app-" + line.key).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("kl-other-app-logo-" + line.key, useUnmergedTree = true).assertIsDisplayed()
        }

        // Scroll back to top and capture cold-open screenshot
        rule.onNodeWithTag("kl-other-app-whatsapp").performScrollTo()
        saveShot("other-apps-cold-open-logos.png")
    }

    // ---- 2. Phone number normalization & country picker ----

    @Test
    fun normalizeBridgePhone_acceptsAllFormatsAndProducesExpectedOutputs() {
        val us = bridgeCountryByIso("US")
        val id = bridgeCountryByIso("ID")
        val gb = bridgeCountryByIso("GB")

        // US formats -> +15551234567 / 15551234567
        listOf(
            "555 123 4567",
            "(555) 123-4567",
            "[555] 123.4567",
            "+1 555 123 4567",
            "+1 (555) 123-4567",
            "1 555 123 4567",
            "001-555-123-4567",
        ).forEach { raw ->
            val r = normalizeBridgePhone(raw, us)
            assertTrue("Expected valid for '$raw', got $r", r is BridgePhoneValidation.Valid)
            val v = r as BridgePhoneValidation.Valid
            assertEquals("+15551234567", v.e164)
            assertEquals("15551234567", v.digitsOnly)
        }

        // Indonesia with leading 0 or +62 (0)
        listOf("0812-3456-7890", "812 3456 7890", "+62 812 3456 7890", "+62 (0) 812-3456-7890").forEach { raw ->
            val r = normalizeBridgePhone(raw, id)
            assertTrue("Expected valid for '$raw', got $r", r is BridgePhoneValidation.Valid)
            val v = r as BridgePhoneValidation.Valid
            assertEquals("+6281234567890", v.e164)
            assertEquals("6281234567890", v.digitsOnly)
        }

        // UK with leading 0 or (0)
        listOf("07700 900123", "+44 (0) 7700 900123").forEach { raw ->
            val r = normalizeBridgePhone(raw, gb)
            assertTrue("Expected valid for '$raw', got $r", r is BridgePhoneValidation.Valid)
            assertEquals("+447700900123", (r as BridgePhoneValidation.Valid).e164)
        }

        // Invalid numbers
        listOf("", "   ", "123", "555-1234", "555-abc-1234", "+1 555 123 456789012345").forEach { raw ->
            val r = normalizeBridgePhone(raw, us)
            assertTrue("Expected invalid for '$raw', got $r", r is BridgePhoneValidation.Invalid)
            assertTrue((r as BridgePhoneValidation.Invalid).message.contains("+1 555 123 4567"))
        }

        // WhatsAppConnector.normalizePhoneDigits rejects leading 0 and strips 00
        assertNull(WhatsAppConnector.normalizePhoneDigits("081234567890"))
        assertEquals("15551234567", WhatsAppConnector.normalizePhoneDigits("001-555-123-4567"))
        assertEquals("447700900123", WhatsAppConnector.normalizePhoneDigits("+44 (0) 7700 900123"))
    }

    @Test
    fun whatsappNumberStep_pickerValidationAndDigitsOnlyToBackend() {
        val store = newStore()
        val wa = FakeWhatsApp().apply { emitQrDuringPhonePair = true }
        val ctrl = BridgesController(
            store = store,
            blueBubbles = FakeConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            whatsapp = wa,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        ctrl.acceptWhatsAppWarning()
        ctrl.onWhatsAppPairingModeChanged(WhatsAppPairingMode.PHONE_CODE)

        rule.setContent { BridgesFlowScreen(controller = ctrl, onClose = {}) }
        applyInsets()

        // Default country is +1 US
        rule.onNodeWithTag("kl-phone-country-btn").assertIsDisplayed().assertTextContains("+1", substring = true)

        // Invalid short number -> inline error shown
        ctrl.onWhatsAppPhoneChanged("555-12")
        rule.waitForIdle()
        rule.onNodeWithTag("kl-phone-inline-error").assertIsDisplayed()
        saveShot("whatsapp-number-invalid.png")

        // Change country to Indonesia (+62) via inline picker
        rule.onNodeWithTag("kl-phone-country-btn").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-phone-country-picker").performScrollTo()
        rule.onNodeWithTag("kl-phone-country-ID").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-phone-country-btn").assertTextContains("+62", substring = true)

        // Enter local Indonesian number with leading 0 and dashes
        ctrl.onWhatsAppPhoneChanged("0812-3456-7890")
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("kl-phone-inline-error").fetchSemanticsNodes().isEmpty())
        saveShot("whatsapp-number-step.png")

        // Tap Get pairing code -> backend receives digits only, no '+', no leading 0
        rule.onNodeWithTag("kl-wa-get-code-btn").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("6281234567890", wa.lastPhonePassed)
        assertEquals("ABCD-1234", ctrl.ui.value.whatsappPairingCode)
        // QR event during PHONE_CODE did not overwrite statusMessage with QR text
        assertEquals("Enter this code in WhatsApp.", ctrl.ui.value.statusMessage)
    }

    // ---- 3. Signal connects when KeyLine embedded Tor is running (bridge Tor default OFF) ----

    @Test
    fun signalQrPairing_succeedsWhenAppTorIsRunning_andRefreshesQr() {
        val store = newStore()
        var listenerRef: SignalEventListener? = null
        var qrSeq = 0
        val fakeSignalEngine = object : SignalEngine {
            override fun startQrPairing(deviceName: String) {
                qrSeq++
                listenerRef?.onEventJson("{\"type\":\"qr\",\"code\":\"sgnl://linkdevice?uuid=test-$qrSeq\",\"timeoutSec\":180}")
            }
            override fun connect() {}
            override fun sendText(recipientId: String, isGroup: Boolean, text: String) = "{}"
            override fun sendAttachment(recipientId: String, isGroup: Boolean, data: ByteArray, mimeType: String, caption: String, isVoice: Boolean, durationSec: Int) = "{}"
            override fun markRead(recipientId: String, idsCsv: String) {}
            override fun lookupPhone(phoneNumber: String) = "{}"
            override fun close() {}
        }
        val sigConn = SignalConnector(
            store = store,
            workDir = Files.createTempDirectory("kl-sig").toFile(),
            engineFactory = SignalEngineFactory { _, _, proxyUrl, listener ->
                assertEquals("", proxyUrl)
                listenerRef = listener
                fakeSignalEngine
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        // Simulate KeyLine's embedded Tor running (default on real phone)
        val ctrl = BridgesController(
            store = store,
            blueBubbles = FakeConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            signal = sigConn,
            socksProxyProvider = { "127.0.0.1" to 9050 },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        ctrl.acceptSignalWarning()

        rule.setContent { BridgesFlowScreen(controller = ctrl, onClose = {}) }
        applyInsets()

        rule.onNodeWithTag("kl-sig-get-qr-btn").performClick()
        rule.waitForIdle()
        assertEquals("sgnl://linkdevice?uuid=test-1", ctrl.ui.value.signalQrData)
        assertNull(ctrl.ui.value.errorMessage)
        rule.onNodeWithTag("kl-sig-qr-box").assertIsDisplayed()
        rule.onNodeWithText("Refresh QR code").assertIsDisplayed()

        // Tap Refresh QR code -> emits new QR
        rule.onNodeWithTag("kl-sig-get-qr-btn").performClick()
        rule.waitForIdle()
        assertEquals("sgnl://linkdevice?uuid=test-2", ctrl.ui.value.signalQrData)
    }

    // ---- 4. Google Messages & WhatsApp QR render + refresh ----

    @Test
    fun googleMessagesAndWhatsAppQr_renderAndRefresh() {
        val store = newStore()
        val wa = FakeWhatsApp()
        var gmListener: GoogleMessagesEventListener? = null
        var gmSeq = 0
        val gmConn = GoogleMessagesConnector(
            store = store,
            engineFactory = GoogleMessagesEngineFactory { listener ->
                gmListener = listener
                object : GoogleMessagesEngine {
                    override fun setProxy(proxyUrl: String) {}
                    override fun startQrPairing() {
                        gmSeq++
                        gmListener?.onEventJson("{\"type\":\"qr\",\"data\":\"gm-pair-qr-$gmSeq\"}")
                    }
                    override fun connect(sessionJson: String) {}
                    override fun disconnect() {}
                    override fun unpair() {}
                    override fun exportSessionJson() = "{}"
                    override fun listConversationsJson(limit: Int) = "[]"
                    override fun listMessagesJson(conversationId: String, limit: Int) = "[]"
                    override fun sendText(conversationId: String, text: String) = "{}"
                    override fun sendImage(conversationId: String, data: ByteArray, mimeType: String, caption: String) = "{}"
                    override fun markRead(conversationId: String, messageId: String) {}
                    override fun close() {}
                }
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val ctrl = BridgesController(
            store = store,
            blueBubbles = FakeConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            whatsapp = wa,
            googleMessages = gmConn,
            googleMessagesAvailable = true,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        // WhatsApp QR + refresh
        ctrl.acceptWhatsAppWarning()
        rule.setContent { BridgesFlowScreen(controller = ctrl, onClose = {}) }
        applyInsets()
        rule.onNodeWithTag("kl-wa-get-qr-btn").performClick()
        rule.waitForIdle()
        assertEquals("WA-QR-CODE-1", ctrl.ui.value.whatsappQrData)
        rule.onNodeWithTag("kl-wa-qr-box").assertIsDisplayed()
        rule.onNodeWithText("Refresh QR code").assertIsDisplayed()
        rule.onNodeWithTag("kl-wa-get-qr-btn").performClick()
        rule.waitForIdle()
        assertEquals("WA-QR-CODE-2", ctrl.ui.value.whatsappQrData)

        // Google Messages QR + refresh
        ctrl.openExtraBridgeCard(BridgeKind.GOOGLE_MESSAGES)
        rule.waitForIdle()
        rule.onNodeWithTag("kl-google_messages-connect-btn").performClick()
        rule.waitForIdle()
        assertEquals("gm-pair-qr-1", ctrl.ui.value.extraBridges[BridgeKind.GOOGLE_MESSAGES]?.qrData)
        rule.onNodeWithTag("kl-gm-qr-box").assertIsDisplayed()
        rule.onNodeWithText("Refresh QR code").assertIsDisplayed()
        rule.onNodeWithTag("kl-google_messages-connect-btn").performClick()
        rule.waitForIdle()
        assertEquals("gm-pair-qr-2", ctrl.ui.value.extraBridges[BridgeKind.GOOGLE_MESSAGES]?.qrData)
    }

    // ---- 5. In-app sign-in helpers (UA, cross-domain cookies, Discord iframe localStorage) ----

    @Test
    fun bridgeSignIn_cleanUa_crossDomainCookies_andDiscordIframeFallback() {
        val defaultAndroidWv = "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        val xUa = bridgeSignInUserAgent(BridgeKind.X, defaultAndroidWv)
        assertTrue("WebView '; wv' marker must be removed", !xUa.contains("; wv"))
        val slackUa = bridgeSignInUserAgent(BridgeKind.SLACK, defaultAndroidWv)
        assertTrue("Slack should use desktop UA", slackUa.contains("X11; Linux x86_64") && !slackUa.contains("Mobile"))

        // Messenger cookies split across facebook.com and messenger.com
        val fbCookies = collectSignInCookies(BridgeKind.MESSENGER, listOf("https://m.facebook.com/login")) { url ->
            when {
                url.contains("facebook.com") -> "c_user=12345; xs=secret_xs"
                url.contains("messenger.com") -> "datr=abc_datr"
                else -> null
            }
        }
        val fbResult = bridgeSignInResult(BridgeKind.MESSENGER, fbCookies)
        assertNotNull(fbResult)
        assertTrue(fbResult!!.secret.contains("\"c_user\":\"12345\""))
        assertTrue(fbResult.secret.contains("\"xs\":\"secret_xs\""))
        assertTrue(fbResult.secret.contains("\"datr\":\"abc_datr\""))

        // X cookies on twitter.com
        val xCookies = collectSignInCookies(BridgeKind.X, emptyList()) { url ->
            if (url.contains("twitter.com")) "auth_token=tok1; ct0=csrf1" else null
        }
        assertEquals("auth_token=tok1; ct0=csrf1", bridgeSignInResult(BridgeKind.X, xCookies)?.secret)

        // Discord script has iframe localStorage fallback
        val discordJs = bridgeStoredValueScript(BridgeKind.DISCORD)!!
        assertTrue("Discord script must include iframe fallback", discordJs.contains("createElement('iframe')"))
    }

    @Test
    fun backFromBridgeOpenedByOtherApps_closesInsteadOfShowingBridgesHub() {
        val store = newStore()
        val wa = FakeWhatsApp()
        val ctrl = BridgesController(
            store = store,
            blueBubbles = FakeConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            whatsapp = wa,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        var closed = 0
        // Other apps opens one bridge directly (closeOnBack = true).
        ctrl.startWhatsAppFromAddContact()
        rule.setContent { BridgesFlowScreen(controller = ctrl, onClose = { closed++ }, closeOnBack = true) }
        applyInsets()
        rule.onNodeWithTag("kl-wa-warn-back").performClick()
        rule.waitForIdle()
        assertEquals("Back should return to Other apps", 1, closed)
        assertTrue(
            "Back must not land on the Bridges hub",
            rule.onAllNodesWithTag("kl-bridge-card-whatsapp").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun signInResult_isHandedToBridgeConnect_beforeCookiesAreCleared() {
        val store = newStore()
        val x = FakeConnector(BridgeKind.X)
        val ctrl = BridgesController(
            store = store,
            blueBubbles = FakeConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            x = x,
            xAvailable = true,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        ctrl.openExtraBridgeCard(BridgeKind.X)
        // Same order as BridgePhoneSignIn: store the captured sign-in, then connect.
        ctrl.onExtraSecretChanged(BridgeKind.X, "auth_token=tok1; ct0=csrf1")
        ctrl.connectExtraBridge(BridgeKind.X)
        assertEquals("auth_token=tok1; ct0=csrf1", x.lastSecret)
        assertEquals(1, x.connectCalls)
        assertNull(x.lastProxy)
    }
}

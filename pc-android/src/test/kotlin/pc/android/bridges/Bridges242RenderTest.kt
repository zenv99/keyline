package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.bridges.ui.BridgedChatsScreen
import pc.android.bridges.ui.BridgedConversationScreen
import pc.android.bridges.ui.BridgesHubScreen
import pc.android.bridges.ui.BridgesRoute
import pc.android.bridges.ui.BridgesUiState
import pc.android.bridges.ui.WhatsAppLinkScreen
import pc.android.bridges.ui.WhatsAppPairingMode
import pc.android.bridges.ui.WhatsAppWarningScreen
import pc.android.home.KeylineTheme
import pc.android.ui.PcTheme
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMediaKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.MessageDeliveryStatus
import java.io.File

/**
 * Dark-theme Compose renders for the KeyLine Bridges screens (WhatsApp + iMessage + Signal).
 * Writes PNGs only when PC_SCREENSHOT_DIR is set; otherwise verifies each screen composes cleanly.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class Bridges242RenderTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun show(body: @Composable () -> Unit) = rule.setContent {
        PcTheme(dark = true, dynamic = false) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                KeylineTheme { body() }
            }
        }
    }

    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {
            val cv = android.graphics.Canvas(bmp)
            v.draw(cv)
        }
        File(out, "242-dark-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun r1_hub_screen() {
        show {
            BridgesHubScreen(
                state = BridgesUiState(whatsappAvailable = true),
                onBack = {},
                onOpenImessage = {},
                onOpenImessageSetup = {},
                onOpenWhatsApp = {},
                onOpenWhatsAppSetup = {},
            )
        }
        rule.onNodeWithTag("kl-bridges-hub").assertIsDisplayed()
        capture("1-hub")
    }

    @Test
    fun r2_whatsapp_warning_screen() {
        show {
            WhatsAppWarningScreen(onBack = {}, onContinue = {})
        }
        rule.onNodeWithTag("kl-wa-warning").assertIsDisplayed()
        capture("2-wa-warning")
    }

    @Test
    fun r3_whatsapp_qr_screen() {
        show {
            WhatsAppLinkScreen(
                state = BridgesUiState(
                    route = BridgesRoute.WhatsAppLink,
                    activeKind = BridgeKind.WHATSAPP,
                    whatsappUseTorProxy = true,
                    whatsappPairingMode = WhatsAppPairingMode.QR,
                    whatsappQrData = "2@example-demo-qr-payload-not-a-real-session",
                    statusMessage = "Scan this code in WhatsApp.",
                ),
                onBack = {},
                onModeChange = {},
                onPhoneChange = {},
                onTorChange = {},
                onStartQr = {},
                onRequestCode = {},
                onReconnect = {},
                onOpenChats = {},
                onUnlink = {},
            )
        }
        rule.onNodeWithTag("kl-wa-qr-box").assertIsDisplayed()
        capture("3-wa-qr")
    }

    @Test
    fun r4_whatsapp_phone_code_screen() {
        show {
            WhatsAppLinkScreen(
                state = BridgesUiState(
                    route = BridgesRoute.WhatsAppLink,
                    activeKind = BridgeKind.WHATSAPP,
                    whatsappUseTorProxy = true,
                    whatsappPairingMode = WhatsAppPairingMode.PHONE_CODE,
                    whatsappPhoneInput = "+15555550199",
                    whatsappPairingCode = "ABCD-1234",
                    statusMessage = "Enter this code in WhatsApp.",
                ),
                onBack = {},
                onModeChange = {},
                onPhoneChange = {},
                onTorChange = {},
                onStartQr = {},
                onRequestCode = {},
                onReconnect = {},
                onOpenChats = {},
                onUnlink = {},
            )
        }
        rule.onNodeWithTag("kl-wa-pairing-code").assertIsDisplayed()
        capture("4-wa-phone-code")
    }

    @Test
    fun r5_whatsapp_chats_screen() {
        val acc = BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "15550001111@s.whatsapp.net", true)
        val chats = listOf(
            BridgeChat("15559998888@s.whatsapp.net", acc.id, BridgeKind.WHATSAPP, "Sam", "15559998888@s.whatsapp.net", "See you at 6", 2000L, isGroup = false),
            BridgeChat("1203630001@g.us", acc.id, BridgeKind.WHATSAPP, "Family Chat", "1203630001@g.us", "[Voice message · 0:08]", 1900L, isGroup = true),
        )
        show {
            BridgedChatsScreen(
                state = BridgesUiState(
                    route = BridgesRoute.ChatList,
                    activeKind = BridgeKind.WHATSAPP,
                    whatsappAccount = acc,
                    whatsappConnectionState = BridgeConnectionState.Connected("WhatsApp"),
                    whatsappChats = chats,
                ),
                onBack = {},
                onOpenSettings = {},
                onRefresh = {},
                onOpenChat = {},
            )
        }
        rule.onNodeWithTag("kl-bridges-chats").assertIsDisplayed()
        capture("5-wa-chats")
    }

    @Test
    fun r6_whatsapp_conversation_screen() {
        val acc = BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "15550001111@s.whatsapp.net", true)
        val chat = BridgeChat("1203630001@g.us", acc.id, BridgeKind.WHATSAPP, "Family Chat", "1203630001@g.us", "[Voice message · 0:08]", 2000L, isGroup = true)
        val msgs = listOf(
            BridgeMessage("m1", chat.id, acc.id, BridgeKind.WHATSAPP, "Alex", "Are we still on for dinner?", 1000L, isFromMe = false),
            BridgeMessage("m2", chat.id, acc.id, BridgeKind.WHATSAPP, "You", "Yes, on my way now", 1200L, isFromMe = true, status = MessageDeliveryStatus.READ),
            BridgeMessage("m3", chat.id, acc.id, BridgeKind.WHATSAPP, "Sam", "Here is the entrance", 1400L, isFromMe = false, mediaKind = BridgeMediaKind.IMAGE, mediaId = "img-1"),
            BridgeMessage("m4", chat.id, acc.id, BridgeKind.WHATSAPP, "You", "[Voice message · 0:08]", 1600L, isFromMe = true, status = MessageDeliveryStatus.DELIVERED, mediaKind = BridgeMediaKind.VOICE, mediaDurationSec = 8),
        )
        show {
            BridgedConversationScreen(
                state = BridgesUiState(
                    route = BridgesRoute.Conversation(chat.id),
                    activeKind = BridgeKind.WHATSAPP,
                    whatsappAccount = acc,
                    whatsappConnectionState = BridgeConnectionState.Connected("WhatsApp"),
                    whatsappChats = listOf(chat),
                    whatsappMessagesByChat = mapOf(chat.id to msgs),
                ),
                onBack = {},
                onComposerChange = {},
                onSend = {},
                onPickImage = {},
                onPickVoice = {},
            )
        }
        rule.onNodeWithTag("kl-bridges-conversation").assertIsDisplayed()
        capture("6-wa-conversation")
    }

    @Test
    fun r7_signal_warning_screen() {
        show {
            pc.android.bridges.ui.SignalWarningScreen(onBack = {}, onContinue = {})
        }
        rule.onNodeWithTag("kl-sig-warning").assertIsDisplayed()
        capture("7-signal-warning")
    }

    @Test
    fun r8_signal_qr_screen() {
        show {
            pc.android.bridges.ui.SignalLinkScreen(
                state = BridgesUiState(
                    route = BridgesRoute.SignalLink,
                    activeKind = BridgeKind.SIGNAL,
                    signalAvailable = true,
                    signalUseTorProxy = true,
                    signalQrData = "sgnl://linkdevice?uuid=example-demo-not-real&pub_key=example",
                    statusMessage = "Scan this code in Signal.",
                ),
                onBack = {},
                onTorChange = {},
                onStartQr = {},
                onReconnect = {},
                onOpenChats = {},
                onUnlink = {},
            )
        }
        rule.onNodeWithTag("kl-sig-qr-box").assertIsDisplayed()
        capture("8-signal-qr")
    }
}

package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.bridges.ui.BridgedConversationScreen
import pc.android.bridges.ui.BridgesRoute
import pc.android.bridges.ui.BridgesUiState
import pc.android.bridges.ui.KeylineBridgeInvite
import pc.android.home.KeylineTheme
import pc.android.ui.PcTheme
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.MessageDeliveryStatus
import java.io.File

/** Dark-theme pictures of a bridged chat before and after tapping "Invite to KeyLine". Made-up names only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class BridgesInvite236RenderTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val link = "https://keyline.tech/c#F/aHR0cHM6Ly9leGFtcGxlLmludmFsaWQvYSNtYWRlLXVwLWFkZHJlc3M"

    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun whatsappConversationBeforeAndAfterInviteTap() {
        val acc = BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "linked", true)
        val chat = BridgeChat("sam-chat", acc.id, BridgeKind.WHATSAPP, "Sam", "sam-chat", "See you Saturday", 2000L)
        val msgs = listOf(
            BridgeMessage("m1", chat.id, acc.id, BridgeKind.WHATSAPP, "Sam", "Are we still on for Saturday?", 1000L, isFromMe = false),
            BridgeMessage("m2", chat.id, acc.id, BridgeKind.WHATSAPP, "You", "Yes, see you Saturday", 1200L, isFromMe = true, status = MessageDeliveryStatus.READ),
        )
        var sends = 0
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var st by remember {
                            mutableStateOf(
                                BridgesUiState(
                                    route = BridgesRoute.Conversation(chat.id),
                                    activeKind = BridgeKind.WHATSAPP,
                                    whatsappAccount = acc,
                                    whatsappConnectionState = BridgeConnectionState.Connected("WhatsApp"),
                                    whatsappChats = listOf(chat),
                                    whatsappMessagesByChat = mapOf(chat.id to msgs),
                                ),
                            )
                        }
                        BridgedConversationScreen(
                            state = st,
                            onBack = {},
                            onComposerChange = { st = st.copy(composerText = it) },
                            onSend = { sends++ },
                            onPickImage = {},
                            onPickVoice = {},
                            onInvite = { st = st.copy(composerText = KeylineBridgeInvite.append(st.composerText, link)) },
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("kl-bridges-invite-btn").assertIsDisplayed()
        capture("invite-1-before-tap.png")
        rule.onNodeWithTag("kl-bridges-invite-btn").performClick()
        rule.waitForIdle()
        capture("invite-2-after-tap.png")
        assertEquals(0, sends)
    }
}

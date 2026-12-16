package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.ui.PcTheme
import java.io.File

/** JMP call screens: behaviour checks, plus screenshots (outgoing, incoming, in call, keypad, error) when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class JmpCallRenderBase(private val w: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val t0 = 1_800_000_000_000L
    private val log = mutableListOf<String>()
    private fun show(call: JmpCall, keypad: Boolean = false) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            JmpCallScreen(call, onAccept = { log += "accept" }, onDecline = { log += "decline" }, onHangUp = { log += "hangup" },
                onMute = { log += "mute:$it" }, onSpeaker = { log += "speaker:$it" }, onDigit = { log += "digit:$it" }, onClose = { log += "close" },
                startWithKeypad = keypad, nowMs = { t0 + 83_000 })
        } } }
    }
    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val o = out ?: return
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(o, "jmpcall-$w-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun call(state: JmpCall.State, outgoing: Boolean = true, error: String? = null, muted: Boolean = false, speaker: Boolean = false) =
        JmpCall("s1", "+13055550142", outgoing, state, muted, speaker, if (state == JmpCall.State.ACTIVE) t0 else null, error)

    private fun common() {
        rule.onNodeWithText("By JMP").assertExists()
        rule.onNodeWithTag("kl-jmp-call-notice").assertTextEquals(PhoneLinkCopy.JMP_NOT_E2E)
    }

    @Test fun c1_outgoing_calling() { show(call(JmpCall.State.CALLING)); common()
        rule.onNodeWithTag("kl-jmp-call-status").assertTextEquals(PhoneLinkCopy.CALL_CALLING)
        rule.onNodeWithTag("kl-jmp-call-number").assertTextEquals("+1 (305) 555-0142".let { JmpAddress.pretty("+13055550142") })
        capture("1-outgoing-calling")
        rule.onNodeWithTag("kl-jmp-call-hangup").performClick(); assertEquals(listOf("hangup"), log) }
    @Test fun c2_outgoing_ringing() { show(call(JmpCall.State.RINGING_OUT)); common(); capture("2-outgoing-ringing") }
    @Test fun c3_incoming() { show(call(JmpCall.State.INCOMING, outgoing = false)); common()
        rule.onNodeWithTag("kl-jmp-call-status").assertTextEquals(PhoneLinkCopy.CALL_INCOMING)
        rule.onNodeWithTag("kl-jmp-call-mute").assertDoesNotExist()
        capture("3-incoming")
        rule.onNodeWithTag("kl-jmp-call-answer").performClick(); rule.onNodeWithTag("kl-jmp-call-decline").performClick()
        assertEquals(listOf("accept", "decline"), log) }
    @Test fun c4_in_call() { show(call(JmpCall.State.ACTIVE, speaker = true)); common()
        rule.onNodeWithTag("kl-jmp-call-status").assertTextEquals("1:23")
        capture("4-in-call")
        rule.onNodeWithTag("kl-jmp-call-mute").performClick(); rule.onNodeWithTag("kl-jmp-call-speaker").performClick()
        assertEquals(listOf("mute:true", "speaker:false"), log) }
    @Test fun c5_in_call_muted() { show(call(JmpCall.State.ACTIVE, muted = true)); capture("5-in-call-muted") }
    @Test fun c6_keypad() { show(call(JmpCall.State.ACTIVE), keypad = true); common()
        rule.onNodeWithTag("kl-jmp-key-1").performClick(); rule.onNodeWithTag("kl-jmp-key-hash").performClick()
        rule.onNodeWithTag("kl-jmp-call-typed").assertTextEquals("1#")
        assertEquals(listOf("digit:1", "digit:#"), log)
        capture("6-keypad") }
    @Test fun c7_error() { show(call(JmpCall.State.FAILED, error = "JMP did not accept the call")); common()
        rule.onNodeWithTag("kl-jmp-call-error").assertTextEquals("JMP did not accept the call")
        rule.onNodeWithTag("kl-jmp-call-hangup").assertDoesNotExist()
        capture("7-error")
        rule.onNodeWithTag("kl-jmp-call-close").performClick(); assertEquals(listOf("close"), log) }
    @Test fun c8_mic_off_error() { show(call(JmpCall.State.FAILED, error = PhoneLinkCopy.CALL_MIC_OFF)); capture("8-error-mic-off") }
    @Test fun c9_ended() { show(call(JmpCall.State.ENDED, outgoing = false, error = "Missed call")); rule.onNodeWithTag("kl-jmp-call-status").assertTextEquals("Missed call"); capture("9-missed") }
    @Test fun d1_thread_call_button() {
        val now = System.currentTimeMillis()
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            JmpThreadScreen("+13055550142", listOf(JmpText("1", "+13055550142", false, "Call me when you can", now - 60_000, JmpText.State.RECEIVED)),
                JmpClient.Status.ONLINE, {}, {}, {}, onCall = { log += "call" })
        } } } }
        capture("10-thread-call-button")
        rule.onNodeWithTag("kl-jmp-call").performClick(); assertEquals(listOf("call"), log)
    }
    @Test fun d2_texts_call_new_number() {
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            JmpTextsScreen(emptyList(), JmpClient.Status.ONLINE, {}, {}, onCall = { log += "call:$it" })
        } } } }
        rule.onNodeWithTag("kl-jmp-new-number").performTextInput("305 555 0142")
        capture("11-texts-call-number")
        rule.onNodeWithTag("kl-jmp-new-call").performClick(); assertEquals(listOf("call:+13055550142"), log)
    }
}

@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class JmpCallRender320 : JmpCallRenderBase("w320")
@Config(sdk = [34], qualifiers = "w360dp-h740dp-night-xhdpi") class JmpCallRender360 : JmpCallRenderBase("w360")

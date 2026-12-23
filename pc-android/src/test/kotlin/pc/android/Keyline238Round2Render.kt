package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme
import java.io.File

/** 2.2.38 round 2 renders (Robolectric, not a phone): Refer a friend, the sign-up code step, Move a number here, a blocked text. Made-up 555 numbers. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Keyline238Round2RenderBase(private val tag: String, private val night: Boolean) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val noop = LinkOpener { }
    private val tel = JmpTel("+15555550142", "(555) 555-0142", "Example, ST")

    private fun show(name: String, body: @Composable () -> Unit) {
        rule.setContent { PcTheme(dark = night, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme { body() } } } }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        assertTrue(v.width > 0 && v.height > 0)
        if (out == null) return
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "r2-" + name + "-" + tag + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun refer_a_friend() = show("refer") { Column(Modifier.padding(16.dp)) { ReferFriendCard("BQ2WXYZA") } }

    @Test fun signup_code_step() {
        val s = JmpXml.parseCommand("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' status='executing'><actions execute='next'><next/></actions>" +
            "<x xmlns='jabber:x:data' type='form'><title>Activate JMP</title><field var='code' type='text-single' label='Referral code?'></field></x></command>")
        show("signup-code") { GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {}, run = { _, _, _ -> error("preview") },
            savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, previewStep = s) }
    }

    @Test fun move_a_number_here() = show("move-choice") { MoveChoiceScreen(onBack = {}, onReplace = {}) }

    @Test fun blocked_text() {
        val texts = listOf(JmpText("f1", "+15555550177", true, "Hi, it's me", 1L, JmpText.State.FAILED))
        show("blocked-text") { JmpThreadScreen("+15555550177", texts, JmpClient.Status.ONLINE, {}, {}, {}, lineLabel = "(555) 555-0142",
            failReasons = mapOf("f1" to JmpSendFail.Reason(JmpSendFail.Kind.NEW_NUMBER, "Please contact support to create a subaccount"))) }
    }
}

@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class Keyline238Round2RenderDark : Keyline238Round2RenderBase("dark", true)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-notnight-xxhdpi") class Keyline238Round2RenderLight : Keyline238Round2RenderBase("light", false)

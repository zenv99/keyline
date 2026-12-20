package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme
import java.io.File

/** 2.2.22 vc458: one-screen registration renders (Robolectric, not a phone). PNGs written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class GnRegister458RenderBase(private val w: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val noop = LinkOpener { }
    private val sample = listOf(JmpTel("+18065550142", "(806) 555-0142", "Amarillo, TX"), JmpTel("+18065550187", "(806) 555-0187", "Amarillo, TX"),
        JmpTel("+18065550203", "(806) 555-0203", "Lubbock, TX"), JmpTel("+18065550219", "(806) 555-0219", "Lubbock, TX"))
    private fun show(move: Boolean) = rule.setContent {
        var m by remember { mutableStateOf(move) }
        var email by remember { mutableStateOf("me@example.com") }
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            GnPickScreen(
                search = { sample }, country = "US", region = "TX", areaCode = "806",
                onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {}, opener = noop,
                hideBring = true, hideBrowse = m,
                extraTop = { GnRegModeToggle(m) { m = it } },
                extraBottom = { GnRegForm(move = m, picked = if (m) null else sample[0], unlocked = false, working = false, error = null,
                    errorCode = null, submitted = false, email = email, onEmail = { email = it }, onSubmit = {},
                    onCode = { PhoneLinkLicense.Result.Invalid("") }, onShareLog = null) },
            )
        } } }
    }
    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "gnreg-$w-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun r1_new_number() {
        show(false)
        rule.onNodeWithTag("kl-reg-mode-new").assertExists()
        rule.onNodeWithTag("kl-reg-selected").assertExists()
        rule.onNodeWithTag("kl-reg-name").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-reg-email").assertExists()
        capture("1-get-a-new-number")
    }
    @Test fun r2_move_number() {
        GnRegMemory.moveTel = "+12125550199"; GnRegMemory.pin = "1234"; GnRegMemory.accountNo = ""
        show(true)
        rule.onNodeWithTag("kl-reg-pin-help").assertExists()
        rule.onNodeWithTag("kl-reg-pin").assertExists()
        rule.onNodeWithTag("kl-reg-selected").assertDoesNotExist()
        capture("2-move-my-number")
        GnRegMemory.moveTel = ""; GnRegMemory.pin = ""
    }
}

@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class GnRegister458Render360 : GnRegister458RenderBase("w360")
@Config(sdk = [34], qualifiers = "w360dp-h1400dp-night-xxhdpi") class GnRegister458RenderTall : GnRegister458RenderBase("tall")

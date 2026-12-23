package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpRuntime
import pc.android.phonelink.jmp.JmpSharedLine
import pc.android.phonelink.jmp.SharedLineInvite
import pc.android.ui.PcTheme
import java.io.File

/**
 * KeyLine 2.2.40 renders (Robolectric, not a phone): the share card, Stop sharing and its confirmation, a refused share code.
 * Made-up number and made-up sign-in only. Pictures are written only when PC_SCREENSHOT_DIR is set; otherwise these just check the screens exist.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Keyline240ShareRenderBase(private val tag: String, private val font: Float, private val dark: Boolean = true) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private fun show(body: @Composable () -> Unit) = rule.setContent {
        val d = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font)) {
            PcTheme(dark = dark, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme { body() } } }
        }
    }
    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {
            val cv = android.graphics.Canvas(bmp); v.draw(cv)
            val roots = runCatching { val g = Class.forName("android.view.WindowManagerGlobal"); val inst = g.getMethod("getInstance").invoke(null)
                val f = g.getDeclaredField("mViews"); f.isAccessible = true; @Suppress("UNCHECKED_CAST") (f.get(inst) as List<android.view.View>) }.getOrDefault(emptyList())
            roots.filter { it !== v && it.width > 0 }.forEach { d ->
                cv.drawColor(0x99000000.toInt())
                cv.save(); cv.translate((v.width - d.width) / 2f, (v.height - d.height) / 2f); d.draw(cv); cv.restore()
            }
        }
        File(out, "240-$tag-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val code = JmpSharedLine.encode(SharedLineInvite("line@example.org", "made-up-Pw-0000", "+15555550142", "Front desk"))

    private fun menu(onStop: (suspend () -> JmpClient.PasswordChangeResult)?) = show {
        JmpMenuScreen(onRun = { _, _ -> }, loadList = { emptyList() }, onBack = {}, shareLineCode = code, onStopSharing = onStop)
    }

    @Test fun r1_share_screen() {
        menu { JmpClient.PasswordChangeResult.DONE }
        rule.onNodeWithTag("kl-jmp-share-card").performScrollTo().assertExists(); rule.onNodeWithTag("kl-jmp-stop-sharing").performScrollTo().assertExists()
        capture("1-share")
    }
    @Test fun r2_stop_sharing_confirmation() {
        menu { JmpClient.PasswordChangeResult.DONE }
        rule.onNodeWithTag("kl-jmp-stop-sharing").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-stop-confirm").assertExists(); rule.onNodeWithTag("kl-jmp-stop-yes").assertExists()
        capture("2-stop-sharing-confirm")
    }
    @Test fun r3_stop_sharing_done() {
        menu { JmpClient.PasswordChangeResult.DONE }
        rule.onNodeWithTag("kl-jmp-stop-sharing").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-stop-yes").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-stop-msg").performScrollTo().assertTextEquals(PhoneLinkCopy.STOP_SHARING_DONE)
        capture("3-stop-sharing-done")
    }
    @Test fun r4_refused_share_code() {
        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        show {
            JmpActivateScreen(license = active, onGetPhoneLink = {}, onMoveNumber = {}, onBack = {},
                lines = listOf(JmpLineUi("p1", "+1 (555) 555-0142", "line@example.org", onOpen = {})), onAddNumber = {}, onJoinSharedLine = { _, _ -> true })
        }
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextInput(code.dropLast(9))   // a cut-off code
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-join-shared-error", useUnmergedTree = true).performScrollTo().assertTextEquals(PhoneLinkCopy.JOIN_SHARED_BAD)
        capture("4-refused-code")
    }
    @Test fun r5_join_review() {
        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        show {
            JmpActivateScreen(license = active, onGetPhoneLink = {}, onMoveNumber = {}, onBack = {},
                lines = emptyList(), onAddNumber = {}, onJoinSharedLine = { _, _ -> true })
        }
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextInput(code)
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-join-shared-review").performScrollTo().assertExists()
        capture("5-join-review")
    }
    @Test fun r6_stop_sharing_confirmation_unknown_origin() {
        show { JmpMenuScreen(onRun = { _, _ -> }, loadList = { emptyList() }, onBack = {}, shareLineCode = code, onStopSharing = { JmpClient.PasswordChangeResult.DONE }, stopSharingOriginUnknown = true) }
        rule.onNodeWithTag("kl-jmp-stop-sharing").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-stop-origin-warn").assertTextEquals(PhoneLinkCopy.STOP_SHARING_Q_UNKNOWN)
        capture("6-stop-sharing-confirm-unknown-origin")
    }

    // ---- round 4: replace flow pictures ----
    private val rcode = JmpSharedLine.encode(SharedLineInvite("desk@jabber.fr", "made-up-Pw-0000", "+15555550142", "Front desk"))

    private fun replaceReview(latch: java.util.concurrent.CountDownLatch?, answer: Boolean, result: JmpRuntime.ReplaceResult) {
        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        show {
            JmpActivateScreen(license = active, onGetPhoneLink = {}, onMoveNumber = {}, onBack = {},
                lines = listOf(JmpLineUi("p1", "+1 (555) 555-0142", "desk@jabber.fr", onOpen = {})), onAddNumber = {},
                savedLineJids = listOf("desk@jabber.fr"),
                onJoinSharedLine = { _, _ -> latch?.await(20, java.util.concurrent.TimeUnit.SECONDS); JmpRuntime.lastReplaceResult = result; answer })
        }
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextInput(rcode)
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-join-shared-replace-check").performScrollTo().performClick(); rule.waitForIdle()
    }

    @Test fun r7_replace_checking() {
        val latch = java.util.concurrent.CountDownLatch(1)
        replaceReview(latch, true, JmpRuntime.ReplaceResult.REPLACED)
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-pl-join-shared-checking").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-pl-join-shared-checking").performScrollTo().assertTextEquals(PhoneLinkCopy.JOIN_SHARED_CHECKING)
        rule.onNodeWithTag("kl-pl-join-shared-cancel").assertIsNotEnabled()
        capture("7-replace-checking")
        latch.countDown()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-pl-join-shared-ok").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun replaceAnswer(answer: Boolean, result: JmpRuntime.ReplaceResult, expect: String, name: String) {
        replaceReview(null, answer, result)
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-pl-join-shared-ok").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-pl-join-shared-ok").performScrollTo().assertTextEquals(expect)
        capture(name)
    }

    @Test fun r8_replace_not_checked() = replaceAnswer(false, JmpRuntime.ReplaceResult.NOT_CHECKED, PhoneLinkCopy.JOIN_SHARED_NOT_CHECKED, "8-replace-not-checked")
    @Test fun r9_replace_refused() = replaceAnswer(false, JmpRuntime.ReplaceResult.REFUSED, PhoneLinkCopy.JOIN_SHARED_NOT_REPLACED, "9-replace-refused")
    @Test fun r10_replace_success() = replaceAnswer(true, JmpRuntime.ReplaceResult.REPLACED, PhoneLinkCopy.JOIN_SHARED_ADDED, "10-replace-success")
    @Test fun r11_replace_same() = replaceAnswer(false, JmpRuntime.ReplaceResult.SAME, PhoneLinkCopy.JOIN_SHARED_SAME, "11-replace-same")
}

@org.robolectric.annotation.Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class Keyline240ShareRenderDark : Keyline240ShareRenderBase("dark", 1.0f)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "w360dp-h780dp-notnight-xxhdpi") class Keyline240ShareRenderLight : Keyline240ShareRenderBase("light", 1.0f, dark = false)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class Keyline240ShareRenderNarrowLarge : Keyline240ShareRenderBase("320-large", 1.5f)

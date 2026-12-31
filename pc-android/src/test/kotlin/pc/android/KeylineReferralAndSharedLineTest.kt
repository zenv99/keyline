package pc.android

import android.graphics.Bitmap
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineColors
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeylineReferralAndSharedLineTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val before = File("/tmp/keyline-capture-before").exists()
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(
        PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L),
        now, pc.license.PremiumLicense.publicKeyOf(seed))

    private fun capture(name: String, scrollTo: String? = null) {
        rule.waitForIdle()
        val d = rule.activity.resources.displayMetrics.density
        rule.runOnUiThread {
            val wi = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (24 * d).toInt()))
                .build()
            for (v in android.view.inspector.WindowInspector.getGlobalWindowViews()) androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, wi)
        }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        if (scrollTo != null) { rule.onNodeWithTag(scrollTo).performScrollTo(); rule.waitForIdle() }
        val v: View = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {
            val c = android.graphics.Canvas(bmp)
            v.draw(c)
            c.drawRect(0f, 0f, v.width.toFloat(), 48 * d, android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
            c.drawText("9:41", 16 * d, 31 * d, paint)
        }
        val dir = System.getenv("KEYLINE_SCREENSHOT_DIR")
        if (dir != null) {
            File(dir).mkdirs()
            File(dir, name + if (before) "-before.png" else "-after.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun layout(tag: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(out) }
        return out.single()
    }

    private fun clipboard() = rule.activity.getSystemService(android.content.ClipboardManager::class.java)

    private fun setup(onRefer: () -> Unit = {}) {
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    lines = listOf(JmpLineUi("primary", "+1 202-555-0199", "alex@example.com", onOpen = {})),
                    onRefer = onRefer, onJoinSharedLine = { _, _ -> joined++; true })
            }
        }
    }
    private var joined = 0

    @Test fun referral_codes_stay_on_one_line() {
        rule.setContent {
            KeylineTheme {
                Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().padding(16.dp)) {
                    ReferFriendCard("BRWZXGIQ", listOf("7K3M9P2Q", "BQ2WXYZA"))
                }
            }
        }
        capture("refer-a-friend")
        if (before) return
        for ((tag, code) in listOf("kl-jmp-refer-code-0" to "BRWZXGIQ", "kl-jmp-refer-onetime-0" to "7K3M9P2Q", "kl-jmp-refer-onetime-1" to "BQ2WXYZA")) {
            val l = layout(tag)
            assertEquals(code, l.layoutInput.text.text)
            assertEquals(tag, 1, l.lineCount)
            assertFalse(l.isLineEllipsized(0))
            val n = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val width = rule.activity.window.decorView.width
            assertTrue(tag + " extends past the screen", n.positionOnScreen.x >= 0 && n.positionOnScreen.x + n.size.width <= width)
            assertTrue(tag, l.size.width >= l.getLineRight(0) - 1)
        }
        for (i in 0..1) {
            val code = rule.onNodeWithTag("kl-jmp-refer-onetime-" + i, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val copy = rule.onNodeWithTag("kl-jmp-refer-onetime-copy-" + i).fetchSemanticsNode().boundsInRoot
            assertTrue(code.right <= copy.left)
            assertEquals(layout("kl-jmp-refer-onetime-" + i).size.width.toFloat(), code.width, 1f)
        }
        val d = rule.activity.resources.displayMetrics.density
        assertTrue(rule.onNodeWithTag("kl-jmp-refer-native").fetchSemanticsNode().positionOnScreen.y >= 48 * d)
        rule.onNodeWithTag("kl-jmp-refer-onetime-copy-0").performClick()
        assertEquals("7K3M9P2Q", clipboard().primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test fun long_referral_codes_stay_on_one_line() {
        val long = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        rule.setContent {
            KeylineTheme { Column(Modifier.padding(16.dp)) { ReferFriendCard(long, listOf(long)) } }
        }
        if (before) return
        assertEquals(1, layout("kl-jmp-refer-code-0").lineCount)
        assertEquals(1, layout("kl-jmp-refer-onetime-0").lineCount)
        rule.onNodeWithTag("kl-jmp-refer-onetime-scroll-0").performTouchInput { swipeLeft() }
        rule.onNodeWithTag("kl-jmp-refer-onetime-copy-0").performClick()
        assertEquals(long, clipboard().primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test fun refer_a_friend_is_at_top_of_setup() {
        var clicked = 0
        setup { clicked++ }
        capture("setup-referral")
        if (before) return
        val refer = rule.onNodeWithTag("kl-pl-refer").assertIsDisplayed().fetchSemanticsNode()
        val lines = rule.onNodeWithTag("kl-pl-lines").fetchSemanticsNode()
        assertTrue(refer.positionOnScreen.y + refer.size.height <= lines.positionOnScreen.y)
        val d = rule.activity.resources.displayMetrics.density
        assertTrue(refer.positionOnScreen.y >= 48 * d)
        rule.onNodeWithTag("kl-pl-refer").assertTextContains("Refer a friend · get a free month").performClick()
        assertEquals(1, clicked)
        rule.onAllNodesWithTag("kl-pl-refer").assertCountEquals(1)
    }

    @Test fun shared_line_code_is_an_editable_field_and_accepts_paste() {
        setup()
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick()
        capture("shared-line", "kl-pl-join-shared-card")
        if (before) return
        val field = rule.onNodeWithTag("kl-pl-join-shared-input")
        field.performScrollTo().performClick().assertIsFocused()
        field.assert(hasSetTextAction()).assertIsEnabled()

        rule.onAllNodesWithText("Paste the code.", useUnmergedTree = true).assertCountEquals(1)
        val hint = rule.onNodeWithTag("kl-pl-join-shared-hint", useUnmergedTree = true).assertTextEquals("Paste the code.")
        hint.assert(hasClickAction().not())
        rule.onNode(hasTestTag("kl-pl-join-shared-hint") and hasAnyAncestor(hasTestTag("kl-pl-join-shared-card"))).assertDoesNotExist()
        val heading = rule.onNodeWithTag("kl-pl-join-shared-toggle").fetchSemanticsNode().boundsInRoot
        val hb = hint.fetchSemanticsNode().boundsInRoot
        val card = rule.onNodeWithTag("kl-pl-join-shared-card").fetchSemanticsNode().boundsInRoot
        assertTrue(heading.top <= hb.top && hb.bottom <= heading.bottom + 1f)
        assertTrue(hb.bottom <= card.top + 1f)

        field.performTextInput("abcDEF123")
        field.assertTextContains("abcDEF123")
        field.performTextClearance()
        val shared = JmpSharedLine.encode(SharedLineInvite("alex@example.com", "test-password", "+12025550199", "Team"))
        rule.runOnUiThread { clipboard().setPrimaryClip(android.content.ClipData.newPlainText("code", shared)) }
        field.performScrollTo().performClick()
        field.performSemanticsAction(SemanticsActions.PasteText)
        rule.waitForIdle()
        field.assertTextContains(shared)
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-review").assertExists()
        assertEquals(0, joined)
        val d = rule.activity.resources.displayMetrics.density
        assertTrue(rule.onNodeWithTag("kl-pl-join-shared-review").fetchSemanticsNode().positionOnScreen.y >= 48 * d)
    }
}

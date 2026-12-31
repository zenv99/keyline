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
class KeylineSetupLayoutTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val before = File("/tmp/keyline-setup-before").exists()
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
        rule.onNode(hasText("Refer a friend · get a free month") and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(out) }
        return out.single()
    }

    private val calls = mutableListOf<String>()

    private fun show(mode: String) {
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(
                    license = if (mode == "new") null else active,
                    onGetPhoneLink = { calls += "unlock" },
                    onMoveNumber = { calls += "port" },
                    onBack = {},
                    opener = LinkOpener {},
                    onGetNumber = { calls += "new" },
                    lines = if (mode == "active") listOf(JmpLineUi("primary", "+1 202-555-0199", "", onOpen = {})) else emptyList(),
                    onAddNumber = { calls += "add" },
                    onRefer = { calls += "refer" },
                    onJoinSharedLine = { _, _ -> true },
                )
            }
        }
    }

    private fun y(tag: String): Float = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
    private fun child(tag: String) = rule.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("kl-pl-step1")), useUnmergedTree = true)

    @Test fun new_user_sees_grouped_number_options_without_steps() {
        show("new")
        capture("setup-layout-new")
        if (before) return
        rule.onAllNodesWithText("Step 1", useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Step 2", useUnmergedTree = true).assertCountEquals(0)
        for (tag in listOf("kl-pl-go-jmp", "kl-pl-move")) child(tag).assertExists()
        rule.onNodeWithTag("kl-pl-go-jmp").assertTextContains("Get a new number")
        rule.onNodeWithText("Bring a number you have", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Move it from another carrier", useUnmergedTree = true).assertExists()
        assertTrue(y("kl-pl-go-jmp") < y("kl-pl-move"))
        assertTrue(y("kl-pl-step1") < y("kl-pl-step2"))
        // Shared lines still require Phone Link, as before.
        rule.onNodeWithTag("kl-pl-join-shared-toggle").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-go-jmp").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-move").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-get").performScrollTo().performClick()
        assertEquals(listOf("new", "port", "unlock"), calls)
    }

    @Test fun unlocked_user_without_number_can_join_a_shared_line() {
        show("unlocked")
        if (before) return
        for (tag in listOf("kl-pl-go-jmp", "kl-pl-move", "kl-pl-join-shared-toggle", "kl-pl-join-shared-hint")) child(tag).assertExists()
        rule.onNodeWithTag("kl-pl-join-shared-hint", useUnmergedTree = true).assertTextEquals("Paste the code.")
        assertTrue(y("kl-pl-go-jmp") < y("kl-pl-move"))
        assertTrue(y("kl-pl-move") < y("kl-pl-join-shared-toggle"))
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().assertIsDisplayed()
    }

    @Test fun active_user_sees_referral_then_all_number_options() {
        show("active")
        capture("setup-layout-active")
        if (before) return
        for (tag in listOf("kl-pl-add-number", "kl-pl-move", "kl-pl-join-shared-toggle", "kl-pl-join-shared-hint")) child(tag).assertExists()
        assertTrue(y("kl-pl-refer") < y("kl-pl-step1"))
        assertTrue(y("kl-pl-add-number") < y("kl-pl-move"))
        assertTrue(y("kl-pl-move") < y("kl-pl-join-shared-toggle"))
        val nodes = listOf("kl-pl-add-number", "kl-pl-move", "kl-pl-join-shared-toggle").map {
            rule.onNodeWithTag(it, useUnmergedTree = true).fetchSemanticsNode()
        }
        for (n in nodes.drop(1)) {
            assertEquals(nodes[0].positionInRoot.x, n.positionInRoot.x, 1f)
            assertEquals(nodes[0].size.width.toFloat(), n.size.width.toFloat(), 1f)
            assertEquals(nodes[0].size.height.toFloat(), n.size.height.toFloat(), 1f)
        }
        val d = rule.activity.resources.displayMetrics.density
        assertTrue(rule.onNodeWithTag("kl-pl-refer").fetchSemanticsNode().positionOnScreen.y >= 48 * d)
        rule.onNodeWithTag("kl-pl-refer").assertTextContains("Refer a friend · get a free month")
        val bannerText = layout("kl-pl-refer")
        assertEquals(1, bannerText.lineCount)
        assertFalse(bannerText.hasVisualOverflow)
        rule.onAllNodesWithText("SIM", substring = false).assertCountEquals(0)
        rule.onNodeWithTag("kl-pl-add-number").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-move").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-refer").performScrollTo().performClick()
        assertEquals(listOf("add", "port", "refer"), calls)
    }

    @Test fun invite_link_opens_shared_line_inside_number_section() {
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    initialShareCode = "initial-code", onJoinSharedLine = { _, _ -> true })
            }
        }
        if (before) return
        child("kl-pl-join-shared-input").assertExists()
        rule.onNodeWithTag("kl-pl-join-shared-input").assertTextContains("initial-code")
    }
}

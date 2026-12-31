package pc.android

import android.graphics.Bitmap
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File
import java.math.BigDecimal

/** KeyLine 2.2.58: Balance card on Line settings, normal / low / unknown, phone width, below the status bar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Keyline2258BalanceRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun insets() {
        val d = rule.activity.resources.displayMetrics.density
        rule.runOnUiThread {
            val wi = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (24 * d).toInt()))
                .build()
            for (v in android.view.inspector.WindowInspector.getGlobalWindowViews()) androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, wi)
        }
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
    }

    private fun capture(name: String) {
        val d = rule.activity.resources.displayMetrics.density
        val v: View = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {
            val c = android.graphics.Canvas(bmp)
            v.draw(c)
            c.drawRect(0f, 0f, v.width.toFloat(), 48 * d, android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
            c.drawText("9:41", 16 * d, 31 * d, paint)
        }
        val dir = File("/workspace/qa/keyline_balance").apply { mkdirs() }
        File(dir, name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val menu = listOf("transactions" to "x", "top up" to "x", "plan settings" to "x", "cdrs" to "x", "info" to "x")

    private fun show(state: JmpBalanceState, ran: MutableList<String> = mutableListOf()) {
        rule.setContent {
            KeylineTheme {
                JmpMenuScreen(onRun = { n, _ -> ran += n }, loadList = { menu }, onBack = {}, loadBalance = { state })
            }
        }
        rule.waitForIdle()
        insets()
    }

    private fun belowStatusBar(tag: String) {
        val d = rule.activity.resources.displayMetrics.density
        val top = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().top.value
        assertTrue(tag + " top " + top + " must be below the 48dp status bar", top >= 48f)
        assertTrue(d > 0)
    }

    private fun info(balance: String, auto: Boolean? = false) = JmpBalanceInfo(BigDecimal(balance), BigDecimal("4.99"), "2027-01-15", false, "Active", auto, null, "USD")

    @Test fun normal() {
        show(JmpBalanceState(info("12.34"), BigDecimal("4.99"), true, false))
        rule.onNodeWithTag("kl-jmp-balance-amount").assertTextEquals("$12.34")
        rule.onNodeWithTag("kl-jmp-balance-renews").assertExists()
        rule.onNodeWithTag("kl-jmp-balance-low").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-balance-add").assertExists()
        belowStatusBar("kl-jmp-balance-card")
        capture("balance-normal")
    }

    @Test fun low() {
        val ran = mutableListOf<String>()
        show(JmpBalanceState(info("2.10"), BigDecimal("4.99"), true, true), ran)
        rule.onNodeWithTag("kl-jmp-balance-amount").assertTextEquals("$2.10")
        rule.onNodeWithTag("kl-jmp-balance-low").assertTextEquals(JmpBalanceCopy.LOW)
        belowStatusBar("kl-jmp-balance-card")
        capture("balance-low")
        rule.onNodeWithTag("kl-jmp-balance-add").performClick()
        assertEquals(listOf("top up"), ran)
    }

    @Test fun unknown() {
        show(JmpBalanceState.UNKNOWN)
        rule.onNodeWithTag("kl-jmp-balance-unknown").assertTextEquals(JmpBalanceCopy.UNKNOWN)
        rule.onNodeWithTag("kl-jmp-balance-low").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-balance-add").assertExists()
        belowStatusBar("kl-jmp-balance-card")
        capture("balance-unknown")
    }

    @Test fun cardIsFirstAndCopyIsPlain() {
        show(JmpBalanceState(info("12.34"), BigDecimal("4.99"), true, false))
        val card = rule.onNodeWithTag("kl-jmp-balance-card").getUnclippedBoundsInRoot().top.value
        val details = rule.onNodeWithTag("kl-jmp-menu-details").getUnclippedBoundsInRoot().top.value
        assertTrue("balance card above Details", card < details)
        for (s in listOf(JmpBalanceCopy.TITLE, JmpBalanceCopy.ADD_CREDIT, JmpBalanceCopy.LOW, JmpBalanceCopy.UNKNOWN, JmpBalanceCopy.AUTO_TOP_UP)) {
            val l = s.lowercase()
            assertFalse(s, l.contains("your number") || l.contains("own") || l.contains("lifetime"))
        }
    }
}

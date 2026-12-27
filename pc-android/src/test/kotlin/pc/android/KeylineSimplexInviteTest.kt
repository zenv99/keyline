package pc.android

import android.graphics.Bitmap
import java.io.File

import androidx.compose.ui.test.assertIsDisplayed
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import androidx.core.graphics.Insets
import androidx.compose.ui.test.onAllNodesWithTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.home.ProfileQrSheet
import pc.android.home.ProfileSheetTab

/** Extra "For SimpleX" invite on My QR: shows the shown invite as the chat core made it, and creates nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeylineSimplexInviteTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val up = "s" + "implex"
    private val oneTimeCore = "https://smp12.$up.im/i#YiHEcnG23-aFlP138GenfnhglCluvCMH/jMJwJ8Gv0WNh-PlfGK11jnKJ4nAWKWEe"
    private val oneTime = "https://keyline.tech/c#i/s12/YiHEcnG23-aFlP138GenfnhglCluvCMH/jMJwJ8Gv0WNh-PlfGK11jnKJ4nAWKWEe"
    private val foreverCore = "https://smp6.$up.im/a#lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw"
    private val forever = "https://keyline.tech/c#a/s6/lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw"
    private val core = mapOf(oneTime to oneTimeCore, forever to foreverCore)

    @Test fun oneTime_forSimplex_showsAndCopiesTheCoreLinkOfTheShownInvite() {
        val copied = mutableListOf<Pair<String, String>>()
        var created = 0
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(me = KeylineSamples.me.copy(link = oneTime), initialTab = ProfileSheetTab.MY_QR,
                    onCopy = { l, v -> copied += l to v }, onShare = {}, onCreateLink = { created++ }, onClose = {}, settings = {},
                    simplexLinkOf = { core[it] ?: it }, scanner = {})
            }
        }
        rule.onNodeWithTag("kl-simplex-link").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("SimpleX users can scan or open this.").performScrollTo().assertIsDisplayed()
        captureSimplex()
        rule.onNodeWithTag("kl-simplex-link-copy").performScrollTo().performClick()
        assertEquals(listOf("For SimpleX" to oneTimeCore), copied)
        assertEquals(0, created)
        // Normal KeyLine invite is unchanged
        rule.onNodeWithText("This invite works once. Share again for someone new.").assertExists()
    }

    @Test fun forever_forSimplex_copiesTheCoreForeverLink() {
        val copied = mutableListOf<Pair<String, String>>()
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(me = KeylineSamples.me.copy(link = oneTime), initialTab = ProfileSheetTab.MY_QR,
                    onCopy = { l, v -> copied += l to v }, onShare = {}, onCreateLink = {}, onClose = {}, settings = {},
                    foreverLink = forever, onTurnOnForever = {}, initialForever = true,
                    simplexLinkOf = { core[it] ?: it }, scanner = {})
            }
        }
        rule.onNodeWithTag("kl-simplex-forever").performScrollTo().performClick()
        rule.onNodeWithTag("kl-simplex-forever-copy").performScrollTo().performClick()
        assertEquals(listOf("For SimpleX" to foreverCore), copied)
    }

    @Test fun hidden_whenNotWired_orWhenTheLinkWouldStillBeAKeylineLink() {
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(me = KeylineSamples.me.copy(link = oneTime), initialTab = ProfileSheetTab.MY_QR,
                    onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {}, settings = {},
                    simplexLinkOf = { it }, scanner = {})
            }
        }
        rule.onNodeWithTag("kl-simplex-link").assertDoesNotExist()
    }

    private fun captureSimplex() {
        val dir = System.getenv("PC_SCREENSHOT_DIR") ?: return
        File(dir).mkdirs()
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        if (v.width <= 0 || v.height <= 0) return
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(dir, "simplex-invite-my-qr.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()
    private val cutout get() = (64 * d).toInt()
    private val nav get() = (24 * d).toInt()
    private val ime get() = (300 * d).toInt()

    private fun simulateInsets(imePx: Int) {
        val b = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, cutout, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, nav))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
            .setVisible(WindowInsetsCompat.Type.ime(), imePx > 0)
        rule.runOnUiThread {
            val wi = b.build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun originY(): Float {
        val loc = IntArray(2)
        rule.runOnUiThread { rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).getLocationInWindow(loc) }
        return loc[1].toFloat()
    }

    private fun shotDir(): File {
        val dir = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it) }
            ?: File(System.getProperty("java.io.tmpdir"), "keyline-simplex-shots")
        dir.mkdirs()
        return dir
    }

    private fun captureInsets(name: String, imePx: Int) {
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, status * 0.68f, paint)
        c.drawText("100%", bmp.width - 50 * d, status * 0.68f, paint)
        c.drawCircle(bmp.width / 2f, cutout / 2f, cutout / 2f - 4f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(0, 0, 0) })
        c.drawLine(0f, status.toFloat(), bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(120, 255, 80, 80); strokeWidth = 2f })
        c.drawLine(0f, cutout.toFloat(), bmp.width.toFloat(), cutout.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(160, 255, 200, 0); strokeWidth = 2f })
        if (imePx > 0) {
            c.drawRect(0f, (bmp.height - imePx).toFloat(), bmp.width.toFloat(), bmp.height.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(200, 40, 44, 54) })
            c.drawText("Keyboard (simulated)", 16 * d, bmp.height - imePx + 30 * d, paint)
        } else {
            c.drawRoundRect(bmp.width / 2f - 50 * d, bmp.height - nav / 2f - 2 * d, bmp.width / 2f + 50 * d, bmp.height - nav / 2f + 2 * d, 4f, 4f, paint)
        }
        File(shotDir(), "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun simplex_invite_stays_below_status_bar_with_keyboard_and_navigation() {
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(me = KeylineSamples.me.copy(link = oneTime), initialTab = ProfileSheetTab.MY_QR,
                    onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {}, settings = {},
                    simplexLinkOf = { core[it] ?: it }, scanner = {})
            }
        }
        rule.onNodeWithTag("kl-simplex-link").performScrollTo().performClick()
        rule.onNodeWithText("SimpleX users can scan or open this.").performScrollTo().assertIsDisplayed()
        simulateInsets(0)
        val o = originY()
        val sheetTop = o + rule.onNodeWithTag("kl-profile-sheet").fetchSemanticsNode().boundsInRoot.top
        val header = o + rule.onNodeWithText("Profile & QR").fetchSemanticsNode().boundsInRoot.top
        val hintBottom = o + rule.onNodeWithText("SimpleX users can scan or open this.").fetchSemanticsNode().boundsInRoot.bottom
        val screenH = rule.activity.window.decorView.height
        println("MEASURE simplex invite: sheetTop=$sheetTop header=$header hintBottom=$hintBottom status=$status cutout=$cutout navLimit=${screenH - nav}")
        assertTrue("SimpleX invite header overlaps status bar / cutout: header $header cutout $cutout", header >= cutout - 1)
        assertTrue("SimpleX invite sheet overlaps status bar / cutout: sheet $sheetTop cutout $cutout", sheetTop >= cutout - 1)
        assertTrue("SimpleX invite hint goes under the navigation bar: $hintBottom > ${screenH - nav}", hintBottom <= screenH - nav + 1)
        captureInsets("simplex-invite-status-bar", 0)

        simulateInsets(ime)
        rule.onNodeWithText("SimpleX users can scan or open this.").performScrollTo().assertIsDisplayed()
        val hintBottomKb = originY() + rule.onNodeWithText("SimpleX users can scan or open this.").fetchSemanticsNode().boundsInRoot.bottom
        val headerKb = originY() + rule.onNodeWithText("Profile & QR").fetchSemanticsNode().boundsInRoot.top
        println("MEASURE simplex invite keyboard: header=$headerKb hintBottom=$hintBottomKb cutout=$cutout keyboardLimit=${screenH - ime}")
        assertTrue("SimpleX invite header overlaps status bar / cutout with keyboard: $headerKb", headerKb >= cutout - 1)
        captureInsets("simplex-invite-keyboard", ime)
    }
}

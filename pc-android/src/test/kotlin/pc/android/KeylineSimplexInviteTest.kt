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
}

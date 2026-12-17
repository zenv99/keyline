package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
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
import pc.android.phonelinkentry.PhoneLinkEntry
import java.io.File

/** RENDER + fit checks for the left side menu and the unlock-code screen (Robolectric, not a phone). Screenshots when PC_SCREENSHOT_DIR is set. */
abstract class DrawerRenderBase {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    abstract val size: String

    private fun content(fontScale: Float, body: @androidx.compose.runtime.Composable () -> Unit) = rule.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
            KeylineTheme { Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian) { body() } }
        }
    }
    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun fs(f: Float) = if (f == 1f) "font1" else "font2"

    private fun checkTopBarFits() {
        val bar = rule.onNodeWithTag("kl-topbar").fetchSemanticsNode().boundsInRoot
        val t = rule.onNodeWithTag("kl-home-title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val menu = rule.onNodeWithTag("kl-menu-button").fetchSemanticsNode().boundsInRoot
        val profile = rule.onNodeWithTag("kl-profile-button").fetchSemanticsNode().boundsInRoot
        assertTrue("menu at left of title", menu.right <= t.left + 0.5f)
        assertTrue("profile fully visible", profile.right <= bar.right + 0.5f)
        assertTrue("title inside bar", t.right <= profile.left + 0.5f)
        println("FIT topbar $size: bar=$bar title=$t menu=$menu profile=$profile")
    }

    private fun checkLabel() {
        val l = rule.onNodeWithTag("kl-side-menu-my-number-label", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val row = rule.onNodeWithTag("kl-side-menu-my-number").fetchSemanticsNode().boundsInRoot
        val drawer = rule.onNodeWithTag("kl-side-menu").fetchSemanticsNode().boundsInRoot
        assertTrue("label inside row: $l vs $row", l.left >= row.left - 0.5f && l.right <= row.right + 0.5f && l.bottom <= row.bottom + 0.5f)
        assertTrue("row inside drawer", row.right <= drawer.right + 0.5f)
        println("FIT drawer $size: drawer=$drawer row=$row label=$l")
    }

    fun homeAndDrawer(fontScale: Float) {
        content(fontScale) { KeylineSamples.Home(privacyChip = { androidx.compose.material3.Text("Alert") }) }
        // 2.2.18: My Number moved from the top-left menu to the bottom bar, left of Calls. No top menu button.
        rule.onNodeWithTag("kl-menu-button").assertDoesNotExist()
        if (PhoneLinkEntry.AVAILABLE) {
            val my = rule.onNodeWithTag("kl-tab-my-number").fetchSemanticsNode().boundsInRoot
            val calls = rule.onNodeWithTag("kl-tab-calls").fetchSemanticsNode().boundsInRoot
            assertTrue("My Number left of Calls: $my vs $calls", my.right <= calls.left + 0.5f)
            capture("drawer-$size-${fs(fontScale)}-home")
        } else {
            rule.onNodeWithTag("kl-tab-my-number").assertDoesNotExist()
            rule.onNodeWithTag("kl-menu-button").assertDoesNotExist()
            capture("drawer-$size-${fs(fontScale)}-home-flag-off")
        }
    }

    fun unlockScreen(fontScale: Float) {
        content(fontScale) { PhoneLinkCheckoutScreen(null, { PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = LinkOpener { }) }
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo(); rule.waitForIdle()
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithTag("kl-pl-unlock").fetchSemanticsNode().boundsInRoot
        assertTrue("Unlock fully visible: $b in $root", b.top >= root.top && b.bottom <= root.bottom)
        rule.onNodeWithTag("kl-pl-unlock").assertIsDisplayed()
        println("FIT unlock $size: root=$root unlock=$b")
        capture("unlock-$size-${fs(fontScale)}")
    }
}

@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi")
class PhoneLinkDrawer320Render : DrawerRenderBase() {
    override val size = "w320"
    @Test fun home_font1() = homeAndDrawer(1f)
    @Test fun home_font2() = homeAndDrawer(2f)
    @Test fun unlock_font1() = unlockScreen(1f)
    @Test fun unlock_font2() = unlockScreen(2f)
}

@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class PhoneLinkDrawer360Render : DrawerRenderBase() {
    override val size = "w360"
    @Test fun home_font1() = homeAndDrawer(1f)
    @Test fun home_font2() = homeAndDrawer(2f)
    @Test fun unlock_font1() = unlockScreen(1f)
    @Test fun unlock_font2() = unlockScreen(2f)
}

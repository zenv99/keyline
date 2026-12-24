package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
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

/** 2.2.39: the status at the top of the Phone Link tabs shows the same colour as every other status line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2239StatusColorTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ACCENT = 0x2EFF9A
    private val AMBER = 0xF5B942
    private val RED = 0xFF6B78

    private fun show(status: JmpClient.Status) {
        rule.setContent {
            KeylineTheme {
                PhoneLinkTabsScreen(PhoneTab.TEXTS, {}, {}, status, TabsFixture.oneLine, {}, "(555) 010-0101", false, {},
                    emptyList(), emptyMap(), emptyList(), 0, 0, {}, {}, {}, null, setup = {})
            }
        }
        rule.waitForIdle()
    }

    /** Counts pixels close to each status colour inside the status text. */
    private fun counts(): Map<String, Int> {
        val v = rule.activity.window.decorView
        val root = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(root)) }
        val b = rule.onNodeWithTag("kl-pt-status").fetchSemanticsNode().boundsInRoot
        val m = mutableMapOf("accent" to 0, "amber" to 0, "red" to 0)
        for (y in b.top.toInt() until b.bottom.toInt()) for (x in b.left.toInt() until b.right.toInt()) {
            val p = root.getPixel(x, y) and 0xFFFFFF
            if (near(p, ACCENT)) m["accent"] = m["accent"]!! + 1
            if (near(p, AMBER)) m["amber"] = m["amber"]!! + 1
            if (near(p, RED)) m["red"] = m["red"]!! + 1
        }
        System.getenv("KL2239_PIC_DIR")?.let { d ->
            File(d).mkdirs()
            val h = (b.bottom + 24 * root.density / 160f).toInt().coerceAtMost(root.height)
            File(d, "texts-" + current + ".png").outputStream().use { root.copy(Bitmap.Config.ARGB_8888, false).let { c -> Bitmap.createBitmap(c, 0, 0, c.width, h).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        return m
    }
    private var current = ""
    private fun near(p: Int, c: Int): Boolean {
        val dr = ((p shr 16) and 255) - ((c shr 16) and 255); val dg = ((p shr 8) and 255) - ((c shr 8) and 255); val db = (p and 255) - (c and 255)
        return dr * dr + dg * dg + db * db < 40 * 40
    }
    private fun check(status: JmpClient.Status, want: String) {
        current = status.name.lowercase(); show(status)
        val m = counts()
        println("KL2239 status=$status pixels=$m")
        assertTrue("$status should be $want, pixels=$m", m[want]!! > 20)
        m.filterKeys { it != want }.forEach { (k, v) -> assertEquals("$status must not be $k, pixels=$m", 0, v) }
    }

    @Test fun online_is_green_not_yellow() = check(JmpClient.Status.ONLINE, "accent")
    @Test fun connecting_is_yellow() = check(JmpClient.Status.CONNECTING, "amber")
    @Test fun offline_is_yellow() = check(JmpClient.Status.OFFLINE, "amber")
    @Test fun bad_login_is_red() = check(JmpClient.Status.BAD_LOGIN, "red")
    @Test fun locked_is_red() = check(JmpClient.Status.LOCKED, "red")
}

package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.GetConnectedScreen
import pc.android.home.KeylineTheme
import java.io.File

/**
 * SIMULATED Robolectric renders of Get connected. Not a device or emulator screenshot.
 * Run only when PC_SCREENSHOT_DIR is set. This screen has no person names.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2000dp-night-xxhdpi")
class ScreenshotRendersConnect {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String, paidLinks: Boolean) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent {
            KeylineTheme {
                GetConnectedScreen(
                    onBack = {},
                    paidLinks = paidLinks,
                    vpnOn = false,
                    esimAvailable = true,
                )
            }
        }
        rule.mainClock.advanceTimeBy(3000)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val cropped = cropTrailingBackground(bmp)
        File(out, "$name.png").outputStream().use { cropped.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Trim empty Obsidian background below the last drawn pixel. */
    private fun cropTrailingBackground(
        bmp: Bitmap,
        bg: Int = android.graphics.Color.parseColor("#0B0E14"),
        padPx: Int = 48,
    ): Bitmap {
        var last = 0
        for (y in bmp.height - 1 downTo 0) {
            var found = false
            var x = 0
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val dr = kotlin.math.abs(android.graphics.Color.red(p) - android.graphics.Color.red(bg))
                val dg = kotlin.math.abs(android.graphics.Color.green(p) - android.graphics.Color.green(bg))
                val db = kotlin.math.abs(android.graphics.Color.blue(p) - android.graphics.Color.blue(bg))
                if (dr > 8 || dg > 8 || db > 8) { found = true; break }
                x += 3
            }
            if (found) { last = y; break }
        }
        check(last > 0) { "Get connected render had no content to crop to" }
        check(last < bmp.height - 16) {
            "Get connected render filled the tall viewport; increase height (content ends at y=$last of ${bmp.height})"
        }
        val bottom = (last + padPx).coerceAtMost(bmp.height - 1)
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bottom + 1)
    }

    @Test
    fun connect_paid_links_off() =
        shot("1.1.0-connect-get-connected-paid-off-RENDER-not-device", paidLinks = false)

    @Test
    fun connect_paid_links_on() =
        shot("1.1.0-connect-get-connected-paid-on-RENDER-not-device", paidLinks = true)
}

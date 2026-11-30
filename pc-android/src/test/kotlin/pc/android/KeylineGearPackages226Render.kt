package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.GearPackageDetailScreen
import pc.android.home.GearPackages
import pc.android.home.GearScreen
import pc.android.home.KeylineTheme
import pc.android.ui.PcTheme
import java.io.File

/** RENDER-only screenshots of the 2.2.6 Gear package cards and detail screens. Written when PC_SCREENSHOT_DIR is set. Device UNTESTED. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineGearPackages226Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun theme(content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme { content() }
                }
            }
        }
    }

    @Test fun gear_packages_list() {
        theme { GearScreen(openUrl = {}) }
        capture("226-gear-packages")
    }

    @Test
    @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun indoor_package_detail() {
        theme { GearPackageDetailScreen(GearPackages.indoor, openUrl = {}, onBack = {}) }
        capture("226-gear-indoor-detail")
    }

    @Test
    @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun outdoor_package_detail() {
        theme { GearPackageDetailScreen(GearPackages.outdoor, openUrl = {}, onBack = {}) }
        capture("226-gear-outdoor-detail")
    }
}

package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.ui.PcTheme
import pc.security.BadgeState
import java.io.File
import kotlin.math.abs

/** 2.2.6 RENDER only: production Recent rows (Secure call pill right-aligned before the call button). PC_SCREENSHOT_DIR. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineRecentFinal226Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun render(name: String) {
        Assume.assumeTrue(out != null)
        val recent = listOf(
            CallRowUi("c1", 1, "Ava", "Today 09:05 · 4:12", CallDir.OUT, false, BadgeState.SECURE, CallRoute.TOR),
            CallRowUi("c2", 2, "Sam", "Yesterday 18:02 · 2:03", CallDir.IN, true, BadgeState.SECURE, CallRoute.TOR),
        )
        val people = listOf(ContactUi(1, "Ava"), ContactUi(2, "Sam"))
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var tab by remember { mutableStateOf(HomeTab.CALLS) }
                        var q by remember { mutableStateOf("") }
                        KeylineHomeScreen(
                            KeylineSamples.me, tab, { tab = it }, q, { q = it },
                            onProfile = {}, onNewAction = {}, chats = {},
                            calls = { query -> CallsTab(recent, people, query) { _, _ -> } },
                            numbers = {}, contacts = {}, settings = {},
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        rule.onAllNodesWithText("video", substring = true, ignoreCase = true, useUnmergedTree = true).assertCountEquals(0)
        val pills = rule.onAllNodesWithTag("kl-secure-call", useUnmergedTree = true)
        val p0 = pills[0].getBoundsInRoot(); val p1 = pills[1].getBoundsInRoot()
        check(abs(p0.right.value - p1.right.value) < 1f) { "pills not right-aligned: ${p0.right} vs ${p1.right}" }
        val rows = rule.onAllNodesWithTag("kl-call-row", useUnmergedTree = true)
        val avaRow = rows[0].getBoundsInRoot()
        val samRow = rows[1].getBoundsInRoot()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val d = rule.activity.resources.displayMetrics.density
        val top = ((avaRow.top.value - 36) * d).toInt().coerceAtLeast(0)
        val bottom = ((samRow.bottom.value + 8) * d).toInt().coerceAtMost(bmp.height)
        val recentCrop = Bitmap.createBitmap(bmp, 0, top, bmp.width, bottom - top)
        File(out, "$name-recent-crop.png").outputStream().use { recentCrop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun zoomRow(rowTop: Float, rowBottom: Float, suffix: String) {
            val y0 = (rowTop * d).toInt().coerceAtLeast(0)
            val y1 = ((rowBottom + 4) * d).toInt().coerceAtMost(bmp.height)
            val row = Bitmap.createBitmap(bmp, 0, y0, bmp.width, y1 - y0)
            val zoom = Bitmap.createScaledBitmap(row, row.width * 2, row.height * 2, true)
            File(out, "$name-$suffix.png").outputStream().use { zoom.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        zoomRow(avaRow.top.value, avaRow.bottom.value, "ava-zoom")
        zoomRow(samRow.top.value, samRow.bottom.value, "sam-zoom")
    }

    @Test fun recent_final_411dp() = render("226-recent-final-411dp-RENDER")

    @Config(qualifiers = "w360dp-h800dp-night-xxhdpi")
    @Test fun recent_final_360dp() = render("226-recent-final-360dp-RENDER")
}

package pc.android.phonelink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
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
import pc.android.phonelink.jmp.JmpFavorite
import pc.android.phonelink.jmp.JmpFavorites
import pc.android.phonelink.jmp.JmpFavoritesStore
import pc.android.phonelink.jmp.JmpTel
import pc.android.SoftWrapper
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class JmpFavorites2220Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val t1 = JmpTel("+19375550101", "+1 (937) 555-0101", "Dayton, OH", "")
    private val t2 = JmpTel("+19375550102", "+1 (937) 555-0102", "Toledo, OH", "")
    private val t3 = JmpTel("+19375550103", "+1 (937) 555-0103", "Troy, OH", "")

    @Test
    fun toggle_ordering_pinning_and_persistence() {
        var list = emptyList<JmpFavorite>()
        list = JmpFavorites.toggle(list, t1, 1000L)
        list = JmpFavorites.toggle(list, t3, 2000L)
        assertEquals(listOf(t3.e164, t1.e164), list.map { it.tel.e164 })
        val pinned = JmpFavorites.pinToTop(listOf(t1, t2, t3), list)
        assertEquals(listOf(t3.e164, t1.e164, t2.e164), pinned.map { it.e164 })
        list = JmpFavorites.toggle(list, t3, 3000L)
        assertEquals(listOf(t1.e164), list.map { it.tel.e164 })

        val tmp = createTempDir("kl-fav-test")
        try {
            val w = SoftWrapper()
            val store1 = JmpFavoritesStore(tmp, w)
            store1.toggle(t1, 1000L)
            store1.toggle(t2, 2000L)
            val store2 = JmpFavoritesStore(tmp, w)
            assertEquals(listOf(t2.e164, t1.e164), store2.load().map { it.tel.e164 })
            store2.remove(t2.e164)
            assertEquals(listOf(t1.e164), JmpFavoritesStore(tmp, w).load().map { it.tel.e164 })
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun star_toggle_does_not_pick_number_and_renders_saved_section() {
        var picked: JmpTel? = null
        rule.setContent {
            var favs by remember { mutableStateOf(listOf(JmpFavorite(t2, 2000L))) }
            KeylineTheme {
                GnPickScreen(
                    search = { listOf(t1, t2, t3) },
                    country = "US", region = "OH", areaCode = "937",
                    onPlace = { _, _, _ -> },
                    onPick = { picked = it },
                    onBring = {},
                    onHaveCode = null,
                    onBack = {},
                    favorites = favs,
                    onToggleFavorite = { tel -> favs = JmpFavorites.toggle(favs, tel, System.currentTimeMillis()) },
                )
            }
        }
        rule.waitUntil(3_000L) { rule.onAllNodesWithTag("kl-gn-tel-${t1.e164}").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-star-${t3.e164}").performClick()
        assertNull(picked)

        (System.getProperty("kl.shots.dir") ?: System.getenv("KL_SHOTS_DIR"))?.let { dir ->
            rule.waitForIdle()
            val outDir = File(dir).apply { mkdirs() }
            val decor = rule.activity.window.decorView.findViewById<View>(android.R.id.content)
            val bmp = Bitmap.createBitmap(decor.width.coerceAtLeast(1), decor.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            decor.draw(Canvas(bmp))
            FileOutputStream(File(outDir, "picker-favorites.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}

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
import pc.android.phonelink.jmp.JmpConnect
import pc.android.phonelink.jmp.JmpFavorite
import pc.android.phonelink.jmp.JmpFavorites
import pc.android.phonelink.jmp.JmpNumberFilter
import pc.android.phonelink.jmp.JmpTel
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class JmpList2221Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** 487 numbers like JMP returns for one search: prefixes 210, 555, 777, 420 ... cities cycle. */
    private fun big(): List<JmpTel> {
        val pfx = listOf("210", "555", "777", "420", "310", "880", "123")
        val cities = listOf("Dayton, OH", "Troy, OH", "Piqua, OH", "Akron, OH")
        return (0 until 487).map { i ->
            val p = pfx[i % pfx.size]
            val line = (1000 + i).toString().padStart(4, '0')
            JmpTel("+1937" + p + line, "+1 (937) " + p + "-" + line, cities[i % cities.size])
        }
    }

    @Test fun refine_by_digits_city_and_prefix() {
        val all = big()
        assertEquals(487, all.size)
        assertTrue(JmpNumberFilter.refine(all, "777").all { it.e164.contains("777") })
        assertEquals(all.count { it.e164.drop(2).contains("0010") }, JmpNumberFilter.refine(all, "0010").size)
        assertTrue(JmpNumberFilter.refine(all, "dayton").all { it.place == "Dayton, OH" })
        assertTrue(JmpNumberFilter.refine(all, "Dayton").isNotEmpty())
        val px = JmpNumberFilter.prefixes(all)
        assertEquals(7, px.size)
        assertEquals(px.sumOf { it.second }, 487)
        assertTrue(JmpNumberFilter.byPrefix(all, "555").all { JmpNumberFilter.prefixOf(it) == "555" })
        assertEquals("Showing 100 of 487", JmpNumberFilter.showingLabel(100, 487))
        assertEquals("487 numbers", JmpNumberFilter.showingLabel(487, 487))
    }

    @Test fun connect_fallback_hosts_and_sanitized_tag() {
        assertEquals(listOf("jabber.fr", "jabberfr.org"), JmpConnect.fallbackHosts("jabber.fr"))
        assertEquals(listOf("example.org"), JmpConnect.fallbackHosts("example.org"))
        val e = java.io.IOException("secret user@jabber.fr pw", java.net.UnknownHostException("jabber.fr"))
        assertEquals("IOException/UnknownHostException", JmpConnect.tag(e))
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val outDir = File("/workspace/keyline-vc456-shots").apply { mkdirs() }
        val decor = rule.activity.window.decorView.findViewById<View>(android.R.id.content)
        val bmp = Bitmap.createBitmap(decor.width.coerceAtLeast(1), decor.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bmp))
        FileOutputStream(File(outDir, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun massive_list_pages_prefixes_refine_stars_and_back_to_top() {
        val all = big()
        var favs = listOf(JmpFavorite(all[5], 2000L))
        var picked: JmpTel? = null
        rule.setContent {
            var f by remember { mutableStateOf(favs) }
            KeylineTheme {
                GnPickScreen(
                    search = { all }, country = "US", region = "OH", areaCode = "937",
                    onPlace = { _, _, _ -> }, onPick = { picked = it }, onBring = {}, onHaveCode = null, onBack = {},
                    favorites = f, onToggleFavorite = { t -> f = JmpFavorites.toggle(f, t, 3000L); favs = f },
                )
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-count").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("Showing 100 of 487")
        rule.onNodeWithTag("kl-gn-refine").assertExists()
        rule.onNodeWithTag("kl-gn-prefix-all").assertExists()
        // starred number pinned to the top
        rule.onNodeWithTag("kl-gn-tel-" + all[5].e164).assertExists()
        rule.onNodeWithTag("kl-gn-star-" + all[5].e164).assertExists()
        shot("1-massive-list-top.png")

        // star toggles without picking
        val other = all[1]
        rule.onNodeWithTag("kl-gn-star-" + other.e164).performClick()
        rule.waitForIdle()
        assertNull(picked)
        assertTrue(favs.any { it.tel.e164 == other.e164 })

        // prefix chip filters
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-prefix-555"))
        // 2.2.22: the "Saved" chip sits first, so 555 may be off to the right; scroll the chip row to it first
        rule.onNodeWithTag("kl-gn-prefix-555").performScrollTo().performClick()
        rule.waitForIdle()
        val n555 = all.count { JmpNumberFilter.prefixOf(it) == "555" }
        rule.onNodeWithTag("kl-gn-count").assertTextEquals(if (n555 > 100) "Showing 100 of $n555" else "$n555 numbers")
        shot("2-prefix-555.png")
        rule.onNodeWithTag("kl-gn-prefix-all").performScrollTo().performClick()
        rule.waitForIdle()

        // show more adds 100
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-show-more"))
        rule.onNodeWithTag("kl-gn-show-more").assertExists()
        rule.onNodeWithTag("kl-gn-show-more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-count"))
        rule.onNodeWithTag("kl-gn-count").assertTextEquals("Showing 200 of 487")

        // scroll down: back-to-top appears
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToIndex(40)
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-top").assertExists()
        shot("3-scrolled-back-to-top.png")
        rule.onNodeWithTag("kl-gn-top").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-top").assertDoesNotExist()

        // refine by city
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-refine"))
        rule.onNodeWithTag("kl-gn-refine").performTextInput("Troy")
        rule.waitForIdle()
        val troy = all.count { it.place.startsWith("Troy") }
        rule.onNodeWithTag("kl-gn-count").assertTextEquals(if (troy > 100) "Showing 100 of $troy" else "$troy numbers")
        shot("4-refine-troy.png")
    }

    @Test fun state_view_lists_numbers_with_stars() {
        val all = big()
        var asked = ""
        rule.setContent {
            KeylineTheme {
                GnPickScreen(
                    search = { q -> asked = q; all }, country = "US", region = "OH", areaCode = "",
                    onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {},
                    favorites = emptyList(), onToggleFavorite = {},
                )
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-count").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("OH", asked)
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-star-" + all[0].e164))
        rule.onNodeWithTag("kl-gn-star-" + all[0].e164).assertExists()
        shot("5-state-ohio.png")
    }
}

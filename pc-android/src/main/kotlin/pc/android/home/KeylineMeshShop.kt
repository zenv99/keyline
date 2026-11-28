package pc.android.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * KeyLine 2.2: "Get a radio" shop cards and the picture-by-picture setup, for the Mesh network screen.
 *
 * Pictures are KeyLine's own drawings (no copied product photos). Links open the seller's store in the browser only when
 * tapped. All URLs live in [MeshShopLinks]; they point at each maker's own store search until an approved affiliate link
 * is set (then set `affiliate = true` so the commission line shows). No prices are shown in the app (they go stale); the store shows the live price.
 */

data class ShopLink(val url: String, val affiliate: Boolean = false)

object MeshShopLinks {
    // Maker stores. Seeed affiliate program: 8% (seeedstudio.com/blog/affiliate-program). RAK affiliate program: 5% (KickBooster).
    val T1000E = ShopLink("https://www.seeedstudio.com/catalogsearch/result/?q=T1000-E")
    val WISMESH_TAG = ShopLink("https://store.rakwireless.com/search?q=wismesh+tag")
    val SOLAR_P1_PRO = ShopLink("https://www.seeedstudio.com/catalogsearch/result/?q=Solar+Node+P1-Pro")
    val WISMESH_POCKET = ShopLink("https://store.rakwireless.com/search?q=wismesh+pocket")
}

enum class MeshArt { CARD, SOLAR, HANDHELD }

data class MeshProduct(val id: String, val name: String, val maker: String, val role: String, val tier: String,
                       val why: String, val art: MeshArt, val link: ShopLink, val bands: String = "863–928 MHz")

object MeshShop {
    val products = listOf(
        MeshProduct("t1000e", "SenseCAP T1000-E", "Seeed Studio", "Easiest · fits in a pocket", "budget",
            "Credit-card size, sealed and waterproof, ready out of the box. One version works in every country: you pick the band in the app.",
            MeshArt.CARD, MeshShopLinks.T1000E),
        MeshProduct("wismesh-tag", "WisMesh Tag", "RAKwireless", "Easiest · fits in a pocket", "budget",
            "Same idea as the T1000-E with a bigger battery. Sealed, waterproof, one version for every country.",
            MeshArt.CARD, MeshShopLinks.WISMESH_TAG),
        MeshProduct("solar-p1-pro", "SenseCAP Solar Node P1-Pro", "Seeed Studio", "Grow the network · rooftop", "mid-range",
            "Solar panel and batteries built in. Mount it high in the sun and it relays messages for everyone nearby, day and night.",
            MeshArt.SOLAR, MeshShopLinks.SOLAR_P1_PRO, bands = "868–915 MHz"),
        MeshProduct("wismesh-pocket", "WisMesh Pocket", "RAKwireless", "Screen and antenna · handheld", "mid-range",
            "A handheld with its own screen and a proper antenna for longer range. Good for hiking and boats.",
            MeshArt.HANDHELD, MeshShopLinks.WISMESH_POCKET, bands = "868 or 915 MHz (choose at checkout)"),
    )
    const val SOLD_BY = "Sold by the maker. See the live price on their store."
    const val NOT_FOR_BAND = "These radios don't cover your country's band. Check the maker's site for a local version."

    /** These radios cover roughly 863–928 MHz; China's Meshtastic band (470–510 MHz) and 433 MHz-only places are not covered. */
    fun covers(country: MeshCountry?): Boolean {
        val first = country?.regions?.firstOrNull() ?: return true
        return first != "CN" && !first.endsWith("_433")
    }

    data class Step(val n: Int, val title: String, val body: String)
    fun steps(mhz: String?) = listOf(
        Step(1, "Charge it", "Plug it into any USB charger with the cable in the box, until the light shows it's full."),
        Step(2, "Pair it", "Install the free Meshtastic app, turn on Bluetooth, and tap the radio's name to pair."),
        Step(3, "Pick your band", "In the app, set the region" + (mhz?.let { " to the $it option for your country" } ?: " for your country") + "."),
        Step(4, "Up high, antenna to the sky", "Higher is farther. Keep it near a window or outdoors, antenna pointing up. Done: you're on the mesh."),
    )
}

@Composable
fun MeshShopCards(openUrl: (String) -> Unit, country: MeshCountry?) {
    val ok = MeshShop.covers(country)
    if (!ok) Text(MeshShop.NOT_FOR_BAND, color = KeylineColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp).testTag("kl-shop-band-warning"))
    MeshShop.products.forEach { p ->
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.SurfaceHigh).padding(12.dp).testTag("kl-shop-${p.id}"),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(84.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface), contentAlignment = Alignment.Center) {
                MeshArtDrawing(p.art, Modifier.size(70.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.role, color = KeylineColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(p.name, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("${p.maker} · ${p.tier} · ${p.bands}", color = KeylineColors.Dim, fontSize = 11.sp)
                Spacer(Modifier.height(4.dp))
                Text(p.why, color = KeylineColors.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.clip(CircleShape).background(KeylineColors.Accent).clickable { openUrl(p.link.url) }
                    .padding(horizontal = 18.dp, vertical = 8.dp).testTag("kl-shop-buy-${p.id}")) {
                    Text("Buy", color = KeylineColors.AccentInk, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Text(if (p.link.affiliate) pc.android.net.AffiliateLinks.DISCLOSURE else MeshShop.SOLD_BY, color = KeylineColors.Dim,
                    fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
fun MeshSetupSteps(mhz: String?) {
    MeshShop.steps(mhz).forEach { s ->
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().testTag("kl-setup-step-${s.n}"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                StepDrawing(s.n, Modifier.size(52.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("${s.n}. ${s.title}", color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(s.body, color = KeylineColors.Muted, fontSize = 13.sp)
            }
        }
    }
}

private val INK = Color(0xFFECF2FF)
private val MINT = Color(0xFF2EFF9A)
private val SUN = Color(0xFFF5B942)

@Composable
fun MeshArtDrawing(art: MeshArt, modifier: Modifier = Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val sw = w * 0.045f
    when (art) {
        MeshArt.CARD -> {
            drawRoundRect(INK, Offset(w * .12f, h * .22f), Size(w * .76f, h * .56f), CornerRadius(w * .08f), style = Stroke(sw))
            drawCircle(MINT, w * .07f, Offset(w * .3f, h * .5f))
            drawLine(INK, Offset(w * .45f, h * .42f), Offset(w * .78f, h * .42f), sw * .8f, StrokeCap.Round)
            drawLine(INK, Offset(w * .45f, h * .58f), Offset(w * .68f, h * .58f), sw * .8f, StrokeCap.Round)
            waves(Offset(w * .82f, h * .14f), w * .1f, sw)
        }
        MeshArt.SOLAR -> {
            drawCircle(SUN, w * .09f, Offset(w * .82f, h * .14f))
            drawRect(INK, Offset(w * .14f, h * .3f), Size(w * .56f, h * .4f), style = Stroke(sw))
            for (i in 1..2) drawLine(INK, Offset(w * (.14f + .56f * i / 3), h * .3f), Offset(w * (.14f + .56f * i / 3), h * .7f), sw * .6f)
            drawLine(INK, Offset(w * .14f, h * .5f), Offset(w * .7f, h * .5f), sw * .6f)
            drawLine(INK, Offset(w * .42f, h * .7f), Offset(w * .42f, h * .9f), sw)
            drawLine(MINT, Offset(w * .78f, h * .72f), Offset(w * .78f, h * .3f), sw, StrokeCap.Round)
            drawRoundRect(INK, Offset(w * .72f, h * .72f), Size(w * .14f, h * .16f), CornerRadius(w * .03f), style = Stroke(sw))
        }
        MeshArt.HANDHELD -> {
            drawRoundRect(INK, Offset(w * .3f, h * .3f), Size(w * .4f, h * .6f), CornerRadius(w * .07f), style = Stroke(sw))
            drawRoundRect(MINT.copy(alpha = .35f), Offset(w * .36f, h * .38f), Size(w * .28f, h * .2f), CornerRadius(w * .03f))
            drawLine(INK, Offset(w * .6f, h * .3f), Offset(w * .6f, h * .06f), sw * 1.3f, StrokeCap.Round)
            waves(Offset(w * .6f, h * .06f), w * .1f, sw)
        }
    }
}

@Composable
fun StepDrawing(step: Int, modifier: Modifier = Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val sw = w * .05f
    when (step) {
        1 -> { // plug + cable + bolt
            drawRoundRect(INK, Offset(w * .18f, h * .3f), Size(w * .34f, h * .4f), CornerRadius(w * .06f), style = Stroke(sw))
            drawLine(INK, Offset(w * .52f, h * .5f), Offset(w * .86f, h * .5f), sw, StrokeCap.Round)
            drawLine(MINT, Offset(w * .38f, h * .36f), Offset(w * .3f, h * .52f), sw, StrokeCap.Round)
            drawLine(MINT, Offset(w * .3f, h * .52f), Offset(w * .4f, h * .5f), sw, StrokeCap.Round)
            drawLine(MINT, Offset(w * .4f, h * .5f), Offset(w * .32f, h * .66f), sw, StrokeCap.Round)
        }
        2 -> { // phone + bluetooth waves
            drawRoundRect(INK, Offset(w * .2f, h * .15f), Size(w * .34f, h * .7f), CornerRadius(w * .07f), style = Stroke(sw))
            waves(Offset(w * .62f, h * .5f), w * .12f, sw, sideways = true)
        }
        3 -> { // dial with pointer
            drawCircle(INK, w * .32f, Offset(w * .5f, h * .52f), style = Stroke(sw))
            drawLine(MINT, Offset(w * .5f, h * .52f), Offset(w * .7f, h * .32f), sw * 1.2f, StrokeCap.Round)
            drawCircle(MINT, sw, Offset(w * .5f, h * .52f))
        }
        else -> { // antenna up to the sky + sun + arrow
            drawCircle(SUN, w * .09f, Offset(w * .8f, h * .16f))
            drawLine(INK, Offset(w * .45f, h * .92f), Offset(w * .45f, h * .32f), sw * 1.3f, StrokeCap.Round)
            drawRoundRect(INK, Offset(w * .32f, h * .66f), Size(w * .26f, h * .2f), CornerRadius(w * .04f), style = Stroke(sw))
            drawLine(MINT, Offset(w * .45f, h * .3f), Offset(w * .45f, h * .06f), sw, StrokeCap.Round)
            drawLine(MINT, Offset(w * .45f, h * .06f), Offset(w * .36f, h * .16f), sw, StrokeCap.Round)
            drawLine(MINT, Offset(w * .45f, h * .06f), Offset(w * .54f, h * .16f), sw, StrokeCap.Round)
        }
    }
}

private fun DrawScope.waves(c: Offset, r: Float, sw: Float, sideways: Boolean = false) {
    for (i in 1..2) {
        val rr = r * i
        val start = if (sideways) -45f else 225f
        drawArc(MINT, start, 90f, false, Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(sw, cap = StrokeCap.Round))
    }
}

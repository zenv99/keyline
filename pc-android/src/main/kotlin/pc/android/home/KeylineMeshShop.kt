package pc.android.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
 * KeyLine 2.2: picture-by-picture setup for the Mesh network screen.
 * Product listings live on the Archon store (MeshLinks.MESH_STORE_URL), not as in-app cards.
 * Setup step pictures are KeyLine's own drawings (no copied product photos).
 */

object MeshShop {
    data class Step(val n: Int, val title: String, val body: String)
    fun steps(mhz: String?) = listOf(
        Step(1, "Charge it", "Plug it into any USB charger with the cable in the box, until the light shows it's full."),
        Step(2, "Pair it", "Install the free Meshtastic app, turn on Bluetooth, and tap the radio's name to pair."),
        Step(3, "Pick your band", "In the app, set the region" + (mhz?.let { " to the $it option for your country" } ?: " for your country") + "."),
        Step(4, "Up high, antenna to the sky", "Higher is farther. Keep it near a window or outdoors, antenna pointing up. Done: you're on the mesh."),
    )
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

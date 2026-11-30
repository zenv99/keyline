package pc.android.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
 * KeyLine 2.2.6: two Meshtastic kit cards at the top of More > Gear, plus a detail
 * screen for each kit. Copy is a DRAFT for 14.1 Legal review. Product pictures are
 * original KeyLine placeholder drawings bundled in this file (no network fetch).
 *
 * Hardware names follow meshtastic.org supported-device docs (WisBlock Starter Kit,
 * WisMesh Repeater / Unify enclosure / Blade antenna, Heltec Mesh Node solar input).
 */

enum class GearPackageId { INDOOR, OUTDOOR }

enum class GearProductArtKind {
    NODE, USB, COAX, PASS_THROUGH, ANTENNA, MOUNT,
    SOLAR, BATTERY, ENCLOSURE, ADAPTER, SEALANT, HARDWARE,
}

data class GearPackageItem(
    val id: String,
    val title: String,
    val description: String,
    val art: GearProductArtKind,
)

data class GearPackage(
    val id: GearPackageId,
    val title: String,
    val blurb: String,
    val cardTag: String,
    val shopTag: String,
    val items: List<GearPackageItem>,
    val extras: List<GearPackageItem>,
)

object GearPackageCopy {
    const val INDOOR_TITLE = "Indoor Meshtastic package"
    const val INDOOR_BLURB = "The main parts for an indoor node, with the antenna run outside."
    const val OUTDOOR_TITLE = "Outdoor solar setup"
    const val OUTDOOR_BLURB = "A weatherproof node, solar panel, battery, and outdoor antenna."
    const val EXTRAS = "Extras you may need"
    const val PLACEHOLDER = "Placeholder"
    const val BAND_WARNING = "Use only the LoRa band allowed in your country, and ground outdoor antennas against lightning."
    const val TRADEMARK = "RAK, WisBlock and WisMesh are RAKwireless trademarks. Not affiliated."

    const val INDOOR_NODE_TITLE = "RAK WisBlock node"
    const val INDOOR_NODE_DESC = "RAK Wireless WisBlock Meshtastic Starter Kit (RAK19007 base and RAK4631 core). Plugs in over USB. Listed as a current community favorite on meshtastic.org."
    const val INDOOR_USB_TITLE = "USB-C power"
    const val INDOOR_USB_DESC = "A USB-C wall adapter to power the node indoors."
    const val INDOOR_COAX_TITLE = "Low-loss coax"
    const val INDOOR_COAX_DESC = "Short 50 ohm coax from the indoor node to the outdoor antenna. Keep it as short as you can; cable eats range."
    const val INDOOR_PASS_TITLE = "Window or wall pass-through"
    const val INDOOR_PASS_DESC = "A cable feed so the coax can leave the room without pinning a window open."
    const val INDOOR_ANTENNA_TITLE = "Outdoor antenna"
    const val INDOOR_ANTENNA_DESC = "A 50 ohm LoRa antenna tuned to your region's band, for example the RAK WisMesh Blade (915 or 868 MHz)."
    const val INDOOR_MOUNT_TITLE = "Antenna mount"
    const val INDOOR_MOUNT_DESC = "A wall or pole mount for the outdoor antenna."

    const val INDOOR_SPARE_COAX_TITLE = "Spare coax"
    const val INDOOR_SPARE_COAX_DESC = "A spare length of low-loss 50 ohm cable if the first run is short or damaged."
    const val INDOOR_PIGTAIL_TITLE = "U.FL to SMA pigtail"
    const val INDOOR_PIGTAIL_DESC = "Many boards use a U.FL/IPEX socket. This short adapter goes to an SMA jack for the outdoor cable."
    const val INDOOR_SEALANT_TITLE = "Sealant"
    const val INDOOR_SEALANT_DESC = "Silicone or marine sealant for the cable entry, so weather stays out."
    const val INDOOR_HARDWARE_TITLE = "Mounting hardware"
    const val INDOOR_HARDWARE_DESC = "Screws, clamps, and anchors for the antenna and the pass-through."

    const val OUTDOOR_NODE_TITLE = "RAK WisMesh Repeater node"
    const val OUTDOOR_NODE_DESC = "RAK Wireless WisMesh Repeater (nRF52840, SX1262). Built for a fixed outdoor node; takes 5 to 16 V DC. Listed on meshtastic.org."
    const val OUTDOOR_SOLAR_TITLE = "Solar panel"
    const val OUTDOOR_SOLAR_DESC = "An outdoor solar panel for the node. The Repeater works with a separate panel; the Repeater Mini has one in the lid."
    const val OUTDOOR_BATTERY_TITLE = "Battery"
    const val OUTDOOR_BATTERY_DESC = "A rechargeable pack so it runs at night. The Repeater has an optional 5.2 Ah battery; the Mini ships with a 3200 mAh pack."
    const val OUTDOOR_BOX_TITLE = "Weatherproof box"
    const val OUTDOOR_BOX_DESC = "An outdoor enclosure. The WisMesh Unify box is IP65; the Repeater's own box is IP67."
    const val OUTDOOR_ANTENNA_TITLE = "Outdoor antenna"
    const val OUTDOOR_ANTENNA_DESC = "A 50 ohm LoRa antenna for your region's band, for example the RAK WisMesh Blade."
    const val OUTDOOR_MOUNT_TITLE = "Wall or pole mount"
    const val OUTDOOR_MOUNT_DESC = "Hardware to mount the box and antenna on a wall or a pole."

    const val OUTDOOR_SPARE_COAX_TITLE = "Spare coax"
    const val OUTDOOR_SPARE_COAX_DESC = "A spare length of low-loss 50 ohm cable for the antenna run."
    const val OUTDOOR_ADAPTER_TITLE = "Antenna adapters"
    const val OUTDOOR_ADAPTER_DESC = "SMA, RP-SMA, or U.FL adapters so the antenna matches the node."
    const val OUTDOOR_SEALANT_TITLE = "Sealant"
    const val OUTDOOR_SEALANT_DESC = "Silicone or marine sealant for cable glands and lid seams."
    const val OUTDOOR_HARDWARE_TITLE = "Mounting hardware"
    const val OUTDOOR_HARDWARE_DESC = "Hose clamps, screws, and brackets for a pole or wall."
}

object GearPackages {
    const val STORE_URL = "https://archonaerospace.com/shop#mesh"

    val indoor = GearPackage(
        id = GearPackageId.INDOOR,
        title = GearPackageCopy.INDOOR_TITLE,
        blurb = GearPackageCopy.INDOOR_BLURB,
        cardTag = "kl-gear-package-indoor",
        shopTag = "kl-gear-package-indoor-shop",
        items = listOf(
            GearPackageItem("indoor-node", GearPackageCopy.INDOOR_NODE_TITLE, GearPackageCopy.INDOOR_NODE_DESC, GearProductArtKind.NODE),
            GearPackageItem("indoor-usb", GearPackageCopy.INDOOR_USB_TITLE, GearPackageCopy.INDOOR_USB_DESC, GearProductArtKind.USB),
            GearPackageItem("indoor-coax", GearPackageCopy.INDOOR_COAX_TITLE, GearPackageCopy.INDOOR_COAX_DESC, GearProductArtKind.COAX),
            GearPackageItem("indoor-pass", GearPackageCopy.INDOOR_PASS_TITLE, GearPackageCopy.INDOOR_PASS_DESC, GearProductArtKind.PASS_THROUGH),
            GearPackageItem("indoor-antenna", GearPackageCopy.INDOOR_ANTENNA_TITLE, GearPackageCopy.INDOOR_ANTENNA_DESC, GearProductArtKind.ANTENNA),
            GearPackageItem("indoor-mount", GearPackageCopy.INDOOR_MOUNT_TITLE, GearPackageCopy.INDOOR_MOUNT_DESC, GearProductArtKind.MOUNT),
        ),
        extras = listOf(
            GearPackageItem("indoor-spare-coax", GearPackageCopy.INDOOR_SPARE_COAX_TITLE, GearPackageCopy.INDOOR_SPARE_COAX_DESC, GearProductArtKind.COAX),
            GearPackageItem("indoor-pigtail", GearPackageCopy.INDOOR_PIGTAIL_TITLE, GearPackageCopy.INDOOR_PIGTAIL_DESC, GearProductArtKind.ADAPTER),
            GearPackageItem("indoor-sealant", GearPackageCopy.INDOOR_SEALANT_TITLE, GearPackageCopy.INDOOR_SEALANT_DESC, GearProductArtKind.SEALANT),
            GearPackageItem("indoor-hardware", GearPackageCopy.INDOOR_HARDWARE_TITLE, GearPackageCopy.INDOOR_HARDWARE_DESC, GearProductArtKind.HARDWARE),
        ),
    )

    val outdoor = GearPackage(
        id = GearPackageId.OUTDOOR,
        title = GearPackageCopy.OUTDOOR_TITLE,
        blurb = GearPackageCopy.OUTDOOR_BLURB,
        cardTag = "kl-gear-package-outdoor",
        shopTag = "kl-gear-package-outdoor-shop",
        items = listOf(
            GearPackageItem("outdoor-node", GearPackageCopy.OUTDOOR_NODE_TITLE, GearPackageCopy.OUTDOOR_NODE_DESC, GearProductArtKind.NODE),
            GearPackageItem("outdoor-solar", GearPackageCopy.OUTDOOR_SOLAR_TITLE, GearPackageCopy.OUTDOOR_SOLAR_DESC, GearProductArtKind.SOLAR),
            GearPackageItem("outdoor-battery", GearPackageCopy.OUTDOOR_BATTERY_TITLE, GearPackageCopy.OUTDOOR_BATTERY_DESC, GearProductArtKind.BATTERY),
            GearPackageItem("outdoor-box", GearPackageCopy.OUTDOOR_BOX_TITLE, GearPackageCopy.OUTDOOR_BOX_DESC, GearProductArtKind.ENCLOSURE),
            GearPackageItem("outdoor-antenna", GearPackageCopy.OUTDOOR_ANTENNA_TITLE, GearPackageCopy.OUTDOOR_ANTENNA_DESC, GearProductArtKind.ANTENNA),
            GearPackageItem("outdoor-mount", GearPackageCopy.OUTDOOR_MOUNT_TITLE, GearPackageCopy.OUTDOOR_MOUNT_DESC, GearProductArtKind.MOUNT),
        ),
        extras = listOf(
            GearPackageItem("outdoor-spare-coax", GearPackageCopy.OUTDOOR_SPARE_COAX_TITLE, GearPackageCopy.OUTDOOR_SPARE_COAX_DESC, GearProductArtKind.COAX),
            GearPackageItem("outdoor-adapter", GearPackageCopy.OUTDOOR_ADAPTER_TITLE, GearPackageCopy.OUTDOOR_ADAPTER_DESC, GearProductArtKind.ADAPTER),
            GearPackageItem("outdoor-sealant", GearPackageCopy.OUTDOOR_SEALANT_TITLE, GearPackageCopy.OUTDOOR_SEALANT_DESC, GearProductArtKind.SEALANT),
            GearPackageItem("outdoor-hardware", GearPackageCopy.OUTDOOR_HARDWARE_TITLE, GearPackageCopy.OUTDOOR_HARDWARE_DESC, GearProductArtKind.HARDWARE),
        ),
    )

    val all = listOf(indoor, outdoor)
    fun byId(id: GearPackageId) = all.first { it.id == id }
}

@Composable
fun GearPackageDetailScreen(pack: GearPackage, openUrl: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().testTag("kl-gear-package-detail").padding(horizontal = 14.dp, vertical = 4.dp)) {
        SettingsBackTitle(pack.title, onBack, backTag = "kl-gear-package-back", titleSize = 20.sp)
        LazyColumn(
            Modifier.fillMaxSize().testTag("kl-gear-package-detail-list"),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(pack.blurb, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 4.dp))
            }
            item {
                Text(
                    GearPackageCopy.BAND_WARNING,
                    color = KeylineColors.Dim,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).testTag("kl-gear-package-band-warning"),
                )
            }
            items(pack.items, key = { it.id }) { item ->
                GearPackageItemRow(item)
            }
            item {
                Text(
                    GearPackageCopy.EXTRAS,
                    color = KeylineColors.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).testTag("kl-gear-package-extras"),
                )
            }
            items(pack.extras, key = { it.id }) { item ->
                GearPackageItemRow(item)
            }
            item {
                GearButton(GearCopy.SHOP, "kl-gear-package-detail-shop", primary = true) { openUrl(GearPackages.STORE_URL) }
            }
            item {
                Text(
                    GearPackageCopy.TRADEMARK,
                    color = KeylineColors.Dim,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp).testTag("kl-gear-package-trademark"),
                )
            }
        }
    }
}

@Composable
private fun GearPackageItemRow(item: GearPackageItem) {
    GearCard(Modifier.testTag("kl-gear-package-item-${item.id}")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(80.dp)) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    GearProductArt(item.art, Modifier.size(56.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(GearPackageCopy.PLACEHOLDER, color = KeylineColors.Dim, fontSize = 10.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(item.description, color = KeylineColors.Muted, fontSize = 13.sp)
            }
        }
    }
}

private val INK = Color(0xFFECF2FF)
private val MINT = Color(0xFF2EFF9A)
private val SUN = Color(0xFFF5B942)

@Composable
fun GearProductArt(kind: GearProductArtKind, modifier: Modifier = Modifier) = Canvas(modifier) {
    val w = size.width
    val h = size.height
    val sw = w * 0.06f
    when (kind) {
        GearProductArtKind.NODE -> nodeArt(w, h, sw)
        GearProductArtKind.USB -> usbArt(w, h, sw)
        GearProductArtKind.COAX -> coaxArt(w, h, sw)
        GearProductArtKind.PASS_THROUGH -> passArt(w, h, sw)
        GearProductArtKind.ANTENNA -> antennaArt(w, h, sw)
        GearProductArtKind.MOUNT -> mountArt(w, h, sw)
        GearProductArtKind.SOLAR -> solarArt(w, h, sw)
        GearProductArtKind.BATTERY -> batteryArt(w, h, sw)
        GearProductArtKind.ENCLOSURE -> enclosureArt(w, h, sw)
        GearProductArtKind.ADAPTER -> adapterArt(w, h, sw)
        GearProductArtKind.SEALANT -> sealantArt(w, h, sw)
        GearProductArtKind.HARDWARE -> hardwareArt(w, h, sw)
    }
}

private fun DrawScope.nodeArt(w: Float, h: Float, sw: Float) {
    drawRoundRect(INK, Offset(w * .16f, h * .22f), Size(w * .68f, h * .56f), CornerRadius(w * .06f), style = Stroke(sw))
    drawCircle(MINT, w * .06f, Offset(w * .32f, h * .42f))
    drawCircle(MINT, w * .06f, Offset(w * .48f, h * .42f))
    drawLine(INK, Offset(w * .30f, h * .62f), Offset(w * .70f, h * .62f), sw * .8f, StrokeCap.Round)
    drawLine(INK, Offset(w * .50f, h * .22f), Offset(w * .50f, h * .08f), sw, StrokeCap.Round)
}

private fun DrawScope.usbArt(w: Float, h: Float, sw: Float) {
    drawRoundRect(INK, Offset(w * .22f, h * .28f), Size(w * .36f, h * .44f), CornerRadius(w * .05f), style = Stroke(sw))
    drawLine(INK, Offset(w * .58f, h * .50f), Offset(w * .82f, h * .50f), sw, StrokeCap.Round)
    drawLine(MINT, Offset(w * .40f, h * .38f), Offset(w * .34f, h * .52f), sw, StrokeCap.Round)
    drawLine(MINT, Offset(w * .34f, h * .52f), Offset(w * .44f, h * .50f), sw, StrokeCap.Round)
    drawLine(MINT, Offset(w * .44f, h * .50f), Offset(w * .36f, h * .64f), sw, StrokeCap.Round)
}

private fun DrawScope.coaxArt(w: Float, h: Float, sw: Float) {
    drawCircle(INK, w * .10f, Offset(w * .18f, h * .50f), style = Stroke(sw))
    drawLine(INK, Offset(w * .28f, h * .50f), Offset(w * .72f, h * .50f), sw * 1.2f, StrokeCap.Round)
    drawCircle(INK, w * .10f, Offset(w * .82f, h * .50f), style = Stroke(sw))
    drawLine(MINT, Offset(w * .40f, h * .42f), Offset(w * .52f, h * .58f), sw * .7f, StrokeCap.Round)
}

private fun DrawScope.passArt(w: Float, h: Float, sw: Float) {
    drawRect(INK, Offset(w * .18f, h * .18f), Size(w * .28f, h * .64f), style = Stroke(sw))
    drawLine(INK, Offset(w * .46f, h * .18f), Offset(w * .46f, h * .82f), sw)
    drawLine(MINT, Offset(w * .30f, h * .50f), Offset(w * .82f, h * .50f), sw, StrokeCap.Round)
    drawCircle(INK, w * .07f, Offset(w * .82f, h * .50f), style = Stroke(sw))
}

private fun DrawScope.antennaArt(w: Float, h: Float, sw: Float) {
    drawLine(INK, Offset(w * .50f, h * .90f), Offset(w * .50f, h * .28f), sw * 1.2f, StrokeCap.Round)
    drawRoundRect(INK, Offset(w * .36f, h * .70f), Size(w * .28f, h * .16f), CornerRadius(w * .04f), style = Stroke(sw))
    drawLine(MINT, Offset(w * .50f, h * .28f), Offset(w * .50f, h * .10f), sw, StrokeCap.Round)
    drawLine(MINT, Offset(w * .50f, h * .10f), Offset(w * .38f, h * .22f), sw, StrokeCap.Round)
    drawLine(MINT, Offset(w * .50f, h * .10f), Offset(w * .62f, h * .22f), sw, StrokeCap.Round)
}

private fun DrawScope.mountArt(w: Float, h: Float, sw: Float) {
    drawLine(INK, Offset(w * .22f, h * .22f), Offset(w * .22f, h * .82f), sw * 1.3f, StrokeCap.Round)
    drawRoundRect(INK, Offset(w * .22f, h * .40f), Size(w * .50f, h * .20f), CornerRadius(w * .04f), style = Stroke(sw))
    drawCircle(MINT, sw, Offset(w * .38f, h * .50f))
    drawCircle(MINT, sw, Offset(w * .58f, h * .50f))
}

private fun DrawScope.solarArt(w: Float, h: Float, sw: Float) {
    drawCircle(SUN, w * .08f, Offset(w * .82f, h * .16f))
    drawRect(INK, Offset(w * .16f, h * .28f), Size(w * .58f, h * .46f), style = Stroke(sw))
    for (i in 1..2) {
        val x = w * (.16f + .58f * i / 3f)
        drawLine(INK, Offset(x, h * .28f), Offset(x, h * .74f), sw * .6f)
    }
    drawLine(INK, Offset(w * .16f, h * .51f), Offset(w * .74f, h * .51f), sw * .6f)
}

private fun DrawScope.batteryArt(w: Float, h: Float, sw: Float) {
    drawRoundRect(INK, Offset(w * .24f, h * .28f), Size(w * .48f, h * .50f), CornerRadius(w * .06f), style = Stroke(sw))
    drawRect(INK, Offset(w * .42f, h * .18f), Size(w * .16f, h * .10f))
    drawLine(MINT, Offset(w * .36f, h * .42f), Offset(w * .36f, h * .64f), sw, StrokeCap.Round)
    drawLine(MINT, Offset(w * .50f, h * .42f), Offset(w * .50f, h * .64f), sw, StrokeCap.Round)
    drawLine(MINT, Offset(w * .64f, h * .50f), Offset(w * .64f, h * .64f), sw, StrokeCap.Round)
}

private fun DrawScope.enclosureArt(w: Float, h: Float, sw: Float) {
    drawRoundRect(INK, Offset(w * .18f, h * .22f), Size(w * .64f, h * .58f), CornerRadius(w * .08f), style = Stroke(sw))
    drawRoundRect(INK, Offset(w * .28f, h * .32f), Size(w * .44f, h * .38f), CornerRadius(w * .05f), style = Stroke(sw * .8f))
    drawCircle(MINT, w * .05f, Offset(w * .50f, h * .51f))
}

private fun DrawScope.adapterArt(w: Float, h: Float, sw: Float) {
    drawCircle(INK, w * .10f, Offset(w * .22f, h * .50f), style = Stroke(sw))
    drawRoundRect(INK, Offset(w * .32f, h * .40f), Size(w * .36f, h * .20f), CornerRadius(w * .04f), style = Stroke(sw))
    drawCircle(INK, w * .10f, Offset(w * .78f, h * .50f), style = Stroke(sw))
    drawLine(MINT, Offset(w * .22f, h * .50f), Offset(w * .32f, h * .50f), sw * .8f, StrokeCap.Round)
}

private fun DrawScope.sealantArt(w: Float, h: Float, sw: Float) {
    drawRoundRect(INK, Offset(w * .34f, h * .16f), Size(w * .32f, h * .28f), CornerRadius(w * .04f), style = Stroke(sw))
    drawRoundRect(INK, Offset(w * .28f, h * .42f), Size(w * .44f, h * .40f), CornerRadius(w * .08f), style = Stroke(sw))
    drawLine(MINT, Offset(w * .50f, h * .52f), Offset(w * .50f, h * .70f), sw, StrokeCap.Round)
}

private fun DrawScope.hardwareArt(w: Float, h: Float, sw: Float) {
    drawCircle(INK, w * .16f, Offset(w * .32f, h * .42f), style = Stroke(sw))
    drawCircle(INK, w * .07f, Offset(w * .32f, h * .42f), style = Stroke(sw * .8f))
    drawRoundRect(INK, Offset(w * .56f, h * .30f), Size(w * .24f, h * .46f), CornerRadius(w * .04f), style = Stroke(sw))
    drawLine(MINT, Offset(w * .62f, h * .42f), Offset(w * .74f, h * .42f), sw * .7f, StrokeCap.Round)
    drawLine(MINT, Offset(w * .62f, h * .54f), Offset(w * .74f, h * .54f), sw * .7f, StrokeCap.Round)
}

package pc.android.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * KeyLine 2.2.12 (draft): setup kits on the Mesh tab (Outdoor, Indoor, Car, Hiking).
 *
 * Privacy: this file makes NO network request. Every picture is a bundled vector drawing (Compose Canvas), no photos, nothing hotlinked.
 * A Shop button opens the Archon store in the browser only when the user taps it.
 *
 * Store structure (from the store team, 8 Dec 2026): products at /shop/<slug>, kits at /shop/kit/<slug>.
 * Every product and kit has a [live] flag that defaults to OFF. While it is off the screen shows "Coming soon" and has NO link.
 * Flip a flag only when the store feed says the page is live. Slugs below are PLACEHOLDERS until the feed arrives.
 * Never link to admin.archonaerospace.com. Prices are shown only when the feed gives a maker list price ([priceText]); none is invented.
 */

enum class KitId(val slug: String) { OUTDOOR("outdoor"), INDOOR("indoor"), CAR("car"), HIKING("hiking") }

data class KitProduct(
    val slug: String,
    val title: String,
    val maker: String?,
    val spec: String,
    val art: GearProductArtKind,
    val live: Boolean = false,
    val priceText: String? = null,
)

data class MeshKit(
    val id: KitId,
    val title: String,
    val line: String,
    val blurb: String,
    val products: List<KitProduct>,
    val extras: List<KitProduct> = emptyList(),
    val footer: String,
    val live: Boolean = false,
    val priceText: String? = null,
)

object MeshStoreLinks {
    const val BASE = "https://archonaerospace.com/shop"
    private val SLUG = Regex("[a-z0-9]+(-[a-z0-9]+)*")
    fun productUrl(slug: String): String? = if (SLUG.matches(slug)) "$BASE/$slug" else null
    fun kitUrl(slug: String): String? = if (SLUG.matches(slug)) "$BASE/kit/$slug" else null
    /** The link a kit's Shop button opens, or null while the kit is not live (no link at all). */
    fun link(kit: MeshKit): String? = if (kit.live) kitUrl(kit.id.slug) else null
    fun link(p: KitProduct): String? = if (p.live) productUrl(p.slug) else null
}

object MeshKitCopy {
    const val PICK = "Pick a setup"
    const val COMING_SOON = "Coming soon"
    const val SHOP = "Shop"
    const val MAKER = "Maker"
    const val MAKERS_NOTE = "Product names belong to their makers. Not affiliated."
    const val PARKED = "Set it up while parked. Don't use your phone while driving."
    const val OUTDOOR_LINE = "Solar node for a roof or pole."
    const val INDOOR_LINE = "Plug-in node, antenna outside."
    const val CAR_LINE = "Node for the road."
    const val HIKING_LINE = "Pocket node for the trail."
    const val CAR_BLURB = "A node and antenna for your vehicle."
    const val HIKING_BLURB = "A small node you carry. No cell signal needed."
    const val CAR_NODE_TITLE = "RAK WisBlock node"
    const val CAR_CHARGER_TITLE = "USB car charger"
    const val CAR_CHARGER_DESC = "Powers the node from a USB socket in the vehicle."
    const val CAR_ANTENNA_TITLE = "Vehicle antenna"
    const val CAR_ANTENNA_DESC = "A 50 ohm LoRa antenna tuned to your region's band, for example the RAK WisMesh Blade (915 or 868 MHz)."
    const val CAR_MOUNT_TITLE = "Antenna mount"
    const val CAR_MOUNT_DESC = "A mount that holds the antenna on the vehicle."
    const val CAR_COAX_TITLE = "Low-loss coax"
    const val CAR_COAX_DESC = "Short 50 ohm coax to the antenna. Keep it short; cable eats range."
    const val HIKE_T1000_TITLE = "SenseCAP Card Tracker T1000-E"
    const val HIKE_T1000_DESC = "IP65-rated, ready-to-go handheld with GPS. Listed as a current community favorite on meshtastic.org."
    const val HIKE_TECHO_TITLE = "T-Echo"
    const val HIKE_TECHO_DESC = "All-in-one unit with E-Ink screen, GPS and battery in an injection-molded case. Listed on meshtastic.org."
    const val HIKE_BANK_TITLE = "USB power bank"
    const val HIKE_BANK_DESC = "To recharge the node on the trail."
    const val HIKE_CLIP_TITLE = "Lanyard or pack clip"
    const val HIKE_CLIP_DESC = "Keeps the node on you, with the antenna up."
}

object MeshKits {
    private fun p(slug: String, title: String, maker: String?, spec: String, art: GearProductArtKind) = KitProduct(slug, title, maker, spec, art)

    private val RAK = "RAKwireless"
    val outdoor = MeshKit(
        KitId.OUTDOOR, "Outdoor", MeshKitCopy.OUTDOOR_LINE, GearPackageCopy.OUTDOOR_BLURB,
        products = listOf(
            p("rak-wismesh-repeater", GearPackageCopy.OUTDOOR_NODE_TITLE, RAK, GearPackageCopy.OUTDOOR_NODE_DESC, GearProductArtKind.NODE),
            p("outdoor-solar-panel", GearPackageCopy.OUTDOOR_SOLAR_TITLE, null, GearPackageCopy.OUTDOOR_SOLAR_DESC, GearProductArtKind.SOLAR),
            p("outdoor-battery", GearPackageCopy.OUTDOOR_BATTERY_TITLE, null, GearPackageCopy.OUTDOOR_BATTERY_DESC, GearProductArtKind.BATTERY),
            p("outdoor-box", GearPackageCopy.OUTDOOR_BOX_TITLE, null, GearPackageCopy.OUTDOOR_BOX_DESC, GearProductArtKind.ENCLOSURE),
            p("outdoor-antenna", GearPackageCopy.OUTDOOR_ANTENNA_TITLE, null, GearPackageCopy.OUTDOOR_ANTENNA_DESC, GearProductArtKind.ANTENNA),
            p("outdoor-mount", GearPackageCopy.OUTDOOR_MOUNT_TITLE, null, GearPackageCopy.OUTDOOR_MOUNT_DESC, GearProductArtKind.MOUNT),
        ),
        extras = listOf(
            p("outdoor-spare-coax", GearPackageCopy.OUTDOOR_SPARE_COAX_TITLE, null, GearPackageCopy.OUTDOOR_SPARE_COAX_DESC, GearProductArtKind.COAX),
            p("outdoor-adapters", GearPackageCopy.OUTDOOR_ADAPTER_TITLE, null, GearPackageCopy.OUTDOOR_ADAPTER_DESC, GearProductArtKind.ADAPTER),
            p("outdoor-sealant", GearPackageCopy.OUTDOOR_SEALANT_TITLE, null, GearPackageCopy.OUTDOOR_SEALANT_DESC, GearProductArtKind.SEALANT),
            p("outdoor-hardware", GearPackageCopy.OUTDOOR_HARDWARE_TITLE, null, GearPackageCopy.OUTDOOR_HARDWARE_DESC, GearProductArtKind.HARDWARE),
        ),
        footer = GearPackageCopy.BAND_WARNING + " " + GearPackageCopy.TRADEMARK,
    )
    val indoor = MeshKit(
        KitId.INDOOR, "Indoor", MeshKitCopy.INDOOR_LINE, GearPackageCopy.INDOOR_BLURB,
        products = listOf(
            p("rak-wisblock-starter-kit", GearPackageCopy.INDOOR_NODE_TITLE, RAK, GearPackageCopy.INDOOR_NODE_DESC, GearProductArtKind.NODE),
            p("indoor-usb-power", GearPackageCopy.INDOOR_USB_TITLE, null, GearPackageCopy.INDOOR_USB_DESC, GearProductArtKind.USB),
            p("indoor-coax", GearPackageCopy.INDOOR_COAX_TITLE, null, GearPackageCopy.INDOOR_COAX_DESC, GearProductArtKind.COAX),
            p("indoor-pass-through", GearPackageCopy.INDOOR_PASS_TITLE, null, GearPackageCopy.INDOOR_PASS_DESC, GearProductArtKind.PASS_THROUGH),
            p("indoor-antenna", GearPackageCopy.INDOOR_ANTENNA_TITLE, null, GearPackageCopy.INDOOR_ANTENNA_DESC, GearProductArtKind.ANTENNA),
            p("indoor-mount", GearPackageCopy.INDOOR_MOUNT_TITLE, null, GearPackageCopy.INDOOR_MOUNT_DESC, GearProductArtKind.MOUNT),
        ),
        extras = listOf(
            p("indoor-spare-coax", GearPackageCopy.INDOOR_SPARE_COAX_TITLE, null, GearPackageCopy.INDOOR_SPARE_COAX_DESC, GearProductArtKind.COAX),
            p("indoor-pigtail", GearPackageCopy.INDOOR_PIGTAIL_TITLE, null, GearPackageCopy.INDOOR_PIGTAIL_DESC, GearProductArtKind.ADAPTER),
            p("indoor-sealant", GearPackageCopy.INDOOR_SEALANT_TITLE, null, GearPackageCopy.INDOOR_SEALANT_DESC, GearProductArtKind.SEALANT),
            p("indoor-hardware", GearPackageCopy.INDOOR_HARDWARE_TITLE, null, GearPackageCopy.INDOOR_HARDWARE_DESC, GearProductArtKind.HARDWARE),
        ),
        footer = GearPackageCopy.BAND_WARNING + " " + GearPackageCopy.TRADEMARK,
    )
    val car = MeshKit(
        KitId.CAR, "Car", MeshKitCopy.CAR_LINE, MeshKitCopy.CAR_BLURB,
        products = listOf(
            p("rak-wisblock-starter-kit", MeshKitCopy.CAR_NODE_TITLE, RAK, GearPackageCopy.INDOOR_NODE_DESC, GearProductArtKind.NODE),
            p("car-usb-charger", MeshKitCopy.CAR_CHARGER_TITLE, null, MeshKitCopy.CAR_CHARGER_DESC, GearProductArtKind.USB),
            p("car-antenna", MeshKitCopy.CAR_ANTENNA_TITLE, null, MeshKitCopy.CAR_ANTENNA_DESC, GearProductArtKind.ANTENNA),
            p("car-antenna-mount", MeshKitCopy.CAR_MOUNT_TITLE, null, MeshKitCopy.CAR_MOUNT_DESC, GearProductArtKind.MOUNT),
            p("car-coax", MeshKitCopy.CAR_COAX_TITLE, null, MeshKitCopy.CAR_COAX_DESC, GearProductArtKind.COAX),
        ),
        footer = MeshKitCopy.PARKED + " " + GearPackageCopy.BAND_WARNING + " " + GearPackageCopy.TRADEMARK,
    )
    val hiking = MeshKit(
        KitId.HIKING, "Hiking", MeshKitCopy.HIKING_LINE, MeshKitCopy.HIKING_BLURB,
        products = listOf(
            p("seeed-sensecap-t1000-e", MeshKitCopy.HIKE_T1000_TITLE, "Seeed Studio", MeshKitCopy.HIKE_T1000_DESC, GearProductArtKind.NODE),
            p("lilygo-t-echo", MeshKitCopy.HIKE_TECHO_TITLE, "LILYGO", MeshKitCopy.HIKE_TECHO_DESC, GearProductArtKind.NODE),
            p("hiking-power-bank", MeshKitCopy.HIKE_BANK_TITLE, null, MeshKitCopy.HIKE_BANK_DESC, GearProductArtKind.BATTERY),
            p("hiking-clip", MeshKitCopy.HIKE_CLIP_TITLE, null, MeshKitCopy.HIKE_CLIP_DESC, GearProductArtKind.HARDWARE),
        ),
        footer = GearPackageCopy.BAND_WARNING + " " + MeshKitCopy.MAKERS_NOTE,
    )

    /** Screen order: outdoor and indoor first (the main kits), then car and hiking. */
    val all = listOf(outdoor, indoor, car, hiking)
    fun byId(id: KitId?) = all.firstOrNull { it.id == id }
}

private val INK = Color(0xFFECF2FF)
private val MINT = Color(0xFF2EFF9A)
private val SUN = Color(0xFFF5B942)

/** Kit icon: KeyLine's own vector drawing (no photo, no network). */
@Composable
fun MeshKitIcon(id: KitId, modifier: Modifier = Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val sw = w * .055f
    val st = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(c: Color, x1: Float, y1: Float, x2: Float, y2: Float, k: Float = 1f) =
        drawLine(c, Offset(w * x1, h * y1), Offset(w * x2, h * y2), sw * k, StrokeCap.Round)
    when (id) {
        KitId.OUTDOOR -> { // sun, solar panel on a pole, antenna on top
            drawCircle(SUN, w * .09f, Offset(w * .82f, h * .16f))
            val panel = Path().apply { moveTo(w * .14f, h * .62f); lineTo(w * .30f, h * .40f); lineTo(w * .74f, h * .40f); lineTo(w * .58f, h * .62f); close() }
            drawPath(panel, INK, style = st)
            line(INK, .44f, .40f, .36f, .62f, .6f); line(INK, .59f, .40f, .51f, .62f, .6f)
            line(INK, .36f, .62f, .36f, .92f); line(INK, .26f, .92f, .46f, .92f)
            line(MINT, .52f, .40f, .52f, .12f); line(MINT, .52f, .12f, .44f, .2f); line(MINT, .52f, .12f, .60f, .2f)
        }
        KitId.INDOOR -> { // house, node inside, antenna outside
            val house = Path().apply { moveTo(w * .14f, h * .50f); lineTo(w * .46f, h * .20f); lineTo(w * .78f, h * .50f); moveTo(w * .22f, h * .44f); lineTo(w * .22f, h * .86f); lineTo(w * .70f, h * .86f); lineTo(w * .70f, h * .44f) }
            drawPath(house, INK, style = st)
            drawRoundRect(MINT, Offset(w * .34f, h * .56f), Size(w * .24f, h * .16f), CornerRadius(w * .03f), style = st)
            line(MINT, .88f, .62f, .88f, .20f); line(MINT, .88f, .20f, .81f, .27f); line(MINT, .88f, .20f, .95f, .27f)
        }
        KitId.CAR -> { // car with an antenna on the roof
            val body = Path().apply { moveTo(w * .08f, h * .70f); lineTo(w * .08f, h * .56f); lineTo(w * .22f, h * .50f); lineTo(w * .32f, h * .34f); lineTo(w * .66f, h * .34f); lineTo(w * .78f, h * .50f); lineTo(w * .92f, h * .56f); lineTo(w * .92f, h * .70f); close() }
            drawPath(body, INK, style = st)
            drawCircle(INK, w * .09f, Offset(w * .28f, h * .72f), style = st); drawCircle(INK, w * .09f, Offset(w * .72f, h * .72f), style = st)
            line(MINT, .50f, .34f, .50f, .10f); line(MINT, .50f, .10f, .43f, .17f); line(MINT, .50f, .10f, .57f, .17f)
        }
        KitId.HIKING -> { // two peaks, a signal above
            val m = Path().apply { moveTo(w * .06f, h * .84f); lineTo(w * .36f, h * .34f); lineTo(w * .54f, h * .62f); lineTo(w * .66f, h * .46f); lineTo(w * .94f, h * .84f); close() }
            drawPath(m, INK, style = st)
            drawCircle(MINT, w * .045f, Offset(w * .36f, h * .20f))
            drawArc(MINT, 225f, 90f, false, Offset(w * .36f - w * .12f, h * .20f - w * .12f), Size(w * .24f, w * .24f), style = st)
        }
    }
}

/** Shop button when live; "Coming soon" (no link, not tappable) when not. */
@Composable
private fun StatusPill(url: String?, tag: String, openShop: (String) -> Unit, modifier: Modifier = Modifier) {
    if (url != null) {
        Box(modifier.height(36.dp).clip(CircleShape).background(KeylineColors.Accent).clickable { openShop(url) }.padding(horizontal = 18.dp).testTag(tag),
            contentAlignment = Alignment.Center) {
            Text(MeshKitCopy.SHOP, color = KeylineColors.AccentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    } else {
        Box(modifier.height(36.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh).padding(horizontal = 18.dp).testTag(tag),
            contentAlignment = Alignment.Center) {
            Text(MeshKitCopy.COMING_SOON, color = KeylineColors.Muted, fontSize = 13.sp)
        }
    }
}

/** Two-by-two grid of kit cards. Tap a card to see what is in the kit. */
@Composable
fun MeshKitGrid(kits: List<MeshKit>, onOpen: (KitId) -> Unit, openShop: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("kl-mesh-kits"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        kits.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { k ->
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface)
                            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(18.dp))
                            .clickable(role = Role.Button) { onOpen(k.id) }
                            .semantics { contentDescription = k.title + " kit. " + k.line }
                            .padding(14.dp).testTag("kl-mesh-kit-" + k.id.slug),
                    ) {
                        Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                            MeshKitIcon(k.id, Modifier.size(50.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(k.title, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(k.line, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                        k.priceText?.let { Text(it, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp).testTag("kl-mesh-kit-price-" + k.id.slug)) }
                        Spacer(Modifier.weight(1f))
                        Spacer(Modifier.height(10.dp))
                        StatusPill(MeshStoreLinks.link(k), "kl-mesh-kit-" + k.id.slug + "-shop", openShop, Modifier.fillMaxWidth())
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** What is in a kit: product rows with a drawing, maker, verified spec line and its own Shop or Coming soon. */
@Composable
fun MeshKitDetailScreen(kit: MeshKit, openShop: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().testTag("kl-mesh-kit-detail").padding(horizontal = 14.dp, vertical = 4.dp)) {
        SettingsBackTitle(kit.title + " kit", onBack, backTag = "kl-mesh-kit-back", titleSize = 20.sp)
        LazyColumn(Modifier.fillMaxSize().testTag("kl-mesh-kit-list"), contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface), contentAlignment = Alignment.Center) {
                        MeshKitIcon(kit.id, Modifier.size(56.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(kit.blurb, color = KeylineColors.Muted, fontSize = 14.sp)
                        kit.priceText?.let { Text(it, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
            }
            item { StatusPill(MeshStoreLinks.link(kit), "kl-mesh-kit-detail-shop", openShop, Modifier.fillMaxWidth()) }
            items(kit.products, key = { it.slug + it.title }) { MeshProductRow(it, openShop) }
            if (kit.extras.isNotEmpty()) {
                item { Text(GearPackageCopy.EXTRAS, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp).testTag("kl-mesh-kit-extras")) }
                items(kit.extras, key = { it.slug + it.title }) { MeshProductRow(it, openShop) }
            }
            item { Text(kit.footer, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp).testTag("kl-mesh-kit-footer")) }
        }
    }
}

@Composable
private fun MeshProductRow(p: KitProduct, openShop: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface).padding(14.dp).testTag("kl-mesh-product-" + p.slug),
        verticalAlignment = Alignment.Top) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
            GearProductArt(p.art, Modifier.size(50.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            p.maker?.let { Text(MeshKitCopy.MAKER + ": " + it, color = KeylineColors.Accent, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)) }
            Text(p.spec, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            p.priceText?.let { Text(it, color = KeylineColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp)) }
            Spacer(Modifier.height(8.dp))
            StatusPill(MeshStoreLinks.link(p), "kl-mesh-product-" + p.slug + "-shop", openShop)
        }
    }
}

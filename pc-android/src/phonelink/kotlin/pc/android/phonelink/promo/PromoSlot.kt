package pc.android.phonelink.promo

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors

/**
 * The single featured slot. Shown only where [PromoPolicy.allowed] (the Phone Link upgrade screen).
 * One pick per screen view, at most [PromoPolicy.MAX_IMPRESSIONS_PER_SESSION] views per app session, X hides it for the session.
 * Images are local only (bundled asset or the Source B cache file); this file does no network I/O.
 */
@Composable
fun PromoSlot(
    screen: PromoScreen,
    source: AdSource,
    session: PromoSession,
    onOpen: (String) -> Unit,
    roll: () -> Double = { kotlin.random.Random.nextDouble() },
) {
    if (!PromoPolicy.allowed(screen)) return
    // One rotation per screen view: picked once when the screen is shown, and the impression counted once.
    val entry = remember { if (session.canShow()) PromoRotator.forView(source.entries(), session.impressions, roll()) else null }
    var visible by remember { mutableStateOf(entry != null && session.recordImpression()) }
    val e = entry ?: return
    if (!visible) return
    val ctx = LocalContext.current
    val bitmap: ImageBitmap? = remember(e.image) {
        e.image?.let { path ->
            runCatching {
                (if (path.startsWith("/")) java.io.File(path).inputStream() else ctx.assets.open(path))
                    .use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            }.getOrNull()
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .clickable { onOpen(e.link) }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp).testTag("kl-promo-slot"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(KeylineColors.Obsidian)
            .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).testTag("kl-promo-art"), contentAlignment = Alignment.Center) {
            if (bitmap != null) Image(bitmap, e.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(PromoCopy.PLACEHOLDER, color = KeylineColors.Amber, fontSize = 7.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.testTag("kl-promo-placeholder"))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(PromoCopy.LABEL, color = KeylineColors.Muted, fontSize = 11.sp)
            Text(e.title, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-promo-title"))
            Text(e.line, color = KeylineColors.Accent, fontSize = 13.sp, modifier = Modifier.testTag("kl-promo-line"))
        }
        IconButton({ session.dismiss(); visible = false }, Modifier.testTag("kl-promo-dismiss")) {
            Icon(Icons.Default.Close, PromoCopy.DISMISS, tint = KeylineColors.Muted)
        }
    }
}

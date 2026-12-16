package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** KeyLine 2.2.17: one line of the Delivery check. [ok] null = not known yet (grey). */
data class DeliveryRow(val label: String, val ok: Boolean?, val detail: String = "", val tag: String)

const val DELIVERY_CHECK_TITLE = "Delivery check"
const val DELIVERY_TEST = "Test alert"
const val DELIVERY_SHARE = "Share log"
const val DELIVERY_REFRESH = "Refresh"
const val DELIVERY_ROW_LINE = "Alerts not arriving?"
const val DELIVERY_LOG_NOTE = "Log has no messages, names or keys."

@Composable
fun DeliveryCheckScreen(rows: List<DeliveryRow>, onTest: () -> Unit, onShare: () -> Unit, onRefresh: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-delivery"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsBackTitle(DELIVERY_CHECK_TITLE, onBack)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(r.tag), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(when (r.ok) { true -> KeylineColors.Accent; false -> KeylineColors.Red; null -> KeylineColors.Dim }))
                    Text(r.label, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp).weight(1f))
                    if (r.detail.isNotEmpty()) Text(r.detail, color = KeylineColors.Muted, fontSize = 13.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onRefresh, Modifier.testTag("kl-delivery-refresh")) { Text(DELIVERY_REFRESH, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
            TextButton(onTest, Modifier.testTag("kl-delivery-test")) { Text(DELIVERY_TEST, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
            TextButton(onShare, Modifier.testTag("kl-delivery-share")) { Text(DELIVERY_SHARE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
        }
        Text(DELIVERY_LOG_NOTE, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

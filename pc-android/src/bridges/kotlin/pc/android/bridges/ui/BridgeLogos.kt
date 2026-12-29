package pc.android.bridges.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.R
import pc.android.home.KeylineColors
import pc.bridge.api.BridgeKind

/** iMessage and Google Messages use a neutral chat bubble; their names label the card. Sources and brand terms are recorded in LOGOS.md and the third-party notices. */
internal fun bridgeLogoResource(kind: BridgeKind): Int? = when (kind) {
    BridgeKind.IMESSAGE_BLUEBUBBLES -> R.drawable.kl_bridge_neutral_chat
    BridgeKind.WHATSAPP -> R.drawable.kl_bridge_whatsapp
    BridgeKind.SIGNAL -> R.drawable.kl_bridge_signal
    BridgeKind.TELEGRAM -> R.drawable.kl_bridge_telegram
    BridgeKind.MESSENGER -> R.drawable.kl_bridge_messenger
    BridgeKind.INSTAGRAM -> R.drawable.kl_bridge_instagram
    BridgeKind.GOOGLE_MESSAGES -> R.drawable.kl_bridge_neutral_chat
    BridgeKind.MESHCORE -> R.drawable.kl_bridge_meshcore
    BridgeKind.X -> R.drawable.kl_bridge_x
    BridgeKind.DISCORD -> R.drawable.kl_bridge_discord
    BridgeKind.SLACK, BridgeKind.LINKEDIN -> null
}

internal fun bridgeMonogram(kind: BridgeKind): String? = when (kind) {
    BridgeKind.SLACK -> "S"
    BridgeKind.LINKEDIN -> "L"
    else -> null
}

@Composable
internal fun BridgeLogo(kind: BridgeKind) {
    // KeyLine keeps its own dark surface even when the phone is set to light mode.
    val resource = if (kind == BridgeKind.X && KeylineColors.Surface.luminance() < 0.5f) {
        R.drawable.kl_bridge_x_white
    } else bridgeLogoResource(kind)
    val modifier = Modifier.size(28.dp).testTag("kl-bridge-logo-" + kind.id)
    if (resource != null) {
        Image(
            painter = painterResource(resource),
            contentDescription = null, // The adjacent app name already labels this card.
            modifier = modifier,
            contentScale = ContentScale.Fit,
        )
    } else {
        Box(
            modifier = modifier.background(KeylineColors.Outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = bridgeMonogram(kind).orEmpty(),
                color = KeylineColors.Text,
                fontSize = 14.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

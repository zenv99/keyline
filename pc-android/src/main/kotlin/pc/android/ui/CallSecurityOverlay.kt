package pc.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.ui.platform.testTag
import pc.android.AlertSignal
import pc.security.*

/** Maps a live WebRTC call (SimpleX) to badge inputs. Pure, so it is unit-tested; SimpleX's CallView only passes facts. */
object WebRtcCallMapping {
    enum class Candidate { HOST, SRFLX, PRFLX, RELAY }
    fun inputs(connected: Boolean, local: Candidate?, remote: Candidate?, e2eFrames: Boolean, keyChanged: Boolean?, millis: Long, startedRelayOnly: Boolean = false): CallSecurityInputs {
        val transport = when {
            !connected || local == null || remote == null -> null
            // Keyline 1.0.5: a TURN relay on EITHER side carries the media, so the relay (not the peer) sees our IP: RELAY.
            // (was: relay only when both candidates were relay, so a local-relay call showed as DIRECT, "peer sees IP")
            local == Candidate.RELAY || remote == Candidate.RELAY -> Transport.RELAY
            else -> Transport.DIRECT
        }
        // Downgrade: the call started relay-only (IP hidden from the peer) and then went direct.
        val an = if (startedRelayOnly && transport == Transport.DIRECT) setOf(Anomaly.DOWNGRADE) else emptySet()
        return CallSecurityInputs(transport, if (connected) e2eFrames else null, null, true, null, keyChanged, false, millis, an)
    }
}

/**
 * Badge + red anomaly banner for SimpleX's real call screen. Fires the beep + vibration once per new anomaly.
 * Shows nothing extra when everything is fine.
 */
@Composable
fun PcCallSecurityOverlay(inputs: CallSecurityInputs, contactName: String, alert: AlertSignal?, onEndCall: () -> Unit, onAcceptNewKey: () -> Unit, modifier: Modifier = Modifier) {
    val result = BadgeEngine.evaluate(inputs)
    var dismissed by remember { mutableStateOf(emptySet<Anomaly>()) }
    val showing = result.banner.filter { it !in dismissed }
    LaunchedEffect(showing.toSet()) { if (showing.isNotEmpty()) alert?.fire() }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        PcTheme(dark = true, dynamic = false) {
            SecurityBadge(result, contactName)
            // KeyLine 2.2: when a call isn't fully secure, say why right away (no tap needed)
            if (showing.isEmpty() && (result.state == BadgeState.PARTIAL || result.state == BadgeState.NOT_SECURE))
                Text(BadgeEngine.Copy.sentence(result, contactName), color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp, start = 24.dp, end = 24.dp).testTag("pc-badge-why"))
            if (showing.isNotEmpty()) AnomalyBanner(result.copy(banner = showing), contactName, onEndCall = onEndCall,
                onAcceptNewKey = { onAcceptNewKey(); dismissed = dismissed + Anomaly.KEY_CHANGED + Anomaly.KEY_ROTATED },
                onDismiss = { dismissed = dismissed + showing }, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

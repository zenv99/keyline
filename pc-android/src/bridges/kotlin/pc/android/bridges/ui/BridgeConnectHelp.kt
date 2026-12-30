package pc.android.bridges.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.bridge.api.BridgeKind

/** Short steps for bridges that connect with something other than a QR code. */
internal fun bridgeConnectSteps(kind: BridgeKind): List<String> = when (kind) {
    BridgeKind.WHATSAPP -> listOf(
        "Enter the phone number you use with WhatsApp, starting with + and the country code.",
        "Tap Get pairing code.",
        "In WhatsApp, open Linked devices > Link a device > Link with phone number.",
        "Enter the code shown here in WhatsApp."
    )
    BridgeKind.IMESSAGE_BLUEBUBBLES -> listOf(
        "Install BlueBubbles Server from bluebubbles.app on your Mac. Keep the Mac on.",
        "In BlueBubbles Server settings, find the server address.",
        "Enter that address and the password you set for BlueBubbles below.",
        "Tap Test & Connect."
    )
    BridgeKind.MESSENGER -> listOf(
        "On a computer, sign in at facebook.com or messenger.com in Chrome.",
        "Press F12. Open Application > Cookies and pick the site.",
        "Copy the values for c_user, xs and datr.",
        "Paste below in this form, with your values: {\"c_user\":\"…\",\"xs\":\"…\",\"datr\":\"…\"} Then tap Connect."
    )
    BridgeKind.INSTAGRAM -> listOf(
        "On a computer, sign in at instagram.com in Chrome.",
        "Press F12. Open Application > Cookies > instagram.com.",
        "Copy the values for sessionid, csrftoken and ds_user_id.",
        "Paste below in this form, with your values: {\"sessionid\":\"…\",\"csrftoken\":\"…\",\"ds_user_id\":\"…\"} Then tap Connect."
    )
    BridgeKind.SLACK -> listOf(
        "On a computer, sign in at app.slack.com in Chrome.",
        "Press F12. Open Application > Local Storage > app.slack.com.",
        "Click localConfig_v2. Find the value starting with xoxc- and copy it into Token.",
        "Open Application > Cookies > app.slack.com. Copy the value of d into Cookie d, then tap Connect."
    )
    BridgeKind.X -> listOf(
        "On a computer, sign in at x.com in Chrome.",
        "Press F12. Open Application > Cookies > x.com.",
        "Copy the values for auth_token and ct0.",
        "Paste below in this form, with your values: auth_token=…; ct0=… Then tap Connect."
    )
    BridgeKind.DISCORD -> listOf(
        "On a computer, sign in at discord.com in Chrome.",
        "Press F12, open Network, then reload the page.",
        "Click a discord.com/api request. Under Headers, find Authorization.",
        "Copy that value into Token below, then tap Connect."
    )
    BridgeKind.LINKEDIN -> listOf(
        "On a computer, sign in at linkedin.com in Chrome.",
        "Press F12. Open Application > Cookies > www.linkedin.com.",
        "Copy the value for li_at.",
        "Paste below in this form, with your value: li_at=… Then tap Connect."
    )
    BridgeKind.MESHCORE -> listOf(
        "Turn on your MeshCore radio.",
        "USB: plug the radio into this phone and enter usb:auto below.",
        "Bluetooth: enter ble: and the radio's Bluetooth address. Wi-Fi: use the same Wi-Fi and enter the radio's address:port.",
        "Tap Connect and allow access if asked."
    )
    else -> emptyList()
}

@Composable
internal fun BridgeConnectHelp(kind: BridgeKind) {
    val steps = bridgeConnectSteps(kind)
    if (steps.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KeylineColors.Surface)
            .padding(14.dp)
            .testTag("kl-bridge-help-" + kind.id),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("How to connect", color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        steps.forEachIndexed { i, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((i + 1).toString() + ".", color = KeylineColors.Muted, fontSize = 13.sp)
                Text(step, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f).testTag("kl-bridge-help-" + kind.id + "-" + (i + 1)))
            }
        }
        if (kind != BridgeKind.MESHCORE) {
            Text("Never share sign-in details or codes.", color = KeylineColors.Muted, fontSize = 13.sp)
        }
    }
}

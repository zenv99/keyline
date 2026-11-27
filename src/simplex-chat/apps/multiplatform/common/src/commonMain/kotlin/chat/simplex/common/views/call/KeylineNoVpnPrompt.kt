package chat.simplex.common.views.call

import SectionItemView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import chat.simplex.common.PcBranding
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.views.helpers.*
import chat.simplex.res.*

/**
 * Keyline 2.0 (27 Nov 2026: "relay off by default. if person has no vpn, they will be informed use relay to keep ip
 * private"). Copy approved by 14.1 Legal; the strings live in moko-resources (keyline_novpn_*, keyline_relay_help).
 *
 * Shown BEFORE the offer (tap Call) and BEFORE the answer (tap Accept), so no ICE candidate has gone out yet.
 * Never shown when the call goes over Tor mode (forceRelay = Extra security: Tor on) or when relay is already on.
 * "Unknown" VPN state is treated as no VPN (never claimed safe). Once per VPN-off state: "Not now" is remembered and
 * cleared only after a VPN is seen on again, so it shows again after VPN on -> off. Always use relay stays in Settings → Calls.
 */
object KeylineNoVpnPrompt {
  /** Pure rule (unit-tested). [vpnOn] null = Android can't tell. */
  fun shouldPrompt(keyline: Boolean, relayOn: Boolean, torMode: Boolean, vpnOn: Boolean?, dismissed: Boolean): Boolean =
    keyline && !relayOn && !torMode && vpnOn != true && !dismissed

  /** Call whenever the VPN state is read: a VPN seen on re-arms the prompt for the next VPN-off period. */
  fun observe(vpnOn: Boolean?) {
    if (vpnOn == true && appPrefs.keylineNoVpnPromptDismissed.get()) appPrefs.keylineNoVpnPromptDismissed.set(false)
  }

  fun needed(): Boolean {
    val vpn = PcCallHooks.vpnOn?.invoke()
    observe(vpn)
    return shouldPrompt(PcBranding.KEYLINE, appPrefs.webrtcPolicyRelay.get(), PcCallHooks.forceRelay?.invoke() == true,
      vpn, appPrefs.keylineNoVpnPromptDismissed.get())
  }

  /** Before a call is placed or answered. [proceed] runs once, after the choice (relay on, or direct). */
  fun gate(proceed: () -> Unit) {
    if (!needed()) { proceed(); return }
    show(proceed)
  }

  /** The prompt itself (also opened from the amber privacy chip / VPN row, with no call waiting: [proceed] = null). */
  fun show(proceed: (() -> Unit)? = null) {
    AlertManager.shared.showAlertDialogButtonsColumn(
      title = generalGetString(MR.strings.keyline_novpn_title),
      text = generalGetString(MR.strings.keyline_novpn_body),
      parseHtml = false,
      onDismissRequest = { notNow(proceed) }, // tapping outside = Not now (the call still goes ahead, direct)
    ) {
      NoVpnButtons(
        onRelay = { AlertManager.shared.hideAlert(); turnOnRelay(); proceed?.invoke() },
        onNotNow = { AlertManager.shared.hideAlert(); notNow(proceed) },
        onLearnMore = { AlertManager.shared.hideAlert(); learnMore(proceed) },
      )
    }
  }

  fun turnOnRelay() { appPrefs.webrtcPolicyRelay.set(true) } // the persistent Settings → Calls → Always use relay

  private fun notNow(proceed: (() -> Unit)?) {
    appPrefs.keylineNoVpnPromptDismissed.set(true)
    proceed?.invoke()
  }

  private fun learnMore(proceed: (() -> Unit)?) {
    AlertManager.shared.showAlertMsg(
      title = generalGetString(MR.strings.keyline_novpn_always_relay),
      text = generalGetString(MR.strings.keyline_relay_help),
      onConfirm = { show(proceed) }, // back to the choice; the call is still waiting
    )
  }
}

/** The dialog's buttons, upstream alert button style (SectionItemView rows, as in ConnectPlan alerts). */
@Composable
fun NoVpnButtons(onRelay: () -> Unit, onNotNow: () -> Unit, onLearnMore: () -> Unit) {
  Column {
    SectionItemView(onRelay) {
      Text(generalGetString(MR.strings.keyline_novpn_always_relay), Modifier.fillMaxWidth().testTag("kl-novpn-relay"), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary)
    }
    SectionItemView(onNotNow) {
      Text(generalGetString(MR.strings.keyline_novpn_not_now), Modifier.fillMaxWidth().testTag("kl-novpn-not-now"), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary)
    }
    SectionItemView(onLearnMore) {
      Text(generalGetString(MR.strings.keyline_novpn_learn_more), Modifier.fillMaxWidth().testTag("kl-novpn-learn-more"), textAlign = TextAlign.Center, color = MaterialTheme.colors.secondary, style = MaterialTheme.typography.body2)
    }
  }
}

/** Keyline 2.0: every place that places or answers a WebRTC call goes through this (no-VPN prompt, then the video notice). */
fun keylineCallPrivacyGate(media: CallMediaType, proceed: () -> Unit) =
  KeylineNoVpnPrompt.gate { keylineVideoRelayNotice(media, proceed) }

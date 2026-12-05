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
 * Keyline 2.2.6: one-time "Do you use a VPN?" prompt (Legal-final body). Shown on first app open after the
 * update (KeylineAppUi) and before the first call/answer (this gate), so no ICE candidate has gone out yet.
 * Never shown when Extra security: Tor is forcing the call (forceRelay) or when relay is already on.
 * Answering "Turn on relay" or "I use a VPN" is persisted and never re-armed (unlike the 2.0 per-VPN-off prompt).
 * Copy lives in pc.android.home.HideIpCopy; the Android host presents that Compose dialog via [ui].
 * Fallback strings below must stay identical to HideIpCopy (PROMPT_* / VPN_RECOMMEND).
 */
object KeylineNoVpnPrompt {
  /** Pure rule (unit-tested). 2.2.6: shown once; [shown] is permanent. */
  fun shouldPrompt(keyline: Boolean, relayOn: Boolean, torMode: Boolean, shown: Boolean): Boolean =
    keyline && !relayOn && !torMode && !shown

  /** Kept so PrivacyStatusHost still compiles; 2.2.6 no longer re-arms the prompt when a VPN comes on. */
  fun observe(vpnOn: Boolean?) { /* no-op: keylineHideIpVpnPromptShown is permanent */ }

  fun needed(): Boolean = shouldPrompt(
    PcBranding.KEYLINE,
    appPrefs.webrtcPolicyRelay.get(),
    PcCallHooks.forceRelay?.invoke() == true,
    appPrefs.keylineHideIpVpnPromptShown.get(),
  )

  /** Optional Android Compose host (HideIpVpnPrompt). If null, the fallback AlertManager dialog is used. */
  fun interface Ui { fun show(onTurnOnRelay: () -> Unit, onUseVpn: () -> Unit) }
  var ui: Ui? = null

  /** Before a call is placed or answered. [proceed] runs once, after the choice (relay on, or unchanged). */
  fun gate(proceed: () -> Unit) {
    if (!needed()) { proceed(); return }
    show(proceed)
  }

  /** The prompt itself (also opened from the amber privacy chip / VPN row, with no call waiting: [proceed] = null). */
  fun show(proceed: (() -> Unit)? = null) {
    if (appPrefs.keylineHideIpVpnPromptShown.get()) { proceed?.invoke(); return }
    val onRelay: () -> Unit = { markShown(); turnOnRelay(); proceed?.invoke(); Unit }
    val onUseVpn: () -> Unit = { markShown(); proceed?.invoke(); Unit }
    val present = ui
    if (present != null) present.show(onRelay, onUseVpn)
    else fallbackAlert(onRelay, onUseVpn)
  }

  fun turnOnRelay() { appPrefs.webrtcPolicyRelay.set(true) } // the persistent Settings hide-my-IP / Always use relay setting
  fun turnOffRelay() { appPrefs.webrtcPolicyRelay.set(false) }

  private fun markShown() { appPrefs.keylineHideIpVpnPromptShown.set(true) }

  // Fallback copy must match pc.android.home.HideIpCopy (Legal-final).
  private const val FALLBACK_TITLE = "Do you use a VPN?"
  private const val FALLBACK_BODY = "If not, turn on relay so the person you call shouldn't see your IP. The relay operator still can, and calls may be a little slower. You can change this in Settings."
  private const val FALLBACK_PRIMARY = "Turn on relay"
  private const val FALLBACK_SECONDARY = "I use a VPN"
  private const val FALLBACK_RECOMMEND = "We recommend keeping a VPN on at all times."

  private fun fallbackAlert(onRelay: () -> Unit, onUseVpn: () -> Unit) {
    AlertManager.shared.showAlertDialogButtonsColumn(
      title = FALLBACK_TITLE,
      text = FALLBACK_BODY + "\n\n" + FALLBACK_RECOMMEND,
      parseHtml = false,
      onDismissRequest = { /* no accidental dismiss: they must pick a button; the call waits */ },
    ) {
      NoVpnButtons(
        onRelay = { AlertManager.shared.hideAlert(); onRelay() },
        onUseVpn = { AlertManager.shared.hideAlert(); onUseVpn() },
      )
    }
  }
}

/** Fallback alert buttons when the Compose [HideIpVpnPrompt] host is not installed. */
@Composable
fun NoVpnButtons(onRelay: () -> Unit, onUseVpn: () -> Unit) {
  Column {
    SectionItemView(onRelay) {
      Text("Turn on relay", Modifier.fillMaxWidth().testTag("kl-novpn-relay"), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary)
    }
    SectionItemView(onUseVpn) {
      Text("I use a VPN", Modifier.fillMaxWidth().testTag("kl-novpn-use-vpn"), textAlign = TextAlign.Center, color = MaterialTheme.colors.primary)
    }
  }
}

/** Keyline 2.0: every place that places or answers a WebRTC call goes through this (no-VPN prompt, then the video notice). */
fun keylineCallPrivacyGate(media: CallMediaType, contactId: Long? = null, proceed: () -> Unit) =
  KeylineNoVpnPrompt.gate { keylineVideoRelayNotice(media, contactId, proceed) }

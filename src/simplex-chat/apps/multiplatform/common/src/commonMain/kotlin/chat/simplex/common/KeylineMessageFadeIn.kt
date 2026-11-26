package chat.simplex.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import chat.simplex.common.model.CIContent
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.model.ChatItem
import kotlinx.datetime.Clock

/**
 * Keyline 1.3.7 "Message fade-in": a newly received message bubble fades in over about 0.45 s.
 * Plain opacity only (no character scramble, no movement). Settings → Appearance → "Message fade-in", default on.
 * It is off whenever the system "Remove animations" setting is on (animator duration scale 0).
 */
object KeylineMessageFadeIn {
  const val TITLE = "Message fade-in"
  const val DURATION_MS = 450
  /** Only items received in the last few seconds fade; older history and items scrolled back into view do not. */
  const val NEW_ITEM_WINDOW_MS = 3_000L

  /** Set on Android to read Settings.Global.ANIMATOR_DURATION_SCALE == 0 ("Remove animations"). */
  @Volatile var systemAnimationsOff: () -> Boolean = { false }

  fun effective(prefOn: Boolean, systemAnimationsOff: Boolean): Boolean = prefOn && !systemAnimationsOff

  fun shouldFade(enabled: Boolean, incomingMessage: Boolean, createdAtMs: Long, nowMs: Long): Boolean =
    enabled && incomingMessage && nowMs - createdAtMs in 0..NEW_ITEM_WINDOW_MS

  fun isIncomingMessage(item: ChatItem): Boolean = !item.chatDir.sent && item.content is CIContent.RcvMsgContent
}

/** Opacity for a chat item bubble, or null when it should not fade (the common case). */
@Composable
fun keylineMessageFadeInAlpha(item: ChatItem, preview: Boolean): State<Float>? {
  if (!PcBranding.KEYLINE || preview) return null
  val fade = remember(item.id) {
    KeylineMessageFadeIn.shouldFade(
      KeylineMessageFadeIn.effective(appPrefs.keylineMessageFadeIn.get(), KeylineMessageFadeIn.systemAnimationsOff()),
      KeylineMessageFadeIn.isIncomingMessage(item), item.meta.createdAt.toEpochMilliseconds(), Clock.System.now().toEpochMilliseconds())
  }
  if (!fade) return null
  val alpha = remember(item.id) { Animatable(0f) }
  LaunchedEffect(item.id) { alpha.animateTo(1f, tween(KeylineMessageFadeIn.DURATION_MS, easing = LinearEasing)) }
  return alpha.asState()
}

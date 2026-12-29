package chat.simplex.app

import android.app.Notification
import android.content.Context
import android.os.Handler
import android.os.Looper
import chat.simplex.app.model.NtfManager
import chat.simplex.common.model.ChatModel

/**
 * An incoming-call notification (KeyLine call or My Number / JMP call) must never outlive its ring.
 * Each posted incoming-call notification gets a system timeout ([Notification.Builder.setTimeoutAfter], works even when
 * the app process is gone) and an app-side timer. A small marker on disk remembers a ring that was posted, so after the
 * process is killed and restarted the stale notification is removed and shown as a missed call.
 */
object KeylineIncomingCallGuard {
  const val RING_TIMEOUT_MS: Long = 60_000L
  private const val PREFS = "keyline_incoming_call_guard"
  private const val KL_PENDING = "kl_pending"
  private const val KL_USER = "kl_user"
  private const val KL_CHAT = "kl_chat"
  private const val KL_NAME = "kl_name"
  private const val KL_TEXT = "kl_text"
  private const val JMP_PENDING = "jmp_pending"
  private const val JMP_LINE = "jmp_line"
  private const val JMP_NUMBER = "jmp_number"

  private val handler by lazy { Handler(Looper.getMainLooper()) }
  private var klTimer: Runnable? = null
  private var jmpTimer: Runnable? = null

  private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  private fun appCtx(): Context? = runCatching { SimplexApp.context as Context }.getOrNull()

  /** Test hook: how long an unanswered incoming-call notification stays. */
  @Volatile var timeoutMs: Long = RING_TIMEOUT_MS

  // ---------------------------------------------------------------- KeyLine calls

  fun keylineRingPosted(invitation: chat.simplex.common.views.call.RcvCallInvitation) {
    val ctx = appCtx() ?: return
    runCatching {
      prefs(ctx).edit().putBoolean(KL_PENDING, true)
        .putLong(KL_USER, invitation.user.userId)
        .putString(KL_CHAT, invitation.contact.id)
        .putString(KL_NAME, invitation.contact.displayName)
        .putString(KL_TEXT, invitation.callTypeText)
        .commit()
    }
    klTimer?.let { handler.removeCallbacks(it) }
    val r = Runnable { onKeylineTimeout() }
    klTimer = r
    handler.postDelayed(r, timeoutMs)
  }

  /** The KeyLine incoming-call notification was cancelled by the call flow (answered, declined, caller ended). */
  fun keylineRingCleared() {
    klTimer?.let { handler.removeCallbacks(it) }
    klTimer = null
    appCtx()?.let { ctx -> runCatching { prefs(ctx).edit().putBoolean(KL_PENDING, false).commit() } }
  }

  private fun keylineRinging(): Boolean = ChatModel.activeCallInvitation.value != null

  private fun onKeylineTimeout() {
    klTimer = null
    runCatching {
      if (!NtfManager.hasActive(NtfManager.CallNotificationId) && !pendingKeyline()) return
      // Unanswered after the ring time: the notification goes, and it shows as a missed call.
      if (keylineRinging()) {
        // Still ringing in the app: only the notification goes; the marker stays so a later end can show it as missed.
        NtfManager.cancelId(NtfManager.CallNotificationId)
      } else clearKeylineStale(postMissed = true)
    }
  }

  private fun pendingKeyline(): Boolean = appCtx()?.let { prefs(it).getBoolean(KL_PENDING, false) } ?: false

  private fun clearKeylineStale(postMissed: Boolean) {
    val ctx = appCtx() ?: return
    val p = prefs(ctx)
    val wasPending = p.getBoolean(KL_PENDING, false)
    val chatId = p.getString(KL_CHAT, null)
    val userId = p.getLong(KL_USER, -1L)
    val name = p.getString(KL_NAME, null) ?: ""
    val text = p.getString(KL_TEXT, null) ?: "Missed call"
    NtfManager.cancelCallNotification()
    if (postMissed && wasPending && chatId != null) {
      val user = ChatModel.users.firstOrNull { it.user.userId == userId }?.user ?: ChatModel.currentUser.value
      if (user != null) runCatching { NtfManager.displayMissedCallNotification(user, chatId, name, text) }
    }
  }

  // ---------------------------------------------------------------- My Number (JMP) calls

  fun jmpRingPosted(number: String, lineId: String) {
    val ctx = appCtx() ?: return
    runCatching { prefs(ctx).edit().putBoolean(JMP_PENDING, true).putString(JMP_LINE, lineId).putString(JMP_NUMBER, number).commit() }
    jmpTimer?.let { handler.removeCallbacks(it) }
    val r = Runnable { onJmpTimeout() }
    jmpTimer = r
    handler.postDelayed(r, timeoutMs)
  }

  fun jmpRingCleared() {
    jmpTimer?.let { handler.removeCallbacks(it) }
    jmpTimer = null
    appCtx()?.let { ctx -> runCatching { prefs(ctx).edit().putBoolean(JMP_PENDING, false).commit() } }
  }

  private fun jmpRinging(): Boolean =
    runCatching { pc.android.phonelinkentry.PhoneLinkEntry.isAnyCallRinging() }.getOrDefault(false)

  private fun onJmpTimeout() {
    jmpTimer = null
    runCatching {
      // Still ringing in the app: the call's own ring timeout ends it and posts the missed call.
      if (jmpRinging()) {
        if (NtfManager.hasActive(NtfManager.JmpCallNotificationId)) NtfManager.cancelJmpCallNotification()
        return
      }
      clearJmpStale()
    }
  }

  private fun clearJmpStale() {
    val ctx = appCtx() ?: return
    val p = prefs(ctx)
    val wasPending = p.getBoolean(JMP_PENDING, false)
    val line = p.getString(JMP_LINE, null)
    val number = p.getString(JMP_NUMBER, null)
    NtfManager.cancelJmpCallNotification()
    p.edit().putBoolean(JMP_PENDING, false).commit()
    if (wasPending && line != null && number != null) {
      val id = pc.android.phonelinkentry.PhoneLineNoteIds.missedId(line, number)
      if (!NtfManager.hasActive(id)) {
        runCatching {
          NtfManager.displayJmpText(pc.android.phonelinkentry.PhoneLineNote(line, "", false, number, number, "Missed call", true))
        }
      }
    }
  }

  // ---------------------------------------------------------------- start / resume / service stop

  /**
   * Remove incoming-call notifications that no live ring is behind (for example after the process was killed while
   * ringing), and a call-service notification left with no call. A removed ring shows as a missed call.
   */
  fun clearStale() {
    runCatching {
      val klShowing = NtfManager.hasActive(NtfManager.CallNotificationId)
      if (!keylineRinging() && (klShowing || pendingKeyline())) {
        clearKeylineStale(postMissed = true)
      }
      val jmpShowing = NtfManager.hasActive(NtfManager.JmpCallNotificationId)
      val jmpPending = appCtx()?.let { prefs(it).getBoolean(JMP_PENDING, false) } ?: false
      if (!jmpRinging() && (jmpShowing || jmpPending)) clearJmpStale()
      if (ChatModel.activeCall.value == null && NtfManager.hasActive(CallService.CALL_SERVICE_ID)) {
        runCatching { CallService.stopService() }
        NtfManager.cancelId(CallService.CALL_SERVICE_ID)
      }
    }
  }

  /** The background service stopped: no ring can be live any more. */
  fun onServiceStopped() {
    runCatching {
      if (NtfManager.hasActive(NtfManager.JmpCallNotificationId) || NtfManager.hasActive(NtfManager.CallNotificationId)) {
        // End a My Number ring that is still marked incoming, so its state matches the removed notification.
        runCatching { pc.android.phonelinkentry.PhoneLinkEntry.endRingingCalls() }
      }
      clearStale()
    }
  }

  /**
   * Decline on the KeyLine incoming-call notification. When the invitation is still there the normal reject ran first.
   * When it is gone (stale notification), still remove the notification, the invitation and a call service with no call.
   */
  fun declineFromNotification(chatId: String?) {
    runCatching {
      val active = ChatModel.activeCallInvitation.value
      if (active != null && (chatId == null || active.contact.id == chatId)) {
        ChatModel.callInvitations.remove(active.contact.id)
        ChatModel.activeCallInvitation.value = null
      }
      if (chatId != null) ChatModel.callInvitations.remove(chatId)
      if (ChatModel.activeCallInvitation.value == null) {
        NtfManager.cancelCallNotification()
        if (ChatModel.activeCall.value == null) hangUpStaleCallService()
      }
    }
  }

  /** Hang up on a call-service notification with no call behind it. */
  fun hangUpStaleCallService() {
    runCatching { CallService.stopService() }
    NtfManager.cancelId(CallService.CALL_SERVICE_ID)
    if (ChatModel.activeCallInvitation.value == null) NtfManager.cancelCallNotification()
  }
}

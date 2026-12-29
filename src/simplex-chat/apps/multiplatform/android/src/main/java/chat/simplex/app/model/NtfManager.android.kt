package chat.simplex.app.model

import android.app.*
import android.app.TaskStackBuilder
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.net.Uri
import android.view.Display
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.app.*
import chat.simplex.app.*
import chat.simplex.app.TAG
import chat.simplex.app.views.call.CallActivity
import chat.simplex.app.views.call.getKeyguardManager
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.chat.KeylineBlocked
import chat.simplex.common.views.chat.KeylineNtfSummary
import chat.simplex.common.views.chat.KeylineNtfCount
import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import chat.simplex.common.views.call.CallMediaType
import chat.simplex.common.views.call.RcvCallInvitation
import kotlinx.datetime.Clock
import chat.simplex.res.*

object NtfManager {
  // 2.2.12: new channel id. A channel's badge (launcher dot) setting cannot be changed by the app once the channel exists,
  // so messages move to a channel created with the dot on; the old one is deleted when the new one is created.
  const val MessageChannel: String = "chat.simplex.app.MESSAGE_NOTIFICATION_V2"
  private const val OldMessageChannel: String = "chat.simplex.app.MESSAGE_NOTIFICATION"
  const val MessageGroup: String = "chat.simplex.app.MESSAGE_NOTIFICATION"
  const val OpenChatAction: String = "chat.simplex.app.OPEN_CHAT"
  const val ShowChatsAction: String = "chat.simplex.app.SHOW_CHATS"
  /** KeyLine 2.2.38: tap on a phone-line text or missed-call notification: open that thread (or the Calls tab) on that line. */
  const val OpenPhoneLineAction: String = pc.android.phonelinkentry.PhoneLineTaps.ACTION
  const val PhoneLineKey: String = pc.android.phonelinkentry.PhoneLineTaps.LINE
  const val PhoneThreadKey: String = pc.android.phonelinkentry.PhoneLineTaps.THREAD
  const val PhoneCallsKey: String = pc.android.phonelinkentry.PhoneLineTaps.CALLS

  // DO NOT change notification channel settings / names
  const val CallChannel: String = "chat.simplex.app.CALL_NOTIFICATION_2"
  const val AcceptCallAction: String = "chat.simplex.app.ACCEPT_CALL"
  const val RejectCallAction: String = "chat.simplex.app.REJECT_CALL"
  const val EndCallAction: String = "chat.simplex.app.END_CALL"
  const val CallNotificationId: Int = -1
  const val JmpCallNotificationId: Int = 0x4A4D43 // KeyLine 2.2.15: JMP incoming call
  private const val UserIdKey: String = "userId"
  private const val ChatIdKey: String = "chatId"
  private val appPreferences: AppPreferences = ChatController.appPrefs
  private val context: Context
    get() = SimplexApp.context

  fun getUserIdFromIntent(intent: Intent?): Long? {
    val userId = intent?.getLongExtra(UserIdKey, -1L)
    return if (userId == -1L || userId == null) null else userId
  }

  private val manager: NotificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
  // (UserId, ChatId) -> Time
  private var prevNtfTime = mutableMapOf<Pair<Long, ChatId>, Long>()
  private val msgNtfTimeoutMs = 30000L
  // 2.2.14: messages still unread in each chat's notification, so a second message changes the text ("2 new messages")
  private val ntfCount = KeylineNtfCount()

  init {
    if (areNotificationsEnabledInSystem()) createNtfChannelsMaybeShowAlert()
  }

  /** Messages: high importance with the launcher dot on (also for hidden-preview notifications, which post on this channel too). */
  private fun messageNotificationChannel(): NotificationChannel =
    NotificationChannel(MessageChannel, generalGetString(MR.strings.ntf_channel_messages), NotificationManager.IMPORTANCE_HIGH).also { it.setShowBadge(true) }

  /** Creating an existing channel changes nothing, so this only restores it if it is missing. */
  private fun ensureMessageChannel() {
    if (manager.getNotificationChannel(MessageChannel) == null && manager.areNotificationsEnabled()) createNtfChannelsMaybeShowAlert()
  }

  // 2.2.41: a chosen message sound or ring plays from its own sound channel ("<base>.snd.<hash>"), because Android fixes a
  // channel's sound once it exists. With nothing chosen these return the base channel, so nothing changes.
  private fun isMessageChannel(id: String?): Boolean = pc.android.sounds.KeylineSoundChannels.isFamily(id, MessageChannel)

  /** True when a sound channel of this family exists (a choice was made earlier), so going back to Default cleans it up. */
  private fun hasSoundChannels(base: String): Boolean =
    android.os.Build.VERSION.SDK_INT >= 26 && runCatching { manager.notificationChannels.any { pc.android.sounds.KeylineSoundChannels.isSoundChannel(it.id, base) } }.getOrDefault(false)

  /** Message channel for the saved message sound (KeyLine messages and My Number texts). */
  private fun messageChannelNow(): String {
    if (!chat.simplex.common.PcBranding.KEYLINE) return MessageChannel
    val uri = pc.android.sounds.KeylineSoundChoices.messageSound(context).uri
    if (uri == null && !hasSoundChannels(MessageChannel)) return MessageChannel
    return pc.android.sounds.KeylineSoundChannels.channelFor(
      context, manager, MessageChannel, uri, setOfNotNull(uri), { messageNotificationChannel() }, pc.android.sounds.KeylineSoundChannels.messageAttrs()
    )
  }

  /** Call channel for a ring choice. [contactId] null = My Number call, which uses the global ring. */
  private fun callChannelNow(contactId: Long?): String {
    if (!chat.simplex.common.PcBranding.KEYLINE) return CallChannel
    val uri = pc.android.sounds.KeylineSoundChoices.ringFor(context, contactId).uri
    if (uri == null && !hasSoundChannels(CallChannel)) return CallChannel
    return pc.android.sounds.KeylineSoundChannels.channelFor(
      context, manager, CallChannel, uri, pc.android.sounds.KeylineSoundChoices.allRingUris(context), { callNotificationChannel(CallChannel, generalGetString(MR.strings.ntf_channel_calls)) },
      pc.android.sounds.KeylineSoundChannels.callAttrs()
    )
  }

  /** 2.2.31 (PC-181): restore the call channel if missing (e.g. permission granted after init). */
  private fun ensureCallChannel() {
    if (manager.getNotificationChannel(CallChannel) == null && manager.areNotificationsEnabled()) createNtfChannelsMaybeShowAlert()
  }

  /** Message notifications on screen (not the group summary), for the launcher count. */
  private fun activeMessageCount(): Int =
    runCatching { manager.activeNotifications.count { isMessageChannel(it.notification.channelId) && it.id != 0 } }.getOrDefault(0)

  private fun callNotificationChannel(channelId: String, channelName: String): NotificationChannel {
    val callChannel = NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_HIGH)
    val attrs = AudioAttributes.Builder()
      .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
      .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
      .build()
    val soundUri = Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + context.packageName + "/raw/ring_once")
    Log.d(TAG, "callNotificationChannel sound: $soundUri")
    callChannel.setSound(soundUri, attrs)
    callChannel.enableVibration(true)
    // the numbers below are explained here: https://developer.android.com/reference/android/os/Vibrator
    // (wait, vibration duration, wait till off, wait till on again = ringtone mp3 duration - vibration duration - ~50ms lost somewhere)
    callChannel.vibrationPattern = longArrayOf(250, 250, 0, 2600)
    return callChannel
  }

  /**
   * 2.2.38: the message notifications on screen (not the summary), each with its phone-line target when it is one. [cancelling] are
   * left out by id (the system applies a cancel a moment later) and [justPosted] is added, because a notification posted a moment ago
   * may not be in the system's list yet.
   */
  private fun liveMessages(cancelling: Set<Int> = emptySet(), justPosted: pc.android.phonelinkentry.PhoneLineTaps.Live? = null): List<pc.android.phonelinkentry.PhoneLineTaps.Live> {
    val fromSystem = runCatching {
      manager.activeNotifications.filter { isMessageChannel(it.notification.channelId) && it.id != 0 && it.id !in cancelling }
        .map { pc.android.phonelinkentry.PhoneLineTaps.Live(it.id, it.postTime, pc.android.phonelinkentry.PhoneLineTaps.fromExtras(it.notification.extras)) }
    }.getOrDefault(emptyList())
    return if (justPosted == null) fromSystem else fromSystem.filter { it.id != justPosted.id } + justPosted
  }

  /** 2.2.38: posts (or refreshes) the summary for what is on screen now, so its tap and its number always match the stack. */
  private fun postSummary(justPosted: pc.android.phonelinkentry.PhoneLineTaps.Live?) {
    val live = liveMessages(justPosted = justPosted)
    manager.notify(0, messageSummary(live.size.coerceAtLeast(1), pc.android.phonelinkentry.PhoneLineTaps.summaryTarget(live)))
  }

  /** The group summary for the message notifications; its number is the launcher count. A stack of phone-line notifications opens My Number, any other stack the chat list. */
  private fun messageSummary(count: Int, target: pc.android.phonelinkentry.PhoneLineTaps.Target? = null) = NotificationCompat.Builder(context, messageChannelNow())
    .setSmallIcon(R.drawable.ntf_icon)
    .setColor(0x88FFFF)
    .setGroup(MessageGroup)
    .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
    .setGroupSummary(true)
    .setNumber(count) // launcher count; the dot itself needs only an active notification on a channel with the dot on
    .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
    .setContentIntent(if (target != null) phoneLinePendingIntent(target, pc.android.phonelinkentry.PhoneLineTaps.summaryCode(target)) else chatPendingIntent(ShowChatsAction, null))
    .build()

  /**
   * 2.2.12: after cancelling [cancelling], drop the summary (and with it the launcher dot) when no message notification is left,
   * else refresh its count. The cancel is applied by the system a moment later, so the list read here may still hold the
   * notifications being cancelled: they are left out by id instead of trusting the list (the old size check kept the summary,
   * and the dot, forever).
   */
  private fun pruneSummary(cancelling: Set<Int>) {
    val ids = runCatching {
      manager.activeNotifications.filter { isMessageChannel(it.notification.channelId) }.map { it.id }
    }.getOrDefault(emptyList())
    val left = KeylineNtfSummary.messagesLeft(ids, cancelling)
    // 2.2.38: the refreshed summary keeps pointing at what is left (phone-line only: My Number; otherwise the chat list).
    if (left == 0) manager.cancel(0) else runCatching { if (ids.contains(0)) manager.notify(0, messageSummary(left, pc.android.phonelinkentry.PhoneLineTaps.summaryTarget(liveMessages(cancelling)))) }
  }

  private fun pruneSummaryAfterDismissal(id: Int) { runCatching { pruneSummary(setOf(id)) } }

  fun cancelNotificationsForChat(chatId: String) {
    val key = prevNtfTime.keys.firstOrNull { it.second == chatId }
    prevNtfTime.remove(key)
    ntfCount.reset(chatId)
    manager.cancel(chatId.hashCode())
    pruneSummary(setOf(chatId.hashCode()))
  }

  fun cancelNotificationsForUser(userId: Long) {
    val cancelled = mutableSetOf<Int>()
    runCatching {
      manager.activeNotifications.filter {
        it.id != 0 && isMessageChannel(it.notification.channelId) &&
          it.notification.extras.getString(ChatIdKey) != null &&
          it.notification.extras.getLong(UserIdKey, -1L) == userId
      }.forEach {
        manager.cancel(it.id)
        cancelled.add(it.id)
        it.notification.extras.getString(ChatIdKey)?.let { id -> ntfCount.reset(id) }
      }
    }
    prevNtfTime.keys.filter { it.first == userId }.forEach {
      prevNtfTime.remove(it)
      ntfCount.resetUser(userId)
      manager.cancel(it.second.hashCode())
      cancelled.add(it.second.hashCode())
    }
    pruneSummary(cancelled)
  }

  /** 2.2.12: chats that are fully read (here or on another device): clear their notifications and the summary if none is left. */
  fun cancelNotificationsForReadChats(readChatIds: Collection<String>) {
    val active = runCatching { manager.activeNotifications.map { it.id }.toSet() }.getOrDefault(emptySet())
    val cancelled = mutableSetOf<Int>()
    readChatIds.forEach { id ->
      val h = id.hashCode()
      if (h != 0 && active.contains(h)) { manager.cancel(h); cancelled.add(h); prevNtfTime.keys.firstOrNull { it.second == id }?.let { prevNtfTime.remove(it) }; ntfCount.reset(id) }
    }
    pruneSummary(cancelled)
  }

  private val postingMissedCall = ThreadLocal<Boolean>()
  private const val MissedOnlyKey = "keylineMissedCallOnly"

  fun displayMissedCallNotification(user: UserLike, chatId: String, displayName: String, msgText: String) {
    postingMissedCall.set(true)
    try { displayNotification(user, chatId, displayName, msgText) }
    finally { postingMissedCall.remove() }
  }

  /** The Calls list was viewed: remove only notifications that contain missed calls and no unread messages. */
  fun cancelMissedCallNotifications(chatIds: Collection<String>) {
    val ids = chatIds.toSet()
    cancelMatching {
      val e = it.notification.extras
      e.getBoolean(MissedOnlyKey, false) && e.getString(ChatIdKey) in ids
    }
  }

  fun displayNotification(user: UserLike, chatId: String, displayName: String, msgText: String, image: String? = null, actions: List<NotificationAction> = emptyList()) {
    val ref = chat.simplex.common.KeylineDeliveryLog.chatRef(chatId)
    if (!user.showNotifications) { chat.simplex.common.KeylineDeliveryLog.log("ntf", "skip $ref profile alerts off"); return }
    if (chat.simplex.common.PcBranding.KEYLINE && KeylineBlocked.isBlocked(chatId)) { chat.simplex.common.KeylineDeliveryLog.log("ntf", "skip $ref blocked"); return }
    ensureMessageChannel()
    val msgChannel = messageChannelNow()
    Log.d(TAG, "notifyMessageReceived $chatId")
    val now = Clock.System.now().toEpochMilliseconds()
    val recentNotification = (now - prevNtfTime.getOrDefault(user.userId to chatId, 0) < msgNtfTimeoutMs)
    prevNtfTime[user.userId to chatId] = now
    val shown = runCatching { manager.activeNotifications.any { it.id == chatId.hashCode() } }.getOrDefault(false)
    val count = ntfCount.next(user.userId, chatId, shown, now)
    val newText = KeylineNtfCount.text(count)
    val previewMode = appPreferences.notificationPreviewMode.get()
    val title = when {
      previewMode == NotificationPreviewMode.HIDDEN.name && chat.simplex.common.PcBranding.KEYLINE -> "New message"
      previewMode == NotificationPreviewMode.HIDDEN.name -> generalGetString(MR.strings.notification_preview_somebody)
      else -> displayName
    }
    val content = if (previewMode != NotificationPreviewMode.MESSAGE.name) (
      if (chat.simplex.common.PcBranding.KEYLINE) newText else generalGetString(MR.strings.notification_preview_new_message)
    ) else msgText
    val largeIcon = when {
      actions.isEmpty() -> null
      image == null || previewMode == NotificationPreviewMode.HIDDEN.name -> BitmapFactory.decodeResource(context.resources, R.drawable.icon)
      else -> base64ToBitmap(image).asAndroidBitmap()
    }
    val builder = NotificationCompat.Builder(context, msgChannel)
      .addExtras(android.os.Bundle().apply {
        putLong(UserIdKey, user.userId); putString(ChatIdKey, chatId)
        val previous = runCatching { manager.activeNotifications.firstOrNull { it.id == chatId.hashCode() } }.getOrNull()
        putBoolean(MissedOnlyKey, postingMissedCall.get() == true && (previous == null || previous.notification.extras.getBoolean(MissedOnlyKey, false)))
      })
      .setDeleteIntent(dismissedIntent(chatId.hashCode()))
      .setContentTitle(title)
      .setContentText(content)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setGroup(MessageGroup)
      .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
      .setSmallIcon(R.drawable.ntf_icon)
      .setLargeIcon(largeIcon)
      .setColor(0x88FFFF)
      .setAutoCancel(true)
      .setVibrate(if (actions.isEmpty()) null else longArrayOf(0, 250, 250, 250))
      .setContentIntent(chatPendingIntent(OpenChatAction, user.userId, chatId))
      .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
      .setNumber(count)
      // 2.2.14: KeyLine alerts for every message (upstream kept a chat silent for 30 s after its last message, and with
      // hidden previews the replaced notification looked the same, so later messages seemed not to arrive)
      .setSilent(if (actions.isEmpty() && !chat.simplex.common.PcBranding.KEYLINE) recentNotification else false)
      // pc hardening (M6): on a locked screen show only a generic public version, never the name or text
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(pcPublicVersion(msgChannel, if (chat.simplex.common.PcBranding.KEYLINE) newText else generalGetString(MR.strings.notification_preview_new_message)))

    for (action in actions) {
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      val actionIntent = Intent(SimplexApp.context, NtfActionReceiver::class.java)
      actionIntent.action = action.name
      actionIntent.putExtra(UserIdKey, user.userId)
      actionIntent.putExtra(ChatIdKey, chatId)
      val actionPendingIntent: PendingIntent = PendingIntent.getBroadcast(SimplexApp.context, 0, actionIntent, flags)
      val actionButton = when (action) {
        NotificationAction.ACCEPT_CONTACT_REQUEST -> generalGetString(MR.strings.accept)
      }
      builder.addAction(0, actionButton, actionPendingIntent)
    }
    with(NotificationManagerCompat.from(context)) {
      // using cInfo.id only shows one notification per chat and updates it when the message arrives
      if (ActivityCompat.checkSelfPermission(SimplexApp.context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
        keylinePost("message $ref", msgChannel) {
          notify(chatId.hashCode(), builder.build())
          postSummary(pc.android.phonelinkentry.PhoneLineTaps.Live(chatId.hashCode(), System.currentTimeMillis(), null))
        }
      } else keylineNoPermission("message $ref")
    }
  }

  /** KeyLine 2.2.17 / 2.2.31: post, record the result in the delivery log (a failure was swallowed by the receive loop before). */
  private inline fun keylinePost(what: String, channelId: String = MessageChannel, post: () -> Unit) {
    val ch = runCatching { manager.getNotificationChannel(channelId)?.importance }.getOrNull()
    try {
      post()
      chat.simplex.common.KeylineDeliveryLog.lastAlertAt = System.currentTimeMillis()
      chat.simplex.common.KeylineDeliveryLog.lastAlertError = if (ch == null) "no channel" else if (ch == NotificationManager.IMPORTANCE_NONE) "channel off" else null
      chat.simplex.common.KeylineDeliveryLog.log("ntf", "posted $what channel=$ch active=${activeMessageCount()}")
    } catch (e: Throwable) {
      chat.simplex.common.KeylineDeliveryLog.lastAlertError = e.javaClass.simpleName
      chat.simplex.common.KeylineDeliveryLog.log("ntf", "post failed $what: ${e.javaClass.simpleName}")
      Log.e(TAG, "notify failed: ${e.stackTraceToString()}")
    }
  }

  private const val DismissedAction = "chat.simplex.app.MESSAGE_DISMISSED"
  private const val DismissedIdKey = "keylineDismissedId"
  private const val BridgeKindKey = "keylineBridgeKind"

  /** Swiping one message away must also remove the stack summary when it was the last one. */
  private fun dismissedIntent(id: Int): PendingIntent =
    PendingIntent.getBroadcast(context, id,
      Intent(context, NtfActionReceiver::class.java).setAction(DismissedAction).putExtra(DismissedIdKey, id),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

  private fun cancelMatching(match: (android.service.notification.StatusBarNotification) -> Boolean) {
    runCatching {
      val cancelled = manager.activeNotifications
        .filter { isMessageChannel(it.notification.channelId) && it.id != 0 && match(it) }
        .map { it.id }.toSet()
      cancelled.forEach { manager.cancel(it) }
      pruneSummary(cancelled)
    }
  }

  fun cancelJmpMissedCalls(lineId: String) = cancelMatching {
    val t = pc.android.phonelinkentry.PhoneLineTaps.fromExtras(it.notification.extras)
    t != null && t.lineId == lineId && t.calls
  }

  fun cancelJmpLine(lineId: String) = cancelMatching {
    pc.android.phonelinkentry.PhoneLineTaps.fromExtras(it.notification.extras)?.lineId == lineId
  }

  fun cancelBridgeKind(kindId: String) = cancelMatching {
    it.notification.extras.getString(BridgeKindKey) == kindId
  }

  /** Clearing works even when the background service is stopped. */
  fun installClearingHooks() = chat.simplex.app.KeylineNotificationHooks.install()

  /** The user opened the unlocked app: clear general alerts and summaries whose messages were already dismissed. */
  fun onAppViewed() {
    runCatching {
      val general = "MESSAGE".hashCode()
      val cancelled = mutableSetOf<Int>()
      if (manager.activeNotifications.any { it.id == general && isMessageChannel(it.notification.channelId) }) {
        manager.cancel(general)
        cancelled.add(general)
      }
      pruneSummary(cancelled)
      chat.simplex.app.KeylineIncomingCallGuard.clearStale()
    }
  }

  fun hasActive(id: Int): Boolean = runCatching { manager.activeNotifications.any { it.id == id } }.getOrDefault(false)

  fun cancelId(id: Int) { runCatching { manager.cancel(id) } }

  fun cancelJmpCallNotification() { manager.cancel(JmpCallNotificationId) }

  private fun keylineNoPermission(what: String) {
    chat.simplex.common.KeylineDeliveryLog.lastAlertError = "no permission"
    chat.simplex.common.KeylineDeliveryLog.log("ntf", "skip $what: no notification permission")
  }

  /** Keyline 2.0: Android 14+ grants full-screen intents only to calling/alarm apps or by the user (true below 14). */
  private fun keylineFullScreenAllowed(): Boolean =
    android.os.Build.VERSION.SDK_INT < 34 || runCatching { manager.canUseFullScreenIntent() }.getOrDefault(true)

  // 2.2.33: short partial wake lock while a KeyLine call rings, so Doze cannot suspend the CPU before the ring and the
  // lock-screen call screen start (same approach as Phone Link calls, 2.2.31). Times out automatically; also released as
  // soon as the call notification is cancelled (answered, declined, missed or ended).
  const val CALL_RING_WAKE_MS: Long = 20_000L
  private var callRingWakeLock: android.os.PowerManager.WakeLock? = null

  private fun holdCallRingWakeLock() {
    runCatching {
      val pm = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
      val wl = callRingWakeLock ?: pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "keyline:call-ring")
        .also { it.setReferenceCounted(false); callRingWakeLock = it }
      wl.acquire(CALL_RING_WAKE_MS)
    }
  }

  private fun releaseCallRingWakeLock() {
    runCatching { callRingWakeLock?.let { if (it.isHeld) it.release() } }
  }

  fun notifyCallInvitation(invitation: RcvCallInvitation): Boolean {
    if (chat.simplex.common.PcBranding.KEYLINE && KeylineBlocked.isBlocked(invitation.contact.id)) return false
    ensureCallChannel()
    val callChannel = callChannelNow(invitation.contact.contactId)
    val keyguardManager = getKeyguardManager(context)
    Log.d(
      TAG,
      "notifyCallInvitation pre-requests: " +
          "keyguard locked ${keyguardManager.isKeyguardLocked}, " +
          "callOnLockScreen ${appPreferences.callOnLockScreen.get()}, " +
          "onForeground ${isAppOnForeground}, fullScreenAllowed ${keylineFullScreenAllowed()}"
    )
    if (isAppOnForeground) return false
    if (chat.simplex.common.PcBranding.KEYLINE) holdCallRingWakeLock() // 2.2.33
    val contactId = invitation.contact.id
    Log.d(TAG, "notifyCallInvitation $contactId")
    val image = invitation.contact.image
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    val screenOff = displayManager.displays.all { it.state != Display.STATE_ON }
    val acceptIntent = chatPendingIntent(AcceptCallAction, invitation.user.userId, contactId)
    val declineIntent = chatPendingIntent(RejectCallAction, invitation.user.userId, contactId, true)
    var ntfBuilder =
      if ((keyguardManager.isKeyguardLocked || screenOff) && appPreferences.callOnLockScreen.get() != CallOnLockScreen.DISABLE) {
        val fullScreenIntent = Intent(context, CallActivity::class.java)
        val fullScreenPendingIntent = PendingIntent.getActivity(context, 0, fullScreenIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        NotificationCompat.Builder(context, callChannel)
          .setFullScreenIntent(fullScreenPendingIntent, true)
          .also { b ->
            // Keyline 2.0: Android 14+ without the full-screen permission shows this as a heads-up instead of opening CallActivity.
            // Upstream's locked-screen notification had no tap target and no buttons then, so the call could not be answered from it.
            if (!keylineFullScreenAllowed()) b.setContentIntent(fullScreenPendingIntent)
          }
      } else {
        val soundUri = Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + context.packageName + "/raw/ring_once")
        val fullScreenPendingIntent = PendingIntent.getActivity(context, 0, Intent(), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        NotificationCompat.Builder(context, callChannel)
          .setContentIntent(chatPendingIntent(OpenChatAction, invitation.user.userId, invitation.contact.id))
          .setFullScreenIntent(fullScreenPendingIntent, true)
          .setSound(soundUri)
      }
    val text = generalGetString(
      if (invitation.callType.media == CallMediaType.Video) {
        if (invitation.sharedKey == null) MR.strings.video_call_no_encryption else MR.strings.encrypted_video_call
      } else {
        if (invitation.sharedKey == null) MR.strings.audio_call_no_encryption else MR.strings.encrypted_audio_call
      }
    )
    val previewMode = appPreferences.notificationPreviewMode.get()
    val title = when {
      previewMode == NotificationPreviewMode.HIDDEN.name && chat.simplex.common.PcBranding.KEYLINE -> "Incoming call"
      previewMode == NotificationPreviewMode.HIDDEN.name -> generalGetString(MR.strings.notification_preview_somebody)
      else -> invitation.contact.displayName
    }
    val largeIcon = if (image == null || previewMode == NotificationPreviewMode.HIDDEN.name)
      BitmapFactory.decodeResource(context.resources, R.drawable.icon)
    else
      base64ToBitmap(image).asAndroidBitmap()
    val body = if (previewMode == NotificationPreviewMode.HIDDEN.name && chat.simplex.common.PcBranding.KEYLINE) "Incoming call" else text
    val caller = CallNotificationStyle.person(title, largeIcon)

    // CallStyle: system-sized Answer/Decline on API 31+. The same style adds those
    // actions in the compact view on older Android (the fallback). Do not also
    // addAction(Accept/Reject) or the buttons would be duplicated. Keep a
    // full-screen intent so Android 14+ will accept this CallStyle notification.
    ntfBuilder = ntfBuilder
      .setStyle(CallNotificationStyle.incoming(caller, declineIntent, acceptIntent, invitation.callType.media == CallMediaType.Video))
      .addPerson(caller)
      .setContentTitle(title)
      .setContentText(body)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setSmallIcon(R.drawable.ntf_icon)
      .setLargeIcon(largeIcon)
      .setColor(0x88FFFF)
      .setAutoCancel(true)
      .setTimeoutAfter(chat.simplex.app.KeylineIncomingCallGuard.timeoutMs)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(pcPublicVersion(callChannel, text))
    val notification = ntfBuilder.build()
    // This makes notification sound and vibration repeat endlessly
    notification.flags = notification.flags or NotificationCompat.FLAG_INSISTENT
    with(NotificationManagerCompat.from(context)) {
      if (ActivityCompat.checkSelfPermission(SimplexApp.context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
        keylinePost("call", callChannel) {
          notify(CallNotificationId, notification)
          chat.simplex.app.KeylineIncomingCallGuard.keylineRingPosted(invitation)
        }
      } else keylineNoPermission("call")
    }
    return true
  }

  /** Lock-screen stand-in: app name + a generic line only (no contact name, no message text, no avatar). */
  private fun pcPublicVersion(channel: String, text: String) = NotificationCompat.Builder(context, channel)
    .setSmallIcon(R.drawable.ntf_icon).setColor(0x88FFFF).setContentTitle(generalGetString(MR.strings.notification_preview_somebody)).setContentText(text).build()

  fun showMessage(title: String, text: String) {
    ensureMessageChannel()
    val msgChannel = messageChannelNow()
    val builder = NotificationCompat.Builder(context, msgChannel)
      .setDeleteIntent(dismissedIntent("MESSAGE".hashCode()))
      .setContentTitle(title)
      .setContentText(text)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setGroup(MessageGroup)
      .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
      .setSmallIcon(R.drawable.ntf_icon)
      .setLargeIcon(null as Bitmap?)
      .setColor(0x88FFFF)
      .setAutoCancel(true)
      .setVibrate(null)
      .setContentIntent(chatPendingIntent(ShowChatsAction, null, null))
      .setSilent(false)

    with(NotificationManagerCompat.from(context)) {
      if (ActivityCompat.checkSelfPermission(SimplexApp.context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
        keylinePost("text alert", msgChannel) {
          notify("MESSAGE".hashCode(), builder.build())
          postSummary(pc.android.phonelinkentry.PhoneLineTaps.Live("MESSAGE".hashCode(), System.currentTimeMillis(), null))
        }
      } else keylineNoPermission("text alert")
    }
  }

  /**
   * Built-in JMP text or missed call (Phone Link): same channel, preview setting and lock-screen stand-in as KeyLine messages.
   * 2.2.38: one notification per line + thread, names the receiving line when more than one is saved (never when previews are
   * hidden), and a tap opens that thread (or the Calls tab) on that line.
   */
  fun displayJmpText(note: pc.android.phonelinkentry.PhoneLineNote) {
    ensureMessageChannel()
    val msgChannel = messageChannelNow()
    val previewMode = appPreferences.notificationPreviewMode.get()
    val hidden = previewMode == NotificationPreviewMode.HIDDEN.name
    val target = pc.android.phonelinkentry.PhoneLineTaps.Target(note.lineId, note.thread, note.missedCall).let { if (note.missedCall) it.copy(thread = null) else it }
    val title = pc.android.phonelinkentry.PhoneLineNoteIds.title(note, hidden)
    val content = pc.android.phonelinkentry.PhoneLineNoteIds.body(note, hidden, previewMode == NotificationPreviewMode.MESSAGE.name)
    val builder = NotificationCompat.Builder(context, msgChannel)
      .setContentTitle(title)
      .setContentText(content)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setGroup(MessageGroup)
      .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
      .setSmallIcon(R.drawable.ntf_icon)
      .setColor(0x88FFFF)
      .setAutoCancel(true)
      .setContentIntent(phoneLinePendingIntent(target, pc.android.phonelinkentry.PhoneLineNoteIds.tapCode(note.lineId, note.thread, note.missedCall)))
      .addExtras(pc.android.phonelinkentry.PhoneLineTaps.extras(target))   // ids only; the stack summary reads them
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(pcPublicVersion(msgChannel, if (note.missedCall) "Missed call" else "New text"))
    pc.android.phonelinkentry.PhoneLineNoteIds.lineSubtext(note, hidden)?.let { builder.setSubText(it) }
    val id = if (note.missedCall) pc.android.phonelinkentry.PhoneLineNoteIds.missedId(note.lineId, note.thread) else pc.android.phonelinkentry.PhoneLineNoteIds.textId(note.lineId, note.thread)
    builder.setDeleteIntent(dismissedIntent(id))
    with(NotificationManagerCompat.from(context)) {
      if (ActivityCompat.checkSelfPermission(SimplexApp.context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
        keylinePost("jmp text", msgChannel) {
          notify(id, builder.build())
          postSummary(pc.android.phonelinkentry.PhoneLineTaps.Live(id, System.currentTimeMillis(), target))
        }
      } else keylineNoPermission("jmp text")
    }
  }

  /** 2.2.38: the thread was read (opened, or back on screen): its notification goes away. */
  fun cancelJmpText(lineId: String, thread: String) {
    val id = pc.android.phonelinkentry.PhoneLineNoteIds.textId(lineId, thread)
    runCatching { manager.cancel(id) }
    pruneSummary(setOf(id))   // 2.2.38: the stack and the launcher dot follow what is left
  }


  /** KeyLine Bridges (WhatsApp, iMessage, Signal): same channel, preview setting and lock-screen privacy as KeyLine messages. */
  fun displayBridgeText(note: pc.android.bridgesentry.BridgeMessageNote) {
    ensureMessageChannel()
    val previewMode = appPreferences.notificationPreviewMode.get()
    val title = pc.android.bridgesentry.BridgeNoteFormat.title(note, previewMode.orEmpty())
    val content = pc.android.bridgesentry.BridgeNoteFormat.body(note, previewMode.orEmpty())
    val id = pc.android.bridgesentry.BridgeNoteFormat.notificationId(note.kindId, note.chatId)
    val builder = NotificationCompat.Builder(context, MessageChannel)
      .setDeleteIntent(dismissedIntent(id))
      .addExtras(android.os.Bundle().apply { putString(BridgeKindKey, note.kindId) })
      .setContentTitle(title)
      .setContentText(content)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setGroup(MessageGroup)
      .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
      .setSmallIcon(R.drawable.ntf_icon)
      .setColor(0x88FFFF)
      .setAutoCancel(true)
      .setContentIntent(chatPendingIntent(ShowChatsAction, null, null))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(pcPublicVersion(MessageChannel, pc.android.bridgesentry.BridgeNoteFormat.publicText()))
    with(NotificationManagerCompat.from(context)) {
      if (ActivityCompat.checkSelfPermission(SimplexApp.context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
        keylinePost("bridge text") {
          notify(id, builder.build())
          postSummary(pc.android.phonelinkentry.PhoneLineTaps.Live(id, System.currentTimeMillis(), null))
        }
      } else keylineNoPermission("bridge text")
    }
  }

  fun cancelBridgeText(kindId: String, chatId: String) {
    val id = pc.android.bridgesentry.BridgeNoteFormat.notificationId(kindId, chatId)
    runCatching { manager.cancel(id) }
    pruneSummary(setOf(id))
  }

  /** 2.2.38: tap target for a phone-line notification. Extras are ids only, never a message. */
  private fun phoneLinePendingIntent(target: pc.android.phonelinkentry.PhoneLineTaps.Target, requestCode: Int): PendingIntent {
    return pc.android.phonelinkentry.PhoneLineTaps.pendingIntent(context, MainActivity::class.java, target, requestCode)
  }

  /**
   * KeyLine 2.2.15 Phone Link: incoming JMP call. Same call channel, CallStyle (Answer / Decline) and full-screen intent as
   * KeyLine calls; opens the JMP call screen. [number] null clears it. In the foreground the call screen opens directly.
   */
  fun notifyJmpCall(number: String?, lineId: String) = notifyJmpCall(number, lineId, openScreen = true)

  private fun notifyJmpCall(number: String?, lineId: String, openScreen: Boolean) {
    if (number == null) { manager.cancel(JmpCallNotificationId); chat.simplex.app.KeylineIncomingCallGuard.jmpRingCleared(); return }
    ensureCallChannel()
    val callChannel = callChannelNow(null)
    val cls = pc.android.phonelinkentry.PhoneLinkEntry.CALL_ACTIVITY
    // 2.2.38: the ringing line travels with every action, so Answer / Decline / the call screen use that line's call.
    fun screen(action: String) = Intent().setClassName(context, cls).setAction(action).putExtra("lineId", lineId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    fun pending(action: String, req: Int) = PendingIntent.getActivity(context, req, screen(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val keyguardLocked = getKeyguardManager(context).isKeyguardLocked
    val screenOff = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).displays.all { it.state != Display.STATE_ON }
    watchJmpCallScreen()
    if (openScreen && pc.android.phonelink.PhoneLinkRingPolicy.shouldUseForegroundShortcut(isAppOnForeground, keyguardLocked, screenOff)) {
      // Open the call screen, but keep the notification (with Decline) until that screen is actually showing:
      // startActivity can succeed without the screen ever appearing, and the screen can be left again while it rings.
      runCatching { context.startActivity(screen("pc.android.phonelink.jmp.SHOW")) }
    }
    val full = pending("pc.android.phonelink.jmp.SHOW", 0x4A4D01)
    val answer = pending("pc.android.phonelink.jmp.ANSWER", 0x4A4D02)
    val decline = pending("pc.android.phonelink.jmp.DECLINE", 0x4A4D03)
    val hidden = appPreferences.notificationPreviewMode.get() == NotificationPreviewMode.HIDDEN.name
    val d = number.filter { it.isDigit() }
    val pretty = if (d.length == 11 && d.startsWith("1")) "+1 (" + d.substring(1, 4) + ") " + d.substring(4, 7) + "-" + d.substring(7) else number
    val title = if (hidden) "Incoming call" else pretty
    val body = "Phone call via JMP"
    val caller = CallNotificationStyle.person(title, BitmapFactory.decodeResource(context.resources, R.drawable.icon))
    val n = NotificationCompat.Builder(context, callChannel)
      .setFullScreenIntent(full, true)
      .setContentIntent(full)
      .setStyle(CallNotificationStyle.incoming(caller, decline, answer, false))
      .addPerson(caller)
      .setContentTitle(title)
      .setContentText(body)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setSmallIcon(R.drawable.ntf_icon)
      .setColor(0x88FFFF)
      .setOngoing(true)
      .setTimeoutAfter(chat.simplex.app.KeylineIncomingCallGuard.timeoutMs)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(pcPublicVersion(callChannel, "Incoming call"))
      .build()
    n.flags = n.flags or NotificationCompat.FLAG_INSISTENT
    if (ActivityCompat.checkSelfPermission(SimplexApp.context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
      keylinePost("jmp call", callChannel) {
        NotificationManagerCompat.from(context).notify(JmpCallNotificationId, n)
        chat.simplex.app.KeylineIncomingCallGuard.jmpRingPosted(number, lineId)
      }
    } else keylineNoPermission("jmp call")
  }

  /**
   * The My Number call screen reports when it is showing. While it shows a ringing call, the incoming-call notification
   * is hidden (the screen has Decline). When the screen stops showing while the call still rings, the notification comes
   * back, so Decline is always reachable.
   */
  private fun watchJmpCallScreen() {
    if (pc.android.phonelink.jmp.JmpRuntime.callScreenHook != null) return
    pc.android.phonelink.jmp.JmpRuntime.callScreenHook = { shown, ringing, number, lineId ->
      runCatching {
        if (shown) {
          if (ringing) manager.cancel(JmpCallNotificationId)
        } else if (ringing && number != null && !hasActive(JmpCallNotificationId)) {
          notifyJmpCall(number, lineId, openScreen = false)
        }
      }
    }
  }

  fun cancelCallNotification() {
    manager.cancel(CallNotificationId)
    chat.simplex.app.KeylineIncomingCallGuard.keylineRingCleared()
    releaseCallRingWakeLock() // 2.2.33
  }

  fun cancelAllNotifications() {
    releaseCallRingWakeLock()   // 2.2.33 HOSS N3
    ntfCount.resetAll()
    manager.cancelAll()
  }

  fun hasNotificationsForChat(chatId: String): Boolean = manager.activeNotifications.any { it.id == chatId.hashCode() }

  private fun chatPendingIntent(intentAction: String, userId: Long?, chatId: String? = null, broadcast: Boolean = false): PendingIntent {
    Log.d(TAG, "chatPendingIntent for $intentAction")
    val uniqueInt = (System.currentTimeMillis() and 0xfffffff).toInt()
    var intent = Intent(context, if (!broadcast) MainActivity::class.java else NtfActionReceiver::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
      .setAction(intentAction)
      .putExtra(UserIdKey, userId)
    if (chatId != null) intent = intent.putExtra(ChatIdKey, chatId)
    return if (!broadcast) {
      TaskStackBuilder.create(context).run {
        addNextIntentWithParentStack(intent)
        getPendingIntent(uniqueInt, PendingIntent.FLAG_IMMUTABLE)
      }
    } else {
      PendingIntent.getBroadcast(SimplexApp.context, uniqueInt, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
  }

  fun areNotificationsEnabledInSystem() = manager.areNotificationsEnabled()

  /**
   * This function creates notifications channels. On Android 13+ calling it for the first time will trigger system alert,
   * The alert asks a user to allow or disallow to show notifications for the app. That's why it should be called only when the user
   * already saw such alert or when you want to trigger showing the alert.
   * On the first app launch the channels will be created after user profile is created. Subsequent calls will create new channels and delete
   * old ones if needed
   * */
  fun createNtfChannelsMaybeShowAlert() {
    manager.createNotificationChannel(messageNotificationChannel())
    manager.deleteNotificationChannel(OldMessageChannel)
    manager.createNotificationChannel(callNotificationChannel(CallChannel, generalGetString(MR.strings.ntf_channel_calls)))
    // Remove old channels since they can't be edited
    manager.deleteNotificationChannel("chat.simplex.app.CALL_NOTIFICATION")
    manager.deleteNotificationChannel("chat.simplex.app.CALL_NOTIFICATION_1")
    manager.deleteNotificationChannel("chat.simplex.app.LOCK_SCREEN_CALL_NOTIFICATION")
  }

  /**
   * Processes every action specified by [NotificationCompat.Builder.addAction] that comes with [NotificationAction]
   * and [ChatInfo.id] as [ChatIdKey] in extra
   * */
  class NtfActionReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      if (intent?.action == DismissedAction) {
        val id = intent.getIntExtra(DismissedIdKey, 0)
        if (id != 0) NtfManager.pruneSummaryAfterDismissal(id)
        return
      }
      val userId = getUserIdFromIntent(intent)
      val chatId = intent?.getStringExtra(ChatIdKey) ?: return
      val m = chat.simplex.common.model.ChatModel
      when (intent.action) {
        NotificationAction.ACCEPT_CONTACT_REQUEST.name -> ntfManager.acceptContactRequestAction(userId, incognito = false, chatId)
        RejectCallAction -> {
          val invitation = m.callInvitations[chatId]
          if (invitation != null) {
            m.callManager.endCall(invitation = invitation)
          }
          // A stale incoming call (its invitation is gone, for example after the process restarted) must still go away.
          chat.simplex.app.KeylineIncomingCallGuard.declineFromNotification(chatId)
        }

        else -> {
          Log.e(TAG, "Unknown action. Make sure you provide action from NotificationAction enum")
        }
      }
    }
  }
}

package chat.simplex.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** Service notifications must not leave a launcher dot. Android does not let an app change this setting on an existing channel. */
object KeylineServiceChannels {
  const val OLD_CALL = "chat.simplex.app.CALL_SERVICE_NOTIFICATION"
  const val CALL = "chat.simplex.app.CALL_SERVICE_NOTIFICATION_V2"
  const val OLD_BACKGROUND = "chat.simplex.app.SIMPLEX_SERVICE_NOTIFICATION"
  const val BACKGROUND_V2 = "chat.simplex.app.SIMPLEX_SERVICE_NOTIFICATION_V2"

  private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

  private fun create(manager: NotificationManager, id: String, name: String, importance: Int, old: NotificationChannel?) {
    if (manager.getNotificationChannel(id) == null) {
      val ch = NotificationChannel(id, name, old?.importance ?: importance)
      if (old != null) {
        ch.description = old.description
        ch.setSound(old.sound, old.audioAttributes)
        ch.enableVibration(old.shouldVibrate())
        old.vibrationPattern?.let { ch.vibrationPattern = it }
        ch.enableLights(old.shouldShowLights())
        ch.lightColor = old.lightColor
        ch.lockscreenVisibility = old.lockscreenVisibility
        ch.setBypassDnd(old.canBypassDnd())
        old.group?.let { ch.group = it }
      }
      ch.setShowBadge(false)
      manager.createNotificationChannel(ch)
    } else {
      // Keep its translated name current; other settings remain the user's.
      manager.createNotificationChannel(NotificationChannel(id, name, importance).also { it.setShowBadge(false) })
    }
    if (old != null && old.id != id) manager.deleteNotificationChannel(old.id)
  }

  @Synchronized fun call(context: Context): String {
    val m = manager(context)
    create(m, CALL, CallService.CALL_NOTIFICATION_CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT, m.getNotificationChannel(OLD_CALL))
    return CALL
  }

  @Synchronized fun backgroundId(context: Context): String =
    if (manager(context).getNotificationChannel(BACKGROUND_V2) != null) BACKGROUND_V2 else OLD_BACKGROUND

  /** Keep the existing background channel when it already has no badge; otherwise move it to a new id. */
  @Synchronized fun background(context: Context): String {
    val m = manager(context)
    val old = m.getNotificationChannel(OLD_BACKGROUND)
    if (m.getNotificationChannel(BACKGROUND_V2) != null || old?.canShowBadge() == true) {
      create(m, BACKGROUND_V2, SimplexService.NOTIFICATION_CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW, old)
      return BACKGROUND_V2
    }
    m.createNotificationChannel(NotificationChannel(OLD_BACKGROUND, SimplexService.NOTIFICATION_CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).also { it.setShowBadge(false) })
    return OLD_BACKGROUND
  }

  /** Runs on process start, before services, so an app update migrates existing channels without waiting for another call. */
  fun migrateExisting(context: Context) {
    val m = manager(context)
    if (m.getNotificationChannel(OLD_CALL) != null) call(context)
    if (m.getNotificationChannel(OLD_BACKGROUND)?.canShowBadge() == true) background(context)
  }
}

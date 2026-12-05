package chat.simplex.app.model

import android.app.PendingIntent
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import chat.simplex.common.platform.clipToCircle

/**
 * Android best practice for call notifications: [NotificationCompat.CallStyle] gives
 * system-sized Answer / Decline (incoming) and Hang up (ongoing) on API 31+.
 * Below API 31 the same style still attaches those actions in the compact notification,
 * which is the fallback. A full-screen intent or a foreground service must stay on
 * the notification so Android 14+ will accept a CallStyle post.
 *
 * Upstream SimpleX (master, checked 2026-12-05) still uses small [NotificationCompat.Builder.addAction]
 * buttons for Accept / Reject and End call. KeyLine switches to CallStyle instead.
 */
internal object CallNotificationStyle {
  fun person(name: String, avatar: Bitmap?): Person {
    val safeName = name.ifBlank { "Incoming call" }
    val builder = Person.Builder().setName(safeName).setImportant(true)
    if (avatar != null) {
      builder.setIcon(IconCompat.createWithBitmap(avatar.clipToCircle()))
    }
    return builder.build()
  }

  fun incoming(caller: Person, declineIntent: PendingIntent, answerIntent: PendingIntent, video: Boolean): NotificationCompat.CallStyle =
    NotificationCompat.CallStyle.forIncomingCall(caller, declineIntent, answerIntent).setIsVideo(video)

  fun ongoing(participant: Person, hangupIntent: PendingIntent, video: Boolean): NotificationCompat.CallStyle =
    NotificationCompat.CallStyle.forOngoingCall(participant, hangupIntent).setIsVideo(video)
}

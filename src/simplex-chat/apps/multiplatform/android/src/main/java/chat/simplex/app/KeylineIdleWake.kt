package chat.simplex.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import chat.simplex.common.KeylineIdleWakePolicy
import chat.simplex.common.model.ChatController
import chat.simplex.common.model.NotificationsMode
import chat.simplex.common.platform.chatModel
import chat.simplex.common.platform.getWakeLock
import chat.simplex.common.platform.isAppOnForeground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * KeyLine 2.2.16: wakes the app while the phone is idle (Instant mode only) so dead relay links are replaced and waiting
 * messages arrive with the phone asleep. See [KeylineIdleWakePolicy]. Uses AlarmManager.setAndAllowWhileIdle, which needs
 * no permission (no exact alarm). Re-arms itself on every wake; armed again on service start, boot and app update.
 */
object KeylineIdleWake {
  private const val TAG = "KEYLINE_IDLE_WAKE"
  private const val REQUEST_CODE = 7451

  private fun pending(ctx: Context, create: Boolean): PendingIntent? {
    val i = Intent(ctx, Receiver::class.java).setPackage(ctx.packageName)
    val flags = PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
    return PendingIntent.getBroadcast(ctx, REQUEST_CODE, i, flags)
  }

  fun arm(ctx: Context) {
    runCatching {
      val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
      val pi = pending(ctx, true) ?: return
      val at = SystemClock.elapsedRealtime() + KeylineIdleWakePolicy.INTERVAL_MS
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
      else am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
    }.onFailure { Log.e(TAG, "arm: ${it.message}") }
  }

  fun armIfInstant(ctx: Context) {
    if (runCatching { ChatController.appPrefs.notificationsMode.get() == NotificationsMode.SERVICE }.getOrDefault(false)) arm(ctx)
  }

  fun cancel(ctx: Context) {
    runCatching {
      pending(ctx, false)?.let { (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(it); it.cancel() }
    }
  }

  class Receiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      val prefs = ChatController.appPrefs
      val instant = runCatching { prefs.notificationsMode.get() == NotificationsMode.SERVICE && !prefs.chatStopped.get() }.getOrDefault(false)
      if (!instant) { cancel(context); return }
      arm(context) // next wake first, so nothing below can end the chain
      val viaProxy = runCatching { prefs.networkUseSocksProxy.get() }.getOrDefault(false)
      getWakeLock(timeout = KeylineIdleWakePolicy.lockMs(viaProxy)) // released by its timeout, after the reconnect settles
      val done = goAsync()
      CoroutineScope(Dispatchers.IO).launch {
        try {
          if (!SimplexService.isServiceStarted && !SimplexService.isServiceStarting) runCatching { SimplexService.start() }
          val now = System.currentTimeMillis()
          if (KeylineIdleWakePolicy.shouldReconnect(isAppOnForeground, chatModel.chatRunning.value == true, chatModel.networkInfo.value.online, now)) {
            KeylineIdleWakePolicy.noteReconnect(now)
            Log.d(TAG, "idle wake: reconnecting relays")
            runCatching { ChatController.reconnectAllServers(null) }
          }
          runCatching { chat.simplex.common.KeylineRadioWake.hook?.invoke() }
        } catch (e: Throwable) {
          Log.e(TAG, "idle wake: ${e.message}")
        } finally {
          done.finish()
        }
      }
    }
  }
}

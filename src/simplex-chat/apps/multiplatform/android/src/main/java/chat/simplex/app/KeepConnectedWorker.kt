package chat.simplex.app

import android.content.Context
import android.util.Log
import androidx.work.*
import chat.simplex.common.model.ChatController
import chat.simplex.common.model.NotificationsMode
import chat.simplex.common.platform.*
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * KeyLine 2.2.12: Instant notifications rely on the relay connections staying open while the phone sleeps. On phones with
 * strict deep sleep (seen on Pixel / Android 16) idle connections die without a network event, so nothing reconnects and
 * messages wait until the app is opened. While KeyLine is closed in Instant mode, every 15 minutes (or at the next
 * maintenance window in deep sleep): if nothing came from the core for [QUIET_MS], reconnect to the relays with the CPU held awake.
 */
class KeepConnectedWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val ctrl = ChatController
    if (ctrl.appPrefs.notificationsMode.get() != NotificationsMode.SERVICE) { cancel(); return Result.success() }
    if (isAppOnForeground || !ctrl.hasChatCtrl() || ctrl.chatModel.chatRunning.value != true) return Result.success()
    if (!shouldReconnect(System.currentTimeMillis(), ctrl.lastMsgReceivedTimestamp)) return Result.success()
    val release = getWakeLock(timeout = HOLD_MS + 10_000L)
    try {
      Log.d(TAG, "KeepConnectedWorker: reconnecting to relays")
      ctrl.reconnectAllServers(null)
      delay(HOLD_MS) // let queued messages come in and notify
    } catch (e: Exception) {
      Log.e(TAG, "KeepConnectedWorker: ${e.message}")
    } finally {
      release()
    }
    return Result.success()
  }

  companion object {
    private const val WORK_NAME = "KeylineKeepConnectedPeriodic"
    const val INTERVAL_MINUTES = 15L
    const val QUIET_MS = 10 * 60_000L
    const val HOLD_MS = 30_000L

    /** Pure: reconnect only when nothing has come from the core for a while (an active connection needs no help). */
    fun shouldReconnect(nowMs: Long, lastEventMs: Long): Boolean = nowMs - lastEventMs >= QUIET_MS

    fun schedule() {
      val work = PeriodicWorkRequestBuilder<KeepConnectedWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
      SimplexApp.context.getWorkManagerInstance().enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    fun cancel() {
      runCatching { SimplexApp.context.getWorkManagerInstance().cancelUniqueWork(WORK_NAME) }
    }
  }
}

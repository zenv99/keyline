package chat.simplex.app

import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * KeyLine 2.2.43 diagnostic: when the main thread does not answer for 1.5 s, writes where it is stuck (class, method, line only:
 * no names, numbers or message text) to the in-app delivery log. Runs on its own daemon thread and never touches the main thread
 * except to post one empty task. Remove once the startup stall is found.
 */
object KeylineMainWatchdog {
  @Volatile private var started = false

  fun start() {
    if (started) return
    started = true
    val main = Handler(Looper.getMainLooper())
    val mainThread = Looper.getMainLooper().thread
    Thread({
      try {
        while (true) {
          val acked = AtomicBoolean(false)
          main.post { acked.set(true) }
          Thread.sleep(1_500)
          if (!acked.get()) {
            val frames = mainThread.stackTrace.take(10).map { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
            chat.simplex.common.KeylineDeliveryLog.log("stall", "main blocked")
            frames.chunked(3).forEach { chat.simplex.common.KeylineDeliveryLog.log("stall", it.joinToString(" < ")) }
            while (!acked.get()) Thread.sleep(500)
            chat.simplex.common.KeylineDeliveryLog.log("stall", "main free")
          }
          Thread.sleep(1_000)
        }
      } catch (_: InterruptedException) {}
    }, "kl-main-watchdog").apply { isDaemon = true }.start()
  }
}

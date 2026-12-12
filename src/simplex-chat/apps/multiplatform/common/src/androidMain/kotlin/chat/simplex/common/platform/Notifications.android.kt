package chat.simplex.common.platform

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager

/**
 * A message notification is held back only while KeyLine is really on screen. KeyLine 2.2.12: also show it whenever the
 * screen is off or locked, so a stale foreground flag can never silence messages.
 */
actual fun allowedToShowNotification(): Boolean = !isAppOnForeground || !screenOnAndUnlocked()

private fun screenOnAndUnlocked(): Boolean = runCatching {
  val power = androidAppContext.getSystemService(Context.POWER_SERVICE) as PowerManager
  val keyguard = androidAppContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
  power.isInteractive && !keyguard.isKeyguardLocked
}.getOrDefault(false)

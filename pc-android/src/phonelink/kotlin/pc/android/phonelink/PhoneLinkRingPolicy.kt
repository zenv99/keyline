package pc.android.phonelink

import android.media.AudioManager

/**
 * KeyLine 2.2.31 (PC-181): incoming call notification & ringtone reliability policy.
 * Pure helpers so lock-screen, foreground-shortcut, and ringer-mode decisions are unit-tested.
 */
object PhoneLinkRingPolicy {
    /** Brief partial wake lock duration when an incoming JMP call arrives while the device is idle. */
    const val WAKE_LOCK_RING_MS = 15_000L

    /**
     * Only open the call screen directly (skipping the CallStyle notification) when KeyLine is truly
     * in the foreground AND the screen is awake and unlocked. When the screen is off or the keyguard
     * is locked, always post the high-priority CallStyle + fullScreenIntent notification so the phone
     * rings reliably over the lock screen.
     */
    fun shouldUseForegroundShortcut(
        isAppOnForeground: Boolean,
        isKeyguardLocked: Boolean,
        isScreenOff: Boolean,
    ): Boolean = isAppOnForeground && !isKeyguardLocked && !isScreenOff

    /** Play audible ringtone only when the phone's ringer mode is normal (respect Silent / Vibrate). */
    fun shouldPlayRingtoneSound(ringerMode: Int): Boolean = ringerMode == AudioManager.RINGER_MODE_NORMAL
}

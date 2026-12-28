package chat.simplex.common.platform

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import chat.simplex.common.BuildConfigCommon
import chat.simplex.common.model.*
import chat.simplex.common.ui.theme.DefaultTheme
import chat.simplex.common.views.helpers.generalGetString
import chat.simplex.res.*
import java.util.*

enum class AppPlatform {
  ANDROID, DESKTOP;

  val isAndroid: Boolean
    get() = this == ANDROID

  val isDesktop: Boolean
    get() = this == DESKTOP
}

expect val appPlatform: AppPlatform

expect val deviceName: String

expect fun isAppVisibleAndFocused(): Boolean

expect fun appLinkSchemeRegistered(): Boolean

/**
 * Monotonic milliseconds since boot on Android ([android.os.SystemClock.elapsedRealtime],
 * includes deep sleep). Used to persist the Once a day unlock window across process death.
 * After a reboot the value restarts, which is how we detect a reboot and ask again.
 * Desktop falls back to wall-clock time.
 */
expect fun monotonicElapsedRealtimeMs(): Long

val appVersionInfo: Pair<String, Int?> = if (appPlatform == AppPlatform.ANDROID)
  BuildConfigCommon.ANDROID_VERSION_NAME to BuildConfigCommon.ANDROID_VERSION_CODE
else
  BuildConfigCommon.DESKTOP_VERSION_NAME to BuildConfigCommon.DESKTOP_VERSION_CODE

val databaseBackend: String = if (appPlatform == AppPlatform.ANDROID) "sqlite" else BuildConfigCommon.DATABASE_BACKEND

// Country of the Google Play account, only set in the google flavor of the Android app
val androidPlayStoreCountry: MutableState<String?> = mutableStateOf(null)

class FifoQueue<E>(private var capacity: Int) : LinkedList<E>() {
  override fun add(element: E): Boolean {
    if (size > capacity) removeFirstOrNull()
    return super.add(element)
  }
}

/**
 * KeyLine 2.2.13: Keyline 1.1.0 to 2.2.12 saved keepalive 120/15/4 into prefs. Upstream's 30/15/4 finds a dead relay link inside
 * the short wake-ups of deep sleep, so a saved 120/15/4 is moved back to 30/15/4 once. A value the user picked themselves
 * (anything but exactly 120/15/4) is kept, and keepalive turned off stays off.
 */
fun keylineMigrateKeepAlive(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineKeepAlive30Migrated.get()) return
  val stored = KeepAliveOpts(prefs.networkTCPKeepIdle.get(), prefs.networkTCPKeepIntvl.get(), prefs.networkTCPKeepCnt.get())
  val upgraded = KeepAliveOpts.keylineUpgrade(stored)
  if (upgraded != null && upgraded != stored) {
    prefs.networkTCPKeepIdle.set(upgraded.keepIdle); prefs.networkTCPKeepIntvl.set(upgraded.keepIntvl); prefs.networkTCPKeepCnt.set(upgraded.keepCnt)
  }
  prefs.keylineKeepAlive30Migrated.set(true)
}

/** Keyline 2.0: relay default for an install. Returns the value to write, or null to leave the setting alone. */
fun keylineRelayMigrationValue(appRanBefore: Boolean, relayStored: Boolean): Boolean? =
  if (appRanBefore && !relayStored) true else null

/**
 * Combined rule used by [keylineMigrateRelayDefault]. Once the one-time flag is set, or the user (or a previous
 * write) has stored a value, this returns null: a later start, network change, SOCKS toggle or app update must
 * not turn "Always use relay" back on.
 */
fun keylineRelayMigrationAction(alreadyMigrated: Boolean, appRanBefore: Boolean, relayStored: Boolean): Boolean? =
  if (alreadyMigrated || relayStored) null else keylineRelayMigrationValue(appRanBefore, relayStored)

/**
 * Keyline 2.0: Always use relay is OFF by default for new installs. An install that already ran (so it already has a profile)
 * and never touched the setting was relayed under the old default (true), so it is written as true once: nobody is silently
 * moved to direct calls. Runs before the version-code loop below, which is what marks an install as "ran before".
 * The migrated flag is set even when nothing is written, so this cannot run again.
 */
fun keylineMigrateRelayDefault(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineRelayDefaultMigrated.get()) return
  keylineRelayMigrationAction(
    alreadyMigrated = false,
    appRanBefore = prefs.lastMigratedVersionCode.get() > 0,
    relayStored = prefs.webrtcPolicyRelayStored(),
  )?.let { prefs.webrtcPolicyRelay.set(it) }
  prefs.keylineRelayDefaultMigrated.set(true)
}

// LALAL VERSION CODE
/**
 * Snapshot new-vs-upgrade before [runMigrations] writes the current version code.
 * Needed so the biometric-unlock default can enable on a fresh install and only prompt
 * (never silently force) on an upgrade.
 */
fun keylineNoteBioUnlockInstallKind(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineBioUnlockInstallKind.get() != null) return
  prefs.keylineBioUnlockInstallKind.set(
    if (prefs.lastMigratedVersionCode.get() > 0) "upgrade" else "new"
  )
}

/**
 * Existing users who already have a short lock delay (10 s through 10 min) map to
 * Every open (delay 0). Once a day (86400) and Immediate (0) are left alone. Off
 * users keep their stored delay until they pick a new choice.
 */
fun keylineMigrateBioUnlockShortDelays(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineBioUnlockDelayMigrate226.get()) return
  val delay = prefs.laLockDelay.get()
  if (prefs.performLA.get() && delay != 0 && delay != 86_400) {
    prefs.laLockDelay.set(0)
  }
  prefs.keylineBioUnlockDelayMigrate226.set(true)
}

/**
 * One-time App lock question. Decided once, before the version-code bump below marks this install as "ran before":
 * a fresh install (never ran) gets "pending" and is asked once on Home after setup, or after a restore on that fresh
 * install. An install that already ran is an existing user: "done", never asked, and its App lock setting is not changed.
 */
fun keylineNoteAppLockSetupAsk(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineAppLockSetupAsk.get() != null) return
  prefs.keylineAppLockSetupAsk.set(if (prefs.lastMigratedVersionCode.get() > 0) "done" else "pending")
}

fun runMigrations() {
  runCatching { keylineMigrateKeepAlive() }
  runCatching { keylineMigrateRelayDefault() }
  runCatching { keylineNoteBioUnlockInstallKind() }
  runCatching { keylineMigrateBioUnlockShortDelays() }
  runCatching { keylineNoteAppLockSetupAsk() }
  val lastMigration = ChatController.appPrefs.lastMigratedVersionCode
  if (lastMigration.get() < BuildConfigCommon.ANDROID_VERSION_CODE) {
    while (true) {
      if (lastMigration.get() < 117) {
        if (ChatController.appPrefs.currentTheme.get() == DefaultTheme.DARK.name) {
          ChatController.appPrefs.currentTheme.set(DefaultTheme.SIMPLEX.name)
        }
        lastMigration.set(117)
      } else if (lastMigration.get() < 203) {
        // Moving to a different key for storing themes as a List
        val oldOverrides = ChatController.appPrefs.themeOverridesOld.get().values.toList()
        ChatController.appPrefs.themeOverrides.set(oldOverrides)
        ChatController.appPrefs.currentThemeIds.set(oldOverrides.associate { it.base.themeName to it.themeId })
        lastMigration.set(203)
      } else {
        lastMigration.set(BuildConfigCommon.ANDROID_VERSION_CODE)
        break
      }
    }
  }
}

enum class AppUpdatesChannel {
  DISABLED,
  STABLE,
  BETA;

  val text: String
    get() = when (this) {
      DISABLED -> generalGetString(MR.strings.app_check_for_updates_disabled)
      STABLE -> generalGetString(MR.strings.app_check_for_updates_stable)
      BETA -> generalGetString(MR.strings.app_check_for_updates_beta)
    }
}

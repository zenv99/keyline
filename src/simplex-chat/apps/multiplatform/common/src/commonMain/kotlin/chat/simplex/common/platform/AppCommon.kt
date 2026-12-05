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
 * Keyline 2.0: builds before 1.1.0 (and upstream) saved keepalive 30/15/4 into prefs whenever any network setting was written
 * (e.g. the 1.0.5 Tor default on first start), so an upgraded phone kept sending 30 s to the core although the default is 120 s.
 * Runs once; a value the user picked themselves (anything but exactly 30/15/4) is kept.
 */
fun keylineMigrateKeepAlive(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineKeepAlive120Migrated.get()) return
  val stored = KeepAliveOpts(prefs.networkTCPKeepIdle.get(), prefs.networkTCPKeepIntvl.get(), prefs.networkTCPKeepCnt.get())
  val upgraded = KeepAliveOpts.keylineUpgrade(stored)
  if (upgraded != null && upgraded != stored) {
    prefs.networkTCPKeepIdle.set(upgraded.keepIdle); prefs.networkTCPKeepIntvl.set(upgraded.keepIntvl); prefs.networkTCPKeepCnt.set(upgraded.keepCnt)
  }
  prefs.keylineKeepAlive120Migrated.set(true)
}

/** Keyline 2.0: relay default for an install. Returns the value to write, or null to leave the setting alone. */
fun keylineRelayMigrationValue(appRanBefore: Boolean, relayStored: Boolean): Boolean? =
  if (appRanBefore && !relayStored) true else null

/**
 * Keyline 2.0: Always use relay is OFF by default for new installs. An install that already ran (so it already has a profile)
 * and never touched the setting was relayed under the old default (true), so it is written as true once: nobody is silently
 * moved to direct calls. Runs before the version-code loop below, which is what marks an install as "ran before".
 */
fun keylineMigrateRelayDefault(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineRelayDefaultMigrated.get()) return
  keylineRelayMigrationValue(appRanBefore = prefs.lastMigratedVersionCode.get() > 0, relayStored = prefs.webrtcPolicyRelayStored())
    ?.let { prefs.webrtcPolicyRelay.set(it) }
  prefs.keylineRelayDefaultMigrated.set(true)
}

/**
 * KeyLine 2.2.10: direct phone-to-phone is the call default (ICE transport policy "all", then existing SimpleX TURN).
 * The 2.0 migration wrote relay=true for upgrades that had never stored the pref, after which hasKey cannot tell
 * that write apart from a later Settings toggle. The only explicit-choice signal is the 2.2.6 "Do you use a VPN?"
 * prompt: if it was answered and relay is still on, they tapped "Turn on relay" and we keep it. Any other install
 * still on relay is flipped to direct once; they can turn "Always use relay" back on in Settings.
 * Tor / any SOCKS proxy still force relay-only at call time (PcCallHooks.forceRelay); this does not change that.
 * Returns the value to write, or null to leave the setting alone.
 */
fun keylineDirectCallDefaultMigrationValue(relayOn: Boolean, hideIpPromptShown: Boolean): Boolean? =
  if (relayOn && hideIpPromptShown) null else if (relayOn) false else null

fun keylineMigrateDirectCallDefault2210(prefs: AppPreferences = ChatController.appPrefs) {
  if (prefs.keylineDirectCallDefault2210Migrated.get()) return
  keylineDirectCallDefaultMigrationValue(
    relayOn = prefs.webrtcPolicyRelay.get(),
    hideIpPromptShown = prefs.keylineHideIpVpnPromptShown.get(),
  )?.let { prefs.webrtcPolicyRelay.set(it) }
  prefs.keylineDirectCallDefault2210Migrated.set(true)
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

fun runMigrations() {
  runCatching { keylineMigrateKeepAlive() }
  runCatching { keylineMigrateRelayDefault() }
  runCatching { keylineMigrateDirectCallDefault2210() }
  runCatching { keylineNoteBioUnlockInstallKind() }
  runCatching { keylineMigrateBioUnlockShortDelays() }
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

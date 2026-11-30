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

fun runMigrations() {
  runCatching { keylineMigrateKeepAlive() }
  runCatching { keylineMigrateRelayDefault() }
  runCatching { keylineNoteBioUnlockInstallKind() }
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

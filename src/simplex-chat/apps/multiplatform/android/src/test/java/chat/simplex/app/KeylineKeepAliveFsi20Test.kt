package chat.simplex.app

import chat.simplex.common.model.KeepAliveOpts
import chat.simplex.common.model.NetCfg
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Keyline 2.0: TCP keepalive actually sent to the core on every path, and call ringing without the full-screen permission. */
class KeylineKeepAliveFsi20Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val api get() = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")

  @Test fun fresh_install_sends_upstream_30() {
    assertEquals(KeepAliveOpts(30, 15, 4), KeepAliveOpts.defaults)
    assertEquals(KeepAliveOpts.defaults, NetCfg.defaults.tcpKeepAlive)
    // prefs default to KeepAliveOpts.defaults, getNetCfg() builds from prefs, startChat sends getNetCfg() before anything connects
    assertTrue(api.contains("mkIntPreference(SHARED_PREFS_NETWORK_TCP_KEEP_IDLE, KeepAliveOpts.defaults.keepIdle)"))
    assertTrue(api.contains("apiSetNetworkConfig(getNetCfg())\n      val chatRunning = apiCheckChatRunning()"))
  }

  @Test fun upgrade_moves_saved_keyline_120_back_to_30_but_keeps_user_values() {
    assertEquals(KeepAliveOpts(30, 15, 4), KeepAliveOpts.keylineUpgrade(KeepAliveOpts(120, 15, 4)))
    assertEquals(KeepAliveOpts(30, 15, 4), KeepAliveOpts.keylineUpgrade(KeepAliveOpts(30, 15, 4)))
    assertEquals(KeepAliveOpts(120, 10, 4), KeepAliveOpts.keylineUpgrade(KeepAliveOpts(120, 10, 4)))
    assertEquals(KeepAliveOpts(60, 15, 4), KeepAliveOpts.keylineUpgrade(KeepAliveOpts(60, 15, 4)))  // the user's own choice
    assertEquals(KeepAliveOpts(30, 10, 4), KeepAliveOpts.keylineUpgrade(KeepAliveOpts(30, 10, 4)))
    assertNull(KeepAliveOpts.keylineUpgrade(null)) // keepalive turned off stays off
    val common = src("common/src/commonMain/kotlin/chat/simplex/common/platform/AppCommon.kt")
    assertTrue("runs at every start, before the core starts", common.contains("fun runMigrations() {\n  runCatching { keylineMigrateKeepAlive() }"))
    assertTrue("one-time", common.contains("if (prefs.keylineKeepAlive30Migrated.get()) return"))
    // SimplexApp.onCreate: runMigrations() comes before Tor default + initChatControllerOnStart
    val app = src("android/src/main/java/chat/simplex/app/SimplexApp.kt")
    assertTrue(app.indexOf("runMigrations()") in 1 until app.indexOf("initChatControllerOnStart()"))
  }

  @Test fun imported_settings_and_tor_paths() {
    assertTrue("settings imported from another device", api.contains("net = net.copy(tcpKeepAlive = KeepAliveOpts.keylineUpgrade(net.tcpKeepAlive))"))
    // Tor on/off only swaps the proxy on top of getNetCfg(), so it carries the same keepalive
    val tor = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineTor.android.kt")
    assertTrue(tor.contains("ChatController.getNetCfg().withProxy(proxy)"))
    assertTrue(tor.contains("ChatController.getNetCfg().copy(socksProxy = null)"))
    assertFalse(tor.contains("KeepAliveOpts("))
  }

  @Test fun call_ringing_without_full_screen_permission() {
    val ntf = src("android/src/main/java/chat/simplex/app/model/NtfManager.android.kt")
    assertTrue(ntf.contains("android.os.Build.VERSION.SDK_INT < 34 || runCatching { manager.canUseFullScreenIntent() }"))
    val locked = ntf.substringAfter(".setFullScreenIntent(fullScreenPendingIntent, true)\n          .also").substringBefore("} else {")
    assertTrue(locked.contains("if (!keylineFullScreenAllowed()) b"))
    assertTrue("heads-up can be tapped", locked.contains(".setContentIntent(fullScreenPendingIntent)"))
    // 2.2.10: Answer/Decline come from the system CallStyle on every path (heads-up included), not addAction.
    assertTrue("answer from the heads-up", ntf.contains("chatPendingIntent(AcceptCallAction, invitation.user.userId, contactId)") &&
      ntf.contains("chatPendingIntent(RejectCallAction, invitation.user.userId, contactId, true)") &&
      ntf.contains(".setStyle(CallNotificationStyle.incoming(caller, declineIntent, acceptIntent"))
    // the home banner reads the same permission
    val ui = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
    assertTrue(ui.contains("canUseFullScreenIntent()"))
  }
}

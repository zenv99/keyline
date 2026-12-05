package chat.simplex.app

import chat.simplex.common.KeylineOperatorPersist
import chat.simplex.common.KeylineXftpFastest
import chat.simplex.common.model.ServerOperator
import chat.simplex.common.model.UserOperatorServers
import chat.simplex.common.model.UserServer
import chat.simplex.common.platform.keylineRelayMigrationAction
import chat.simplex.common.platform.keylineRelayMigrationValue
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10: "Preset relays" (the Network & servers operator) and "Always use relay"
 * must keep the user's Off choice across restart, network change, app update and SOCKS toggle.
 * The 2.0 relay migration runs at most once and never overwrites a stored value.
 */
class KeylineRelayPersist2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val api get() = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
  private val common get() = src("common/src/commonMain/kotlin/chat/simplex/common/platform/AppCommon.kt")
  private val net get() = src("common/src/commonMain/kotlin/chat/simplex/common/views/usersettings/networkAndServers/NetworkAndServers.kt")
  private val opView get() = src("common/src/commonMain/kotlin/chat/simplex/common/views/usersettings/networkAndServers/OperatorView.kt")
  private val xftp get() = src("common/src/commonMain/kotlin/chat/simplex/common/KeylineXftpFastest.kt")
  private val tor get() = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineTor.android.kt")

  private fun preset(enabled: Boolean, id: Long = 1) = UserOperatorServers.sampleData1.copy(
    operator = ServerOperator.sampleData1.copy(operatorId = id, enabled = enabled),
  )

  @Test fun presetRelays_toggleOff_isKeptInTheList() {
    val on = listOf(preset(true), preset(true, id = 2).let {
      it.copy(operator = it.operator!!.copy(tradeName = "Flux"))
    })
    val off = KeylineOperatorPersist.withOperatorEnabled(on, 0, false)
    assertFalse("Preset relays off", off[0].operator!!.enabled)
    assertTrue("Flux unchanged", off[1].operator!!.enabled)
    assertEquals(on[0].smpServers, off[0].smpServers)
    assertEquals(on[0].xftpServers, off[0].xftpServers)
    // second apply is a no-op (already off)
    assertEquals(off, KeylineOperatorPersist.withOperatorEnabled(off, 0, false))
    // turning it back on works
    assertTrue(KeylineOperatorPersist.withOperatorEnabled(off, 0, true)[0].operator!!.enabled)
  }

  @Test fun backgroundRefresh_cannotTurnPresetRelaysBackOn() {
    val userOff = listOf(preset(false), preset(true, id = 2))
    val flipped = listOf(preset(true), preset(true, id = 2))
    assertFalse(KeylineOperatorPersist.operatorEnabledUnchanged(userOff, flipped))
    val restored = KeylineOperatorPersist.restoreOperatorEnabled(userOff, flipped)
    assertFalse("Preset relays stays off", restored[0].operator!!.enabled)
    assertTrue("Flux stays on", restored[1].operator!!.enabled)
    assertTrue(KeylineOperatorPersist.operatorEnabledUnchanged(userOff, restored))
  }

  @Test fun xftpFastestApply_doesNotReenableADisabledOperator() {
    val a = UserServer.sampleData.xftpPreset.copy(server = "xftp://a@xftp-a.example:443")
    val b = UserServer.sampleData.xftpPreset.copy(server = "xftp://b@xftp-b.example:443")
    val disabled = UserOperatorServers.sampleData1.copy(
      operator = ServerOperator.sampleData1.copy(enabled = false),
      xftpServers = listOf(a, b),
    )
    val enabled = disabled.copy(operator = disabled.operator!!.copy(enabled = true))
    // When the operator is on, applying a pick still leaves it on.
    val (afterOn, _) = KeylineXftpFastest.apply(listOf(enabled), setOf(a.server), emptySet())
    assertTrue(afterOn[0].operator!!.enabled)
    assertTrue(KeylineOperatorPersist.operatorEnabledUnchanged(listOf(enabled), afterOn))
    // When the operator is off, apply must not turn it on, even if a server is "picked".
    val (afterOff, _) = KeylineXftpFastest.apply(listOf(disabled), setOf(a.server), emptySet())
    assertFalse(afterOff[0].operator!!.enabled)
    assertTrue(KeylineOperatorPersist.operatorEnabledUnchanged(listOf(disabled), afterOff))
  }

  @Test fun relayMigration_runsAtMostOnce_andNeverOverridesStoredChoice() {
    assertEquals(true, keylineRelayMigrationValue(appRanBefore = true, relayStored = false))
    assertNull(keylineRelayMigrationValue(appRanBefore = true, relayStored = true))
    assertNull(keylineRelayMigrationValue(appRanBefore = false, relayStored = false))
    // already migrated: never writes, even if the stored key were missing
    assertNull(keylineRelayMigrationAction(alreadyMigrated = true, appRanBefore = true, relayStored = false))
    // user turned it off (key exists): never writes
    assertNull(keylineRelayMigrationAction(alreadyMigrated = false, appRanBefore = true, relayStored = true))
    assertNull(keylineRelayMigrationAction(alreadyMigrated = true, appRanBefore = true, relayStored = true))
    // only the original one-time case still writes true
    assertEquals(true, keylineRelayMigrationAction(alreadyMigrated = false, appRanBefore = true, relayStored = false))
    assertTrue(common.contains("if (prefs.keylineRelayDefaultMigrated.get()) return"))
    assertTrue(common.contains("keylineRelayMigrationAction("))
  }

  @Test fun appSettingsExportImport_cannotFillRelayBackOn() {
    assertTrue(api.contains("webrtcPolicyRelay = if (chat.simplex.common.PcBranding.KEYLINE) false else true,"))
    assertTrue(
      "user off is always included in the export, so the Haskell default true cannot fill it",
      api.contains("if (chat.simplex.common.PcBranding.KEYLINE || webrtcPolicyRelay != def.webrtcPolicyRelay) { empty.webrtcPolicyRelay = webrtcPolicyRelay }"),
    )
  }

  @Test fun socksAndNetCfg_doNotWriteCallRelay() {
    fun body(s: String, start: String, end: String? = null): String {
      val i = s.indexOf(start)
      assertTrue(start, i >= 0)
      val rest = s.substring(i)
      return if (end == null) rest else rest.substring(0, rest.indexOf(end).let { if (it < 0) rest.length else it })
    }
    val setNet = body(api, "fun setNetCfg(cfg: NetCfg)", "class SharedPreference")
    assertFalse(setNet.contains("webrtcPolicyRelay"))
    val torOff = body(tor, "private fun proxyOffConfig()", "private fun applyToCore")
    val torOn = body(tor, "private fun proxyOnConfig", "private fun proxyOffConfig")
    assertFalse(torOff.contains("webrtcPolicyRelay"))
    assertFalse(torOn.contains("webrtcPolicyRelay"))
  }

  @Test fun operatorToggle_isWrittenImmediatelyLikeSocks() {
    assertTrue(net.contains("internal fun applyOperatorEnabledAndPersist("))
    assertTrue(net.contains("saveServers(rhId, currUserServers, userServers)"))
    assertTrue("list switch persists", net.contains("applyOperatorEnabledAndPersist(currUserServers, userServers, index, on, rhId)"))
    assertTrue(opView.contains("applyOperatorEnabledAndPersist(currUserServers, userServers, operatorIndex, false, rhId)"))
    assertTrue(opView.contains("applyOperatorEnabledAndPersist(currUserServers, userServers, operatorIndex, true, rhId)"))
    assertFalse("no leftover in-memory-only toggle", opView.contains("fun changeOperatorEnabled("))
    assertTrue("XFTP refresh restores operator enabled before save", xftp.contains("KeylineOperatorPersist.restoreOperatorEnabled"))
  }
}

package chat.simplex.app

import chat.simplex.common.model.KeepAliveOpts
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Keyline 1.1.0 alerts/battery: guards for the wiring that a unit test can see without a device.
 * Battery numbers themselves need a phone (build-1.1.0-alerts/battery-test.sh).
 */
class KeylineAlerts110Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun tcpKeepAlive_default120s_underShortestMeasuredCarrierTimeout() {
    val k = KeepAliveOpts.defaults
    assertEquals(120, k.keepIdle)
    assertTrue("first probe must come well before a 255 s carrier NAT timeout", k.keepIdle + k.keepIntvl < 255)
    assertEquals(15, k.keepIntvl); assertEquals(4, k.keepCnt)
  }

  @Test fun tor_notStartedAtAppStart_onlyOnRingOrDial() {
    val flow = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt")
    val install = flow.substringAfter("fun install(ctx: Context) {").substringBefore("\n  }\n")
    assertFalse("no prewarm at app start", install.contains("prewarm"))
    assertTrue("outgoing audio call starts Tor", install.contains("PcCallHooks.onOutgoing") && install.contains("holdTorForCall"))
    val onInv = flow.substringAfter("private fun onInvitation(").substringBefore("\n  }\n")
    assertTrue("ring starts Tor", onInv.contains("holdTorForCall(id)"))
    val onEnded = flow.substringAfter("private fun onEnded(call: Call) {").substringBefore("\n  }\n")
    assertTrue("call end releases Tor", onEnded.contains("releaseTorForCall(id)"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt").contains("PcCallHooks.onOutgoing?.invoke"))
  }

  @Test fun messagingTor_heldOnlyWhenOnAndInstantOrForeground() {
    val t = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineTor.android.kt")
    assertTrue(t.contains("demand.hold(pc.security.TorRunPolicy.Reason.MESSAGING"))
    val need = t.substringAfter("private fun messagingNeedsTor(): Boolean =").substringBefore("\n\n")
    assertTrue(need.contains("isOn()") && need.contains("NotificationsMode.SERVICE") && need.contains("isAppOnForeground"))
    assertFalse("no unconditional tor.start() loop any more", t.contains("tor.start()"))
    val w = src("android/src/main/java/chat/simplex/app/MessagesFetcherWorker.kt")
    assertTrue(w.contains("KeylineTor.holdForFetch(") && w.contains("releaseTor()"))
  }

  @Test fun batteryExemption_askedOnce_thenStatusRowOnly() {
    val s = src("android/src/main/java/chat/simplex/app/SimplexService.kt")
    val fn = s.substringAfter("fun showBackgroundServiceNoticeIfNeeded(").substringBefore("private fun showBGServiceNotice(")
    val guard = fn.indexOf("PcBranding.KEYLINE && appPrefs.backgroundServiceBatteryNoticeShown.get()")
    assertTrue("KeyLine guard exists", guard > 0)
    assertTrue("guard comes before every upstream alert branch", guard < fn.indexOf("showBGServiceNoticeIgnoreOptimization(") && guard < fn.indexOf("showBGServiceNoticeSystemRestricted("))
    val setup = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
    assertTrue(setup.contains("if (notif.mode().requiresIgnoringBattery) appPrefs.backgroundServiceBatteryNoticeShown.set(true)"))
    assertTrue("full-screen call alert state is shown", setup.contains("canUseFullScreenIntent()") && setup.contains("ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT"))
  }

  @Test fun upstreamServiceKept_remoteMessaging_andOneShotTaskRemovedRestart() {
    val s = src("android/src/main/java/chat/simplex/app/SimplexService.kt")
    assertTrue(s.contains("ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING"))
    assertTrue("restart alarm is one-shot, set only on task removal", s.contains("PendingIntent.FLAG_ONE_SHOT") && s.contains("override fun onTaskRemoved"))
    assertTrue("no permanent wake lock (upstream #6176)", s.contains("//        wakeLock = (getSystemService(Context.POWER_SERVICE)"))
  }

  @Test fun tor_offByDefault_extraSecuritySwitch_110() {
    val t = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineTor.android.kt")
    assertTrue("switch default off", t.contains("getBoolean(K_EXTRA, false)"))
    assertTrue("migration uses the tested policy", t.contains("pc.security.ExtraSecurityMigration.decide("))
    assertTrue("migration runs once", t.contains("K_MIGRATED_110"))
    assertFalse("1.0.5 default-on block gone", t.contains("default ON (new installs and updates)"))
    val off = t.substringAfter("suspend fun setExtraSecurity(").substringBefore("\n  }\n")
    assertTrue("off stops Tor", off.contains("stopNowIfIdle()") && off.contains("setPrivateCalls(on)"))
    val ui = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
    assertTrue(ui.contains("onExtraSecurityTor = { on ->") && ui.contains("extraSecurityTor = extraTor"))
    val eng = File(mp, "../../../../pc-android/src/main/kotlin/pc/android/voice/PrivateCallEngine.kt").readText()
    assertTrue("private calls default off", eng.contains("prefs.getBoolean(KEY_ENABLED, false)"))
  }

  @Test fun oneSidedTor_connectsOnRelayWithNote_110() {
    val f = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt")
    assertFalse("WebRTC audio offer no longer refused", f.contains("refused a WebRTC audio offer"))
    assertTrue("caller: peer without Tor -> relay + note", f.contains("MixedTorCall.onPeerOffer(torOnly(), peerSentOnionOffer = false)"))
    assertTrue("callee: waits for relay redial before alert", f.contains("MixedTorCall.REDIAL_GRACE_MS") && f.contains("MixedTorCall.isRelayRedial("))
    assertTrue("relay forced while Tor on", f.contains("PcCallHooks.forceRelay = { torOnly() }"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt").contains("PcCallHooks.forceRelay?.invoke() == true"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").contains("PcCallHooks.forceRelay?.invoke() == true"))
    val sec = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallSecurity.android.kt")
    assertTrue("in-call note", sec.contains("PrivacyCallTorNote(PcCallFlow.mixedRelayNote(call.contact.contactId))"))
  }

  @Test fun legal_14_1_failureAlert_and_welcome() {
    val sec = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallSecurity.android.kt")
    assertTrue(sec.contains("\"This call couldn't connect. You both have Extra security: Tor on, so calls only go through Tor, and Tor can be slow or blocked on some networks. Try again, or send a voice message. It's also sent over Tor.\""))
    assertTrue("route recorded for the Calls list", sec.contains("KeylineCallLog.recordRoute("))
    val w = File(mp, "../../../../pc-android/src/main/kotlin/pc/android/home/KeylineOnboarding.kt").readText()
    // Keyline 2.0 (Legal): new welcome bullets
    assertEquals("End-to-end encrypted chats and private groups. Encrypted calls between phones.", pc.android.home.WELCOME_E2E)
    // the long version wrapped badly on a 360dp phone, so Legal's short version is shown
    assertEquals("Optional Tor mode hides your IP for messages, and for voice calls when you both use it.", pc.android.home.WELCOME_TOR)
    assertTrue(w.contains("Point(WELCOME_E2E)") && w.contains("Point(WELCOME_TOR)") && w.contains("Point(\"You choose who can find you.\")"))
    assertFalse(w.contains("voice and video\")"))
    val notice = src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KeylineVideoNotice.kt")
    assertFalse("always-on pre-video relay notice removed", notice.contains("Video calls use a relay that can see your IP address."))
    assertEquals("No VPN detected. Turn on relay so the other person shouldn't see your IP address. The relay can still see it.", chat.simplex.common.views.call.NO_VPN_RELAY_TIP)
    assertTrue(notice.contains("fun showNoVpnRelayTip"))
    assertFalse(chat.simplex.common.views.call.showNoVpnRelayTip(vpnOn = true, relayed = false))
    assertFalse(chat.simplex.common.views.call.showNoVpnRelayTip(vpnOn = false, relayed = true))
    assertTrue(chat.simplex.common.views.call.showNoVpnRelayTip(vpnOn = false, relayed = false))
  }
}

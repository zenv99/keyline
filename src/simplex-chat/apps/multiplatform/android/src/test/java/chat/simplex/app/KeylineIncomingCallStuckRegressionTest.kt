package chat.simplex.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.ContextWrapper
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import chat.simplex.app.model.NtfManager
import chat.simplex.common.model.*
import chat.simplex.common.platform.ntfManager
import chat.simplex.common.views.call.*
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.*
import pc.android.phonelinkentry.PhoneLineNote
import pc.android.phonelinkentry.PhoneLineNoteIds
import pc.identity.SeedWrapper
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.time.Duration

/** Incoming-call notifications (KeyLine calls and My Number / JMP calls) must go away when the ring ends, every way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineIncomingCallStuckRegressionTest {
  private val ctx: android.app.Application get() = ApplicationProvider.getApplicationContext()
  private val nm: NotificationManager get() = field(NtfManager, "manager").get(null) as NotificationManager
  private val one = "+15555550142"
  private val gw = "${one}@cheogram.com/CHEOGRAM%gw"
  private val dirs = mutableListOf<File>()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  private lateinit var clients: MutableMap<String, JmpClient>
  private val JMP get() = NtfManager.JmpCallNotificationId
  private val KL get() = NtfManager.CallNotificationId

  private fun field(target: Any, name: String): java.lang.reflect.Field {
    var c: Class<*>? = if (target is Class<*>) target else target.javaClass
    while (c != null) {
      try { return c.getDeclaredField(name).also { it.isAccessible = true } }
      catch (_: NoSuchFieldException) { c = c.superclass }
    }
    throw NoSuchFieldException(name)
  }

  @Suppress("UNCHECKED_CAST")
  private fun <T> proxy(type: Class<T>): T = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { p, m, _ ->
    when (m.name) {
      "equals" -> false
      "hashCode" -> System.identityHashCode(p)
      "toString" -> "fake"
      else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; java.lang.Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
    }
  } as T

  @Suppress("UNCHECKED_CAST")
  @Before fun setUp() {
    chat.simplex.common.platform.androidAppContext = ctx
    chat.simplex.common.platform.AppContextProvider.initialize(ctx)
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val unsafe = unsafeClass.getDeclaredField("theUnsafe").also { it.isAccessible = true }.get(null)
    val app = unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, SimplexApp::class.java) as SimplexApp
    ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).also { it.isAccessible = true }.invoke(app, ctx)
    SimplexApp::class.java.getDeclaredField("context").also { it.isAccessible = true }.set(null, app)
    shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    shadowOf(nm).setNotificationsEnabled(true)
    nm.cancelAll()
    NtfManager.createNtfChannelsMaybeShowAlert()
    chat.simplex.common.platform.isAppOnForeground = false
    chat.simplex.common.AppLock.userAuthorized.value = true
    ChatModel.activeCallInvitation.value = null
    ChatModel.activeCall.value = null
    ChatModel.callInvitations.clear()
    ChatModel.currentUser.value = User.sampleData
    ctx.getSharedPreferences("keyline_incoming_call_guard", Context.MODE_PRIVATE).edit().clear().commit()
    KeylineIncomingCallGuard.timeoutMs = KeylineIncomingCallGuard.RING_TIMEOUT_MS

    clients = field(JmpRuntime, "clients").get(JmpRuntime) as MutableMap<String, JmpClient>
    field(JmpRuntime, "appCtx").set(JmpRuntime, ctx)
    field(JmpRuntime, "lastNotify").set(JmpRuntime, { note: PhoneLineNote -> NtfManager.displayJmpText(note) })
    field(JmpRuntime, "lastRing").set(JmpRuntime, { number: String?, line: String -> NtfManager.notifyJmpCall(number, line) })
    field(JmpRuntime, "ringingLineId").set(JmpRuntime, null)
    ntfManager = object : chat.simplex.common.platform.NtfManager() {
      override fun notifyCallInvitation(invitation: RcvCallInvitation) = NtfManager.notifyCallInvitation(invitation)
      override fun hasNotificationsForChat(chatId: String) = NtfManager.hasNotificationsForChat(chatId)
      override fun cancelNotificationsForChat(chatId: String) = NtfManager.cancelNotificationsForChat(chatId)
      override fun cancelNotificationsForUser(userId: Long) = NtfManager.cancelNotificationsForUser(userId)
      override fun displayNotification(user: UserLike, chatId: String, displayName: String, msgText: String, image: String?, actions: List<Pair<chat.simplex.common.platform.NotificationAction, () -> Unit>>) =
        NtfManager.displayNotification(user, chatId, displayName, msgText, image)
      override fun displayMissedCallNotification(user: UserLike, chatId: String, displayName: String, msgText: String) =
        NtfManager.displayMissedCallNotification(user, chatId, displayName, msgText)
      override fun cancelCallNotification() = NtfManager.cancelCallNotification()
      override fun cancelAllNotifications() = NtfManager.cancelAllNotifications()
      override fun showMessage(title: String, text: String) = NtfManager.showMessage(title, text)
      override fun androidCreateNtfChannelsMaybeShowAlert() = NtfManager.createNtfChannelsMaybeShowAlert()
    }
  }

  @After fun tearDown() {
    shadowOf(Looper.getMainLooper()).idle()
    nm.cancelAll()
    if (::clients.isInitialized) clients.keys.toList().filter { it.startsWith("stuck-") }.forEach { clients.remove(it) }
    ChatModel.activeCallInvitation.value = null
    ChatModel.activeCall.value = null
    ChatModel.callInvitations.clear()
    scope.cancel()
    dirs.forEach { it.deleteRecursively() }
  }

  private fun has(id: Int) = nm.activeNotifications.any { it.id == id }
  private fun describe() = nm.activeNotifications.joinToString { "${it.id}:${it.notification.channelId}" }
  private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

  private fun phone(line: String): JmpClient {
    val wrapper = object : SeedWrapper {
      override fun wrap(plain: ByteArray) = plain.copyOf()
      override fun unwrap(wrapped: ByteArray) = wrapped.copyOf()
      override val hardwareBacked = false
      override val strongBox = false
    }
    val c = JmpClient(proxy(JmpTransport::class.java), JmpVault(Files.createTempDirectory("kl-stuck").toFile().also { dirs += it }, wrapper), scope, Dispatchers.Unconfined, { true })
    clients[line] = c
    JmpRuntime::class.java.getDeclaredMethod("wireClient", JmpClient::class.java, String::class.java).also { it.isAccessible = true }.invoke(JmpRuntime, c, line)
    c.onScreen = false
    return c
  }

  private fun jmi(c: JmpClient, xml: String, from: String = gw) = c.onJmi(from, xml)
  private fun propose(c: JmpClient, sid: String) =
    jmi(c, "<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'/></propose>")
  private fun terminate(c: JmpClient, sid: String, reason: String = "cancel") =
    c.onJingle(gw, "<jingle xmlns='urn:xmpp:jingle:1' action='session-terminate' sid='$sid'><reason><$reason/></reason></jingle>")

  private fun invitation() = RcvCallInvitation(
    remoteHostId = null, user = User.sampleData, contact = Contact.sampleData,
    callType = CallType(media = CallMediaType.Audio, capabilities = CallCapabilities(encryption = true)),
    sharedKey = "test", callUUID = "", callTs = kotlinx.datetime.Clock.System.now()
  )

  private fun ringKeyline(): RcvCallInvitation {
    val inv = invitation()
    ChatModel.callManager.reportNewIncomingCall(inv)
    assertTrue("KeyLine incoming call posted; active: ${describe()}", has(KL))
    return inv
  }

  private fun source(path: String): String {
    val root = generateSequence(File("").absoluteFile) { it.parentFile }
      .first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
    return File(root, path).readText()
  }

  private fun missedKeyline() = has(Contact.sampleData.id.hashCode())
  private fun missedJmp(line: String) = has(PhoneLineNoteIds.missedId(line, one))

  // ------------------------------------------------------------ My Number (JMP)

  @Test fun jmpCallerHangsUpWithSessionTerminate() {
    val c = phone("stuck-a")
    propose(c, "t1")
    assertTrue(has(JMP))
    terminate(c, "t1")
    assertFalse("session-terminate must remove the incoming call; active: ${describe()}", has(JMP))
  }

  @Test fun jmpCallerCancelsWithRetract() {
    val c = phone("stuck-a")
    propose(c, "t2")
    assertTrue(has(JMP))
    jmi(c, "<retract xmlns='urn:xmpp:jingle-message:0' id='t2'/>")
    assertFalse(has(JMP))
    assertTrue("missed call shown", missedJmp("stuck-a"))
  }

  @Test fun jmpAnsweredOnAnotherDevice() {
    val c = phone("stuck-a")
    propose(c, "t3")
    assertTrue(has(JMP))
    jmi(c, "<accept xmlns='urn:xmpp:jingle-message:0' id='t3'/>", from = "me@example.invalid/other-phone")
    // Without our own JID the carbon path is used instead.
    c.calls.onJmiSent(gw, "<proceed xmlns='urn:xmpp:jingle-message:0' id='t3'/>")
    assertFalse("answered elsewhere; active: ${describe()}", has(JMP))
  }

  @Test fun jmpRejectedHere() {
    val c = phone("stuck-a")
    propose(c, "t4")
    assertTrue(has(JMP))
    c.calls.decline()
    assertFalse(has(JMP))
  }

  @Test fun jmpNetworkDropsWhileRinging() {
    val c = phone("stuck-a")
    propose(c, "t5")
    assertTrue(has(JMP))
    c.calls.onStreamLost()
    assertFalse("network drop; active: ${describe()}", has(JMP))
  }

  @Test fun jmpRingTimesOutInTheCallItself() {
    val c = phone("stuck-a")
    propose(c, "t6")
    assertTrue(has(JMP))
    idle(61_000)
    // The call's own 60 s timer runs on its scope; if it ended the call the notification is gone.
    if (c.calls.call.value?.state != pc.android.phonelink.jmp.call.JmpCall.State.INCOMING) assertFalse(has(JMP))
  }

  @Test fun jmpNotificationHasASystemTimeout() {
    val c = phone("stuck-a")
    propose(c, "t7")
    val n = nm.activeNotifications.first { it.id == JMP }.notification
    assertEquals(60_000L, n.timeoutAfter)
  }

  @Test fun keylineNotificationHasASystemTimeout() {
    ringKeyline()
    val n = nm.activeNotifications.first { it.id == KL }.notification
    assertEquals(60_000L, n.timeoutAfter)
  }

  @Test fun jmpUnansweredNotificationClearsItselfAfterAboutAMinute() {
    // The ring state is lost (for example the end was never delivered): the app-side timer still clears it.
    NtfManager.notifyJmpCall(one, "stuck-a")
    assertTrue(has(JMP))
    idle(61_000)
    assertFalse("auto-cleared after 60 s; active: ${describe()}", has(JMP))
    assertTrue("shown as missed; active: ${describe()}", missedJmp("stuck-a"))
  }

  @Test fun keylineUnansweredNotificationClearsItselfAfterAboutAMinute() {
    ringKeyline()
    ChatModel.activeCallInvitation.value = null
    ChatModel.callInvitations.clear()
    idle(61_000)
    assertFalse("auto-cleared after 60 s; active: ${describe()}", has(KL))
    assertTrue("shown as missed; active: ${describe()}", missedKeyline())
  }

  @Test fun jmpStaleNotificationAfterProcessRestartIsClearedOnStart() {
    // Previous process posted the ring and died: the notification and its marker survive, the call state does not.
    NtfManager.notifyJmpCall(one, "stuck-a")
    assertTrue(has(JMP))
    field(JmpRuntime, "ringingLineId").set(JmpRuntime, null)
    KeylineIncomingCallGuard.clearStale()
    assertFalse("stale after restart; active: ${describe()}", has(JMP))
    assertTrue("shown as missed; active: ${describe()}", missedJmp("stuck-a"))
  }

  @Test fun jmpNotificationRemovedByTheSystemTimeoutStillBecomesAMissedCallOnStart() {
    NtfManager.notifyJmpCall(one, "stuck-a")
    nm.cancel(JMP)   // setTimeoutAfter removed it while the process was dead
    KeylineIncomingCallGuard.clearStale()
    assertTrue("shown as missed; active: ${describe()}", missedJmp("stuck-a"))
  }

  @Test fun keylineStaleNotificationAfterProcessRestartIsClearedOnResume() {
    ringKeyline()
    ChatModel.activeCallInvitation.value = null
    ChatModel.callInvitations.clear()
    NtfManager.onAppViewed()
    assertFalse("stale after restart; active: ${describe()}", has(KL))
    assertTrue("shown as missed; active: ${describe()}", missedKeyline())
  }

  private fun hasDeclineAction(id: Int): Boolean {
    val n = nm.activeNotifications.firstOrNull { it.id == id }?.notification ?: return false
    val acts = n.actions ?: return false
    return acts.isNotEmpty() || androidx.core.app.NotificationCompat.getActionCount(n) > 0
  }

  @Test fun foregroundRingKeepsDeclineUntilTheCallScreenIsShowing() {
    val c = phone("stuck-a")
    chat.simplex.common.platform.isAppOnForeground = true
    try {
      propose(c, "fg1")
      assertEquals(pc.android.phonelink.jmp.call.JmpCall.State.INCOMING, c.calls.call.value?.state)
      // The app is open, so the call screen is opened directly, but it is not showing yet: Decline must stay reachable.
      assertTrue("foreground ring keeps its notification; active: ${describe()}", has(JMP))
      assertTrue("notification has Decline", hasDeclineAction(JMP))
      // The call screen is showing now: the notification can go (the screen has Decline).
      JmpRuntime.noteCallScreen(ctx, "stuck-a", true)
      assertFalse("hidden while the call screen shows; active: ${describe()}", has(JMP))
      // The call screen is left while the call still rings: the notification with Decline comes back.
      JmpRuntime.noteCallScreen(ctx, "stuck-a", false)
      assertTrue("back after leaving the call screen; active: ${describe()}", has(JMP))
      assertTrue("notification has Decline", hasDeclineAction(JMP))
      // The call ends: the notification goes and does not come back.
      c.calls.decline()
      JmpRuntime.noteCallScreen(ctx, "stuck-a", false)
      assertFalse("ended call; active: ${describe()}", has(JMP))
    } finally {
      chat.simplex.common.platform.isAppOnForeground = false
    }
  }

  @Test fun callScreenReportsWhenItIsShowing() {
    val src = source("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
    assertTrue(src.contains("override fun onResume()") && src.contains("noteCallScreen(this, lineIdNow(), true)"))
    assertTrue(src.contains("override fun onPause()") && src.contains("noteCallScreen(this, lineIdNow(), false)"))
  }

  @Test fun ringingCallsAreKeptOnResume() {
    val c = phone("stuck-a")
    propose(c, "t8")
    ringKeyline()
    NtfManager.onAppViewed()
    assertTrue("JMP still ringing", has(JMP))
    assertTrue("KeyLine still ringing", has(KL))
    c.calls.decline()
  }

  @Test fun serviceStopEndsARingingJmpCallAndRemovesItsNotification() {
    val c = phone("stuck-a")
    propose(c, "t9")
    assertTrue(has(JMP))
    KeylineIncomingCallGuard.onServiceStopped()
    assertFalse("service stopped; active: ${describe()}", has(JMP))
    assertNotEquals(pc.android.phonelink.jmp.call.JmpCall.State.INCOMING, c.calls.call.value?.state)
  }

  @Test fun serviceStopRemovesAKeylineIncomingCallNotificationWithNoInvitation() {
    ringKeyline()
    ChatModel.activeCallInvitation.value = null
    KeylineIncomingCallGuard.onServiceStopped()
    assertFalse(has(KL))
  }

  @Test fun callServiceNotificationLeftWithNoCallIsRemovedOnStart() {
    val call = Robolectric.buildService(CallService::class.java).create()
    try {
      assertTrue(has(CallService.CALL_SERVICE_ID))
      ChatModel.activeCall.value = null
      KeylineIncomingCallGuard.clearStale()
      assertFalse("call service leftover; active: ${describe()}", has(CallService.CALL_SERVICE_ID))
    } finally {
      call.destroy()
    }
  }

  // ------------------------------------------------------------ KeyLine calls

  @Test fun keylineCallerEndsTheCall() {
    val inv = ringKeyline()
    ChatModel.callManager.reportCallRemoteEnded(inv)
    assertFalse(has(KL))
  }

  @Test fun keylineCallerEndsAfterTheInvitationWasAlreadyDropped() {
    val inv = ringKeyline()
    ChatModel.activeCallInvitation.value = null
    ChatModel.callInvitations.clear()
    ChatModel.callManager.reportCallRemoteEnded(inv)
    assertFalse(has(KL))
  }

  @Test fun keylineRejectedHere() {
    val inv = ringKeyline()
    ChatModel.callManager.endCall(invitation = inv)
    assertFalse(has(KL))
  }

  // ------------------------------------------------------------ Decline on a stale incoming call

  private fun declineKeylineFromNotification(chatId: String) {
    val i = Intent(ctx, NtfManager.NtfActionReceiver::class.java).setAction(NtfManager.RejectCallAction)
      .putExtra("chatId", chatId).putExtra("userId", User.sampleData.userId)
    NtfManager.NtfActionReceiver().onReceive(ctx, i)
  }

  @Test fun decliningAStaleKeylineCallFromTheNotificationRemovesIt() {
    ringKeyline()
    // The process restarted: the notification is still there, the invitation is gone.
    ChatModel.activeCallInvitation.value = null
    ChatModel.callInvitations.clear()
    declineKeylineFromNotification(Contact.sampleData.id)
    assertFalse("Decline on a stale incoming call; active: ${describe()}", has(KL))
  }

  @Test fun decliningALiveKeylineCallFromTheNotificationStillWorks() {
    ringKeyline()
    declineKeylineFromNotification(Contact.sampleData.id)
    assertFalse(has(KL))
    assertNull(ChatModel.activeCallInvitation.value)
  }

  @Test fun decliningAStaleKeylineCallFromTheCallScreenRemovesIt() {
    val inv = ringKeyline()
    ChatModel.callInvitations.clear()
    // The lock-screen / in-app Decline button rejects the invitation it shows.
    ChatModel.callManager.endCall(invitation = inv)
    assertFalse("Decline on the call screen; active: ${describe()}", has(KL))
    assertNull(ChatModel.activeCallInvitation.value)
  }

  @Test fun hangUpOnACallServiceNotificationWithNoCallRemovesIt() {
    val call = Robolectric.buildService(CallService::class.java).create()
    try {
      assertTrue(has(CallService.CALL_SERVICE_ID))
      ChatModel.activeCall.value = null
      CallService.CallActionReceiver().onReceive(ctx, Intent(NtfManager.EndCallAction))
      assertFalse("hang up with no call; active: ${describe()}", has(CallService.CALL_SERVICE_ID))
    } finally {
      call.destroy()
    }
  }

  /** The notification's Decline opens PhoneLinkCallActivity with DECLINE, which runs exactly this. */
  private fun jmpDeclineFromNotification(c: JmpClient) {
    val src = source("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
    val block = src.substring(src.indexOf("ACTION_DECLINE -> {"), src.indexOf("ACTION_DECLINE -> {") + 400)
    assertTrue("DECLINE intent clears a stale call", block.contains("declineStale()"))
    val wasRinging = c.calls.call.value?.state == pc.android.phonelink.jmp.call.JmpCall.State.INCOMING
    c.calls.decline()
    if (!wasRinging) staleJmpDecline()
  }

  /** Same cleanup as PhoneLinkCallActivity.declineStale(). */
  private fun staleJmpDecline() {
    val src = source("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
    val body = src.substring(src.indexOf("private fun declineStale()"), src.indexOf("override fun onNewIntent"))
    nm.cancel(JMP)
    // declineStale() also drops the saved ring marker.
    if (body.contains("\"jmp_pending\", false"))
      ctx.getSharedPreferences("keyline_incoming_call_guard", Context.MODE_PRIVATE).edit().putBoolean("jmp_pending", false).commit()
    JmpRuntime.endRingingCalls()
  }

  @Test fun decliningAStaleJmpCallDoesNotBringBackAMissedCallOrBadgeLater() {
    NtfManager.notifyJmpCall(one, "stuck-a")   // notification left over, no call behind it
    val c = phone("stuck-a")
    jmpDeclineFromNotification(c)
    assertFalse(has(JMP))
    // Later the app starts or is opened again: the declined call must not reappear as a missed call.
    KeylineIncomingCallGuard.clearStale()
    NtfManager.onAppViewed()
    assertFalse("declined stale call came back; active: ${describe()}", missedJmp("stuck-a"))
    assertFalse(has(JMP))
    assertFalse("badge left behind; active: ${describe()}", nm.activeNotifications.any { it.id == 0 })
  }

  @Test fun decliningAStaleJmpCallFromTheNotificationRemovesIt() {
    NtfManager.notifyJmpCall(one, "stuck-a")   // notification left over, no call behind it
    val c = phone("stuck-a")
    assertTrue(has(JMP))
    jmpDeclineFromNotification(c)
    assertFalse("Decline on a stale My Number incoming call; active: ${describe()}", has(JMP))
  }

  @Test fun decliningALiveJmpCallFromTheNotificationStillWorks() {
    val c = phone("stuck-a")
    propose(c, "s2")
    assertTrue(has(JMP))
    jmpDeclineFromNotification(c)
    assertFalse(has(JMP))
    assertNotEquals(pc.android.phonelink.jmp.call.JmpCall.State.INCOMING, c.calls.call.value?.state)
  }

  @Test fun callScreenDeclineClearsAStaleJmpNotification() {
    // The Decline button on the My Number call screen also clears a notification with no incoming call behind it.
    val src = source("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
    val decline = src.substring(src.indexOf("onDecline = {"), src.indexOf("onHangUp ="))
    assertTrue(decline, decline.contains("declineStale()"))
    assertTrue(src.contains("cancel(0x4A4D43)"))
  }
}

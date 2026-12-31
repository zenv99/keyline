package chat.simplex.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.service.notification.StatusBarNotification
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import chat.simplex.app.model.NtfManager
import chat.simplex.common.AppLock
import chat.simplex.common.model.*
import chat.simplex.common.platform.ntfManager
import chat.simplex.common.views.call.*
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.bridges.BridgesRuntime
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridgesentry.BridgeMessageNote
import pc.android.bridgesentry.BridgeNoteFormat
import pc.android.phonelink.jmp.*
import pc.android.phonelinkentry.PhoneLineNote
import pc.android.phonelinkentry.PhoneLineNoteIds
import pc.identity.SeedWrapper
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files

/** Posts real notifications to Robolectric and checks what would leave a launcher dot.
 *  New entry points use reflection so these same tests run against the previous version. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineLauncherBadgeRegressionTest {
  private val compose = createAndroidComposeRule<ComponentActivity>()
  private val register = object : ExternalResource() {
    override fun before() {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()
      val info = android.content.pm.ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = app.packageName
        theme = android.R.style.Theme_Material_NoActionBar
      }
      shadowOf(app.packageManager).addOrUpdateActivity(info)
    }
  }
  @get:Rule val chain: RuleChain = RuleChain.outerRule(register).around(compose)

  private val ctx: android.app.Application get() = ApplicationProvider.getApplicationContext()
  private val nm: NotificationManager get() = field(NtfManager, "manager").get(null) as NotificationManager
  private val one = "+15555550142"
  private val two = "+15555550177"
  private val dirs = mutableListOf<File>()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  private lateinit var clients: MutableMap<String, JmpClient>

  private fun dir(): File = Files.createTempDirectory("kl-badge").toFile().also { dirs += it }

  private fun field(target: Any, name: String): java.lang.reflect.Field {
    var c: Class<*>? = if (target is Class<*>) target else target.javaClass
    while (c != null) {
      try { return c.getDeclaredField(name).also { it.isAccessible = true } }
      catch (_: NoSuchFieldException) { c = c.superclass }
    }
    throw NoSuchFieldException(name)
  }

  private fun optional(target: Any, name: String, vararg args: Any?): Boolean {
    val m = target.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.size == args.size }
      ?: return false
    try { m.invoke(target, *args) }
    catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
    return true
  }

  private fun defaultValue(type: Class<*>): Any? = when (type) {
    java.lang.Boolean.TYPE -> false
    java.lang.Integer.TYPE -> 0
    java.lang.Long.TYPE -> 0L
    else -> null
  }

  @Suppress("UNCHECKED_CAST")
  private fun <T> proxy(type: Class<T>): T =
    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { p, m, args ->
      when (m.name) {
        "equals" -> p === args?.getOrNull(0)
        "hashCode" -> System.identityHashCode(p)
        "toString" -> "fake"
        else -> defaultValue(m.returnType)
      }
    } as T

  private fun installHooks() { optional(NtfManager, "installClearingHooks") }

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
    // Use the manager retained by NtfManager, and reattach the application context to this test.
    nm.cancelAll()
    nm.notificationChannels.forEach { nm.deleteNotificationChannel(it.id) }
    NtfManager.createNtfChannelsMaybeShowAlert()
    chat.simplex.common.platform.isAppOnForeground = false
    AppLock.userAuthorized.value = true
    ChatModel.chatId.value = null
    ChatModel.activeCallInvitation.value = null
    installHooks()

    clients = field(JmpRuntime, "clients").get(JmpRuntime) as MutableMap<String, JmpClient>
    field(JmpRuntime, "appCtx").set(JmpRuntime, ctx)
    val notify: (PhoneLineNote) -> Unit = { note -> NtfManager.displayJmpText(note) }
    val ring: (String?, String) -> Unit = { number, line -> NtfManager.notifyJmpCall(number, line) }
    val read: (String, String) -> Unit = { line, thread -> NtfManager.cancelJmpText(line, thread) }
    field(JmpRuntime, "lastNotify").set(JmpRuntime, notify)
    field(JmpRuntime, "lastRing").set(JmpRuntime, ring)
    field(JmpRuntime, "lastRead").set(JmpRuntime, read)
  }

  @After fun tearDown() {
    runCatching { nm.cancelAll() }
    if (::clients.isInitialized) clients.keys.toList().filter { it.startsWith("badge-") }.forEach { clients.remove(it) }
    runCatching {
      val cls = Class.forName("pc.android.KeylineNotificationClearing")
      field(cls.getField("INSTANCE").get(null), "handler").set(cls.getField("INSTANCE").get(null), null)
    }
    runCatching { field(BridgesRuntime::class.java, "instance").set(null, null) }
    ChatModel.chatId.value = null
    ChatModel.activeCallInvitation.value = null
    ChatModel.callInvitations.clear()
    AppLock.userAuthorized.value = null
    scope.cancel()
    dirs.forEach { it.deleteRecursively() }
  }

  private fun active(): List<StatusBarNotification> = nm.activeNotifications.toList()
  private fun badges(): List<StatusBarNotification> = active().filter {
    val ch = nm.getNotificationChannel(it.notification.channelId)
    ch != null && ch.canShowBadge() && ch.importance != NotificationManager.IMPORTANCE_NONE
  }
  private fun describe() = active().joinToString { "${it.id}:${it.notification.channelId}" }
  private fun has(id: Int) = active().any { it.id == id }
  private fun assertPosted(id: Int) {
    assertTrue("notification $id was posted; active: ${describe()}", has(id))
    assertTrue("unread notification shows a badge; active: ${describe()}", badges().any { it.id == id })
  }
  private fun assertNoBadge() {
    assertTrue("badge remains: ${describe()}", badges().isEmpty())
  }

  private fun phone(line: String, wired: Boolean = true): JmpClient {
    val wrapper = object : SeedWrapper {
      override fun wrap(plain: ByteArray) = plain.copyOf()
      override fun unwrap(wrapped: ByteArray) = wrapped.copyOf()
      override val hardwareBacked = false
      override val strongBox = false
    }
    val transport = proxy(JmpTransport::class.java)
    val c = JmpClient(transport, JmpVault(dir(), wrapper), scope, Dispatchers.Unconfined, { true })
    clients[line] = c
    JmpClient::class.java.declaredFields.firstOrNull { it.name == "notificationLineId" }?.let {
      it.isAccessible = true
      it.set(c, line)
    }
    JmpRuntime::class.java.getDeclaredMethod("wireClient", JmpClient::class.java, String::class.java)
      .also { it.isAccessible = true }.invoke(JmpRuntime, c, line)
    if (!wired) c.onThreadRead = null
    c.onScreen = false
    return c
  }

  private fun text(line: String, thread: String) = PhoneLineNoteIds.textId(line, thread)
  private fun jmi(c: JmpClient, action: String, sid: String, thread: String = one) {
    val xml = if (action == "propose")
      "<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'/></propose>"
    else "<$action xmlns='urn:xmpp:jingle-message:0' id='$sid'/>"
    c.onJmi("${thread}@cheogram.com/CHEOGRAM%gw", xml)
  }


  @Test fun jmpTextClearsWhenItsThreadOpensAndUnreadThreadRemains() {
    val c = phone("badge-a")
    c.onMessage("${one}@cheogram.com", "Hello", "m1")
    c.onMessage("${two}@cheogram.com", "Unread", "m2")
    assertPosted(text("badge-a", one))
    assertPosted(text("badge-a", two))
    c.onScreen = true
    c.openThread = one
    assertFalse(has(text("badge-a", one)))
    assertPosted(text("badge-a", two))
    assertEquals(1, c.unreadCount)

    c.onScreen = false
    c.onMessage("${one}@cheogram.com", "While locked", "m3")
    assertPosted(text("badge-a", one))
    c.setForeground(true)
    assertFalse(has(text("badge-a", one)))

    c.openThread = two
    assertNoBadge()
    assertFalse(has(0))
  }

  @Test fun jmpTextClearsWhenTheClientHasNoServiceCallback() {
    val c = phone("badge-a", wired = false)
    c.onMessage("${one}@cheogram.com", "Hello", "m1")
    assertPosted(text("badge-a", one))
    c.onScreen = true
    c.openThread = one
    assertNoBadge()
  }

  @Test fun voicemailClearsWhenItsThreadIsRead() {
    val c = phone("badge-a")
    c.onMediaMessage("${one}@cheogram.com", "", "https://example.invalid/vm.mp3", null, "New Voicemail", "v1",
      "audio/mpeg", 100L, "vm.mp3", false, emptyList())
    assertTrue(c.texts.value.any { it.media?.kind == JmpMedia.Kind.VOICEMAIL })
    assertPosted(text("badge-a", one))
    c.markRead(one)
    assertNoBadge()
  }

  @Test fun viewingCallsClearsOnlyThatLinesMissedCalls() {
    val a = phone("badge-a")
    val b = phone("badge-b")
    jmi(a, "propose", "miss-a")
    jmi(a, "retract", "miss-a")
    jmi(b, "propose", "miss-b", two)
    jmi(b, "retract", "miss-b", two)
    assertPosted(PhoneLineNoteIds.missedId("badge-a", one))
    assertPosted(PhoneLineNoteIds.missedId("badge-b", two))

    a.markCallsViewed()
    assertFalse(has(PhoneLineNoteIds.missedId("badge-a", one)))
    assertPosted(PhoneLineNoteIds.missedId("badge-b", two))
    b.markCallsViewed()
    assertNoBadge()
  }

  // The screen's optional parameters use Material classes that are not on this module's compile classpath.
  @OptIn(androidx.compose.runtime.InternalComposeApi::class)
  @androidx.compose.runtime.Composable
  private fun callsScreen(calls: List<JmpCallEntry>, viewed: () -> Unit) {
    val composer = androidx.compose.runtime.currentComposer
    val cls = Class.forName("pc.android.phonelink.PhoneLinkTabsKt")
    val method = cls.declaredMethods.first { it.name == "PhoneLinkTabsScreen" && !it.name.contains('$') }
    method.isAccessible = true
    val empty: () -> Unit = {}
    val oneArg: (Any?) -> Unit = {}
    val params: List<Any?> = listOf(
      pc.android.phonelink.PhoneTab.CALLS, oneArg, empty, JmpClient.Status.ONLINE,
      emptyList<Any>(), oneArg, null, false, null,
      emptyList<Any>(), emptyMap<String, Long>(), calls, 0, 0,
      oneArg, oneArg, { _: Any? -> viewed() }, null, { _: Any?, _: Any? -> },
      null, null, null
    )
    val extra = method.parameterTypes.size - params.size
    check(extra in 2..5) { "unexpected Calls screen signature: $method" }
    val args = params + listOf<Any?>(composer) + List<Any?>(extra - 1) { 0 }
    method.invoke(null, *args.toTypedArray())
  }

  @Test fun phoneCallsScreenClearsAMissedCallArrivingWhileItIsOpen() {
    val a = phone("badge-a")
    val calls = mutableStateOf(a.callLog.value)
    var resumed = false
    compose.setContent {
      callsScreen(calls.value) { if (resumed) a.markCallsViewed() }
    }
    compose.waitForIdle()
    // The first callback ran before the screen was resumed, as it can on a phone.
    resumed = true
    jmi(a, "propose", "tab-miss")
    jmi(a, "retract", "tab-miss")
    assertPosted(PhoneLineNoteIds.missedId("badge-a", one))
    compose.runOnIdle { calls.value = a.callLog.value }
    compose.waitForIdle()
    assertNoBadge()
  }

  @Test fun phoneCallsScreenClearsMissedCallsWhenItResumes() {
    val a = phone("badge-a")
    val calls = mutableStateOf(a.callLog.value)
    var resumed = false
    compose.setContent {
      callsScreen(calls.value) { if (resumed) a.markCallsViewed() }
    }
    compose.waitForIdle()
    compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
    jmi(a, "propose", "resume-miss")
    jmi(a, "retract", "resume-miss")
    assertPosted(PhoneLineNoteIds.missedId("badge-a", one))
    resumed = true
    compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
    compose.waitForIdle()
    assertNoBadge()
  }

  @Test fun jmpIncomingCallNotificationEndsWithTheCall() {
    val c = phone("badge-a")
    jmi(c, "propose", "finish")
    assertPosted(NtfManager.JmpCallNotificationId)
    jmi(c, "retract", "finish")
    assertFalse(has(NtfManager.JmpCallNotificationId))
    assertPosted(PhoneLineNoteIds.missedId("badge-a", one))
    c.markCallsViewed()
    assertNoBadge()

    jmi(c, "propose", "decline")
    assertPosted(NtfManager.JmpCallNotificationId)
    jmi(c, "finish", "decline")
    assertFalse(has(NtfManager.JmpCallNotificationId))
    c.markCallsViewed()
    assertNoBadge()
  }

  private fun forwardNtf() {
    ntfManager = object : chat.simplex.common.platform.NtfManager() {
      override fun notifyCallInvitation(invitation: RcvCallInvitation) = NtfManager.notifyCallInvitation(invitation)
      override fun hasNotificationsForChat(chatId: String) = NtfManager.hasNotificationsForChat(chatId)
      override fun cancelNotificationsForChat(chatId: String) = NtfManager.cancelNotificationsForChat(chatId)
      override fun cancelNotificationsForUser(userId: Long) = NtfManager.cancelNotificationsForUser(userId)
      override fun cancelNotificationsForReadChats(readChatIds: Collection<String>) = NtfManager.cancelNotificationsForReadChats(readChatIds)
      override fun displayNotification(user: UserLike, chatId: String, displayName: String, msgText: String, image: String?, actions: List<Pair<chat.simplex.common.platform.NotificationAction, () -> Unit>>) {
        NtfManager.displayNotification(user, chatId, displayName, msgText, image)
      }
      override fun cancelCallNotification() = NtfManager.cancelCallNotification()
      override fun cancelAllNotifications() = NtfManager.cancelAllNotifications()
      override fun showMessage(title: String, text: String) = NtfManager.showMessage(title, text)
      override fun androidCreateNtfChannelsMaybeShowAlert() = NtfManager.createNtfChannelsMaybeShowAlert()
    }
  }

  private val user: UserLike get() = User.sampleData

  @OptIn(androidx.compose.runtime.InternalComposeApi::class)
  @androidx.compose.runtime.Composable
  private fun chatHook(id: String) {
    val cls = runCatching { Class.forName("chat.simplex.common.views.chat.KeylineChatNotificationView_androidKt") }.getOrNull()
    if (cls != null) {
      val composer = androidx.compose.runtime.currentComposer
      cls.methods.first { it.name == "KeylineChatNotificationView" }.invoke(null, id, composer, 0)
    }
  }

  @Test fun openingSimplexChatClearsItsNotificationAndKeepsOtherUnreadChats() {
    forwardNtf()
    val first = Contact.sampleData.id
    val second = "@987654"
    NtfManager.displayNotification(user, first, "Ava", "Hello")
    NtfManager.displayNotification(user, second, "Ben", "Unread")
    assertPosted(first.hashCode())
    assertPosted(second.hashCode())
    assertTrue("ChatView uses the clearing hook", source("src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt")
      .contains("KeylineChatNotificationView(chatInfo.id)"))
    ChatModel.chatId.value = first
    compose.setContent { chatHook(first) }
    compose.waitForIdle()
    assertFalse("opened chat: ${describe()}", has(first.hashCode()))
    assertPosted(second.hashCode())
    NtfManager.cancelNotificationsForReadChats(listOf(second))
    assertNoBadge()
  }

  @Test fun lockedChatKeepsItsNotification() {
    forwardNtf()
    val first = Contact.sampleData.id
    NtfManager.displayNotification(user, first, "Ava", "Hello")
    AppLock.userAuthorized.value = false
    ChatModel.chatId.value = first
    compose.setContent { chatHook(first) }
    compose.waitForIdle()
    assertPosted(first.hashCode())
  }

  @Test fun simplexIncomingCallNotificationGoesWhenTheCallerEnds() {
    forwardNtf()
    val inv = RcvCallInvitation(
      remoteHostId = null, user = User.sampleData, contact = Contact.sampleData,
      callType = CallType(media = CallMediaType.Audio, capabilities = CallCapabilities(encryption = true)),
      sharedKey = "test", callUUID = "", callTs = kotlinx.datetime.Clock.System.now()
    )
    ChatModel.activeCallInvitation.value = inv
    assertTrue(NtfManager.notifyCallInvitation(inv))
    assertPosted(NtfManager.CallNotificationId)
    ChatModel.callManager.reportCallRemoteEnded(inv)
    assertNoBadge()

    // The invitation was already cleared by another screen, but the notification remained.
    assertTrue(NtfManager.notifyCallInvitation(inv))
    assertPosted(NtfManager.CallNotificationId)
    ChatModel.activeCallInvitation.value = null
    ChatModel.callManager.reportCallRemoteEnded(inv)
    assertNoBadge()
  }

  @Test fun viewingKeylineCallsClearsOnlyMissedCallNotifications() {
    fun missed(id: String) {
      if (!optional(NtfManager, "displayMissedCallNotification", user, id, "Ava", "Missed call"))
        NtfManager.displayNotification(user, id, "Ava", "Missed call")
    }
    missed("@11")
    NtfManager.displayNotification(user, "@22", "Ben", "Unread message")
    NtfManager.displayNotification(user, "@33", "Cara", "Unread message before call")
    missed("@33")
    optional(NtfManager, "cancelMissedCallNotifications", listOf("@11", "@22", "@33"))
    assertFalse(has("@11".hashCode()))
    assertPosted("@22".hashCode())
    assertPosted("@33".hashCode())
    NtfManager.cancelNotificationsForReadChats(listOf("@22", "@33"))
    assertNoBadge()
  }

  @Test fun switchingUserAfterProcessRestartStillClearsThatUsersNotifications() {
    NtfManager.displayNotification(user, "@11", "Ava", "Hello")
    assertPosted("@11".hashCode())
    (field(NtfManager, "prevNtfTime").get(NtfManager) as MutableMap<*, *>).clear()
    NtfManager.cancelNotificationsForUser(user.userId)
    assertNoBadge()
  }

  private fun call(target: Any, name: String, vararg args: Any?): Any? {
    val m = target.javaClass.methods.first { it.name == name && it.parameterTypes.size == args.size }
    m.isAccessible = true
    try { return m.invoke(target, *args) }
    catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
  }

  private fun whatsapp(): Any = Class.forName("pc.bridge.api.BridgeKind").enumConstants.first { (it as Enum<*>).name == "WHATSAPP" }

  // bridge API is an internal dependency of pc-android, so reach it by reflection.
  private fun bridgeRuntime(): BridgesRuntime {
    val store = EncryptedBridgeStore(dir(), AesGcmBridgeCipher(ByteArray(32) { 0x11 }))
    val accountClass = Class.forName("pc.bridge.api.BridgeAccount")
    val kindClass = Class.forName("pc.bridge.api.BridgeKind")
    val account = accountClass.getDeclaredConstructor(String::class.java, kindClass, String::class.java, String::class.java,
      java.lang.Boolean.TYPE, java.lang.Long.TYPE).newInstance("whatsapp-primary", whatsapp(), "WhatsApp", "1555@s.whatsapp.net", false, 0L)
    call(store, "saveAccount", account, "")
    val ctor = BridgesRuntime::class.java.declaredConstructors.first { !it.isSynthetic }
    ctor.isAccessible = true
    val args = arrayOfNulls<Any>(ctor.parameterTypes.size)
    args[0] = store
    @Suppress("UNCHECKED_CAST")
    val connector = Class.forName("pc.bridge.api.BridgeConnector") as Class<Any>
    args[1] = proxy(connector)
    args[args.size - 2] = { null as Pair<String, Int>? }
    args[args.size - 1] = scope
    val runtime = ctor.newInstance(*args) as BridgesRuntime
    field(BridgesRuntime::class.java, "instance").set(null, runtime)
    return runtime
  }

  @Test fun bridgeMessageClearsWhenMarkedReadAfterTheServiceStops() {
    val runtime = bridgeRuntime()
    field(runtime, "cancelCallback").set(runtime, { k: String, c: String -> NtfManager.cancelBridgeText(k, c) })
    NtfManager.displayBridgeText(BridgeMessageNote("whatsapp", "WhatsApp", "chat-1", "Sam", "Hello"))
    NtfManager.displayBridgeText(BridgeMessageNote("whatsapp", "WhatsApp", "chat-2", "Ann", "Unread"))
    assertPosted(BridgeNoteFormat.notificationId("whatsapp", "chat-1"))
    field(runtime, "cancelCallback").set(runtime, null)

    pc.android.bridgesentry.BridgesEntry.markChatRead(ctx, "whatsapp-primary", "chat-1")
    assertFalse(has(BridgeNoteFormat.notificationId("whatsapp", "chat-1")))
    assertPosted(BridgeNoteFormat.notificationId("whatsapp", "chat-2"))
    call(runtime, "setOpenChat", whatsapp(), "chat-2")
    assertNoBadge()
  }

  @Test fun bridgeMessageClearsWhenItsConversationOpens() {
    val runtime = bridgeRuntime()
    field(runtime, "cancelCallback").set(runtime, { k: String, c: String -> NtfManager.cancelBridgeText(k, c) })
    NtfManager.displayBridgeText(BridgeMessageNote("whatsapp", "WhatsApp", "chat-1", "Sam", "Hello"))
    assertPosted(BridgeNoteFormat.notificationId("whatsapp", "chat-1"))
    call(runtime, "setOpenChat", whatsapp(), "chat-1")
    assertNoBadge()
  }

  private fun dismissByUser(n: StatusBarNotification) {
    nm.cancel(n.tag, n.id)
    n.notification.deleteIntent?.let {
      NtfManager.NtfActionReceiver().onReceive(ctx, shadowOf(it).savedIntent)
    }
  }

  @Test fun swipingAwayTheLastMessageRemovesTheSummary() {
    NtfManager.displayNotification(user, "@11", "Ava", "One")
    NtfManager.displayBridgeText(BridgeMessageNote("whatsapp", "WhatsApp", "chat-1", "Sam", "Two"))
    dismissByUser(active().first { it.id == "@11".hashCode() })
    assertEquals(1, active().first { it.id == 0 }.notification.number)
    dismissByUser(active().first { it.id != 0 })
    assertNoBadge()
  }

  @Test fun openingTheAppClearsGeneralAlertsAndOrphanSummariesButKeepsUnreadMessages() {
    NtfManager.showMessage("KeyLine", "Test alert")
    NtfManager.displayNotification(user, "@11", "Ava", "Unread")
    assertPosted("MESSAGE".hashCode())
    appResumed()
    assertFalse(has("MESSAGE".hashCode()))
    assertPosted("@11".hashCode())

    // The child disappeared without the app cancelling it, leaving only the summary.
    nm.cancel("@11".hashCode())
    appResumed()
    assertNoBadge()
  }

  private fun appResumed() {
    optional(NtfManager, "onAppViewed")
  }

  @Test fun openingTheAppClearsAStaleIncomingCallButKeepsARingingOne() {
    val c = phone("badge-a")
    jmi(c, "propose", "ringing")
    assertPosted(NtfManager.JmpCallNotificationId)
    appResumed()
    assertPosted(NtfManager.JmpCallNotificationId)
    jmi(c, "retract", "ringing")
    c.markCallsViewed()

    NtfManager.notifyJmpCall(one, "badge-a")
    assertPosted(NtfManager.JmpCallNotificationId)
    appResumed()
    assertFalse("stale incoming call removed", has(NtfManager.JmpCallNotificationId))
    // It now shows as a missed call, which clears when the calls are viewed.
    assertTrue("shown as missed: " + describe(), has(PhoneLineNoteIds.missedId("badge-a", one)))
    c.markCallsViewed()
    assertNoBadge()
  }

  private fun channelsObject(): Any? =
    runCatching { Class.forName("chat.simplex.app.KeylineServiceChannels").getField("INSTANCE").get(null) }.getOrNull()

  private fun migrate() {
    channelsObject()?.let { optional(it, "migrateExisting", ctx) }
  }

  private fun backgroundService(): SimplexService {
    val bg = Robolectric.buildService(SimplexService::class.java).get()
    SimplexService::class.java.getDeclaredMethod("createNotificationChannel").also { it.isAccessible = true }.invoke(bg)
    return bg
  }

  private fun source(path: String): String {
    val root = generateSequence(File("").absoluteFile) { it.parentFile }
      .first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
    return File(root, path).readText()
  }

  @Test fun serviceChannelsNeverShowBadgesAndMessageChannelsStillDo() {
    val call = Robolectric.buildService(CallService::class.java).create()
    try {
      val bg = backgroundService()
      val bgNotification = SimplexService::class.java.getDeclaredMethod("createServiceNotification", String::class.java, String::class.java)
        .also { it.isAccessible = true }.invoke(bg, "KeyLine", "Connected") as Notification
      val callNotification = shadowOf(call.get()).lastForegroundNotification
      assertNotNull(callNotification)
      for (n in listOf(callNotification, bgNotification)) {
        val ch = nm.getNotificationChannel(n.channelId)
        assertNotNull("channel exists", ch)
        assertFalse("${n.channelId} must not badge", ch.canShowBadge())
        assertEquals(0, n.number)
      }
      val services = nm.notificationChannels.filter {
        it.name.toString() == "KeyLine call service" || it.name.toString() == "KeyLine service"
      }
      assertEquals(2, services.size)
      services.forEach { assertFalse(it.id, it.canShowBadge()) }
      assertTrue(nm.getNotificationChannel(NtfManager.MessageChannel).canShowBadge())

      // Every channel created by the app is either a message/incoming-call channel or does not badge.
      val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
      val allowed = setOf(
        "src/simplex-chat/apps/multiplatform/android/src/main/java/chat/simplex/app/KeylineServiceChannels.kt",
        "src/simplex-chat/apps/multiplatform/android/src/main/java/chat/simplex/app/model/NtfManager.android.kt",
        "pc-android/src/main/kotlin/pc/android/sounds/KeylineSounds.kt",
        "pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallKeeper.kt",
      )
      val creators = listOf(File(root, "src/simplex-chat/apps/multiplatform/android/src/main"),
        File(root, "src/simplex-chat/apps/multiplatform/common/src/androidMain"), File(root, "pc-android/src"))
        .flatMap { base -> base.walkTopDown().filter { it.isFile && it.extension == "kt" && !it.path.contains("/test/") }.toList() }
        .filter { Regex("(?<![A-Za-z0-9_.])(?:android[.]app[.])?NotificationChannel[(]").containsMatchIn(it.readText()) }
        .map { it.relativeTo(root).path }.toSet()
      val jmpKeeper = File(root, "pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallKeeper.kt").readText()
      assertTrue("My Number ongoing-call channel must not badge", jmpKeeper.contains(
        "NotificationChannel(CHANNEL, \"Calls\", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }"))
      // The low-balance warning may create only its own Account channel, and only without a badge.
      val balancePath = "pc-android/src/phonelink/kotlin/pc/android/phonelink/JmpBalanceCard.kt"
      val balanceSrc = File(root, balancePath).readText()
      val channelCreation = Regex("(?<![A-Za-z0-9_.])(?:android[.]app[.])?NotificationChannel[(]")
      assertEquals("balance warning creates exactly one channel", 1, channelCreation.findAll(balanceSrc).count())
      assertTrue("balance warning channel must be Account and must not badge", balanceSrc.contains(
        """NotificationChannel(ACCOUNT_CHANNEL, "Account", NotificationManager.IMPORTANCE_DEFAULT).apply { setShowBadge(false) }"""))
      assertFalse("balance warning must not use the Messages channel", balanceSrc.contains("MESSAGE_NOTIFICATION"))
      val checkedCreators = allowed + balancePath
      assertTrue("new notification channels need a badge decision: ${creators - checkedCreators}", (creators - checkedCreators).isEmpty())
    } finally {
      call.destroy()
    }
  }

  @Test fun upgradeReplacesOldBadgeShowingServiceChannelsAndKeepsUserSettings() {
    val oldCall = "chat.simplex.app.CALL_SERVICE_NOTIFICATION"
    val oldBg = "chat.simplex.app.SIMPLEX_SERVICE_NOTIFICATION"
    val sound = Uri.parse("content://settings/system/notification_sound")
    nm.createNotificationChannel(NotificationChannel(oldCall, "KeyLine call service", NotificationManager.IMPORTANCE_LOW).apply {
      setShowBadge(true)
      setSound(sound, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build())
      enableVibration(true)
      vibrationPattern = longArrayOf(0, 120, 80)
      lockscreenVisibility = Notification.VISIBILITY_SECRET
    })
    nm.createNotificationChannel(NotificationChannel(oldBg, "KeyLine service", NotificationManager.IMPORTANCE_NONE).apply {
      setShowBadge(true)
    })
    nm.notify(CallService.CALL_SERVICE_ID, androidx.core.app.NotificationCompat.Builder(ctx, oldCall)
      .setSmallIcon(R.drawable.ntf_icon).setOngoing(true).build())
    assertTrue(badges().isNotEmpty())

    migrate()
    if (channelsObject() == null) {
      Robolectric.buildService(CallService::class.java).create().destroy()
      backgroundService()
    }
    assertNull("old call service channel removed", nm.getNotificationChannel(oldCall))
    assertNull("old badge-showing background channel removed", nm.getNotificationChannel(oldBg))
    assertNoBadge()

    val call = nm.notificationChannels.single { it.name.toString() == "KeyLine call service" }
    assertFalse(call.canShowBadge())
    assertEquals(NotificationManager.IMPORTANCE_LOW, call.importance)
    assertEquals(sound, call.sound)
    assertTrue(call.shouldVibrate())
    assertArrayEquals(longArrayOf(0, 120, 80), call.vibrationPattern)
    assertEquals(Notification.VISIBILITY_SECRET, call.lockscreenVisibility)

    val bg = nm.notificationChannels.single { it.name.toString() == "KeyLine service" }
    assertFalse(bg.canShowBadge())
    assertEquals("a channel the user turned off stays off", NotificationManager.IMPORTANCE_NONE, bg.importance)

    migrate()
    backgroundService()
    assertEquals(1, nm.notificationChannels.count { it.name.toString() == "KeyLine call service" })
    assertNull(nm.getNotificationChannel(oldBg))
    assertTrue("message badge setting is unchanged", nm.getNotificationChannel(NtfManager.MessageChannel).canShowBadge())

    val app = source("src/simplex-chat/apps/multiplatform/android/src/main/java/chat/simplex/app/SimplexApp.kt")
    assertTrue("migration runs at app start", app.contains("KeylineServiceChannels.migrateExisting(this)"))
  }

  @Test fun existingBackgroundChannelWithoutBadgesKeepsItsSettings() {
    val oldBg = "chat.simplex.app.SIMPLEX_SERVICE_NOTIFICATION"
    nm.createNotificationChannel(NotificationChannel(oldBg, "KeyLine service", NotificationManager.IMPORTANCE_MIN).apply {
      setShowBadge(false)
      setSound(null, null)
    })
    migrate()
    backgroundService()
    val bg = nm.notificationChannels.single { it.name.toString() == "KeyLine service" }
    assertEquals(oldBg, bg.id)
    assertFalse(bg.canShowBadge())
    assertEquals(NotificationManager.IMPORTANCE_MIN, bg.importance)
    assertNull(bg.sound)
  }

  @Test fun endingOrRestartingCallServiceLeavesNoCallNotification() {
    val call = Robolectric.buildService(CallService::class.java).create()
    assertTrue(has(CallService.CALL_SERVICE_ID))
    call.destroy()
    assertFalse(has(CallService.CALL_SERVICE_ID))

    val restarted = Robolectric.buildService(CallService::class.java).create()
    try {
      restarted.get().onStartCommand(null, 0, 1)
      assertTrue(shadowOf(restarted.get()).isStoppedBySelf)
    } finally {
      restarted.destroy()
    }
    assertNoBadge()
  }
  private fun postLowBalanceForTest() {
    ctx.getSharedPreferences(pc.android.phonelink.JmpBalanceNotifier.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    val info = JmpBalanceInfo(java.math.BigDecimal("2.10"), java.math.BigDecimal("4.99"), "2027-01-15", false, "Active", false, null, "USD")
    pc.android.phonelink.JmpBalanceNotifier.onRefreshed(ctx, JmpBalanceState(info, java.math.BigDecimal("4.99"), true, true))
  }

  private fun assertLowBalanceHasNoBadge(manager: NotificationManager) {
    val posted = manager.activeNotifications.filter { it.id == pc.android.phonelink.JmpBalanceNotifier.NOTIF_ID }
    assertEquals("low-balance notification was posted", 1, posted.size)
    val n = posted.single().notification
    assertEquals(pc.android.phonelink.JmpBalanceNotifier.ACCOUNT_CHANNEL, n.channelId)
    assertNotEquals(NtfManager.MessageChannel, n.channelId)
    val channel = manager.getNotificationChannel(n.channelId)
    assertNotNull(channel)
    assertEquals("Account", channel.name.toString())
    assertFalse("balance warning channel must not badge", channel.canShowBadge())
    assertEquals(0, n.number)
    assertEquals(Notification.BADGE_ICON_NONE, n.badgeIconType)
  }

  @Test fun lowBalanceNotificationOnFreshInstallUsesAccountChannelWithoutBadge() {
    val manager = ctx.getSystemService(NotificationManager::class.java)
    manager.cancelAll()
    manager.notificationChannels.forEach { manager.deleteNotificationChannel(it.id) }
    postLowBalanceForTest()
    assertLowBalanceHasNoBadge(manager)
    assertNull("balance warning must not create the Messages channel", manager.getNotificationChannel(NtfManager.MessageChannel))
    assertEquals(listOf(pc.android.phonelink.JmpBalanceNotifier.ACCOUNT_CHANNEL), manager.notificationChannels.map { it.id })
  }

  @Test fun lowBalanceNotificationWithExistingMessagesChannelLeavesNoBadge() {
    val manager = ctx.getSystemService(NotificationManager::class.java)
    manager.cancelAll()
    manager.createNotificationChannel(NotificationChannel(NtfManager.MessageChannel, "Messages", NotificationManager.IMPORTANCE_HIGH)
      .also { it.setShowBadge(true) })
    postLowBalanceForTest()
    assertLowBalanceHasNoBadge(manager)
    assertTrue("Messages channel keeps its own badge setting", manager.getNotificationChannel(NtfManager.MessageChannel).canShowBadge())
    assertEquals(0, manager.activeNotifications.count { it.notification.channelId == NtfManager.MessageChannel })
  }

}

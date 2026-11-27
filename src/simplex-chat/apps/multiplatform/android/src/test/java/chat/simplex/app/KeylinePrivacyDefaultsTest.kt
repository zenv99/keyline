package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.chatDatabaseFileName
import chat.simplex.common.platform.agentDatabaseFileName
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.database.chatStorageWipeDatabaseFiles
import chat.simplex.common.views.database.chatStorageWipeDirectories
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.keyline.KeylinePrivacyFlags
import chat.simplex.common.views.usersettings.LAMode
import chat.simplex.common.views.usersettings.PreferencesView
import chat.simplex.common.views.usersettings.PrivacySettingsView
import chat.simplex.common.views.usersettings.SelfDestructInfoView
import chat.simplex.common.views.usersettings.SimplexLockView
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Disappearing messages are OFF by default (messages stay on the device; users pick a timer per chat), and panic wipe PIN copy
 * (flagged off for 1.0.5 until proven on a real Android runtime; upstream
 * self-destruct stays in Keyline Lock). Screenshots only when KEYLINE_SCREENSHOT_DIR
 * is set; run those tests in a separate JVM. Proof here is unit-level / SIMULATED.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylinePrivacyDefaultsTest {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    KeylinePrivacyFlags.testOverride = null
  }

  @After fun tearDown() { KeylinePrivacyFlags.testOverride = null }

  private fun str(name: String): String {
    val ctx = androidAppContext
    val id = ctx.resources.getIdentifier(name, "string", ctx.packageName)
    assertTrue("missing string $name", id != 0)
    return ctx.getString(id)
  }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() } } } }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  // 1.0.5 (27 Nov): no default timer. New 1:1 chats have no TTL (core defaultChatPrefs ttl = Nothing,
  // checked at source level in the gate); new groups/channels are created without a timedMessages preference,
  // so the core's group default (FEOff) applies. Users can still pick any timer per chat.
  @Test fun disappearing_defaultOff_newGroupsAndChannels() {
    val group = GroupPreferences(history = GroupPreference(GroupFeatureEnabled.ON))
    assertNull(group.timedMessages)
    val channel = GroupPreferences(history = GroupPreference(GroupFeatureEnabled.ON), support = GroupPreference(GroupFeatureEnabled.OFF))
    assertNull(channel.timedMessages)
    val src = listOf("AddGroupView.kt", "AddChannelView.kt").map { n ->
      File("../common/src/commonMain/kotlin/chat/simplex/common/views/newchat/$n").readText() }
    src.forEach { assertFalse("new group/channel must not set a default timer", it.contains("TimedMessagesGroupPreference(")) }
  }

  @Test fun disappearing_timerOptions_unchanged() {
    assertEquals(listOf(600, 3600, 86400, 7 * 86400, 30 * 86400, 3 * 30 * 86400, null), TimedMessagesPreference.ttlValues)
    assertEquals(listOf(7 * 86400, 30 * 86400, 3 * 30 * 86400, null), TimedMessagesPreference.profileLevelTTLValues)
  }

  @Test fun disappearing_core_default_1to1_noTimer() {
    val hs = File("../../../src/Simplex/Chat/Types/Preferences.hs").readText()
    assertTrue(hs.contains("timedMessages = TimedMessagesPreference {allow = FAYes, ttl = Nothing}"))
    assertFalse(hs.contains("defaultTimedMessagesTTL"))
  }

  @Test fun panicWipe_discoverability_flag_isOffFor105() {
    assertFalse(KeylinePrivacyFlags.SHOW_PANIC_WIPE_PIN)
    assertNull(KeylinePrivacyFlags.testOverride)
    assertFalse(KeylinePrivacyFlags.enabled())
  }

  @Test fun panicWipe_stringResources_noSimplex() {
    assertEquals("Panic wipe PIN", str("panic_wipe_pin"))
    assertEquals("Enable panic wipe PIN", str("enable_panic_wipe_pin"))
    assertEquals("Change panic wipe PIN", str("change_panic_wipe_pin"))
    assertEquals("Panic wipe PIN enabled!", str("panic_wipe_pin_enabled"))
    assertEquals("Panic wipe PIN changed!", str("panic_wipe_pin_changed"))
    assertEquals("If you enter your panic wipe PIN while opening the app:", str("if_you_enter_panic_wipe_pin"))
    assertEquals("All chats, keys and files on this device are deleted.", str("panic_wipe_deletes_chats_keys_files"))
    assertEquals("The app passcode is replaced with the panic wipe PIN.", str("app_passcode_replaced_with_panic_wipe_pin"))
    assertEquals("An empty chat profile with the name you set is created, and the app opens as usual.", str("empty_chat_profile_after_panic_wipe"))
    assertEquals("Messages you sent stay on your contacts' devices. Using this to destroy data you're legally required to keep or hand over may be illegal.", str("panic_wipe_sent_messages_remain_legal_notice"))
    assertEquals("If you enter this PIN when opening the app, all chats, keys and files will be permanently deleted from this device. This can't be undone.", str("if_you_enter_panic_wipe_pin_data_removed"))
    assertEquals("To set a panic wipe PIN, turn on KeyLine Lock and choose Passcode (not System).", str("panic_wipe_pin_requires_app_passcode"))
    assertEquals("New display name after wipe:", str("panic_wipe_new_display_name"))
    assertEquals("Contacts can still copy or screenshot messages.", str("contacts_can_still_copy_or_screenshot_messages"))
    val joined = listOf(
      "panic_wipe_pin", "enable_panic_wipe_pin", "change_panic_wipe_pin", "panic_wipe_pin_enabled",
      "panic_wipe_pin_changed", "if_you_enter_panic_wipe_pin", "panic_wipe_deletes_chats_keys_files",
      "app_passcode_replaced_with_panic_wipe_pin", "empty_chat_profile_after_panic_wipe",
      "panic_wipe_sent_messages_remain_legal_notice",
      "if_you_enter_panic_wipe_pin_data_removed", "panic_wipe_pin_requires_app_passcode",
      "panic_wipe_new_display_name", "contacts_can_still_copy_or_screenshot_messages"
    ).joinToString(" ") { str(it) }
    assertFalse(joined.contains("SimpleX") || joined.contains("simplex"))
  }

  @Test fun panicWipe_targets_includeDbKeysAndFiles() {
    val names = chatStorageWipeDatabaseFiles().map { it.name }.toSet()
    assertEquals(chatDatabaseFileName, "files_chat.db")
    assertEquals(agentDatabaseFileName, "files_agent.db")
    assertTrue(names.contains("files_chat.db"))
    assertTrue(names.contains("files_chat.db.bak"))
    assertTrue(names.contains("files_chat.db.exported"))
    assertTrue(names.contains("files_agent.db"))
    assertTrue(names.contains("files_agent.db.bak"))
    assertTrue(names.contains("files_agent.db.exported"))
    val dirs = chatStorageWipeDirectories().map { it.absolutePath }
    assertTrue(dirs.any { it.endsWith("/files") || it.endsWith("files") })
    assertTrue(dirs.any { it.contains("remote_hosts") })
    assertTrue(dirs.any { it.contains("temp") })
    assertTrue(dirs.any { it.contains("wallpapers") })
  }

  @Test fun panicWipe_listedDatabaseFiles_areDeletable() {
    // deleteChatDatabaseFilesAndState also clears the database passphrase from the
    // Android Keystore, which Robolectric does not implement (KeyStoreException).
    // This checks the file list the wipe uses can actually be removed.
    val targets = chatStorageWipeDatabaseFiles()
    targets.forEach { it.parentFile?.mkdirs(); it.writeText("wipe-me") }
    targets.forEach { assertTrue("precondition ${it.name}", it.exists()) }
    targets.forEach { assertTrue("could not delete ${it.name}", it.delete()) }
    targets.forEach { assertFalse("left behind ${it.name}", it.exists()) }
  }

  // Flag-on previews of Legal-approved panic wipe copy. Not the 1.0.5 default
  // (SHOW_PANIC_WIPE_PIN is false until a real-runtime proof exists).
  @Test fun lock_showsPanicWipeSetup_whenPasscodeLockOff() {
    KeylinePrivacyFlags.testOverride = true
    appPrefs.performLA.set(false)
    appPrefs.laMode.set(LAMode.SYSTEM)
    appPrefs.selfDestruct.set(false)
    shot("1.0.5-lock-panic-wipe-setup") {
      SimplexLockView(ChatModel, appPrefs.laMode, setPerformLA = {})
    }
  }

  @Test fun lock_showsPanicWipeToggle_whenPasscodeLockOn() {
    KeylinePrivacyFlags.testOverride = true
    appPrefs.performLA.set(true)
    appPrefs.laMode.set(LAMode.PASSCODE)
    appPrefs.selfDestruct.set(false)
    shot("1.0.5-lock-panic-wipe-toggle") {
      SimplexLockView(ChatModel, appPrefs.laMode, setPerformLA = {})
    }
  }

  @Test fun lock_panicWipeInfo() {
    KeylinePrivacyFlags.testOverride = true
    shot("1.0.5-lock-panic-wipe-info") { SelfDestructInfoView() }
  }

  @Test fun privacy_shipping_hidesPanicWipeRow() = shot("1.0.5-privacy-device-section") {
    KeylinePrivacyFlags.testOverride = null
    appPrefs.performLA.set(false)
    appPrefs.selfDestruct.set(false)
    PrivacySettingsView(ChatModel, showSettingsModal = { {} }, setPerformLA = {})
  }

  @Test fun preferences_defaultDisappearingOff() {
    // The default a new profile has (core defaultChatPrefs): allowed if the contact allows, no timer.
    val user = User.sampleData.copy(
      fullPreferences = FullChatPreferences.sampleData.copy(
        timedMessages = TimedMessagesPreference(allow = FeatureAllowed.YES, ttl = null)
      )
    )
    shot("1.0.5-preferences-disappearing-default-off") {
      PreferencesView(ChatModel, user, close = {})
    }
  }
}

package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Keyline 2.0 vc419: the first-run path reuses upstream profile creation and the same setup prompts (source guards). */
class KeylineFirstRunWiring20Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private val ui get() = File(mp, "common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()

  @Test fun first_run_uses_the_create_my_account_path() {
    val welcome = ui.substringAfter("private fun WelcomeHost() {").substringBefore("private fun KeylineRestoreFlow(")
    assertTrue(welcome.contains("createProfileOnboarding(chatModel, KeylineFirstRun.neutralDisplayName()) {}"))
    assertTrue(welcome.contains("transferInProgress = chatModel.migrationState.value != null"))
    assertFalse("no new crypto or key handling", Regex("apiCreateActiveUser|KeyPair|SecureRandom|Cipher").containsMatchIn(welcome))
    // upstream path: the same function the old name screen's "Create profile" button calls
    val upstream = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/WelcomeView.kt").readText()
    assertTrue(upstream.contains("onclick = { createProfileOnboarding(chatModel, displayName.value, close) }"))
  }

  @Test fun setup_runs_the_same_prompts_without_its_screen() {
    val setup = ui.substringAfter("private fun SetupHost() {").substringBefore("// ---------------- notification delivery")
    assertTrue(setup.contains("var notif by rememberSaveable { mutableStateOf(NotifChoice.INSTANT) }"))
    assertTrue(setup.contains("if (!autoStarted && selected.isNotEmpty()) { autoStarted = true; onContinue() }"))
    // onContinue: POST_NOTIFICATIONS (13+) -> battery Unrestricted -> finish (Instant mode + relays + onboarding complete)
    assertTrue(setup.contains("permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)"))
    assertTrue(setup.contains("batteryLauncher.launch(keylineBatteryIntent())"))
    assertTrue(setup.contains("changeNotificationsMode(notif.mode(), chatModel)"))
    assertTrue(setup.indexOf("if (autoSetup)") > setup.indexOf("fun onContinue()"))
  }

  @Test fun restore_from_settings_stops_chat_and_confirms() {
    assertTrue(ui.contains("onRestore = { ModalManager.fullscreen.showCustomModal { close -> KeylineRestoreFlow(onClose = close) } }"))
    val flow = ui.substringAfter("private fun KeylineRestoreFlow(").substringBefore("private fun relayLine(")
    assertTrue(flow.contains("MR.strings.your_current_chat_database_will_be_deleted_and_replaced_with_the_imported_one"))
    val imp = ui.substringAfter("fun importKeylineBackupAndStart(")
    assertTrue(imp.indexOf("stopChatAsync(chatModel)") in 1 until imp.indexOf("apiDeleteStorage()"))
  }
}

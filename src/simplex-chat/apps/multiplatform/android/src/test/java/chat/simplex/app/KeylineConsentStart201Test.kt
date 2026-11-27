package chat.simplex.app

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.0.1: upgraded 1.x installs could not open any chat after "Agree and continue" ("Failed to load chat").
 * The engine start ran in the consent screen's coroutine scope; saving the record removes that screen, the scope is
 * cancelled, and the start stopped at its first core call (core then answers apiGetChat with chatNotStarted).
 */
class KeylineConsentStart201Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val core get() = src("common/src/commonMain/kotlin/chat/simplex/common/platform/Core.kt")
  private val api get() = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")

  @Test fun start_after_consent_runs_in_its_own_job() {
    val a = core.substring(core.indexOf("fun keylineStartAfterConsent()"))
    assertTrue(a.substring(0, a.indexOf("\n}\n")).contains("return keylineTurnOnChats()"))
    val f = core.substring(core.indexOf("fun keylineTurnOnChats()"))
    val body = f.substring(0, f.indexOf("\n}\n"))
    assertFalse("not a suspend fun of the caller's scope", core.contains("suspend fun keylineStartAfterConsent"))
    assertTrue("never before consent", body.contains("if (keylineConsentBlocksStart()) return null"))
    assertTrue(body.contains("return withBGApi {"))
    assertTrue(body.indexOf("withBGApi {") < body.indexOf("chatController.startChat(user)"))
    assertTrue("a failed start can be retried", body.contains("catch (e: Throwable) {\n      keylineChatWaitingForConsent.value = true"))
  }

  @Test fun failed_to_load_chat_alert_names_the_reason_without_content() {
    val f = api.substring(api.indexOf("suspend fun apiGetChat(rh: Long?"))
    val body = f.substring(0, f.indexOf("\n  }\n"))
    // chatNotStarted: no alert, the chat list bar instead
    val paused = body.indexOf("e.errorType is ChatErrorType.ChatNotStarted")
    assertTrue(paused in 0 until body.indexOf("MR.strings.failed_to_parse_chat_title"))
    assertTrue(body.contains("withContext(Dispatchers.Main) { chatModel.chatRunning.value = false }"))
    val ui = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
    assertTrue(ui.contains("chatsPaused = chatModel.chatRunning.value == false, onTurnOnChats = { chat.simplex.common.platform.keylineTurnOnChats() }"))
    assertEquals("Chats are paused, tap to turn on", pc.android.home.CHATS_PAUSED_LINE)
    assertTrue(body.contains("if (e != null && e !is ChatError.ChatErrorInvalidJSON) e.string else r.responseType"))
    assertTrue(body.contains("generalGetString(MR.strings.contact_developers) + \"\\n\\n\" + reason.take(200)"))
  }

  /** The mechanism itself (plain coroutines, not the app): work started in a scope that is cancelled mid-way never finishes. */
  @Test fun cancelled_screen_scope_stops_inline_start_but_not_detached_job() = runBlocking {
    val io = Dispatchers.IO
    suspend fun startChat(done: CompletableDeferred<Unit>) { withContext(io) { delay(50) }; withContext(io) { }; done.complete(Unit) }
    // 2.0: inline in the screen scope
    val screen = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val inline = CompletableDeferred<Unit>()
    screen.launch { startChat(inline) }
    delay(10); screen.cancel() // the consent screen leaves composition
    assertNull("2.0 pattern: start never completes", withTimeoutOrNull(500) { inline.await() })
    // 2.0.1: detached job
    val screen2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val detached = CompletableDeferred<Unit>()
    screen2.launch { CoroutineScope(Dispatchers.Default).launch { startChat(detached) } }
    delay(10); screen2.cancel()
    assertNotNull("2.0.1 pattern: start completes", withTimeoutOrNull(2000) { detached.await() })
  }
}

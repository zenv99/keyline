package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10 call connect: the callee loads the call page while it rings (no mic, no network before Accept),
 * the unused page is freed when ringing ends, and every phone logs a connect timeline with event names only.
 */
class KeylineCallConnect2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val view get() = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt")

  @Test fun prewarm_onRing_onlyLoadsThePage() {
    val v = view
    val pre = v.substringAfter("fun prewarmCallWebView()").substringBefore("private fun callAssetLoader")
    assertTrue(pre.contains("loadUrl(\"file:android_asset/www/android/call.html\")"))
    // no mic, camera or WebRTC command before Accept: the page only loads
    assertFalse(pre.contains("evaluateJavascript"))
    assertFalse(pre.contains("callCommand"))
    assertFalse(pre.contains("getUserMedia"))
    // skipped while a call is up (its WebView is in use)
    assertTrue(pre.contains("chatModel.activeCall.value != null"))
    // freed when ringing ends unanswered
    assertTrue(pre.contains("wv.destroy()"))
    assertTrue(v.contains("prewarmWebView?.destroy() // KeyLine 2.2.10"))
  }

  @Test fun acceptReusesThePrewarmedPage() {
    val v = view
    assertTrue(v.contains("(staticWebView ?: loading ?: WebView(androidAppContext))"))
    assertTrue("no second load of a page that is already loading", v.contains("if (loading == null) this.loadUrl("))
    assertTrue("pre-warmed page answers the live call view", v.contains("webRtcResponder = onResponse"))
  }

  @Test fun prewarm_calledOnRing_notOnOnionAudio() {
    val f = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt")
    assertTrue(f.contains("if (!onionOn() || inv.callType.media != CallMediaType.Audio) prewarmCallWebView()"))
  }

  @Test fun timeline_eventNamesOnly() {
    val t = src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KlCallTime.kt")
    assertTrue(t.contains("const val TAG = \"KLCallTime\""))
    val marks = Regex("KlCallTime\\.(mark|start)\\((\"[^\"]*\"|[^)]*)\\)").findAll(view + src("common/src/commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt")).map { it.groupValues[2] }.toList()
    assertTrue(marks.size >= 8)
    for (m in marks) assertFalse("no contact data in timeline: $m", m.contains("contact") || m.contains("displayName") || m.contains("iceCandidates"))
  }
}

package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.chat.item.*
import chat.simplex.common.views.helpers.*
import kotlinx.datetime.Clock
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
import kotlin.math.abs
import kotlin.math.sin

/**
 * KeyLine 2.2 voice waveform, drawn by the app's own composables (ChatItemView / CIVoiceView, ComposeVoiceView, VoiceWaveform)
 * in the app theme. RENDER, not a device: Robolectric has no audio decoder or microphone, so the peaks below are synthetic
 * and seeded into the in-memory cache. Ava is the phone owner, Sam the contact. Written only when KEYLINE_SCREENSHOT_DIR is set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineVoiceWaveformRender22 {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun speech(n: Int, seed: Float): FloatArray = VoicePeaks.normalize(FloatArray(n) { i ->
    val t = i / (n - 1f)
    val env = sin(Math.PI * t).toFloat()
    val syl = abs(sin(t * 23f + seed)) * (0.45f + 0.55f * abs(sin(t * 5.3f + seed * 2)))
    val pause = if (t in 0.44f..0.50f) 0.15f else 1f
    (VoicePeaks.MIN_LEVEL + 0.92f * env * syl * pause).coerceIn(VoicePeaks.MIN_LEVEL, 1f)
  })

  private fun voiceFile(name: String, seed: Float): CIFile {
    File(getAppFilePath(name)).apply { parentFile?.mkdirs(); writeBytes(ByteArray(64)) }
    val f = CIFile.getSample(fileId = name.hashCode().toLong(), fileName = name, fileSize = 64, filePath = name,
      fileStatus = if (name.startsWith("ava")) CIFileStatus.SndComplete else CIFileStatus.RcvComplete)
    VoiceWaveformCache.putForPreview(f.fileSource!!, speech(VoicePeaks.DECODE_BARS, seed))
    return f
  }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) {
      Column(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
        Text("RENDER · KeyLine 2.2 · Ava's chat with Sam · not a device screenshot", color = MaterialTheme.colors.onBackground, fontSize = 13.sp,
          fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().background(MaterialTheme.appColors.sentMessage).padding(8.dp))
        Text("Sam", color = MaterialTheme.colors.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        content()
      }
    } }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Composable private fun item(chat: Chat, ci: ChatItem) = ChatItemView(
    chatsCtx = ChatModel.ChatsContext(secondaryContextFilter = null), rhId = null, chat = chat, cItem = ci,
    useLinkPreviews = false, linkMode = SimplexLinkMode.DESCRIPTION,
    composeState = remember { mutableStateOf(ComposeState(useLinkPreviews = false)) },
    revealed = remember { mutableStateOf(false) }, highlighted = remember { mutableStateOf(false) },
    hoveredItemId = remember { mutableStateOf(null) }, range = remember { mutableStateOf(null) },
    selectedChatItems = remember { mutableStateOf(null) }, searchIsNotBlank = remember { mutableStateOf(false) },
    selectChatItem = {}, deleteMessage = { _, _ -> }, deleteMessages = {}, archiveReports = { _, _ -> },
    receiveFile = {}, cancelFile = {}, joinGroup = { _, _ -> }, acceptCall = {}, scrollToItem = {},
    scrollToItemId = remember { mutableStateOf(null) }, scrollToQuotedItemFromItem = {},
    acceptFeature = { _, _, _ -> }, openDirectChat = {}, forwardItem = { _, _ -> }, updateContactStats = {},
    updateMemberStats = { _, _ -> }, syncContactConnection = {}, syncMemberConnection = { _, _ -> },
    findModelChat = { null }, findModelMember = { null }, setReaction = { _, _, _, _ -> },
    showItemDetails = { _, _ -> }, reveal = {}, showMemberInfo = { _, _ -> }, showChatInfo = {},
    developerTools = false, showViaProxy = false, showTimestamp = true, preview = true,
    itemSeparation = ItemSeparation(timestamp = true, largeGap = true, null)
  )

  private fun texts(): List<ChatItem> {
    val q = "Can you send a quick voice note?"
    return listOf(ChatItem.getSampleData(1, CIDirection.DirectRcv(), Clock.System.now(), q, CIStatus.RcvRead())
      .let { it.copy(content = CIContent.RcvMsgContent(MsgContent.MCText(q))) })
  }

  /** Chat with Sam: Ava's sent voice note and Sam's reply, idle (waveform always visible, played part none). */
  @Test fun v1_chat_voice_bubbles() {
    val ava = voiceFile("ava_voice_1.m4a", 0.3f)
    val sam = voiceFile("sam_voice_1.m4a", 1.7f)
    val items = texts() + listOf(
      ChatItem.getSampleData(2, CIDirection.DirectSnd(), Clock.System.now(), "", CIStatus.SndSent(SndCIStatusProgress.Complete), file = ava)
        .let { it.copy(content = CIContent.SndMsgContent(MsgContent.MCVoice("", 8))) },
      ChatItem.getSampleData(3, CIDirection.DirectRcv(), Clock.System.now(), "", CIStatus.RcvRead(), file = sam)
        .let { it.copy(content = CIContent.RcvMsgContent(MsgContent.MCVoice("", 12))) },
      ChatItem.getSampleData(4, CIDirection.DirectRcv(), Clock.System.now(), "On my way, see you at six", CIStatus.RcvRead(), file = voiceFile("sam_voice_2.m4a", 2.9f))
        .let { it.copy(content = CIContent.RcvMsgContent(MsgContent.MCVoice("On my way, see you at six", 34))) },
    )
    shot("2.2-voice-01-chat-bubbles-RENDER-not-device") {
      Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { items.forEach { BubblePreview { item(Chat.sampleData, it) } } }
    }
  }

  /** Composer while Ava records: live levels grow from the left; the newest bar is in the error colour (recording). */
  @Test fun v2_recording_live_wave() {
    val path = File(getAppFilePath("rec_tmp.m4a")).apply { parentFile?.mkdirs(); writeBytes(ByteArray(8)) }.absolutePath
    VoiceRecordingLevels.filePath.value = path
    VoiceRecordingLevels.levels.value = speech(80, 0.9f).take(52).map { VoicePeaks.MIN_LEVEL + (it - VoicePeaks.MIN_LEVEL) * 0.9f }
    shot("2.2-voice-02-recording-live-wave-RENDER-not-device") {
      Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 8.dp)) { texts().forEach { BubblePreview { item(Chat.sampleData, it) } } }
        Spacer(Modifier.weight(1f))
        ComposeVoiceView(path, recordedDurationMs = 5_200, finishedRecording = false, cancelEnabled = true, cancelVoice = {})
        Spacer(Modifier.height(72.dp))
      }
    }
  }

  /** The waveform component in its states (what CIVoiceView draws as playback moves), plus the slider fallback. */
  @Test fun v3_playback_states_and_fallback() {
    val peaks = speech(VoicePeaks.DECODE_BARS, 1.7f)
    shot("2.2-voice-03-playback-progress-states-RENDER-not-device") {
      val primary = MaterialTheme.colors.primary
      val bg = MaterialTheme.appColors.receivedMessage
      val unplayed = primary.mixWith(bg, VOICE_WAVE_UNPLAYED_MIX)
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf("Sam · 0:12 · not played" to 0f, "Sam · 0:05 / 0:12 · playing" to 0.42f, "Sam · 0:12 · played" to 1f).forEach { (label, p) ->
          Text(label, color = MaterialTheme.colors.secondary, fontSize = 14.sp)
          Box(Modifier.background(bg, MaterialTheme.shapes.medium).padding(horizontal = 16.dp, vertical = 10.dp)) {
            VoiceWaveform(peaks, p, primary, unplayed, MaterialTheme.colors.onBackground, showPlayhead = p > 0f && p < 1f,
              contentDescription = "", modifier = Modifier.width(168.dp).height(36.dp))
          }
        }
        Text("Fallback when a file cannot be decoded (desktop, broken file): the existing slider", color = MaterialTheme.colors.secondary, fontSize = 14.sp)
        FinishedRecordingSlider(MaterialTheme.appColors.sentMessage, remember { mutableStateOf(5000) }, remember { mutableStateOf(12000) }, "none")
      }
    }
  }
}

package pc.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.home.KeylineTheme
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/**
 * 2.2.41 dark-theme thread UI tests and screenshot capture (written when KL2241_PIC_DIR is set).
 * Uses made-up numbers and names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline241MediaRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun makeSamplePhoto(dir: File): File {
        val bmp = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(24, 58, 74))
        val p = Paint().apply { color = Color.rgb(64, 210, 165); isAntiAlias = true }
        c.drawCircle(360f, 90f, 44f, p)
        p.color = Color.rgb(38, 120, 110)
        c.drawRect(0f, 200f, 480f, 300f, p)
        val f = File(dir, "sample.jpg")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return f
    }

    private fun capture(name: String) {
        val dir = System.getenv("KL2241_PIC_DIR")?.takeIf { it.isNotBlank() } ?: return
        val outDir = File(dir).apply { mkdirs() }
        val view = rule.activity.window.decorView.rootView
        val w = view.width.coerceAtLeast(1); val h = view.height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        view.draw(canvas)
        FileOutputStream(File(outDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    @Test fun thread_renders_picture_voice_voicemail_link_and_failed_message() {
        val tmpDir = Files.createTempDirectory("kl241-shot").toFile()
        val photo = makeSamplePhoto(tmpDir)
        val audio = File(tmpDir, "voice.m4a").apply { writeBytes(Keyline241MediaTest.fakeM4a()) }
        val vmAudio = File(tmpDir, "vm.mp3").apply { writeBytes(Keyline241MediaTest.fakeMp3()) }
        val now = System.currentTimeMillis()
        val thread = "+15550100142"

        val texts = listOf(
            JmpText("m1", thread, false, "Sunset from the trail https://example.org/trail", now - 240_000L, JmpText.State.RECEIVED,
                media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://jmp.chat/media/p1.jpg", mime = "image/jpeg", localPath = photo.absolutePath, sizeBytes = photo.length())),
            JmpText("m2", thread, true, "", now - 180_000L, JmpText.State.DELIVERED,
                media = JmpMedia(JmpMedia.Kind.AUDIO, url = "https://upload.lines.test/v1.m4a", mime = "audio/mp4", localPath = audio.absolutePath, sizeBytes = audio.length(), durationMs = 14_000L)),
            JmpText("m3", thread, false, "", now - 120_000L, JmpText.State.RECEIVED,
                media = JmpMedia(JmpMedia.Kind.VOICEMAIL, url = "https://jmp.chat/media/vm1.mp3", mime = "audio/mpeg", localPath = vmAudio.absolutePath, sizeBytes = vmAudio.length(), durationMs = 22_000L, transcript = "Hi, call me back when you land.")),
            JmpText("m4", thread, false, "", now - 60_000L, JmpText.State.RECEIVED,
                media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://untrusted.example/pic.jpg", mime = "image/jpeg")),
            JmpText("m5", thread, true, "On my way now", now - 10_000L, JmpText.State.FAILED),
        )
        val reasons = mapOf("m5" to JmpSendFail.Reason(JmpSendFail.Kind.UPLOAD_FAILED, "Upload failed. Tap to try again."))

        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides mapOf(thread to "Ann Lee")) {
                    JmpThreadScreen(
                        thread = thread,
                        texts = texts,
                        status = JmpClient.Status.ONLINE,
                        onSend = {},
                        onRetry = {},
                        onBack = {},
                        onCall = {},
                        lineLabel = "(555) 010-0101",
                        failReasons = reasons,
                        onSendImage = { _, _ -> },
                        onSendVoice = { _, _ -> },
                        onLoadMedia = {},
                        onSaveMedia = {},
                        onShareMedia = {},
                        ownDomain = "lines.test",
                    )
                }
            }
        }
        rule.waitForIdle()
        // The picture is decoded off the main thread. Wait until it is on screen so this check
        // always runs after the picture has taken its full height.
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithTag("kl-jmp-img-m1", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-thread-screen").assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-attach-photo").assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-record-voice").assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-fail-reason-m5", useUnmergedTree = true).assertIsDisplayed()
        capture("thread-media-bottom")
    }

    @Test fun thread_top_shows_picture_voice_and_voicemail() {
        val tmpDir = Files.createTempDirectory("kl241-shot2").toFile()
        val photo = makeSamplePhoto(tmpDir)
        val audio = File(tmpDir, "voice.m4a").apply { writeBytes(Keyline241MediaTest.fakeM4a()) }
        val vmAudio = File(tmpDir, "vm.mp3").apply { writeBytes(Keyline241MediaTest.fakeMp3()) }
        val now = System.currentTimeMillis()
        val thread = "+15550100142"

        val texts = listOf(
            JmpText("m1", thread, false, "Check https://example.org/photo", now - 180_000L, JmpText.State.RECEIVED,
                media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://jmp.chat/media/p1.jpg", mime = "image/jpeg", localPath = photo.absolutePath, sizeBytes = photo.length())),
            JmpText("m2", thread, true, "", now - 120_000L, JmpText.State.DELIVERED,
                media = JmpMedia(JmpMedia.Kind.AUDIO, url = "https://upload.lines.test/v1.m4a", mime = "audio/mp4", localPath = audio.absolutePath, sizeBytes = audio.length(), durationMs = 14_000L)),
            JmpText("m3", thread, false, "", now - 60_000L, JmpText.State.RECEIVED,
                media = JmpMedia(JmpMedia.Kind.VOICEMAIL, url = "https://jmp.chat/media/vm1.mp3", mime = "audio/mpeg", localPath = vmAudio.absolutePath, sizeBytes = vmAudio.length(), durationMs = 22_000L, transcript = "Hi, call me back when you land.")),
        )

        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides mapOf(thread to "Ann Lee")) {
                    JmpThreadScreen(
                        thread = thread,
                        texts = texts,
                        status = JmpClient.Status.ONLINE,
                        onSend = {},
                        onRetry = {},
                        onBack = {},
                        onCall = {},
                        lineLabel = "(555) 010-0101",
                        onSendImage = { _, _ -> },
                        onSendVoice = { _, _ -> },
                        onLoadMedia = {},
                        onSaveMedia = {},
                        onShareMedia = {},
                        ownDomain = "lines.test",
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-img-m1", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-audio-m2", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-vm-transcript-m3", useUnmergedTree = true).assertIsDisplayed()
        capture("thread-picture-voice-voicemail")
    }

    private fun showThread(texts: List<JmpText>, reasons: Map<String, JmpSendFail.Reason> = emptyMap(), retried: MutableList<String> = mutableListOf()) {
        val thread = "+15550100142"
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides mapOf(thread to "Ann Lee")) {
                    JmpThreadScreen(
                        thread = thread, texts = texts, status = JmpClient.Status.ONLINE,
                        onSend = {}, onRetry = { retried += it }, onBack = {}, onCall = {},
                        failReasons = reasons,
                        onSendImage = { _, _ -> }, onSendVoice = { _, _ -> }, onLoadMedia = {}, onSaveMedia = {}, onShareMedia = {},
                        ownDomain = "lines.test",
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun caption_shows_once_under_the_picture_and_a_failed_caption_can_be_retried_there() {
        val tmpDir = Files.createTempDirectory("kl241-cap-shot").toFile()
        val photo = makeSamplePhoto(tmpDir)
        val now = System.currentTimeMillis()
        val thread = "+15550100142"
        val pic = JmpText("p1", thread, true, "Sunset today", now - 60_000L, JmpText.State.SENT,
            media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://upload.lines.test/get/p1.jpg", mime = "image/jpeg",
                localPath = photo.absolutePath, sizeBytes = photo.length(), captionSent = true))
        val cap = JmpText("p1:cap", thread, true, "Sunset today", now - 59_000L, JmpText.State.SENT)
        // A copy from another device: the picture carries the link, not the caption, so its caption record is still drawn
        val otherPic = JmpText("p2", thread, true, "https://upload.lines.test/get/p2.jpg", now - 40_000L, JmpText.State.SENT,
            media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://upload.lines.test/get/p2.jpg", mime = "image/jpeg"))
        val otherCap = JmpText("p2:cap", thread, true, "From the tablet", now - 39_000L, JmpText.State.SENT)
        val all = listOf(pic, cap, otherPic, otherCap)

        assertEquals(setOf("p1:cap"), hiddenCaptionIds(all))
        // Thread list preview of the caption record reads as the picture's caption, once
        assertEquals("Sunset today", cap.previewSnippet(all))
        assertEquals("From the tablet", otherCap.previewSnippet(all))
        // Unread counts only received texts, so a caption record never adds one
        assertEquals(0, threadUnread(all, emptyMap(), thread))

        showThread(all)
        rule.onAllNodesWithText("Sunset today", useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithTag("kl-jmp-msg-p1:cap", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-msg-p1", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-jmp-msg-p2:cap", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("From the tablet", useUnmergedTree = true).assertExists()
        // Copy on the picture copies the caption
        rule.onNodeWithTag("kl-jmp-msg-p1").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-msg-copy-p1").performClick()
        rule.waitForIdle()
        val cm = rule.activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        assertEquals("Sunset today", cm.primaryClip!!.getItemAt(0).text.toString())
        capture("thread-caption-once")
    }

    @Test fun failed_caption_shows_on_the_picture_and_tap_retries_the_caption() {
        val tmpDir = Files.createTempDirectory("kl241-capfail-shot").toFile()
        val photo = makeSamplePhoto(tmpDir)
        val now = System.currentTimeMillis()
        val thread = "+15550100142"
        val pic = JmpText("p1", thread, true, "Sunset today", now - 60_000L, JmpText.State.SENT,
            media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://upload.lines.test/get/p1.jpg", mime = "image/jpeg",
                localPath = photo.absolutePath, sizeBytes = photo.length(), captionSent = true))
        val cap = JmpText("p1:cap", thread, true, "Sunset today", now - 59_000L, JmpText.State.FAILED)
        val retried = mutableListOf<String>()
        showThread(listOf(pic, cap), mapOf("p1:cap" to JmpSendFail.Reason(JmpSendFail.Kind.OTHER, "Server couldn't deliver this right now.")), retried)
        rule.onAllNodesWithText("Sunset today", useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithTag("kl-jmp-caption-failed-p1", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-jmp-send-failed", useUnmergedTree = true).assertExists()
        // 2.2.55: a tap on the picture opens it full screen; the failure line under it tries the caption again.
        rule.onNodeWithTag("kl-jmp-caption-failed-p1", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("p1:cap"), retried)
    }
}

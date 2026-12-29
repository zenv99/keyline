package pc.android

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultRegistry
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.identity.SeedWrapper
import java.io.*
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineMyNumberMediaFixTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object PlainWrapper : SeedWrapper {
        override val hardwareBacked = false
        override val strongBox = false
        override fun wrap(plain: ByteArray): ByteArray = plain
        override fun unwrap(blob: ByteArray): ByteArray = blob
    }

    private class FakeTransport(
        var uploadSupported: Boolean = true,
        var maxUploadSize: Long? = 1_000_000L,
        var slotErrorCondition: String? = null,
        var putUrl: String = "https://upload.lines.test/put/abc123",
        var getUrl: String = "https://upload.lines.test/get/abc123.jpg",
        var failNextSend: Boolean = false,
    ) : JmpTransport {
        override var listener: JmpTransport.Listener? = null
        override var connected: Boolean = false
        override val ownJid: String get() = "alice@lines.test/phone"
        val sentTexts = CopyOnWriteArrayList<Triple<String, String, String>>()
        val sentMedia = CopyOnWriteArrayList<List<String>>()
        val iqs = CopyOnWriteArrayList<Pair<String, String>>()

        override fun connect(account: JmpAccount, net: JmpNet) {
            connected = true
            listener?.onConnected(false)
        }
        override fun disconnect() { connected = false }
        override fun send(toJid: String, body: String, id: String) {
            if (!connected || failNextSend) { failNextSend = false; throw java.io.IOException("lost") }
            sentTexts += Triple(toJid, body, id)
            listener?.onAcked(id)
        }
        override fun sendMedia(toJid: String, body: String, oobUrl: String, id: String) {
            if (!connected || failNextSend) { failNextSend = false; throw java.io.IOException("lost") }
            sentMedia += listOf(toJid, body, oobUrl, id)
            listener?.onAcked(id)
        }
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String {
            iqs += toJid to childXml
            return when {
                childXml.contains("disco#items") -> if (uploadSupported) "<query xmlns='http://jabber.org/protocol/disco#items'><item jid='upload.lines.test'/></query>" else "<query xmlns='http://jabber.org/protocol/disco#items'/>"
                childXml.contains("disco#info") && toJid == "upload.lines.test" && uploadSupported -> {
                    val maxField = maxUploadSize?.let { "<x xmlns='jabber:x:data' type='result'><field var='max-file-size'><value>$it</value></field></x>" } ?: ""
                    "<query xmlns='http://jabber.org/protocol/disco#info'><feature var='urn:xmpp:http:upload:0'/>$maxField</query>"
                }
                childXml.contains("disco#info") -> "<query xmlns='http://jabber.org/protocol/disco#info'/>"
                childXml.contains("urn:xmpp:http:upload:0") -> {
                    slotErrorCondition?.let { throw JmpIqException(it, "upload refused") }
                    "<slot xmlns='urn:xmpp:http:upload:0'><put url='$putUrl'><header name='Authorization'>Bearer tok</header><header name='X-Evil'>dropme</header></put><get url='$getUrl'/></slot>"
                }
                else -> ""
            }
        }
        override fun setActive(active: Boolean) {}
        override fun ping(): Boolean = connected
    }

    private inner class Env(suffix: String = "jpg") {
        val dir = Files.createTempDirectory("kl-media-fix").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr = FakeTransport(getUrl = "https://upload.lines.test/get/abc123.$suffix")
        val uploaded = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        val failure = java.util.concurrent.atomic.AtomicBoolean(false)
        val http = object : JmpMediaHttp() {
            override fun upload(slot: JmpHttpUpload.UploadSlot, file: File, contentType: String, net: JmpNet) {
                uploaded += contentType to file.readBytes()
                if (failure.getAndSet(false)) throw java.io.IOException("network dropped")
            }
            override fun downloadFile(url: String, destFile: File, maxBytes: Long, net: JmpNet): Downloaded =
                download(url, destFile, maxBytes, net)
            override fun download(url: String, destFile: File, maxBytes: Long, net: JmpNet): Downloaded {
                destFile.parentFile?.mkdirs()
                destFile.writeBytes(androidVoice())
                return Downloaded(destFile, "audio/mp4", destFile.length())
            }
        }
        val client = JmpClient(tr, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }).apply { mediaHttp = http }
        init { tr.listener = client; tr.connect(vault.account()!!, JmpNet()) }
    }

    private val act get() = rule.activity
    private val thread = "+15550100142"

    @Before fun setup() {
        val authority = act.packageName + ".provider"
        val cls = Class.forName("androidx.core.content.FileProvider$" + "SimplePathStrategy")
        val ctor = cls.getDeclaredConstructor(String::class.java).apply { isAccessible = true }
        val strategy = ctor.newInstance(authority)
        val add = cls.getDeclaredMethod("addRoot", String::class.java, File::class.java).apply { isAccessible = true }
        val dir = File(act.cacheDir, "jmp-camera").apply { mkdirs() }
        add.invoke(strategy, "jmp_camera", dir)
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (cache.get(null) as MutableMap<String, Any>)[authority] = strategy
        dir.listFiles()?.forEach { it.delete() }
        while (shadowOf(act).nextStartedActivityForResult != null) { }
    }

    private fun content(bytes: ByteArray): Uri {
        val uri = Uri.parse("content://test.gallery/" + System.nanoTime())
        shadowOf(act.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return uri
    }

    private fun box(name: String, body: ByteArray): ByteArray =
        java.nio.ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(name.toByteArray(Charsets.US_ASCII)).put(body).array()

    private fun androidVoice(handler: String = "soun"): ByteArray {
        val ftyp = box("ftyp", "isom".toByteArray() + ByteArray(4) + "isom3gp4".toByteArray())
        val hdlr = box("hdlr", ByteArray(8) + handler.toByteArray() + ByteArray(4))
        return ftyp + box("moov", box("trak", box("mdia", hdlr))) + box("mdat", byteArrayOf(1, 2, 3, 4))
    }

    private fun brand(b: ByteArray) = String(b, 8, 4, Charsets.US_ASCII)

    private fun show(e: Env, cameraSent: MutableList<Uri> = mutableListOf()) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides emptyMap<String, String>()) {
                    val texts by e.client.texts.collectAsState()
                    val reasons by e.client.failReasons.collectAsState()
                    JmpThreadScreen(
                        thread = thread, texts = texts, status = JmpClient.Status.ONLINE,
                        onSend = {}, onRetry = { e.client.retry(it) }, onBack = {},
                        failReasons = reasons,
                        onSendImage = { uri, caption -> assertTrue(JmpPhotoSend.send(act, uri, e.client, thread, caption)) },
                        onSendCapturedPhoto = { file, caption ->
                            val uri = JmpCameraFiles.uri(act, file)
                            cameraSent += uri
                            assertTrue(JmpPhotoSend.send(act, uri, e.client, thread, caption, temporary = file))
                        },
                        onSendVoice = { file, dur -> e.client.sendMedia(thread, file, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = dur) },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun gallery_content_uri_is_compressed_uploaded_and_sent() {
        val e = Env()
        val uri = content(Keyline241MediaTest.fakeJpeg())
        assertTrue(JmpPhotoSend.send(act, uri, e.client, thread, "Hello"))
        assertEquals(1, e.uploaded.size)
        assertEquals("image/jpeg", e.uploaded[0].first)
        assertEquals("image/jpeg", JmpMediaPolicy.sniffMime(e.uploaded[0].second))
        assertTrue(e.uploaded[0].second.size <= JmpMediaPolicy.MAX_MMS_IMAGE_BYTES)
        val slot = e.tr.iqs.map { it.second }.first { it.contains("urn:xmpp:http:upload:0") }
        assertTrue(slot.contains("filename='media.jpg'"))
        assertTrue(slot.contains("content-type='image/jpeg'"))
        assertEquals(1, e.tr.sentMedia.size)
        assertEquals(e.tr.getUrl, e.tr.sentMedia[0][2])
        assertEquals("Hello", e.tr.sentTexts.single().second)
    }

    @Test fun gallery_picker_result_reaches_media_send() {
        val e = Env()
        show(e)
        rule.onNodeWithTag("kl-jmp-attach-photo").performClick()
        rule.onNodeWithTag("kl-jmp-gallery-photo").performClick()
        rule.waitForIdle()
        val started = shadowOf(act).nextStartedActivityForResult
        assertNotNull(started)
        val uri = content(Keyline241MediaTest.fakeJpeg())
        rule.runOnUiThread { act.activityResultRegistry.dispatchResultCompat(started.requestCode, Activity.RESULT_OK, Intent().setData(uri)) }
        rule.waitForIdle()
        assertEquals(1, e.tr.sentMedia.size)
        assertEquals(JmpMedia.Kind.IMAGE, e.client.texts.value.single().media?.kind)
    }

    @Test fun unreadable_gallery_photo_fails_without_sending() {
        val e = Env()
        val invalid = content(byteArrayOf(1, 2, 3))
        assertFalse(JmpPhotoSend.send(act, invalid, e.client, thread, ""))
        val denied = Uri.parse("content://test.gallery/denied")
        shadowOf(act.contentResolver).registerInputStreamSupplier(denied) { throw SecurityException("permission lost") }
        assertFalse(JmpPhotoSend.send(act, denied, e.client, thread, ""))
        assertTrue(e.uploaded.isEmpty())
        assertTrue(e.tr.sentMedia.isEmpty())
    }

    @Test fun plus_menu_requests_camera_only_when_take_photo_is_tapped() {
        shadowOf(act.application).denyPermissions(Manifest.permission.CAMERA)
        val e = Env()
        show(e)
        assertNull(shadowOf(act).lastRequestedPermission)
        rule.onNodeWithTag("kl-jmp-attach-photo").performClick()
        rule.onNodeWithText("Take photo").assertIsDisplayed()
        rule.onNodeWithText("Gallery").assertIsDisplayed()
        assertNull(shadowOf(act).lastRequestedPermission)
        rule.onNodeWithText("Take photo").performClick()
        rule.waitForIdle()
        val request = shadowOf(act).lastRequestedPermission
        assertNotNull(request)
        assertEquals(listOf(Manifest.permission.CAMERA), request.requestedPermissions.toList())
        rule.runOnUiThread {
            act.activityResultRegistry.dispatchResult(
                request.requestCode, Activity.RESULT_OK,
                Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAME", arrayOf(Manifest.permission.CAMERA))
                    .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", intArrayOf(PackageManager.PERMISSION_DENIED))
            )
        }
        rule.waitForIdle()
        // The recorded permission dialog is expected; denying it must not open the camera.
        while (true) {
            val next = shadowOf(act).nextStartedActivityForResult ?: break
            assertNotEquals(MediaStore.ACTION_IMAGE_CAPTURE, next.intent.action)
        }
        assertEquals(0, File(act.cacheDir, "jmp-camera").listFiles()!!.size)
        assertTrue(e.tr.sentMedia.isEmpty())
    }

    private fun launchCamera(): Pair<Intent, Uri> {
        rule.onNodeWithTag("kl-jmp-attach-photo").performClick()
        rule.onNodeWithTag("kl-jmp-take-photo").performClick()
        rule.waitForIdle()
        val started = shadowOf(act).nextStartedActivityForResult
        assertNotNull(started)
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, started.intent.action)
        @Suppress("DEPRECATION")
        val uri = started.intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)!!
        assertEquals("content", uri.scheme)
        assertEquals(act.packageName + ".provider", uri.authority)
        lastRequest = started.requestCode
        val file = File(act.cacheDir, "jmp-camera").listFiles()!!.single()
        shadowOf(act.contentResolver).registerInputStreamSupplier(uri) { FileInputStream(file) }
        return started.intent to uri
    }

    private var lastRequest = 0

    private fun ActivityResultRegistry.dispatchResultCompat(code: Int, result: Int, data: Intent?) {
        assertTrue(dispatchResult(code, result, data))
    }

    @Test fun captured_photo_previews_sends_and_deletes_temporary_file() {
        shadowOf(act.application).grantPermissions(Manifest.permission.CAMERA)
        val e = Env()
        val captured = mutableListOf<Uri>()
        show(e, captured)
        val (_, uri) = launchCamera()
        assertNull(shadowOf(act).lastRequestedPermission)
        val file = File(act.cacheDir, "jmp-camera").listFiles()!!.single()
        file.writeBytes(Keyline241MediaTest.fakeJpeg())
        rule.runOnUiThread { assertTrue(act.activityResultRegistry.dispatchResult(lastRequest, Activity.RESULT_OK, null)) }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-camera-preview").assertIsDisplayed()
        assertTrue(e.tr.sentMedia.isEmpty())
        rule.onNodeWithTag("kl-jmp-camera-send").performClick()
        rule.waitForIdle()
        assertEquals(listOf(uri), captured)
        assertEquals("image/jpeg", e.uploaded.single().first)
        assertEquals(1, e.tr.sentMedia.size)
        assertFalse(file.exists())
        assertTrue(File(e.client.texts.value.single().media!!.localPath!!).exists())
    }

    @Test fun cancelled_camera_and_discarded_preview_delete_temporary_files() {
        shadowOf(act.application).grantPermissions(Manifest.permission.CAMERA)
        val e = Env()
        show(e)
        launchCamera()
        rule.runOnUiThread { act.activityResultRegistry.dispatchResult(lastRequest, Activity.RESULT_CANCELED, null) }
        rule.waitForIdle()
        assertEquals(0, File(act.cacheDir, "jmp-camera").listFiles()!!.size)

        launchCamera()
        File(act.cacheDir, "jmp-camera").listFiles()!!.single().writeBytes(Keyline241MediaTest.fakeJpeg())
        rule.runOnUiThread { act.activityResultRegistry.dispatchResult(lastRequest, Activity.RESULT_OK, null) }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-camera-cancel").performClick()
        rule.waitForIdle()
        assertEquals(0, File(act.cacheDir, "jmp-camera").listFiles()!!.size)
        assertTrue(e.tr.sentMedia.isEmpty())
    }

    @Test fun voice_note_uploads_as_audio_m4a_and_sends_as_voice() {
        val e = Env("m4a")
        val original = androidVoice()
        val f = File(e.dir, "voice.m4a").apply { writeBytes(original) }
        val t = e.client.sendMedia(thread, f, "video/mp4", JmpMedia.Kind.AUDIO, durationMs = 2000)!!
        val slot = e.tr.iqs.map { it.second }.first { it.contains("urn:xmpp:http:upload:0") }
        assertTrue(slot, slot.contains("filename='media.m4a'"))
        assertTrue(slot, slot.contains("content-type='audio/mp4'"))
        assertFalse(slot.contains("video/"))
        val (mime, bytes) = e.uploaded.single()
        assertEquals("audio/mp4", mime)
        assertEquals("M4A ", brand(bytes))
        assertEquals(original.size, bytes.size)
        assertArrayEquals(original.copyOfRange(12, original.size), bytes.copyOfRange(12, bytes.size))
        assertEquals(1, e.tr.sentMedia.size)
        val saved = e.client.texts.value.single { it.id == t.id }
        assertEquals(JmpText.State.SENT, saved.state)
        assertEquals(JmpMedia.Kind.AUDIO, saved.media?.kind)
        assertEquals("audio/mp4", saved.media?.mime)
        show(e)
        rule.onNodeWithTag("kl-jmp-audio-" + t.id, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun failed_old_voice_note_is_reuploaded_as_audio_on_retry() {
        val e = Env("m4a")
        val f = File(e.dir, "old-voice.m4a").apply { writeBytes(androidVoice().also { b -> "M4A ".toByteArray().copyInto(b, 8) }) }
        // Simulate a voice note uploaded by 2.2.53 before this fix.
        val t = e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO)!!
        f.writeBytes(androidVoice())
        e.client.onSendErrorFrom(t.id, "not-acceptable", "+15550100142@cheogram.com", "Carrier rejected message")
        assertEquals(JmpText.State.FAILED, e.client.texts.value.single().state)
        e.client.retry(t.id)
        assertEquals(2, e.uploaded.size)
        assertEquals("M4A ", brand(e.uploaded.last().second))
        assertEquals(2, e.tr.sentMedia.size)
        assertEquals(JmpText.State.SENT, e.client.texts.value.single().state)
    }

    @Test fun voice_and_photo_upload_errors_are_visible_and_retryable() {
        for (voice in listOf(false, true)) {
            val e = Env(if (voice) "m4a" else "jpg")
            e.failure.set(true)
            val id = if (voice) {
                val f = File(e.dir, "voice.m4a").apply { writeBytes(androidVoice()) }
                e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO)!!.id
            } else {
                assertTrue(JmpPhotoSend.send(act, content(Keyline241MediaTest.fakeJpeg()), e.client, thread, ""))
                e.client.texts.value.single().id
            }
            assertTrue(e.tr.sentMedia.isEmpty())
            val reason = e.client.failReasons.value[id]
            assertNotNull(reason)
            assertEquals(if (voice) "Voice message not sent. Tap to try again." else "Photo not sent. Tap to try again.", PhoneLinkCopy.blockedText(reason!!))
            e.client.retry(id)
            assertEquals(1, e.tr.sentMedia.size)
            assertNull(e.client.failReasons.value[id])
        }
    }

    @Test fun upload_discovery_recovers_after_temporary_failure() {
        val e = Env()
        e.tr.uploadSupported = false
        val uri = content(Keyline241MediaTest.fakeJpeg())
        assertTrue(JmpPhotoSend.send(act, uri, e.client, thread, ""))
        val t = e.client.texts.value.single()
        assertEquals(JmpText.State.FAILED, t.state)
        assertEquals(JmpSendFail.Kind.UPLOAD_UNSUPPORTED, e.client.failReasons.value[t.id]?.kind)
        e.tr.uploadSupported = true
        e.client.retry(t.id)
        assertEquals(1, e.tr.sentMedia.size)
    }

    @Test fun incoming_audio_only_mp4_is_a_voice_note_but_video_is_not() {
        val e = Env("mp4")
        val dir = e.dir
        val audio = File(dir, "a.mp4").apply { writeBytes(androidVoice()) }
        val video = File(dir, "v.mp4").apply { writeBytes(androidVoice("vide")) }
        assertTrue(JmpAudioFormat.isAudioOnlyMp4(audio))
        assertFalse(JmpAudioFormat.isAudioOnlyMp4(video))
        assertEquals(JmpMedia.Kind.AUDIO, JmpOob.classifyKind("video/mp4", "https://jmp.chat/media/a.m4a"))
        assertEquals(JmpMedia.Kind.FILE, JmpOob.classifyKind("video/mp4", "https://jmp.chat/media/v.mp4"))
        e.client.onMediaMessage("+15550100142@cheogram.com", null, "https://jmp.chat/media/audio.mp4", null, null, "incoming-audio")
        val received = e.client.texts.value.single()
        assertEquals(JmpMedia.Kind.AUDIO, received.media?.kind)
    }
}

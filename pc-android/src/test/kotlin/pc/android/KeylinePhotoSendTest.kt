package pc.android

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.*
import org.junit.Assert.*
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

/**
 * My Number photos (Dec 29, 2026). A photo must leave the phone as a JPEG the JMP gateway can attach,
 * and the bubble must say Sent only after the server acknowledges it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylinePhotoSendTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object PlainWrapper : SeedWrapper {
        override val hardwareBacked = false
        override val strongBox = false
        override fun wrap(plain: ByteArray): ByteArray = plain
        override fun unwrap(blob: ByteArray): ByteArray = blob
    }

    private class FakeTransport(val autoAck: Boolean = true) : JmpTransport {
        override var listener: JmpTransport.Listener? = null
        override var connected: Boolean = false
        override val ownJid: String get() = "alice@lines.test/phone"
        val sentMedia = CopyOnWriteArrayList<List<String>>()
        val slotRequests = CopyOnWriteArrayList<String>()
        override fun connect(account: JmpAccount, net: JmpNet) { connected = true; listener?.onConnected(false) }
        override fun disconnect() { connected = false }
        override fun send(toJid: String, body: String, id: String) { if (autoAck) listener?.onAcked(id) }
        override fun sendMedia(toJid: String, body: String, oobUrl: String, id: String) {
            sentMedia += listOf(toJid, body, oobUrl, id)
            if (autoAck) listener?.onAcked(id)
        }
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String = when {
            childXml.contains("disco#items") -> "<query xmlns='http://jabber.org/protocol/disco#items'><item jid='upload.lines.test'/></query>"
            childXml.contains("disco#info") && toJid == "upload.lines.test" ->
                "<query xmlns='http://jabber.org/protocol/disco#info'><feature var='urn:xmpp:http:upload:0'/></query>"
            childXml.contains("disco#info") -> "<query xmlns='http://jabber.org/protocol/disco#info'/>"
            childXml.contains("urn:xmpp:http:upload:0") -> {
                slotRequests += childXml
                "<slot xmlns='urn:xmpp:http:upload:0'><put url='https://upload.lines.test/put/p1'/><get url='https://upload.lines.test/get/p1.jpg'/></slot>"
            }
            else -> ""
        }
        override fun setActive(active: Boolean) {}
        override fun ping(): Boolean = connected
    }

    private inner class Env(autoAck: Boolean = true) {
        val dir = Files.createTempDirectory("kl-photo").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr = FakeTransport(autoAck)
        val uploaded = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        var uploadFails = false
        val http = object : JmpMediaHttp() {
            override fun upload(slot: JmpHttpUpload.UploadSlot, file: File, contentType: String, net: JmpNet) {
                if (uploadFails) throw java.io.IOException("network dropped")
                uploaded += contentType to file.readBytes()
            }
        }
        val client = JmpClient(tr, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }).apply { mediaHttp = http }
        init { tr.listener = client; tr.connect(vault.account()!!, JmpNet()) }
    }

    private val act get() = rule.activity
    private val thread = "+15550100142"

    private fun picture(w: Int, h: Int, alpha: Boolean = false): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val a = if (alpha && x < w / 4) 0 else 255
            b.setPixel(x, y, Color.argb(a, 40 + x % 180, 60 + y % 160, 120))
        }
        return b
    }

    private fun encode(b: Bitmap, format: Bitmap.CompressFormat, q: Int = 90): ByteArray {
        val out = ByteArrayOutputStream()
        b.compress(format, q, out)
        return out.toByteArray()
    }

    private fun content(bytes: ByteArray): Uri {
        val uri = Uri.parse("content://test.gallery/" + System.nanoTime())
        shadowOf(act.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return uri
    }

    private fun magic(bytes: ByteArray): String? {
        val bin = listOf("/usr/bin/file", "/usr/local/bin/file").firstOrNull { File(it).canExecute() } ?: return null
        val f = File.createTempFile("kl-photo", ".bin")
        f.writeBytes(bytes)
        val p = ProcessBuilder(bin, "--mime-type", "-b", f.absolutePath).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        f.delete()
        return out
    }

    private fun state(e: Env, id: String) = e.client.texts.value.single { it.id == id }.state

    private fun show(e: Env) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides emptyMap<String, String>()) {
                    val texts by e.client.texts.collectAsState()
                    val reasons by e.client.failReasons.collectAsState()
                    JmpThreadScreen(
                        thread = thread, texts = texts, status = JmpClient.Status.ONLINE,
                        onSend = {}, onRetry = { e.client.retry(it) }, onBack = {},
                        failReasons = reasons,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun assertJpegUpload(e: Env) {
        assertEquals(1, e.uploaded.size)
        assertEquals("image/jpeg", e.uploaded[0].first)
        val bytes = e.uploaded[0].second
        assertTrue(bytes.size <= JmpMediaPolicy.MAX_MMS_IMAGE_BYTES)
        assertTrue(bytes.size < 1_000_000)
        assertEquals(0xFF, bytes[0].toInt() and 0xFF)
        assertEquals(0xD8, bytes[1].toInt() and 0xFF)
        val mime = magic(bytes)
        if (mime != null) assertEquals("libmagic must call the photo image/jpeg, got $mime", "image/jpeg", mime)
        // Re-encoding drops EXIF, including GPS.
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("Exif"))
        val slot = e.tr.slotRequests.single()
        assertTrue(slot, slot.contains("filename='media.jpg'"))
        assertTrue(slot, slot.contains("content-type='image/jpeg'"))
        val m = e.tr.sentMedia.single()
        assertEquals("+15550100142@cheogram.com", m[0])
        assertEquals("https://upload.lines.test/get/p1.jpg", m[1])
        assertEquals(m[1], m[2])
    }

    @Test fun gallery_jpeg_is_uploaded_as_jpeg_with_url_in_body_and_oob() {
        val e = Env()
        val src = picture(640, 480)
        val exif = encode(src, Bitmap.CompressFormat.JPEG)
        assertTrue(JmpPhotoSend.send(act, content(exif), e.client, thread, ""))
        assertJpegUpload(e)
    }

    @Test fun gallery_png_with_transparency_is_uploaded_as_jpeg() {
        val e = Env()
        val png = encode(picture(320, 240, alpha = true), Bitmap.CompressFormat.PNG)
        assertTrue(JmpPhotoSend.send(act, content(png), e.client, thread, ""))
        assertJpegUpload(e)
    }

    @Test fun large_gallery_photo_stays_under_the_gateway_limit() {
        val e = Env()
        val big = encode(picture(2400, 1800), Bitmap.CompressFormat.JPEG, 95)
        assertTrue(JmpPhotoSend.send(act, content(big), e.client, thread, ""))
        assertJpegUpload(e)
    }

    @Test fun stored_non_jpeg_photo_is_reencoded_before_upload() {
        val e = Env()
        val png = File(e.dir, "stored.png").apply { writeBytes(encode(picture(200, 160), Bitmap.CompressFormat.PNG)) }
        e.client.sendMedia(thread, png, "image/png", JmpMedia.Kind.IMAGE)
        assertJpegUpload(e)
    }

    @Test fun photo_bubble_says_sending_until_the_server_acks_then_sent() {
        val e = Env(autoAck = false)
        val t = run {
            assertTrue(JmpPhotoSend.send(act, content(encode(picture(120, 90), Bitmap.CompressFormat.JPEG)), e.client, thread, ""))
            e.client.texts.value.single { it.media?.kind == JmpMedia.Kind.IMAGE }
        }
        assertEquals(1, e.tr.sentMedia.size)
        assertEquals(JmpText.State.SENDING, state(e, t.id))
        show(e)
        rule.onNodeWithTag("kl-jmp-status-" + t.id, useUnmergedTree = true).assertTextContains(PhoneLinkCopy.TEXT_SENDING)
        rule.onNodeWithText(PhoneLinkCopy.TEXT_SENT, substring = true, useUnmergedTree = true).assertDoesNotExist()
        e.client.onAcked(t.id)
        assertEquals(JmpText.State.SENT, state(e, t.id))
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-status-" + t.id, useUnmergedTree = true).assertTextContains(PhoneLinkCopy.TEXT_SENT, substring = true)
    }

    @Test fun failed_photo_upload_shows_retry_line_not_sent() {
        val e = Env(autoAck = false)
        e.uploadFails = true
        assertTrue(JmpPhotoSend.send(act, content(encode(picture(120, 90), Bitmap.CompressFormat.JPEG)), e.client, thread, ""))
        val t = e.client.texts.value.single { it.media?.kind == JmpMedia.Kind.IMAGE }
        assertTrue(e.tr.sentMedia.isEmpty())
        assertNotEquals(JmpText.State.SENT, state(e, t.id))
        assertEquals("Photo not sent. Tap to try again.", PhoneLinkCopy.blockedText(e.client.failReasons.value[t.id]!!))
        show(e)
        rule.onAllNodesWithText("Photo not sent. Tap to try again.", substring = true, useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onNodeWithText(PhoneLinkCopy.TEXT_SENT, substring = true, useUnmergedTree = true).assertDoesNotExist()
        e.uploadFails = false
        e.client.retry(t.id)
        assertEquals(1, e.tr.sentMedia.size)
        assertEquals(JmpText.State.SENDING, state(e, t.id))
        e.client.onAcked(t.id)
        assertEquals(JmpText.State.SENT, state(e, t.id))
    }

    private fun sourceFile(path: String): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        return File(root, path).readText()
    }

    @Test fun photo_send_is_not_tied_to_the_screen_scope() {
        val src = sourceFile("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertTrue(src.contains("JmpPhotoSend.sendInBackground(ctx, uri, jmp, thread, caption)"))
        assertFalse(src.contains("JmpPhotoSend.send(ctx, uri, jmp, thread, caption)"))
    }

    /** Robolectric has no HEIC decoder and no ImageDecoder, so check the fallback is wired in source. */
    @Test fun unreadable_gallery_photo_falls_back_to_image_decoder() {
        val src = sourceFile("pc-android/src/phonelink/kotlin/pc/android/phonelink/jmp/JmpMedia.kt")
        val prep = src.substring(src.indexOf("fun prepareFromUri("), src.indexOf("fun compressStripped("))
        assertEquals("both BitmapFactory failure paths must try ImageDecoder", 2, Regex("decodeWithImageDecoder\\(context, uri, maxDim\\)").findAll(prep).count())
        assertTrue(src.contains("ImageDecoder.createSource(context.contentResolver, uri)"))
    }

    @Test fun background_photo_send_queues_the_photo() {
        val e = Env()
        // Called by reflection so this test also compiles against the old code, where the method does not exist.
        val bg = JmpPhotoSend::class.java.methods.firstOrNull { it.name == "sendInBackground" }
        assertNotNull("photo send must run outside the screen scope (sendInBackground missing)", bg)
        bg!!.invoke(JmpPhotoSend, act, content(encode(picture(200, 150), Bitmap.CompressFormat.JPEG)), e.client, thread, "", null)
        val deadline = System.currentTimeMillis() + 10_000
        while (e.tr.sentMedia.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertJpegUpload(e)
    }

    private fun assertTransparentAreasAreWhite(bytes: ByteArray) {
        val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)!!
        try {
            val clear = b.getPixel(b.width / 6, b.height / 2)
            val partial = b.getPixel(b.width / 2, b.height / 2)
            val solid = b.getPixel(b.width * 5 / 6, b.height / 2)
            assertTrue("transparent area must be white: " + Integer.toHexString(clear),
                Color.red(clear) > 240 && Color.green(clear) > 240 && Color.blue(clear) > 240)
            assertTrue("half-transparent black must become light gray: " + Integer.toHexString(partial),
                Color.red(partial) in 112..143 && Color.green(partial) in 112..143 && Color.blue(partial) in 112..143)
            assertTrue("opaque red must stay red: " + Integer.toHexString(solid),
                Color.red(solid) > 235 && Color.green(solid) < 20 && Color.blue(solid) < 20)
        } finally {
            b.recycle()
        }
    }

    @Test fun transparent_gallery_and_stored_images_are_sent_on_white() {
        val b = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        for (y in 0 until b.height) for (x in 0 until b.width) {
            b.setPixel(x, y, if (x < b.width / 3) Color.TRANSPARENT
                else if (x < b.width * 2 / 3) Color.argb(128, 0, 0, 0)
                else Color.RED)
        }
        for (format in listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP_LOSSLESS)) {
            val bytes = encode(b, format, 100)
            val gallery = Env()
            assertTrue(JmpPhotoSend.send(act, content(bytes), gallery.client, thread, ""))
            assertJpegUpload(gallery)
            assertTransparentAreasAreWhite(gallery.uploaded.single().second)

            val stored = Env()
            val f = File(stored.dir, "stored.img").apply { writeBytes(bytes) }
            stored.client.sendMedia(thread, f, if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/webp", JmpMedia.Kind.IMAGE)
            assertJpegUpload(stored)
            assertTransparentAreasAreWhite(stored.uploaded.single().second)
        }
        b.recycle()
    }
}

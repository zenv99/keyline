package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.identity.SeedWrapper
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

/**
 * My Number voice notes (Dec 29, 2026): a voice note must leave the phone in a form the Cheogram/JMP gateway
 * labels as audio with a file extension, and the bubble must show the true send state.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineVoiceNoteSendTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object PlainWrapper : SeedWrapper {
        override val hardwareBacked = false
        override val strongBox = false
        override fun wrap(plain: ByteArray): ByteArray = plain
        override fun unwrap(blob: ByteArray): ByteArray = blob
    }

    /** [autoAck] false models stream management: the server ack arrives later, when the test says so. */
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
                "<slot xmlns='urn:xmpp:http:upload:0'><put url='https://upload.lines.test/put/v1'/><get url='https://upload.lines.test/get/v1.m4a'/></slot>"
            }
            else -> ""
        }
        override fun setActive(active: Boolean) {}
        override fun ping(): Boolean = connected
    }

    private inner class Env(autoAck: Boolean = true) {
        val dir = Files.createTempDirectory("kl-voice").toFile()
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

    private val thread = "+15550100142"

    private fun box(type: String, body: ByteArray): ByteArray {
        val size = body.size + 8
        return byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()) + type.toByteArray() + body
    }

    private fun androidVoice(brand: String = "isom"): ByteArray {
        val ftyp = box("ftyp", brand.toByteArray() + ByteArray(4) + "isom3gp4".toByteArray())
        val hdlr = box("hdlr", ByteArray(8) + "soun".toByteArray() + ByteArray(4))
        return ftyp + box("moov", box("trak", box("mdia", hdlr))) + box("mdat", byteArrayOf(1, 2, 3, 4))
    }

    private fun brand(b: ByteArray) = String(b, 8, 4, Charsets.US_ASCII)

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
                        onSendVoice = { file, dur -> e.client.sendMedia(thread, file, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = dur) },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun magic(f: File): String? {
        val bin = listOf("/usr/bin/file", "/usr/local/bin/file").firstOrNull { File(it).canExecute() } ?: return null
        val p = ProcessBuilder(bin, "--mime-type", "-b", f.absolutePath).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        return out
    }

    private fun ffmpeg(vararg args: String): Boolean = runCatching {
        val p = ProcessBuilder(listOf("ffmpeg", "-loglevel", "error", "-y") + args).redirectErrorStream(true).start()
        p.inputStream.readBytes(); p.waitFor() == 0
    }.getOrDefault(false)

    /**
     * Cheogram (Main.hs, mimeToExtMap) adds ".<ext>" to the cached link only when libmagic's MIME type is in
     * Network.Mime's map. These are the audio types that map has (mime-types 0.1.2.x), plus the explicit audio/AMR.
     */
    private val cheogramKnownAudio = setOf("audio/mp4", "audio/mpeg", "audio/ogg", "audio/x-wav", "audio/amr", "audio/AMR")

    @Test fun real_android_recording_gets_the_2_2_54_m4a_brand_and_stays_playable() {
        val dir = Files.createTempDirectory("kl-voice-real").toFile()
        val f = File(dir, "voice.m4a")
        assumeTrue("ffmpeg missing", ffmpeg("-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-ac", "1", "-ar", "22050",
            "-c:a", "aac", "-b:a", "32k", "-f", "mp4", f.absolutePath))
        assumeTrue("file missing", magic(f) != null)
        assertEquals("Android MPEG-4 recordings start as isom", "isom", brand(f.readBytes()))
        assertEquals("video/mp4", magic(f))
        val before = f.readBytes()
        assertTrue(JmpAudioFormat.markAsAudio(f))
        val after = f.readBytes()
        assertEquals(before.size, after.size)
        assertArrayEquals(before.copyOfRange(12, before.size), after.copyOfRange(12, after.size))
        assertEquals("2.2.55 keeps the 2.2.54 voice brand", "M4A ", brand(after))
        // Recorded only: Zen's live test showed 2.2.54 voice notes (M4A brand) arrive.
        println("libmagic type for the M4A-brand voice note: " + magic(f))
        // Still a valid, decodable audio file.
        val probe = ProcessBuilder("ffprobe", "-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", f.absolutePath).start()
        val kinds = probe.inputStream.bufferedReader().readText().trim()
        assertEquals(0, probe.waitFor())
        assertEquals("audio", kinds)
        assertTrue(ffmpeg("-i", f.absolutePath, "-f", "null", "-"))
    }

    @Test fun m4a_brand_from_2_2_54_stays_m4a_and_is_reuploaded_on_retry() {
        val e = Env()
        val f = File(e.dir, "voice_2254.m4a").apply { writeBytes(androidVoice("M4A ")) }
        // A note recorded by 2.2.54 and already uploaded (url saved) before it failed.
        val t = e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = 2000)!!
        assertEquals("M4A ", brand(e.uploaded.single().second))
        f.writeBytes(androidVoice("M4A "))
        e.client.onSendErrorFrom(t.id, "not-acceptable", "+15550100142@cheogram.com", "Carrier rejected message")
        assertEquals(JmpText.State.FAILED, state(e, t.id))
        e.client.retry(t.id)
        assertEquals(2, e.uploaded.size)
        assertEquals("M4A ", brand(e.uploaded.last().second))
        assertEquals(2, e.tr.sentMedia.size)
    }

    @Test fun voice_upload_asks_for_m4a_slot_and_sends_oob_with_url_as_body() {
        val e = Env()
        val f = File(e.dir, "voice.m4a").apply { writeBytes(androidVoice()) }
        e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = 2000)
        val slot = e.tr.slotRequests.single()
        assertTrue(slot, slot.contains("filename='media.m4a'"))
        assertTrue(slot, slot.contains("content-type='audio/mp4'"))
        assertEquals("audio/mp4", e.uploaded.single().first)
        val m = e.tr.sentMedia.single()
        assertEquals("+15550100142@cheogram.com", m[0])
        assertEquals("https://upload.lines.test/get/v1.m4a", m[1])   // body is the URL (XEP-0066 style JMP expects)
        assertEquals(m[1], m[2])                                     // jabber:x:oob url
    }

    @Test fun bubble_says_sending_until_the_server_acks_then_sent() {
        val e = Env(autoAck = false)
        val f = File(e.dir, "voice.m4a").apply { writeBytes(androidVoice()) }
        val t = e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = 2000)!!
        assertEquals(1, e.tr.sentMedia.size)
        assertEquals(JmpText.State.SENDING, state(e, t.id))
        show(e)
        rule.onNodeWithTag("kl-jmp-status-" + t.id, useUnmergedTree = true).assertTextContains(PhoneLinkCopy.TEXT_SENDING)
        rule.onNodeWithText(PhoneLinkCopy.TEXT_SENT, substring = true, useUnmergedTree = true).assertDoesNotExist()
        e.client.onAcked(t.id)
        assertEquals(JmpText.State.SENT, state(e, t.id))
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-status-" + t.id, useUnmergedTree = true).assertTextContains(PhoneLinkCopy.TEXT_SENT, substring = true)
        e.client.onDeliveryReceipt("+15550100142@cheogram.com", t.id)
        assertEquals(JmpText.State.DELIVERED, state(e, t.id))
    }

    @Test fun failed_voice_upload_shows_failed_with_retry_not_sending_or_sent() {
        val e = Env(autoAck = false)
        e.uploadFails = true
        val f = File(e.dir, "voice.m4a").apply { writeBytes(androidVoice()) }
        val t = e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = 2000)!!
        assertTrue(e.tr.sentMedia.isEmpty())
        // Stays queued (retried on the next sign-in), but never shows Sent: the failure line replaces the status.
        assertNotEquals(JmpText.State.SENT, state(e, t.id))
        assertNotEquals(JmpText.State.DELIVERED, state(e, t.id))
        assertEquals("Voice note didn't send. Tap to retry.", PhoneLinkCopy.blockedText(e.client.failReasons.value[t.id]!!))
        show(e)
        rule.onAllNodesWithText("Voice note didn't send. Tap to retry.", substring = true, useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onNodeWithText(PhoneLinkCopy.TEXT_SENT, substring = true, useUnmergedTree = true).assertDoesNotExist()
        e.uploadFails = false
        e.client.retry(t.id)
        assertEquals(1, e.tr.sentMedia.size)
        assertEquals(JmpText.State.SENDING, state(e, t.id))
        e.client.onAcked(t.id)
        assertEquals(JmpText.State.SENT, state(e, t.id))
    }

    @Test fun oversized_voice_note_fails_before_upload() {
        val e = Env()
        val f = File(e.dir, "long.m4a").apply { writeBytes(androidVoice() + ByteArray(JmpMediaPolicy.MAX_MMS_AUDIO_BYTES)) }
        val t = e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = 120_000)!!
        assertTrue(e.uploaded.isEmpty())
        assertTrue(e.tr.sentMedia.isEmpty())
        assertEquals(JmpText.State.FAILED, state(e, t.id))
        assertEquals(JmpSendFail.Kind.MEDIA_TOO_LARGE, e.client.failReasons.value[t.id]?.kind)
    }

    @Test fun send_stages_are_written_to_the_delivery_log_without_numbers_or_links() {
        val lines = CopyOnWriteArrayList<String>()
        val old = JmpConnect.log
        JmpConnect.log = { lines += it }
        try {
            val e = Env()
            val f = File(e.dir, "voice.m4a").apply { writeBytes(androidVoice()) }
            e.client.sendMedia(thread, f, "audio/mp4", JmpMedia.Kind.AUDIO)
            e.uploadFails = true
            val g = File(e.dir, "voice2.m4a").apply { writeBytes(androidVoice()) }
            e.client.sendMedia(thread, g, "audio/mp4", JmpMedia.Kind.AUDIO)
        } finally { JmpConnect.log = old }
        val media = lines.filter { it.startsWith("jmp_media") }
        assertTrue(media.toString(), media.any { "stage=slot ok" in it })
        assertTrue(media.toString(), media.any { "stage=upload ok" in it })
        assertTrue(media.toString(), media.any { "stage=message handed_to_server" in it })
        assertTrue(media.toString(), media.any { "stage=server_ack" in it })
        assertTrue(media.toString(), media.any { "failed no_answer" in it })
        assertTrue(media.toString(), media.none { "1555" in it || "http" in it || "voice" in it && ".m4a" in it })
    }
}

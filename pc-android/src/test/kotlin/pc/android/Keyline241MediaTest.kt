package pc.android

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*
import pc.identity.SeedWrapper
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline241MediaTest {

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

    private class FakeMediaHttp(
        var failUploadCode: Int? = null,
        var failUploadIo: Boolean = false,
        var downloadBytes: ByteArray = fakeJpeg(),
        var downloadMime: String = "image/jpeg",
    ) : JmpMediaHttp() {
        val uploads = CopyOnWriteArrayList<Pair<JmpHttpUpload.UploadSlot, String>>()
        val downloads = CopyOnWriteArrayList<String>()
        override fun upload(slot: JmpHttpUpload.UploadSlot, file: File, contentType: String, net: JmpNet) {
            uploads += slot to contentType
            if (failUploadIo) { failUploadIo = false; throw java.io.IOException("network dropped") }
            failUploadCode?.let { throw HttpStatusException(it, "HTTP $it") }
        }
        override fun downloadFile(url: String, destFile: File, maxBytes: Long, net: JmpNet): Downloaded =
            download(url, destFile, maxBytes, net)
        override fun download(url: String, destFile: File, maxBytes: Long, net: JmpNet): Downloaded {
            downloads += url
            destFile.parentFile?.mkdirs()
            destFile.writeBytes(downloadBytes)
            return Downloaded(destFile, downloadMime, downloadBytes.size.toLong())
        }
    }

    companion object {
        fun fakeJpeg(): ByteArray {
            val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.rgb(30, 140, 110))
            val out = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.JPEG, 85, out)
            b.recycle()
            return out.toByteArray()
        }
        fun fakeM4a(): ByteArray = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte(), 0, 0, 0, 0)
        fun fakeMp3(): ByteArray = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    @Test fun upgrade_from_2240_T1_vault_preserves_all_texts_and_adds_T2_media() {
        val dir = Files.createTempDirectory("kl241-upg").toFile()
        // Files exactly as 2.2.40 (13570c55) writes them: same names, same line formats, wrapped the same way.
        // jmp-account.v1 = "JA1|b64(jid)|b64(password)"; jmp-texts.v1 = "T1|b64(id)|b64(thread)|o/i|b64(body)|atMs|STATE";
        // jmp-lines.v1 = "L1|b64(id)|b64(jid)|b64(password)|b64(number)|b64(label)".
        File(dir, "jmp-account.v1").writeBytes(PlainWrapper.wrap(("JA1|" + b64("alice@lines.test") + "|" + b64("secret-pass")).toByteArray(Charsets.US_ASCII)))
        val t1Data = listOf(
            listOf("T1", b64("id-1"), b64("+15550100142"), "i", b64("Hi from 2.2.40"), "1700000001000", "RECEIVED").joinToString("|"),
            listOf("T1", b64("id-2"), b64("+15550100142"), "o", b64("Reply from 2.2.40"), "1700000002000", "SENT").joinToString("|"),
            listOf("T1", b64("id-3"), b64("+15550100142"), "o", b64("Failed before"), "1700000003000", "FAILED").joinToString("|"),
            listOf("T1", b64("id-6"), b64("+15550100142"), "o", b64("Still sending"), "1700000003500", "SENDING").joinToString("|"),
        ).joinToString("\n")
        File(dir, "jmp-texts.v1").writeBytes(PlainWrapper.wrap(t1Data.toByteArray(Charsets.US_ASCII)))
        val l1 = listOf("L1", b64("primary"), b64("alice@lines.test"), b64("secret-pass"), b64("+15550107777"), b64("")).joinToString("|")
        File(dir, "jmp-lines.v1").writeBytes(PlainWrapper.wrap(l1.toByteArray(Charsets.US_ASCII)))
        assertEquals("jmp-texts.v1", JmpVault.TEXTS)
        assertEquals("jmp-account.v1", JmpVault.ACCOUNT)

        val vault = JmpVault(dir, PlainWrapper)
        val loaded = vault.texts()
        assertEquals(4, loaded.size)
        assertEquals(listOf("Hi from 2.2.40", "Reply from 2.2.40", "Failed before", "Still sending"), loaded.map { it.body })
        assertEquals(listOf(JmpText.State.RECEIVED, JmpText.State.SENT, JmpText.State.FAILED, JmpText.State.SENDING), loaded.map { it.state })
        assertEquals(listOf(false, true, true, true), loaded.map { it.out })
        assertTrue(loaded.all { it.media == null && it.thread == "+15550100142" })
        assertEquals("alice@lines.test", vault.account()?.bareJid)
        // The phone number saved by 2.2.40 survives
        val lines = JmpMultiVault(dir, PlainWrapper).lines()
        assertEquals(1, lines.size)
        assertEquals("+15550107777", lines[0].number)
        assertEquals("alice@lines.test", lines[0].account.bareJid)

        // A client opened on the 2.2.40 files shows the same texts
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = JmpClient(FakeTransport(), vault, scope, Dispatchers.Unconfined, { true })
        assertEquals(4, client.texts.value.size)

        // Save mixed T1 + T2 (with media, DELIVERED, and groupSender) and reload
        val vm = JmpText("id-4", "+15550100142", false, "", 1700000004000L, JmpText.State.RECEIVED,
            media = JmpMedia(JmpMedia.Kind.VOICEMAIL, url = "https://jmp.chat/media/vm1", mime = "audio/mpeg", transcript = "Call me back"))
        val deliv = loaded[1].copy(state = JmpText.State.DELIVERED)
        val grp = JmpText("id-5", JmpGroupThread.forRoom("r1@group.cheogram.com"), false, "Hello all", 1700000005000L, JmpText.State.RECEIVED, groupSender = "+1 555-010-0142")
        vault.saveTexts(listOf(loaded[0], deliv, loaded[2], loaded[3], vm, grp))

        val reloaded = JmpVault(dir, PlainWrapper).texts()
        assertEquals(6, reloaded.size)
        assertEquals("Hi from 2.2.40", reloaded[0].body)
        assertEquals(JmpText.State.DELIVERED, reloaded[1].state)
        assertEquals(JmpMedia.Kind.VOICEMAIL, reloaded[4].media?.kind)
        assertEquals("Call me back", reloaded[4].media?.transcript)
        assertEquals("+1 555-010-0142", reloaded[5].groupSender)
        // Plain texts are still written as T1 lines; the number is untouched
        val saved = String(PlainWrapper.unwrap(File(dir, "jmp-texts.v1").readBytes()), Charsets.US_ASCII).lines()
        assertTrue(saved[0].startsWith("T1|"))
        assertTrue(saved[2].startsWith("T1|"))
        assertTrue(saved[4].startsWith("T2|"))
        assertEquals("+15550107777", JmpMultiVault(dir, PlainWrapper).lines()[0].number)
    }

    @Test fun picture_send_upload_caption_and_delivery_receipt() = runBlocking {
        val dir = Files.createTempDirectory("kl241-pic").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr = FakeTransport()
        val http = FakeMediaHttp()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = JmpClient(tr, vault, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = http }
        tr.listener = client
        tr.connect(vault.account()!!, JmpNet())

        val imgFile = File(dir, "photo.jpg").apply { writeBytes(fakeJpeg()) }
        val queued = client.sendMedia("+15550100142", imgFile, "image/jpeg", JmpMedia.Kind.IMAGE, caption = "Look at this")
        assertNotNull(queued)
        // Safe header kept, disallowed header stripped
        assertEquals(1, http.uploads.size)
        assertEquals(mapOf("Authorization" to "Bearer tok"), http.uploads[0].first.headers)
        // OOB stanza body == URL, plus follow-up caption text
        assertEquals(1, tr.sentMedia.size)
        assertEquals("https://upload.lines.test/get/abc123.jpg", tr.sentMedia[0][1])
        assertEquals("https://upload.lines.test/get/abc123.jpg", tr.sentMedia[0][2])
        assertEquals(1, tr.sentTexts.size)
        assertEquals("Look at this", tr.sentTexts[0].second)
        assertEquals(JmpText.State.SENT, client.texts.value.first { it.id == queued!!.id }.state)

        // XEP-0184 delivery receipt moves SENT -> DELIVERED
        client.onDeliveryReceipt("+15550100142@cheogram.com", queued!!.id)
        assertEquals(JmpText.State.DELIVERED, client.texts.value.first { it.id == queued.id }.state)
    }

    @Test fun caption_dedup_allows_same_caption_twice_and_after_typed_text_but_never_duplicates_on_restart() = runBlocking {
        val dir = Files.createTempDirectory("kl241-cap").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr = FakeTransport()
        val http = FakeMediaHttp()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = JmpClient(tr, vault, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = http }
        tr.listener = client
        client.start()
        delay(20)

        val imgFile = File(dir, "p.jpg").apply { writeBytes(fakeJpeg()) }

        // 1. Typed text then a picture with the exact same caption sends BOTH
        client.send("+15550100142", "Same words")
        client.sendMedia("+15550100142", imgFile, "image/jpeg", JmpMedia.Kind.IMAGE, caption = "Same words")
        assertEquals(2, tr.sentTexts.count { it.second == "Same words" })

        // 2. A second picture with the exact same caption ALSO sends its caption
        client.sendMedia("+15550100142", imgFile, "image/jpeg", JmpMedia.Kind.IMAGE, caption = "Same words")
        assertEquals(3, tr.sentTexts.count { it.second == "Same words" })

        // 3. Restart mid-send (network dropped during upload) sends the caption ONCE when resumed
        http.failUploadIo = true
        val pending = client.sendMedia("+15550100142", imgFile, "image/jpeg", JmpMedia.Kind.IMAGE, caption = "After restart")!!
        assertEquals(JmpText.State.SENDING, client.texts.value.first { it.id == pending.id }.state)
        assertEquals(0, tr.sentTexts.count { it.second == "After restart" })

        val tr2 = FakeTransport()
        val http2 = FakeMediaHttp()
        val client2 = JmpClient(tr2, vault, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = http2 }
        tr2.listener = client2
        client2.start()
        delay(20)
        assertEquals(1, tr2.sentTexts.count { it.second == "After restart" })
        // Retrying or re-flushing after restart does NOT send the caption a second time
        assertTrue(client2.texts.value.first { it.id == pending.id }.media?.captionSent == true)

        // 4. Restart after the media was sent and acknowledged, before its caption was queued: the caption goes once
        val dir4 = Files.createTempDirectory("kl241-cap4").toFile()
        val vault4 = JmpVault(dir4, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val img4 = File(dir4, "p.jpg").apply { writeBytes(fakeJpeg()) }
        val mediaId = "m-sent-no-caption"
        vault4.saveTexts(listOf(JmpText(mediaId, "+15550100142", true, "Late caption", 1700000010000L, JmpText.State.SENT,
            media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://upload.lines.test/get/abc123.jpg", mime = "image/jpeg",
                localPath = img4.absolutePath, sizeBytes = img4.length(), captionSent = false))))
        val tr4 = FakeTransport()
        val client4 = JmpClient(tr4, vault4, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = FakeMediaHttp() }
        tr4.listener = client4
        client4.start()
        delay(20)
        assertEquals(1, tr4.sentTexts.count { it.second == "Late caption" })
        assertEquals(0, tr4.sentMedia.size)   // the media itself is not sent again
        // Another restart does not send it again
        val tr5 = FakeTransport()
        val client5 = JmpClient(tr5, vault4, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = FakeMediaHttp() }
        tr5.listener = client5
        client5.start()
        delay(20)
        assertEquals(0, tr5.sentTexts.count { it.second == "Late caption" })
        assertEquals(1, client5.texts.value.count { it.id == mediaId + ":cap" })
    }

    @Test fun audio_send_and_incoming_trusted_vs_untrusted_media() = runBlocking {
        val dir = Files.createTempDirectory("kl241-aud").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr = FakeTransport(getUrl = "https://upload.lines.test/get/v1.m4a")
        val http = FakeMediaHttp(downloadBytes = fakeM4a(), downloadMime = "audio/mp4")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = JmpClient(tr, vault, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = http }
        tr.listener = client
        tr.connect(vault.account()!!, JmpNet())

        val audioFile = File(dir, "voice.m4a").apply { writeBytes(fakeM4a()) }
        val sent = client.sendMedia("+15550100142", audioFile, "audio/mp4", JmpMedia.Kind.AUDIO, durationMs = 4200L)
        assertNotNull(sent)
        assertEquals(JmpText.State.SENT, client.texts.value.first { it.id == sent!!.id }.state)

        // Incoming audio from trusted host (jmp.chat) auto-downloads
        client.onMediaMessage("+15550100142@cheogram.com", null, "https://jmp.chat/media/a1.m4a", null, null, "in-a1")
        val inTrusted = client.texts.value.first { it.id == "in-a1" }
        assertTrue(inTrusted.media?.hasLocalFile == true)
        assertEquals(JmpMedia.Kind.AUDIO, inTrusted.media?.kind)

        // Incoming picture from untrusted host MUST NOT auto-download
        http.downloadBytes = fakeJpeg(); http.downloadMime = "image/jpeg"
        client.onMediaMessage("+15550100142@cheogram.com", "https://untrusted.example/pic.jpg", "https://untrusted.example/pic.jpg", null, null, "in-u1")
        val inUntrusted = client.texts.value.first { it.id == "in-u1" }
        assertFalse(inUntrusted.media?.hasLocalFile == true)
        assertEquals("", inUntrusted.body)   // URL stripped from body

        // Explicit tap-to-load downloads it
        assertTrue(client.downloadMediaSync("in-u1", allowUntrusted = true))
        assertTrue(client.texts.value.first { it.id == "in-u1" }.media?.hasLocalFile == true)
    }

    @Test fun voicemail_audio_pairs_with_transcript_stanza() = runBlocking {
        val dir = Files.createTempDirectory("kl241-vm").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr = FakeTransport()
        val http = FakeMediaHttp(downloadBytes = fakeMp3(), downloadMime = "audio/mpeg")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = JmpClient(tr, vault, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = http }

        // Confirmed sgx-jmp/web.rb format: body is null, subject is "New Voicemail"
        client.onMediaMessage("+15550100142@cheogram.com", null, "https://jmp.chat/media/vm99", null, "New Voicemail", "vm-1")
        val vm = client.texts.value.first { it.id == "vm-1" }
        assertEquals(JmpMedia.Kind.VOICEMAIL, vm.media?.kind)
        assertTrue(vm.media?.hasLocalFile == true)
        assertNull(vm.media?.transcript)

        // Follow-up transcript stanza pairs into the same bubble
        client.onMediaMessage("+15550100142@cheogram.com", "Hey, call me back around three.", null, null, "Voicemail Transcription", "vm-1-t")
        assertEquals(1, client.texts.value.size)
        assertEquals("Hey, call me back around three.", client.texts.value[0].media?.transcript)
    }

    @Test fun upload_refused_too_large_unsupported_and_server_errors_reach_failReasons() = runBlocking {
        val dir = Files.createTempDirectory("kl241-err").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        // 1. Upload unsupported
        val trNoUp = FakeTransport(uploadSupported = false)
        val c1 = JmpClient(trNoUp, vault, scope, Dispatchers.Unconfined, { true })
        trNoUp.listener = c1; trNoUp.connect(vault.account()!!, JmpNet())
        val small = File(dir, "s.jpg").apply { writeBytes(fakeJpeg()) }
        val t1 = c1.sendMedia("+15550100142", small, "image/jpeg", JmpMedia.Kind.IMAGE)!!
        assertEquals(JmpText.State.FAILED, c1.texts.value.first { it.id == t1.id }.state)
        assertEquals(JmpSendFail.Kind.UPLOAD_UNSUPPORTED, c1.failReasons.value[t1.id]?.kind)

        // 2. File too large (> 550 KB)
        val trOk = FakeTransport()
        val c2 = JmpClient(trOk, JmpVault(Files.createTempDirectory("kl241-err2").toFile(), PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }, scope, Dispatchers.Unconfined, { true })
        trOk.listener = c2; trOk.connect(vault.account()!!, JmpNet())
        val big = File(dir, "big.jpg").apply { writeBytes(ByteArray(600 * 1024) { 1 }) }
        val t2 = c2.sendMedia("+15550100142", big, "image/jpeg", JmpMedia.Kind.IMAGE)!!
        assertEquals(JmpText.State.FAILED, c2.texts.value.first { it.id == t2.id }.state)
        assertEquals(JmpSendFail.Kind.MEDIA_TOO_LARGE, c2.failReasons.value[t2.id]?.kind)

        // 3. Upload HTTP 403 refused
        val http403 = FakeMediaHttp(failUploadCode = 403)
        c2.mediaHttp = http403
        val t3 = c2.sendMedia("+15550100142", small, "image/jpeg", JmpMedia.Kind.IMAGE)!!
        assertEquals(JmpText.State.FAILED, c2.texts.value.first { it.id == t3.id }.state)
        assertEquals(JmpSendFail.Kind.UPLOAD_FAILED, c2.failReasons.value[t3.id]?.kind)

        // 4. Server error bounce with non-policy condition reaches failReasons
        val t4 = c2.send("+15550100142", "Hello")!!
        c2.onSendErrorFrom(t4.id, "service-unavailable", "+15550100142@cheogram.com", "Carrier rejected message")
        assertEquals(JmpText.State.FAILED, c2.texts.value.first { it.id == t4.id }.state)
        assertEquals("Carrier rejected message", c2.failReasons.value[t4.id]?.jmpText)
    }

    @Test fun lost_connection_and_app_restart_mid_send_resumes_media() = runBlocking {
        val dir = Files.createTempDirectory("kl241-restart").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr1 = FakeTransport()
        val http1 = FakeMediaHttp(failUploadIo = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val c1 = JmpClient(tr1, vault, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = http1 }
        tr1.listener = c1; tr1.connect(vault.account()!!, JmpNet())

        val small = File(dir, "s.jpg").apply { writeBytes(fakeJpeg()) }
        val t = c1.sendMedia("+15550100142", small, "image/jpeg", JmpMedia.Kind.IMAGE)!!
        // Network dropped mid-upload -> stays SENDING and persisted in vault
        assertEquals(JmpText.State.SENDING, c1.texts.value.first { it.id == t.id }.state)

        // Simulate app restart with a brand new JmpClient on the same vault
        val tr2 = FakeTransport()
        val http2 = FakeMediaHttp()
        val c2 = JmpClient(tr2, vault, scope, Dispatchers.Unconfined, { true }).apply { mediaHttp = http2 }
        tr2.listener = c2
        c2.start()
        delay(50)
        // flushOutbox on connect uploads and sends the persisted media!
        assertEquals(1, http2.uploads.size)
        assertEquals(1, tr2.sentMedia.size)
        assertEquals(JmpText.State.SENT, c2.texts.value.first { it.id == t.id }.state)
    }

    @Test fun tor_on_fails_closed_through_socks_never_direct() {
        // Grab an unused port so SOCKS is guaranteed closed; verify JmpMediaHttp refuses direct fallback.
        val closedPort = ServerSocket(0).use { it.localPort }
        val torNet = JmpNet(socksHost = "127.0.0.1", socksPort = closedPort)
        val http = JmpMediaHttp()
        val tmp = File(Files.createTempDirectory("kl241-tor").toFile(), "out.jpg")
        try {
            http.download("https://jmp.chat/media/test.jpg", tmp, net = torNet)
            fail("Expected failure when Tor SOCKS port is closed")
        } catch (_: Exception) {
            // Pass: failed closed through SOCKS without direct connection
        }
        assertFalse(tmp.exists())
    }

    @Test fun group_messages_not_lost_and_not_mixed_into_one_to_one_thread() {
        val dir = Files.createTempDirectory("kl241-grp").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = JmpClient(FakeTransport(), vault, scope, Dispatchers.Unconfined, { true })

        client.onMediaMessage(
            fromJid = "+15550100142@cheogram.com",
            body = "See you at 5!",
            oobUrl = null, oobDesc = null, subject = null, stanzaId = "g-1",
            isGroup = true,
            groupAddresses = listOf("+15550100142@cheogram.com", "+15550100143@cheogram.com"),
        )
        assertEquals(1, client.texts.value.size)
        val item = client.texts.value[0]
        assertTrue(JmpGroupThread.isGroup(item.thread))
        assertNotEquals("+15550100142", item.thread)
        assertEquals("+1 555-010-0142", item.groupSender)
    }

    @Test fun security_policy_magic_bytes_https_links_and_image_prep() {
        // Magic byte sniffing
        assertEquals("image/jpeg", JmpMediaPolicy.sniffMime(fakeJpeg()))
        assertEquals("audio/mp4", JmpMediaPolicy.sniffMime(fakeM4a()))
        assertEquals("audio/mpeg", JmpMediaPolicy.sniffMime(fakeMp3()))
        assertNull(JmpMediaPolicy.sniffMime("<html><script>alert(1)</script></html>".toByteArray()))

        // HTTPS only
        assertTrue(JmpMediaPolicy.isHttpsUrl("https://jmp.chat/media/1"))
        assertFalse(JmpMediaPolicy.isHttpsUrl("http://jmp.chat/media/1"))
        assertFalse(JmpMediaPolicy.isHttpsUrl("javascript:alert(1)"))

        // Trusted hosts
        assertTrue(JmpMediaPolicy.isTrustedHost("https://jmp.chat/media/1", "lines.test"))
        assertTrue(JmpMediaPolicy.isTrustedHost("https://upload.lines.test/f.jpg", "lines.test"))
        assertFalse(JmpMediaPolicy.isTrustedHost("https://other-site.example/f.jpg", "lines.test"))

        // HTTPS links extractor
        val txt = "Check https://example.org/docs. And http://insecure.test should not link."
        val ranges = JmpLinks.findHttpsRanges(txt)
        assertEquals(1, ranges.size)
        assertEquals("https://example.org/docs", txt.substring(ranges[0]))

        // Image prep shrinks and outputs clean JPEG
        val dir = Files.createTempDirectory("kl241-prep").toFile()
        val bigBmp = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888)
        bigBmp.eraseColor(Color.rgb(40, 90, 180))
        val prep = JmpImagePrep.compressStripped(bigBmp, destDir = dir)
        assertNotNull(prep)
        assertTrue(prep!!.sizeBytes <= JmpMediaPolicy.MAX_MMS_IMAGE_BYTES)
        assertEquals("image/jpeg", JmpMediaPolicy.sniffMime(prep.file.readBytes()))

        // Copy guardrails on all new v2.2.41 media strings
        val banned = listOf("your number", "own", "lifetime", "cheogram", "numberbarn", "private")
        for (s in PhoneLinkCopy.V241_MEDIA_STRINGS) {
            val low = s.lowercase()
            for (b in banned) assertFalse("Banned word '$b' in '$s'", b in low)
        }
    }
}

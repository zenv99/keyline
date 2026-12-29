package pc.android

import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.After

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
class KeylineFileSendTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object PlainWrapper : SeedWrapper {
        override val hardwareBacked = false
        override val strongBox = false
        override fun wrap(plain: ByteArray): ByteArray = plain
        override fun unwrap(blob: ByteArray): ByteArray = blob
    }


    private inner class Env {
        val dir = Files.createTempDirectory("kl-files").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(JmpAccount("alice@lines.test", "pw")) }
        val tr = FakeTransport()
        var uploadError = false
        var holdUpload = false
        val uploaded = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        var incoming = pdf
        var incomingType = "application/pdf"
        var httpStatus = 200
        var downloads = 0
        val http = JmpMediaHttp {
            okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                if (req.method == "PUT") {
                    val buf = okio.Buffer()
                    req.body!!.writeTo(buf)
                    uploaded += req.body!!.contentType().toString() to buf.readByteArray()
                    okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(if (uploadError) 500 else 201).message("test")
                        .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                } else {
                    downloads++
                    okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(httpStatus).message("test").header("Content-Type", incomingType)
                        .body(okhttp3.ResponseBody.create(null, incoming)).build()
                }
            }
        }
        val client = JmpClient(tr, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }).apply { mediaHttp = http }
        init { tr.listener = client; tr.connect(vault.account()!!, JmpNet()) }
    }

    private class FakeTransport : JmpTransport {
        override var listener: JmpTransport.Listener? = null
        override var connected = false
        override val ownJid = "alice@lines.test/phone"
        var maxUploadSize = 20_000_000L
        var ack = true
        var failSend = false
        val sent = CopyOnWriteArrayList<List<String>>()
        val slots = CopyOnWriteArrayList<String>()
        override fun connect(account: JmpAccount, net: JmpNet) { connected = true; listener?.onConnected(false) }
        override fun disconnect() { connected = false }
        override fun send(toJid: String, body: String, id: String) { listener?.onAcked(id) }
        override fun sendMedia(toJid: String, body: String, oobUrl: String, id: String) {
            if (failSend) throw IOException("offline")
            sent += listOf(toJid, body, oobUrl, id)
            if (ack) listener?.onAcked(id)
        }
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String = when {
            childXml.contains("disco#items") -> "<query xmlns='http://jabber.org/protocol/disco#items'><item jid='upload.jmp.chat'/></query>"
            childXml.contains("disco#info") -> "<query xmlns='http://jabber.org/protocol/disco#info'><feature var='urn:xmpp:http:upload:0'/><x xmlns='jabber:x:data' type='result'><field var='max-file-size'><value>$maxUploadSize</value></field></x></query>"
            childXml.contains("urn:xmpp:http:upload:0") -> {
                slots += childXml
                val name = JmpXml.parse(childXml).getAttribute("filename")
                "<slot xmlns='urn:xmpp:http:upload:0'><put url='https://upload.jmp.chat/put/1'/><get url='https://upload.jmp.chat/get/$name'/></slot>"
            }
            else -> ""
        }
        override fun setActive(active: Boolean) {}
        override fun ping(): Boolean = connected
    }

    private class Docs : android.content.ContentProvider() {
        data class Doc(val name: String, val mime: String?, val bytes: ByteArray, val declared: Long?)
        val docs = HashMap<String, Doc>()
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = docs[uri.lastPathSegment]?.mime
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): android.database.Cursor {
            val d = docs[uri.lastPathSegment]!!
            return android.database.MatrixCursor(arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>(d.name, d.declared))
            }
        }
        override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor {
            val d = docs[uri.lastPathSegment]!!
            val f = File.createTempFile("doc", ".tmp", context!!.cacheDir)
            f.writeBytes(d.bytes)
            return android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    private val act get() = rule.activity
    private val thread = "+15550100142"
    private val pdf = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n%%EOF\n".toByteArray()
    private lateinit var provider: Docs
    private val envs = ArrayList<Env>()
    private fun env() = Env().also { envs += it }

    @Before fun setup() {
        provider = org.robolectric.Robolectric.buildContentProvider(Docs::class.java).create("test.docs").get()
        val authority = act.packageName + ".provider"
        val cls = Class.forName("androidx.core.content.FileProvider\$SimplePathStrategy")
        val ctor = cls.getDeclaredConstructor(String::class.java).apply { isAccessible = true }
        val strategy = ctor.newInstance(authority)
        val add = cls.getDeclaredMethod("addRoot", String::class.java, File::class.java).apply { isAccessible = true }
        add.invoke(strategy, "jmp_files", File(act.cacheDir, "jmp-files").apply { mkdirs() })
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (cache.get(null) as MutableMap<String, Any>)[authority] = strategy
        while (shadowOf(act).nextStartedActivityForResult != null) { }
        while (shadowOf(act).nextStartedActivity != null) { }
    }

    @After fun cleanup() {
        envs.forEach { it.dir.deleteRecursively() }
    }

    private fun doc(name: String, mime: String?, bytes: ByteArray, declared: Long? = bytes.size.toLong()): Uri {
        val id = java.util.UUID.randomUUID().toString()
        provider.docs[id] = Docs.Doc(name, mime, bytes, declared)
        val uri = Uri.parse("content://test.docs/$id")
        shadowOf(act.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return uri
    }

    private fun zip(vararg names: String): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            for (n in names) {
                z.putNextEntry(java.util.zip.ZipEntry(n))
                z.write("test".toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun show(e: Env) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides mapOf(thread to "Ann Lee")) {
                    val texts by e.client.texts.collectAsState()
                    val reasons by e.client.failReasons.collectAsState()
                    val loading by e.client.downloadingMedia.collectAsState()
                    JmpThreadScreen(
                        thread = thread, texts = texts, status = JmpClient.Status.ONLINE,
                        onSend = {}, onRetry = { e.client.retry(it) }, onBack = {},
                        failReasons = reasons,
                        onSendImage = { _, _ -> },
                        onSendCapturedPhoto = { _, _ -> },
                        onSendFile = { uri, caption, done -> done(JmpFileSend.send(act, uri, e.client, thread, caption)) },
                        onSendVoice = { _, _ -> },
                        onLoadMedia = { e.client.downloadMedia(it, allowUntrusted = true) },
                        downloadingMedia = loading,
                        ownDomain = "lines.test",
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun openPicker(): org.robolectric.shadows.ShadowActivity.IntentForResult {
        rule.onNodeWithTag("kl-jmp-attach-photo").performClick()
        rule.onNodeWithTag("kl-jmp-attach-file").performClick()
        rule.waitForIdle()
        return shadowOf(act).nextStartedActivityForResult.also { assertNotNull(it) }
    }

    private fun pick(uri: Uri?) {
        val started = openPicker()
        rule.runOnUiThread {
            act.activityResultRegistry.dispatchResult(started.requestCode,
                if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                uri?.let { Intent().setData(it) })
        }
        rule.waitForIdle()
    }


    @Test fun plus_menu_opens_system_picker_without_storage_permission_and_sends_document() {
        val e = env()
        show(e)
        val bytes = zip("[Content_Types].xml", "word/document.xml")
        val started = openPicker()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, started.intent.action)
        assertEquals("*/*", started.intent.type)
        assertNull(shadowOf(act).lastRequestedPermission)
        val uri = doc("Trip plan.docx", "application/octet-stream", bytes)
        rule.runOnUiThread { act.activityResultRegistry.dispatchResult(started.requestCode, Activity.RESULT_OK, Intent().setData(uri)) }
        rule.waitForIdle()

        val t = e.client.texts.value.single()
        assertEquals(JmpText.State.SENT, t.state)
        assertEquals("Trip plan.docx", t.media!!.name)
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", e.uploaded.single().first)
        assertArrayEquals(bytes, e.uploaded.single().second)
        val slot = JmpXml.parse(e.tr.slots.single())
        assertEquals("Trip_plan.docx", slot.getAttribute("filename"))
        assertEquals(t.media!!.mime, slot.getAttribute("content-type"))
        rule.onNodeWithText("Trip plan.docx").assertIsDisplayed()
        rule.onNodeWithText(JmpFiles.sizeText(bytes.size.toLong())).assertIsDisplayed()
        rule.onNodeWithText("They get a link to the file.").assertIsDisplayed()
    }

    @Test fun cancelled_picker_sends_nothing() {
        val e = env()
        show(e)
        pick(null)
        assertTrue(e.client.texts.value.isEmpty())
        assertTrue(e.uploaded.isEmpty())
    }

    @Test fun file_stays_sending_until_server_confirms() {
        val e = env()
        e.tr.ack = false
        show(e)
        pick(doc("Ticket.pdf", "application/pdf", pdf))
        val t = e.client.texts.value.single()
        assertEquals(1, e.tr.sent.size)
        assertEquals(JmpText.State.SENDING, t.state)
        rule.onNodeWithTag("kl-jmp-status-" + t.id, useUnmergedTree = true).assertTextEquals(PhoneLinkCopy.TEXT_SENDING)
        rule.runOnUiThread { e.client.onAcked(t.id) }
        rule.waitForIdle()
        assertEquals(JmpText.State.SENT, e.client.texts.value.single().state)
        assertTrue(rule.onNodeWithTag("kl-jmp-status-" + t.id, useUnmergedTree = true).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }.startsWith("Sent"))
    }

    @Test fun regression_files_over_the_old_photo_limit_upload_with_correct_names_and_types() {
        val e = env()
        val large = ByteArray(700_000).also { pdf.copyInto(it) }
        assertNull(JmpFileSend.send(act, doc("Report", "application/octet-stream", large), e.client, thread, ""))
        val z = zip("photos.txt")
        val longName = "a".repeat(100) + ".zip"
        assertNull(JmpFileSend.send(act, doc(longName, null, z), e.client, thread, ""))
        assertEquals(2, e.tr.sent.size)
        val first = JmpXml.parse(e.tr.slots[0])
        assertEquals("Report.pdf", first.getAttribute("filename"))
        assertEquals("application/pdf", first.getAttribute("content-type"))
        val second = JmpXml.parse(e.tr.slots[1]).getAttribute("filename")
        assertTrue(second.length <= 64)
        assertTrue(second.endsWith(".zip"))
        assertTrue(e.client.texts.value.all { it.state == JmpText.State.SENT && it.media?.kind == JmpMedia.Kind.FILE })

        e.vault.flush()
        val saved = JmpVault(e.dir, PlainWrapper).texts()
        assertEquals(listOf("Report.pdf", longName), saved.map { it.media?.name })
    }

    @Test fun unknown_files_and_files_without_extensions_keep_their_bytes() {
        val e = env()
        val bytes = byteArrayOf(0, 1, 2, 3, 4, 5)
        assertNull(JmpFileSend.send(act, doc("../../data", null, bytes), e.client, thread, ""))
        val t = e.client.texts.value.single()
        assertEquals("data.bin", t.media!!.name)
        assertEquals("application/octet-stream", t.media!!.mime)
        assertEquals(e.client.mediaDir.canonicalFile, File(t.media!!.localPath!!).canonicalFile.parentFile.parentFile)
        assertArrayEquals(bytes, e.uploaded.single().second)

        val office = File(e.dir, "scan").apply { writeBytes(zip("word/document.xml")) }
        assertEquals("scan.docx", JmpFiles.identify("scan", null, office).name)
        val video = File(e.dir, "clip.mp4").apply { writeBytes(byteArrayOf(0,0,0,16) + "ftypisom".toByteArray() + ByteArray(4)) }
        assertEquals("video/mp4", JmpFiles.identify("clip.mp4", "video/mp4", video).mime)
    }

    @Test fun upload_and_message_failures_show_retry_and_retry_successfully() {
        val e = env()
        e.uploadError = true
        show(e)
        pick(doc("Ticket.pdf", "application/pdf", pdf))
        val id = e.client.texts.value.single().id
        assertTrue(e.tr.sent.isEmpty())
        assertEquals(JmpText.State.FAILED, e.client.texts.value.single().state)
        rule.onNodeWithTag("kl-jmp-fail-reason-" + id, useUnmergedTree = true).assertTextEquals(JmpFiles.SEND_FAILED)

        e.uploadError = false
        e.tr.failSend = true
        rule.onNodeWithTag("kl-jmp-fail-reason-" + id, useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(JmpText.State.FAILED, e.client.texts.value.single().state)
        rule.runOnUiThread { e.client.onAcked(id) }
        assertEquals(JmpText.State.FAILED, e.client.texts.value.single().state)

        e.tr.failSend = false
        rule.onNodeWithTag("kl-jmp-file-" + id).performClick()
        rule.waitForIdle()
        assertEquals(JmpText.State.SENT, e.client.texts.value.single().state)
        assertEquals(1, e.tr.sent.size)
        assertEquals(2, e.uploaded.size) // failed upload, then successful upload reused on message retry

        rule.runOnUiThread { e.client.onSendErrorFrom(id, "internal-server-error", "cheogram.com", "Could not send") }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-fail-reason-" + id, useUnmergedTree = true).assertTextEquals(JmpFiles.SEND_FAILED)
    }

    @Test fun offline_file_is_failed_and_can_be_retried() {
        val e = env()
        e.tr.connected = false
        assertNull(JmpFileSend.send(act, doc("Ticket.pdf", "application/pdf", pdf), e.client, thread, ""))
        val t = e.client.texts.value.single()
        assertEquals(JmpText.State.FAILED, t.state)
        e.tr.connected = true
        e.client.retry(t.id)
        assertEquals(JmpText.State.SENT, e.client.texts.value.single().state)
    }

    @Test fun empty_oversized_and_unreadable_files_are_rejected_before_upload() {
        val e = env()
        show(e)
        pick(doc("huge.zip", "application/zip", byteArrayOf(1), JmpFiles.MAX_BYTES + 1))
        rule.onNodeWithTag("kl-jmp-file-error").assertTextEquals(JmpFiles.tooLarge())

        val large = ByteArray((JmpFiles.MAX_BYTES + 1).toInt())
        assertEquals(JmpFiles.tooLarge(), JmpFileSend.send(act, doc("unknown-size.bin", null, large, null), e.client, thread, ""))
        assertEquals(JmpFiles.EMPTY, JmpFileSend.send(act, doc("empty.txt", "text/plain", ByteArray(0)), e.client, thread, ""))
        val secret = File(e.dir, "internal.txt").apply { writeText("internal") }
        assertEquals(JmpFiles.READ_FAILED, JmpFileSend.send(act, Uri.fromFile(secret), e.client, thread, ""))
        assertTrue(e.client.texts.value.isEmpty())
        assertTrue(e.uploaded.isEmpty())
        assertTrue(e.client.mediaDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun lower_server_limit_is_respected_and_shown() {
        val e = env()
        e.tr.maxUploadSize = 10
        assertNull(JmpFileSend.send(act, doc("Ticket.pdf", "application/pdf", pdf), e.client, thread, ""))
        val t = e.client.texts.value.single()
        assertEquals(JmpText.State.FAILED, t.state)
        assertEquals(JmpFiles.tooLarge(10), e.client.failReasons.value[t.id]?.jmpText)
        assertTrue(e.uploaded.isEmpty())
        assertEquals(JmpFiles.tooLarge(10), JmpFileSend.send(act, doc("Again.pdf", "application/pdf", pdf), e.client, thread, ""))
        show(e)
        rule.onNodeWithText(JmpFiles.tooLarge(10)).assertIsDisplayed()
    }

    @Test fun regression_incoming_documents_download_and_open_with_read_only_viewer() {
        val e = env()
        e.incomingType = "application/octet-stream"
        e.client.onMediaMessage("$thread@cheogram.com", "https://jmp.chat/media/abc123", "https://jmp.chat/media/abc123",
            null, null, "in-pdf")
        val t = e.client.texts.value.single()
        assertEquals(JmpMedia.Kind.FILE, t.media!!.kind)
        assertTrue(t.media!!.hasLocalFile)
        assertEquals("abc123.pdf", t.media!!.name)
        assertEquals("application/pdf", t.media!!.mime)
        assertEquals(pdf.size.toLong(), t.media!!.sizeBytes)
        show(e)
        rule.onNodeWithText("abc123.pdf").assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-file-in-pdf").performClick()
        rule.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            shadowOf(act).peekNextStartedActivity() != null
        }
        val intent = shadowOf(act).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/pdf", intent.type)
        assertEquals("content", intent.data!!.scheme)
        assertEquals(act.packageName + ".provider", intent.data!!.authority)
        assertEquals("abc123.pdf", intent.data!!.lastPathSegment)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val uri = intent.data!!
        assertEquals(3, uri.pathSegments.size)
        assertEquals("jmp_files", uri.pathSegments[0])
        val shared = File(File(File(act.cacheDir, "jmp-files"), uri.pathSegments[1]), uri.pathSegments[2])
        assertEquals(uri, androidx.core.content.FileProvider.getUriForFile(act, act.packageName + ".provider", shared))
        shadowOf(act.contentResolver).registerInputStreamSupplier(uri) { FileInputStream(shared) }
        assertArrayEquals(pdf, act.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun unknown_incoming_binary_file_is_kept_and_other_sites_wait_for_a_tap() {
        val e = env()
        val bytes = byteArrayOf(0, 4, 5, 6)
        e.incoming = bytes
        e.incomingType = "application/octet-stream"
        e.client.onMediaMessage("$thread@cheogram.com", "", "https://files.example/archive.bin", null, null, "in-bin")
        assertEquals(0, e.downloads)
        show(e)
        rule.onNodeWithText("archive.bin").assertIsDisplayed()
        assertTrue(e.client.downloadMediaSync("in-bin", allowUntrusted = true))
        val m = e.client.texts.value.single().media!!
        assertEquals(JmpMedia.Kind.FILE, m.kind)
        assertArrayEquals(bytes, File(m.localPath!!).readBytes())

        val photo = File(e.dir, "strict.bin")
        try {
            e.http.download("https://jmp.chat/media/archive.bin", photo, net = JmpNet())
            fail("Photo and voice downloads must still reject unsupported content")
        } catch (_: JmpMediaHttp.UnsafeMediaException) { }
        assertFalse(photo.exists())
    }

    @Test fun oversized_or_insecure_incoming_file_leaves_no_partial_download() {
        val e = env()
        val dest = File(e.dir, "download")
        try {
            e.http.downloadFile("https://jmp.chat/media/a.pdf", dest, maxBytes = 3, net = JmpNet())
            fail("Expected size limit")
        } catch (_: JmpMediaHttp.SizeLimitException) { }
        assertFalse(dest.exists())
        try {
            e.http.downloadFile("http://jmp.chat/media/a.pdf", dest, net = JmpNet())
            fail("Expected HTTPS only")
        } catch (_: JmpMediaHttp.UnsafeMediaException) { }
    }

    @Test fun delivery_note_matches_gateway_rules() {
        fun m(mime: String, size: Long) = JmpMedia(JmpMedia.Kind.FILE, mime = mime, sizeBytes = size)
        assertEquals("They get the file attached.", JmpFiles.deliveryNote(m("application/pdf", 1_000_000), thread))
        assertEquals(JmpFiles.LINK_NOTE, JmpFiles.deliveryNote(m("application/pdf", 1_000_001), thread))
        assertEquals(JmpFiles.LINK_NOTE, JmpFiles.deliveryNote(m("application/vnd.openxmlformats-officedocument.wordprocessingml.document", 100), thread))
        assertEquals(JmpFiles.LINK_NOTE, JmpFiles.deliveryNote(m("application/pdf", 100), "+447700900123"))
    }

    private fun capture(name: String) {
        val d = act.resources.displayMetrics.density
        val status = (40 * d).toInt()
        rule.runOnUiThread {
            val wi = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
                .build()
            fun walk(v: android.view.View) {
                ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(act.window.decorView)
        }
        rule.waitForIdle()
        val title = rule.onNodeWithTag("kl-jmp-thread-title-hold", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("title starts above content area", title.positionInWindow.y >= status)
        val dir = System.getenv("KL_FILES_PIC_DIR")?.takeIf { it.isNotBlank() } ?: return
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val v = act.window.decorView
        val bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        rule.runOnUiThread {
            val views = android.view.inspector.WindowInspector.getGlobalWindowViews()
            v.draw(c)
            for (w in views) if (w !== v && w.width > 0 && w.height > 0 && w.isShown) {
                val loc = IntArray(2)
                w.getLocationOnScreen(loc)
                c.save()
                c.translate(loc[0].toFloat(), loc[1].toFloat())
                w.draw(c)
                c.restore()
            }
        }
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, status * .68f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = 14 * d
        })
        File(dir).mkdirs()
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    @Test fun screenshots_menu_files_retry_and_size_limit() {
        val e = env()
        val zipBytes = zip("a.txt")
        assertNull(JmpFileSend.send(act, doc("Flight plan.pdf", "application/pdf", pdf + ByteArray(240_000)), e.client, thread, ""))
        assertNull(JmpFileSend.send(act, doc("Photos.zip", "application/zip", zipBytes), e.client, thread, ""))
        e.incoming = zip("word/document.xml")
        e.incomingType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        e.client.onMediaMessage("$thread@cheogram.com", "", "https://jmp.chat/media/Meeting%20notes.docx", null, null, "incoming")
        e.uploadError = true
        assertNull(JmpFileSend.send(act, doc("Map.txt", "text/plain", "Meet at the gate".toByteArray()), e.client, thread, ""))
        e.uploadError = false
        show(e)
        capture("01-files")
        rule.onNodeWithTag("kl-jmp-attach-photo").performClick()
        rule.onNodeWithText("File").assertIsDisplayed()
        capture("02-menu")
        rule.onNodeWithTag("kl-jmp-attach-file").performClick()
        rule.waitForIdle()
        val started = shadowOf(act).nextStartedActivityForResult
        val large = doc("Large.zip", "application/zip", ByteArray(1), JmpFiles.MAX_BYTES + 1)
        rule.runOnUiThread { act.activityResultRegistry.dispatchResult(started.requestCode, Activity.RESULT_OK, Intent().setData(large)) }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-file-error").assertTextEquals("File is too large. Choose one under 10 MB.")
        capture("03-too-large")
    }

    private fun picture(w: Int = 1400, h: Int = 1000): android.graphics.Bitmap {
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val random = java.util.Random(7)
        val row = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val n = random.nextInt(24)
                row[x] = android.graphics.Color.rgb(
                    (40 + 150 * x / w + n).coerceAtMost(255),
                    (40 + 150 * y / h + n).coerceAtMost(255),
                    100 + n)
            }
            b.setPixels(row, 0, w, 0, y, w, 1)
        }
        return b
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val d = java.util.zip.Deflater(0)
        val out = ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(out, d).use { it.write(bytes) }
        d.end()
        return out.toByteArray()
    }

    private fun latin(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    /** A one-page PDF with selectable text and optionally a scanned image. */
    private fun makePdf(image: Boolean = true, modern: Boolean = false, signed: Boolean = false, largeText: Boolean = false): ByteArray {
        val objs = java.util.TreeMap<Int, ByteArray>()
        fun put(n: Int, s: String) { objs[n] = latin(s) }
        fun stream(n: Int, dict: String, data: ByteArray) {
            objs[n] = latin("<< " + dict + " /Length " + data.size + " >>\nstream\n") + data + latin("\nendstream")
        }
        put(1, "<< /Type /Catalog /Pages 2 0 R" + (if (signed) " /Perms << >>" else "") + " >>")
        put(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
        put(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> /XObject << /Im0 6 0 R >> >> /Contents 5 0 R >>")
        put(4, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
        stream(5, "", latin("BT /F1 18 Tf 40 740 (Readable text stays here) Tj ET\nq 500 0 0 350 40 300 cm /Im0 Do Q"))
        if (image) {
            val b = picture(1000, 700)
            val raw = ByteArray(b.width * b.height * 3)
            var i = 0
            for (y in 0 until b.height) for (x in 0 until b.width) {
                val c = b.getPixel(x, y)
                raw[i++] = android.graphics.Color.red(c).toByte()
                raw[i++] = android.graphics.Color.green(c).toByte()
                raw[i++] = android.graphics.Color.blue(c).toByte()
            }
            run {
                val k = 0
                stream(6 + k, "/Type /XObject /Subtype /Image /Width " + b.width + " /Height " + b.height +
                    " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode", deflate(raw))
            }
            b.recycle()
        } else {
            stream(6, "", ByteArray(1_100_000) { 32 })
        }
        if (largeText) stream(21, "", ByteArray(1_100_000) { 32 })
        if (signed) put(20, "<< /Type /Sig /ByteRange [0 10 20 30] >>")

        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(latin(s))
        w("%PDF-1.5\n")
        val offsets = HashMap<Int, Int>()
        // In the modern form, store the catalog in a compressed object stream.
        for ((n, body) in objs) {
            if (modern && n == 1) continue
            offsets[n] = out.size()
            w("$n 0 obj\n"); out.write(body); w("\nendobj\n")
        }
        if (!modern) {
            val xref = out.size()
            val size = objs.lastKey() + 1
            w("xref\n0 $size\n")
            for (n in 0 until size) {
                val off = offsets[n]
                if (off == null) w("0000000000 65535 f \n")
                else w(String.format(java.util.Locale.US, "%010d 00000 n \n", off))
            }
            w("trailer\n<< /Size $size /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        } else {
            offsets[30] = out.size()
            val packed = deflate(latin("1 0\n") + objs.getValue(1))
            w("30 0 obj\n<< /Type /ObjStm /N 1 /First 4 /Filter /FlateDecode /Length " + packed.size + " >>\nstream\n")
            out.write(packed); w("\nendstream\nendobj\n")
            val xref = out.size()
            offsets[31] = xref
            // PNG Up predictor, as used by many PDF writers.
            val rows = ByteArrayOutputStream()
            var prev = ByteArray(7)
            for (n in 0..31) {
                val row = ByteArray(7)
                fun set(at: Int, value: Int) {
                    for (k in 0 until 4) row[at + k] = (value ushr (24 - 8 * k)).toByte()
                }
                if (n == 1) { row[0] = 2; set(1, 30) }
                else offsets[n]?.let { row[0] = 1; set(1, it) }
                rows.write(2)
                for (k in row.indices) rows.write((row[k] - prev[k]) and 255)
                prev = row
            }
            val data = deflate(rows.toByteArray())
            w("31 0 obj\n<< /Type /XRef /Size 32 /Root 1 0 R /W [1 4 2] /Filter /FlateDecode /DecodeParms << /Predictor 12 /Columns 7 >> /Length " +
                data.size + " >>\nstream\n")
            out.write(data); w("\nendstream\nendobj\nstartxref\n$xref\n%%EOF\n")
        }
        return out.toByteArray()
    }

    @Test fun large_image_is_shrunk_and_sent_as_attachment() {
        val e = env()
        val b = picture()
        val png = ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        b.recycle()
        assertTrue(png.size > JmpFiles.MAX_ATTACHED_BYTES)
        assertNull(JmpFileSend.send(act, doc("Scan.png", "image/png", png), e.client, thread, ""))
        val m = e.client.texts.value.single().media!!
        assertEquals("Scan.jpg", m.name)
        assertEquals("image/jpeg", m.mime)
        assertTrue(m.sizeBytes in 1..JmpFiles.MAX_ATTACHED_BYTES)
        assertEquals("image/jpeg", e.uploaded.single().first)
        assertNotNull(android.graphics.BitmapFactory.decodeByteArray(e.uploaded.single().second, 0, e.uploaded.single().second.size))
        show(e)
        rule.onNodeWithText("They get the file attached.").assertIsDisplayed()
        capture("04-shrunk-image")
    }

    @Test fun large_pdf_images_are_shrunk_and_text_is_preserved() {
        for (modern in listOf(false, true)) {
            val e = env()
            val original = makePdf(modern = modern)
            assertTrue(original.size > JmpFiles.MAX_ATTACHED_BYTES)
            assertNull(JmpFileSend.send(act, doc("Scan.pdf", "application/pdf", original), e.client, thread, ""))
            val sent = e.uploaded.single()
            assertEquals("application/pdf", sent.first)
            assertTrue("modern=$modern size=" + sent.second.size, sent.second.size <= JmpFiles.MAX_ATTACHED_BYTES)
            val body = String(sent.second, Charsets.ISO_8859_1)
            assertTrue(body.contains("(Readable text stays here) Tj"))
            assertTrue(body.contains("/DCTDecode"))
            assertEquals(1, JmpPdfImages.open(sent.second)!!.pageCount)
            System.getenv("KL_FILES_PIC_DIR")?.let {
                File(System.getProperty("java.io.tmpdir"), if (modern) "kl-shrunk-modern.pdf" else "kl-shrunk-classic.pdf").writeBytes(sent.second)
            }
        }
    }

    @Test fun small_unsupported_signed_broken_and_unshrinkable_files_keep_original_bytes() {
        val e = env()
        assertNull(JmpFileSend.send(act, doc("small.pdf", "application/pdf", pdf), e.client, thread, ""))

        val broken = pdf + ByteArray(1_100_000) { 32 }
        val cases = listOf(
            Triple("broken.pdf", "application/pdf", broken),
            Triple("text.pdf", "application/pdf", makePdf(image = false)),
            Triple("signed.pdf", "application/pdf", makePdf(signed = true)),
            Triple("archive.zip", "application/zip", byteArrayOf(0x50, 0x4b, 3, 4) + ByteArray(1_100_000)),
            Triple("still-large.pdf", "application/pdf", makePdf(largeText = true)),
        )
        for ((name, mime, bytes) in cases) {
            assertNull(name, JmpFileSend.send(act, doc(name, mime, bytes), e.client, thread, ""))
        }
        val all = listOf(pdf) + cases.map { it.third }
        assertEquals(all.size, e.uploaded.size)
        for (i in all.indices) assertArrayEquals("file $i", all[i], e.uploaded[i].second)

        val last = e.client.texts.value.last()
        assertEquals(JmpFiles.LINK_NOTE, JmpFiles.deliveryNote(last.media!!, thread))
    }

    @Test fun unreadable_or_undecodable_image_is_not_replaced() {
        val e = env()
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(1_200_000) { 3 }
        assertNull(JmpFileSend.send(act, doc("damaged.jpg", "image/jpeg", bytes), e.client, thread, ""))
        assertArrayEquals(bytes, e.uploaded.single().second)
        assertEquals(JmpFiles.LINK_NOTE, JmpFiles.deliveryNote(e.client.texts.value.single().media!!, thread))

        val white = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        white.eraseColor(android.graphics.Color.WHITE)
        val black = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        black.eraseColor(android.graphics.Color.BLACK)
        val jpeg = ByteArrayOutputStream().also { black.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        assertFalse(JmpFileShrink.readable(white, jpeg))
        white.recycle(); black.recycle()

        show(e)
        rule.onNodeWithText("They get a link to the file.").assertIsDisplayed()
    }
    @Test fun regression_incoming_audio_only_mp4_stays_a_voice_note_while_video_is_a_file() {
        fun box(name: String, body: ByteArray): ByteArray =
            java.nio.ByteBuffer.allocate(8 + body.size).putInt(8 + body.size)
                .put(name.toByteArray(Charsets.US_ASCII)).put(body).array()
        fun mp4(handler: String): ByteArray =
            box("ftyp", "isom".toByteArray() + ByteArray(4) + "isom3gp4".toByteArray()) +
            box("moov", box("trak", box("mdia", box("hdlr", ByteArray(8) + handler.toByteArray() + ByteArray(4))))) +
            box("mdat", byteArrayOf(1, 2, 3, 4))
        val e = env()
        e.incomingType = "video/mp4"
        e.incoming = mp4("soun")
        e.client.onMediaMessage("$thread@cheogram.com", "", "https://jmp.chat/media/audio.mp4", null, null, "in-audio-mp4")
        e.incoming = mp4("vide")
        e.client.onMediaMessage("$thread@cheogram.com", "", "https://jmp.chat/media/video.mp4", null, null, "in-video-mp4")
        assertEquals(2, e.downloads)
        assertEquals(JmpMedia.Kind.AUDIO, e.client.texts.value.first { it.id == "in-audio-mp4" }.media!!.kind)
        assertEquals(JmpMedia.Kind.FILE, e.client.texts.value.first { it.id == "in-video-mp4" }.media!!.kind)
    }

    @Test fun failed_files_hide_delivery_notes_until_retry_succeeds() {
        val e = env()
        e.uploadError = true
        assertNull(JmpFileSend.send(act, doc("Map.txt", "text/plain", "Meet at the gate".toByteArray()), e.client, thread, ""))
        assertNull(JmpFileSend.send(act, doc("Photos.zip", "application/zip", byteArrayOf(0x50, 0x4b, 3, 4) + ByteArray(1_100_000)), e.client, thread, ""))
        val attached = e.client.texts.value.first()
        val linked = e.client.texts.value.last()
        show(e)

        fun assertFailed(id: String) {
            rule.onNodeWithTag("kl-jmp-file-note-" + id, useUnmergedTree = true).assertDoesNotExist()
            rule.onNodeWithTag("kl-jmp-fail-reason-" + id, useUnmergedTree = true).assertTextEquals(JmpFiles.SEND_FAILED)
        }
        assertEquals(listOf(JmpText.State.FAILED, JmpText.State.FAILED), e.client.texts.value.map { it.state })
        assertFailed(attached.id)
        assertFailed(linked.id)
        rule.onNodeWithText("They get the file attached.", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText(JmpFiles.LINK_NOTE, useUnmergedTree = true).assertDoesNotExist()

        e.uploadError = false
        rule.onNodeWithTag("kl-jmp-fail-reason-" + attached.id, useUnmergedTree = true).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-file-note-" + attached.id, useUnmergedTree = true).assertTextEquals("They get the file attached.")
        rule.onNodeWithTag("kl-jmp-fail-reason-" + attached.id, useUnmergedTree = true).assertDoesNotExist()
        assertFailed(linked.id)

        rule.onNodeWithTag("kl-jmp-fail-reason-" + linked.id, useUnmergedTree = true).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-file-note-" + linked.id, useUnmergedTree = true).assertTextEquals(JmpFiles.LINK_NOTE)

        rule.runOnUiThread { e.client.onSendErrorFrom(attached.id, "internal-server-error", "cheogram.com", "Could not send") }
        rule.waitForIdle()
        assertFailed(attached.id)
        rule.onNodeWithTag("kl-jmp-file-note-" + linked.id, useUnmergedTree = true).assertTextEquals(JmpFiles.LINK_NOTE)
    }

    @Test fun failed_file_error_shows_only_on_bubble_and_text_failures_keep_top_banner() {
        val e = env()
        e.uploadError = true
        assertNull(JmpFileSend.send(act, doc("Map.txt", "text/plain", "Meet at the gate".toByteArray()), e.client, thread, ""))
        val file = e.client.texts.value.single()
        val texts = mutableStateOf(listOf(file))
        val reasons = mutableStateOf(e.client.failReasons.value)
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen(thread = thread, texts = texts.value, status = JmpClient.Status.ONLINE,
                    onSend = {}, onRetry = {}, onBack = {}, failReasons = reasons.value)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-send-failed").assertDoesNotExist()
        rule.onAllNodesWithText(JmpFiles.SEND_FAILED, useUnmergedTree = true).assertCountEquals(1)
        rule.onNode(hasTestTag("kl-jmp-msg-" + file.id) and hasAnyDescendant(hasText(JmpFiles.SEND_FAILED)), useUnmergedTree = true).assertExists()

        val failedText = JmpText("failed-text", thread, true, "Hello", file.atMs + 1, JmpText.State.FAILED)
        rule.runOnIdle { texts.value = listOf(file, failedText) }
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.TEXT_FAILED_BANNER)

        rule.runOnIdle { texts.value = listOf(failedText, file.copy(atMs = file.atMs + 2)) }
        rule.onNodeWithTag("kl-jmp-send-failed").assertDoesNotExist()
        rule.onAllNodesWithText(JmpFiles.SEND_FAILED, useUnmergedTree = true).assertCountEquals(1)

        // A file still marked as sending with a failure reason also hides its delivery note.
        rule.runOnIdle { texts.value = listOf(file.copy(state = JmpText.State.SENDING)) }
        rule.onNodeWithTag("kl-jmp-file-note-" + file.id, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-fail-reason-" + file.id, useUnmergedTree = true).assertTextEquals(JmpFiles.SEND_FAILED)

        // If only the caption fails, the file itself was sent and the existing caption banner remains.
        val suffix = pc.android.phonelink.JMP_CAPTION_SUFFIX
        val sentFile = file.copy(state = JmpText.State.SENT, body = "Caption")
        val caption = JmpText(file.id + suffix, thread, true, "Caption", file.atMs + 1, JmpText.State.FAILED)
        rule.runOnIdle {
            texts.value = listOf(sentFile, caption)
            reasons.value = emptyMap()
        }
        rule.onNodeWithTag("kl-jmp-file-note-" + file.id, useUnmergedTree = true).assertTextEquals("They get the file attached.")
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.TEXT_FAILED_BANNER)
    }

    @Test fun screenshot_file_sent_as_link() {
        val e = env()
        assertNull(JmpFileSend.send(act, doc("Flight plan.pdf", "application/pdf", pdf + ByteArray(240_000)), e.client, thread, ""))
        val archive = byteArrayOf(0x50, 0x4b, 3, 4) + ByteArray(2_400_000)
        assertNull(JmpFileSend.send(act, doc("Trip photos.zip", "application/zip", archive), e.client, thread, ""))
        val linked = e.client.texts.value.last()
        assertEquals(JmpText.State.SENT, linked.state)
        show(e)
        rule.onNodeWithTag("kl-jmp-file-note-" + linked.id, useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals("They get a link to the file.")
        capture("05-link")
    }
}

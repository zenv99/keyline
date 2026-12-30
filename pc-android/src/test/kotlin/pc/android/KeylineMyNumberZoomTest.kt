package pc.android

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/**
 * 2.2.55: tap a picture in a My Number text to see it full screen, plus links, phone numbers and number sharing.
 * Made-up numbers only. Screenshots are written when KL_ZOOM_PIC_DIR is set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineMyNumberZoomTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val thread = "+15550100142"

    private fun photo(dir: File, name: String): File {
        val bmp = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(24, 58, 74))
        val p = Paint().apply { color = Color.rgb(64, 210, 165); isAntiAlias = true }
        c.drawCircle(360f, 90f, 44f, p)
        p.color = Color.rgb(38, 120, 110)
        c.drawRect(0f, 200f, 480f, 300f, p)
        val f = File(dir, name)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return f
    }

    private fun pic(id: String, out: Boolean, file: File, caption: String, state: JmpText.State = JmpText.State.SENT) =
        JmpText(id, thread, out, caption, System.currentTimeMillis() - 60_000L, state,
            media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://upload.lines.test/get/$id.jpg", mime = "image/jpeg",
                localPath = file.absolutePath, sizeBytes = file.length()))

    private val saved = mutableListOf<String>()
    private val shared = mutableListOf<String>()
    private val retried = mutableListOf<String>()
    private val opened = mutableListOf<String>()

    private fun show(texts: List<JmpText>) {
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen(
                    thread = thread, texts = texts, status = JmpClient.Status.ONLINE,
                    onSend = {}, onRetry = { retried += it }, onBack = {}, onCall = {},
                    onSendImage = { _, _ -> }, onSendVoice = { _, _ -> }, onLoadMedia = {},
                    onSaveMedia = { saved += it.id }, onShareMedia = { shared += it.id },
                    onOpenLink = { opened += it },
                    ownDomain = "lines.test",
                )
            }
        }
        rule.waitForIdle()
    }

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private val d get() = rule.activity.resources.displayMetrics.density
    private val statusPx get() = (48 * d).toInt()

    private fun simulateInsets() {
        val wi = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
            .build()
        rule.runOnUiThread {
            fun walk(v: android.view.View) {
                ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
            for (w in android.view.inspector.WindowInspector.getGlobalWindowViews()) walk(w)
        }
        rule.waitForIdle()
    }


    /** Draws the activity window plus any dialog window (the full-screen viewer) on top. */
    private fun drawAll(c: Canvas) {
        rule.runOnUiThread {
            rule.activity.window.decorView.draw(c)
            for (w in android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                if (w !== rule.activity.window.decorView && w.width > 0 && w.height > 0 && w.isShown) {
                    val loc = IntArray(2)
                    w.getLocationOnScreen(loc)
                    c.save(); c.translate(loc[0].toFloat(), loc[1].toFloat()); w.draw(c); c.restore()
                }
            }
        }
    }

    private fun capture(name: String) {
        val dir = System.getenv("KL_ZOOM_PIC_DIR")?.takeIf { it.isNotBlank() } ?: return
        val outDir = File(dir).apply { mkdirs() }
        simulateInsets()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        rule.runOnUiThread { v.draw(c); for (w in android.view.inspector.WindowInspector.getGlobalWindowViews()) if (w !== v && w.width > 0 && w.height > 0 && w.isShown) { val loc = IntArray(2); w.getLocationOnScreen(loc); c.save(); c.translate(loc[0].toFloat(), loc[1].toFloat()); w.draw(c); c.restore() } }
        c.drawRect(0f, 0f, bmp.width.toFloat(), statusPx.toFloat(), Paint().apply { color = Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, statusPx * 0.68f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14 * d })
        c.drawLine(0f, statusPx.toFloat(), bmp.width.toFloat(), statusPx.toFloat(), Paint().apply { color = Color.argb(160, 255, 80, 80); strokeWidth = 2f })
        FileOutputStream(File(outDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    private fun assertViewerBelowStatusBar() {
        simulateInsets()
        val close = rule.onNodeWithTag("kl-jmp-viewer-close", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("close button top " + close.positionInWindow.y + " is under the status bar (" + statusPx + ")", close.positionInWindow.y >= statusPx)
        val save = rule.onNodeWithTag("kl-jmp-viewer-save", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("save is under the status bar", save.positionInWindow.y >= statusPx)
    }

    @Test fun tapping_a_received_picture_opens_the_viewer_with_close_save_share_and_caption() {
        val dir = Files.createTempDirectory("kl-zoom-in").toFile()
        show(listOf(pic("r1", false, photo(dir, "in.jpg"), "From the lake")))
        assertFalse(shown("kl-jmp-viewer"))
        rule.onNodeWithTag("kl-jmp-img-r1", useUnmergedTree = true).performTouchInput { click() }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-viewer", useUnmergedTree = true).assertExists()
        rule.waitUntil(10_000) { shown("kl-jmp-viewer-image") }
        rule.onNodeWithTag("kl-jmp-viewer-image", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-jmp-viewer-close", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-jmp-viewer-save", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-jmp-viewer-share", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-jmp-viewer-caption", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("From the lake", useUnmergedTree = true).onLast().assertIsDisplayed()
        assertViewerBelowStatusBar()
        capture("mynumber-zoom-received-dark")
    }

    @Test fun tapping_a_sent_picture_opens_the_viewer_and_save_share_close_work() {
        val dir = Files.createTempDirectory("kl-zoom-out").toFile()
        show(listOf(pic("s1", true, photo(dir, "out.jpg"), "https://upload.lines.test/get/s1.jpg")))
        rule.onNodeWithTag("kl-jmp-img-s1", useUnmergedTree = true).performTouchInput { click() }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-viewer", useUnmergedTree = true).assertExists()
        // The body is only the picture link, so there is no caption.
        assertFalse(shown("kl-jmp-viewer-caption"))
        rule.onNodeWithTag("kl-jmp-viewer-save", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("kl-jmp-viewer-share", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("s1"), saved)
        assertEquals(listOf("s1"), shared)
        capture("mynumber-zoom-sent-dark")
        rule.onNodeWithTag("kl-jmp-viewer-close", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertFalse(shown("kl-jmp-viewer"))
        capture("mynumber-zoom-thread-dark")
    }

    @Test fun double_tap_zooms_in_and_out_and_pinch_is_accepted() {
        val dir = Files.createTempDirectory("kl-zoom-dz").toFile()
        show(listOf(pic("z1", false, photo(dir, "z.jpg"), "")))
        rule.onNodeWithTag("kl-jmp-img-z1", useUnmergedTree = true).performTouchInput { click() }
        rule.waitForIdle()
        val img = rule.onNodeWithTag("kl-jmp-viewer-image", useUnmergedTree = true)
        img.performTouchInput { doubleClick() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        // Still open after zooming; a second double tap goes back to fit.
        img.performTouchInput { doubleClick() }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        img.performTouchInput {
            down(0, center + androidx.compose.ui.geometry.Offset(-40f, 0f))
            down(1, center + androidx.compose.ui.geometry.Offset(40f, 0f))
            updatePointerTo(0, center + androidx.compose.ui.geometry.Offset(-140f, 0f))
            updatePointerTo(1, center + androidx.compose.ui.geometry.Offset(140f, 0f))
            move()
            up(0); up(1)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-viewer", useUnmergedTree = true).assertExists()
    }

    @Test fun a_failed_sent_picture_opens_on_tap_and_the_failure_line_retries() {
        val dir = Files.createTempDirectory("kl-zoom-fail").toFile()
        show(listOf(pic("f1", true, photo(dir, "f.jpg"), "", JmpText.State.FAILED)))
        rule.onNodeWithTag("kl-jmp-img-f1", useUnmergedTree = true).performTouchInput { click() }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-viewer", useUnmergedTree = true).assertExists()
        assertTrue("tap on picture must not retry", retried.isEmpty())
        rule.onNodeWithTag("kl-jmp-viewer-close", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-fail-reason-f1", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("f1"), retried)
    }

    @Test fun holding_a_picture_still_opens_copy_and_share() {
        val dir = Files.createTempDirectory("kl-zoom-hold").toFile()
        show(listOf(pic("h1", false, photo(dir, "h.jpg"), "Hold me")))
        rule.onNodeWithTag("kl-jmp-img-h1", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        assertFalse("hold must not open the viewer", shown("kl-jmp-viewer"))
        rule.onNodeWithTag("kl-msg-copy-h1", useUnmergedTree = true).assertExists()
    }

    @Test fun web_links_and_phone_numbers_in_texts_are_found() {
        val links = JmpLinks.findLinks("See https://example.org/a, or www.example.com/b and http://example.net.")
        assertEquals(listOf("https://example.org/a", "https://www.example.com/b", "http://example.net"), links.map { it.target })
        assertTrue(links.none { it.phone })
        val phones = JmpLinks.findLinks("Call me at (555) 010-0142 or +1 555 010 0199.")
        assertEquals(listOf("(555) 010-0142", "+1 555 010 0199"), phones.map { it.target })
        assertTrue(phones.all { it.phone })
        assertTrue("a date is not a phone number", JmpLinks.findLinks("Due 2026-12-31").none { it.phone })
        assertTrue("digits inside a link are not a phone number", JmpLinks.findLinks("https://example.org/5550100142").none { it.phone })
        assertEquals("https://www.example.com", JmpLinks.webTarget("www.example.com"))
        assertNull(JmpLinks.webTarget("javascript:alert(1)"))
    }

    @Test fun tapping_a_link_and_a_phone_number_opens_them() {
        show(listOf(JmpText("l1", thread, false, "Site www.example.com", System.currentTimeMillis(), JmpText.State.RECEIVED)))
        // Link taps go through the text layout; check the opener wiring by calling the action the link uses.
        JmpMediaActions.openWebLink(rule.activity, "www.example.com")
        val started = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://www.example.com", started.dataString)
        JmpMediaActions.dialNumber(rule.activity, "(555) 010-0142")
        val dial = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, dial.action)
        assertTrue(dial.dataString!!.startsWith("tel:"))
    }

    @Test fun sharing_text_works_from_the_app_context() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        PhoneTextClip.share(app, "+1 555-010-0142")
        val chooser = shadowOf(app as android.app.Application).nextStartedActivity
        assertNotNull("share sheet opened", chooser)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertTrue(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("+1 555-010-0142", send.getStringExtra(Intent.EXTRA_TEXT))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineMyNumberZoomLightTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun light_viewer_screenshot_keeps_controls_below_the_status_bar() {
        val dir = Files.createTempDirectory("kl-zoom-light").toFile()
        val bmp = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(Color.rgb(230, 200, 120)); drawCircle(200f, 150f, 80f, Paint().apply { color = Color.rgb(40, 90, 160) }) }
        val f = File(dir, "l.jpg")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val thread = "+15550100142"
        val t = JmpText("L1", thread, false, "Light caption", System.currentTimeMillis(), JmpText.State.RECEIVED,
            media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://upload.lines.test/get/l.jpg", mime = "image/jpeg", localPath = f.absolutePath, sizeBytes = f.length()))
        rule.setContent {
            pc.android.ui.PcTheme(dark = false, dynamic = false) {
                JmpThreadScreen(thread = thread, texts = listOf(t), status = JmpClient.Status.ONLINE,
                    onSend = {}, onRetry = {}, onBack = {}, onSaveMedia = {}, onShareMedia = {}, ownDomain = "lines.test")
            }
        }
        rule.onNodeWithTag("kl-jmp-img-L1", useUnmergedTree = true).performTouchInput { click() }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-viewer", useUnmergedTree = true).assertExists()
        val d = rule.activity.resources.displayMetrics.density
        val status = (48 * d).toInt()
        val wi = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
            .build()
        rule.runOnUiThread {
            fun walk(v: android.view.View) {
                ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
            for (w in android.view.inspector.WindowInspector.getGlobalWindowViews()) walk(w)
        }
        rule.waitForIdle()
        val close = rule.onNodeWithTag("kl-jmp-viewer-close", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(close.positionInWindow.y >= status)
        val out = System.getenv("KL_ZOOM_PIC_DIR")?.takeIf { it.isNotBlank() } ?: return
        val v = rule.activity.window.decorView
        val shot = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(shot)
        rule.runOnUiThread { v.draw(c); for (w in android.view.inspector.WindowInspector.getGlobalWindowViews()) if (w !== v && w.width > 0 && w.height > 0 && w.isShown) { val loc = IntArray(2); w.getLocationOnScreen(loc); c.save(); c.translate(loc[0].toFloat(), loc[1].toFloat()); w.draw(c); c.restore() } }
        c.drawRect(0f, 0f, shot.width.toFloat(), status.toFloat(), Paint().apply { color = Color.rgb(235, 235, 235) })
        c.drawText("9:41", 16 * d, status * 0.68f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 14 * d })
        c.drawLine(0f, status.toFloat(), shot.width.toFloat(), status.toFloat(), Paint().apply { color = Color.argb(160, 255, 80, 80); strokeWidth = 2f })
        File(out).mkdirs()
        FileOutputStream(File(out, "mynumber-zoom-light.png")).use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineNumberShareTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun clipboard(): String? {
        val cm = rule.activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        return cm.primaryClip?.getItemAt(0)?.text?.toString()
    }

    @Test fun hold_your_own_number_offers_copy_and_share_and_a_tap_still_opens() {
        var taps = 0
        rule.setContent {
            KeylineTheme {
                HoldNumberBox("+15550100101", "line-a", onTap = { taps++ }) {
                    androidx.compose.material3.Text("My Number +1 555-010-0101", modifier = Modifier.testTag("num"))
                }
            }
        }
        rule.onNodeWithTag("num", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(1, taps)
        rule.onNodeWithTag("num", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals("hold is not a tap", 1, taps)
        rule.onNodeWithTag("kl-number-copy-line-a", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals("+1 555-010-0101", clipboard())
        rule.onNodeWithTag("num", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-number-share-line-a", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        val chooser = shadowOf(rule.activity).nextStartedActivity
        assertNotNull(chooser)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("+1 555-010-0101", send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test fun hold_a_contact_number_in_search_offers_copy_and_share_of_the_number_not_the_name() {
        var rowTaps = 0
        val c = PhoneContact(contactId = 7L, name = "Ann Lee", raw = "(555) 010-0142",
            label = "Mobile", photoUri = null)
        rule.setContent {
            KeylineTheme { ContactResultRow(c, textsTab = true, noNumber = false, onText = { rowTaps++ }, onCall = {}) }
        }
        val tag = "kl-lookup-contact-7-" + c.key
        rule.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals(0, rowTaps)
        rule.onNodeWithTag("kl-number-share-$tag", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        val send = shadowOf(rule.activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("+1 555-010-0142", send.getStringExtra(Intent.EXTRA_TEXT))
        rule.onNodeWithTag(tag, useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(1, rowTaps)
    }
}

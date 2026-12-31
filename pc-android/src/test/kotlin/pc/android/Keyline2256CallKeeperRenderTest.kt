package pc.android

import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.JmpThreadScreen
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelinkentry.*
import pc.android.ui.PcTheme
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-night-xhdpi")
class Keyline2256CallKeeperRenderTest {
    private val rule = createAndroidComposeRule<ComponentActivity>()
    private val register = object : ExternalResource() {
        override fun before() {
            val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
            val info = android.content.pm.ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = ctx.packageName
                theme = android.R.style.Theme_Material_NoActionBar
            }
            shadowOf(ctx.packageManager).addOrUpdateActivity(info)
        }
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(register).around(rule)
    private val ctx: android.app.Application get() = ApplicationProvider.getApplicationContext()
    private val out = System.getenv("KEYLINE_CALL_SCREENSHOT_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
    private lateinit var client: JmpClient
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val line = "primary"

    private fun setRuntime(name: String, value: Any?) {
        JmpRuntime::class.java.getDeclaredField(name).apply { isAccessible = true }.set(JmpRuntime, value)
    }
    @Suppress("UNCHECKED_CAST")
    private fun clients() = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }
        .get(JmpRuntime) as MutableMap<String, JmpClient>

    @Before fun setup() {
        FakeAndroidKeyStore.install()
        JmpRuntime.resetForTest()
        val w = SoftWrapper()
        JmpRuntime.jmpWrapperFactory = { w }
        val mv = JmpMultiVault(Files.createTempDirectory("kl2256").toFile(), w, asyncWrites = false)
        mv.saveLines(listOf(JmpLine(line, JmpAccount("me@example.com", "pw"), "+13055550100")))
        setRuntime("multiVault", mv)
        var n = 0
        client = JmpClient(FakeJmpStream(), mv.vaultFor(line), scope, Dispatchers.Unconfined, { true }, { 5_000_000L }, newId = { "id" + (n++) })
        client.externalKeepAlive = true
        mv.vaultFor(line).saveAccount(JmpAccount("me@example.com", "pw"))
        client.start(JmpNet())
        clients()[line] = client
        shadowOf(ctx).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        PhoneLinkCallKeeper.screenShown.value = false
    }

    @After fun cleanup() {
        runCatching { PhoneLinkCallKeeper.release(ctx) }
        PhoneLinkCallKeeper.screenShown.value = false
        JmpRuntime.resetForTest()
        scope.cancel()
    }

    private fun idle() { shadowOf(android.os.Looper.getMainLooper()).idle() }

    @Test fun engine_created_before_dialing_survives_until_the_background_call_ends() {
        val e = PhoneLinkCallKeeper.engineFor(ctx, line)
        idle()
        assertSame("engine must exist before the call starts", e, PhoneLinkCallKeeper.engineFor(ctx, line))
        assertNotNull(client.calls.dial("3055550142"))
        idle()
        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        PhoneLinkCallKeeper.screenCreated(screen)
        PhoneLinkCallKeeper.screenDestroyed(ctx, screen, e)
        idle()
        assertTrue(client.calls.call.value!!.live)
        assertSame(e, PhoneLinkCallKeeper.engineFor(ctx, line))

        client.calls.hangUp()
        idle()
        assertNull(e.events)
        val next = PhoneLinkCallKeeper.engineFor(ctx, line)
        idle()
        assertNotSame(e, next)
        assertNotNull(next.events)
    }

    @Test fun ended_call_keeps_the_view_while_its_screen_is_open() {
        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        PhoneLinkCallKeeper.screenCreated(screen)
        val e = PhoneLinkCallKeeper.engineFor(ctx, line)
        client.calls.dial("3055550142")
        idle()
        client.calls.hangUp()
        idle()
        assertSame(e, PhoneLinkCallKeeper.engineFor(ctx, line))
        PhoneLinkCallKeeper.screenDestroyed(ctx, screen, e)
        assertNull(e.events)
    }

    private fun active() {
        client.calls.dial("3055550142")!!
        val f = client.calls.javaClass.getDeclaredField("_call").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = f.get(client.calls) as kotlinx.coroutines.flow.MutableStateFlow<JmpCall?>
        flow.value = flow.value!!.copy(state = JmpCall.State.ACTIVE, connectedAtMs = 1_800_000_000_000L)
    }

    private val status get() = (40 * ctx.resources.displayMetrics.density).toInt()

    private fun save(bmp: Bitmap, name: String) {
        val o = out ?: return
        val c = Canvas(bmp)
        val d = ctx.resources.displayMetrics.density
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.LTGRAY; textSize = 12 * d }
        c.drawText("9:41", 16 * d, 25 * d, p)
        p.color = android.graphics.Color.GRAY
        c.drawLine(0f, status.toFloat(), bmp.width.toFloat(), status.toFloat(), p)
        File(o, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun minimized_call_bar_and_notification() {
        active()
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(rule.activity.window, false)
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        PhoneLinkCallBarLayout {
                            JmpThreadScreen("+13055550142", listOf(JmpText("1", "+13055550142", false, "Call me when you can", 1_800_000_000_000L, JmpText.State.RECEIVED)),
                                JmpClient.Status.ONLINE, {}, {}, {}, onCall = {})
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        val d = ctx.resources.displayMetrics.density
        val wi = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
            .build()
        rule.runOnUiThread {
            fun walk(v: View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
        val bar = rule.onNodeWithText("Tap to return").fetchSemanticsNode().boundsInWindow
        assertTrue("Return bar top " + bar.top + " must be below status bar " + status, bar.top >= status)
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(bmp)) }
        save(bmp, "minimized-call-return-bar.png")
        out?.let { File(it, "measurements.txt").writeText("Return bar text top=" + bar.top + "px bottom=" + bar.bottom + "px; simulated status bar=" + status + "px; density=" + d + "\n") }

        rule.onNodeWithText("Tap to return").performClick()
        val opened = shadowOf(ctx).nextStartedActivity
        assertNotNull(opened)
        assertEquals(PhoneLinkCallActivity.ACTION_SHOW, opened.action)
        assertEquals(line, opened.getStringExtra(PhoneLinkCallActivity.EXTRA_LINE_ID))
        assertTrue(client.calls.call.value!!.live)

        val intent = Intent(ctx, PhoneLinkCallService::class.java).putExtra(PhoneLinkCallActivity.EXTRA_LINE_ID, line)
        val controller = Robolectric.buildService(PhoneLinkCallService::class.java, intent).create()
        controller.get().onStartCommand(intent, 0, 1)
        val n: Notification = shadowOf(controller.get()).lastForegroundNotification
        assertNotNull(n)
        assertEquals("Call in progress", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertFalse(ctx.getSystemService(android.app.NotificationManager::class.java).getNotificationChannel(n.channelId).canShowBadge())
        assertEquals(listOf("Return", "End"), n.actions.map { it.title.toString() })
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(PhoneLinkCallActivity.ACTION_SHOW, shadowOf(n.contentIntent).savedIntent.action)
        controller.get().onTaskRemoved(Intent())
        assertFalse(shadowOf(controller.get()).isStoppedBySelf)
        assertTrue(client.calls.call.value!!.live)

        if (out != null) {
            val width = v.width
            val height = v.height
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val c = Canvas(image)
            c.drawColor(android.graphics.Color.rgb(24, 24, 24))
            rule.runOnUiThread {
                // Render Android's notification template for the notification posted by the service.
                val rv = listOf("createBigContentView", "createContentView").firstNotNullOfOrNull { name ->
                    runCatching {
                        val m = android.app.Notification.Builder::class.java.getDeclaredMethod(name)
                        m.isAccessible = true
                        m.invoke(android.app.Notification.Builder.recoverBuilder(ctx, n)) as? android.widget.RemoteViews
                    }.getOrNull()
                }
                var rendered = false
                if (rv != null) {
                    rendered = runCatching {
                        val nv = rv.apply(rule.activity, android.widget.FrameLayout(rule.activity))
                        val available = (width - 24 * d).toInt()
                        nv.measure(View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height / 2, View.MeasureSpec.AT_MOST))
                        nv.layout(0, 0, available, nv.measuredHeight)
                        c.save(); c.translate(12 * d, status + 12 * d); nv.draw(c); c.restore()
                        true
                    }.getOrDefault(false)
                }
                if (!rendered) {
                    // Fallback preview built from the actual notification's title, text and action labels.
                    val card = android.widget.LinearLayout(rule.activity).apply {
                        orientation = android.widget.LinearLayout.VERTICAL
                        setBackgroundColor(android.graphics.Color.rgb(48, 48, 48))
                        val pad = (16 * d).toInt()
                        setPadding(pad, pad, pad, pad)
                        addView(android.widget.TextView(rule.activity).apply {
                            text = n.extras.getCharSequence(Notification.EXTRA_TITLE); textSize = 18f; setTextColor(android.graphics.Color.WHITE)
                        })
                        addView(android.widget.TextView(rule.activity).apply {
                            text = n.extras.getCharSequence(Notification.EXTRA_TEXT); textSize = 14f; setTextColor(android.graphics.Color.LTGRAY)
                        })
                        addView(android.widget.LinearLayout(rule.activity).apply {
                            orientation = android.widget.LinearLayout.HORIZONTAL
                            n.actions.forEach { a -> addView(android.widget.TextView(rule.activity).apply {
                                text = a.title; textSize = 14f; setTextColor(android.graphics.Color.WHITE); setPadding(0, pad, pad * 2, 0)
                            }) }
                        })
                    }
                    val available = (width - 24 * d).toInt()
                    card.measure(View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height / 2, View.MeasureSpec.AT_MOST))
                    card.layout(0, 0, available, card.measuredHeight)
                    c.save(); c.translate(12 * d, status + 12 * d); card.draw(c); c.restore()
                }
                File(out, "measurements.txt").appendText("Notification rendering: " + (if (rendered) "Android template" else "preview from notification fields") + "\n")
            }
            save(image, "call-notification.png")
        }

        val end = shadowOf(n.actions[1].actionIntent).savedIntent
        controller.get().onStartCommand(end, 0, 2)
        assertFalse(client.calls.call.value?.live == true)
    }
}
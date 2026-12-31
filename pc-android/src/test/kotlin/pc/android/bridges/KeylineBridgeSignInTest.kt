package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.*
import pc.bridge.api.*
import java.io.File
import java.nio.file.Files

/** 2.2.55: sign in on the phone for cookie bridges, manual paste folded away, iMessage names bluebubbles.app. */
abstract class KeylineBridgeSignInBase {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()

    private class Noop(override val kind: BridgeKind) : BridgeConnector {
        override val state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
        override val events = kotlinx.coroutines.flow.MutableSharedFlow<BridgeEvent>()
        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("ok")
        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Err(BridgeError.Unsupported("offline test"))
        override suspend fun disconnect() {}
        override suspend fun listChats(limit: Int) = BridgeResult.Err(BridgeError.Unsupported("offline test"))
        override suspend fun listMessages(chatId: String, limit: Int) = BridgeResult.Err(BridgeError.Unsupported("offline test"))
        override suspend fun sendMessage(chatId: String, text: String) = BridgeResult.Err(BridgeError.Unsupported("offline test"))
    }

    private val cookieBridges = listOf(BridgeKind.X, BridgeKind.MESSENGER, BridgeKind.INSTAGRAM, BridgeKind.SLACK, BridgeKind.DISCORD, BridgeKind.LINKEDIN)

    private fun inputTag(kind: BridgeKind) = when (kind) {
        BridgeKind.MESSENGER, BridgeKind.INSTAGRAM -> "kl-" + kind.id + "-cookies-input"
        BridgeKind.SLACK, BridgeKind.DISCORD -> "kl-" + kind.id + "-token-input"
        else -> "kl-" + kind.id + "-cookies-input"
    }

    private lateinit var flow: MutableStateFlow<BridgesUiState>

    @Suppress("UNCHECKED_CAST")
    private fun start() {
        val store = EncryptedBridgeStore(Files.createTempDirectory("kl-signin").toFile(), AesGcmBridgeCipher(ByteArray(32) { 3 }))
        val c = BridgesController(store = store, blueBubbles = Noop(BridgeKind.IMESSAGE_BLUEBUBBLES))
        val f = BridgesController::class.java.getDeclaredField("_ui")
        f.isAccessible = true
        flow = f.get(c) as MutableStateFlow<BridgesUiState>
        rule.setContent { BridgesFlowScreen(controller = c, onClose = {}) }
        rule.waitForIdle()
        val wi = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
            .build()
        rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun open(kind: BridgeKind) {
        val route = if (kind == BridgeKind.IMESSAGE_BLUEBUBBLES) BridgesRoute.BlueBubblesSetup else BridgesRoute.ExtraSetup(kind)
        rule.runOnUiThread {
            flow.value = BridgesUiState(
                route = route,
                activeKind = kind,
                extraBridges = BridgeKind.entries.associateWith { ExtraBridgeState(it, available = true) },
            )
        }
        rule.waitForIdle()
    }

    private fun has(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun capture(name: String) {
        val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, status * 0.68f, paint)
        val q = RuntimeEnvironment.getQualifiers()
        File(out, "bridges-signin-" + name + (if (q.contains("w320")) "-w320" else "-w411") + ".png").outputStream()
            .use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun cookie_bridges_show_sign_in_button_and_expand_manual_paste() {
        start()
        cookieBridges.forEach { kind ->
            open(kind)
            val btn = "kl-bridge-signin-" + kind.id
            rule.onNodeWithTag(btn).assertIsDisplayed()
            rule.onNodeWithText("Sign in to " + kind.displayName).assertExists()
            val top = rule.onNodeWithTag(btn).fetchSemanticsNode().positionInRoot.y
            assertTrue(kind.name + " sign-in button overlaps the status bar", top >= status - 1)
            assertTrue(kind.name + " manual paste should start hidden", !has(inputTag(kind)))
            assertTrue(kind.name + " steps should start hidden", !has("kl-bridge-help-" + kind.id))
            if (kind == BridgeKind.X || kind == BridgeKind.SLACK) capture(kind.id)
            rule.onNodeWithTag("kl-bridge-manual-toggle-" + kind.id).performScrollTo().performClick()
            rule.waitForIdle()
            rule.onNodeWithTag(inputTag(kind)).performScrollTo().assertExists()
            rule.onNodeWithTag("kl-bridge-help-" + kind.id).assertExists()
            rule.onNodeWithTag("kl-" + kind.id + "-connect-btn").performScrollTo().assertExists()
            if (kind == BridgeKind.X) capture("x-manual")
        }
    }

    @Test fun extraction_matches_each_bridge_format_and_rejects_incomplete() {
        val x = parseCookieHeader("guest_id=v1%3A1; auth_token=abc123; ct0=def456; lang=en")
        assertEquals("auth_token=abc123; ct0=def456", bridgeSignInResult(BridgeKind.X, x)?.secret)
        assertNull(bridgeSignInResult(BridgeKind.X, parseCookieHeader("auth_token=abc123")))
        assertNull(bridgeSignInResult(BridgeKind.X, parseCookieHeader(null)))

        val m = bridgeSignInResult(BridgeKind.MESSENGER, parseCookieHeader("c_user=100; xs=abc; datr=xyz; fr=q"))!!
        val mo = JSONObject(m.secret)
        assertEquals("100", mo.getString("c_user")); assertEquals("abc", mo.getString("xs")); assertEquals("xyz", mo.getString("datr"))
        assertNull(bridgeSignInResult(BridgeKind.MESSENGER, parseCookieHeader("c_user=100; datr=xyz")))

        val ig = bridgeSignInResult(BridgeKind.INSTAGRAM, parseCookieHeader("sessionid=s; csrftoken=c; ds_user_id=42"))!!
        val io = JSONObject(ig.secret)
        assertEquals("s", io.getString("sessionid")); assertEquals("c", io.getString("csrftoken")); assertEquals("42", io.getString("ds_user_id"))
        assertNull(bridgeSignInResult(BridgeKind.INSTAGRAM, parseCookieHeader("sessionid=s; csrftoken=c")))

        val slackCookies = parseCookieHeader("d=xoxd-abc%2Fdef; d-s=1")
        val sl = bridgeSignInResult(BridgeKind.SLACK, slackCookies, "xoxc-123-abc")!!
        assertEquals("xoxc-123-abc", sl.secret); assertEquals("xoxd-abc%2Fdef", sl.secondary)
        assertNull(bridgeSignInResult(BridgeKind.SLACK, slackCookies, ""))
        assertNull(bridgeSignInResult(BridgeKind.SLACK, parseCookieHeader("d-s=1"), "xoxc-123"))

        assertEquals("li_at=tok", bridgeSignInResult(BridgeKind.LINKEDIN, parseCookieHeader("li_at=tok; bcookie=x"))?.secret)
        assertEquals("li_at=tok; JSESSIONID=\"ajax:1\"", bridgeSignInResult(BridgeKind.LINKEDIN, parseCookieHeader("JSESSIONID=\"ajax:1\"; li_at=tok"))?.secret)
        assertNull(bridgeSignInResult(BridgeKind.LINKEDIN, parseCookieHeader("bcookie=x")))

        assertEquals("abc.def.ghi", bridgeSignInResult(BridgeKind.DISCORD, emptyMap(), "\"abc.def.ghi\"")?.secret)
        assertNull(bridgeSignInResult(BridgeKind.DISCORD, emptyMap(), null))
        assertNull(bridgeSignInResult(BridgeKind.DISCORD, emptyMap(), "null"))

        assertEquals("xoxc-1", decodeJsString("\"xoxc-1\""))
        assertNull(decodeJsString("null"))
        cookieBridges.forEach { assertTrue(bridgeSignInUrl(it).startsWith("https://")) }
    }

    @Test fun imessage_step_one_names_bluebubbles_app() {
        assertTrue(bridgeConnectSteps(BridgeKind.IMESSAGE_BLUEBUBBLES)[0].contains("bluebubbles.app"))
        start()
        open(BridgeKind.IMESSAGE_BLUEBUBBLES)
        rule.onNodeWithTag("kl-bridge-help-imessage_bluebubbles-1", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        val top = rule.onNodeWithTag("kl-bb-setup-back").fetchSemanticsNode().positionInRoot.y
        assertTrue("iMessage setup overlaps the status bar", top >= status - 1)
        capture("imessage")
    }

    @Test fun sign_in_stays_enabled_and_opens_directly_when_tor_is_on() {
        start()
        cookieBridges.forEach { kind ->
            open(kind)
            rule.onNodeWithTag("kl-" + kind.id + "-tor-switch").performScrollTo().performClick()
            rule.waitForIdle()
            assertTrue(flow.value.extraBridges[kind]?.useTorProxy == true)
            val btn = "kl-bridge-signin-" + kind.id
            rule.onNodeWithTag(btn).performScrollTo().assert(androidx.compose.ui.test.isEnabled())
            rule.onNodeWithText("Turn off Tor to sign in.").assertDoesNotExist()
            rule.onNodeWithTag(btn).performClick()
            rule.waitForIdle()
            assertTrue(kind.name + " sign-in page should open with Tor on", has("kl-bridge-signin-page-" + kind.id))
            assertTrue(kind.name + " sign-in WebView should load with Tor on", has("kl-bridge-signin-web"))

            var loaded: String? = null
            fun find(v: android.view.View) {
                if (v is android.webkit.WebView) loaded = org.robolectric.Shadows.shadowOf(v).lastLoadedUrl
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))
            }
            org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull()?.window?.decorView?.let { find(it) }
            assertEquals(bridgeSignInUrl(kind), loaded)
            assertNull(System.getProperty("http.proxyHost"))
            assertNull(System.getProperty("https.proxyHost"))
            assertNull(System.getProperty("socksProxyHost"))
            assertTrue("opening sign-in must not change the bridge Tor setting", flow.value.extraBridges[kind]?.useTorProxy == true)

            rule.onNodeWithTag("kl-bridge-signin-close").performClick()
            rule.waitForIdle()
            assertTrue(!has("kl-bridge-signin-page-" + kind.id))
        }
    }

    @Test fun route_through_tor_starts_off_and_can_be_turned_on() {
        start()
        val fresh = BridgesUiState()
        assertTrue(!fresh.useTorProxy && !fresh.whatsappUseTorProxy && !fresh.signalUseTorProxy)
        cookieBridges.forEach { assertTrue(!ExtraBridgeState(it).useTorProxy) }
        open(BridgeKind.X)
        val sw = "kl-x-tor-switch"
        rule.onNodeWithTag(sw).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(sw).assertIsOff()
        rule.onNodeWithText("Optional. Turn on if you don't use a VPN.").assertExists()
        capture("x-tor-off")
        rule.onNodeWithTag(sw).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(sw).assertIsOn()
        assertTrue(flow.value.extraBridges[BridgeKind.X]?.useTorProxy == true)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineBridgeSignInW411Test : KeylineBridgeSignInBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h700dp-night-xhdpi")
class KeylineBridgeSignInW320Test : KeylineBridgeSignInBase()

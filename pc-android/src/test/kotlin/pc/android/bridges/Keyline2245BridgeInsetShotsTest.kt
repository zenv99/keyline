package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.ShadowKeystoreSeedWrapper
import pc.android.bridges.store.KeystoreBridgeCipher
import pc.android.phonelinkentry.PhoneLinkEntry
import pc.android.KeylineSamples
import pc.android.home.CallsTab
import pc.android.home.ChatRowsList
import pc.android.home.ContactsTab
import pc.android.home.HomeTab
import pc.android.home.KeylineHomeScreen
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.NumbersTab
import pc.android.home.ProfileQrSheet
import pc.android.home.ProfileSheetTab
import pc.android.home.SettingsActions
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import java.io.File

/** 2.2.45: bridged screens opened from Add contact and Settings, with simulated status bar, larger cutout, navigation bar and keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi", shadows = [ShadowKeystoreSeedWrapper::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Keyline2245BridgeInsetShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it) }
        ?: File(System.getProperty("java.io.tmpdir"), "keyline-inset-shots")).apply { mkdirs() }
    private val log = File(out, "measurements.txt")
    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()
    private val cutout get() = (64 * d).toInt()   // cutout taller than the status bar
    private val nav get() = (24 * d).toInt()
    private val ime get() = (300 * d).toInt()

    private fun simulateInsets(imePx: Int) {
        val b = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, cutout, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, nav))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
            .setVisible(WindowInsetsCompat.Type.ime(), imePx > 0)
        rule.runOnUiThread {
            val wi = b.build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun originY(): Float {
        val loc = IntArray(2)
        rule.runOnUiThread { rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).getLocationInWindow(loc) }
        return loc[1].toFloat()
    }

    private fun capture(name: String, imePx: Int) {
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, status * 0.68f, paint)
        c.drawText("100%", bmp.width - 50 * d, status * 0.68f, paint)
        // Camera cutout marker, reaching below the status bar.
        c.drawCircle(bmp.width / 2f, cutout / 2f, cutout / 2f - 4f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(0, 0, 0) })
        val edge = android.graphics.Paint().apply { color = android.graphics.Color.argb(120, 255, 80, 80); strokeWidth = 2f }
        c.drawLine(0f, status.toFloat(), bmp.width.toFloat(), status.toFloat(), edge)
        val cut = android.graphics.Paint().apply { color = android.graphics.Color.argb(160, 255, 200, 0); strokeWidth = 2f }
        c.drawLine(0f, cutout.toFloat(), bmp.width.toFloat(), cutout.toFloat(), cut)
        if (imePx > 0) {
            c.drawRect(0f, (bmp.height - imePx).toFloat(), bmp.width.toFloat(), bmp.height.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(200, 40, 44, 54) })
            c.drawText("Keyboard (simulated)", 16 * d, bmp.height - imePx + 30 * d, paint)
        } else {
            c.drawRoundRect(bmp.width / 2f - 50 * d, bmp.height - nav / 2f - 2 * d, bmp.width / 2f + 50 * d, bmp.height - nav / 2f + 2 * d, 4f, 4f, paint)
        }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun check(screen: String, headerTag: String, bottomTag: String?, imePx: Int) {
        val o = originY()
        val h = bounds(headerTag)
        val screenH = rule.activity.window.decorView.height
        val top = o + h.top
        val sb = StringBuilder("$screen: header=$headerTag top=$top status=$status cutout=$cutout")
        if (bottomTag != null && has(bottomTag)) {
            val b = o + bounds(bottomTag).bottom
            val limit = if (imePx > 0) screenH - imePx else screenH - nav
            sb.append(" bottom($bottomTag)=$b limit=$limit")
            assertTrue("$screen: $bottomTag goes under the " + (if (imePx > 0) "keyboard" else "navigation bar") + " ($b > $limit)", b <= limit + 1)
        }
        log.appendText(sb.toString() + "\n"); println("MEASURE " + sb)
        assertTrue("$screen: header overlaps the status bar / cutout (top $top < $cutout)", top >= cutout - 1)
    }

    private fun home() {
        PhoneLinkEntry.openRequest.value = false
        rule.setContent {
        KeylineTheme {
            Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color(0xFF0B0F14)) {
                var tab by remember { mutableStateOf(HomeTab.CHATS) }; var q by remember { mutableStateOf("") }
                KeylineHomeScreen(KeylineSamples.me, tab, { tab = it }, q, { q = it }, onProfile = {}, onNewAction = {},
                    chats = { query -> ChatRowsList(KeylineSamples.chats, query, {}, onSearchAction = {}) },
                    calls = { query -> CallsTab(KeylineSamples.calls, KeylineSamples.contacts, query) { _, _ -> } },
                    numbers = { NumbersTab() }, contacts = { query -> ContactsTab(KeylineSamples.contacts, query) }, settings = {})
            }
        }
    }
    }

    private fun openAddContact(platform: String) {
        // The new-action menu animates in, and a previous screen can leave Add contact already open.
        rule.waitUntil(10_000) { has("kl-fab") || has("kl-add-contact") || has("kl-add-contact-" + platform) }
        if (!has("kl-new-add-contact") && !has("kl-add-contact") && !has("kl-add-contact-" + platform) && has("kl-fab")) {
            rule.onNodeWithTag("kl-fab").performClick()
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        try {
            rule.waitUntil(10_000) { has("kl-new-add-contact") || has("kl-add-contact") || has("kl-add-contact-" + platform) }
        } catch (e: Throwable) {
            simulateInsets(0)
            capture("2245-open-add-contact-FAILED", 0)
            throw e
        }
        if (has("kl-new-add-contact")) {
            rule.onNodeWithTag("kl-new-add-contact").performClick()
            rule.waitUntil(10_000) { has("kl-add-contact-" + platform) || has("kl-add-contact") }
        }
        if (has("kl-add-contact-" + platform)) rule.onNodeWithTag("kl-add-contact-" + platform).performClick()
    }

    /** Clear only this Robolectric test store, so linked accounts from an earlier test cannot change Add contact. */
    private fun clearTestBridgeStore() {
        val dir = File(rule.activity.applicationContext.noBackupFilesDir, "pc-bridges")
        dir.listFiles()?.forEach { it.delete() }
        resetBridgeRuntime()
    }

    private fun seed(kind: BridgeKind, id: String, chatId: String) {
        val store = KeystoreBridgeCipher.forContext(rule.activity.applicationContext)
        store.saveAccount(BridgeAccount(id, kind, kind.name, "15550001111", false), "secret")
        store.saveChats(id, listOf(BridgeChat(chatId, id, kind, "Sam", "15559998888", "See you at 6", 2000L, isGroup = false)))
        store.saveMessages(id, chatId, listOf(
            BridgeMessage("m1", chatId, id, kind, "Sam", "Are we still on for dinner?", 1000L, isFromMe = false),
            BridgeMessage("m2", chatId, id, kind, "You", "Yes, on my way now", 1200L, isFromMe = true),
        ))
    }

    /** Drop the process-wide bridges runtime so this test reads its own store, whatever ran before it. */
    private fun resetBridgeRuntime() {
        val f = BridgesRuntime::class.java.getDeclaredField("instance")
        f.isAccessible = true
        f.set(null, null)
    }

    @org.junit.Before fun resetRuntimeBeforeTest() { resetBridgeRuntime() }

    @Test fun setup_screens_from_add_contact() {
        clearTestBridgeStore()
        home()
        for ((p, tag) in listOf("whatsapp" to "kl-wa-warn-back", "signal" to "kl-sig-warn-back", "imessage" to "kl-bb-setup-back")) {
            openAddContact(p)
            try { rule.waitUntil(10_000) { has(tag) } } catch (e: Throwable) {
                simulateInsets(0)
                capture("2245-addcontact-" + p + "-setup-FAILED", 0)
                if (has("kl-add-contact-back")) {
                    val top = originY() + bounds("kl-add-contact-back").top
                    println("MEASURE add-contact " + p + " phone-number header top=" + top + " status=" + status + " cutout=" + cutout)
                }
                throw e
            }
            simulateInsets(0)
            check("add-contact " + p + " setup", tag, null, 0)
            capture("2245-addcontact-" + p + "-setup", 0)
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            rule.waitUntil(5_000) { !has("kl-bridges-root") }
            if (has("kl-add-contact-back")) { rule.onNodeWithTag("kl-add-contact-back").performClick(); rule.waitForIdle() }
            if (has("kl-add-contact")) { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }
        }
    }

    @Test fun conversations_from_add_contact_with_keyboard() {
        clearTestBridgeStore()
        home()
        val cases = listOf(
            Triple("whatsapp", BridgeKind.WHATSAPP, "whatsapp-primary" to "15559998888@s.whatsapp.net"),
            Triple("signal", BridgeKind.SIGNAL, "signal-primary" to "15559998888"),
            Triple("imessage", BridgeKind.IMESSAGE_BLUEBUBBLES, "bluebubbles-primary" to "iMessage;-;+15559998888"),
        )
        for ((p, kind, ids) in cases) {
            seed(kind, ids.first, ids.second)
            openAddContact(p)
            rule.waitUntil(10_000) { has("kl-add-contact-address") }
            simulateInsets(0)
            check("add-contact " + p + " phone-number", "kl-add-contact-back", "kl-add-contact-open", 0)
            capture("2245-addcontact-" + p + "-phone-number", 0)
            rule.onNodeWithTag("kl-add-contact-address").performTextInput("+1 555 999 8888")
            rule.onNodeWithTag("kl-add-contact-open").performClick()
            rule.waitUntil(10_000) { has("kl-bridges-conv-back") }
            rule.onNodeWithTag("kl-bridges-composer").performClick()
            rule.onNodeWithTag("kl-bridges-composer").performTextInput("Hello")
            simulateInsets(0)
            check("add-contact " + p + " conversation", "kl-bridges-conv-back", "kl-bridges-composer", 0)
            capture("2245-addcontact-" + p + "-conversation", 0)
            simulateInsets(ime)
            check("add-contact " + p + " conversation keyboard", "kl-bridges-conv-back", "kl-bridges-composer", ime)
            capture("2245-addcontact-" + p + "-conversation-keyboard", ime)
            simulateInsets(0)
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
        }
    }

    @Test fun settings_bridges_no_double_padding() {
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(KeylineSamples.me, initialTab = ProfileSheetTab.SETTINGS, onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
                    settings = { KeylineSettingsTab(KeylineSamples.settings, SettingsActions()) }, onEditProfile = {}) { }
            }
        }
        rule.onNodeWithTag("kl-set-bridges").performScrollTo().performClick()
        rule.waitUntil(10_000) { has("kl-bridges-back") }
        simulateInsets(0)
        val o = originY()
        val sheetTop = o + bounds("kl-profile-sheet").top
        val header = o + bounds("kl-bridges-back").top
        log.appendText("settings bridges hub: sheet content top=$sheetTop header top=$header status=$status cutout=$cutout\n"); println("MEASURE settings sheetTop=$sheetTop header=$header status=$status cutout=$cutout")
        capture("2245-settings-bridges-hub", 0)
        assertTrue("settings bridges header overlaps status bar / cutout", header >= cutout - 1)
        // Double padding would push the header down by about another status bar plus the sheet header.
        assertTrue("settings bridges header has extra (double) top padding: header $header, sheet $sheetTop", header - sheetTop < 260 * d)
    }
}

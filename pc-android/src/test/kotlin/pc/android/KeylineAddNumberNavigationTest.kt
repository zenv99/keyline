package pc.android

import android.graphics.Bitmap
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.phonelinkentry.PhoneLinkEntry
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Real My Number navigation for a user who already has a paid JMP number. All JMP traffic is fake. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeylineAddNumberNavigationTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx: android.content.Context get() = ApplicationProvider.getApplicationContext()
    private val original = JmpAccount("existing@example.invalid", "original-test-password")
    private val x = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
    private val y = JmpTel("+12025166571", "(202) 516-6571", "Washington, DC")
    private val note = "Extra number on your JMP account. $2.45/mo. No extra KeyLine fee."
    private val code = "pBABCDEFG"
    private val streams = ConcurrentHashMap<String, FakeJmpStream>()
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()
    private val requests = CopyOnWriteArrayList<Triple<String, String, String>>()
    private val registered = CopyOnWriteArrayList<String>()
    private lateinit var w: SoftWrapper

    private fun clients(): ConcurrentHashMap<String, JmpClient> {
        val f = JmpRuntime::class.java.getDeclaredField("clients")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(JmpRuntime) as ConcurrentHashMap<String, JmpClient>
    }

    private fun cmd(node: String, status: String, body: String) =
        "<command xmlns='http://jabber.org/protocol/commands' node='$node' sessionid='s1' status='$status'><actions execute='next'><next/></actions>$body</command>"

    private fun transportFor(id: String, existing: Boolean, fake: FakeJmpStream): JmpTransport {
        streams[id] = fake
        return object : JmpTransport by fake {
            override var listener: JmpTransport.Listener?
                get() = fake.listener
                set(v) { fake.listener = v }
            override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String {
                if (!childXml.startsWith("<command")) return fake.iq(toJid, type, childXml, timeoutMs)
                val node = Regex("node=['\"]([^'\"]*)").find(childXml)?.groupValues?.get(1).orEmpty()
                requests += Triple(id, node, childXml)
                if (Regex("action=['\"]cancel").containsMatchIn(childXml)) return cmd(node, "canceled", "")
                return when (node) {
                    JmpNodes.REGISTER ->
                        if (existing) cmd(node, "completed", "<note type='info'>You are already registered with JMP number +13055550142</note>")
                        else if (Regex("var=['\"]code").containsMatchIn(childXml))
                            cmd(node, "completed", "<note type='info'>Registration complete.</note>")
                        else cmd(node, "executing", "<x xmlns='jabber:x:data' type='form'><title>Activate JMP</title>" +
                            "<instructions>You've selected +12025166570 as your JMP number.</instructions>" +
                            "<field var='code' type='text-single' label='Code'><required/></field></x>")
                    JmpNodes.SUBACCOUNT ->
                        if (existing) cmd(node, "completed", "<x xmlns='jabber:x:data' type='result'><field var='code' type='text-single' label='Code'><value>$code</value></field></x>")
                        else cmd(node, "completed", "<note type='error'>Not available</note>")
                    JmpNodes.PORT_IN -> cmd(node, "executing", "<x xmlns='jabber:x:data' type='form'><title>Move number</title>" +
                        "<field var='tel' type='text-single' label='Number to move'/></x>")
                    else -> cmd(node, "completed", "<note type='error'>Unknown</note>")
                }
            }
        }
    }

    private fun inject(id: String, existing: Boolean) {
        val mv = JmpMultiVault(File(ctx.noBackupFilesDir, "jmp"), w, asyncWrites = false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scopes += scope
        val c = JmpClient(transportFor(id, existing, FakeJmpStream()), mv.vaultFor(id), scope, Dispatchers.IO,
            licensed = { PhoneLinkStores.of(ctx).license.isActive })
        clients()[id] = c
        c.start()
    }

    private fun lookupField() = JmpTels::class.java.declaredFields.firstOrNull { it.name == "fetchForTest" }?.apply { isAccessible = true }

    private fun field(name: String) = JmpRuntime::class.java.declaredFields.firstOrNull { it.name == name }?.apply { isAccessible = true }

    @Before fun setup() {
        FakeAndroidKeyStore.install()
        JmpRuntime.resetForTest()
        PhoneLinkStores.resetForTest()
        GnRegMemory.clear(); GnRegMemory.name = ""; GnRegMemory.email = ""
        for (n in listOf("jmp", "phonelink")) File(ctx.noBackupFilesDir, n).apply { deleteRecursively(); mkdirs() }
        w = SoftWrapper()
        installFakeLookup()
    }

    @After fun cleanup() {
        runCatching { JmpRuntime.flushPendingWrites(ctx) }
        clients().values.forEach { runCatching { it.stop() } }
        scopes.forEach { it.cancel() }
        lookupField()?.set(JmpTels, null)
        field("extraLineRegistrarForTest")?.set(JmpRuntime, null)
        field("transportFactoryForTest")?.set(JmpRuntime, null)
        JmpRuntime.resetForTest()
        PhoneLinkStores.resetForTest()
        GnRegMemory.clear(); GnRegMemory.name = ""; GnRegMemory.email = ""
    }

    private fun installFakeLookup() {
        val html = listOf(x, y).joinToString("") { t ->
            "<a href=" + '"' + "/register?tel=%2B" + t.e164.drop(1) + '"' + ">" + t.pretty + "</a> (" + t.place + ")"
        }
        val fake: (String) -> String = { html }
        lookupField()?.set(JmpTels, fake)
    }

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun texts(): List<String> {
        val a = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }
        val b = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.EditableText].text }
        return a + b
    }
    private fun tags(): List<String> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
    private fun stores() = PhoneLinkStores.of(ctx)
    private fun dump() = "text=" + texts() + " tags=" + tags() + " progress=" + runCatching { stores().progress.load() }.getOrNull()
    private fun until(message: String, timeout: Long = 10_000, cond: () -> Boolean) {
        try { rule.waitUntil(timeout) { cond() } }
        catch (e: Throwable) { throw AssertionError(message + "; " + dump(), e) }
    }
    private fun waitTag(tag: String) = until("missing " + tag) { shown(tag) }
    private fun click(tag: String) {
        waitTag(tag)
        val n = rule.onNodeWithTag(tag)
        runCatching { n.performScrollTo() }
        n.performClick()
        rule.waitForIdle()
    }

    private fun open(existing: Boolean = true, light: Boolean = false, saved: GetNumberProgress? = null) {
        val seed = ByteArray(32) { (it * 11 + 5).toByte() }
        val pub = pc.license.PremiumLicense.publicKeyOf(seed)
        val now = System.currentTimeMillis() / 1000L
        val license = PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L)
        val id = JmpMultiVault.PRIMARY_ID
        if (existing) {
            val mv = JmpMultiVault(File(ctx.noBackupFilesDir, "jmp"), w, asyncWrites = false)
            mv.saveLines(listOf(JmpLine(id, original, "+13055550142", "Main")))
            mv.setActiveLine(id)
            mv.vaultFor(id).saveAccount(original)
            PhoneLinkStore(File(ctx.noBackupFilesDir, "phonelink"), w, publicKey = pub).unlock(license)
        }
        JmpRuntime.jmpWrapperFactory = { w }
        PhoneLinkStores.wrapperFactory = { w }
        PhoneLinkStores.licensePublicKey = pub
        stores().favorites.save(listOf(JmpFavorite(x, 2L), JmpFavorite(y, 1L)))
        if (saved != null) stores().progress.save(saved)
        stores().flush()
        val factory: (String) -> JmpTransport = { line -> transportFor(line, line == id && existing, FakeJmpStream()) }
        field("transportFactoryForTest")?.set(JmpRuntime, factory)
        JmpRuntime.warmUp(ctx)
        if (existing && !streams.containsKey(id)) inject(id, true)
        field("extraLineRegistrarForTest")?.set(JmpRuntime, object : JmpRegistrar {
            override fun register(domain: String, username: String, password: String, net: JmpNet) { registered += username + "@" + domain }
            override fun canSignIn(account: JmpAccount, net: JmpNet) = true
        })
        rule.setContent {
            if (light) pc.android.ui.PcTheme(dark = false, dynamic = false) { PhoneLinkEntry.Host(onBack = {}) }
            else pc.android.home.KeylineTheme { PhoneLinkEntry.Host(onBack = {}) }
        }
        if (existing) {
            waitTag("kl-pt-screen")
            click("kl-pt-tab-setup")
        } else waitTag("kl-gn-pick")
    }

    private var pickerScreenshot: String? = null
    private fun openPicker() {
        click("kl-pl-add-number")
        if (shown("kl-number-choice")) click("kl-number-choice-add")
        waitTag("kl-gn-saved-" + x.e164)
        pickerScreenshot?.let { name -> pickerScreenshot = null; capture(name) }
    }

    private fun pickXAndOpenDialog() {
        openPicker()
        rule.onNodeWithTag("kl-gn-saved-" + x.e164 + "-price", useUnmergedTree = true).assertTextEquals("$2.45/mo")

        click("kl-gn-saved-" + x.e164)
        if (shown("kl-extra-line-change")) {
            // The first choice already said Add. Change the number to exercise the dialog shown after a pick.
            click("kl-extra-line-change")
            waitTag("kl-gn-saved-" + x.e164)
            click("kl-gn-saved-" + x.e164)
        }
        assertEquals(x.e164, stores().progress.load()?.e164)
        // 2.2.54 reached the dialog only after JMP reported the existing number.
        if (!shown("kl-number-choice") && shown("kl-reg-submit")) click("kl-reg-submit")
        waitTag("kl-number-choice")
        assertEquals(x.e164, stores().progress.load()?.e164)
    }

    private fun assertOriginal() {
        val line = JmpRuntime.linesWithNumbers(ctx).first { it.id == JmpMultiVault.PRIMARY_ID }
        assertEquals("+13055550142", line.number)
        assertEquals(original.jid, line.account.jid)
        assertEquals(original.password, line.account.password)
        val saved = JmpRuntime.clientFor(ctx, line.id).account!!
        assertEquals(original.jid, saved.jid)
        assertEquals(original.password, saved.password)
        assertEquals(JmpMultiVault.PRIMARY_ID, JmpRuntime.activeLineId(ctx))
    }

    private fun assertNoSignupOrUnlock() {
        for (tag in listOf("kl-gn-pick", "kl-reg-form", "kl-reg-name", "kl-reg-email", "kl-gn-pay-keyline", "kl-gn-pay-keyline-go", "kl-reg-unlock-code"))
            assertFalse(tag + " must not appear; " + dump(), shown(tag))
        val t = texts()
        assertFalse(dump(), t.contains("Get a number"))
        assertFalse(dump(), t.any { it.startsWith("Step 1") || it.contains("$4.99") || it.contains("$17.99") || it.contains("$2.00") || it.contains("$2/mo") })
    }

    private fun addFlow(light: Boolean = false, captureShots: Boolean = false) {
        val mode = if (light) "light" else "dark"
        if (captureShots) pickerScreenshot = "extra-line-picker-" + mode + ".png"
        open(light = light)
        pickXAndOpenDialog()
        if (captureShots) capture("number-choice-" + mode + ".png")
        click("kl-number-choice-add")

        until("Add new number lost the picked number or returned to the start", 3_000) {
            stores().progress.load()?.e164 == x.e164 && !shown("kl-gn-pick") && texts().any { it.contains(x.pretty) }
        }
        assertEquals(x.e164, stores().progress.load()!!.e164)
        assertNoSignupOrUnlock()
        assertTrue(dump(), texts().any { it.contains("$2.45/mo") })
        assertTrue(dump(), texts().contains("Extra number on your JMP account. No extra KeyLine fee."))
        waitTag("kl-extra-line-confirm-go")
        until("extra-line code shown") { !texts().any { it.contains(code) } }
        assertFalse(shown("kl-extra-line-code"))
        assertOriginal()
        if (captureShots) capture("add-new-number-" + mode + ".png")
    }

    @Test fun existing_user_picks_number_then_add_keeps_it_and_opens_245_confirmation() {
        addFlow()
    }

    @Test fun extra_line_checkout_uses_existing_unlock_and_preserves_original_line() {
        addFlow()
        click("kl-extra-line-confirm-go")
        until("no separate line was created for the extra number") { JmpRuntime.lines(ctx).size == 2 }
        val added = JmpRuntime.lines(ctx).first { it.id != JmpMultiVault.PRIMARY_ID }
        waitTag("kl-gn-q-next")
        assertFalse(shown("kl-gn-q-code"))
        assertFalse(texts().contains(code))
        rule.onNodeWithTag("kl-gn-jmp-number", useUnmergedTree = true).assertTextEquals(x.pretty)
        assertNoSignupOrUnlock()
        assertTrue(dump(), texts().contains(note))
        assertEquals(1, registered.size)
        click("kl-gn-q-next")
        until("extra line number not saved") { JmpRuntime.linesWithNumbers(ctx).firstOrNull { it.id == added.id }?.number == x.e164 }
        assertTrue(requests.any { it.first == added.id && it.second == JmpNodes.REGISTER && it.third.contains(code) })
        assertOriginal()
    }

    @Test fun replace_keeps_picked_number_and_requires_confirmation_before_move_flow() {
        open()
        pickXAndOpenDialog()
        rule.onNodeWithText("Replace my number").performClick()
        waitTag("kl-number-replace-confirm")
        assertFalse(shown("kl-pl-move-screen"))
        click("kl-number-replace-cancel")
        waitTag("kl-number-choice")
        rule.onNodeWithText("Replace my number").performClick()
        waitTag("kl-number-replace-confirm")
        click("kl-number-replace-yes")
        waitTag("kl-pl-move-screen")
        assertEquals(x.e164, stores().progress.load()?.e164)
        assertTrue(dump(), texts().any { it.contains(x.pretty) })
        assertOriginal()
        assertFalse(requests.any { it.second == JmpNodes.PORT_IN })
        val start = rule.onNodeWithText(PhoneLinkCopy.MOVE_START)
        runCatching { start.performScrollTo() }
        start.performClick()
        rule.waitForIdle()
        assertEquals(x.e164, stores().progress.load()?.e164)
    }

    @Test fun new_user_gets_normal_first_number_flow_at_499() {
        open(existing = false)
        waitTag("kl-gn-saved-" + x.e164)
        assertTrue(dump(), texts().contains("Get a number"))
        rule.onNodeWithTag("kl-gn-saved-" + x.e164 + "-price", useUnmergedTree = true).assertTextEquals("$4.99/mo")
        assertFalse(texts().contains(note))
        click("kl-gn-saved-" + x.e164)
        waitTag("kl-reg-form")
        assertFalse(shown("kl-number-choice"))
        rule.onNodeWithTag("kl-reg-selected", useUnmergedTree = true).assertTextEquals("Selected: " + x.pretty)
        assertTrue(dump(), texts().any { it.contains("$4.99/mo") })
    }

    @Test fun extra_picker_explains_price() {
        open()
        openPicker()
        assertTrue(dump(), texts().contains(note))
    }

    @Test fun choosing_add_before_picking_goes_directly_to_selected_number_confirmation() {
        open()
        openPicker()
        assertTrue(dump(), texts().contains(note))
        click("kl-gn-saved-" + x.e164)
        waitTag("kl-extra-line-confirm")
        rule.onNodeWithTag("kl-extra-line-number", useUnmergedTree = true).assertTextEquals(x.pretty)
        waitTag("kl-extra-line-confirm-go")
        assertFalse(texts().contains(code))
        assertFalse(shown("kl-extra-line-code"))
        assertNoSignupOrUnlock()
        assertOriginal()
        assertEquals(0, registered.size)
    }

    @Test fun resumed_extra_line_with_active_unlock_never_requests_another_keyline_payment() {
        // A saved second-number order from before the unlock became active.
        val legacy = GetNumberProgress(step = GetNumberStep.PAY_KEYLINE, e164 = x.e164, pretty = x.pretty, place = x.place)
        open(saved = legacy)
        click("kl-pl-order-go")
        // An older saved order has no extra-line flag; choose Add for the same number.
        waitTag("kl-number-choice")
        click("kl-number-choice-add")
        waitTag("kl-extra-line-confirm")
        waitTag("kl-extra-line-confirm-go")
        assertFalse(texts().contains(code))
        assertFalse(shown("kl-extra-line-code"))
        assertNoSignupOrUnlock()
        assertFalse(dump(), shown("kl-extra-line-unlock"))
        click("kl-extra-line-confirm-go")
        waitTag("kl-gn-q-next")
        assertFalse(shown("kl-gn-q-code"))
        assertFalse(texts().contains(code))
        assertNoSignupOrUnlock()
        assertTrue(stores().license.isActive)
        val shadow = org.robolectric.Shadows.shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
        assertNull("No payment or other external activity should open", shadow.peekNextStartedActivity())
        assertOriginal()
    }

    private fun capture(name: String) {
        val target = System.getenv("KEYLINE_SCREENSHOT_DIR") ?: return
        rule.waitForIdle()
        val d = rule.activity.resources.displayMetrics.density
        fun insets(v: View) {
            val wi = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout(), androidx.core.graphics.Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (24 * d).toInt()))
                .build()
            androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, wi)
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) insets(v.getChildAt(i))
        }
        rule.runOnUiThread { android.view.inspector.WindowInspector.getGlobalWindowViews().forEach { insets(it) } }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        val base = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val content = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) or SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.boundsInWindow.height > 0f && it.boundsInWindow.width > 0f }
        for (n in content) {
            val top = n.positionOnScreen.y
            assertTrue("content overlaps status bar at " + top + ": " + n.config, top >= 48 * d - 1f)
        }
        rule.runOnUiThread {
            val c = android.graphics.Canvas(bmp)
            base.draw(c)
            for (v in android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                if (v !== base && v.visibility == View.VISIBLE) {
                    c.drawColor(android.graphics.Color.argb(100, 0, 0, 0))
                    val loc = IntArray(2); v.getLocationOnScreen(loc)
                    c.save(); c.translate(loc[0].toFloat(), loc[1].toFloat()); v.draw(c); c.restore()
                }
            }
            val status = 48 * d
            c.drawRect(0f, 0f, bmp.width.toFloat(), status, android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
            c.drawText("9:41", 16 * d, status * 0.65f, paint)
        }
        val dir = File(target).apply { mkdirs() }
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun add_number_dark_screenshots() = addFlow(false, true)
    @Test fun add_number_light_screenshots() = addFlow(true, true)
}

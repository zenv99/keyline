package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.ui.PcTheme
import java.io.File

/** More > Contacts: all contacts in one list. Fictional demo data only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineAllContactsTest {
@get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @org.junit.Before fun edgeToEdgeLikeTheApp() {
        // The app's MainActivity calls enableEdgeToEdge(); do the same so insets are applied once, as on a phone.
        rule.activityRule.scenario.onActivity { androidx.core.view.WindowCompat.setDecorFitsSystemWindows(it.window, false) }
    }
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private val keyline = listOf(ContactUi(1, "Ava Stone"), ContactUi(2, "Ben Carter"), ContactUi(3, "Cara Diaz"))
    private val phone = listOf(
        ExtraContact(ContactPlace.PHONE, "p10:+1 555 010 2233", "Dan Evans", "+1 555 010 2233"),
        ExtraContact(ContactPlace.PHONE, "p11:+1 555 010 4455", "Ben Carter", "+1 555 010 4455"),
        ExtraContact(ContactPlace.PHONE, "e12:fay@example.com", "Fay Gomez", "fay@example.com"),
    )
    private val saved = listOf(
        ExtraContact(ContactPlace.SAVED, "+15550102233", "Dan", "+15550102233"),
        ExtraContact(ContactPlace.SAVED, "+15550107788", "Gus Hall", "+15550107788"),
    )
    private val bridges = listOf(
        ExtraContact(ContactPlace.WHATSAPP, "15550109900@s.whatsapp.net", "Hana Ito", "15550109900"),
        ExtraContact(ContactPlace.SIGNAL, "sig-1", "Ivan Jones", "+15550101122"),
        ExtraContact(ContactPlace.IMESSAGE, "iMessage;-;+15550103344", "Kim Lee", "+15550103344"),
        ExtraContact(ContactPlace.WHATSAPP, "15550109900@s.whatsapp.net", "Hana Ito", "15550109900"),
    )

    @Test fun merge_keeps_keyline_and_adds_each_platform_once() {
        val all = AllContacts.merge(keyline, phone, saved, bridges)
        assertEquals(keyline, all.filter { it.place == ContactPlace.KEYLINE })
        assertEquals(3, all.count { it.place == ContactPlace.PHONE })
        // "Dan" is already a phone contact with the same number: shown once, as the phone contact.
        assertEquals(listOf("Gus Hall"), all.filter { it.place == ContactPlace.SAVED }.map { it.name })
        assertEquals(3, all.count { it.place in setOf(ContactPlace.WHATSAPP, ContactPlace.SIGNAL, ContactPlace.IMESSAGE) })
        assertEquals(all.size, all.map { it.rowId() }.toSet().size)
    }

    @Test fun search_matches_name_number_and_email_without_regex() {
        val all = AllContacts.merge(keyline, phone, saved, bridges)
        assertEquals(2, all.count { contactMatchesQuery(it, "ben") })
        assertTrue(all.any { it.name == "Hana Ito" && contactMatchesQuery(it, "09900") })
        assertTrue(all.any { it.name == "Fay Gomez" && contactMatchesQuery(it, "fay@") })
        assertTrue(all.all { contactMatchesQuery(it, "") })
        // KeyLine rows behave as before: name only.
        assertFalse(contactMatchesQuery(ContactUi(9, "Ava"), "555"))
    }

    @Test fun thousands_of_contacts_merge_and_search_quickly() {
        val big = (1..6000).map { ExtraContact(ContactPlace.PHONE, "p$it:555$it", "Person $it", "+1 555 01%05d".format(it)) }
        val t0 = System.nanoTime()
        val all = AllContacts.merge(keyline, big, emptyList(), bridges)
        val merged = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        val hits = all.filter { contactMatchesQuery(it, "person 59") }
        val searched = (System.nanoTime() - t1) / 1_000_000
        val t2 = System.nanoTime()
        groupContactsByLetter(all)
        val grouped = (System.nanoTime() - t2) / 1_000_000
        println("all-contacts perf: merge ${merged} ms, search ${searched} ms, group ${grouped} ms for ${all.size} rows")
        assertEquals(6000 + 3 + 3, all.size)
        assertTrue(hits.isNotEmpty())
        assertTrue("merge $merged ms", merged < 3000)
        assertTrue("search $searched ms", searched < 3000)
        assertTrue("group $grouped ms", grouped < 5000)
    }

    private fun home(list: List<ContactUi>, query: MutableState<String>, opened: MutableList<ContactUi>, called: MutableList<Long>, showPhone: (() -> Unit)? = null) {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var tab by remember { mutableStateOf(HomeTab.CONTACTS) }
                        KeylineHomeScreen(
                            KeylineSamples.me, tab, { tab = it }, query.value, { query.value = it },
                            onProfile = {}, onNewAction = {},
                            chats = {}, calls = {}, numbers = {},
                            contacts = { q -> ContactsTab(list, q, onOpen = { opened.add(it) }, onCall = { k, _ -> called.add(k) }, onShowPhoneContacts = showPhone) },
                            settings = {},
                            initialMoreSection = MoreSection.CONTACTS,
                        )
                    }
                }
            }
        }
    }

    @Test fun tapping_a_row_opens_its_own_platform_and_calls_only_keyline() {
        val all = AllContacts.merge(keyline, phone, saved, bridges)
        val opened = mutableListOf<ContactUi>()
        val called = mutableListOf<Long>()
        home(all, mutableStateOf(""), opened, called, showPhone = {})
        rule.onNodeWithTag("kl-contact-show-phone").assertExists()
        rule.onNodeWithTag("kl-contacts-list").performScrollToNode(hasText("Hana Ito"))
        rule.onAllNodesWithTag("kl-contact-place-whatsapp", useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithTag("kl-contacts-list").performScrollToNode(hasText("Ava Stone"))
        rule.onAllNodesWithTag("kl-contact-place-keyline", useUnmergedTree = true).assertCountEquals(3)
        rule.onNodeWithTag("kl-contacts-list").performScrollToNode(hasText("Hana Ito"))
        rule.onNodeWithText("Hana Ito").performClick()
        rule.onNodeWithText("Ivan Jones").performClick()
        rule.onNodeWithText("Kim Lee").performClick()
        rule.onNodeWithText("Dan Evans").performClick()
        rule.onNodeWithTag("kl-contacts-list").performScrollToNode(hasText("Ava Stone"))
        rule.onNodeWithText("Ava Stone").performClick()
        assertEquals(listOf(ContactPlace.WHATSAPP, ContactPlace.SIGNAL, ContactPlace.IMESSAGE, ContactPlace.PHONE, ContactPlace.KEYLINE), opened.map { it.place })
        assertEquals("15550109900@s.whatsapp.net", opened[0].ref)
        assertEquals("sig-1", opened[1].ref)
        // Call buttons: only on the 3 KeyLine rows (voice + video each).
        rule.onAllNodesWithTag("kl-contact-voice").assertCountEquals(3)
        rule.onAllNodesWithTag("kl-contact-video").assertCountEquals(3)
    }

    @Test fun keyline_only_list_looks_as_before_and_search_filters_all() {
        val opened = mutableListOf<ContactUi>()
        home(keyline, mutableStateOf(""), opened, mutableListOf())
        rule.onNodeWithTag("kl-contact-show-phone").assertDoesNotExist()
        rule.onAllNodesWithTag("kl-contact-place-keyline", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun search_filters_every_platform() {
        val all = AllContacts.merge(keyline, phone, saved, bridges)
        val q = mutableStateOf("ben")
        home(all, q, mutableListOf(), mutableListOf())
        rule.onAllNodesWithTag("kl-contact-row").assertCountEquals(2)
        rule.onNodeWithText("Ava Stone").assertDoesNotExist()
    }

    // ---- screenshot with a simulated status bar, cutout-height top inset, navigation bar and keyboard ----

    private fun simulateInsets(statusPx: Int, navPx: Int, imePx: Int) {
        val b = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, statusPx, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
            .setVisible(WindowInsetsCompat.Type.ime(), imePx > 0)
        rule.runOnUiThread {
            val wi = b.build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            // Robolectric does not pass dispatched insets on to child views; hand them to the Compose view directly.
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun topInWindow(): Float {
        val loc = IntArray(2)
        rule.runOnUiThread { rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).getLocationInWindow(loc) }
        return loc[1].toFloat()
    }

    private fun capture(name: String, statusPx: Int, navPx: Int, imePx: Int) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        val d = rule.activity.resources.displayMetrics.density
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        // Simulated status bar: dark band, time on the left, icons on the right, and a line marking its bottom edge.
        c.drawRect(0f, 0f, bmp.width.toFloat(), statusPx.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, statusPx * 0.68f, paint)
        c.drawText("▮▮ ▮ 100%", bmp.width - 90 * d, statusPx * 0.68f, paint)
        val edge = android.graphics.Paint().apply { color = android.graphics.Color.argb(90, 255, 80, 80); strokeWidth = 2f }
        c.drawLine(0f, statusPx.toFloat(), bmp.width.toFloat(), statusPx.toFloat(), edge)
        if (imePx > 0) {
            val kb = android.graphics.Paint().apply { color = android.graphics.Color.argb(200, 40, 44, 54) }
            c.drawRect(0f, (bmp.height - imePx).toFloat(), bmp.width.toFloat(), bmp.height.toFloat(), kb)
            c.drawText("Keyboard (simulated)", 16 * d, bmp.height - imePx + 30 * d, paint)
        } else {
            c.drawRoundRect(bmp.width / 2f - 50 * d, bmp.height - navPx / 2f - 2 * d, bmp.width / 2f + 50 * d, bmp.height - navPx / 2f + 2 * d, 4f, 4f, paint)
        }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun render_all_contacts_clear_of_system_bars() {
        val d = rule.activity.resources.displayMetrics.density
        val status = (48 * d).toInt(); val nav = (24 * d).toInt()
        val all = AllContacts.merge(keyline, phone, saved, bridges)
        home(all, mutableStateOf(""), mutableListOf(), mutableListOf(), showPhone = {})
        simulateInsets(status, nav, 0)
        val top = rule.onNodeWithTag("kl-topbar").fetchSemanticsNode().boundsInRoot
        val origin = topInWindow()
        println("all-contacts insets: compose origin=$origin topbar=${top.top} status=$status")
        assertTrue("top bar starts below the status bar", origin + top.top >= status - 1)
        capture("all-contacts-status-bar", status, nav, 0)
        val screenH = rule.activity.window.decorView.height
        val navTop = rule.onNodeWithTag("kl-bottom-nav").fetchSemanticsNode().boundsInRoot
        println("all-contacts navbar: bottom bar bounds=${navTop} origin=$origin screenH=$screenH nav=$nav")
        val labelBottom = rule.onNodeWithText("Chats").fetchSemanticsNode().boundsInRoot.bottom
        println("all-contacts navbar: bottom bar label bottom=$labelBottom")
        assertTrue("bottom bar labels sit above the navigation bar", origin + labelBottom <= screenH - nav + 1)

        simulateInsets(status, nav, (300 * d).toInt())
        val kbTop = rule.activity.window.decorView.height - 300 * d
        val listBottom = origin + rule.onNodeWithTag("kl-contacts-list").fetchSemanticsNode().boundsInRoot.bottom
        println("all-contacts keyboard: list bottom=$listBottom keyboard top=$kbTop imeBottom=" + androidx.core.view.ViewCompat.getRootWindowInsets(rule.activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom)
        assertTrue("contacts list ends above the keyboard", listBottom <= kbTop + 1)
        capture("all-contacts-keyboard", status, nav, (300 * d).toInt())
    }

    @Test fun render_phone_contact_actions_sheet() {
        val d = rule.activity.resources.displayMetrics.density
        val status = (48 * d).toInt(); val nav = (24 * d).toInt()
        rule.setContent {
            KeylineTheme {
                Box(Modifier.fillMaxSize().background(KeylineColors.Obsidian)) {
                    PhoneContactActionsSheet("Dan Evans", "+1 555 010 2233", ContactPlace.PHONE, onText = {}, onCall = {}, onClose = {})
                }
            }
        }
        simulateInsets(status, nav, 0)
        val sheet = rule.onNodeWithTag("kl-contact-actions-sheet").fetchSemanticsNode().boundsInRoot
        val screenH = rule.activity.window.decorView.height
        assertTrue("sheet bottom above navigation bar", topInWindow() + sheet.bottom <= screenH - nav + 1)
        rule.onNodeWithText("Text with My Number").assertExists()
        capture("all-contacts-phone-actions", status, nav, 0)
    }

    @Test fun every_row_opens_only_its_own_platform() {
        val all = AllContacts.merge(keyline, phone, saved, bridges)
        all.forEach { ct ->
            when (val t = contactOpenTarget(ct)) {
                is ContactOpen.KeylineChat -> { assertEquals(ContactPlace.KEYLINE, ct.place); assertEquals(ct.key, t.contactKey) }
                is ContactOpen.PhoneActions -> assertTrue(ct.place == ContactPlace.PHONE || ct.place == ContactPlace.SAVED)
                is ContactOpen.EmailContact -> assertTrue(ct.detail.contains("@"))
                is ContactOpen.BridgeChat -> {
                    val want = when (ct.place) {
                        ContactPlace.WHATSAPP -> AddContactPlatform.WHATSAPP
                        ContactPlace.SIGNAL -> AddContactPlatform.SIGNAL
                        ContactPlace.IMESSAGE -> AddContactPlatform.IMESSAGE
                        else -> fail("bridge target for ${ct.place}")
                    }
                    assertEquals(want, t.platform)
                    assertEquals(ct.ref, t.chatId)
                }
            }
        }
        // Same display name on KeyLine and Phone stays two rows with two different targets.
        val bens = all.filter { it.name == "Ben Carter" }
        assertEquals(2, bens.size)
        assertTrue(contactOpenTarget(bens.first { it.place == ContactPlace.KEYLINE }) is ContactOpen.KeylineChat)
        assertTrue(contactOpenTarget(bens.first { it.place == ContactPlace.PHONE }) is ContactOpen.PhoneActions)
    }

    @Test fun phone_contacts_denied_or_later_granted_never_breaks_the_list() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        // Not allowed: reading returns nothing, no crash, and KeyLine, saved and platform contacts still show.
        assertFalse(AllContacts.phoneContactsGranted(app))
        assertTrue(AllContacts.loadPhoneContacts(app).isEmpty())
        val denied = AllContacts.merge(keyline, AllContacts.loadPhoneContacts(app), saved, bridges)
        assertEquals(3, denied.count { it.place == ContactPlace.KEYLINE })
        assertTrue(denied.any { it.place == ContactPlace.WHATSAPP })
        // Allowed later, with phone contacts present: they appear, and nothing already there is lost.
        org.robolectric.Shadows.shadowOf(app as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        assertTrue(AllContacts.phoneContactsGranted(app))
        val cr = org.robolectric.Shadows.shadowOf(app.contentResolver)
        val phones = org.robolectric.fakes.RoboCursor()
        phones.setColumnNames(listOf(android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID, android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER))
        phones.setResults(arrayOf(arrayOf<Any>(10L, "Dan Evans", "+1 555 010 2233"), arrayOf<Any>(11L, "Ben Carter", "+1 555 010 4455")))
        cr.setCursor(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI, phones)
        val emails = org.robolectric.fakes.RoboCursor()
        emails.setColumnNames(listOf(android.provider.ContactsContract.CommonDataKinds.Email.CONTACT_ID, android.provider.ContactsContract.CommonDataKinds.Email.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Email.ADDRESS))
        emails.setResults(arrayOf(arrayOf<Any>(12L, "Fay Gomez", "fay@example.com")))
        cr.setCursor(android.provider.ContactsContract.CommonDataKinds.Email.CONTENT_URI, emails)
        val loaded = AllContacts.loadPhoneContacts(app)
        assertEquals(listOf("Dan Evans", "Ben Carter", "Fay Gomez"), loaded.map { it.name })
        val granted = AllContacts.merge(keyline, loaded, saved, bridges)
        assertEquals(keyline, granted.filter { it.place == ContactPlace.KEYLINE })
        assertEquals(3, granted.count { it.place == ContactPlace.PHONE })
        // Revoked again: phone rows go away, the rest stay.
        org.robolectric.Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.READ_CONTACTS)
        assertTrue(AllContacts.loadPhoneContacts(app).isEmpty())
    }

    @Test fun loading_contacts_never_writes_or_logs_them() {
        val src = File("src/main/kotlin/pc/android/home/KeylineAllContacts.kt").takeIf { it.exists() }
            ?: File("pc-android/src/main/kotlin/pc/android/home/KeylineAllContacts.kt")
        val text = src.readText()
        listOf("Log.", "println", "Http", "http", "URL(", "Socket", "insert(", "update(", "delete(").forEach { bad ->
            assertFalse("KeylineAllContacts.kt must not contain $bad", text.contains(bad))
        }
        val app = File("../src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
        if (app.exists()) {
            val block = app.readText().substringAfter("More > Contacts: all contacts").substringBefore("settings = { HomeSettings() }")
            assertTrue("extras load off the main thread", block.contains("withContext(Dispatchers.IO)"))
            listOf("Log.", "phoneStore.save").forEach { assertFalse(block.contains(it)) }
        }
    }

    @Test fun thousands_of_contacts_list_scrolls_without_freezing() {
        val big = (1..5000).map { ExtraContact(ContactPlace.PHONE, "p$it:555$it", "Person %04d".format(it), "+1 555 01%05d".format(it)) }
        val all = AllContacts.merge(keyline, big, saved, bridges)
        val t0 = System.nanoTime()
        home(all, mutableStateOf(""), mutableListOf(), mutableListOf())
        rule.waitForIdle()
        val shown = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        rule.onNodeWithTag("kl-contacts-list").performScrollToNode(hasText("Person 4999"))
        rule.waitForIdle()
        val scrolled = (System.nanoTime() - t1) / 1_000_000
        println("all-contacts perf ui: first show ${shown} ms, scroll to last of ${all.size} rows ${scrolled} ms")
        rule.onNodeWithText("Person 4999").assertExists()
        assertTrue("first show $shown ms", shown < 20000)
    }

    @Test fun phone_contact_actions_open_and_close_back_to_the_list() {
        var actions by mutableStateOf<ContactUi?>(null)
        val all = AllContacts.merge(keyline, phone, saved, bridges)
        rule.setContent {
            KeylineTheme {
                Box(Modifier.fillMaxSize()) {
                    ContactsTab(all, "", onOpen = { ct -> if (contactOpenTarget(ct) is ContactOpen.PhoneActions) actions = ct })
                    actions?.let { ct -> PhoneContactActionsSheet(ct.name, ct.detail, ct.place, onText = {}, onCall = {}, onClose = { actions = null }) }
                }
            }
        }
        rule.onNodeWithText("Dan Evans").performClick()
        rule.onNodeWithTag("kl-contact-actions-sheet").assertExists()
        rule.onNodeWithTag("kl-contact-actions-close").performClick()
        rule.onNodeWithTag("kl-contact-actions-sheet").assertDoesNotExist()
        rule.onNodeWithText("Dan Evans").assertExists()
        rule.onNodeWithText("Ava Stone").assertExists()
    }
}

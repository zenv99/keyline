package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*

/** KeyLine 2.2.18: My Number tab left of Calls, unread badges, number search parsing, register prefill. */
class MyNumberTab2218UnitTest {
    @Test fun badge_text() {
        assertNull(badgeText(0)); assertNull(badgeText(-3))
        assertEquals("1", badgeText(1)); assertEquals("3", badgeText(3)); assertEquals("99", badgeText(99))
        assertEquals("99+", badgeText(100)); assertEquals("99+", badgeText(5000))
    }
    @Test fun tab_order_my_number_directly_left_of_calls() {
        val l = bottomBarLabels(showNumbers = false, showMyNumber = true)
        assertEquals(listOf("My Number", "Calls", "Chats", "More"), l)
        assertEquals(0, l.indexOf("My Number"))
        assertEquals(l.indexOf("Calls") - 1, l.indexOf("My Number"))
        val l5 = bottomBarLabels(showNumbers = true, showMyNumber = true)
        assertEquals(l5.indexOf("Calls") - 1, l5.indexOf("My Number"))
        assertEquals(listOf("Calls", "Chats", "More"), bottomBarLabels(showNumbers = false, showMyNumber = false))
        assertEquals("My Number", PhoneLinkCopy.MY_NUMBER); assertEquals(MY_NUMBER_TAB_LABEL, PhoneLinkCopy.MY_NUMBER)
    }
    private fun t(id: String, th: String, at: Long, out: Boolean = false, st: JmpText.State = if (out) JmpText.State.SENT else JmpText.State.RECEIVED) = JmpText(id, th, out, "x", at, st)
    @Test fun unread_counts_received_after_read_mark() {
        val texts = listOf(t("1", "+15550001", 100), t("2", "+15550001", 200), t("3", "+15550002", 300), t("4", "+15550002", 400, out = true))
        assertEquals(3, JmpUnread.count(texts, emptyMap()))
        assertEquals(2, JmpUnread.count(texts, mapOf(JmpUnread.ALL to 150L)))
        assertEquals(1, JmpUnread.count(texts, mapOf("+15550001" to 200L)))
        assertEquals(0, JmpUnread.count(texts, mapOf("+15550001" to 200L, "+15550002" to 300L)))
        assertEquals(0, JmpUnread.count(texts, mapOf(JmpUnread.ALL to 1000L)))
    }
    @Test fun parses_jmp_number_list() {
        val html = """<ul id="tels"><li><a href="/register?tel=%2B15715125647" target="_top">(571) 512-5647</a> (FAIRFAX, VA)</li>""" +
            """<li><a href="/register?tel=%2B15716253101" target="_top">(571) 625-3101</a> (MARINE CORPS BASE QUANTICO, VA)</li>""" +
            """<li><a href="/register?tel=%2B15715125647" target="_top">(571) 512-5647</a> (FAIRFAX, VA)</li></ul>"""
        val l = JmpTels.parse(html)
        assertEquals(2, l.size)
        assertEquals(JmpTel("+15715125647", "(571) 512-5647", "Fairfax, VA"), l[0])
        assertEquals("Marine Corps Base Quantico, VA", l[1].place)
        assertTrue(JmpTels.parse("<html>nothing</html>").isEmpty())
        assertEquals("https://jmp.chat/tels?q=San+Diego", JmpTels.url(" San Diego "))
        assertFalse(JmpTels.searchable("57")); assertTrue(JmpTels.searchable("571"))
    }
    @Test fun contacts_names_match_by_last_10_digits_and_search() {
        val names = mapOf("5715125647" to "Maya Chen", "2125550100" to "Omar Haddad")
        assertEquals("5715125647", pc.android.phonelink.JmpContacts.key("+1 (571) 512-5647"))
        assertEquals("Maya Chen", pc.android.phonelink.JmpContacts.title("+15715125647", names))
        assertEquals(JmpAddress.pretty("+14155550100"), pc.android.phonelink.JmpContacts.title("+14155550100", names))
        assertEquals("JMP", pc.android.phonelink.JmpContacts.title(JmpAddress.SERVICE_THREAD, names))
        assertEquals(listOf("Omar Haddad" to "2125550100"), pc.android.phonelink.JmpContacts.search(names, "omar"))
        assertEquals(listOf("Maya Chen" to "5715125647"), pc.android.phonelink.JmpContacts.search(names, "571"))
        assertEquals(2, pc.android.phonelink.JmpContacts.search(names, "").size)
    }
    @Test fun prefill_only_fills_empty_number_fields() {
        val f = DataForm("form", fields = listOf(
            FormField("tel", FieldType.TEXT_SINGLE, "Phone number"),
            FormField("note", FieldType.TEXT_SINGLE, "Nickname"),
            FormField("pick", FieldType.LIST_SINGLE, "Choose", options = listOf(FormOption("(571) 512-5648", "+15715125648"), FormOption("(571) 512-5647", "+15715125647")))))
        val v = mutableMapOf<String, List<String>>()
        JmpPrefill.apply(f, "+15715125647", v)
        assertEquals(listOf("+15715125647"), v["tel"]); assertNull(v["note"]); assertEquals(listOf("+15715125647"), v["pick"])
        val kept = mutableMapOf("tel" to listOf("+15550000000"))
        JmpPrefill.apply(f, "+15715125647", kept); assertEquals(listOf("+15550000000"), kept["tel"])
        val none = mutableMapOf<String, List<String>>(); JmpPrefill.apply(f, null, none); assertTrue(none.isEmpty())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class MyNumberTab2218ComposeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun bar(unreadChats: Int, missed: Int, my: Int?, showMy: Boolean = true) = rule.setContent {
        KeylineTheme { KeylineBottomBar(HomeTab.CHATS, {}, unreadChats, missed, showNumbers = false, myNumber = if (showMy) MyNumberTab(my ?: 0) {} else null) }
    }
    @Test fun my_number_is_bottom_left_and_left_of_calls() {
        bar(3, 1, 2)
        val my = rule.onNodeWithTag("kl-tab-my-number").fetchSemanticsNode().boundsInRoot
        val calls = rule.onNodeWithTag("kl-tab-calls").fetchSemanticsNode().boundsInRoot
        val chats = rule.onNodeWithTag("kl-tab-chats").fetchSemanticsNode().boundsInRoot
        assertTrue("My Number is left of Calls", my.right <= calls.left + 0.5f)
        assertTrue("Calls is left of Chats", calls.right <= chats.left + 0.5f)
        rule.onNodeWithText("My Number").assertExists()
    }
    @Test fun badges_show_counts_and_hide_at_zero() {
        bar(3, 1, 0)
        rule.onNodeWithTag("kl-badge-chats", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-badge-calls", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-badge-my-number", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("3", useUnmergedTree = true).assertExists(); rule.onNodeWithText("1", useUnmergedTree = true).assertExists()
    }
    @Test fun badge_caps_at_99_plus() {
        bar(250, 0, 7)
        rule.onNodeWithText("99+", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-badge-calls", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("7", useUnmergedTree = true).assertExists()
    }
    @Test fun no_my_number_tab_without_phone_link() {
        bar(0, 0, null, showMy = false)
        rule.onNodeWithTag("kl-tab-my-number").assertDoesNotExist()
    }
}

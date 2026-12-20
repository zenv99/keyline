package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.JmpMenuLabels
import pc.android.phonelink.PhoneLinkCopy
import java.io.File

/** 2.2.22: no Cheogram / raw XMPP command wording in Phone Link. */
class KeylineZeroCheogram2222Test {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "src/phonelink").isDirectory }

    @Test fun move_guide_has_no_jabber_app_line() {
        assertEquals("Tap Start the move and fill in JMP's form.", PhoneLinkCopy.MOVE_LNP)
        assertFalse(PhoneLinkCopy.MOVE_LNP.contains("cheogram", ignoreCase = true))
    }

    @Test fun no_button_sends_users_to_jmp_chat_to_sign_up() {
        val main = File(root, "src/phonelink/kotlin/pc/android/phonelink")
        for (f in main.walkTopDown().filter { it.extension == "kt" }) {
            val t = f.readText()
            assertFalse(f.name, t.contains("DirectFromJmp("))
            assertFalse(f.name, t.contains("kl-gn-direct"))
            assertFalse(f.name, t.contains("PhoneLinkCopy.GO_JMP"))
            if (f.name != "JmpScreens.kt" && f.name != "PhoneLinkScreens.kt") assertFalse(f.name + " opens jmp.chat", t.contains("open(PhoneLinkCopy.JMP_URL)"))
        }
        // only the small legal "JMP terms" link in the consent line still opens jmp.chat
        val j = File(main, "JmpScreens.kt").readText()
        assertEquals(1, Regex("open\\(PhoneLinkCopy\\.JMP_URL\\)").findAll(j).count())
        assertTrue(j.contains("testTag(\"kl-jmp-terms\")"))
        // 2.2.22 vc458: the fine-print "JMP terms" link on the setup screen also opens jmp.chat, and nothing else there.
        val ps = File(main, "PhoneLinkScreens.kt").readText()
        assertEquals(1, Regex("open\\(PhoneLinkCopy\\.JMP_URL\\)").findAll(ps).count())
        assertTrue(ps.contains("testTag(\"kl-jmp-terms\")"))
        assertFalse(PhoneLinkCopy.STEP2_SUB.contains("browser"))
    }

    @Test fun menu_uses_plain_english_and_hides_raw_command_names() {
        val jmp = listOf(
            "jabber:iq:register" to "Register", "info" to "Show Account Info", "cdrs" to "Show Call Logs",
            "transactions" to "Show Transactions", "configure calls" to "Configure Calls", "ogm" to "Record Voicemail Greeting",
            "top up" to "Buy Account Credit by Credit Card", "lnp" to "Port in your number from another carrier",
            "snikket" to "Launch Snikket Instance", "web-register" to "Initiate Register from Web", "set-port-out-pin" to "Set Port-out PIN")
        val items = JmpMenuLabels.items(jmp)
        val labels = items.map { it.second }
        assertTrue(labels.containsAll(listOf("Billing", "Voicemail")))
        assertFalse(items.any { it.first in listOf("lnp", "configure calls", "jabber:iq:register", "snikket", "web-register") })
        for (l in labels) assertFalse(l, l.any { it.code > 0x2000 } || l == l.lowercase() || jmp.any { it.first == l })
        val screen = File(root, "src/phonelink/kotlin/pc/android/phonelink/JmpScreens.kt").readText()
        assertFalse(screen.contains("PhoneLinkCopy.ALL_COMMANDS"))
        assertFalse(screen.contains("Text(name,"))
    }
}

package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*

/** HOSS 2.2.40 round 2: hidden / BiDi character handling on join (check 3h). Made-up accounts only. */
class Keyline240HossR2JoinTest {
    private fun payload(jid: String, pw: String, num: String, label: String): String {
        val body = listOf(jid, pw, num, label).joinToString("\n")
        val b64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString((body + "\nk" + JmpSharedLine.crcHex(body)).toByteArray(Charsets.UTF_8))
        return "keyline://share-line#v1." + b64
    }

    @Test fun normal_code_round_trips_unchanged() {
        val line = JmpLine("primary", JmpAccount("line1@example.com", "Pw-with space "), "+15555550142", "Front desk")
        val d = JmpSharedLine.decode(JmpSharedLine.encode(line))!!
        assertEquals("Pw-with space ", d.password); assertEquals("line1@example.com", d.bareJid); assertEquals("Front desk", d.label)
    }

    @Test fun password_with_hidden_or_special_characters_is_kept_exactly() {
        for (pw in listOf("a\u200bb", "a\u202eb", " p w ", "a\tb", "p\u00a0w", "pa ss\u2066")) {
            val d = JmpSharedLine.decode(payload("line1@example.com", pw, "+15555550142", "Desk"))
            println("R2 pw code points=" + pw.map { "%04x".format(it.code) } + " -> " + d?.password?.map { "%04x".format(it.code) })
            assertNotNull(d); assertEquals(pw, d!!.password)
        }
    }

    @Test fun hidden_characters_in_number_and_label_are_removed_and_password_untouched() {
        val d = JmpSharedLine.decode(payload("line1@example.com", "Secret-Pw-1", "+1\u202e5555550142", "Desk\u200b\u202eA"))!!
        assertEquals("Secret-Pw-1", d.password)
        assertFalse(d.number.any { Character.getType(it) == Character.FORMAT.toInt() })
        assertFalse(d.label.any { Character.getType(it) == Character.FORMAT.toInt() })
        println("R2 num=" + d.number + " label=" + d.label)
    }

    @Test fun zero_width_characters_inserted_by_a_chat_app_inside_the_code_still_decode() {
        val code = JmpSharedLine.encode(JmpLine("primary", JmpAccount("line1@example.com", "Secret-Pw-1"), "+15555550142", "Desk"))
        val broken = code.substring(0, 20) + "\u200b" + code.substring(20, 40) + "\u2060" + code.substring(40)
        val d = JmpSharedLine.decode(broken)
        assertNotNull("zero-width chars inside the code must not break a valid code", d)
        assertEquals("Secret-Pw-1", d!!.password)
    }

    @Test fun jid_with_hidden_character_is_refused_not_silently_changed() {
        val d = JmpSharedLine.decode(payload("line1\u200b@example.com", "Secret-Pw-1", "", ""))
        assertNull(d)
    }

    @Test fun jid_with_resource_slash_behaviour_recorded() {
        val d = JmpSharedLine.decode(payload("line1@example.com/res", "Secret-Pw-1", "", ""))
        println("R2 jid with /res accepted=" + (d != null) + " bare=" + d?.bareJid)
    }
}

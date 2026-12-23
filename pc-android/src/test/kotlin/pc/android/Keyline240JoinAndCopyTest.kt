package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*

/** 2.2.40 review: hidden characters in a joined line's label and number, and the share warning. Written against the API that 2.2.40 started from. */
class Keyline240JoinAndCopyTest {
    // ---- 6. hidden characters on join
    private fun code(jid: String, pw: String, num: String, label: String) = JmpSharedLine.encode(SharedLineInvite(jid, pw, num, label))
    @Test fun control_and_direction_characters_are_stripped_from_the_label_and_number_but_never_from_the_password() {
        val hidden = "\u202E\u202A\u2066\u200F\u200B\u0007\u0085\u2028\uFEFF"
        val inv = JmpSharedLine.decode(code("line1@example.com", "pass" + "\u202E" + "word", "+1555" + hidden + "5550142", "Front" + hidden + " desk"))!!
        assertEquals("+15555550142", inv.number); assertEquals("Front desk", inv.label)
        assertEquals("the password is exactly what was shared", "pass\u202Eword", inv.password)
    }
    @Test fun a_jid_with_hidden_characters_is_refused() {
        assertNull(JmpSharedLine.decode(code("line1@exam\u202Eple.com", "pw", "+15555550142", "x")))
        assertNull(JmpSharedLine.decode(code("lin\u200Be1@example.com", "pw", "+15555550142", "x")))
    }
    @Test fun a_label_of_only_hidden_characters_becomes_empty() {
        assertEquals("", JmpSharedLine.decode(code("line1@example.com", "pw", "+15555550142", "\u202E\u200B"))!!.label)
    }

    // ---- 2. the warning
    @Test fun the_share_warning_is_exactly_the_agreed_text() {
        assertEquals("Full access: anyone with this code can lock you out. Share only with someone you fully trust.", PhoneLinkCopy.SHARE_LINE_WARN)
    }

}

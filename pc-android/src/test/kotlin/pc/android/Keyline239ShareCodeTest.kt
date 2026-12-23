package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.util.Base64

/**
 * Share code checks: making, reading (spaces, line breaks, text around it, cut-off, changed), old-reader compatibility.
 * All data is made up (example.com). Passwords here are fake test strings.
 */
class Keyline239ShareCodeTest {
    private val inv = SharedLineInvite("line1@example.com", "Fake-Pass-123456", "+15555550142", "Shop")
    private val code = JmpSharedLine.encode(inv)

    private fun legacyCode(jid: String, pass: String, num: String, label: String): String {
        val payload = listOf(jid, pass, num, label).joinToString("\n")
        return JmpSharedLine.SCHEME_PREFIX + "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
    }

    /** The reader that shipped in 2.2.31 to 2.2.38, copied as it was: proves a new code still opens on an older KeyLine. */
    private fun oldDecode(raw: String): SharedLineInvite? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return null
        val fragment = when {
            trimmed.startsWith("keyline://share-line#", ignoreCase = true) -> trimmed.substring("keyline://share-line#".length)
            trimmed.startsWith("v1.") -> trimmed
            else -> return null
        }
        if (!fragment.startsWith("v1.")) return null
        val b64 = fragment.substring(3).trim()
        if (b64.isEmpty()) return null
        val decoded = runCatching { String(Base64.getUrlDecoder().decode(b64), Charsets.UTF_8) }.getOrNull() ?: return null
        val parts = decoded.split("\n")
        if (parts.size < 2) return null
        val jid = parts[0].trim(); val pass = parts[1].trim()
        return SharedLineInvite(jid, pass, parts.getOrNull(2)?.trim().orEmpty().take(32), parts.getOrNull(3)?.trim().orEmpty().take(48))
    }

    @Test fun round_trip() { assertEquals(inv, JmpSharedLine.decode(code)); assertTrue(JmpSharedLine.isShareLineLink(code)) }

    @Test fun a_new_code_still_opens_on_the_older_reader() { assertEquals(inv, oldDecode(code)) }

    @Test fun an_older_code_without_the_check_word_still_joins() {
        assertEquals(inv, JmpSharedLine.decode(legacyCode(inv.bareJid, inv.password, inv.number, inv.label)))
    }

    @Test fun spaces_and_line_breaks_added_by_a_chat_app_are_ignored() {
        val cut = code.chunked(17).joinToString("\n")
        assertEquals(inv, JmpSharedLine.decode(cut))
        assertEquals(inv, JmpSharedLine.decode("  " + code.chunked(30).joinToString(" \r\n ") + "  "))
        assertEquals(inv, JmpSharedLine.decode(code.chunked(9).joinToString("\u00a0")))
        assertEquals(inv, JmpSharedLine.decode(code.chunked(11).joinToString("\u200b")))
    }

    @Test fun the_code_inside_a_message_is_found() {
        assertEquals(inv, JmpSharedLine.decode("Join my line: $code thanks!"))
        assertEquals(inv, JmpSharedLine.decode("Join my line:\n$code\n\nSee you"))
        assertEquals(inv, JmpSharedLine.decode("<$code>"))
        assertEquals(inv, JmpSharedLine.decode("($code)."))
        assertEquals(inv, JmpSharedLine.decode(code.uppercase().let { JmpSharedLine.SCHEME_PREFIX.uppercase() + code.substring(JmpSharedLine.SCHEME_PREFIX.length) }))
    }

    @Test fun a_bare_v1_code_without_the_link_start_also_works() { assertEquals(inv, JmpSharedLine.decode(code.removePrefix(JmpSharedLine.SCHEME_PREFIX))) }

    @Test fun a_cut_off_code_never_gives_a_different_password() {
        // Every shorter piece of the code either fails or still has the exact account and password (only the label can be shorter).
        var refused = 0
        for (n in 1 until code.length) {
            val d = JmpSharedLine.decode(code.substring(0, n))
            if (d == null) refused++ else { assertEquals(inv.bareJid, d.bareJid); assertEquals(inv.password, d.password) }
        }
        assertTrue("most cut-offs are refused (was $refused of ${code.length - 1})", refused > code.length - 1 - 25)
    }

    @Test fun a_code_cut_inside_the_password_is_refused_even_without_the_check_word() {
        val c = legacyCode(inv.bareJid, inv.password, inv.number, inv.label)
        val prefix = JmpSharedLine.SCHEME_PREFIX + "v1."
        val b64 = c.removePrefix(prefix)
        val passEnd = Base64.getUrlEncoder().withoutPadding().encodeToString((inv.bareJid + "\n" + inv.password).toByteArray()).length
        for (n in 1..passEnd) assertNull("cut at $n", JmpSharedLine.decode(prefix + b64.substring(0, n)))
    }

    @Test fun one_changed_character_is_refused_or_changes_nothing() {
        val head = JmpSharedLine.SCHEME_PREFIX + "v1."
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        for (i in head.length until code.length) {
            val c = code[i]
            val other = alphabet.first { it != c }
            val d = JmpSharedLine.decode(code.substring(0, i) + other + code.substring(i + 1))
            if (d != null) assertEquals("changed at $i", inv, d)
        }
    }

    @Test fun bad_input_is_refused() {
        for (bad in listOf("", "   ", "hello", "keyline://share-line#", "keyline://share-line#v1.", "keyline://share-line#v2.abcd", "keyline://share-line#v1.!!!!",
            "v1.%%%", "keyline://share-line#v1." + "A".repeat(5000)))
            assertNull(bad.take(40), JmpSharedLine.decode(bad))
    }

    @Test fun two_and_three_field_payloads_are_refused_as_cut_off() {
        fun mk(vararg f: String) = JmpSharedLine.SCHEME_PREFIX + "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(f.joinToString("\n").toByteArray())
        assertNull(JmpSharedLine.decode(mk("line1@example.com", "pw")))
        assertNull(JmpSharedLine.decode(mk("line1@example.com", "pw", "+1555")))
        assertNotNull(JmpSharedLine.decode(mk("line1@example.com", "pw", "", "")))
    }

    @Test fun spaces_at_the_ends_of_a_password_are_kept() {
        val i = SharedLineInvite("a@example.com", " pa ss ", "", "")
        assertEquals(" pa ss ", JmpSharedLine.decode(JmpSharedLine.encode(i))!!.password)
    }

    @Test fun non_ascii_labels_and_passwords_round_trip() {
        val i = SharedLineInvite("a@example.com", "pässwörd-日本", "+15555550142", "Café ☕")
        assertEquals(i, JmpSharedLine.decode(JmpSharedLine.encode(i)))
    }

    @Test fun a_wrong_check_word_is_refused() {
        val payload = "a@example.com\npw123456\n\n\nk00000000"
        val c = JmpSharedLine.SCHEME_PREFIX + "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
        assertNull(JmpSharedLine.decode(c))
    }
}

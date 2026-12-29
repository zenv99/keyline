package pc.android.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

/** Copy only the phone number of a contact in More > Contacts. Nothing is logged or uploaded. */
object ContactNumberCopy {
    private val invisible = setOf('\u200B', '\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069', '\uFEFF')

    /** Removes invisible direction marks and replaces special spaces and dashes that contact apps add to phone numbers. */
    fun cleanFormatting(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch in invisible -> Unit
                ch == '\u00A0' || ch == '\u202F' || ch == '\u2007' || ch == '\u2009' -> sb.append(' ')
                ch == '\u2010' || ch == '\u2011' || ch == '\u2012' || ch == '\u2013' || ch == '\u2014' || ch == '\u2212' -> sb.append('-')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun clean(raw: String): String? {
        val t = cleanFormatting(raw).trim()
        if (t.isEmpty() || t.length > 40 || t.none { it.isDigit() }) return null
        if (t.any { !(it.isDigit() || it in "+-(). ") }) return null
        if (t.count { it == '+' } > 1 || (t.contains('+') && !t.startsWith("+"))) return null
        return t
    }

    private val phonePlaces = setOf(ContactPlace.PHONE, ContactPlace.SAVED, ContactPlace.MY_NUMBER)

    fun number(c: ContactUi): String? {
        if (c.place in phonePlaces) return clean(c.detail)
        if (c.place == ContactPlace.KEYLINE) return null
        // Connected platforms: only an international phone number, never an email, user name or platform id.
        val cleaned = clean(c.detail) ?: return null
        return cleaned.takeIf { it.startsWith("+") && it.count { ch -> ch.isDigit() } in 8..15 }
    }

    fun copy(ctx: Context, number: String): Boolean {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val ok = runCatching { cm.setPrimaryClip(ClipData.newPlainText("KeyLine", number)) }.isSuccess
        if (ok) Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
        return ok
    }
}

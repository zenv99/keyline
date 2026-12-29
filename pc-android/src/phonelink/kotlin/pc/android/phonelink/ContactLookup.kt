package pc.android.phonelink

import android.content.Context
import android.provider.ContactsContract
import pc.android.phonelink.jmp.JmpAddress
import java.text.Normalizer

/*
 * 2.2.39 contact lookup on the Calls and Texts tabs. Phone contacts are read on the phone only, only with READ_CONTACTS,
 * kept in memory, never sent to JMP or any server and never logged.
 */

/** One phone number of one phone contact. [e164] is the number JMP accepts, or null when it cannot be called or texted. */
data class PhoneContact(
    val contactId: Long,
    val name: String,
    val raw: String,
    val label: String,
    val photoUri: String? = null,
) {
    /** 2.2.44: worked out once when the contact is read (off the main thread), not again on every lookup. */
    val foldedName: String = ContactLookup.fold(name)
    val rawDigits: String = raw.filter { it.isDigit() }
    val check: NumberCheck = PhoneNumbers.check(raw)
    val e164: String? = (check as? NumberCheck.Ok)?.e164
    /** Same person and number: last 10 digits for US/Canada, else all digits. */
    val key: String = e164?.let { PhoneNumbers.key(it) } ?: rawDigits
}

/** What can be done with a typed, pasted or saved number. */
sealed class NumberCheck {
    data class Ok(val e164: String) : NumberCheck()
    object Emergency : NumberCheck()
    object ShortCode : NumberCheck()
    object Extension : NumberCheck()
    object NoCountryCode : NumberCheck()
    object NotANumber : NumberCheck()
}

object PhoneNumbers {
    private val EMERGENCY = setOf("911", "112", "999", "000", "110", "119", "933")
    private val EXT = Regex("(?i)(\\bext\\b|\\bx\\b|\\bx\\.\\s*[0-9]|[;,/#*]|[0-9]\\s*x\\s*[0-9])")

    /**
     * JMP and [JmpAddress.normalize] take US/Canada numbers (10 digits, or 11 starting with 1) and +country-code numbers
     * (8-15 digits). Short codes, extensions and emergency numbers are refused, never cut down into another number.
     * A leading 00 (outside North America) or 011 (from North America) is read as +.
     */
    /** Clean only phone-like input copied from another app; names and other searches stay as typed. */
    fun cleanPasted(input: String): String {
        var t = pc.android.home.ContactNumberCopy.cleanFormatting(input).trim()
        if (t.startsWith("tel:", ignoreCase = true)) {
            val rest = t.substring(4).trim()
            if (rest.isNotEmpty()) t = rest
        }
        if (t != input.trim() && t.isNotEmpty() && t.all { it.isDigit() || it in "+-(). " }) return t
        return input
    }

    fun check(input: String): NumberCheck {
        var t = cleanPasted(input).trim()
        if (t.isEmpty()) return NumberCheck.NotANumber
        if (EXT.containsMatchIn(t)) return NumberCheck.Extension
        if (t.any { !(it.isDigit() || it in "+-(). \u00a0\u2011\u2013") }) return NumberCheck.NotANumber
        t = t.replace('\u00a0', ' ').replace('\u2011', '-').replace('\u2013', '-')
        val d = t.filter { it.isDigit() }
        if (d in EMERGENCY || (d.length == 4 && d[0] == '1' && d.substring(1) in EMERGENCY)) return NumberCheck.Emergency
        if (t.startsWith("00") && d.length > 2) t = "+" + t.substring(2).trim()
        if (t.startsWith("011") && d.length > 3) t = "+" + t.substring(3).trim()
        JmpAddress.normalize(t)?.let { return NumberCheck.Ok(it) }
        if (!t.startsWith("+") && d.length in 2..6) return NumberCheck.ShortCode
        if (!t.startsWith("+") && d.length in 7..9 || !t.startsWith("+") && d.length == 11 && d[0] != '1' || !t.startsWith("+") && d.length == 10 && d[0] !in '2'..'9' || !t.startsWith("+") && d.length in 12..15) return NumberCheck.NoCountryCode
        return NumberCheck.NotANumber
    }

    fun key(e164: String): String { val d = e164.filter { it.isDigit() }; return if (e164.startsWith("+1") && d.length == 11) d.takeLast(10) else d }

    /** Short plain reason when a number cannot be used, or null when it can. */
    fun reason(c: NumberCheck): String? = when (c) {
        is NumberCheck.Ok -> null
        NumberCheck.Emergency -> PhoneLinkCopy.NUM_EMERGENCY
        NumberCheck.ShortCode -> PhoneLinkCopy.NUM_SHORT_CODE
        NumberCheck.Extension -> PhoneLinkCopy.NUM_EXTENSION
        NumberCheck.NoCountryCode -> PhoneLinkCopy.NUM_NO_COUNTRY
        NumberCheck.NotANumber -> null
    }
}

object ContactLookup {
    /** Lower case, accents removed: "Émile" and "emile" match. */
    fun fold(s: String): String {
        // 2.2.44: no regex. Compiling \p{Mn} on every call froze the main thread (2.2.43 stall log).
        if (s.all { it.code < 128 }) return s.lowercase()
        val norm = Normalizer.normalize(s, Normalizer.Form.NFD)
        val sb = StringBuilder(norm.length)
        for (ch in norm) if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) sb.append(ch)
        return sb.toString().lowercase()
    }

    /** Name contains the query (any part, accents and case ignored), or the number contains the query digits. */
    fun matches(c: PhoneContact, query: String): Boolean {
        val q = PhoneNumbers.cleanPasted(query).trim()
        if (q.isEmpty()) return true
        val digits = q.filter { it.isDigit() }
        val phoneLike = q.all { it.isDigit() || it in "+-(). " }
        if (phoneLike && digits.isNotEmpty()) {
            val cd = c.rawDigits
            val qd = if (digits.length == 11 && digits[0] == '1') digits.substring(1) else digits
            return cd.contains(digits) || cd.contains(qd)
        }
        val f = fold(q)
        return c.foldedName.contains(f)
    }

    /** Contacts matching [query], A to Z by name, one row per contact and number. */
    fun search(all: List<PhoneContact>, query: String): List<PhoneContact> {
        val seen = HashSet<String>()
        // 2.2.44: the query is worked out once, and names and numbers are already folded when the contact is read.
        val q = PhoneNumbers.cleanPasted(query).trim()
        val matched = if (q.isEmpty()) all else {
            val digits = q.filter { it.isDigit() }
            val phoneLike = q.all { it.isDigit() || it in "+-(). " }
            if (phoneLike && digits.isNotEmpty()) {
                val qd = if (digits.length == 11 && digits[0] == '1') digits.substring(1) else digits
                all.filter { it.rawDigits.contains(digits) || it.rawDigits.contains(qd) }
            } else {
                val foldedQuery = fold(q)
                all.filter { it.foldedName.contains(foldedQuery) }
            }
        }
        return matched
            .sortedWith(compareBy({ it.foldedName }, { it.raw }))
            .filter { seen.add(it.contactId.toString() + "|" + it.key) }
    }

    /** Contact rows without any number already shown as a recent person. */
    fun withoutRecent(contacts: List<PhoneContact>, recentKeys: Set<String>): List<PhoneContact> =
        contacts.filter { it.key.isEmpty() || it.key !in recentKeys }

    /** Reads phone contacts. Blocking; call off the main thread. Empty without permission or when none are shared. */
    fun load(ctx: Context): List<PhoneContact> {
        if (!JmpContacts.granted(ctx)) return emptyList()
        return runCatching {
            val out = ArrayList<PhoneContact>()
            ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL, ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val num = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                    val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: num
                    val label = runCatching { ContactsContract.CommonDataKinds.Phone.getTypeLabel(ctx.resources, c.getInt(3), c.getString(4)).toString() }.getOrDefault("")
                    out.add(PhoneContact(c.getLong(0), name, num, label, c.getString(5)))
                }
            }
            out
        }.getOrDefault(emptyList())
    }
}

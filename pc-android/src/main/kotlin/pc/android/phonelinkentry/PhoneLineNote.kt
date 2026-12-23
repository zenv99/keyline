package pc.android.phonelinkentry

/**
 * 2.2.38: what the service hands the notification code for one phone-line text or missed call. Plain data and pure helpers
 * (no Android types), so the same code runs in every build and is unit-tested. Message text is only passed through to the
 * notification; it is never logged.
 */
data class PhoneLineNote(
    val lineId: String,
    /** The receiving line, as shown to the user (its number, or its label). */
    val lineLabel: String,
    /** True when more than one line is saved: only then is the receiving line named. */
    val multiLine: Boolean,
    val thread: String,
    /** Who it is from (name or number). */
    val threadTitle: String,
    val body: String,
    val missedCall: Boolean = false,
)

object PhoneLineNoteIds {
    /** One notification per line + thread, so two lines texted by the same sender never share one. */
    fun textId(lineId: String, thread: String): Int = ("jmp:$lineId:$thread").hashCode()
    fun missedId(lineId: String, thread: String): Int = ("jmpmiss:$lineId:$thread").hashCode()
    /** Request code for the tap action, so each line + thread gets its own PendingIntent. */
    fun tapCode(lineId: String, thread: String, calls: Boolean): Int = ((if (calls) "calls:" else "text:") + lineId + ":" + thread).hashCode()

    const val HIDDEN_TITLE = "New message"
    const val HIDDEN_BODY = "New text"
    const val MISSED_BODY = "Missed call"

    /** Title by the preview setting: hidden shows no sender. */
    fun title(n: PhoneLineNote, hidden: Boolean): String = if (hidden) HIDDEN_TITLE else n.threadTitle
    /** Body by the preview setting: only "message" mode shows the text itself. */
    fun body(n: PhoneLineNote, hidden: Boolean, showText: Boolean): String = when {
        n.missedCall -> MISSED_BODY
        showText && !hidden -> n.body
        else -> HIDDEN_BODY
    }
    /** "To (555) 010-0142", only with more than one line and when previews are not hidden. */
    fun lineSubtext(n: PhoneLineNote, hidden: Boolean): String? = if (n.multiLine && !hidden && n.lineLabel.isNotBlank()) "To " + n.lineLabel else null
}

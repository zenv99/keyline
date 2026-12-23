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

/**
 * 2.2.38: what a tap on a phone-line notification opens, and what the message summary (the stack) opens. Pure rules plus the
 * intent a tap fires, so the same code is used by the notification and by the tests. Only ids travel in an intent or in a
 * notification's extras, never a message.
 */
object PhoneLineTaps {
    const val ACTION = "pc.android.phonelink.OPEN_LINE"
    const val LINE = "phoneLine"
    const val THREAD = "phoneThread"
    const val CALLS = "phoneCalls"

    /** Where a tap lands: a line, then a thread (thread set), the Calls tab (calls), or Texts (neither). */
    data class Target(val lineId: String, val thread: String?, val calls: Boolean)

    /** One message notification that is on screen: its id, when it was posted, and its target when it is a phone-line one. */
    data class Live(val id: Int, val whenMs: Long, val phone: Target?)

    fun intent(context: android.content.Context, cls: Class<*>, t: Target): android.content.Intent =
        android.content.Intent(context, cls)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setAction(ACTION)
            .putExtra(LINE, t.lineId)
            .putExtra(THREAD, t.thread.orEmpty())
            .putExtra(CALLS, t.calls)

    /** The PendingIntent a notification (or the stack summary) carries. Same builder for the app and for the tests. */
    fun pendingIntent(context: android.content.Context, cls: Class<*>, t: Target, requestCode: Int): android.app.PendingIntent =
        androidx.core.app.TaskStackBuilder.create(context).run {
            addNextIntentWithParentStack(intent(context, cls, t))
            getPendingIntent(requestCode, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)!!
        }

    /** The target an incoming intent asks for, or null when it is not a phone-line tap. */
    fun targetOf(intent: android.content.Intent?): Target? {
        if (intent?.action != ACTION) return null
        val line = intent.getStringExtra(LINE) ?: return null
        return Target(line, intent.getStringExtra(THREAD)?.takeIf { it.isNotEmpty() }, intent.getBooleanExtra(CALLS, false))
    }

    /** Notification extras that mark a notification as a phone-line one (ids only). */
    fun extras(t: Target): android.os.Bundle = android.os.Bundle().apply { putString(LINE, t.lineId); putString(THREAD, t.thread.orEmpty()); putBoolean(CALLS, t.calls) }
    fun fromExtras(b: android.os.Bundle?): Target? {
        val line = b?.getString(LINE) ?: return null
        return Target(line, b.getString(THREAD)?.takeIf { it.isNotEmpty() }, b.getBoolean(CALLS, false))
    }

    /** Request code for the summary's own PendingIntent, so it never shares one with a single note. */
    fun summaryCode(t: Target): Int = ("summary:" + (if (t.calls) "calls:" else "text:") + t.lineId + ":" + t.thread.orEmpty()).hashCode()

    /**
     * What tapping the stack opens. [live] is every message notification on screen except the summary itself.
     * Only phone-line ones: one note opens its own thread (or Calls); several open Texts on the line of the newest one.
     * Mixed with KeyLine chats, or KeyLine-only, or empty: null = the chat list, as before.
     */
    fun summaryTarget(live: List<Live>): Target? {
        val l = live.filter { it.id != 0 }
        if (l.isEmpty() || l.any { it.phone == null }) return null
        if (l.size == 1) return l[0].phone
        val newest = l.maxByOrNull { it.whenMs }!!.phone!!
        return Target(newest.lineId, null, false)
    }
}

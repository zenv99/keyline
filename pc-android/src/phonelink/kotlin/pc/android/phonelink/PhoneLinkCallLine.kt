package pc.android.phonelink

/**
 * 2.2.38: which phone line a call screen belongs to. Before this the call screen always used the saved active line, so a text
 * or ring on a second number could be answered or dialled on the wrong one. Pure so it is unit tested.
 */
object PhoneLinkCallLine {
    /**
     * The line id the call screen binds to. The line named in the intent wins, then the line that is ringing (ring, answer, decline and
     * show actions only), then the saved selected line, then any known line. Ids that are not saved lines are ignored.
     */
    fun resolve(extra: String?, ringing: String?, saved: String?, known: List<String>): String? =
        listOf(extra, ringing, saved).firstOrNull { !it.isNullOrEmpty() && it in known } ?: known.firstOrNull() ?: saved

    /**
     * Move the open call screen to another line only when it is safe: never away from a live call, unless the other line is the one
     * ringing. Dialling never takes a line away from a live call.
     */
    fun shouldRebind(current: String?, target: String, currentCallLive: Boolean, targetRinging: Boolean): Boolean =
        current == null || (current != target && (!currentCallLive || targetRinging))
}

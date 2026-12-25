package pc.android.bridgesentry

/** Lightweight notification payload for an incoming bridged message (WhatsApp, iMessage, Signal). */
data class BridgeMessageNote(
    val kindId: String,
    val kindLabel: String,
    val chatId: String,
    val sender: String,
    val body: String,
)

/**
 * Pure formatting & ID rules for bridged message notifications.
 * Respects KeyLine's NotificationPreviewMode (MESSAGE, CONTACT, HIDDEN) and never leaks
 * sender names or text when hidden.
 */
object BridgeNoteFormat {
    const val MODE_MESSAGE = "MESSAGE"
    const val MODE_CONTACT = "CONTACT"
    const val MODE_HIDDEN = "HIDDEN"

    /** Stable notification ID per bridge + chat, offset away from SimpleX/JMP IDs. */
    fun notificationId(kindId: String, chatId: String): Int {
        val raw = ("kl-bridge:$kindId:$chatId").hashCode()
        return (raw and 0x0FFFFFFF) or 0x40000000
    }

    fun title(note: BridgeMessageNote, previewMode: String): String = when (previewMode) {
        MODE_HIDDEN -> "New message"
        else -> {
            val who = note.sender.trim().ifEmpty { note.kindLabel }
            "$who · ${note.kindLabel}"
        }
    }

    fun body(note: BridgeMessageNote, previewMode: String): String = when (previewMode) {
        MODE_MESSAGE -> note.body.trim().ifEmpty { "New message" }
        else -> "New message"
    }

    fun publicText(): String = "New message"
}

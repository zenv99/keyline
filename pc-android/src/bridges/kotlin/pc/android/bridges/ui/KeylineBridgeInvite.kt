package pc.android.bridges.ui

/**
 * 2.2.42: the "Invite to KeyLine" text for bridged chats (WhatsApp, Signal, iMessage).
 * Pure Kotlin. The link is the user's permanent KeyLine address in the https://keyline.tech/c#<payload> form,
 * made by the app and passed in through BridgesEntry. The link is never logged.
 */
object KeylineBridgeInvite {
    const val BUTTON = "Invite to KeyLine"
    const val MAKING = "Making your link…"
    const val FAILED = "Couldn't make your link. Try again."
    const val LINE_1 = "Let's talk on KeyLine. It's more private. Android only for now."
    const val LINE_2 = "Get the app, then tap this link again."
    const val LINK_PREFIX = "https://keyline.tech/c#"
    /** The full form, which carries the connection data itself. */
    const val FULL_PREFIX = "https://keyline.tech/c#F/"
    const val AUTO_ACCEPT_NOTE = "Auto-accept is on. People who tap this link get in without your OK."
    const val MADE_NOTE = "Your permanent link is now on."

    private val FULL_PAYLOAD = Regex("^[A-Za-z0-9_-]+={0,2}$")

    /** True only for a full KeyLine connection link: https://keyline.tech/c#F/<payload>. */
    fun isKeylineLink(link: String?): Boolean =
        link != null && link.startsWith(FULL_PREFIX) && FULL_PAYLOAD.matches(link.removePrefix(FULL_PREFIX))

    fun text(link: String): String = "$LINE_1\n$LINE_2\n$link"

    /** True when [draft] already holds an invite with a KeyLine link. */
    fun alreadyIn(draft: String): Boolean {
        val i = draft.indexOf(LINE_1)
        return i >= 0 && draft.indexOf(LINK_PREFIX, i) >= 0
    }

    /** [draft] unchanged if the invite is already there; otherwise the invite after the draft. */
    fun append(draft: String, link: String): String = when {
        alreadyIn(draft) -> draft
        draft.isBlank() -> text(link)
        else -> draft.trimEnd() + "\n" + text(link)
    }
}

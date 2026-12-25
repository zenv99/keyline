package pc.android.bridgesentry

/**
 * 2.2.42 "Invite to KeyLine": what the app gives a bridged chat for the invite.
 * [link] is the user's permanent KeyLine address as https://keyline.tech/c#F/<payload>, or null if it can't be made.
 * [autoAcceptOn]: people who tap the link get in without the user's OK.
 * [madePermanentLink]: there was no permanent link, so Invite turned it on.
 * Never logged.
 */
data class BridgeInviteLink(
    val link: String?,
    val autoAcceptOn: Boolean = false,
    val madePermanentLink: Boolean = false,
)

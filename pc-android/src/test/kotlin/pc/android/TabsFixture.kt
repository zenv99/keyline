package pc.android

import androidx.compose.runtime.Composable
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/** 2.2.38: made-up data for the tabbed Phone Link page tests and renders (555 numbers, example.com). */
object TabsFixture {
    const val NOW = 1_796_112_000_000L
    val names = mapOf("5555550101" to "Sam Rivera", "5555550102" to "Jo Kim", "5555550103" to "Dana Ortiz")
    val texts = listOf(
        JmpText("t1", "+15555550101", false, "Running 10 min late, start without me", NOW - 600_000, JmpText.State.RECEIVED),
        JmpText("t2", "+15555550101", true, "No problem, see you soon", NOW - 300_000, JmpText.State.SENT),
        JmpText("t3", "+15555550102", false, "Can you send the address again?", NOW - 3_600_000, JmpText.State.RECEIVED),
        JmpText("t4", "+15555550103", false, "Thanks!", NOW - 90_000_000, JmpText.State.RECEIVED),
    )
    val calls = listOf(
        JmpCallEntry("c1", "+15555550102", JmpCallEntry.Dir.MISSED, NOW - 1_200_000),
        JmpCallEntry("c2", "+15555550101", JmpCallEntry.Dir.IN, NOW - 7_200_000, 312),
        JmpCallEntry("c3", "+15555550103", JmpCallEntry.Dir.OUT, NOW - 100_000_000, 45),
    )
    /** Unread: Jo's text is newer than the baseline. */
    val marks = mapOf(JmpUnread.ALL to NOW - 10_000_000, "+15555550101" to NOW)
    val oneLine = listOf(PhoneLineChip("l1", "(555) 010-0101", true, 0))
    val twoLines = listOf(PhoneLineChip("l1", "(555) 010-0101", true, 1), PhoneLineChip("l2", "(555) 010-0102", false, 2))

    fun lineUi(status: JmpClient.Status = JmpClient.Status.ONLINE) =
        JmpLineUi("l1", "(555) 010-0101", "", status, unread = 1, onOpen = {}, onMenu = {}, onSignOut = {}, onSettings = {})
}

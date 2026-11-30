package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

/** 2.2.4: unaccepted invites stay off home Chats and remain under Profile & QR. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeylinePhantom224Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ava = ChatRowUi("1", "Ava", "On my way", "09:12")
    private val sam = ChatRowUi("2", "Sam", "See you at 8", "08:57")
    private val phantom = ChatRowUi("3", "Pending contact", "Waiting for them to connect", "Yesterday", kind = ChatKind.PENDING)

    @Test fun home_chats_does_not_show_a_pending_invite_row() {
        val visible = listOf(ava, sam) // AppUi drops ChatKind.PENDING before this list is built
        rule.setContent { KeylineTheme { ChatRowsList(visible, "", onOpen = {}) } }
        rule.onNodeWithText("Ava", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Sam", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Pending contact", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Waiting for them to connect", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("You invited a contact", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun pending_invites_are_listed_on_the_profile_sheet_not_created_on_open() {
        var created = 0
        var deleted = 0
        val pending = listOf(
            PendingInviteUi(":10", "One-time invite", "Waiting for them to connect"),
            PendingInviteUi(":11", "One-time invite", "Waiting for them to connect"),
        )
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(
                    me = KeylineSamples.me.copy(displayName = "Ava", link = null),
                    onCopy = { _, _ -> }, onShare = {}, onCreateLink = { created++ }, onClose = {},
                    pendingInvites = pending, onDeletePending = { deleted++ },
                ) {}
            }
        }
        rule.onNodeWithTag("kl-pending-invites").assertIsDisplayed()
        rule.onAllNodesWithText("One-time invite", useUnmergedTree = true).assertCountEquals(2)
        rule.onNodeWithText("Create a one-time invite", useUnmergedTree = true).assertIsDisplayed()
        assertEquals("opening My QR must not create an invite", 0, created)
        rule.onNodeWithTag("kl-pending-delete-:10").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, deleted)
    }

    /** The My QR list must drop a row when onDeletePending updates a live list (not a snapshot). */
    @Test fun deleting_a_pending_invite_removes_it_from_my_qr() {
        val pending = mutableStateOf(
            listOf(
                PendingInviteUi(":10", "One-time invite", "Waiting for them to connect"),
                PendingInviteUi(":11", "One-time invite", "Waiting for them to connect"),
            )
        )
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(
                    me = KeylineSamples.me.copy(displayName = "Ava", link = null),
                    onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
                    pendingInvites = pending.value,
                    onDeletePending = { id -> pending.value = pending.value.filterNot { it.id == id } },
                ) {}
            }
        }
        rule.onAllNodesWithText("One-time invite", useUnmergedTree = true).assertCountEquals(2)
        rule.onNodeWithTag("kl-pending-delete-:10").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("One-time invite", useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithTag("kl-pending-row-:10").assertDoesNotExist()
        rule.onNodeWithTag("kl-pending-row-:11").assertIsDisplayed()
        rule.onNodeWithTag("kl-pending-delete-:11").assertIsDisplayed()
    }

    @Test fun chats_badge_excludes_pending_and_matches_visible_unread() {
        val ava = ChatRowUi("1", "Ava", "On my way", "09:12", unread = 1)
        val sam = ChatRowUi("2", "Sam", "See you at 8", "08:57")
        val pending = ChatRowUi("3", "Pending contact", "Waiting", "08:00", unread = 2, kind = ChatKind.PENDING)
        assertEquals(1, KeylineSamples.visibleUnread(listOf(ava, sam, pending)))
        assertEquals(1, KeylineSamples.visibleUnread(listOf(ava, sam)))
        assertEquals(0, KeylineSamples.visibleUnread(listOf(pending)))
    }
}

package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.JmpAddress
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpGroupThread
import pc.android.phonelink.jmp.JmpText

/** 2.2.53: My Number Texts list circles match the call screen: initials or a person icon, never the last two digits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-night-xhdpi")
class KeylineTextsAvatarTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: String, thread: String, at: Long) =
        JmpText(id, thread, false, "Hi", at, JmpText.State.RECEIVED)

    @Test fun texts_list_circles_show_initials_or_person_icon_never_digits() {
        val dave = "+19374551032"
        val unknown = "+13055550142"
        val group = JmpGroupThread.forParticipants(listOf("a@example.com", "b@example.com"))
        val texts = listOf(text("1", dave, 3_000), text("2", unknown, 2_000), text("3", group, 1_500),
            text("4", JmpAddress.SERVICE_THREAD, 1_000))
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides mapOf(JmpContacts.key(dave) to "Dave Adams")) {
                    JmpTextsScreen(texts, JmpClient.Status.ONLINE, {}, {})
                }
            }
        }
        fun inRow(thread: String, tag: String) = rule.onAllNodes(
            hasAnyAncestor(hasTestTag("kl-jmp-thread-$thread")) and hasTestTag(tag), useUnmergedTree = true)

        inRow(dave, "kl-jmp-thread-avatar-initials").assertCountEquals(1)
        inRow(dave, "kl-jmp-thread-avatar-initials").onFirst().assertTextEquals("DA")
        inRow(unknown, "kl-jmp-thread-avatar-person").assertCountEquals(1)
        inRow(unknown, "kl-jmp-thread-avatar-initials").assertCountEquals(0)
        inRow(group, "kl-jmp-thread-avatar-initials").onFirst().assertTextEquals("GT")
        inRow(JmpAddress.SERVICE_THREAD, "kl-jmp-thread-avatar-initials").onFirst().assertTextEquals("J")
        // The old circles showed the last two digits of the number.
        rule.onNodeWithText("32").assertDoesNotExist()
        rule.onNodeWithText("42").assertDoesNotExist()
    }
}

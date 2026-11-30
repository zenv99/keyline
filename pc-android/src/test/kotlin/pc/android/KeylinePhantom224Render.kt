package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

/**
 * 2.2.4 renders (demo names Ava / Sam): home Chats without a phantom pending row, and Profile & QR with the pending
 * list under More > Link. RENDER images, UNTESTED on a real device unless a device run is recorded separately.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylinePhantom224Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR") ?: System.getenv("PC_SCREENSHOT_DIR"))?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String, content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent { KeylineTheme { content() } }
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val ava = ChatRowUi("1", "Ava", "On my way", "09:12", unread = 1)
    private val sam = ChatRowUi("2", "Sam", "See you at 8", "08:57")
    private val me = KeylineSamples.me.copy(displayName = "Ava", link = null)

    @Test fun r224_home_chats_no_phantom() = shot("r224-home-chats-no-phantom", {
        KeylineSamples.Home(chatRows = listOf(ava, sam), meUi = me, showGetANumber = false)
    })

    @Test fun r224_profile_pending_list() = shot("r224-profile-pending-list", {
        KeylineTheme {
            ProfileQrSheet(
                me = me,
                onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
                pendingInvites = listOf(
                    PendingInviteUi(":10", "One-time invite", "Waiting for them to connect"),
                    PendingInviteUi(":11", "One-time invite", "Waiting for them to connect"),
                ),
            ) {}
        }
    })

    @Test fun r226_myqr_invite_delete_before() = shot("r226-myqr-invite-delete-before", {
        ProfileQrSheet(
            me = me,
            onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
            pendingInvites = listOf(
                PendingInviteUi(":10", "One-time invite", "Waiting for them to connect"),
                PendingInviteUi(":11", "One-time invite", "Waiting for them to connect"),
            ),
        ) {}
    })

    @Test fun r226_myqr_invite_delete_after() = shot("r226-myqr-invite-delete-after", {
        ProfileQrSheet(
            me = me,
            onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
            pendingInvites = listOf(
                PendingInviteUi(":11", "One-time invite", "Waiting for them to connect"),
            ),
        ) {}
    })
}

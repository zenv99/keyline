package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.ContactUi
import pc.android.home.ContactsTab
import pc.android.home.HomeTab
import pc.android.home.KeylineHomeScreen
import pc.android.home.KeylineTheme
import pc.android.ui.PcTheme
import java.io.File

/** Fictional More > Contacts list for A–Z index renders (demo names only). */
object ContactAzDemo {
    val people: List<ContactUi> = listOf(
        "Ava", "Amelia", "Anton",
        "Ben", "Brooke",
        "Cara", "Clara",
        "Elena", "Felix", "Grace", "Hugo", "Iris", "Jade", "Kai",
        "Lena", "Marco", "Nina", "Oscar", "Priya", "Rita",
        "Sam", "Sofia", "Theo", "Uma", "Victor", "Wendy", "Yasmin", "Zoe",
        "007 Bond", "@maya",
    ).mapIndexed { i, name -> ContactUi(i + 1L, name) }
}

/** RENDER-only screenshots of the Contacts A–Z strip. Written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ContactAzIndexRender {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun more_contacts_az_index_top_and_jump_to_z() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var tab by remember { mutableStateOf(HomeTab.CONTACTS) }
                        var q by remember { mutableStateOf("") }
                        KeylineHomeScreen(
                            KeylineSamples.me, tab, { tab = it }, q, { q = it },
                            onProfile = {}, onNewAction = {},
                            chats = {}, calls = {}, numbers = {},
                            contacts = { query -> ContactsTab(ContactAzDemo.people, query) },
                            settings = {},
                            initialMoreSection = pc.android.home.MoreSection.CONTACTS,
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("kl-az-index").assertExists()
        capture("226-az-contacts-top")
        rule.onNodeWithTag("kl-az-Z").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        capture("226-az-contacts-jump-z")
        rule.onNodeWithTag("kl-az-#").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        capture("226-az-contacts-jump-hash")
    }

    @Test fun more_contacts_without_invite_cards_ava_sam() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var tab by remember { mutableStateOf(HomeTab.CONTACTS) }
                        var q by remember { mutableStateOf("") }
                        KeylineHomeScreen(
                            KeylineSamples.me, tab, { tab = it }, q, { q = it },
                            onProfile = {}, onNewAction = {},
                            chats = {}, calls = {}, numbers = {},
                            contacts = { query ->
                                ContactsTab(listOf(ContactUi(1, "Ava"), ContactUi(2, "Sam")), query)
                            },
                            settings = {},
                            initialMoreSection = pc.android.home.MoreSection.CONTACTS,
                        )
                    }
                }
            }
        }
        rule.onNodeWithText("One-time invite").assertDoesNotExist()
        rule.onNodeWithText("Your contact address").assertDoesNotExist()
        rule.onNodeWithTag("kl-az-index").assertExists()
        capture("226-contacts-no-invite-cards")
    }

    @Test fun more_contacts_video_button_ava_sam() {
        setContactsWithAvaAndSam()
        rule.onNodeWithContentDescription("Video call Ava").assertExists()
        rule.onNodeWithContentDescription("Video call Sam").assertExists()
        rule.onNodeWithTag("kl-az-index").assertExists()
        capture("226-contacts-video-button")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-night-xxhdpi")
    fun more_contacts_video_button_ava_sam_360dp() {
        setContactsWithAvaAndSam()
        rule.onNodeWithContentDescription("Video call Ava").assertExists()
        rule.onNodeWithTag("kl-az-index").assertExists()
        capture("226-contacts-video-button-360")
    }

    private fun setContactsWithAvaAndSam() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var tab by remember { mutableStateOf(HomeTab.CONTACTS) }
                        var q by remember { mutableStateOf("") }
                        KeylineHomeScreen(
                            KeylineSamples.me, tab, { tab = it }, q, { q = it },
                            onProfile = {}, onNewAction = {},
                            chats = {}, calls = {}, numbers = {},
                            contacts = { query ->
                                ContactsTab(listOf(ContactUi(1, "Ava"), ContactUi(2, "Sam")), query)
                            },
                            settings = {},
                            initialMoreSection = pc.android.home.MoreSection.CONTACTS,
                        )
                    }
                }
            }
        }
    }
}

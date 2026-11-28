package pc.android

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import java.io.File

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineAplusSocialTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun download_intent_is_action_view_and_self_updating_url() {
        assertEquals("https://aplussocial.tech/android-beta", AplusSocialCopy.DOWNLOAD_URL)
        val i = aplusDownloadIntent()
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals(AplusSocialCopy.DOWNLOAD_URL, i.data.toString())
    }

    @Test fun copy_is_official_and_discloses_our_own_app() {
        assertEquals("A+ Social", AplusSocialCopy.TITLE)
        assertEquals("From our team", AplusSocialCopy.FROM_OUR_TEAM)
        assertTrue(AplusSocialCopy.DESCRIPTION.contains("No swiping"))
        assertEquals("A+ Social is our own app.", AplusSocialCopy.DISCLOSURE)
        assertEquals("18+.", AplusSocialCopy.AGE)
        assertEquals("Download", AplusSocialCopy.DOWNLOAD)
        // Settings copy is unchanged
        assertEquals("https://aplussocial.tech", KeylineTeamApps.APLUS_URL)
    }

    @Test fun more_section_places_aplus_next_to_contacts() {
        assertEquals(listOf("Contacts", "A+ Social", "Mesh network", "Gear"), MoreSection.entries.map { it.label })
        assertEquals(MoreSection.APLUS, MoreSection.entries[1])
        assertEquals(MoreSection.CONTACTS, MoreSection.entries[0])
    }

    @Test fun no_new_permissions_in_manifests() {
        val here = File(".").canonicalFile
        val candidates = generateSequence(here) { it.parentFile }.take(8).flatMap { dir ->
            sequenceOf(
                File(dir, "pc-android/src/main/AndroidManifest.xml"),
                File(dir, "src/simplex-chat/apps/multiplatform/android/src/main/AndroidManifest.xml"),
                File(dir, "android/src/main/AndroidManifest.xml"),
            )
        }.filter { it.isFile }.map { it.canonicalFile }.distinct().toList()
        assertTrue("expected manifests from $here", candidates.isNotEmpty())
        val baseline = setOf(
            "android.permission.VIBRATE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.MODIFY_AUDIO_SETTINGS",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.WAKE_LOCK",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.USE_FULL_SCREEN_INTENT",
            "android.permission.FOREGROUND_SERVICE_REMOTE_MESSAGING",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE",
            "android.permission.FOREGROUND_SERVICE_CAMERA",
            "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
        )
        candidates.forEach { f ->
            val perms = Regex("""android.permission.[A-Z_]+""").findAll(f.readText()).map { it.value }.toSet()
            val added = perms - baseline
            assertTrue("${f.path} added permissions: $added", added.isEmpty())
            assertFalse(f.readText().contains("android.permission.READ_CONTACTS"))
            assertFalse(f.readText().contains("android.permission.SEND_SMS"))
        }
    }

    @Test fun screen_shows_logo_description_disclosure_and_download_opens_url() {
        val opened = mutableListOf<String>()
        rule.setContent { KeylineTheme { AplusSocialScreen(openUrl = { opened += it }) } }
        rule.onNodeWithTag("kl-aplus-logo").assertExists()
        rule.onNodeWithTag("kl-aplus-title").assertTextEquals("A+ Social")
        rule.onNodeWithTag("kl-aplus-from-team").assertTextEquals("From our team")
        rule.onNodeWithTag("kl-aplus-description").assertTextEquals(AplusSocialCopy.DESCRIPTION)
        rule.onNodeWithTag("kl-aplus-disclosure").assertTextEquals("A+ Social is our own app.")
        rule.onNodeWithTag("kl-aplus-download").assertHasClickAction().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf(AplusSocialCopy.DOWNLOAD_URL), opened)
    }

    @Test fun more_tab_shows_aplus_next_to_contacts_and_hides_search() {
        rule.setContent { KeylineTheme {
            var tab by remember { mutableStateOf(HomeTab.CONTACTS) }
            var q by remember { mutableStateOf("") }
            KeylineHomeScreen(KeylineSamples.me, tab, { tab = it }, q, { q = it }, onProfile = {}, onNewAction = {},
                chats = {}, calls = {}, numbers = {}, contacts = { query -> ContactsTab(listOf(ContactUi(1, "Ava"), ContactUi(2, "Sam")), query) },
                settings = {}, mesh = {}, showGetANumber = false)
        } }
        rule.onNodeWithTag("kl-more-contacts").assertExists()
        rule.onNodeWithTag("kl-more-aplus").assertExists()
        rule.onNodeWithText("A+ Social").assertExists()
        rule.onNodeWithTag("kl-search").assertExists()
        rule.onNodeWithTag("kl-more-aplus").performClick()
        rule.onNodeWithTag("kl-aplus").assertExists()
        rule.onNodeWithTag("kl-aplus-download").assertExists()
        rule.onNodeWithTag("kl-search").assertDoesNotExist()
    }
}

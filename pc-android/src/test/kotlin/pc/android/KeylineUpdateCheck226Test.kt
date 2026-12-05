package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.HttpLatestJsonFetcher
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.KeylineUpdate
import pc.android.home.KeylineUpdate.State
import pc.android.home.LatestJsonFetcher
import pc.android.home.SettingsActions
import pc.android.home.UpdateCopy
import java.util.concurrent.atomic.AtomicInteger

/** Settings > Check for updates (under Version): manual only, fake fetcher for every state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineUpdateCheck226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val current = "KeyLine 2.2.6"
    private fun json(v: String, code: Int = 432) =
        """{"version":"$v","url":"https://github.com/zenv99/keyline/releases/download/$v/keyline.apk","sha256":"00","size_bytes":1,"versionCode":$code}"""

    // ---- logic ----

    @Test fun versions_normalize_and_compare_numerically() {
        assertEquals("2.2.6", KeylineUpdate.normalize("KeyLine 2.2.6"))
        assertEquals("2.2.6", KeylineUpdate.normalize("v2.2.6"))
        assertTrue(KeylineUpdate.compare("v2.2.10", "2.2.9") > 0)
        assertTrue(KeylineUpdate.compare("v2.3", "KeyLine 2.2.9") > 0)
        assertEquals(0, KeylineUpdate.compare("v2.2", "2.2.0"))
        assertTrue(KeylineUpdate.compare("v2.2.4", current) < 0)
        assertEquals("Version 2.2.6", UpdateCopy.rowSub(current))
        assertEquals("KeyLine 2.2.7 is available", UpdateCopy.available("v2.2.7"))
        assertEquals("https://github.com/zenv99/keyline-source/releases/latest", KeylineUpdate.RELEASES_URL)
        assertEquals("https://keyline.tech/latest.json", KeylineUpdate.LATEST_JSON_URL)
    }

    @Test fun check_states_with_fake_fetcher() = runBlocking {
        assertEquals(State.UpToDate("2.2.6"), KeylineUpdate.check(current) { json("v2.2.6") })
        // Today's live file still says v2.2.4: older than the app is "up to date", never a downgrade offer.
        assertEquals(State.UpToDate("2.2.6"), KeylineUpdate.check(current) { json("v2.2.4", 430) })
        assertEquals(State.Available("2.2.7"), KeylineUpdate.check(current) { json("v2.2.7") })
        assertEquals(State.Error, KeylineUpdate.check(current) { throw java.io.IOException("offline") })
        assertEquals(State.Error, KeylineUpdate.check(current) { "<html>captive portal</html>" })
        assertEquals(State.Error, KeylineUpdate.check(current) { """{"url":"x"}""" })
        assertEquals(State.Error, KeylineUpdate.check(current) { """{"version":"latest"}""" })
    }

    @Test fun socks_proxy_down_fails_closed() = runBlocking {
        // Tor on but not reachable: the check errors; OkHttp with an explicit proxy never tries a direct route.
        val port = java.net.ServerSocket(0).use { it.localPort }
        val f = HttpLatestJsonFetcher { java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress("127.0.0.1", port)) }
        assertEquals(State.Error, KeylineUpdate.check(current, f))
    }

    // ---- UI ----

    private fun show(fetcher: LatestJsonFetcher?, opened: AtomicInteger) {
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(version = current),
                    SettingsActions(updateFetcher = fetcher, onOpenReleases = { opened.incrementAndGet() }),
                )
            }
        }
    }

    private fun tapRow() {
        rule.onNodeWithTag(UpdateCopy.ROW_TAG).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun row_shows_title_under_version_and_never_fetches_on_open() {
        val calls = AtomicInteger()
        val opened = AtomicInteger()
        show({ calls.incrementAndGet(); json("v2.2.6") }, opened)
        rule.onNodeWithTag("kl-set-version").assertExists()
        rule.onNodeWithText("Version").assertExists()
        rule.onNodeWithText(current).assertExists()
        rule.onNodeWithTag(UpdateCopy.ROW_TAG).assertExists()
        rule.onNodeWithText(UpdateCopy.ROW_TITLE).assertExists()
        rule.onNodeWithText("Version 2.2.6").assertDoesNotExist()
        rule.waitForIdle()
        assertEquals("no fetch until the user taps", 0, calls.get())
        rule.onNodeWithTag(UpdateCopy.DIALOG_TAG).assertDoesNotExist()
    }

    @Test fun up_to_date() {
        val opened = AtomicInteger()
        show({ json("v2.2.6") }, opened)
        tapRow()
        rule.onNodeWithText(UpdateCopy.UP_TO_DATE).assertExists()
        rule.onNodeWithTag(UpdateCopy.DOWNLOAD_TAG).assertDoesNotExist()
        rule.onNodeWithTag(UpdateCopy.DISMISS_TAG).performClick(); rule.waitForIdle()
        rule.onNodeWithTag(UpdateCopy.DIALOG_TAG).assertDoesNotExist()
        assertEquals(0, opened.get())
    }

    @Test fun newer_version_download_opens_releases() {
        val opened = AtomicInteger()
        show({ json("v2.2.7") }, opened)
        tapRow()
        rule.onNodeWithText("KeyLine 2.2.7 is available").assertExists()
        assertEquals("nothing opens or downloads before the user taps Download", 0, opened.get())
        rule.onNodeWithTag(UpdateCopy.DOWNLOAD_TAG).performClick(); rule.waitForIdle()
        assertEquals(1, opened.get())
        rule.onNodeWithTag(UpdateCopy.DIALOG_TAG).assertDoesNotExist()
    }

    @Test fun error_shows_try_again() {
        val opened = AtomicInteger()
        show({ throw java.io.IOException("offline") }, opened)
        tapRow()
        rule.onNodeWithText(UpdateCopy.ERROR).assertExists()
        rule.onNodeWithTag(UpdateCopy.DOWNLOAD_TAG).assertDoesNotExist()
        assertEquals(0, opened.get())
    }

    @Test fun checking_then_dismiss_cancels() {
        val opened = AtomicInteger()
        val gate = CompletableDeferred<String>()
        show({ gate.await() }, opened)
        tapRow()
        rule.onNodeWithText(UpdateCopy.CHECKING).assertExists()
        rule.onNodeWithTag(UpdateCopy.DISMISS_TAG).performClick(); rule.waitForIdle()
        rule.onNodeWithTag(UpdateCopy.DIALOG_TAG).assertDoesNotExist()
        gate.complete(json("v2.2.7")); rule.waitForIdle()
        rule.onNodeWithTag(UpdateCopy.DIALOG_TAG).assertDoesNotExist()
        assertFalse(opened.get() > 0)
    }

    @Test fun no_fetcher_falls_back_to_releases_page() {
        val opened = AtomicInteger()
        show(null, opened)
        tapRow()
        assertEquals(1, opened.get())
        rule.onNodeWithTag(UpdateCopy.DIALOG_TAG).assertDoesNotExist()
    }
}

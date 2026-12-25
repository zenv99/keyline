package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.home.ProfileQrSheet
import pc.android.home.ProfileSheetTab
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pc.android.phonelink.GnBrowseState
import pc.android.phonelink.GnPickScreen
import pc.android.phonelink.GnRegForm
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.JmpFavorite
import pc.android.phonelink.jmp.JmpFavorites
import pc.android.phonelink.jmp.JmpTel
import pc.android.phonelink.jmp.CmdNote
import pc.android.phonelink.jmp.DataForm
import pc.android.phonelink.jmp.FieldType
import pc.android.phonelink.jmp.FormField
import pc.android.phonelink.jmp.JmpPrefill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import pc.android.phonelink.jmp.JmpAccount
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpNet
import pc.android.phonelink.jmp.JmpNodes
import pc.android.phonelink.jmp.JmpTels
import pc.android.phonelink.jmp.JmpText
import pc.android.phonelink.jmp.JmpTransport
import pc.android.phonelink.jmp.JmpVault
import java.net.SocketTimeoutException

/**
 * 2.2.26 polish & compatibility tests:
 * - N3: unrecognised JMP HTML page returns null (indeterminate) instead of clearing a valid pick
 * - N4: tightened unavailable detection does not false-positive on unrelated instructions
 * - N5: CODE_IS_PLUS contains no banned "Plus key" / "KeyLine Plus" phrase
 * - Neutral "Compatible link" button on My QR sheet (one-time & forever) while keeping keyline.tech primary
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Keyline226PolishAndCompatTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun stillListedFromHtml_returnsNullOnUnrecognisedPageAndFalseOnRecognisedEmptyPage() {
        val sample = "+12165550142"

        val withNumber = """<html><body><p>Please choose one of the following numbers:</p>
            <a href="/register?tel=%2B12165550142">(216) 555-0142</a> (Cleveland, OH)</body></html>"""
        assertEquals(true, JmpTels.stillListedFromHtml(sample, withNumber))

        val recognisedEmpty = """<html><body><form action="/tels"><input name="q"/></form><p>No numbers found.</p></body></html>"""
        assertEquals(false, JmpTels.stillListedFromHtml(sample, recognisedEmpty))

        val unknownPage = """<html><body><h1>Scheduled Maintenance</h1><p>Back shortly.</p></body></html>"""
        assertNull(JmpTels.stillListedFromHtml(sample, unknownPage))
    }

    @Test
    fun pickedMissing_ignoresUnrelatedUnavailableInstructions() {
        val sample = "+12165550142"
        val unrelatedForm = DataForm(
            type = "form",
            title = "Search Telephone Numbers",
            instructions = listOf("Voicemail is currently unavailable on trial accounts."),
            fields = listOf(FormField("q", FieldType.TEXT_SINGLE, "Search")),
        )
        assertFalse(JmpPrefill.pickedMissing(unrelatedForm, sample))

        val serviceNote = listOf(CmdNote("info", "Billing portal temporarily unavailable."))
        assertFalse(JmpPrefill.pickedMissing(null, sample, serviceNote))

        val numberUnavailable = listOf(CmdNote("error", "Selected number is unavailable."))
        assertTrue(JmpPrefill.pickedMissing(null, sample, numberUnavailable))
    }

    @Test
    fun codeIsPlus_hasNoBannedPlusKeyBranding() {
        assertFalse(PhoneLinkCopy.CODE_IS_PLUS.contains("Plus key", ignoreCase = true))
        assertFalse(PhoneLinkCopy.CODE_IS_PLUS.contains("KeyLine Plus", ignoreCase = true))
    }

    @Test
    fun profileQrSheet_showsCompatibleLinkButtonForOneTimeAndForeverLinks() {
        var compatTapped: String? = null
        val oneTime = "https://keyline.tech/c#c/s1/test-one-time"
        val forever = "https://keyline.tech/c#a/s1/test-forever"

        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(
                    me = KeylineSamples.me.copy(link = oneTime),
                    initialTab = ProfileSheetTab.MY_QR,
                    onCopy = { _, _ -> },
                    onShare = {},
                    onCreateLink = {},
                    onClose = {},
                    settings = {},
                    foreverLink = forever,
                    onTurnOnForever = {},
                    onCompatibleLink = { compatTapped = it },
                    scanner = {},
                )
            }
        }

        rule.onNodeWithTag("kl-compatible-link").assertIsDisplayed().performClick()
        assertEquals(oneTime, compatTapped)
        rule.onNodeWithText("Compatible link").assertIsDisplayed()

        rule.onNodeWithTag("kl-link-forever").performClick()
        rule.onNodeWithTag("kl-compatible-forever").assertIsDisplayed().performClick()
        assertEquals(forever, compatTapped)
    }
    @Test
    fun tappingSavedFavoriteCollapsesBrowseAndShowsRegForm() {
        val fav = JmpTel("+12165550142", "(216) 555-0142", "Cleveland, OH")
        var picked by mutableStateOf<JmpTel?>(null)
        val browse = GnBrowseState()

        rule.setContent {
            KeylineTheme {
                GnPickScreen(
                    search = { emptyList() },
                    country = "US",
                    region = "",
                    areaCode = "",
                    onPlace = { _, _, _ -> },
                    favorites = listOf(JmpFavorite(fav, 1L)),
                    browse = browse,
                    hideBring = true,
                    hideBrowse = picked != null,
                    onPick = { picked = it },
                    onBring = {},
                    onHaveCode = null,
                    onBack = {},
                    extraBottom = {
                        GnRegForm(
                            move = false,
                            picked = picked,
                            unlocked = true,
                            working = false,
                            error = null,
                            errorCode = null,
                            submitted = false,
                            email = "",
                            onEmail = {},
                            onSubmit = {},
                            onCode = { pc.android.phonelink.PhoneLinkLicense.Result.Invalid("test") },
                            onShareLog = null,
                            onChangeNumber = { picked = null },
                        )
                    },
                )
            }
        }

        // Tap the saved favorite -> browse collapses (hideBrowse = true) and GnRegForm is immediately visible
        rule.onNodeWithText("(216) 555-0142").assertIsDisplayed().performClick()
        assertEquals(fav.e164, picked?.e164)
        rule.onNodeWithTag("kl-reg-change").assertIsDisplayed().performClick()
        assertNull(picked)
        // Browse list / saved favorite is restored
        rule.onNodeWithText("(216) 555-0142").assertIsDisplayed()
    }
    @Test
    fun findUnavailableFavorites_prunesConfirmedGoneAndKeepsIndeterminate() {
        val fAvail = JmpFavorite(JmpTel("+12165550101", "(216) 555-0101", "Cleveland, OH"), 3L)
        val fGone = JmpFavorite(JmpTel("+12165550102", "(216) 555-0102", "Cleveland, OH"), 2L)
        val fOffline = JmpFavorite(JmpTel("+12165550103", "(216) 555-0103", "Cleveland, OH"), 1L)
        val list = listOf(fAvail, fGone, fOffline)
        val checked = mutableSetOf<String>()
        val calls = mutableListOf<String>()

        val gone = JmpFavorites.findUnavailable(list, checked) { e164 ->
            calls.add(e164)
            when (e164) {
                fAvail.tel.e164 -> true
                fGone.tel.e164 -> false
                else -> null
            }
        }
        assertEquals(listOf(fGone.tel.e164), gone)
        assertEquals(3, calls.size)

        // Second pass skips already-checked numbers
        val goneAgain = JmpFavorites.findUnavailable(list, checked) {
            calls.add(it)
            false
        }
        assertTrue(goneAgain.isEmpty())
        assertEquals(3, calls.size)

        // Applying removal prunes only confirmed-gone, keeping available + offline/indeterminate
        val remaining = gone.fold(list) { acc, e164 -> JmpFavorites.remove(acc, e164) }
        assertEquals(listOf(fAvail.tel.e164, fOffline.tel.e164), remaining.map { it.tel.e164 })
    }
    @Test
    fun commandTimeoutOnStaleSocket_reconnectsAndRetriesOnce() = runBlocking {
        var disconnects = 0
        var connects = 0
        var iqCalls = 0
        val timeoutsSeen = mutableListOf<Long>()

        val fakeTransport = object : JmpTransport {
            private var isConn = false
            override val connected: Boolean get() = isConn
            override val ownJid: String = "alice@jabber.fr/kl"
            override var listener: JmpTransport.Listener? = null
            override fun connect(account: JmpAccount, net: JmpNet) {
                connects++
                isConn = true
                listener?.onConnected(resumed = false)
            }
            override fun disconnect() {
                disconnects++
                isConn = false
            }
            override fun send(toJid: String, body: String, id: String) {}
            override fun sendElement(toJid: String, childXml: String, id: String) {}
            override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String {
                // 2.2.38: the carbons set-up request sent right after connecting is not a command request.
                if (childXml.contains("disco#info") || childXml.startsWith("<enable xmlns='urn:xmpp:carbons")) return ""
                iqCalls++
                timeoutsSeen.add(timeoutMs)
                if (iqCalls == 1) throw SocketTimeoutException("timed out waiting for response")
                return "<command xmlns='http://jabber.org/protocol/commands' node='${JmpNodes.REGISTER}' sessionid='s1' status='completed'/>"
            }
            override fun setActive(active: Boolean) {}
            override fun ping(): Boolean = false
        }

        val wrapper = object : pc.identity.SeedWrapper {
            override val hardwareBacked = false
            override val strongBox = false
            override fun wrap(seed: ByteArray): ByteArray = seed
            override fun unwrap(wrapped: ByteArray): ByteArray = wrapped
        }
        val fakeVault = JmpVault(java.nio.file.Files.createTempDirectory("kl-jmp-226").toFile(), wrapper).apply {
            saveAccount(JmpAccount("alice@jabber.fr", "pw"))
        }

        val client = JmpClient(
            transport = fakeTransport,
            vault = fakeVault,
            scope = this,
            io = Dispatchers.Unconfined,
            licensed = { true },
        )
        client.externalKeepAlive = true
        client.start()
        assertEquals(JmpClient.Status.ONLINE, client.status.value)

        val step = client.command(JmpNodes.REGISTER)
        assertEquals("s1", step.sessionId)
        assertEquals(2, iqCalls)
        assertEquals(1, disconnects)
        assertTrue("Should reconnect on stale socket", connects >= 2)
        assertTrue("Gateway command IQ timeout must be 45s", timeoutsSeen.all { it == 45_000L })
        client.stop()
    }
    @Test
    fun pcBrandingVersionMatchesGradleVersionName() {
        val root = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .first { java.io.File(it, "pc-android").isDirectory && java.io.File(it, "src/simplex-chat").isDirectory }
        val branding = java.io.File(root, "src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/PcBranding.kt").readText()
        val gradle = java.io.File(root, "src/simplex-chat/apps/multiplatform/android/build.gradle.kts").readText()
        val brandingVersion = Regex("""const val VERSION_NAME = "([^"]+)"""").find(branding)?.groupValues?.get(1)
        val gradleVersion = Regex("""val keylineVersionName = "([^"]+)"""").find(gradle)?.groupValues?.get(1)
        val versionCode = Regex("""it\.versionCode\.set\((\d+)\)""").find(gradle)?.groupValues?.get(1)
        assertEquals("2.2.41", brandingVersion)
        assertEquals("PcBranding.VERSION_NAME must match android keylineVersionName", gradleVersion, brandingVersion)
        assertEquals("476", versionCode)
    }
}

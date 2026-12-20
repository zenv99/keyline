package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme
import pc.identity.SeedWrapper
import java.io.File
import java.nio.file.Files

/**
 * KeyLine 2.2.23: multi-number Phone Link storage, zero-wipe migration from single-number,
 * per-number texting/calling window routing, and verification screenshot.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class JmpMultiLine2223Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val passWrapper = object : SeedWrapper {
        override fun wrap(raw: ByteArray): ByteArray = raw.copyOf()
        override fun unwrap(wrapped: ByteArray): ByteArray = wrapped.copyOf()
        override val hardwareBacked = false
        override val strongBox = false
    }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(
        PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L),
        now,
        pc.license.PremiumLicense.publicKeyOf(seed),
    )

    @Test fun migrates_single_number_without_wiping_and_isolates_multiple_lines() {
        val dir = Files.createTempDirectory("kl-multiline-").toFile()
        try {
            val legacyVault = JmpVault(dir, passWrapper)
            val legacyAcct = JmpAccount("alice@jabber.fr", "secret1")
            legacyVault.saveAccount(legacyAcct)
            val legacyMsg = JmpText("m1", "+15135550101", false, "Existing chat before upgrade", 1000L, JmpText.State.RECEIVED)
            legacyVault.saveTexts(listOf(legacyMsg))

            val mv = JmpMultiVault(dir, passWrapper)
            val migrated = mv.lines()
            assertEquals(1, migrated.size)
            assertEquals(JmpMultiVault.PRIMARY_ID, migrated[0].id)
            assertEquals("alice@jabber.fr", migrated[0].account.bareJid)
            assertEquals(listOf(legacyMsg), mv.vaultFor(migrated[0].id).texts())

            mv.updateNumber(migrated[0].id, "+15135550199")
            val second = mv.addLine(JmpAccount("bob@yax.im", "secret2"), number = "+14155550123")
            assertEquals(2, mv.lines().size)
            assertNotEquals(migrated[0].id, second.id)

            val secondMsg = JmpText("m2", "+12125550188", true, "Second line text", 2000L, JmpText.State.SENT)
            mv.vaultFor(second.id).saveTexts(listOf(secondMsg))
            assertEquals(listOf(legacyMsg), mv.vaultFor(migrated[0].id).texts())
            assertEquals(listOf(secondMsg), mv.vaultFor(second.id).texts())

            mv.removeLine(second.id)
            assertEquals(1, mv.lines().size)
            assertEquals("+1 513-555-0199", mv.lines()[0].displayTitle)
            assertEquals(listOf(legacyMsg), mv.vaultFor(migrated[0].id).texts())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun multi_number_ui_routes_each_number_and_renders_screenshot() {
        var openedLine: String? = null
        var addedCount = 0
        val lines = listOf(
            JmpLineUi("primary", "+1 513-555-0199", "line1@jabber.fr", JmpClient.Status.ONLINE, unread = 2, onOpen = { openedLine = "primary" }),
            JmpLineUi("work2", "+1 415-555-0123", "line2@yax.im", JmpClient.Status.ONLINE, unread = 0, onOpen = { openedLine = "work2" }),
        )
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        JmpActivateScreen(
                            license = active,
                            onGetPhoneLink = {},
                            onMoveNumber = {},
                            onBack = {},
                            opener = LinkOpener {},
                            onGetNumber = {},
                            lines = lines,
                            onAddNumber = { addedCount++ },
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("kl-pl-lines").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("kl-pl-line-primary").performScrollTo().performClick()
        assertEquals("primary", openedLine)
        rule.onNodeWithTag("kl-pl-line-work2").performScrollTo().performClick()
        assertEquals("work2", openedLine)
        rule.onNodeWithTag("kl-pl-add-number").performScrollTo().performClick()
        assertEquals(1, addedCount)

        val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
        if (out != null) {
            rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
            val v = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
            File(out, "kl-2223-multi-number-phonelink.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun texts_screen_displays_active_line_label() {
        rule.setContent {
            KeylineTheme {
                JmpTextsScreen(
                    texts = emptyList(),
                    status = JmpClient.Status.ONLINE,
                    onOpen = {},
                    onBack = {},
                    lineLabel = "+1 513-555-0199",
                )
            }
        }
        rule.onNodeWithTag("kl-jmp-line-label").assertTextEquals("+1 513-555-0199")
    }
}

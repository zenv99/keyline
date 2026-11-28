package pc.android

import androidx.activity.ComponentActivity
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

/** KeyLine 2.0 consent ("one tap agree to enter"), copy from 14.1 Legal legal-2.0/consent.txt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeylineConsent20Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory }
    private val legal = File(System.getProperty("keyline.legalDir") ?: "legal-2.0")

    @Test fun record_round_trip_and_variants() {
        val r = KeylineConsent.current(3, 1_764_000_000_000)
        assertEquals(r, KeylineConsent.Record.decode(r.encode()))
        assertEquals("3;2.0;2.0;1764000000000", r.encode())
        assertNull(KeylineConsent.Record.decode("junk"))
        assertEquals(KeylineConsent.Variant.FIRST_LAUNCH, KeylineConsent.variant(null, hasProfile = false, operatorsUpdatedConditions = false))
        assertEquals("1.x upgrade sees the sheet once", KeylineConsent.Variant.EXISTING_1X, KeylineConsent.variant(null, hasProfile = true, operatorsUpdatedConditions = false))
        assertNull(KeylineConsent.variant(r, true, false))
        assertEquals("upstream updated conditions still prompt", KeylineConsent.Variant.UPDATED, KeylineConsent.variant(r, true, true))
        assertEquals(KeylineConsent.Variant.UPDATED, KeylineConsent.variant(r.copy(termsVersion = "1.9"), true, false))
        assertTrue(KeylineConsent.blocksChatStart(null)); assertFalse(KeylineConsent.blocksChatStart(r))
    }

    @Test fun copy_is_legal_text_exactly() {
        if (!legal.isDirectory) return
        val c = File(legal, "consent.txt").readText().replace(Regex("\\s+"), " ")
        (KeylineConsent.A_BODY + KeylineConsent.B_BODY + listOf(KeylineConsent.A_TITLE, KeylineConsent.B_TITLE, KeylineConsent.C_TITLE, KeylineConsent.A_SMALL_PRINT,
            KeylineConsent.B_DECLINE, KeylineConsent.A_DECLINE, KeylineConsent.AGREE)).forEach { assertTrue(it, c.contains(it.replace("\\\"", "\""))) }
        assertEquals("bundled terms.txt is Legal's text, unedited", File(legal, "terms.txt").readText(), File(root, "pc-android/src/main/assets/legal/terms.txt").readText())
        assertEquals("bundled privacy-2.0.txt is Legal's final text, as-is", File(legal, "privacy-2.0.txt").readText(), File(root, "pc-android/src/main/assets/legal/privacy-2.0.txt").readText())
        assertEquals("[EFFECTIVE DATE] is filled from one constant", "Effective date: X", KeylineConsent.fillEffectiveDate("Effective date: [EFFECTIVE DATE]").replace(KeylineConsent.EFFECTIVE_DATE, "X"))
        assertTrue(KeylineConsent.A_BODY.any { it.contains("13 or older") } && KeylineConsent.B_BODY.any { it.contains("13 or older") })
        assertTrue(KeylineConsent.A_BODY.any { it.contains("911, 112") })
    }

    @Test fun viewer_reflows_hard_wrapped_legal_text_without_changing_words() {
        for (d in listOf("terms.txt", "privacy-2.0.txt")) {
            val raw = File(root, "pc-android/src/main/assets/legal/$d").readText()
            val r = KeylineConsent.reflow(raw)
            assertEquals("$d: same words", raw.split(Regex("\\s+")).filter { it.isNotEmpty() }, r.split(Regex("\\s+")).filter { it.isNotEmpty() })
            assertEquals("$d: same paragraph breaks", Regex("\n[ \t]*\n").findAll(raw).count(), Regex("\n\n").findAll(r).count())
            assertTrue("$d: much fewer lines", r.lines().size < raw.lines().size / 2)
            assertFalse("$d: no line ends mid-sentence before a lowercase line",
                r.lines().zipWithNext().any { (a, b) -> a.isNotBlank() && b.isNotBlank() && a.any { it.isLowerCase() } && a.trimEnd().last() !in ".:;!?" && b.trim().first().isLowerCase() })
        }
        val t = KeylineConsent.reflow(File(root, "pc-android/src/main/assets/legal/terms.txt").readText()).lines()
        assertTrue(t.contains("1. ACCEPTING THESE TERMS")); assertTrue(t.contains("KeyLine is for people 13 and older."))
        assertTrue(t.contains("KEYLINE TERMS OF USE"))
        val p = KeylineConsent.reflow(File(root, "pc-android/src/main/assets/legal/privacy-2.0.txt").readText()).lines()
        assertTrue(p.any { it.startsWith("Retention. We keep emails") } && p.any { it.startsWith("International transfers. ") })
        assertTrue(p.contains("- InFlux Technologies Limited (Flux), on servers under simplexonflux.com"))
    }

    /** 2.1: the owner-approved finals (28 Nov 2026), effective 28 November 2026; update these hashes with any text change. */
    @Test fun bundled_legal_texts_are_the_14_1_approved_versions() {
        fun sha(d: String) = java.security.MessageDigest.getInstance("SHA-256").digest(File(root, "pc-android/src/main/assets/legal/$d").readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("9e2790c6cb3ede85e6ce20acd3abdebf453afc0ab69071cce9b9df9ccf795c8c", sha("terms.txt"))
        assertEquals("deb31716c2b6a082e3ff23b003682d27bc210d21d684952c009b423e5b67f2e4", sha("privacy-2.0.txt"))
    }

    @Test fun bundled_final_texts_have_no_draft_markers() {
        for (d in listOf("terms.txt", "privacy-2.0.txt")) {
            val raw = File(root, "pc-android/src/main/assets/legal/$d").readText()
            for (m in listOf("DRAFT", "CHANGE LIST", "PLACEHOLDER", "UNCONFIRMED")) assertFalse("$d contains $m", raw.contains(m))
        }
    }

    @Test fun final_texts_pass_the_release_gate() {
        assertFalse(KeylineConsent.LEGAL_DRAFT) // owner approved the final texts, 28 Nov 2026
        assertEquals("28 November 2026", KeylineConsent.EFFECTIVE_DATE)
        val gate = ProcessBuilder("python3", File(root, "scripts/check-keyline-legal-approved.py").path).redirectErrorStream(true).start()
        val out = gate.inputStream.bufferedReader().readText()
        assertEquals("release gate passes the approved finals: $out", 0, gate.waitFor())
    }

    @Test fun first_launch_screen_one_button_three_bundled_links_nothing_preselected() {
        var agreed = 0; var declined = 0; val opened = mutableListOf<KeylineConsent.Doc>()
        rule.setContent { KeylineTheme { KeylineConsentScreen(KeylineConsent.Variant.FIRST_LAUNCH, { agreed++ }, { declined++ }, { opened += it }) } }
        rule.onNodeWithTag("kl-consent-title").assertTextEquals("Welcome to KeyLine")
        rule.onNodeWithTag("kl-consent-notice").assertTextEquals("KeyLine is an app for using the SimpleX network.")
        rule.onNodeWithTag("kl-consent-agree").assertTextEquals("Agree and continue")
        rule.onNodeWithTag("kl-consent-decline").assertTextEquals("Close app")
        rule.onAllNodes(isToggleable()).assertCountEquals(0) // no checkbox, nothing preselected
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0) // no sign-up fields
        KeylineConsent.Doc.values().forEach { rule.onNodeWithTag(it.tag).performScrollTo().performClick() }
        assertEquals(KeylineConsent.Doc.values().toList(), opened)
        rule.onNodeWithTag("kl-consent-decline").performClick(); assertEquals(1, declined); assertEquals(0, agreed)
        rule.onNodeWithTag("kl-consent-agree").performClick(); assertEquals(1, agreed)
    }

    @Test fun existing_users_sheet() {
        rule.setContent { KeylineTheme { KeylineConsentScreen(KeylineConsent.Variant.EXISTING_1X, {}, {}, {}) } }
        rule.onNodeWithTag("kl-consent-title").assertTextEquals("Updated terms for KeyLine")
        rule.onNodeWithTag("kl-consent-decline").assertTextEquals("Not now (close app)")
    }

    @Test fun docs_are_bundled_assets_not_urls() {
        KeylineConsent.Doc.values().forEach { assertTrue(it.asset, File(root, "pc-android/src/main/assets/${it.asset}").readText().length > 500) }
        val src = File(root, "pc-android/src/main/kotlin/pc/android/home/KeylineConsent.kt").readText()
        assertFalse("no network in the consent screen", Regex("https?://|openUri|ACTION_VIEW").containsMatchIn(src))
    }

    @Test fun legal_contact_row_opens_the_approved_address() {
        assertEquals("mailto:privacy@keyline.tech", CONTACT_URI)
        rule.setContent { KeylineTheme { LegalCreditsScreen({}) } }
        rule.onNodeWithTag("kl-legal-contact").performScrollTo().assertIsDisplayed().assertTextEquals("Contact KeyLine")
    }

    @Test fun notice_on_legal_and_about() {
        rule.setContent { KeylineTheme { LegalCreditsScreen({}, consentRecord = KeylineConsent.current(1, 0)) } }
        rule.onNodeWithTag("kl-legal-notice").assertTextEquals(KeylineConsent.NOTICE)
        rule.onNodeWithTag("kl-legal-consent-record").assertExists()
        val tabs = File(root, "pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").readText()
        assertTrue(tabs.contains("Text(KeylineConsent.NOTICE, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().testTag(\"kl-about-notice\"))"))
    }
}

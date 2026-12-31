package pc.android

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
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class KeylinePurchaseCodeUnchangedTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val tel = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
    private val done = CommandStep(JmpNodes.REGISTER, "s1", CmdStatus.COMPLETED, null, emptyList(), emptySet(), null, emptyList())

    private fun step(vararg fields: FormField) = CommandStep(JmpNodes.REGISTER, "s1", CmdStatus.EXECUTING,
        DataForm("form", "Code", fields = fields.toList()), emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())

    private var xml: String? = null
    private var loads = 0

    private fun show(initial: CommandStep, extra: Boolean? = false, extraCode: String? = null) {
        rule.setContent {
            KeylineTheme {
                GnJmpSignupScreen(tel = tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                    run = { prev, action, values ->
                        if (prev == null) initial else {
                            xml = JmpXml.commandRequest(JmpNodes.REGISTER, "s1", action, prev.form, values)
                            done
                        }
                    },
                    savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {},
                    previewStep = initial,
                    loadExtraLineCode = if (extraCode == null) null else ({ loads++; extraCode }),
                    extraLineOrder = extra)
            }
        }
        rule.waitForIdle()
    }

    private fun send(): String {
        rule.onNodeWithTag("kl-gn-q-next").performScrollTo().performClick()
        rule.waitUntil(10_000) { xml != null }
        val m = Regex("<field var='code'>(?:<value>(.*?)</value>)?</field>", RegexOption.DOT_MATCHES_ALL).find(xml!!)
        assertNotNull(xml, m)
        return m!!.groupValues[1]
    }

    private fun code(initial: List<String> = emptyList(), required: Boolean = false) =
        FormField("code", FieldType.TEXT_SINGLE, "Referral code", required = required, values = initial)

    @Test fun default_referral_code_is_sent_without_a_prefix() {
        show(step(code()))
        rule.onNodeWithTag("kl-gn-q-code").assertTextContains("BRWZXGIQ")
        assertEquals("BRWZXGIQ", send())
    }

    @Test fun typed_code_keeps_case_and_characters_and_trims_only_surrounding_whitespace() {
        show(step(code()))
        rule.onNodeWithTag("kl-gn-q-code").performScrollTo().performTextReplacement(" \tbrw AbC-234\n ")
        assertEquals("brw AbC-234", send())
    }

    @Test fun code_supplied_by_jmp_is_sent_unchanged() {
        show(step(code(listOf("  Bq2WxYzA  "), required = true)))
        assertEquals("Bq2WxYzA", send())
    }

    @Test fun removed_code_is_sent_empty() {
        show(step(code()))
        rule.onNodeWithTag("kl-gn-q-code-remove").performScrollTo().performClick()
        assertEquals("", send())
    }

    @Test fun purchase_that_is_not_an_extra_line_keeps_its_referral_code() {
        show(step(code()), extra = false, extraCode = "pBQ2WXYZA")
        rule.onNodeWithTag("kl-gn-q-code").assertTextContains("BRWZXGIQ")
        assertEquals("BRWZXGIQ", send())
        assertEquals(0, loads)
    }

    @Test fun extra_line_sends_jmps_own_code_including_its_prefix() {
        val reply = JmpXml.parseCommand(
            "<command xmlns='http://jabber.org/protocol/commands' node='subaccount' sessionid='p1' status='completed'>" +
            "<x xmlns='jabber:x:data' type='result'><field var='code' type='text-single'><value> pBQ2WXYZA\n</value></field></x></command>")
        val fromJmp = JmpCodeExtract.lineCode(reply)
        assertEquals("pBQ2WXYZA", fromJmp)
        show(step(code()), extra = true, extraCode = fromJmp)
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-gn-extra-line-filled").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("pBQ2WXYZA", send())
    }

    @Test fun plain_form_serialization_only_trims_registration_codes() {
        val form = DataForm("form", fields = listOf(code(), FormField("note", FieldType.TEXT_SINGLE)))
        val sent = JmpXml.commandRequest(JmpNodes.REGISTER, "s1", CmdAction.NEXT, form,
            mapOf("code" to listOf("\n brwZXGIQ \t"), "note" to listOf(" keep spaces ")))
        assertTrue(sent, sent.contains("<field var='code'><value>brwZXGIQ</value></field>"))
        assertTrue(sent, sent.contains("<field var='note'><value> keep spaces </value></field>"))
        val fallback = DataForm("form", fields = listOf(code(listOf(" AbC123 "))))
        assertTrue(JmpXml.commandRequest(JmpNodes.REGISTER, "s1", CmdAction.NEXT, fallback).contains("<value>AbC123</value>"))
        assertEquals("pBQ2WXYZA", JmpGuide.extraLineSubmission(form, emptyMap(), " pBQ2WXYZA ")["code"]?.singleOrNull() ?: JmpGuide.extraLineSubmission(DataForm("form", fields = listOf(code(required = true))), emptyMap(), " pBQ2WXYZA ")["code"]?.single())
    }

    @Test fun both_guided_and_plain_code_fields_disable_keyboard_corrections() {
        assertEquals(false, JmpCodeKeyboardOptions.autoCorrectEnabled)
        assertEquals(androidx.compose.ui.text.input.KeyboardCapitalization.None, JmpCodeKeyboardOptions.capitalization)
        fun src(name: String) = listOf(File("src/phonelink/$name"), File("pc-android/src/phonelink/$name")).first { it.isFile }.readText()
        assertTrue(src("kotlin/pc/android/phonelink/GetNumberScreens.kt").contains("keyboardOptions = if (name == \"code\") JmpCodeKeyboardOptions"))
        assertTrue(src("kotlin/pc/android/phonelink/JmpScreens.kt").contains("code = name == \"code\" && f.type == FieldType.TEXT_SINGLE"))
        assertTrue(src("entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt").contains("loadExtraLineCode = if (gn.extraLine && savedLines.isNotEmpty()"))
    }
}

package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.*
import pc.identity.SeedWrapper
import pc.android.phonelink.jmp.*
import java.io.IOException
import java.nio.file.Files
import java.security.KeyStoreException

/**
 * 2.2.22 JMP signup diagnostics + backup XMPP registration server tests:
 * - Step-by-step log lines contain step names and error class names only (never JIDs/usernames/passwords).
 * - Distinct SAVE_FAILED message + E-REG-SAVE error code when local phone save fails.
 * - Automatic ordered fallback across verified backup servers when primary fails.
 * - Failure UI in both JmpOnboardCard and GnJmpSignupScreen shows the short error code + Share log button.
 */
class JmpSignup2222DiagTest {
    private fun vault() = JmpVault(Files.createTempDirectory("jmpsignup2222").toFile(), SoftWrapper())

    private class ScriptedRegistrar(
        private val onRegister: (domain: String, user: String, pw: String) -> Unit,
        private val onCanSignIn: (JmpAccount) -> Boolean = { false },
    ) : JmpRegistrar {
        val tried = ArrayList<String>()
        val creds = ArrayList<Pair<String, String>>()
        override fun register(domain: String, username: String, password: String, net: JmpNet) {
            tried += domain
            creds += username to password
            onRegister(domain, username, password)
        }
        override fun canSignIn(account: JmpAccount, net: JmpNet): Boolean = onCanSignIn(account)
    }

    @Test fun default_domains_include_verified_backups_in_order() {
        assertEquals(listOf("jabber.fr", "yax.im", "xmpp.party"), JmpSignup.DOMAINS)
    }

    @Test fun fallback_to_backup_server_when_primary_fails_and_logs_without_secrets() {
        val logs = ArrayList<String>()
        val v = vault()
        val signed = ArrayList<JmpAccount>()
        val reg = ScriptedRegistrar(onRegister = { domain, _, _ ->
            if (domain == "jabber.fr") throw JmpRegisterException(JmpSignupReason.OFFLINE, JmpSignupCodes.CONN)
        })
        val s = JmpSignup(
            reg, v,
            signIn = { v.saveAccount(it); signed += it },
            net = { JmpNet() },
            random = java.util.Random(42),
            log = { logs += it },
        )

        val acc = s.run()
        assertNotNull(acc)
        assertTrue(acc!!.jid.endsWith("@yax.im"))
        assertEquals(listOf("jabber.fr", "yax.im"), reg.tried)
        assertEquals(1, signed.size)
        assertEquals(JmpSignupState.Phase.DONE, s.state.value.phase)
        assertTrue(logs.any { it.contains("step=fallback") && it.contains("from=jabber.fr") && it.contains("next=yax.im") })
        assertTrue(logs.any { it.contains("step=ok") && it.contains("host=yax.im") })

        // Security invariant: NEVER leak username, JID, or password into any log line.
        val joined = logs.joinToString("\n")
        for ((user, pw) in reg.creds) {
            assertFalse("username leaked in logs", joined.contains(user))
            assertFalse("password leaked in logs", joined.contains(pw))
        }
        assertFalse("JID leaked in logs", joined.contains(acc.jid))
    }

    @Test fun fallback_reaches_third_server_when_first_two_fail() {
        val logs = ArrayList<String>()
        val v = vault()
        val reg = ScriptedRegistrar(onRegister = { domain, _, _ ->
            when (domain) {
                "jabber.fr" -> throw JmpRegisterException(JmpSignupReason.RATE_LIMIT, JmpSignupCodes.RATE)
                "yax.im" -> throw JmpRegisterException(JmpSignupReason.NEEDS_WEB, JmpSignupCodes.WEB)
            }
        })
        val s = JmpSignup(
            reg, v,
            signIn = { v.saveAccount(it) },
            net = { JmpNet() },
            random = java.util.Random(99),
            log = { logs += it },
        )

        val acc = s.run()
        assertNotNull(acc)
        assertTrue(acc!!.jid.endsWith("@xmpp.party"))
        assertEquals(listOf("jabber.fr", "yax.im", "xmpp.party"), reg.tried)
        assertTrue(logs.any { it.contains("step=ok") && it.contains("host=xmpp.party") })
    }

    @Test fun local_save_pending_failure_returns_save_failed_and_e_reg_save() {
        val logs = ArrayList<String>()
        val badWrapper = object : SeedWrapper {
            override fun wrap(plain: ByteArray): ByteArray = throw KeyStoreException("keystore locked secret_user@jabber.fr")
            override fun unwrap(wrapped: ByteArray): ByteArray = wrapped
            override val hardwareBacked = false
            override val strongBox = false
        }
        val v = JmpVault(Files.createTempDirectory("jmpsavefail1").toFile(), badWrapper)
        val reg = ScriptedRegistrar(onRegister = { _, _, _ -> fail("should not call registrar when local save fails") })
        val s = JmpSignup(reg, v, signIn = {}, net = { JmpNet() }, random = java.util.Random(1), log = { logs += it })

        assertNull(s.run())
        assertEquals(JmpSignupState.Phase.FAILED, s.state.value.phase)
        assertEquals(JmpSignupReason.SAVE_FAILED, s.state.value.reason)
        assertEquals(JmpSignupCodes.SAVE, s.state.value.errorCode)
        assertEquals(PhoneLinkCopy.ONB_SAVE_FAILED, PhoneLinkCopy.onboardError(JmpSignupReason.SAVE_FAILED))
        assertNotEquals(PhoneLinkCopy.ONB_OFFLINE, PhoneLinkCopy.onboardError(JmpSignupReason.SAVE_FAILED))
        assertTrue(logs.any { it.contains("step=save_pending") && it.contains("err: KeyStoreEx") })
        assertFalse(logs.joinToString("\n").contains("secret_user"))
    }

    @Test fun local_save_account_failure_returns_save_failed_not_offline() {
        val logs = ArrayList<String>()
        val v = vault()
        val reg = ScriptedRegistrar(onRegister = { _, _, _ -> })
        val s = JmpSignup(
            reg, v,
            signIn = { throw IOException("disk full") },
            net = { JmpNet() },
            random = java.util.Random(2),
            log = { logs += it },
        )

        assertNull(s.run())
        assertEquals(JmpSignupState.Phase.FAILED, s.state.value.phase)
        assertEquals(JmpSignupReason.SAVE_FAILED, s.state.value.reason)
        assertEquals(JmpSignupCodes.SAVE, s.state.value.errorCode)
        assertTrue(logs.any { it.contains("step=save_account") && it.contains("err: IOEx") })
        for ((user, pw) in reg.creds) {
            assertFalse(logs.joinToString("\n").contains(user))
            assertFalse(logs.joinToString("\n").contains(pw))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JmpSignup2222DiagUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(
        PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L),
        now,
        pc.license.PremiumLicense.publicKeyOf(seed),
    )
    private val noop = LinkOpener { }
    private val tel = JmpTel("+15135550199", "+1 (513) 555-0199", "Cincinnati, OH")

    @Test fun onboard_card_shows_error_code_and_share_log_button() {
        var shared = 0
        val failed = JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.SAVE_FAILED, JmpSignupCodes.SAVE)
        rule.setContent {
            val ui = JmpOnboardUi(failed, {}, {}, onShareLog = { shared++ })
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                JmpOnboardCard(JmpStepUi(JmpClient.Status.SIGNED_OUT, null, { _, _ -> }, {}, {}, {}, ui), ui)
            }
        }
        rule.onNodeWithTag("kl-jmp-onb-error").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(PhoneLinkCopy.ONB_SAVE_FAILED).assertExists()
        rule.onNodeWithTag("kl-jmp-onb-code").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Code: E-REG-SAVE").assertExists()
        rule.onNodeWithTag("kl-jmp-onb-share-log").performScrollTo().assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(1, shared)
    }

    @Test fun gn_jmp_signup_failure_shows_error_code_and_share_log_button() {
        var shared = 0
        var retried = 0
        rule.setContent {
            GnJmpSignupScreen(
                tel = tel,
                ready = false,
                preparing = false,
                prepareError = PhoneLinkCopy.ONB_OFFLINE,
                onRetryPrepare = { retried++ },
                run = { _, _, _ -> error("unused") },
                savedPayUrl = "",
                payOpened = false,
                onPayUrl = {},
                onPayOpened = {},
                onDone = {},
                onPickAnother = {},
                onBack = {},
                opener = noop,
                payOpener = noop,
                prepareErrorCode = JmpSignupCodes.CONN,
                onShareLog = { shared++ },
            )
        }
        rule.onNodeWithTag("kl-gn-prepare-error-text").assertIsDisplayed()
        rule.onNodeWithTag("kl-gn-prepare-error-code").assertIsDisplayed()
        rule.onNodeWithText("Code: E-REG-CONN").assertExists()
        rule.onNodeWithTag("kl-gn-prepare-error-share-log").assertIsDisplayed().performClick()
        rule.onNodeWithTag("kl-gn-prepare-error-retry").performClick()
        rule.waitForIdle()
        assertEquals(1, shared)
        assertEquals(1, retried)
    }
}

package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 2.2.16 in-app JMP sign-up: XEP-0077 XML, one account per tap, pending reuse, copy. No network (fake registrar). */
class JmpSignup2216Test {
    private class FakeRegistrar(var fail: JmpSignupReason? = null, var signInOk: Boolean = true) : JmpRegistrar {
        val registers = AtomicInteger(); val checks = AtomicInteger(); var gate: CountDownLatch? = null; val entered = CountDownLatch(1)
        val names = ArrayList<String>()
        override fun register(domain: String, username: String, password: String, net: JmpNet) {
            registers.incrementAndGet(); synchronized(names) { names += username + "@" + domain }
            entered.countDown(); gate?.await(5, TimeUnit.SECONDS)
            fail?.let { throw JmpRegisterException(it) }
        }
        override fun canSignIn(account: JmpAccount, net: JmpNet): Boolean { checks.incrementAndGet(); return signInOk }
    }
    private fun vault() = JmpVault(Files.createTempDirectory("jmpsignup").toFile(), SoftWrapper())
    private fun signup(r: JmpRegistrar, v: JmpVault, signed: MutableList<JmpAccount> = ArrayList()) =
        JmpSignup(r, v, signIn = { v.saveAccount(it); signed += it }, net = { JmpNet() }, random = java.util.Random(7), domains = listOf(JmpSignup.DOMAIN))

    @Test fun ibr_submit_is_escaped_and_get_is_plain() {
        assertEquals("<query xmlns='jabber:iq:register'/>", JmpIbr.GET)
        val x = JmpIbr.submit("ab<c", "p&'\"")
        assertTrue(x.contains("<username>ab&lt;c</username>")); assertTrue(x.contains("<password>p&amp;&apos;&quot;</password>"))
    }

    @Test fun ibr_check_accepts_only_username_password() {
        val ns = "xmlns='jabber:iq:register'"
        assertNull(JmpIbr.check("<query $ns><instructions>Choose</instructions><username/><password/></query>"))
        assertNull(JmpIbr.check("<query $ns><username/><password/><x xmlns='jabber:x:data' type='form'>" +
            "<field var='FORM_TYPE' type='hidden'><value>jabber:iq:register</value></field>" +
            "<field var='username' type='text-single'><required/></field><field var='password' type='text-private'><required/></field></x></query>"))
        assertEquals(JmpSignupReason.NEEDS_WEB, JmpIbr.check("<query $ns><username/><password/><x xmlns='jabber:x:data' type='form'>" +
            "<field var='ocr' type='text-single'><media xmlns='urn:xmpp:media-element'/><required/></field></x></query>"))
        assertEquals(JmpSignupReason.NEEDS_WEB, JmpIbr.check("<query $ns><username/><password/><email/></query>"))
        assertEquals(JmpSignupReason.NEEDS_WEB, JmpIbr.check("<query $ns><instructions>Go to the site</instructions><x xmlns='jabber:x:oob'><url>https://example.org/</url></x></query>"))
        assertEquals(JmpSignupReason.REFUSED, JmpIbr.check("<query $ns><registered/><username>a</username><password/></query>"))
        assertEquals(JmpSignupReason.REFUSED, JmpIbr.check("<!DOCTYPE x [<!ENTITY a 'b'>]><query $ns/>"))
    }

    @Test fun ibr_error_conditions_map() {
        assertEquals(JmpSignupReason.TAKEN, JmpIbr.reasonFor("conflict"))
        assertEquals(JmpSignupReason.RATE_LIMIT, JmpIbr.reasonFor("policy-violation"))
        assertEquals(JmpSignupReason.RATE_LIMIT, JmpIbr.reasonFor("resource_constraint"))
        assertEquals(JmpSignupReason.REFUSED, JmpIbr.reasonFor("not-allowed"))
        assertEquals(JmpSignupReason.REFUSED, JmpIbr.reasonFor("not-acceptable"))
    }

    @Test fun creds_shape() {
        val r = java.security.SecureRandom()
        repeat(200) {
            assertTrue(Regex("^[a-z][a-z0-9]{11}$").matches(JmpCreds.username(r)))
            assertTrue(Regex("^[A-Za-z0-9]{24}$").matches(JmpCreds.password(r)))
        }
    }

    @Test fun one_tap_makes_one_account_and_signs_in() {
        val r = FakeRegistrar(); val v = vault(); val signed = ArrayList<JmpAccount>(); val s = signup(r, v, signed)
        val a = s.run()!!
        assertEquals(1, r.registers.get()); assertEquals(listOf(a), signed); assertTrue(a.jid.endsWith("@jabber.fr"))
        assertNull(v.pending()); assertEquals(a.jid, v.account()!!.jid); assertEquals(JmpSignupState.Phase.DONE, s.state.value.phase)
        // A saved sign-in: the next tap makes nothing.
        assertEquals(a.jid, s.run()!!.jid); assertEquals(1, r.registers.get()); assertEquals(1, signed.size)
    }

    @Test fun lost_answer_keeps_pending_and_next_tap_reuses_it() {
        val r = FakeRegistrar(fail = JmpSignupReason.UNKNOWN); val v = vault(); val signed = ArrayList<JmpAccount>(); val s = signup(r, v, signed)
        assertNull(s.run()); assertEquals(JmpSignupReason.UNKNOWN, s.state.value.reason)
        val p = v.pending()!!; assertNull(v.account())
        r.fail = null; r.signInOk = true
        val a = s.run()!!
        assertEquals(p.jid, a.jid); assertEquals(1, r.registers.get()); assertEquals(1, r.checks.get()); assertNull(v.pending())
    }

    @Test fun pending_that_does_not_work_is_replaced_once() {
        val r = FakeRegistrar(fail = JmpSignupReason.OFFLINE); val v = vault(); val s = signup(r, v)
        assertNull(s.run()); assertNotNull(v.pending())
        r.fail = null; r.signInOk = false
        val a = s.run()!!
        assertEquals(2, r.registers.get()); assertNotEquals(r.names[0], a.jid); assertEquals(r.names[1], a.jid)
    }

    @Test fun clear_no_forgets_pending_and_shows_reason() {
        for (reason in listOf(JmpSignupReason.TAKEN, JmpSignupReason.REFUSED, JmpSignupReason.NEEDS_WEB, JmpSignupReason.RATE_LIMIT)) {
            val r = FakeRegistrar(fail = reason); val v = vault(); val s = signup(r, v)
            assertNull(s.run()); assertNull(v.pending()); assertNull(v.account())
            assertEquals(JmpSignupState.Phase.FAILED, s.state.value.phase); assertEquals(reason, s.state.value.reason)
            assertEquals(JmpSignupCodes.forReason(reason), s.state.value.errorCode); assertEquals(1, r.registers.get())
        }
    }

    @Test fun second_tap_while_working_does_nothing() {
        val r = FakeRegistrar().apply { gate = CountDownLatch(1) }; val v = vault(); val s = signup(r, v)
        val t = Thread { s.run() }.apply { start() }
        assertTrue(r.entered.await(5, TimeUnit.SECONDS))
        assertEquals(JmpSignupState.Phase.WORKING, s.state.value.phase)
        assertNull(s.run()); assertNull(s.run())
        r.gate!!.countDown(); t.join(5000)
        assertEquals(1, r.registers.get()); assertNotNull(v.account())
    }

    @Test fun vault_pending_roundtrip_and_sign_out_clears_it() {
        val d = Files.createTempDirectory("jmpvault").toFile(); val v = JmpVault(d, SoftWrapper())
        v.savePending(JmpAccount("abc123def456@jabber.fr", "Secret123"))
        assertEquals("abc123def456@jabber.fr", v.pending()!!.jid)
        assertFalse(java.io.File(d, JmpVault.PENDING).readBytes().toString(Charsets.ISO_8859_1).contains("Secret123"))
        v.clear(); assertNull(v.pending())
    }

    @Test fun copy_is_short_listed_and_clean() {
        PhoneLinkCopy.ONB_STRINGS.forEach { assertTrue(it, it in PhoneLinkCopy.NEW_STRINGS); assertTrue(it, it.length <= 80) }
        JmpSignupReason.values().forEach { assertTrue(PhoneLinkCopy.onboardError(it) in PhoneLinkCopy.ONB_STRINGS) }
        val bad = Regex("(?i)your number|\\bown\\b|lifetime|end-to-end encrypted|SimpleX|referral|\\babout\\b|archon")
        PhoneLinkCopy.ONB_STRINGS.forEach { assertFalse(it, bad.containsMatchIn(it)) }
    }
}

/** Compose checks for the 2.2.16 onboarding card and the bring-my-number hand-off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JmpOnboard2216UiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L), now, pc.license.PremiumLicense.publicKeyOf(seed))
    private val noop = LinkOpener { }
    private fun step(status: JmpClient.Status, who: String?, ui: JmpOnboardUi?) = JmpStepUi(status, who, { _, _ -> }, {}, {}, {}, ui)

    @Test fun not_signed_in_shows_card_and_one_tap_calls_once() {
        var gets = 0; var brings = 0
        val ui = JmpOnboardUi(JmpSignupState(), { gets++ }, { brings++ })
        val st = step(JmpClient.Status.SIGNED_OUT, null, ui)
        rule.setContent {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                JmpOnboardCard(st, ui)
            }
        }
        rule.onNodeWithTag("kl-jmp-onb").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithTag("kl-jmp-by").assertCountEquals(1)
        rule.onNodeWithText(PhoneLinkCopy.ONB_SUB).assertExists()
        rule.onNodeWithTag("kl-jmp-onb-provider").assertExists(); rule.onNodeWithTag("kl-jmp-onb-not-e2e").assertExists()
        rule.onNodeWithTag("kl-jmp-jid").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-onb-get").assertDoesNotExist()
        assertEquals(0, gets)
        rule.onNodeWithTag("kl-jmp-onb-bring").performScrollTo().performClick(); rule.waitForIdle(); assertEquals(1, brings)
        rule.onNodeWithTag("kl-jmp-onb-have").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-jid").assertExists()
    }

    @Test fun working_disables_get_and_failed_shows_reason() {
        var st by androidx.compose.runtime.mutableStateOf(JmpSignupState(JmpSignupState.Phase.WORKING))
        var gets = 0
        rule.setContent {
            val ui = JmpOnboardUi(st, { gets++ }, {})
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                JmpOnboardCard(step(JmpClient.Status.SIGNED_OUT, null, ui), ui)
            }
        }
        rule.onNodeWithTag("kl-jmp-onb-working").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-onb-get").assertDoesNotExist()
        st = JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.TAKEN); rule.waitForIdle()
        rule.onNodeWithText(PhoneLinkCopy.ONB_TAKEN).assertExists()
        rule.onNodeWithTag("kl-jmp-onb-get").assertDoesNotExist()
    }

    @Test fun signed_in_shows_account_and_no_step3() {
        rule.setContent { JmpActivateScreen(active, {}, {}, {}, opener = noop, jmp = step(JmpClient.Status.ONLINE, "abc@jabber.fr", null)) }
        rule.onNodeWithTag("kl-pl-step3").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-signed-in").assertDoesNotExist()   // 2.2.32: no Jabber card without an active phone number
        rule.onNodeWithTag("kl-jmp-onb").assertDoesNotExist()
    }

    @Test fun two_step_setup_has_muted_signin_link() {
        rule.setContent { JmpActivateScreen(active, {}, {}, {}, opener = noop, jmp = step(JmpClient.Status.SIGNED_OUT, null, null)) }
        rule.onNodeWithTag("kl-pl-step3").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-onb").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-jid").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-signin-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-jmp-jid").assertExists()
    }

    @Test fun command_finished_fires_once_when_done() {
        val finished = ArrayList<CommandStep>()
        rule.setContent { JmpCommandScreen("Get a number", JmpNodes.REGISTER, { _, _, _ -> JmpXml.parseCommand(JmpFixtures.DONE) }, {}, noop, onFinished = { finished += it }) }
        rule.waitForIdle(); assertEquals(1, finished.size); assertTrue(finished[0].done)
    }

    @Test fun command_not_finished_while_executing() {
        val finished = ArrayList<CommandStep>()
        rule.setContent { JmpCommandScreen("Get a number", JmpNodes.REGISTER, { _, _, _ -> JmpXml.parseCommand(JmpFixtures.TN_SEARCH) }, {}, noop, onFinished = { finished += it }) }
        rule.waitForIdle(); assertEquals(0, finished.size)
    }
}

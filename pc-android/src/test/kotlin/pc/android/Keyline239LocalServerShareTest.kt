package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.JmpClient.PasswordChangeResult
import pc.android.phonelink.jmp.call.JmpCall
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.util.DNSUtil
import org.jivesoftware.smack.util.dns.DNSResolver
import org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure
import org.minidns.dnsname.DnsName
import org.minidns.record.SRV

/**
 * Sharing a Phone Link line, tested against a REAL local XMPP server (Prosody 13 on 127.0.0.1:5222, made-up test accounts, no
 * public service). Skipped when no server is listening there. Start it with /workspace/keyline-share-test/start-prosody.sh.
 *
 * Real code under test: SmackJmpTransport (Smack), JmpClient, JmpCallManager, JmpSharedLine, JmpSignup's registrar, JmpVault,
 * JmpMultiVault. Only the JMP gateway is a stand-in: a plain account on a local "cheogram.com" host that sends the texts and
 * call proposals JMP would. Media (the audio) is not tested here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline239LocalServerShareTest {
    private val gwDomain = "cheogram.com"
    private lateinit var gwNumber: String
    private lateinit var gw: SmackJmpTransport
    private val gwSeen = CopyOnWriteArrayList<String>()   // what the stand-in gateway received: "kind|from|payload"
    private val closers = mutableListOf<() -> Unit>()
    private val rnd = java.util.Random()
    private val net = JmpNet()
    private var savedProps: Map<String, String?> = emptyMap()
    private var savedDns: DNSResolver? = null
    private var started = false   // set once setUp got past its skips: tearDown must not undo what was never done

    /** Answers every lookup with 127.0.0.1 and no SRV records, so Smack connects to the local server on port 5222 and asks no outside DNS. */
    private object LoopbackDns : DNSResolver(false) {
        override fun lookupSrvRecords0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableCollection<SRV> = mutableListOf()
        override fun lookupHostAddress0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableList<InetAddress> =
            mutableListOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    }

    private fun resetDefaultTrust(): Boolean = runCatching {
        val p = Class.forName("org.conscrypt.SSLParametersImpl")
        for (n in listOf("defaultX509TrustManager", "defaultParameters")) p.getDeclaredField(n).apply { isAccessible = true }.set(null, null)
        true
    }.getOrDefault(false)

    private fun serverUp(): Boolean = runCatching { java.net.Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)

    @Before fun setUp() {
        assumeTrue("no local XMPP server on 127.0.0.1:5222 (run start-prosody.sh)", serverUp())
        // TLS stays fully checked (certificate chain and the domain name). The local server's own certificate, which names every test domain,
        // is the only extra trust, given to the JVM's default trust store for this test only. No hook in the app's code.
        val trust = System.getProperty("kl.local.xmpp.trust") ?: System.getenv("KL_LOCAL_XMPP_TRUST") ?: "/workspace/keyline-share-test/certs/localtest-trust.p12"
        // The Android TLS library (Conscrypt) keeps the first default trust store of the JVM; in a long run another test may already have set it. Forget it so ours is read.
        assumeTrue("could not reset the JVM's default trust store; run this class on its own", resetDefaultTrust())
        started = true
        savedProps = listOf("javax.net.ssl.trustStore", "javax.net.ssl.trustStoreType", "javax.net.ssl.trustStorePassword").associateWith { System.getProperty(it) }
        System.setProperty("javax.net.ssl.trustStore", trust); System.setProperty("javax.net.ssl.trustStoreType", "PKCS12"); System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        // Nothing may ever leave this machine: every name lookup (Smack's own and the app's fallback) answers with the loopback address.
        JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        JmpConnect.log = { s -> System.err.println("jmp-log: " + s) }
        SmackJmpTransport.setup(null)
        savedDns = DNSUtil.getDNSResolver(); DNSUtil.setDNSResolver(LoopbackDns)
        // The stand-in gateway.
        gwNumber = "+1555" + (1_000_000 + rnd.nextInt(9_000_000))   // 7 random digits: the local server keeps every account from earlier runs
        val gwPw = "gw-" + rnd.nextLong().toString(36) + "-Pw1"
        SmackJmpRegistrar(null).register(gwDomain, gwNumber, gwPw, net)
        gw = SmackJmpTransport(null) { "gw1" }
        gw.listener = object : JmpTransport.Listener {
            override fun onConnected(resumed: Boolean) {}
            override fun onDisconnected(error: Throwable?) {}
            override fun onMessage(fromJid: String, body: String, stanzaId: String?) { gwSeen += "text|$fromJid|$body" }
            override fun onAcked(stanzaId: String) {}
            override fun onSendError(stanzaId: String, condition: String?) {}
            override fun onJmi(fromJid: String, childXml: String) { gwSeen += "jmi|$fromJid|$childXml" }
        }
        gw.connect(JmpAccount("$gwNumber@$gwDomain", gwPw), net)
        closers += { runCatching { gw.disconnect() } }
    }

    @After fun tearDown() {
        closers.reversed().forEach { runCatching { it() } }
        if (!started) return   // setUp was skipped (no local server): nothing to put back
        savedProps.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
        resetDefaultTrust()   // later tests get the normal default again
        DNSUtil.setDNSResolver(savedDns)
        JmpConnect.systemResolve = { h -> InetAddress.getAllByName(h).toList() }
    }

    // ------------------------------------------------------------------ rig

    /** One phone: a real client over the real transport with its own resource and its own encrypted vault folder. */
    private inner class Phone(val name: String, val dir: File = Files.createTempDirectory("kl239$name").toFile(), val wrapper: SoftWrapper = SoftWrapper(),
                              transportWrap: (SmackJmpTransport) -> JmpTransport = { it }) {
        val resource = "keyline-" + name.padEnd(8, '0').take(8)
        val real = SmackJmpTransport(null) { resource }
        val vault = JmpVault(dir, wrapper)
        val client = JmpClient(transportWrap(real), vault, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true },
            sleep = { ms -> delay(minOf(ms, 300L)) }).also { it.externalKeepAlive = true }
        val alerts = CopyOnWriteArrayList<String>()
        init { client.notifier = JmpNotifier { th, b -> alerts += "$th|$b" }; closers += { client.stop(); runCatching { real.disconnect() } } }
        fun signIn(a: JmpAccount) { client.signIn(a) }
        /** ONLINE here is "signed in". The server has handled the phone's presence only once it answers a request sent after it (same stream, in order); a text sent before that reaches only the other phone. */
        fun waitStatus(s: JmpClient.Status, ms: Long = 20_000) {
            until("$name status $s (is ${client.status.value})", ms) { client.status.value == s }
            if (s == JmpClient.Status.ONLINE) {
                val end = System.currentTimeMillis() + ms; var ok = false
                while (!ok && System.currentTimeMillis() < end) ok = real.ping()
                assertTrue("$name: server did not answer after sign-in (status ${client.status.value}, connected ${real.connected})", ok)
            }
        }
        val fullJid: String? get() = real.ownJid
    }

    private fun until(what: String, ms: Long = 15_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        fail("timed out waiting for $what")
    }

    private fun newLine(domain: String = "lines.test"): JmpAccount {
        val user = "u" + java.lang.Long.toString(rnd.nextLong() and 0xffffffffffL, 36)
        val pw = JmpCreds.password(rnd)
        SmackJmpRegistrar(null).register(domain, user, pw, net)
        return JmpAccount("$user@$domain", pw)
    }

    private val lineXmlOk = "<ok/>"
    private fun propose(sid: String) = "<propose xmlns='urn:xmpp:jingle-message:0' id='$sid'><description xmlns='urn:xmpp:jingle:apps:rtp:1' media='audio'/></propose>"

    private fun twoPhones(domain: String = "lines.test"): Triple<JmpAccount, Phone, Phone> {
        val acc = newLine(domain)
        val a = Phone("aaaa0001"); a.signIn(acc); a.waitStatus(JmpClient.Status.ONLINE)
        // The code, exactly as the Share card makes it and as a chat app might break it into lines.
        val code = JmpSharedLine.encode(JmpLine("primary", acc, "+15555550142", "Test line")).chunked(40).joinToString("\n")
        val invite = JmpSharedLine.decode(code)!!
        assertEquals(acc.bareJid, invite.bareJid); assertEquals(acc.password, invite.password)
        val b = Phone("bbbb0002"); b.signIn(invite.toAccount()); b.waitStatus(JmpClient.Status.ONLINE)
        // The server has handled each phone's presence once its carbons answer came back (same stream, in order); texts sent before that can reach only one phone.
        until("carbons on A") { a.client.carbonsOn }; until("carbons on B") { b.client.carbonsOn }
        return Triple(acc, a, b)
    }

    // ------------------------------------------------------------------ 1. join, two resources, texts

    @Test fun second_phone_joins_with_the_code_and_both_are_online_with_separate_resources() {
        val (acc, a, b) = twoPhones()
        assertNotEquals(a.fullJid, b.fullJid)
        assertTrue(a.fullJid!!.startsWith(acc.bareJid + "/")); assertTrue(b.fullJid!!.startsWith(acc.bareJid + "/"))
        until("carbons on A") { a.client.carbonsOn }; until("carbons on B") { b.client.carbonsOn }
    }

    @Test fun a_text_to_the_line_arrives_on_both_phones_once() {
        val (acc, a, b) = twoPhones()
        gw.send(acc.bareJid, "hello line", "t1")
        until("both phones got it") { a.client.texts.value.size == 1 && b.client.texts.value.size == 1 }
        for (p in listOf(a, b)) { val t = p.client.texts.value.single(); assertEquals("hello line", t.body); assertEquals(gwNumber, t.thread); assertFalse(t.out); assertEquals(JmpText.State.RECEIVED, t.state) }
        Thread.sleep(500); assertEquals(1, a.client.texts.value.size); assertEquals(1, b.client.texts.value.size)
        assertEquals(1, a.alerts.size); assertEquals(1, b.alerts.size)
    }

    @Test fun a_text_sent_on_either_phone_shows_on_the_other_without_an_alert() {
        val (acc, a, b) = twoPhones()
        until("carbons on both") { a.client.carbonsOn && b.client.carbonsOn }
        val t1 = a.client.send(gwNumber, "from A")!!
        until("gateway got A's text") { gwSeen.any { it.startsWith("text|") && it.endsWith("|from A") } }
        assertTrue("sent from A's own resource", gwSeen.first { it.endsWith("|from A") }.contains(a.fullJid!!))
        until("B shows A's sent text") { b.client.texts.value.any { it.out && it.body == "from A" } }
        assertEquals(0, b.alerts.size); assertEquals(0, b.client.unreadCount)
        b.client.send(gwNumber, "from B")
        until("A shows B's sent text") { a.client.texts.value.any { it.out && it.body == "from B" } }
        assertEquals(0, a.alerts.size)
        // The reply comes to both.
        gw.send(acc.bareJid, "reply", "t2")
        until("reply on both") { listOf(a, b).all { p -> p.client.texts.value.any { !it.out && it.body == "reply" } } }
        assertEquals(1, a.client.texts.value.count { it.body == "from A" }); assertEquals(1, b.client.texts.value.count { it.body == "from A" })
        assertEquals(JmpText.State.SENT, a.client.texts.value.first { it.id == t1.id }.state)
    }

    @Test fun restart_reconnects_with_the_saved_sign_in_and_keeps_the_texts() {
        val (acc, a, b) = twoPhones()
        gw.send(acc.bareJid, "before restart", "t3")
        until("B got it") { b.client.texts.value.any { it.body == "before restart" } }
        b.client.stop()
        // A new process: a new client and transport over the same saved folder.
        val b2 = Phone("bbbb0002", dir = b.dir, wrapper = b.wrapper)
        assertEquals(1, b2.client.texts.value.size)
        b2.client.start(net); b2.waitStatus(JmpClient.Status.ONLINE)
        gw.send(acc.bareJid, "after restart", "t4")
        until("B2 got it") { b2.client.texts.value.any { it.body == "after restart" } }
        until("A got both") { a.client.texts.value.size == 2 }
    }

    @Test fun a_text_sent_while_the_other_phone_is_offline_does_not_reach_it_later_no_catch_up() {
        // Known limit, documented by this test: KeyLine does not fetch missed texts (no MAM catch-up) for a phone that was offline.
        val (acc, a, b) = twoPhones()
        b.client.stop(); runCatching { b.real.disconnect() }
        gw.send(acc.bareJid, "while B is away", "t5")
        until("A got it") { a.client.texts.value.any { it.body == "while B is away" } }
        val b2 = Phone("bbbb0002", dir = b.dir, wrapper = b.wrapper); b2.client.start(net); b2.waitStatus(JmpClient.Status.ONLINE)
        Thread.sleep(1500)
        assertTrue("B never receives it (documented gap)", b2.client.texts.value.none { it.body == "while B is away" })
    }

    // ------------------------------------------------------------------ 2. calls

    @Test fun an_incoming_call_rings_both_and_decline_on_one_stops_the_other_and_tells_the_caller() {
        val (acc, a, b) = twoPhones()
        gw.sendElement(acc.bareJid, propose("c1"), "p1")
        until("both ring") { a.client.calls.call.value?.state == JmpCall.State.INCOMING && b.client.calls.call.value?.state == JmpCall.State.INCOMING }
        until("caller sees ringing") { gwSeen.any { it.startsWith("jmi|") && it.contains("<ringing") } }
        a.client.calls.decline()
        until("A ended") { a.client.calls.call.value?.state == JmpCall.State.ENDED }
        until("B stopped ringing") { b.client.calls.call.value?.state == JmpCall.State.ENDED }
        assertNull("B shows no missed call", b.client.calls.call.value!!.error)
        until("caller got the reject") { gwSeen.any { it.startsWith("jmi|") && it.contains("<reject") && it.contains("decline") } }
        assertEquals("no stray ring comes back later", JmpCall.State.ENDED, b.client.calls.call.value!!.state)
    }

    @Test fun decline_stops_the_other_phone_even_when_the_server_has_no_carbons() {
        val acc = newLine("nocarbons.test")
        val a = Phone("aaaa0001"); a.signIn(acc); a.waitStatus(JmpClient.Status.ONLINE)
        val b = Phone("bbbb0002"); b.signIn(acc); b.waitStatus(JmpClient.Status.ONLINE)
        assertFalse(a.client.carbonsOn); assertFalse(b.client.carbonsOn)
        gw.sendElement(acc.bareJid, propose("c2"), "p2")
        until("both ring") { a.client.calls.call.value?.state == JmpCall.State.INCOMING && b.client.calls.call.value?.state == JmpCall.State.INCOMING }
        a.client.calls.decline()
        until("B stopped ringing") { b.client.calls.call.value?.state == JmpCall.State.ENDED }
    }

    @Test fun answering_on_one_phone_stops_the_other_and_the_caller_hears_proceed_from_the_answering_phone() {
        val (acc, a, b) = twoPhones()
        gw.sendElement(acc.bareJid, propose("c3"), "p3")
        until("both ring") { a.client.calls.call.value?.state == JmpCall.State.INCOMING && b.client.calls.call.value?.state == JmpCall.State.INCOMING }
        b.client.calls.accept()
        until("A stopped ringing") { a.client.calls.call.value?.state == JmpCall.State.ENDED }
        until("proceed from B") { gwSeen.any { it.startsWith("jmi|") && it.contains("<proceed") && it.contains(b.fullJid!!) } }
        assertEquals(JmpCall.State.CONNECTING, b.client.calls.call.value!!.state)
    }

    @Test fun an_outgoing_call_from_either_phone_reaches_the_gateway_from_that_phone() {
        val (acc, a, b) = twoPhones()
        assertNotNull(a.client.calls.dial(gwNumber))
        until("propose from A") { gwSeen.any { it.startsWith("jmi|") && it.contains("<propose") && it.contains(a.fullJid!!) } }
        a.client.calls.hangUp()
        until("retract") { gwSeen.any { it.contains("<retract") } }
        assertNotNull(b.client.calls.dial(gwNumber))
        until("propose from B") { gwSeen.any { it.startsWith("jmi|") && it.contains("<propose") && it.contains(b.fullJid!!) } }
    }

    // ------------------------------------------------------------------ 3. Stop sharing against the real server

    @Test fun stop_sharing_old_code_and_the_joined_phone_stop_the_owner_keeps_working_a_new_code_works() {
        val (acc, a, b) = twoPhones()
        val oldCode = JmpSharedLine.encode(JmpLine("primary", acc, "+15555550142", "Test line"))
        var committed: String? = null; a.client.onPasswordCommit = { committed = it.password }
        val newPw = JmpCreds.password(rnd)
        assertEquals(PasswordChangeResult.DONE, runBlocking { a.client.changePassword(newPw) })
        assertEquals(newPw, committed); assertEquals(newPw, a.vault.account()!!.password); assertNull(a.vault.passwordChange())
        a.waitStatus(JmpClient.Status.ONLINE)
        // The joined phone is dropped by the server and cannot sign in again.
        b.waitStatus(JmpClient.Status.BAD_LOGIN, 40_000)
        // The old code does not work on a third phone.
        val c = Phone("cccc0003"); c.signIn(JmpSharedLine.decode(oldCode)!!.toAccount()); c.waitStatus(JmpClient.Status.BAD_LOGIN, 30_000)
        // A texts still reach the owner, not the removed phones.
        gw.send(acc.bareJid, "after stop", "t6")
        until("owner got it") { a.client.texts.value.any { it.body == "after stop" } }
        Thread.sleep(500); assertTrue(b.client.texts.value.none { it.body == "after stop" }); assertTrue(c.client.texts.value.isEmpty())
        // A new code (new password) works.
        val d = Phone("dddd0004"); d.signIn(JmpSharedLine.decode(JmpSharedLine.encode(JmpLine("primary", JmpAccount(acc.jid, newPw), "+15555550142", "Test line")))!!.toAccount())
        d.waitStatus(JmpClient.Status.ONLINE)
    }

    @Test fun a_password_change_addressed_to_the_server_domain_works_too_and_so_does_the_account_address() {
        // XEP-0077 shows the server's address; Prosody 13 takes it too (registration_compat). KeyLine sends to the account's own address first.
        val acc = newLine(); val a = Phone("aaaa0011"); a.signIn(acc); a.waitStatus(JmpClient.Status.ONLINE)
        val pw1 = JmpCreds.password(rnd); val pw2 = JmpCreds.password(rnd)
        a.real.iq(acc.domain, "set", JmpIbr.submit(acc.jid.substringBefore('@'), pw1), 20_000)
        val b = Phone("bbbb0012"); b.signIn(JmpAccount(acc.jid, pw1)); b.waitStatus(JmpClient.Status.ONLINE)
        a.real.iq(acc.bareJid, "set", JmpIbr.submit(acc.jid.substringBefore('@'), pw2), 20_000)
        val c = Phone("cccc0013"); c.signIn(JmpAccount(acc.jid, pw2)); c.waitStatus(JmpClient.Status.ONLINE)
    }

    @Test fun a_change_the_server_applies_late_after_the_owner_signed_in_with_the_old_password_still_lets_the_owner_in() {
        val acc = newLine(); val a = Phone("aaaa0021"); a.signIn(acc); a.waitStatus(JmpClient.Status.ONLINE)
        val newPw = JmpCreds.password(rnd)
        a.vault.savePasswordChange(JmpVault.PasswordChange(acc.password, newPw, unsettled = false))   // asked for earlier; the old password worked since
        a.real.iq(acc.bareJid, "set", JmpIbr.submit(acc.jid.substringBefore('@'), newPw), 20_000)        // the server applies it only now
        a.client.stop(); a.client.start()
        a.waitStatus(JmpClient.Status.ONLINE, 30_000)
        assertEquals("the new password is now the saved sign-in", newPw, a.vault.account()!!.password); assertNull(a.vault.passwordChange())
    }

    @Test fun stop_sharing_the_removed_phone_keeps_its_saved_texts() {
        val (acc, a, b) = twoPhones()
        gw.send(acc.bareJid, "kept on B", "t7")
        until("B got it") { b.client.texts.value.any { it.body == "kept on B" } }
        assertEquals(PasswordChangeResult.DONE, runBlocking { a.client.changePassword(JmpCreds.password(rnd)) })
        b.waitStatus(JmpClient.Status.BAD_LOGIN, 40_000)
        assertEquals("kept on B", JmpVault(b.dir, b.wrapper).texts().single().body)
        assertEquals("its saved sign-in is untouched", acc.password, b.vault.account()!!.password)
    }

    @Test fun stop_sharing_lost_answer_after_the_server_changed_it_owner_is_not_locked_out() {
        val acc = newLine()
        lateinit var lossy: LossyTransport
        val a = Phone("aaaa0001", transportWrap = { LossyTransport(it).also { l -> lossy = l } }); a.signIn(acc); a.waitStatus(JmpClient.Status.ONLINE)
        lossy.dropAnswer = true
        val newPw = JmpCreds.password(rnd)
        assertEquals(PasswordChangeResult.DONE, runBlocking { a.client.changePassword(newPw) })
        assertEquals(newPw, a.vault.account()!!.password); assertNull(a.vault.passwordChange()); a.waitStatus(JmpClient.Status.ONLINE)
        assertTrue("the old password no longer signs in", !SmackJmpRegistrar(null).canSignIn(acc, net))
        assertTrue(SmackJmpRegistrar(null).canSignIn(JmpAccount(acc.jid, newPw), net))
    }

    @Test fun stop_sharing_app_closes_after_saving_but_before_sending_owner_keeps_the_old_password() {
        val acc = newLine()
        val a = Phone("aaaa0001"); a.signIn(acc); a.waitStatus(JmpClient.Status.ONLINE)
        a.client.stop()
        a.vault.savePasswordChange(JmpVault.PasswordChange(acc.password, JmpCreds.password(rnd)))   // saved, never sent
        val a2 = Phone("aaaa0001", dir = a.dir, wrapper = a.wrapper); a2.client.start(net); a2.waitStatus(JmpClient.Status.ONLINE)
        until("no longer unsettled") { a2.vault.passwordChange()?.unsettled != true }   // the request stays as a quiet fallback
        assertEquals(acc.password, a2.vault.account()!!.password)
    }

    @Test fun stop_sharing_app_closes_after_the_server_changed_it_next_start_finishes_it() {
        val acc = newLine()
        val a = Phone("aaaa0001"); a.signIn(acc); a.waitStatus(JmpClient.Status.ONLINE)
        val newPw = JmpCreds.password(rnd)
        a.vault.savePasswordChange(JmpVault.PasswordChange(acc.password, newPw))
        // Change it behind the app's back, as if the app died right after the server answered.
        val other = SmackJmpTransport(null) { "other" }; other.connect(acc, net)
        other.iq(acc.bareJid, "set", JmpIbr.submit(acc.jid.substringBefore('@'), newPw), 20_000); other.disconnect()
        a.client.stop()
        val a2 = Phone("aaaa0001", dir = a.dir, wrapper = a.wrapper)
        var committed: String? = null; a2.client.onPasswordCommit = { committed = it.password }
        a2.client.start(net); a2.waitStatus(JmpClient.Status.ONLINE)
        until("committed") { a2.vault.passwordChange() == null }
        assertEquals(newPw, a2.vault.account()!!.password); assertEquals(newPw, committed)
    }

    @Test fun a_joined_phone_can_change_the_password_with_the_code_so_the_owner_is_locked_out_documented_risk() {
        // Not something KeyLine offers a joined phone, but the code IS the password: any XMPP client holding it can do this.
        val (acc, a, b) = twoPhones()
        val intruder = SmackJmpTransport(null) { "evil" }; closers += { runCatching { intruder.disconnect() } }; intruder.connect(acc, net)
        intruder.iq(acc.bareJid, "set", JmpIbr.submit(acc.jid.substringBefore('@'), "locked-out-Pw-9"), 20_000)
        a.waitStatus(JmpClient.Status.BAD_LOGIN, 40_000)
        assertEquals("the owner's phone shows Sign-in failed", JmpClient.Status.BAD_LOGIN, a.client.status.value)
    }

    /** The real transport, but the answer to the password change is lost after the server did it. */
    private class LossyTransport(val t: SmackJmpTransport) : JmpTransport by t {
        @Volatile var dropAnswer = false
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String {
            val r = t.iq(toJid, type, childXml, timeoutMs)
            if (dropAnswer && childXml.contains("jabber:iq:register") && childXml.contains("<password>")) throw java.io.IOException("answer lost")
            return r
        }
    }
}

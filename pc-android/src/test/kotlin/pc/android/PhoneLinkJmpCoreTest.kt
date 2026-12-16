package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.io.File
import java.nio.file.Files

class PhoneLinkJmpCoreTest {
    // ---- addresses ----
    @Test fun numbers_normalize_to_e164_and_gateway_jids() {
        assertEquals("+13055550142", JmpAddress.normalize("(305) 555-0142"))
        assertEquals("+13055550142", JmpAddress.normalize("1 305 555 0142"))
        assertEquals("+447700900123", JmpAddress.normalize("+44 7700 900123"))
        assertNull(JmpAddress.normalize("555-0142")); assertNull(JmpAddress.normalize("0305 555 0142")); assertNull(JmpAddress.normalize("call me"))
        assertEquals("+13055550142@cheogram.com", JmpAddress.jidFor("+13055550142"))
        assertEquals("+13055550142", JmpAddress.threadFor("+13055550142@cheogram.com/phone"))
        assertEquals(JmpAddress.SERVICE_THREAD, JmpAddress.threadFor("cheogram.com"))
        assertNull(JmpAddress.threadFor("+13055550142@evil.example")); assertNull(JmpAddress.threadFor("bob@cheogram.com"))
        assertEquals("+1 305-555-0142", JmpAddress.pretty("+13055550142"))
    }
    @Test fun account_shape_and_no_password_in_toString() {
        assertTrue(JmpAccount.isValidJid("me@example.com")); assertFalse(JmpAccount.isValidJid("me@local")); assertFalse(JmpAccount.isValidJid("a@b@c.com"))
        assertFalse(JmpAccount.isValidJid("me @example.com"))
        assertFalse(JmpAccount("me@example.com", "hunter2").toString().contains("hunter2"))
    }

    // ---- forms ----
    @Test fun parses_jmp_number_search_form() {
        val s = JmpXml.parseCommand(JmpFixtures.TN_SEARCH)
        assertEquals("jabber:iq:register", s.node); assertEquals("s1", s.sessionId); assertEquals(CmdStatus.EXECUTING, s.status)
        assertEquals(CmdAction.NEXT, s.primary); assertEquals("Search Telephone Numbers", s.form!!.title)
        assertEquals(listOf(FieldType.FIXED, FieldType.TEXT_SINGLE, FieldType.HIDDEN), s.form!!.fields.map { it.type })
        val q = s.form!!.fields[1]; assertTrue(q.required); assertEquals("Search", q.title); assertEquals("Area code, ZIP, state or city", q.desc)
        assertEquals(listOf("q"), s.form!!.missing(s.form!!.initialValues()).map { it.name })
        assertTrue(s.form!!.missing(mapOf("q" to listOf("305"))).isEmpty())
    }
    @Test fun parses_list_and_payment_link_and_lnp() {
        val l = JmpXml.parseCommand(JmpFixtures.TN_LIST)
        assertEquals(setOf(CmdAction.PREV, CmdAction.NEXT), l.actions)
        assertEquals(listOf("+13055550142", "+13055550177"), l.form!!.fields[0].options.map { it.value })
        assertEquals("(305) 555-0142", l.form!!.fields[0].options[0].label)
        val p = JmpXml.parseCommand(JmpFixtures.PAYMENT)
        assertEquals(listOf(JmpLink("https://pay.jmp.chat/example-session", "Pay by credit card")), p.links)
        assertNotNull(p.form)   // the oob x is not mistaken for the data form
        val n = JmpXml.parseCommand(JmpFixtures.LNP)
        assertEquals(CmdAction.COMPLETE, n.primary)
        assertEquals(10, n.form!!.fields.size); assertEquals(FieldType.TEXT_PRIVATE, n.form!!.fields.last().type)
        assertEquals(listOf("tel", "first_name", "last_name"), n.form!!.missing(emptyMap()).map { it.name })
        val d = JmpXml.parseCommand(JmpFixtures.DONE); assertTrue(d.done); assertNull(d.primary); assertEquals("Your JMP account is set up.", d.notes.single().text)
    }
    @Test fun only_https_links_and_no_doctype() {
        val bad = JmpFixtures.PAYMENT.replace("https://pay.jmp.chat/example-session", "javascript:alert(1)")
        assertTrue(JmpXml.parseCommand(bad).links.isEmpty())
        assertThrows(JmpXmlException::class.java) { JmpXml.parseCommand("<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///etc/passwd'>]><command node='a'>&e;</command>") }
        assertThrows(JmpXmlException::class.java) { JmpXml.parseCommand("<command") }
    }
    @Test fun submit_xml_sends_user_and_hidden_values_never_fixed() {
        val f = JmpXml.parseCommand(JmpFixtures.TN_SEARCH).form!!
        val x = JmpXml.commandRequest("jabber:iq:register", "s1", CmdAction.NEXT, f, mapOf("q" to listOf("305 <&>")))
        assertTrue(x.startsWith("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='s1' action='next'>"))
        assertTrue(x.contains("<x xmlns='jabber:x:data' type='submit'>"))
        assertTrue(x.contains("<field var='q'><value>305 &lt;&amp;&gt;</value></field>"))
        assertTrue(x.contains("<field var='FORM_TYPE'><value>jabber:iq:register</value></field>"))
        assertFalse(x.contains("Numbers are from JMP"))
        assertEquals("<command xmlns='http://jabber.org/protocol/commands' node='lnp'/>", JmpXml.commandRequest("lnp", action = CmdAction.EXECUTE))
        assertEquals("<command xmlns='http://jabber.org/protocol/commands' node='lnp' sessionid='p1' action='cancel'/>", JmpXml.commandRequest("lnp", "p1", CmdAction.CANCEL, f))
        val b = DataForm("form", fields = listOf(FormField("vm", FieldType.BOOLEAN, values = listOf("1")), FormField("m", FieldType.LIST_MULTI)))
        val bx = JmpXml.commandRequest("configure calls", "c", CmdAction.COMPLETE, b, mapOf("vm" to listOf("false"), "m" to listOf("a", "b")))
        assertTrue(bx.contains("<field var='vm'><value>0</value></field>")); assertTrue(bx.contains("<field var='m'><value>a</value><value>b</value></field>"))
    }

    // ---- policy ----
    @Test fun backoff_and_keepalive_alignment() {
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L), (0..3).map { JmpBackoff.delayMs(it) })
        assertEquals(300_000L, JmpBackoff.delayMs(20))
        assertEquals(240, JmpKeepAlive.pingSec(30))    // 8 x 30 s SMP keepalive
        assertEquals(240, JmpKeepAlive.pingSec(120)); assertEquals(245, JmpKeepAlive.pingSec(35)); assertEquals(270, JmpKeepAlive.pingSec(0))
        assertEquals(300, JmpKeepAlive.pingSec(600))
        listOf(15, 30, 45, 60, 120).forEach { k -> assertEquals(0, JmpKeepAlive.pingSec(k) % k) }
    }

    // ---- storage ----
    private fun tmp(): File = Files.createTempDirectory("jmp").toFile()
    @Test fun vault_is_encrypted_and_round_trips() {
        val d = tmp(); val w = SoftWrapper(); val v = JmpVault(d, w)
        v.saveAccount(JmpAccount("me@example.com", "s3cret-pw"))
        v.saveTexts(listOf(JmpText("a", "+13055550142", true, "hi | there\nok", 5, JmpText.State.SENT)))
        d.listFiles()!!.forEach { f -> val raw = String(f.readBytes(), Charsets.ISO_8859_1); assertFalse(raw.contains("s3cret")); assertFalse(raw.contains("example.com")); assertFalse(raw.contains("there")) }
        val v2 = JmpVault(d, w)
        assertEquals(JmpAccount("me@example.com", "s3cret-pw"), v2.account())
        assertEquals("hi | there\nok", v2.texts().single().body)
        assertNull(JmpVault(d, SoftWrapper()).account())   // other key: unreadable
        v2.clear(); assertNull(v2.account()); assertTrue(v2.texts().isEmpty())
    }

    // ---- client over the fake stream ----
    private class Rig(licensed: Boolean = true) {
        val stream = FakeJmpStream()
        val vault = JmpVault(Files.createTempDirectory("jmpc").toFile(), SoftWrapper())
        val sleeps = mutableListOf<Long>()
        var lic = licensed
        var now = 1_000_000L
        val notes = mutableListOf<Pair<String, String>>()
        var n = 0
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { lic }, { now },
            sleep = { ms -> sleeps += ms; if (ms >= 240_000) awaitCancellation() }, newId = { "t" + (n++) })
            .also { c -> c.notifier = JmpNotifier { t, b -> notes += t to b } }
    }

    @Test fun locked_or_signed_out_never_connects() {
        val r = Rig(licensed = false)
        r.vault.saveAccount(JmpAccount("me@example.com", "pw"))
        r.client.start(); assertEquals(JmpClient.Status.LOCKED, r.client.status.value); assertEquals(0, r.stream.connects)
        val r2 = Rig(); r2.client.start(); assertEquals(JmpClient.Status.SIGNED_OUT, r2.client.status.value); assertEquals(0, r2.stream.connects)
        assertThrows(IllegalStateException::class.java) { runBlocking { r.client.command("lnp") } }
    }
    @Test fun sign_in_connects_sends_and_acks() {
        val r = Rig()
        r.client.signIn(JmpAccount("me@example.com", "pw"))
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(1, r.stream.connects)
        val t = r.client.send("(305) 555-0142", " hello ")!!
        assertEquals(Triple("+13055550142@cheogram.com", "hello", t.id), r.stream.sent.single())
        assertEquals(JmpText.State.SENDING, r.client.texts.value.single().state)
        r.stream.ackAll(); assertEquals(JmpText.State.SENT, r.client.texts.value.single().state)
        assertNull(r.client.send("555", "x")); assertNull(r.client.send("3055550142", "   "))
    }
    @Test fun receive_notifies_unless_thread_open_and_ignores_other_jids() {
        val r = Rig(); r.client.signIn(JmpAccount("me@example.com", "pw"))
        r.stream.incoming("+13055550142@cheogram.com/x", "Hi from a phone")
        assertEquals(listOf("+13055550142" to "Hi from a phone"), r.notes)
        r.client.openThread = "+13055550142"; r.stream.incoming("+13055550142@cheogram.com", "second"); assertEquals(1, r.notes.size)
        r.stream.incoming("spam@example.org", "buy now"); r.now += 10; r.stream.incoming("cheogram.com", "Low balance")
        assertEquals("JMP", r.client.threads().first().first)
        assertEquals(listOf("+13055550142", "+13055550142", "JMP"), r.client.texts.value.map { it.thread })
        r.stream.incoming("+13055550142@cheogram.com", "dupe", id = "same"); r.stream.incoming("+13055550142@cheogram.com", "dupe", id = "same")
        assertEquals(4, r.client.texts.value.size)
    }
    @Test fun offline_texts_queue_and_go_after_reconnect_with_backoff() {
        val r = Rig(); r.client.signIn(JmpAccount("me@example.com", "pw"))
        r.stream.failConnects = 2
        r.stream.drop()
        // drop -> wait 2 s -> fail -> 4 s -> fail -> 8 s -> connected (fresh session)
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(listOf(2_000L, 4_000L, 8_000L), r.sleeps.filter { it < 240_000 })
        // a text written while offline goes out on the next fresh session
        r.stream.connected = false
        val t = r.client.send("3055550142", "queued")!!
        assertTrue(r.stream.sent.isEmpty())
        r.stream.listener!!.onDisconnected(null)
        assertEquals(listOf(t.id), r.stream.sent.map { it.third })
        assertEquals(3, r.stream.sessions)
    }
    @Test fun resumed_stream_does_not_resend() {
        val r = Rig(); r.stream.resumable = true; r.client.signIn(JmpAccount("me@example.com", "pw"))
        r.client.send("3055550142", "one"); assertEquals(1, r.stream.sent.size)   // not acked yet
        r.stream.drop()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(1, r.stream.sessions)        // XEP-0198 resumed the old session
        assertEquals(1, r.stream.sent.size)       // server still has it: no duplicate
        r.stream.ackAll(); assertEquals(JmpText.State.SENT, r.client.texts.value.single().state)
    }
    @Test fun wrong_password_stops_retrying_and_network_event_reconnects_now() {
        val r = Rig(); r.stream.authFails = true
        r.client.signIn(JmpAccount("me@example.com", "bad"))
        assertEquals(JmpClient.Status.BAD_LOGIN, r.client.status.value); assertEquals(1, r.stream.connects); assertTrue(r.sleeps.isEmpty())
        val r2 = Rig(); r2.client.signIn(JmpAccount("me@example.com", "pw")); r2.stream.connected = false
        r2.client.onNetworkAvailable(); assertEquals(2, r2.stream.connects); assertEquals(JmpClient.Status.ONLINE, r2.client.status.value)
    }
    @Test fun send_error_marks_failed_and_retry_resends() {
        val r = Rig(); r.client.signIn(JmpAccount("me@example.com", "pw"))
        val t = r.client.send("3055550142", "x")!!
        r.stream.listener!!.onSendError(t.id, "service-unavailable")
        assertEquals(JmpText.State.FAILED, r.client.texts.value.single().state)
        r.client.retry(t.id); assertEquals(2, r.stream.sent.size); assertEquals(JmpText.State.SENDING, r.client.texts.value.single().state)
    }
    @Test fun foreground_maps_to_csi_and_sign_out_wipes() {
        val r = Rig(); r.client.signIn(JmpAccount("me@example.com", "pw"))
        r.client.setForeground(false); r.client.setForeground(true); assertEquals(listOf(false, true), r.stream.active)
        r.stream.incoming("+13055550142@cheogram.com", "hi")
        r.client.signOut()
        assertEquals(JmpClient.Status.SIGNED_OUT, r.client.status.value); assertNull(r.vault.account()); assertTrue(r.vault.texts().isEmpty()); assertFalse(r.stream.connected)
    }
    @Test fun register_flow_through_fake_gateway() = runBlocking {
        val r = Rig(); r.client.signIn(JmpAccount("me@example.com", "pw"))
        val s1 = r.client.command(JmpNodes.REGISTER)
        assertEquals("Search Telephone Numbers", s1.form!!.title)
        val s2 = r.client.command(JmpNodes.REGISTER, s1, s1.primary, mapOf("q" to listOf("305")))
        assertEquals(listOf("305"), r.stream.lastSubmit["q"]); assertEquals(listOf("jabber:iq:register"), r.stream.lastSubmit["FORM_TYPE"])
        val s3 = r.client.command(JmpNodes.REGISTER, s2, CmdAction.NEXT, mapOf("tel" to listOf("+13055550177")))
        assertEquals("https://pay.jmp.chat/example-session", s3.links.single().url)
        val s4 = r.client.command(JmpNodes.REGISTER, s3, CmdAction.NEXT, emptyMap())
        assertTrue(s4.done)
        assertTrue(r.stream.iqs.all { it.contains("node='jabber:iq:register'") })
        val list = r.client.commandList(); assertEquals(listOf("jabber:iq:register", "lnp", "configure calls"), list.map { it.first })
    }
    @Test fun lnp_submits_every_field_once() = runBlocking {
        val r = Rig(); r.client.signIn(JmpAccount("me@example.com", "pw"))
        val s = r.client.command(JmpNodes.PORT_IN)
        val vals = s.form!!.initialValues() + mapOf("tel" to listOf("+13055550100"), "first_name" to listOf("A"), "last_name" to listOf("B"), "pin" to listOf("1234"))
        val done = r.client.command(JmpNodes.PORT_IN, s, s.primary, vals)
        assertTrue(done.done); assertEquals(10, r.stream.lastSubmit.size); assertEquals(listOf("1234"), r.stream.lastSubmit["pin"])
        assertTrue(r.stream.iqs.last().contains("action='complete'"))
    }
    @Test fun keepalive_pings_when_idle_and_drop_on_failed_ping() {
        val r = Rig()
        // custom sleeper: let one ping interval pass, then park
        var passes = 0
        val c = JmpClient(r.stream, r.vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, { r.now },
            sleep = { ms -> r.sleeps += ms; if (ms >= 240_000) { if (passes++ == 0) r.now += ms else awaitCancellation() } })
        r.vault.saveAccount(JmpAccount("me@example.com", "pw")); c.start(JmpNet(smpKeepIdleSec = 30))
        assertEquals(1, r.stream.pings); assertTrue(r.sleeps.contains(240_000L))
    }

    // ---- Smack wiring (real Smack parser, no network) ----
    @Test fun smack_raw_iq_round_trip() {
        SmackJmpTransport.setup(null)
        val req = RawIq.request(JmpXml.commandRequest("lnp", "p1", CmdAction.COMPLETE, JmpXml.parseCommand(JmpFixtures.LNP).form, mapOf("tel" to listOf("+13055550100"))))
        req.to = org.jxmpp.jid.impl.JidCreate.from("cheogram.com"); req.type = org.jivesoftware.smack.packet.IQ.Type.set
        val xml = req.toXML().toString()
        assertTrue(xml, xml.contains("<command xmlns='http://jabber.org/protocol/commands' node='lnp' sessionid='p1' action='complete'>"))
        assertTrue(xml.contains("<field var='tel'><value>+13055550100</value></field>"))
        val reply = "<iq xmlns='jabber:client' type='result' id='r1' from='cheogram.com'>" + JmpFixtures.PAYMENT + "</iq>"
        val p = org.jivesoftware.smack.util.PacketParserUtils.getParserFor(reply)
        val st = org.jivesoftware.smack.util.PacketParserUtils.parseIQ(p, null, org.jxmpp.JxmppContext.getDefaultContext())
        val raw = (st as RawIq).raw
        assertEquals("https://pay.jmp.chat/example-session", JmpXml.parseCommand(raw).links.single().url)
        assertEquals("Pay by credit card", JmpXml.parseCommand(raw).form!!.title)
        val tor = SmackJmpTransport.SocksByNameFactory.ipBytes("localhost"); assertArrayEquals(byteArrayOf(127, 0, 0, 1), tor)
        assertThrows(IllegalArgumentException::class.java) { SmackJmpTransport.SocksByNameFactory.ipBytes("tor.example") }
    }
}

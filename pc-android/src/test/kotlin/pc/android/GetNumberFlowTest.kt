package pc.android

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.identity.SeedWrapper
import java.io.File
import java.security.SecureRandom

/** Easy "get a number" flow: saved progress, resume, return-to-app unlock link, JMP questions, picker data. */
class GetNumberFlowTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Test wrapper: XOR, so the saved file is not plain text (the app uses the Android Keystore). */
    private val wrapper = object : SeedWrapper {
        override fun wrap(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun unwrap(wrapped: ByteArray) = wrap(wrapped)
        override val hardwareBacked = false
        override val strongBox = false
    }
    private val picked = GetNumberProgress(GetNumberStep.COSTS, "+15715125647", "(571) 512-5647", "Fairfax, VA", "", country = "US", region = "VA", areaCode = "571")

    // ---- saved progress ----
    @Test fun progress_round_trips() {
        val p = picked.copy(step = GetNumberStep.PAY_JMP, extra = "+$50.00", plan = PhoneLinkLicense.Plan.ONE_YEAR.name,
            jmpPayUrl = "https://pay.jmp.chat/x?a=1|b", jmpPayOpened = true)
        assertEquals(p, GetNumberProgress.decode(p.encode()))
    }
    @Test fun damaged_or_unknown_progress_starts_over() {
        assertNull(GetNumberProgress.decode(null))
        assertNull(GetNumberProgress.decode(""))
        assertNull(GetNumberProgress.decode("GN2|PICK"))
        assertNull(GetNumberProgress.decode(picked.encode().replace("COSTS", "NOPE")))
        assertEquals(GetNumberStep.PICK, GetNumberResume.step(GetNumberProgress.decode("junk"), unlocked = true))
    }
    @Test fun store_saves_wrapped_and_clears() {
        val dir = tmp.newFolder("phonelink")
        val s = GetNumberProgressStore(dir, wrapper)
        assertNull(s.load())
        s.save(picked)
        assertEquals(picked, s.load())
        val raw = File(dir, GetNumberProgressStore.FILE).readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("number must not be stored in plain text", raw.contains("5715125647") || raw.contains("GN1"))
        File(dir, PhoneLinkStore.FILE).writeText("keep")
        s.clear()
        assertNull(s.load())
        assertEquals("keep", File(dir, PhoneLinkStore.FILE).readText())
    }
    @Test fun store_survives_a_damaged_file() {
        val dir = tmp.newFolder("pl2")
        File(dir, GetNumberProgressStore.FILE).writeBytes(byteArrayOf(1, 2, 3))
        assertNull(GetNumberProgressStore(dir, wrapper).load())
    }

    // ---- resume ----
    @Test fun resume_lands_on_the_same_step() {
        assertEquals(GetNumberStep.PICK, GetNumberResume.step(null, false))
        assertEquals(GetNumberStep.PICK, GetNumberResume.step(GetNumberProgress(GetNumberStep.COSTS), true))
        assertEquals(GetNumberStep.COSTS, GetNumberResume.step(picked, false))
        assertEquals(GetNumberStep.PAY_KEYLINE, GetNumberResume.step(picked.copy(step = GetNumberStep.PAY_KEYLINE), false))
        assertEquals(GetNumberStep.JMP_SETUP, GetNumberResume.step(picked.copy(step = GetNumberStep.JMP_SETUP), true))
        assertEquals(GetNumberStep.PAY_JMP, GetNumberResume.step(picked.copy(step = GetNumberStep.PAY_JMP, jmpPayUrl = "https://pay.jmp.chat/x"), true))
        assertEquals(GetNumberStep.DONE, GetNumberResume.step(picked.copy(step = GetNumberStep.DONE), true))
    }
    @Test fun resume_after_paying_keyline_moves_on() {
        assertEquals(GetNumberStep.JMP_SETUP, GetNumberResume.step(picked.copy(step = GetNumberStep.PAY_KEYLINE), true))
        assertEquals(GetNumberStep.JMP_SETUP, GetNumberResume.afterCosts(unlocked = true))
        assertEquals(GetNumberStep.PAY_KEYLINE, GetNumberResume.afterCosts(unlocked = false))
    }
    @Test fun resume_never_skips_the_unlock() {
        for (s in listOf(GetNumberStep.JMP_SETUP, GetNumberStep.PAY_JMP))
            assertEquals(GetNumberStep.PAY_KEYLINE, GetNumberResume.step(picked.copy(step = s, jmpPayUrl = "https://pay.jmp.chat/x"), unlocked = false))
        assertEquals(GetNumberStep.JMP_SETUP, GetNumberResume.step(picked.copy(step = GetNumberStep.PAY_JMP), true))
    }

    // ---- return-to-app unlock link ----
    private val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val pub = Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    private val now = 1_796_112_000L
    private fun code(plan: PhoneLinkLicense.Plan = PhoneLinkLicense.Plan.MONTHLY) = PhoneLinkLicense.mint(seed, plan, PhoneLinkLicense.endsAtFor(plan, now))

    @Test fun unlock_link_forms() {
        val c = code()
        assertEquals(c, PhoneLinkUnlockLink.code("https://unlock.keyline.tech/open#c=$c"))
        assertEquals(c, PhoneLinkUnlockLink.code("keyline://unlock#c=$c"))
        assertEquals(c, PhoneLinkUnlockLink.code("keyline://unlock?c=$c"))
        assertEquals(c, PhoneLinkUnlockLink.code("  https://unlock.keyline.tech/open#x=1&c=$c "))
        assertTrue(PhoneLinkUnlockLink.isUnlockLink("https://unlock.keyline.tech/open"))
        assertNull(PhoneLinkUnlockLink.code("https://unlock.keyline.tech/open"))
        assertNull(PhoneLinkUnlockLink.code("https://unlock.keyline.tech/open#c=<script>"))
        assertNull(PhoneLinkUnlockLink.code("https://evil.example/open#c=$c"))
        assertFalse(PhoneLinkUnlockLink.isUnlockLink("https://keyline.tech/c#abc"))
        assertFalse(PhoneLinkUnlockLink.isUnlockLink("keyline://plus?key=KL-PLUS-1"))
    }
    @Test fun deep_link_unlocks_with_no_typing() {
        val dir = tmp.newFolder("pl3")
        val store = PhoneLinkStore(dir, wrapper, clock = { now }, publicKey = pub)
        val link = "https://unlock.keyline.tech/open#c=" + code()
        val r = store.unlock(PhoneLinkUnlockLink.code(link)!!)
        assertTrue(r is PhoneLinkLicense.Result.Valid)
        assertTrue(store.isActive)
        assertEquals(GetNumberStep.JMP_SETUP, GetNumberResume.step(picked.copy(step = GetNumberStep.PAY_KEYLINE), store.isActive))
    }
    @Test fun deep_link_with_a_forged_code_unlocks_nothing() {
        val dir = tmp.newFolder("pl4")
        val store = PhoneLinkStore(dir, wrapper, clock = { now }, publicKey = pub)
        val otherSeed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val forged = PhoneLinkLicense.mint(otherSeed, PhoneLinkLicense.Plan.ONE_YEAR, now + 360 * 86_400L)
        assertTrue(store.unlock(PhoneLinkUnlockLink.code("keyline://unlock#c=$forged")!!) is PhoneLinkLicense.Result.Invalid)
        assertFalse(store.isActive)
        assertFalse(File(dir, PhoneLinkStore.FILE).exists())
    }
    @Test fun the_app_trusts_only_the_real_key() {
        assertFalse(PhoneLinkLicense.USING_TEST_KEY)
        assertEquals("9b5e8e99040faff833cfe14991cb44d2fe1754eb248a80624dd39a4ad3eb8a89", PhoneLinkLicense.REAL_PUBLIC_KEY_HEX)
    }

    // ---- JMP's questions, one at a time ----
    private val activate = DataForm("form", "Activate JMP", listOf("You've selected +15715125647 as your JMP number.\nTo activate your account, you can either deposit $15.00 to your balance or enter your referral code if you have one."),
        listOf(
            FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"), FormOption("Bitcoin", "bitcoin"), FormOption("Referral Code", "code"), FormOption("Mail or Interac e-Transfer", "mail"))),
            FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true, options = listOf(FormOption("USD", "cad_beta_unlimited-v20210223"), FormOption("CAD", "cad"))),
            FormField("code", FieldType.TEXT_SINGLE, "Optional referral code"),
            FormField("FORM_TYPE", FieldType.HIDDEN, values = listOf("jabber:iq:register")),
        ))
    @Test fun known_jmp_form_is_asked_one_question_at_a_time() {
        val q = JmpGuide.questions(activate, emptyMap(), "+15715125647")
        assertEquals(listOf("activation_method", "plan_name", "code"), q.map { it.name })
        assertTrue(JmpGuide.guided(activate, emptyMap(), "+15715125647"))
        assertEquals(PhoneLinkCopy.GN_Q_PAY_HOW, JmpGuide.question(q[0]))
        assertEquals("$15.00", JmpGuide.depositIn(activate.instructions[0]))
    }
    @Test fun a_new_jmp_field_falls_back_to_the_plain_form() {
        val f = activate.copy(fields = activate.fields + FormField("new_thing", FieldType.TEXT_SINGLE, "Something new", required = true))
        assertFalse(JmpGuide.guided(f, emptyMap(), "+15715125647"))
        val multi = activate.copy(fields = listOf(FormField("code", FieldType.TEXT_MULTI, "Codes")))
        assertFalse(JmpGuide.guided(multi, emptyMap(), null))
    }
    @Test fun the_picked_number_is_not_asked_again() {
        val list = DataForm("form", fields = listOf(FormField("tel", FieldType.LIST_SINGLE, "Number", required = true,
            options = listOf(FormOption("(571) 512-5647", "+15715125647"), FormOption("(571) 512-5648", "+15715125648")))))
        val values = mutableMapOf<String, List<String>>()
        JmpPrefill.apply(list, "+15715125647", values)
        assertEquals(listOf("+15715125647"), values["tel"])
        assertTrue(JmpGuide.questions(list, values, "+15715125647").isEmpty())
    }
    @Test fun pay_link_comes_from_jmp_step() {
        val note = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
            listOf(CmdNote("info", "Pay by credit card, save, then next here to continue: https://pay.jmp.chat/abc/credit_cards?amount=15")),
            setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())
        assertEquals("https://pay.jmp.chat/abc/credit_cards?amount=15", JmpGuide.payLink(note))
        assertEquals("pay.jmp.chat", JmpGuide.hostOf(JmpGuide.payLink(note)!!))
        val oob = note.copy(notes = emptyList(), links = listOf(JmpLink("https://pay.jmp.chat/x", "Pay")))
        assertEquals("https://pay.jmp.chat/x", JmpGuide.payLink(oob))
        assertNull(JmpGuide.payLink(note.copy(notes = listOf(CmdNote("info", "http://plain.example/no")))))
        assertNull(JmpGuide.payLink(note.copy(notes = listOf(CmdNote("info", "Help: https://example.org/faq")))))
        assertNull(JmpGuide.payLink(note.copy(status = CmdStatus.COMPLETED)))
    }
    @Test fun costs_include_premium_numbers() {
        assertEquals("$15", GetNumberCosts.deposit(""))
        assertEquals("$65", GetNumberCosts.deposit("+$50.00"))
        assertEquals("$17.50", GetNumberCosts.deposit("+$2.50"))
    }
    @Test fun only_countries_jmp_offers() {
        assertEquals(listOf("US", "CA"), JmpRegions.COUNTRIES.map { it.iso })
        assertEquals(51, JmpRegions.US.regions.size)
        assertEquals(13, JmpRegions.CA.regions.size)
        for (c in JmpRegions.COUNTRIES) for (r in c.regions) {
            assertTrue(r.name, r.areaCodes.isNotEmpty())
            assertTrue(r.name, r.areaCodes.all { it.length == 3 && it.all(Char::isDigit) && it[0] in '2'..'9' })
        }
        assertEquals("TX", JmpRegions.regionOf("806")!!.second.code)
        assertEquals("ON", JmpRegions.regionOf("416")!!.second.code)
        assertNull(JmpRegions.regionOf("787"))
    }
    @Test fun normalize_query_and_911_copy() {
        assertEquals("4155232", JmpTels.normalizeQuery("+1 415 523 2649"))
        assertEquals("571", JmpTels.normalizeQuery("571"))
        assertEquals("Calls and texts to regular phones are not end-to-end encrypted. KeyLine can't call 911 or other emergency numbers. For emergencies, call from your phone's Phone app.", PhoneLinkCopy.JMP_NOT_E2E)
    }
}

package pc.android.phonelink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Send
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.phonelink.promo.AdSource
import pc.android.phonelink.promo.PromoSession

/**
 * TEST-ONLY walkthrough of the JMP-direct customer flow (Owner, 6:16 PM / 6:17 PM). Compiled into an APK only with
 * -Pkeyline.phonelinkDemo=true (Gradle refuses that flag without a test versionCode), never in a release build.
 * Every JMP, texting, calling and Stripe step here is a labelled DEMO mock with fictional data (Ava, Sam, 555 numbers).
 * Nothing here opens a provider site, signs up, pays or dials.
 */
object DemoCopy {
    // Sources: https://jmp.chat/faq (checked 6:20 PM, Dec 1 2026): $4.99 USD/month; US/Canada numbers only;
    // "Can I use JMP for Automated or Business Purposes? No" (personal use); SIP: outbound supported, inbound optional,
    // no SMS/MMS over SIP; port-in via the lnp command, 1-2 weeks; new accounts must receive one text from a person first
    // (waived for port-ins). https://jmp.chat/ : no 911.
    const val GET_TITLE = "Get a number"
    const val JMP_ROW = "JMP number"
    const val JMP_PRICE = "$4.99/mo"
    const val PAID_TO_JMP = "Paid directly to JMP and not collected or kept by Archon."
    const val US_CA = "US and Canadian numbers only"
    const val NO_911 = "No 911"
    const val PERSONAL = "Personal use only"
    const val CODES = "Some verification codes may fail"
    const val NEW_NUMBER = "Get a new number at JMP.chat"
    const val MOVE = "Move my number"
    const val BANNER_JMP = "DEMO · Mock of JMP's own signup. Not JMP. No payment. A real build opens jmp.chat."
    const val CHOOSE = "Choose a number"
    const val PAY_JMP = "Pay JMP $4.99 (DEMO · no charge)"
    const val RECEIVED_TITLE = "Your JMP number"
    const val RECEIVED_DEMO = "DEMO · test data"
    const val FIRST_TEXT = "JMP: before your first text or call, the number must receive one text from a person. Not needed for moved numbers."
    const val USE_WITH = "Use it with"
    const val TEXT_TITLE = "Text in KeyLine"
    const val TEXT_SUB = "DEMO · Texting this number in KeyLine isn't built yet."
    const val CALL_TITLE = "Call in KeyLine"
    const val CALL_SUB = "DEMO · Calling this number in KeyLine isn't built yet."
    const val UPGRADE = "Upgrade to Phone Link · $2.00/mo"
    const val BANNER_CHATS = "DEMO · Phone texts over JMP aren't built in KeyLine yet. Test data only."
    const val BANNER_CHAT = "DEMO · Not built yet. Nothing is sent."
    const val BANNER_CALL = "DEMO · Not built yet. Nothing is dialed."
    const val CHATS_TITLE = "Chats"
    const val VIA_JMP = "Phone number · JMP"
    const val MESSAGE_HINT = "Text message"
    const val SEND = "Send"
    const val CALLING = "Calling…"
    const val END = "End call"
    const val PORT_STEP1 = "1. Get a temporary JMP number first"
    const val PORT_STEP1_SUB = "Sign up at JMP with a new number. The moved number replaces it later."
    const val PORT_DETAILS = "Account number and PIN"
    const val PORT_GET_TEMP = "Get a temporary number"
    const val PORT_STEP2 = "2. Keep the old line active"
    const val PORT_STEP3 = "4. Send the move request"
    const val BANNER_LNP = "DEMO · Mock of the cheogram.com lnp step. Nothing is sent."
    const val FIELD_NUMBER = "Number to move"
    const val FIELD_ACCOUNT = "Account number"
    const val FIELD_PIN = "Transfer PIN"
    const val SEND_LNP = "Send lnp (DEMO)"
    const val PORT_STEP4 = "5. Wait for the move"
    const val SHOW_DONE = "Show move complete (DEMO)"
    const val DONE_TITLE = "Move complete"
    const val NEXT = "Next"
    const val BANNER_STRIPE = "DEMO · Mock of Stripe TEST checkout. No real charge. A test build opens Stripe's TEST page."
    const val STRIPE_LINE = "Phone Link · 1 year · $17.99"
    const val STRIPE_PAY = "Pay $17.99 (TEST)"
    const val STRIPE_LINE_MONTH = "Phone Link · monthly · $2.00"
    const val STRIPE_PAY_MONTH = "Subscribe $2.00/mo (TEST)"
    const val DONE = "Done"
    const val BANNER_PAID = "DEMO · TEST payment. Nothing was charged. Purchase ID is fictional."

    // Fictional test data only.
    const val AVA = "Ava"; const val SAM = "Sam"
    val NEW_NUMBERS = listOf("+1 555-010-0142", "+1 555-010-0177")
    const val SAM_NUMBER = "+1 555-010-0199"
    const val OLD_NUMBER = "+1 555-010-0123"
    const val DEMO_ACCOUNT = "DEMO-000111"
    const val DEMO_PIN = "0000"
}

enum class DemoStep { GET_NUMBER, JMP_SIGNUP, RECEIVED, CHATS, THREAD, CALL, PORT_TEMP, PORT_KEEP, PORT_LNP, PORT_WAIT, PORT_DONE, UPGRADE, STRIPE }

@Composable
fun DemoBanner(text: String, tag: String = "kl-demo-banner") = Text(
    text, color = KeylineColors.AccentInk, fontSize = 13.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.Amber).padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
)

@Composable
private fun DemoPage(tag: String, title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().background(KeylineColors.Obsidian).imePadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag(tag),
    verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    Header(title, tag, onBack)
    content()
    Spacer(Modifier.height(24.dp))
}

@Composable
fun PhoneLinkDemoFlow(
    onExit: () -> Unit,
    promoSource: AdSource? = null,
    promoSession: PromoSession? = null,
    start: List<DemoStep> = listOf(DemoStep.GET_NUMBER),
    startPaid: Boolean = false,
) {
    val stack = remember { mutableStateListOf<DemoStep>().apply { addAll(start) } }
    var number by remember { mutableStateOf<String?>(null) }
    var porting by remember { mutableStateOf(start.any { it.name.startsWith("PORT") }) }
    var paid by remember { mutableStateOf(startPaid) }
    var moveFrom by remember { mutableStateOf(MoveFrom.DEFAULT) }
    var demoPlan by remember { mutableStateOf(PhoneLinkLicense.Plan.MONTHLY) }
    val sent = remember { mutableStateListOf<String>() }
    fun go(s: DemoStep) { stack.add(s) }
    fun back() { if (stack.size <= 1) onExit() else stack.removeAt(stack.lastIndex) }
    BackHandler { back() }
    val step = stack.last()
    when (step) {
        DemoStep.GET_NUMBER -> DemoPage("kl-demo-get", DemoCopy.GET_TITLE, ::back) {
            PlCard("kl-demo-jmp-card") {
                PriceRow(DemoCopy.JMP_ROW, DemoCopy.JMP_PRICE, "kl-demo-jmp-row")
                Small(DemoCopy.PAID_TO_JMP, "kl-demo-paid-to-jmp")
                Bullet(DemoCopy.US_CA, "kl-demo-us-ca")
                Bullet(DemoCopy.NO_911, "kl-demo-no-911")
                Bullet(DemoCopy.PERSONAL, "kl-demo-personal")
                Bullet(DemoCopy.CODES, "kl-demo-codes")
            }
            Small(PhoneLinkCopy.NOT_AFFILIATED)
            Primary(DemoCopy.NEW_NUMBER, "kl-demo-new-number") { porting = false; go(DemoStep.JMP_SIGNUP) }
            Secondary(DemoCopy.MOVE, "kl-demo-move") { porting = true; go(DemoStep.PORT_TEMP) }
        }
        DemoStep.JMP_SIGNUP -> DemoPage("kl-demo-jmp-signup", "jmp.chat", ::back) {
            DemoBanner(DemoCopy.BANNER_JMP)
            Body(DemoCopy.CHOOSE)
            var pick by remember { mutableStateOf(DemoCopy.NEW_NUMBERS.first()) }
            DemoCopy.NEW_NUMBERS.forEachIndexed { i, n ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { pick = n }.testTag("kl-demo-pick-$i"), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(pick == n, { pick = n }, colors = RadioButtonDefaults.colors(selectedColor = KeylineColors.Accent))
                    Text(n, color = KeylineColors.Text, fontSize = 16.sp)
                }
            }
            PriceRow(DemoCopy.JMP_ROW, DemoCopy.JMP_PRICE, "kl-demo-signup-price")
            Primary(DemoCopy.PAY_JMP, "kl-demo-pay-jmp") {
                number = pick
                if (porting) { stack.removeAt(stack.lastIndex); go(DemoStep.PORT_KEEP) } else go(DemoStep.RECEIVED)
            }
        }
        DemoStep.RECEIVED -> DemoPage("kl-demo-received", DemoCopy.RECEIVED_TITLE, ::back) {
            DemoBanner(DemoCopy.RECEIVED_DEMO)
            Text(number ?: DemoCopy.NEW_NUMBERS.first(), color = KeylineColors.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-demo-number"))
            Small(DemoCopy.FIRST_TEXT, "kl-demo-first-text")
            Small(DemoCopy.USE_WITH)
            DemoOption(DemoCopy.TEXT_TITLE, DemoCopy.TEXT_SUB, "kl-demo-text") { go(DemoStep.CHATS) }
            DemoOption(DemoCopy.CALL_TITLE, DemoCopy.CALL_SUB, "kl-demo-call-option") { go(DemoStep.CALL) }
            Primary(DemoCopy.UPGRADE, "kl-demo-upgrade") { go(DemoStep.UPGRADE) }
        }
        // Owner 6:24 PM "Use our UI": texting and calling the JMP number inside KeyLine's own chat list, avatars and theme.
        // All DEMO: PSTN texting/calling over JMP isn't built (needs XMPP/Cheogram or SIP inside KeyLine).
        DemoStep.CHATS -> DemoPage("kl-demo-chats", DemoCopy.CHATS_TITLE, ::back) {
            DemoBanner(DemoCopy.BANNER_CHATS)
            pc.android.home.ChatRow(pc.android.home.ChatRowUi("demo-sam", DemoCopy.SAM, sent.lastOrNull() ?: "Hi ${DemoCopy.AVA}, is this your new number?", "6:30 PM", unread = if (sent.isEmpty()) 1 else 0,
                deletable = false, replyable = false), onClick = { go(DemoStep.THREAD) })
        }
        DemoStep.THREAD -> Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).imePadding().testTag("kl-demo-thread")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(::back, Modifier.testTag("kl-demo-thread-back")) { Icon(androidx.compose.material.icons.Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
                pc.android.home.Avatar(DemoCopy.SAM, null, 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(DemoCopy.SAM, color = KeylineColors.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text("${DemoCopy.SAM_NUMBER} · ${DemoCopy.VIA_JMP}", color = KeylineColors.Muted, fontSize = 12.sp)
                }
                IconButton({ go(DemoStep.CALL) }, Modifier.testTag("kl-demo-thread-call")) { Icon(androidx.compose.material.icons.Icons.Default.Call, DemoCopy.CALL_TITLE, tint = KeylineColors.Accent) }
            }
            Box(Modifier.padding(horizontal = 16.dp)) { DemoBanner(DemoCopy.BANNER_CHAT) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Bubble("Hi ${DemoCopy.AVA}, is this your new number?", mine = false)
                Bubble("Yes! This is my JMP number.", mine = true)
                sent.forEach { Bubble(it, mine = true) }
            }
            var draft by remember { mutableStateOf("") }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { draft = it }, placeholder = { Text(DemoCopy.MESSAGE_HINT) }, singleLine = true, shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f).testTag("kl-demo-composer"),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KeylineColors.Text, unfocusedTextColor = KeylineColors.Text,
                        focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline, unfocusedPlaceholderColor = KeylineColors.Muted, focusedPlaceholderColor = KeylineColors.Muted))
                Spacer(Modifier.width(8.dp))
                IconButton({ if (draft.isNotBlank()) { sent.add(draft.trim()); draft = "" } }, Modifier.testTag("kl-demo-send"), enabled = draft.isNotBlank()) {
                    Icon(androidx.compose.material.icons.Icons.Default.Send, DemoCopy.SEND, tint = if (draft.isNotBlank()) KeylineColors.Accent else KeylineColors.Muted)
                }
            }
        }
        DemoStep.CALL -> Column(
            Modifier.fillMaxSize().background(KeylineColors.Obsidian).padding(16.dp).testTag("kl-demo-call"),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DemoBanner(DemoCopy.BANNER_CALL)
            Spacer(Modifier.height(48.dp))
            pc.android.home.Avatar(DemoCopy.SAM, null, 112.dp, ring = true)
            Text(DemoCopy.SAM, color = KeylineColors.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(DemoCopy.SAM_NUMBER, color = KeylineColors.Muted, fontSize = 16.sp)
            Text(DemoCopy.CALLING, color = KeylineColors.Text, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            Button({ back() }, Modifier.fillMaxWidth().height(56.dp).testTag("kl-demo-end"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Red, contentColor = KeylineColors.AccentInk)) {
                Text(DemoCopy.END, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(24.dp))
        }
        DemoStep.PORT_TEMP -> DemoPage("kl-demo-port-temp", PhoneLinkCopy.MOVE_TITLE, ::back) {
            Body(PhoneLinkCopy.MOVE_INTRO)
            Text(PhoneLinkCopy.MOVE_WHERE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            MoveFromChips(moveFrom) { moveFrom = it }
            PlCard("kl-demo-port-step1") {
                Body(DemoCopy.PORT_STEP1)
                Small(DemoCopy.PORT_STEP1_SUB)
            }
            Primary(DemoCopy.PORT_GET_TEMP, "kl-demo-port-get-temp") { go(DemoStep.JMP_SIGNUP) }
        }
        DemoStep.PORT_KEEP -> DemoPage("kl-demo-port-keep", PhoneLinkCopy.MOVE_TITLE, ::back) {
            DemoBanner("DEMO · Temporary number: ${number ?: DemoCopy.NEW_NUMBERS.first()}")
            PlCard("kl-demo-port-step2") {
                Body(DemoCopy.PORT_STEP2)
                Body(PhoneLinkCopy.MOVE_KEEP)
                Small(PhoneLinkCopy.MOVE_AFTER)
            }
            PlCard("kl-demo-port-details") {
                Body("3. ${DemoCopy.PORT_DETAILS}")
                Body(MoveNumberGuide.getDetailsStep(moveFrom))
            }
            Primary(DemoCopy.NEXT, "kl-demo-port-next") { go(DemoStep.PORT_LNP) }
        }
        DemoStep.PORT_LNP -> DemoPage("kl-demo-port-lnp", PhoneLinkCopy.MOVE_TITLE, ::back) {
            DemoBanner(DemoCopy.BANNER_LNP)
            PlCard("kl-demo-port-step3") {
                Body(DemoCopy.PORT_STEP3)
                Body(PhoneLinkCopy.MOVE_LNP)
            }
            var n by remember { mutableStateOf(DemoCopy.OLD_NUMBER) }
            var a by remember { mutableStateOf(DemoCopy.DEMO_ACCOUNT) }
            var p by remember { mutableStateOf(DemoCopy.DEMO_PIN) }
            DemoField(DemoCopy.FIELD_NUMBER, n, "kl-demo-field-number") { n = it }
            DemoField(DemoCopy.FIELD_ACCOUNT, a, "kl-demo-field-account") { a = it }
            DemoField(DemoCopy.FIELD_PIN, p, "kl-demo-field-pin") { p = it }
            Primary(DemoCopy.SEND_LNP, "kl-demo-send-lnp", enabled = n.isNotBlank() && a.isNotBlank() && p.isNotBlank()) { go(DemoStep.PORT_WAIT) }
        }
        DemoStep.PORT_WAIT -> DemoPage("kl-demo-port-wait", PhoneLinkCopy.MOVE_TITLE, ::back) {
            DemoBanner(DemoCopy.RECEIVED_DEMO)
            PlCard("kl-demo-port-step4") {
                Body(DemoCopy.PORT_STEP4)
                Body(PhoneLinkCopy.MOVE_TIME)
                Small(PhoneLinkCopy.MOVE_KEEP)
            }
            Primary(DemoCopy.SHOW_DONE, "kl-demo-show-done") { go(DemoStep.PORT_DONE) }
        }
        DemoStep.PORT_DONE -> DemoPage("kl-demo-port-done", DemoCopy.DONE_TITLE, ::back) {
            DemoBanner(DemoCopy.RECEIVED_DEMO)
            Text(DemoCopy.OLD_NUMBER, color = KeylineColors.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-demo-moved-number"))
            Body(PhoneLinkCopy.MOVE_AFTER)
            Small(DemoCopy.USE_WITH)
            DemoOption(DemoCopy.TEXT_TITLE, DemoCopy.TEXT_SUB, "kl-demo-text") { go(DemoStep.CHATS) }
            DemoOption(DemoCopy.CALL_TITLE, DemoCopy.CALL_SUB, "kl-demo-call-option") { go(DemoStep.CALL) }
            Primary(DemoCopy.UPGRADE, "kl-demo-upgrade") { go(DemoStep.UPGRADE) }
        }
        DemoStep.UPGRADE -> Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian)) {
          // QA fix: the paid state is a mock, so it carries a DEMO label above the real checkout screen.
          if (paid) Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) { DemoBanner(DemoCopy.BANNER_PAID, "kl-demo-paid-banner") }
          Box(Modifier.weight(1f)) { PhoneLinkCheckoutScreen(
            state = if (paid) demoPaidResult(demoPlan) else null,
            onUnlock = { PhoneLinkLicense.Result.Invalid("demo") },
            onBack = ::back,
            release = false,
            payUrlFor = { p -> if (p == PhoneLinkLicense.Plan.MONTHLY) PhoneLinkCopy.PAY_URL_TEST_MONTHLY else PhoneLinkCopy.PAY_URL_TEST },
            opener = LinkOpener { url -> if (url == PhoneLinkCopy.JMP_URL) { porting = false; go(DemoStep.JMP_SIGNUP) } else { demoPlan = if (url == PhoneLinkCopy.PAY_URL_TEST_MONTHLY) PhoneLinkLicense.Plan.MONTHLY else PhoneLinkLicense.Plan.ONE_YEAR; go(DemoStep.STRIPE) } },
            promoSource = promoSource, promoSession = promoSession,
        ) }
        }
        DemoStep.STRIPE -> DemoPage("kl-demo-stripe", "Stripe", ::back) {
            DemoBanner(DemoCopy.BANNER_STRIPE)
            PlCard("kl-demo-stripe-card") {
                Body(if (demoPlan == PhoneLinkLicense.Plan.MONTHLY) DemoCopy.STRIPE_LINE_MONTH else DemoCopy.STRIPE_LINE)
                Small(PhoneLinkCopy.NEW_TEST_MODE)
            }
            Primary(if (demoPlan == PhoneLinkLicense.Plan.MONTHLY) DemoCopy.STRIPE_PAY_MONTH else DemoCopy.STRIPE_PAY, "kl-demo-stripe-pay") { paid = true; stack.removeAt(stack.lastIndex); stack.removeAt(stack.lastIndex); go(DemoStep.UPGRADE) }
        }
    }
}

/** In-memory DEMO entitlement for the walkthrough only. Not saved, not signed, never reaches PhoneLinkStore. */
private fun demoPaidResult(plan: PhoneLinkLicense.Plan) = PhoneLinkLicense.Result.Valid(
    PhoneLinkLicense.License(plan, PhoneLinkLicense.endsAtFor(plan, 1_796_083_200L /* 2026-12-01 UTC */), ByteArray(12)))

@Composable
private fun DemoOption(title: String, sub: String, tag: String, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(14.dp).testTag(tag),
) {
    Text(title, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Text(sub, color = KeylineColors.Muted, fontSize = 13.sp)
}

@Composable
private fun Bubble(text: String, mine: Boolean) = Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
    Text(text, color = if (mine) KeylineColors.AccentInk else KeylineColors.Text, fontSize = 15.sp,
        modifier = Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(16.dp)).background(if (mine) KeylineColors.Accent else KeylineColors.Surface).padding(horizontal = 12.dp, vertical = 8.dp))
}

@Composable
private fun DemoField(label: String, value: String, tag: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, label = { Text(label) }, singleLine = true,
    modifier = Modifier.fillMaxWidth().testTag(tag),
    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = KeylineColors.Text, unfocusedTextColor = KeylineColors.Text,
        focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline, focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted),
)

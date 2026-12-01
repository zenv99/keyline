package pc.android.phonelink

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.net.AffiliateLinks

/**
 * Phone Link screens. Existing KeyLine theme only (KeylineColors, the same layout as the eSIM guide); no new styling.
 * Links open in the system browser. Nothing here collects a phone number, account number or PIN.
 */

/** Opens [url] in the system browser (Stripe Payment Link, jmp.chat, carrier help). */
fun interface LinkOpener { fun open(url: String) }

@Composable
private fun rememberBrowser(): LinkOpener { val ctx = LocalContext.current; return LinkOpener { AffiliateLinks.openInSystemBrowser(ctx, it) } }

@Composable
internal fun Header(title: String, tag: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack, Modifier.testTag("$tag-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
        Text(title, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable internal fun Body(text: String, tag: String? = null) =
    Text(withCommand(text), color = KeylineColors.Text, fontSize = 15.sp, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)

/** Shows the JMP command "lnp" in monospace so its first letter can't be read as a capital I. Same text, no other change. */
private fun withCommand(text: String) = buildAnnotatedString {
    val i = text.indexOf(" lnp ")
    if (i < 0) { append(text); return@buildAnnotatedString }
    append(text.substring(0, i + 1))
    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append("lnp") }
    append(text.substring(i + 4))
}
@Composable internal fun Small(text: String, tag: String? = null) =
    Text(text, color = KeylineColors.Muted, fontSize = 13.sp, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)

@Composable
internal fun Primary(label: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, enabled = enabled,
    modifier = Modifier.fillMaxWidth().height(52.dp).testTag(tag), shape = CircleShape,
    colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
) { Text(label, fontWeight = FontWeight.Bold) }

@Composable
internal fun Secondary(label: String, tag: String, onClick: () -> Unit) = OutlinedButton(
    onClick, modifier = Modifier.fillMaxWidth().height(48.dp).testTag(tag), shape = CircleShape,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text),
) { Text(label, fontWeight = FontWeight.SemiBold) }

@Composable
internal fun PlCard(tag: String, borderColor: androidx.compose.ui.graphics.Color = KeylineColors.Outline.copy(alpha = 0.6f), content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
        .border(1.dp, borderColor, RoundedCornerShape(16.dp)).padding(12.dp).testTag(tag),
    verticalArrangement = Arrangement.spacedBy(6.dp), content = content,
)

/** The required JMP disclosure (A), in the existing amber notice style. [thanks] adds the checkout-only first line. */
@Composable
fun JmpDisclosure(thanks: Boolean = false) = PlCard("kl-pl-disclosure", KeylineColors.Amber.copy(alpha = 0.7f)) {
    if (thanks) Text(PhoneLinkCopy.THANKS, color = KeylineColors.Amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-thanks"))
    listOf(PhoneLinkCopy.DISCLOSE_JMP, PhoneLinkCopy.NO_PHONE_SERVICE, PhoneLinkCopy.NOT_AFFILIATED, PhoneLinkCopy.PERSONAL_USE)
        .forEach { Text(it, color = KeylineColors.Text, fontSize = 13.sp) }
}

/**
 * Phone Link upgrade (checkout). Monthly $2.00 (default, headline) or yearly $17.99 one payment ("Save 25%").
 * Pay opens the Stripe Payment Link in the system browser; the app then unlocks with the signed key, offline.
 */
@Composable
fun PhoneLinkCheckoutScreen(
    state: PhoneLinkLicense.Result?,
    onUnlock: (String) -> PhoneLinkLicense.Result,
    onBack: () -> Unit,
    release: Boolean = !pc.android.BuildConfig.DEBUG,
    /** Pay link per plan (release gate inside PhoneLinkPayment). Owner 6:35 PM: monthly first and default, yearly is a choice. */
    payUrlFor: (PhoneLinkLicense.Plan) -> String? = { PhoneLinkPayment.payUrlFor(it, release) },
    opener: LinkOpener = rememberBrowser(),
    initialKeyOpen: Boolean = false,
    /** Featured cross-promo slot (house ads). null = no slot (tests opt in). */
    promoSource: pc.android.phonelink.promo.AdSource? = null,
    promoSession: pc.android.phonelink.promo.PromoSession? = null,
) {
    var result by remember { mutableStateOf(state) }
    var keyOpen by rememberSaveable { mutableStateOf(initialKeyOpen) }
    var key by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var planName by rememberSaveable { mutableStateOf(PhoneLinkLicense.Plan.MONTHLY.name) }
    val plan = PhoneLinkLicense.Plan.valueOf(planName)
    val keyEntry: @Composable () -> Unit = {
        if (!keyOpen) {
            TextButton({ keyOpen = true }, Modifier.testTag("kl-pl-have-key")) { Text(PhoneLinkCopy.NEW_HAVE_KEY, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
        } else {
            OutlinedTextField(
                key, { key = it; error = null }, label = { Text(PhoneLinkCopy.NEW_KEY_LABEL) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("kl-pl-key"),
            )
            error?.let { Text(it, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-pl-key-error")) }
            Secondary(PhoneLinkCopy.NEW_UNLOCK, "kl-pl-unlock") {
                val r = onUnlock(key)
                // Renewal: a bad or ended key never replaces a working one on screen.
                if (r is PhoneLinkLicense.Result.Valid || result !is PhoneLinkLicense.Result.Valid) result = r
                if (r is PhoneLinkLicense.Result.Valid) { key = ""; keyOpen = false }
                error = when (r) { is PhoneLinkLicense.Result.Invalid -> PhoneLinkCopy.NEW_KEY_BAD; is PhoneLinkLicense.Result.Expired -> PhoneLinkCopy.NEW_KEY_ENDED; else -> null }
            }
        }
    }
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-checkout"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Header(PhoneLinkCopy.CHECKOUT_TITLE, "kl-pl-checkout", onBack)
        Text(PhoneLinkCopy.TAGLINE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-tagline"))
        val valid = result as? PhoneLinkLicense.Result.Valid
        if (valid != null) {
            Small(PhoneLinkCopy.CHECKOUT_SUB, "kl-pl-checkout-sub")
            PlCard("kl-pl-receipt", KeylineColors.Accent) {
                Body(PhoneLinkCopy.receipt(valid.license.endDate, valid.license.purchaseIdLabel), "kl-pl-receipt-text")
                Small(PhoneLinkCopy.NEW_AD_FREE, "kl-pl-ad-free")
                Small(PhoneLinkCopy.NEW_RENEW, "kl-pl-renew")
            }
            keyEntry()
            Small(PhoneLinkCopy.FOOTER, "kl-pl-footer")
            return@Column
        }
        // Owner 6:42 PM: "What it costs" high on the screen, above the buttons, visible without scrolling. Lowest price first.
        CostTable()
        Small(PhoneLinkCopy.ROW_JMP, "kl-pl-jmp-paid-direct")
        Small(PhoneLinkCopy.CODES_MAY_FAIL, "kl-pl-codes-may-fail")
        // Owner 6:35 PM: $2.00/mo (Owner 6:45 PM) is the headline price, first and selected; $17.99/yr is a tap-to-choose option ("Save 25%").
        PlanOption(PhoneLinkLicense.Plan.MONTHLY, plan, PhoneLinkCopy.MONTHLY_TITLE, PhoneLinkCopy.PLAN_1M, null, "kl-pl-plan-1m") { planName = it.name }
        PlanOption(PhoneLinkLicense.Plan.ONE_YEAR, plan, PhoneLinkCopy.SOFTWARE_TITLE, PhoneLinkCopy.PLAN_1Y, PhoneLinkCopy.SAVE_YEARLY, "kl-pl-plan-1y") { planName = it.name }
        if (UsOnePricePath.ENABLED) PlCard("kl-pl-us-one-price") {
            Text(UsOnePricePath.TITLE, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Small(UsOnePricePath.PRICE_PLACEHOLDER)
        }
        // A release build never opens a test link, whatever is passed in; no live sales until live Stripe + step 3 (PhoneLinkPayment).
        val url = payUrlFor(plan)?.takeIf { !(release && PhoneLinkPayment.isTestLink(it)) }
        if (url != null) Primary(PhoneLinkCopy.GET_PHONE_LINK, "kl-pl-pay") { opener.open(url) }
        else Text(PhoneLinkCopy.NEW_COMING_SOON, color = KeylineColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-pay-soon"))
        Secondary(PhoneLinkCopy.GET_NUMBER_JMP, "kl-pl-get-number-jmp") { opener.open(PhoneLinkCopy.JMP_URL) }
        Small(PhoneLinkCopy.CHECKOUT_SUB, "kl-pl-checkout-sub")
        PlCard("kl-pl-features") {
            PhoneLinkCopy.FEATURES.forEachIndexed { i, f -> Bullet(f, "kl-pl-feature-$i") }
        }
        if (PhoneLinkPayment.showTestModeNote(release, url)) Small(PhoneLinkCopy.NEW_TEST_MODE, "kl-pl-test-mode")
        Small(PhoneLinkCopy.TERMS_LINE, "kl-pl-terms")
        PlCard("kl-pl-disclosure", KeylineColors.Amber.copy(alpha = 0.7f)) {
            Text(PhoneLinkCopy.THANKS, color = KeylineColors.Amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-thanks"))
            listOf(PhoneLinkCopy.NO_PHONE_SERVICE, PhoneLinkCopy.NOT_AFFILIATED, PhoneLinkCopy.PERSONAL_USE)
                .forEach { Text(it, color = KeylineColors.Text, fontSize = 13.sp) }
        }
        keyEntry()
        if (promoSource != null && promoSession != null)
            pc.android.phonelink.promo.PromoSlot(pc.android.phonelink.promo.PromoScreen.PHONE_LINK_UPGRADE, promoSource, promoSession, onOpen = { opener.open(it) })
        Small(PhoneLinkCopy.FOOTER, "kl-pl-footer")
    }
}

@Composable
internal fun Bullet(text: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag)) {
    Text("•", color = KeylineColors.Accent, fontSize = 14.sp, modifier = Modifier.width(16.dp))
    Text(text, color = KeylineColors.Text, fontSize = 14.sp)
}

@Composable
internal fun PriceRow(label: String, price: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.Top) {
    Text(label, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
    Spacer(Modifier.width(12.dp))
    Text(price, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

/** Set up Phone Link: the three steps (A, section C), with Move my number under step 2. Step 3 (sign-in) isn't built yet. */
@Composable
fun JmpActivateScreen(
    license: PhoneLinkLicense.Result?,
    onGetPhoneLink: () -> Unit,
    onMoveNumber: () -> Unit,
    onBack: () -> Unit,
    opener: LinkOpener = rememberBrowser(),
) {
    val active = license as? PhoneLinkLicense.Result.Valid
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-setup"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Header(PhoneLinkCopy.SETUP_TITLE, "kl-pl-setup", onBack)
        Body(PhoneLinkCopy.SETUP_INTRO, "kl-pl-setup-intro")
        StepCard(1, PhoneLinkCopy.STEP1_TITLE, PhoneLinkCopy.STEP1_SUB, "kl-pl-step1", done = active != null) {
            if (active != null) Text(PhoneLinkCopy.activeUntil(active.license.endDate), color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-active"))
            else Primary(PhoneLinkCopy.STEP1_TITLE, "kl-pl-get", onClick = onGetPhoneLink)
        }
        StepCard(2, PhoneLinkCopy.STEP2_TITLE, PhoneLinkCopy.STEP2_SUB, "kl-pl-step2") {
            Secondary(PhoneLinkCopy.GO_JMP, "kl-pl-go-jmp") { opener.open(PhoneLinkCopy.JMP_URL) }
            Secondary(PhoneLinkCopy.NEW_MOVE_BUTTON, "kl-pl-move", onMoveNumber)
        }
        StepCard(3, PhoneLinkCopy.STEP3_TITLE, PhoneLinkCopy.STEP3_SUB, "kl-pl-step3") {
            Text(PhoneLinkCopy.NEW_COMING_SOON, color = KeylineColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-step3-soon"))
        }
        Small(PhoneLinkCopy.SOFTWARE_NOTE, "kl-pl-software-note")
        Small(PhoneLinkCopy.CODES, "kl-pl-codes")
        Small(PhoneLinkCopy.EMERGENCY, "kl-pl-emergency")
        Small(PhoneLinkCopy.NOT_AFFILIATED, "kl-pl-not-affiliated")
    }
}

@Composable
private fun StepCard(n: Int, title: String, sub: String, tag: String, done: Boolean = false, extra: @Composable ColumnScope.() -> Unit) =
    PlCard(tag, if (done) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f)) {
        Text("Step $n", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(title, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Small(sub)
        extra()
    }

/** Move my number: a guide only. No form, so KeyLine never sees the account number or PIN. */
@Composable
fun MoveNumberScreen(onBack: () -> Unit, initialFrom: MoveFrom = MoveFrom.DEFAULT, opener: LinkOpener = rememberBrowser()) {
    var fromName by rememberSaveable { mutableStateOf(initialFrom.name) }
    val from = MoveFrom.valueOf(fromName)
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-move-screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Header(PhoneLinkCopy.MOVE_TITLE, "kl-pl-move", onBack)
        Body(PhoneLinkCopy.MOVE_INTRO)
        Text(PhoneLinkCopy.MOVE_WHERE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        MoveFromChips(from) { fromName = it.name }
        MoveNumberGuide.steps(from).forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().testTag("kl-pl-move-step${i + 1}")) {
                Text("${i + 1}", color = KeylineColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Body(s)
                    if (i == 0) Body(PhoneLinkCopy.MOVE_AFTER, "kl-pl-move-after")
                    if (i == 1) MoveNumberGuide.helpLink(from)?.let { (label, url) ->
                        TextButton({ opener.open(url) }, Modifier.testTag("kl-pl-move-help"), contentPadding = PaddingValues(0.dp)) {
                            Text(label, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (i == 2) Secondary(PhoneLinkCopy.GO_JMP, "kl-pl-move-go-jmp") { opener.open(PhoneLinkCopy.JMP_URL) }
                }
            }
        }
        PlCard("kl-pl-move-codes", KeylineColors.Amber.copy(alpha = 0.7f)) {
            Text(PhoneLinkCopy.CODES, color = KeylineColors.Text, fontSize = 13.sp)
            Text(PhoneLinkCopy.MOVE_BANKS, color = KeylineColors.Text, fontSize = 13.sp)
        }
        Small(PhoneLinkCopy.MOVE_PRIVATE, "kl-pl-move-private")
        Small(PhoneLinkCopy.NOT_AFFILIATED)
    }
}

/** "Where is it now?" chips, shared by Move my number and the DEMO port-in flow. Wraps so four chips never clip. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoveFromChips(selected: MoveFrom, onPick: (MoveFrom) -> Unit) =
    FlowRow(Modifier.fillMaxWidth().testTag("kl-pl-from-chips"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MoveFrom.entries.forEach { f ->
            FilterChip(
                selected = f == selected, onClick = { onPick(f) }, label = { Text(f.label) },
                modifier = Modifier.testTag("kl-pl-from-${f.name.lowercase()}"),
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = KeylineColors.SurfaceHigh, selectedLabelColor = KeylineColors.Accent, labelColor = KeylineColors.Text),
            )
        }
    }

/** One plan choice (radio row in the existing card style). The selected plan gets the accent border. */
@Composable
private fun PlanOption(p: PhoneLinkLicense.Plan, selected: PhoneLinkLicense.Plan, title: String, sub: String, badge: String?, tag: String, onPick: (PhoneLinkLicense.Plan) -> Unit) =
    PlCard(tag, if (p == selected) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f)) {
        Row(Modifier.fillMaxWidth().clickable { onPick(p) }.testTag("$tag-row"), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = p == selected, onClick = { onPick(p) }, modifier = Modifier.testTag("$tag-radio"),
                colors = RadioButtonDefaults.colors(selectedColor = KeylineColors.Accent))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                    if (badge != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(badge, color = KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(CircleShape).background(KeylineColors.Accent).padding(horizontal = 8.dp, vertical = 2.dp).testTag("$tag-badge"))
                    }
                }
                Small(sub)
            }
        }
    }

/** "What it costs" (Owner 6:42 PM): every figure exact, sources in PhoneLinkCopy.COST_ROWS. Plain two-column rows in the card style. */
@Composable
internal fun CostTable() = PlCard("kl-pl-costs", KeylineColors.Accent.copy(alpha = 0.6f)) {
    Text(PhoneLinkCopy.COSTS_TITLE, color = KeylineColors.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-pl-costs-title"))
    PhoneLinkCopy.COST_ROWS.forEachIndexed { i, (label, value) ->
        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(KeylineColors.Outline))
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("kl-pl-cost-$i"), verticalAlignment = Alignment.Top) {
            Text(label, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.weight(0.42f))
            Spacer(Modifier.width(8.dp))
            Text(value, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.58f))
        }
    }
}

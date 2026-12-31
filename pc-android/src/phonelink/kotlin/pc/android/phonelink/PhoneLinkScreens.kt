package pc.android.phonelink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import pc.android.home.KeylineColors
import pc.android.net.AffiliateLinks

/**
 * Phone Link screens. Existing KeyLine theme only (KeylineColors, the same layout as the eSIM guide); no new styling.
 * Links open in the system browser. Nothing here collects a phone number, account number or PIN.
 */

/** Opens [url] in the system browser (Stripe Payment Link, jmp.chat, carrier help). */
fun interface LinkOpener { fun open(url: String) }

@Composable
// 2.2.33 HOSS P0-3: pages open in KeyLine's in-app sheet, never the system browser.
private fun rememberBrowser(): LinkOpener = rememberInAppOpener()

@Composable
internal fun Header(title: String, tag: String, onBack: () -> Unit, titleModifier: Modifier? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack, Modifier.testTag("$tag-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
        // 2.2.39: when [titleModifier] is given (a text thread: hold the name to copy the number) only the title takes it, never the Back button.
        if (titleModifier == null) Text(title, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        else Box(titleModifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text(title, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** 2.2.38: the saved number order shown on Setup. [done]: JMP finished, only the finish screen was never closed. */
class PendingOrderUi(val pretty: String, val done: Boolean, val onContinue: () -> Unit)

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
internal fun Secondary(label: String, tag: String, compact: Boolean = false, onClick: () -> Unit) = OutlinedButton(
    onClick, modifier = (if (compact) Modifier.wrapContentWidth() else Modifier.fillMaxWidth()).height(48.dp).testTag(tag), shape = CircleShape,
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
    val disclosure = if (LocalExtraLinePrice.current)
        PhoneLinkCopy.DISCLOSE_JMP.replace(GetNumberCosts.JMP_MONTHLY.removeSuffix("/mo") + "/month", GetNumberCosts.jmpMonthly(true))
        else PhoneLinkCopy.DISCLOSE_JMP
    listOf(disclosure, PhoneLinkCopy.NO_PHONE_SERVICE, PhoneLinkCopy.NOT_AFFILIATED, PhoneLinkCopy.PERSONAL_USE)
        .forEach { Text(it, color = KeylineColors.Text, fontSize = 13.sp) }
}

/** 2.2.24: compact 1-line "No 911" notice in the existing amber notice style (full disclosure stays under Details). */
@Composable
fun No911Notice() = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Amber.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("kl-pl-no-911"),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(PhoneLinkCopy.NO_911_SHORT, color = KeylineColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-no-911-text"))
}

/** 2.2.24: Phone Link sales pitch card. Uses existing KeyLine theme, PlCard, Bullet and CostTable styling. */
@Composable
internal fun PhoneLinkPitchCard(compact: Boolean = false) = PlCard("kl-pl-pitch", KeylineColors.Accent.copy(alpha = 0.6f)) {
    Text(PhoneLinkCopy.PITCH_HEADLINE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-pl-pitch-headline"))
    Small(PhoneLinkCopy.PITCH_SUB, "kl-pl-pitch-sub")
    PhoneLinkCopy.PITCH_BULLETS.forEachIndexed { i, b -> Bullet(b, "kl-pl-pitch-b$i") }
    if (!compact) {
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().testTag("kl-pl-pitch-table-hdr"), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(0.34f))
            Text(PhoneLinkCopy.PITCH_COL_FREE, color = KeylineColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.33f))
            Text(PhoneLinkCopy.PITCH_COL_PL, color = KeylineColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.33f))
        }
        PhoneLinkCopy.PITCH_TABLE_ROWS.forEachIndexed { i, (label, freeVal, plVal) ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(KeylineColors.Outline))
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("kl-pl-pitch-row-$i"), verticalAlignment = Alignment.Top) {
                Text(label, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.weight(0.34f))
                Text(freeVal, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.weight(0.33f))
                Text(plVal, color = KeylineColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.33f))
            }
        }
    }
    Text(if (LocalExtraLinePrice.current) "Total with JMP: " + PhoneLinkCopy.money(PhoneLinkCopy.MONTH_CENTS + GetNumberCosts.jmpMonthlyCents(true)) + "/mo."
            else PhoneLinkCopy.PITCH_TOTAL, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-pitch-total"))
}

/**
 * 2.2.31: Horizontal strip of 3 Compose-rendered mini UI preview cards matching KeyLine's obsidian + accent theme.
 * Crisp at all DPIs, zero APK bloat, fits 320dp+ screens cleanly.
 */
@Composable
internal fun PhoneLinkPreviewStrip() = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("kl-pl-preview-strip"),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    PreviewCard(PhoneLinkCopy.UNLOCK_PREVIEW_PICK_TITLE, PhoneLinkCopy.UNLOCK_PREVIEW_PICK_SUB, "kl-pl-preview-pick") {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(KeylineColors.Obsidian).padding(horizontal = 8.dp, vertical = 5.dp)) {
            Text("305 · Miami", color = KeylineColors.Muted, fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(KeylineColors.SurfaceHigh).border(1.dp, KeylineColors.Accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("(305) 555-0199", color = KeylineColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("★", color = KeylineColors.Accent, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(KeylineColors.SurfaceHigh).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("(305) 555-0142", color = KeylineColors.Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(if (LocalExtraLinePrice.current) GetNumberCosts.jmpMonthly(true) else GetNumberCosts.jmpMonthly(false).removeSuffix("/mo"),
                color = KeylineColors.Muted, fontSize = 10.sp)
        }
    }
    PreviewCard(PhoneLinkCopy.UNLOCK_PREVIEW_CALLS_TITLE, PhoneLinkCopy.UNLOCK_PREVIEW_CALLS_SUB, "kl-pl-preview-calls") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(KeylineColors.Accent.copy(alpha = 0.16f)).padding(vertical = 5.dp), contentAlignment = Alignment.Center) {
                Text("Call", color = KeylineColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(KeylineColors.SurfaceHigh).padding(vertical = 5.dp), contentAlignment = Alignment.Center) {
                Text("Text", color = KeylineColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(KeylineColors.Obsidian).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text("Regular phone calls & SMS right here.", color = KeylineColors.Muted, fontSize = 11.sp, lineHeight = 14.sp)
        }
    }
    PreviewCard(PhoneLinkCopy.UNLOCK_PREVIEW_LOCK_TITLE, PhoneLinkCopy.UNLOCK_PREVIEW_LOCK_SUB, "kl-pl-preview-lock") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Port-out PIN", color = KeylineColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Box(Modifier.clip(CircleShape).background(KeylineColors.Accent).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text("ON", color = KeylineColors.AccentInk, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(KeylineColors.Obsidian).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text("PIN: ••••••••", color = KeylineColors.Accent, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun PreviewCard(title: String, sub: String, tag: String, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier
        .width(214.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
        .padding(12.dp)
        .testTag(tag),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Text(title, color = KeylineColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Text(sub, color = KeylineColors.Muted, fontSize = 11.sp, lineHeight = 14.sp)
    content()
}

/**
 * Phone Link upgrade (checkout). Monthly $2.00 (default, headline) or yearly $17.99 one payment ("Save 25%").
 * Pay opens the payment page (placeholder until a live link is set) in the system browser. Unlock codes (owner,
 * Dec 16, 2026): after paying, the user gets a signed unlock code and enters it here. Checked offline. No account.
 */
@Composable
fun PhoneLinkCheckoutScreen(
    state: PhoneLinkLicense.Result?,
    onUnlock: (String) -> PhoneLinkLicense.Result,
    onBack: () -> Unit,
    release: Boolean = !pc.android.BuildConfig.DEBUG,
    /** Pay link per plan. Owner 6:35 PM: monthly first and default, yearly is a choice. */
    payUrlFor: (PhoneLinkLicense.Plan) -> String? = { PhoneLinkPayment.payUrlFor(it) },
    opener: LinkOpener = rememberPayTab(),   // 2.2.33: payment stays in a sheet on top of KeyLine
    /** Featured cross-promo slot (house ads). null = no slot (tests opt in). */
    promoSource: pc.android.phonelink.promo.AdSource? = null,
    promoSession: pc.android.phonelink.promo.PromoSession? = null,
    /** 2.2.31: picked or starred number shown in the dynamic unlock CTA ("Unlock to claim (XXX) XXX-XXXX"). */
    claimNumber: String? = null,
) {
    var result by remember { mutableStateOf(state) }
    var planName by rememberSaveable { mutableStateOf(PhoneLinkLicense.Plan.MONTHLY.name) }
    val plan = PhoneLinkLicense.Plan.valueOf(planName)
    val payButton: @Composable (PhoneLinkLicense.Plan) -> Unit = { p ->
        // Never a Stripe TEST link, whatever is passed in.
        val url = payUrlFor(p)?.takeIf { !PhoneLinkPayment.isTestLink(it) }
        val cta = when {
            !claimNumber.isNullOrBlank() -> PhoneLinkCopy.unlockClaimCta(claimNumber, LocalExtraLinePrice.current)
            p == PhoneLinkLicense.Plan.MONTHLY -> PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA
            else -> PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA_1Y
        }
        if (url != null) Primary(cta, "kl-pl-pay") { opener.open(url) }
        else Text(PhoneLinkCopy.NEW_COMING_SOON, color = KeylineColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-pay-soon"))
    }
    var code by rememberSaveable { mutableStateOf("") }
    // 2.2.18 (owner, Dec 17, 2026: "you can say it once"): JMP is named once on this page; everything else sits under Details.
    var details by rememberSaveable { mutableStateOf(false) }
    if (details) { BackHandler { details = false }; PhoneLinkDetailsScreen(onBack = { details = false }, opener = opener); return }
    val jmpOnce: @Composable () -> Unit = { JmpOnceLine { details = true } }
    var codeError by rememberSaveable { mutableStateOf<String?>(null) }
    val expired = result is PhoneLinkLicense.Result.Expired
    val codeBox: @Composable () -> Unit = {
        OutlinedTextField(
            value = code, onValueChange = { code = it; codeError = null },
            label = { Text(PhoneLinkCopy.CODE_LABEL) },
            singleLine = false, maxLines = 6,
            isError = codeError != null || (expired && code.isEmpty()),
            supportingText = (codeError ?: PhoneLinkCopy.CODE_EXPIRED.takeIf { expired && code.isEmpty() })?.let { e -> { Text(e, modifier = Modifier.testTag("kl-pl-code-error")) } },
            modifier = Modifier.fillMaxWidth().testTag("kl-pl-code"),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
                focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted, focusedTextColor = KeylineColors.Text,
                unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent, errorSupportingTextColor = KeylineColors.Red),
        )
        Primary(PhoneLinkCopy.CODE_UNLOCK, "kl-pl-unlock", enabled = code.isNotBlank()) {
            val r = onUnlock(code)
            codeError = PhoneLinkCopy.codeError(r)
            if (r is PhoneLinkLicense.Result.Valid) { result = r; code = "" }
        }
    }
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-checkout"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Header(PhoneLinkCopy.CHECKOUT_TITLE, "kl-pl-checkout", onBack)
        No911Notice()
        val valid = result as? PhoneLinkLicense.Result.Valid
        if (valid != null) {
            PlCard("kl-pl-receipt", KeylineColors.Accent) {
                Body(PhoneLinkCopy.unlockedUntil(valid.license.endDate), "kl-pl-receipt-text")
                Small(PhoneLinkCopy.NEW_RENEW, "kl-pl-renew")
            }
            payButton(valid.license.plan)
            codeBox()
            jmpOnce()
            return@Column
        }
        // 2.2.31: visual Phone Link UI previews + short value & thank-you copy; $17.99/yr ("Save 25%") recommended default.
        // 2.2.33 HOSS P1-1: preview strip and pitch live under Details.
        // 2.2.33 HOSS N6: the default plan (monthly) is listed first.
        PlanOption(PhoneLinkLicense.Plan.MONTHLY, plan, PhoneLinkCopy.MONTHLY_TITLE, PhoneLinkCopy.PLAN_1M, null, "kl-pl-plan-1m") { planName = it.name }
        PlanOption(PhoneLinkLicense.Plan.ONE_YEAR, plan, PhoneLinkCopy.SOFTWARE_TITLE, PhoneLinkCopy.PLAN_1Y, PhoneLinkCopy.SAVE_YEARLY, "kl-pl-plan-1y") { planName = it.name }
        if (UsOnePricePath.ENABLED) PlCard("kl-pl-us-one-price") {
            Text(UsOnePricePath.TITLE, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Small(UsOnePricePath.PRICE_PLACEHOLDER)
        }
        payButton(plan)
        codeBox()
        // 2.2.52: the same short benefits list as Step 2.
        PlCard("kl-pl-checkout-benefits") { PhoneLinkCopy.CONNECT_BENEFITS.forEachIndexed { i, b -> Bullet(b, "kl-pl-benefit-$i") } }
        Small(PhoneLinkCopy.PAY_NOTE, "kl-pl-pay-note")
        jmpOnce()
        // 2.2.33 HOSS P0-3: Featured promo slot hidden on Phone Link (its links left KeyLine).
    }
}

/** 2.2.18: the one JMP line on the upgrade page, with "Details +". */
@Composable
internal fun JmpOnceLine(onDetails: () -> Unit) = Column(Modifier.fillMaxWidth().testTag("kl-pl-jmp-once"), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(PhoneLinkCopy.JMP_ONE_LINE, color = KeylineColors.Muted, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.testTag("kl-pl-jmp-once-text"))
    TextButton(onDetails, Modifier.testTag("kl-pl-details-link")) { Text(PhoneLinkCopy.DETAILS_LINK, color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

/**
 * 2.2.18 Details page behind "Details +" on the upgrade page: costs and the full notices, unchanged
 * (JMP provider, sign-up consent with JMP's terms and privacy links, not end-to-end encrypted / no 911, software only).
 */
@Composable
fun PhoneLinkDetailsScreen(onBack: () -> Unit, opener: LinkOpener = rememberBrowser()) = Column(
    Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-details"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Header(PhoneLinkCopy.DETAILS, "kl-pl-details", onBack)
    ByJmp()
    // 2.2.33 HOSS P1-1: preview and pitch moved here from the unlock screen.
    PhoneLinkPreviewStrip()
    PhoneLinkPitchCard()
    CostTable()
    Small(PhoneLinkCopy.CODES_MAY_FAIL, "kl-pl-codes-may-fail")
    PlCard("kl-pl-d-provider") { Text(PhoneLinkCopy.JMP_PROVIDER, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-provider")) }
    PlCard("kl-pl-d-consent") { ConsentLine(opener) }
    PlCard("kl-pl-d-not-e2e", KeylineColors.Amber.copy(alpha = 0.7f)) { Text(PhoneLinkCopy.JMP_NOT_E2E, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-not-e2e")) }
    PlCard("kl-pl-d-unlock-only") { Text(PhoneLinkCopy.UNLOCK_SOFTWARE_ONLY, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-pl-unlock-only")) }
    PlCard("kl-pl-disclosure") {
        Text(PhoneLinkCopy.NOT_AFFILIATED, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.testTag("kl-pl-not-affiliated"))
        Text(PhoneLinkCopy.PERSONAL_USE, color = KeylineColors.Text, fontSize = 13.sp)
    }
    // 2.2.22: no JMP.chat button (it opened jmp.chat in the browser).
    Small(PhoneLinkCopy.TERMS_LINE, "kl-pl-terms")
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
/** 2.2.23: one active phone number row on the Phone Link screen. */
data class JmpLineUi(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val status: pc.android.phonelink.jmp.JmpClient.Status = pc.android.phonelink.jmp.JmpClient.Status.ONLINE,
    val unread: Int = 0,
    val onOpen: () -> Unit,
    val onMenu: (() -> Unit)? = null,
    val onSignOut: (() -> Unit)? = null,
    /** 2.2.32: false = signed-in Jabber account with no phone number yet (never shown as an active phone line). */
    val hasPhoneNumber: Boolean = true,
    /** 2.2.32: line settings (JMP account), where the Jabber ID lives. */
    val onSettings: (() -> Unit)? = null,
)

@Composable
fun JmpActivateScreen(
    license: PhoneLinkLicense.Result?,
    onGetPhoneLink: () -> Unit,
    onMoveNumber: () -> Unit,
    onBack: () -> Unit,
    opener: LinkOpener = rememberBrowser(),
    /** 2.2.22: step 2 opens KeyLine's own Get a number flow (never jmp.chat in the browser). */
    onGetNumber: () -> Unit = {},
    /** Built-in JMP sign-in. null = not wired (shows Coming soon). */
    jmp: JmpStepUi? = null,
    /** 2.2.23: active phone numbers (each opens its own dedicated texting & calling window). */
    lines: List<JmpLineUi> = emptyList(),
    /** 2.2.23: add another phone number without replacing existing ones. */
    onAddNumber: (() -> Unit)? = null,
    /** 2.2.31: join a teammate's shared Phone Link line via a share code. */
    /** 2.2.31 HOSS B1: called only from the explicit confirmation step. Second arg = user confirmed replacing a saved line with the same JID. Returns false if refused. */
    onJoinSharedLine: ((pc.android.phonelink.jmp.SharedLineInvite, Boolean) -> Boolean)? = null,
    initialShareCode: String = "",
    /** 2.2.31 HOSS B1: bare JIDs of lines already saved on this phone (same-JID replacement check). */
    savedLineJids: List<String> = emptyList(),
    /** 2.2.31 HOSS B1: the join box was closed, cancelled, confirmed or left; clear any pending invite link. */
    onShareLineDismissed: () -> Unit = {},
    /** 2.2.33: open JMP's Refer a friend (1 free month credit) for an active line. null = hidden. */
    onRefer: (() -> Unit)? = null,
    /** 2.2.38: shown as the Setup tab inside the Phone Link tabs (the tabs own the back button, title and system-bar padding). */
    embedded: Boolean = false,
    /** 2.2.38: a saved, unfinished number order: shown first so it is always reachable. Never cleared by this screen. */
    pendingOrder: PendingOrderUi? = null,
) {
    val active = license as? PhoneLinkLicense.Result.Valid
    // 2.2.32: only lines with a real phone number are active phone lines.
    val shownLines = lines.filter { it.hasPhoneNumber }
    val hasActiveLines = active != null && shownLines.isNotEmpty()
    Column(
        (if (embedded) Modifier.fillMaxSize() else Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding())
            .verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-setup"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!embedded) Header(if (hasActiveLines) PhoneLinkCopy.PHONE_LINK_TITLE else PhoneLinkCopy.SETUP_TITLE, "kl-pl-setup", onBack)
        if (hasActiveLines && active != null && onRefer != null)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
                    .background(KeylineColors.Surface)
                    .border(1.dp, KeylineColors.Accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .clickable(onClick = onRefer).padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("kl-pl-refer"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(PhoneLinkCopy.REFER_HOME_BUTTON, color = KeylineColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("›", color = KeylineColors.Accent, fontSize = 20.sp, modifier = Modifier.clearAndSetSemantics {})
            }
        pendingOrder?.let { o ->
            PlCard("kl-pl-order", KeylineColors.Amber) {
                Text(if (o.done) PhoneLinkCopy.ORDER_DONE_TITLE else PhoneLinkCopy.ORDER_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                if (o.pretty.isNotBlank()) Small(o.pretty, "kl-pl-order-number")
                Secondary(if (o.done) PhoneLinkCopy.ORDER_FINISH else PhoneLinkCopy.ORDER_CONTINUE, "kl-pl-order-go", onClick = o.onContinue)
            }
        }
        // Get a number: one unnumbered section for new, ported and shared lines.
        SetupSection(PhoneLinkCopy.STEP1_TITLE, (if (hasActiveLines || LocalExtraLinePrice.current) GetNumberCosts.jmpMonthly(true) else GetNumberCosts.jmpMonthly(false)) + ", paid to JMP.", "kl-pl-step1") {
            if (!hasActiveLines) {
                SetupOption(PhoneLinkCopy.SETUP_NEW_NUMBER, null, "kl-pl-go-jmp", primary = true, onClick = onGetNumber)
            } else {
                SetupOption(PhoneLinkCopy.SETUP_NEW_NUMBER, null, "kl-pl-add-number", primary = true, onClick = onAddNumber ?: onGetNumber)
            }
            SetupOption(PhoneLinkCopy.SETUP_BRING_NUMBER, PhoneLinkCopy.SETUP_BRING_NUMBER_SUB, "kl-pl-move", onClick = onMoveNumber)
        // 2.2.31: Join a teammate's shared Phone Link line (business / team line).
        // HOSS B1: an invite (pasted or from a keyline://share-line link) is only pre-filled. Joining always needs an
        // explicit confirmation that shows the JID, XMPP server and number/label, plus extra confirmations for an
        // unknown server or for replacing a saved line with the same JID. HOSS S2: the password-bearing code is held
        // in plain remember, never rememberSaveable (which would write it into Activity saved state).
        if (active != null && onJoinSharedLine != null) {
            var showJoin by remember(initialShareCode) { mutableStateOf(initialShareCode.isNotBlank()) }
            var shareInput by remember(initialShareCode) { mutableStateOf(initialShareCode) }
            var shareErr by remember { mutableStateOf<String?>(null) }
            var shareOk by remember { mutableStateOf<String?>(null) }
            var review by remember(initialShareCode) { mutableStateOf<pc.android.phonelink.jmp.SharedLineInvite?>(null) }
            var foreignOk by remember { mutableStateOf(false) }
            var replaceOk by remember { mutableStateOf(false) }
            fun closeJoin() {
                showJoin = false
                shareInput = ""
                review = null
                shareErr = null
                foreignOk = false
                replaceOk = false
                onShareLineDismissed()
            }
            DisposableEffect(Unit) { onDispose { onShareLineDismissed() } }
            SetupOption(
                title = PhoneLinkCopy.JOIN_SHARED_LINE,
                subtitle = PhoneLinkCopy.JOIN_SHARED_HINT,
                tag = "kl-pl-join-shared-toggle",
                subtitleTag = "kl-pl-join-shared-hint",
                onClick = { if (showJoin) closeJoin() else { showJoin = true; shareOk = null } },
            )
            if (showJoin) {
                Column(Modifier.fillMaxWidth().testTag("kl-pl-join-shared-card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pending = review
                    if (pending == null) {
                        OutlinedTextField(
                            value = shareInput,
                            onValueChange = { shareInput = it; shareErr = null; shareOk = null },
                            label = { Text(PhoneLinkCopy.JOIN_SHARED_LABEL) },
                            singleLine = false,
                            maxLines = 4,
                            isError = shareErr != null,
                            supportingText = shareErr?.let { e -> { Text(e, modifier = Modifier.testTag("kl-pl-join-shared-error")) } },
                            modifier = Modifier.fillMaxWidth().testTag("kl-pl-join-shared-input"),
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = KeylineColors.Accent,
                                unfocusedBorderColor = KeylineColors.Outline,
                                focusedLabelColor = KeylineColors.Accent,
                                unfocusedLabelColor = KeylineColors.Muted,
                                focusedTextColor = KeylineColors.Text,
                                unfocusedTextColor = KeylineColors.Text,
                                cursorColor = KeylineColors.Accent,
                                errorSupportingTextColor = KeylineColors.Red,
                            ),
                        )
                        shareOk?.let { Text(it, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-join-shared-ok")) }
                        Primary(PhoneLinkCopy.JOIN_SHARED_BUTTON, "kl-pl-join-shared-go") {
                            val invite = pc.android.phonelink.jmp.JmpSharedLine.decode(shareInput)
                            if (invite == null) {
                                shareErr = PhoneLinkCopy.JOIN_SHARED_BAD
                            } else {
                                // Decode and show the review step only. Never join here.
                                review = invite
                                foreignOk = false
                                replaceOk = false
                                shareErr = null
                                shareOk = null
                            }
                        }
                        TextButton({ closeJoin() }, Modifier.testTag("kl-pl-join-shared-close")) {
                            Text(PhoneLinkCopy.JOIN_SHARED_CANCEL, color = KeylineColors.Muted, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        val domain = pc.android.phonelink.jmp.JmpSharedLineJoin.domainOf(pending.bareJid)
                        val known = pc.android.phonelink.jmp.JmpSharedLineJoin.isKnownDomain(pending.bareJid)
                        val exists = savedLineJids.any { it.equals(pending.bareJid, ignoreCase = true) }
                        Column(Modifier.fillMaxWidth().testTag("kl-pl-join-shared-review"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(PhoneLinkCopy.JOIN_SHARED_REVIEW_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            // 2.2.33 HOSS P0-4: no raw account ID or server on the review; an unknown server keeps its warning below.
                            if (pending.number.isNotBlank()) Text(PhoneLinkCopy.JOIN_SHARED_REVIEW_NUMBER + ": " + pc.android.phonelink.jmp.JmpAddress.pretty(pending.number), color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-pl-join-shared-review-number"))
                            if (pending.label.isNotBlank()) Text(PhoneLinkCopy.JOIN_SHARED_REVIEW_LABEL + ": " + pending.label, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-pl-join-shared-review-label"))
                            if (!known) {
                                Text(PhoneLinkCopy.joinSharedForeign(domain), color = KeylineColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-join-shared-foreign-warn"))
                                Row(Modifier.fillMaxWidth().clickable { foreignOk = !foreignOk }.testTag("kl-pl-join-shared-foreign-check"), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = foreignOk, onCheckedChange = { foreignOk = it }, colors = CheckboxDefaults.colors(checkedColor = KeylineColors.Accent))
                                    Text(PhoneLinkCopy.joinSharedForeignCheck(domain), color = KeylineColors.Text, fontSize = 13.sp)
                                }
                            }
                            if (exists) {
                                Text(PhoneLinkCopy.joinSharedReplace(pending.bareJid), color = KeylineColors.Red, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-join-shared-replace-warn"))
                                Row(Modifier.fillMaxWidth().clickable { replaceOk = !replaceOk }.testTag("kl-pl-join-shared-replace-check"), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = replaceOk, onCheckedChange = { replaceOk = it }, colors = CheckboxDefaults.colors(checkedColor = KeylineColors.Accent))
                                    Text(PhoneLinkCopy.JOIN_SHARED_REPLACE, color = KeylineColors.Text, fontSize = 13.sp)
                                }
                            }
                            val allowed = pc.android.phonelink.jmp.JmpSharedLineJoin.canJoin(pending, exists, confirmed = true, foreignConfirmed = foreignOk, replaceConfirmed = replaceOk)
                            val joinScope = rememberCoroutineScope()
                        var joinBusy by remember { mutableStateOf(false) }
                        Primary(if (exists) PhoneLinkCopy.JOIN_SHARED_REPLACE else PhoneLinkCopy.JOIN_SHARED_CONFIRM, "kl-pl-join-shared-confirm", enabled = allowed && !joinBusy) {
                                if (allowed && !joinBusy) {
                                    joinBusy = true
                                    val wasReplace = exists
                                    joinScope.launch {
                                    // A replace checks the code's sign-in first (off the main thread), so this can take a moment.
                                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { onJoinSharedLine(pending, exists && replaceOk) }
                                    joinBusy = false
                                    val lastRes = if (wasReplace && !ok) pc.android.phonelink.jmp.JmpRuntime.lastReplaceResult else null
                                    shareOk = when {
                                        ok -> PhoneLinkCopy.JOIN_SHARED_ADDED
                                        lastRes == pc.android.phonelink.jmp.JmpRuntime.ReplaceResult.SAME -> PhoneLinkCopy.JOIN_SHARED_SAME
                                        lastRes == pc.android.phonelink.jmp.JmpRuntime.ReplaceResult.NOT_CHECKED -> PhoneLinkCopy.JOIN_SHARED_NOT_CHECKED
                                        wasReplace -> PhoneLinkCopy.JOIN_SHARED_NOT_REPLACED
                                        else -> PhoneLinkCopy.JOIN_SHARED_EXISTS
                                    }
                                    shareInput = ""
                                    review = null
                                    foreignOk = false
                                    replaceOk = false
                                    onShareLineDismissed()
                                    }
                                }
                            }
                            if (joinBusy) Text(PhoneLinkCopy.JOIN_SHARED_CHECKING, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-pl-join-shared-checking"))
                            TextButton({
                                review = null
                                foreignOk = false
                                replaceOk = false
                                shareInput = ""
                                onShareLineDismissed()
                            }, Modifier.testTag("kl-pl-join-shared-cancel"), enabled = !joinBusy) {
                                Text(PhoneLinkCopy.JOIN_SHARED_CANCEL, color = KeylineColors.Muted, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        }
        if (hasActiveLines && active != null) {
            // Existing phone numbers.
            PlCard("kl-pl-lines", KeylineColors.Accent) {
                Text(PhoneLinkCopy.ACTIVE_NUMBERS, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                // 2.2.33 HOSS P1-6: tap hint removed (the row already shows it).
                shownLines.forEach { line ->
                    val dotColor = when (line.status) {
                        pc.android.phonelink.jmp.JmpClient.Status.ONLINE -> KeylineColors.Accent
                        pc.android.phonelink.jmp.JmpClient.Status.BAD_LOGIN, pc.android.phonelink.jmp.JmpClient.Status.LOCKED -> KeylineColors.Red
                        else -> KeylineColors.Amber
                    }
                    // 2.2.38: number + unread + menu on the first row, the "Texts & calls" pill under it, so nothing wraps on a narrow screen.
                    // 2.2.55: hold your own number to copy or share it. A tap still opens Texts & calls.
                    HoldNumberBox(
                        number = if (line.hasPhoneNumber) line.title else "",
                        tag = "line-" + line.id,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.SurfaceHigh),
                        clickableTag = "kl-pl-line-${line.id}",
                        onTap = line.onOpen,
                    ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                        Column(Modifier.weight(1f)) {
                            Text(line.title, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            // 2.2.32: the Jabber ID is not shown on the line card (it stays in line settings).
                            if (line.subtitle.isNotBlank() && !line.subtitle.contains('@')) {
                                Text(line.subtitle, color = KeylineColors.Muted, fontSize = 12.sp)
                            }
                        }
                        if (line.unread > 0) {
                            Text(
                                "${line.unread}",
                                color = KeylineColors.AccentInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(KeylineColors.Accent)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .testTag("kl-pl-line-unread-${line.id}"),
                            )
                        }
                        line.onSettings?.let { go ->
                            // 2.2.33 HOSS P2-1: 48 dp touch target with a content description.
                            Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = go).testTag("kl-pl-line-settings-" + line.id), contentAlignment = Alignment.Center) {
                                Text("⋯", color = KeylineColors.Muted, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.semantics { contentDescription = PhoneLinkCopy.LINE_SETTINGS })
                            }
                        }
                    }
                    Text(
                        PhoneLinkCopy.TEXTS_AND_CALLS,
                        color = KeylineColors.AccentInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier
                            .padding(start = 18.dp)
                            .clip(RoundedCornerShape(50))
                            .background(KeylineColors.Accent)
                            .clickable(onClick = line.onOpen)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("kl-pl-line-texts-" + line.id),
                    )
                    }
                    }
                }
                Text(PhoneLinkCopy.activeUntil(active.license.endDate), color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-active"))
            }
        }
        if (!(hasActiveLines && active != null)) {
            SetupSection(PhoneLinkCopy.STEP2_TITLE, PhoneLinkCopy.STEP2_SUB, "kl-pl-step2", done = active != null) {
                PhoneLinkCopy.CONNECT_BENEFITS.forEachIndexed { i, b -> Bullet(b, "kl-pl-benefit-$i") }
                Spacer(Modifier.height(4.dp))
                if (active != null) Text(PhoneLinkCopy.activeUntil(active.license.endDate), color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-active"))
                else Secondary(PhoneLinkCopy.GET_PHONE_LINK, "kl-pl-get", onClick = onGetPhoneLink)
            }
        }
        // 2.2.23: Signed-in JMP users see their account card; otherwise a small muted sign-in link.
        // 2.2.32: a signed-in account with no phone number is not shown as a Jabber card; setup stays clean.
        val pendingAccount = active != null && !hasActiveLines && jmp != null && jmp.signedInAs != null &&
            jmp.status != pc.android.phonelink.jmp.JmpClient.Status.SIGNED_OUT
        if (pendingAccount && jmp != null) {
            // 2.2.32 HOSS B2: ask before removing the saved sign-in.
            var confirmSignOut by remember { mutableStateOf(false) }
            TextButton({ confirmSignOut = true }, Modifier.testTag("kl-pl-pending-signout")) {
                Text(PhoneLinkCopy.REMOVE_PENDING, color = KeylineColors.Muted, fontSize = 13.sp)
            }
            if (confirmSignOut) AlertDialog(
                onDismissRequest = { confirmSignOut = false },
                containerColor = KeylineColors.Surface, titleContentColor = KeylineColors.Text, textContentColor = KeylineColors.Text,
                modifier = Modifier.testTag("kl-pl-pending-signout-confirm"),
                text = { Text(PhoneLinkCopy.SIGN_OUT_PENDING_ASK) },
                confirmButton = {
                    TextButton({ confirmSignOut = false; jmp.onSignOut() }, Modifier.testTag("kl-pl-pending-signout-yes")) {
                        Text(PhoneLinkCopy.SIGN_OUT, color = KeylineColors.Red, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton({ confirmSignOut = false }, Modifier.testTag("kl-pl-pending-signout-no")) {
                        Text(PhoneLinkCopy.CANCEL, color = KeylineColors.Muted)
                    }
                },
            )
        }
        val jmpSignedIn = false && active != null && lines.isEmpty() && jmp != null && jmp.signedInAs != null &&
            jmp.status != pc.android.phonelink.jmp.JmpClient.Status.SIGNED_OUT &&
            jmp.status != pc.android.phonelink.jmp.JmpClient.Status.BAD_LOGIN
        if (jmpSignedIn && jmp != null) {
            PlCard("kl-jmp-account", if (jmp.status == pc.android.phonelink.jmp.JmpClient.Status.ONLINE) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f)) {
                JmpConnectCard(jmp.status, jmp.signedInAs, jmp.onSignIn, jmp.onTexts, jmp.onMenu, jmp.onSignOut)
            }
        } else {
            var showSignIn by rememberSaveable { mutableStateOf(jmp?.status == pc.android.phonelink.jmp.JmpClient.Status.BAD_LOGIN) }
            Text(
                PhoneLinkCopy.ALREADY_HAVE_JMP,
                color = KeylineColors.Muted,
                fontSize = 13.sp,
                modifier = Modifier.clickable { showSignIn = !showSignIn }.heightIn(min = 48.dp).wrapContentHeight().padding(vertical = 4.dp).testTag("kl-jmp-signin-toggle"),
            )
            if (showSignIn) {
                PlCard("kl-jmp-signin-card", KeylineColors.Outline.copy(alpha = 0.6f)) {
                    when {
                        jmp == null -> Text(PhoneLinkCopy.NEW_COMING_SOON, color = KeylineColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-step3-soon"))
                        active == null -> Small(PhoneLinkCopy.ST_LOCKED, "kl-jmp-locked")
                        else -> JmpConnectCard(jmp.status, jmp.signedInAs, jmp.onSignIn, jmp.onTexts, jmp.onMenu, jmp.onSignOut)
                    }
                }
            }
        }
        // 2.2.24: compact 1-line 911 notice, expandable muted Details for legal fine print, toned-down JMP links.
        No911Notice()
        var footerOpen by rememberSaveable { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(if (footerOpen) PhoneLinkCopy.DETAILS + " ▴" else PhoneLinkCopy.DETAILS + " ▾", color = KeylineColors.Muted, fontSize = 12.sp,
                modifier = Modifier.clickable { footerOpen = !footerOpen }.testTag("kl-pl-footer-details-toggle"))
            Text(PhoneLinkCopy.JMP_TERMS_LINK, color = KeylineColors.Muted, fontSize = 12.sp,
                modifier = Modifier.clickable { opener.open(PhoneLinkCopy.JMP_URL) }.testTag("kl-jmp-terms"))
            Text(PhoneLinkCopy.JMP_PRIVACY_LINK, color = KeylineColors.Muted, fontSize = 12.sp,
                modifier = Modifier.clickable { opener.open(PhoneLinkCopy.JMP_PRIVACY_URL) }.testTag("kl-jmp-privacy"))
        }
        if (footerOpen) Small(PhoneLinkCopy.SETUP_FINE_PRINT, "kl-pl-fine-print")
    }
}

@Composable
private fun SetupSection(title: String, sub: String, tag: String, done: Boolean = false, extra: @Composable ColumnScope.() -> Unit) =
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
            .border(1.dp, if (done) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .padding(16.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Small(sub)
        }
        extra()
    }

@Composable
private fun SetupOption(title: String, subtitle: String?, tag: String, primary: Boolean = false, subtitleTag: String? = null, onClick: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(tag)
    val padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    val content: @Composable RowScope.() -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = if (primary) KeylineColors.AccentInk else KeylineColors.Text, textAlign = androidx.compose.ui.text.style.TextAlign.Start)
                if (subtitle != null) Text(subtitle, fontSize = 13.sp, lineHeight = 16.sp,
                    color = if (primary) KeylineColors.AccentInk else KeylineColors.Muted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                    modifier = if (subtitleTag != null) Modifier.testTag(subtitleTag) else Modifier)
            }
            Text("›", color = if (primary) KeylineColors.AccentInk else KeylineColors.Muted, fontSize = 20.sp, modifier = Modifier.clearAndSetSemantics {})
        }
    }
    if (primary) Button(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp), contentPadding = padding,
        colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk), content = content)
    else OutlinedButton(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp), contentPadding = padding,
        border = androidx.compose.foundation.BorderStroke(1.dp, KeylineColors.Outline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text), content = content)
}

/** Move my number: the guide. The port-in form itself is JMP's lnp command (JmpCommandScreen); its answers go only to JMP. */
@Composable
fun MoveNumberScreen(onBack: () -> Unit, initialFrom: MoveFrom = MoveFrom.DEFAULT, opener: LinkOpener = rememberBrowser(),
    /** Opens JMP's lnp form in KeyLine (built-in JMP). null = guide only; false-y [canStartMove] shows "sign in first". */
    onStartMove: (() -> Unit)? = null, canStartMove: Boolean = false,
    /** 2.2.22: "Sign up with JMP" step opens KeyLine's own Get a number flow (never jmp.chat in the browser). */
    onGetNumber: (() -> Unit)? = null,
    /** 2.2.33 HOSS P0-5.1: true while the line is still signing in; false + can't start = not connected. */
    moveConnecting: Boolean = false,
    onRetryConnect: (() -> Unit)? = null,
    pickedNumber: String? = null) {
    var fromName by rememberSaveable { mutableStateOf(initialFrom.name) }
    val from = MoveFrom.valueOf(fromName)
    // 2.2.38: "Start the move" first shows the two choices. Nothing goes to JMP until a choice is made and JMP's form is sent.
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (choosing && onStartMove != null) { MoveChoiceScreen(onBack = { choosing = false }, onReplace = onStartMove); return }
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-move-screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Header(PhoneLinkCopy.MOVE_TITLE, "kl-pl-move", onBack)
        No911Notice()
        if (!pickedNumber.isNullOrBlank()) Text("Selected: " + pickedNumber, color = KeylineColors.Accent, fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-move-selected"))
        Body(PhoneLinkCopy.MOVE_INTRO)
        Text(PhoneLinkCopy.MOVE_WHERE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        MoveFromChips(from) { fromName = it.name }
        MoveNumberGuide.steps(from).forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().testTag("kl-pl-move-step${i + 1}")) {
                Text("${i + 1}", color = KeylineColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Body(s)
                    if (i == 0) { Body(PhoneLinkCopy.MOVE_AFTER, "kl-pl-move-after"); Body(PhoneLinkCopy.MOVE_REPLACES, "kl-pl-move-replaces") }
                    // 2.2.33 HOSS P0-3: no external help links; the steps are inline.
                    if (i == 2 && onGetNumber != null) Secondary(PhoneLinkCopy.GET_NUMBER, "kl-pl-move-go-jmp", onClick = onGetNumber)
                    if (i == 3 && onStartMove != null) {
                        if (canStartMove) Primary(PhoneLinkCopy.MOVE_START, "kl-pl-move-start", onClick = { choosing = true })
                        else if (moveConnecting) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = KeylineColors.Accent, strokeWidth = 2.dp)
                            Text(PhoneLinkCopy.CONNECTING_SHORT, color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pl-move-connecting"))
                        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // 2.2.33 HOSS P0-5.1: no stale "step 3" text.
                            Small(PhoneLinkCopy.PORT_NEEDS_LINE, "kl-pl-move-needs-line")
                            if (onGetNumber != null) Primary(PhoneLinkCopy.GET_NUMBER, "kl-pl-move-get-number", onClick = onGetNumber)
                            if (onRetryConnect != null) Secondary(PhoneLinkCopy.GN_TRY_AGAIN, "kl-pl-move-retry", onClick = onRetryConnect)
                        }
                    }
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

/**
 * 2.2.38: Move a number here, step before JMP's form. Replace this number is the working path (JMP's lnp command, which moves the
 * number onto the account that sends it, replacing that account's current number). Keep both is NOT built: JMP's code allows a
 * port-in from any account, but nothing in it (or in KeyLine) proves a number can be moved onto a second line, and KeyLine cannot
 * create the second line's account itself yet. It is shown as coming soon and cannot be tapped.
 */
@Composable
fun MoveChoiceScreen(onBack: () -> Unit, onReplace: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-pl-move-choice"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Header(PhoneLinkCopy.PORT_IN, "kl-pl-move-choice", onBack)
        PlCard("kl-pl-move-keep-both", KeylineColors.Outline.copy(alpha = 0.6f)) {
            Text(PhoneLinkCopy.MOVE_KEEP_BOTH, color = KeylineColors.Muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Small(PhoneLinkCopy.MOVE_KEEP_BOTH_SUB, "kl-pl-move-keep-both-sub")
            Small(PhoneLinkCopy.NEW_COMING_SOON, "kl-pl-move-keep-both-soon")
        }
        PlCard("kl-pl-move-replace", KeylineColors.Accent.copy(alpha = 0.6f)) {
            Text(PhoneLinkCopy.MOVE_REPLACE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Small(PhoneLinkCopy.MOVE_REPLACE_SUB, "kl-pl-move-replace-sub")
            Primary(PhoneLinkCopy.MOVE_REPLACE, "kl-pl-move-replace-go", onClick = onReplace)
        }
        Small(PhoneLinkCopy.MOVE_FACT_BOTH_WORK, "kl-pl-move-fact-both")
        Small(PhoneLinkCopy.MOVE_FACT_SWITCH, "kl-pl-move-fact-switch")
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
internal fun PlanOption(p: PhoneLinkLicense.Plan, selected: PhoneLinkLicense.Plan, title: String, sub: String, badge: String?, tag: String, onPick: (PhoneLinkLicense.Plan) -> Unit) =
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
    costRowsFor(LocalExtraLinePrice.current).forEachIndexed { i, (label, value) ->
        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(KeylineColors.Outline))
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("kl-pl-cost-$i"), verticalAlignment = Alignment.Top) {
            Text(label, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.weight(0.42f))
            Spacer(Modifier.width(8.dp))
            Text(value, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.58f))
        }
    }
}


private fun costRowsFor(extraLine: Boolean): List<Pair<String, String>> = PhoneLinkCopy.COST_ROWS.map { (label, value) ->
    if (!extraLine) label to value else when (label) {
        "JMP number" -> label to GetNumberCosts.jmpMonthly(true) + ", paid to JMP"
        "Total with JMP" -> label to PhoneLinkCopy.money(PhoneLinkCopy.MONTH_CENTS + GetNumberCosts.jmpMonthlyCents(true)) + "/mo"
        else -> label to value
    }
}

/** Step 3 wiring for the built-in JMP connection. */
class JmpStepUi(
    val status: pc.android.phonelink.jmp.JmpClient.Status, val signedInAs: String?,
    val onSignIn: (String, String) -> Unit, val onTexts: () -> Unit, val onMenu: () -> Unit, val onSignOut: () -> Unit,
    /** 2.2.16 in-app sign-up. null = sign-in only (2.2.15 behaviour). */
    val onboard: JmpOnboardUi? = null,
)

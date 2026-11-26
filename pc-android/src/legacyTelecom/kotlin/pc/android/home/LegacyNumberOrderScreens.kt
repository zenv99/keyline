package pc.android.home

/** Withdrawn Keyline-priced plan picker and checkout UI. Test/legacy source set only; not in the customer APK. See docs/internal/legacy-plans.md. */

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.KeylineFeatures
import pc.pstn.*
import java.io.File

import pc.pstn.NumberPayMethod
import pc.pstn.NumberPricing
import pc.pstn.NumberCheckout
import pc.pstn.TierPrice
const val ORDER_PENDING_EXPLAINER = "Your number isn't active yet, so it can't make or take calls or texts. Activation needs Keyline's phone-network partner, which is still being set up. We'll ask for payment when your number is ready. Nothing has been charged."

/**
 * Review + place an order for a number in one country and area/city code. The headline is the LOWEST (Standard) price; higher
 * tiers are optional and selectable. Prices and tiers come from [NumberPriceTable]. Crypto is offered on every tier as the
 * recommended way to pay; card via Stripe stays available.
 */
@Composable
fun NumberOrderScreen(co: CountryCoverage, city: CityCode, exampleNumber: String?, onPlace: (String, String) -> Unit, onBack: () -> Unit) {
    val tiers = remember(co.iso) { NumberPricing.tiers(co) }
    var selected by rememberSaveable(co.iso) { mutableStateOf(tiers.firstOrNull()?.tier?.id ?: "standard") }
    var pay by rememberSaveable(co.iso) { mutableStateOf(NumberPayMethod.CRYPTO.id) }
    val chosen = tiers.firstOrNull { it.tier.id == selected }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-number-order"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-order-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Your number order", color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        NotPrivateBanner()
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp)).padding(18.dp)) {
            if (tiers.isNotEmpty()) {
                Text(NumberPricing.monthlyLabel(tiers.first().monthlyCents), color = KeylineColors.Accent, fontSize = 40.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-order-price"))
                Text("${co.name} number · $0 setup", color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            } else {
                Text("Not sold in the app", color = KeylineColors.Red, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-order-price"))
            }
            Spacer(Modifier.height(10.dp))
            Text((co.dial + " " + city.code).trim() + " · " + city.city, color = KeylineColors.Text, fontFamily = FontFamily.Monospace, fontSize = 16.sp, modifier = Modifier.testTag("kl-order-area"))
            exampleNumber?.let { Text("You picked $it. The list shows example numbers; your real number in this area code is assigned at activation.",
                color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp).testTag("kl-order-example")) }
        }
        if (tiers.size > 1) {
            Text("Choose a plan", color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            tiers.forEach { tp -> TierCard(tp, tp.tier.id == selected) { selected = tp.tier.id } }
        } else {
            chosen?.tier?.perks?.forEach { Text("· $it", color = KeylineColors.Muted, fontSize = 13.sp) }
        }
        chosen?.let { CheckoutSummaryCard(it, NumberPayMethod.fromId(pay)) }
        PayMethodPicker(NumberPayMethod.fromId(pay)) { pay = it.id }
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(NumberPricing.activationRequirement(co), color = KeylineColors.Text, fontSize = 13.sp)
            NumberPricing.countryNote(co)?.let { Text(it, color = KeylineColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp).testTag("kl-order-country-note")) }
            Text(NumberPricing.SURCHARGE_LINE, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            if (NumberPricing.itemizesE911(co)) Text(NumberPricing.E911_LINE, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp).testTag("kl-order-e911"))
            Text(NumberPricing.MINUTES_LINE, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
        val checkoutReady = NumberCheckout.isReady(co.iso, selected, pay)
        Text(if (checkoutReady) "Next you'll pay on our secure checkout page. Your number is activated after payment."
             else "Placing the order saves it on this phone. Nothing is charged now: we'll ask for payment when your number is ready to activate.",
            color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-order-howpay"))
        Button({ onPlace(selected, pay) }, enabled = chosen != null, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-order-place"), shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) {
            val what = chosen?.let { " · ${it.tier.name} ${NumberPricing.monthlyLabel(it.monthlyCents)}" } ?: ""
            Text((if (checkoutReady) "Continue to checkout" else "Place order") + what, fontWeight = FontWeight.Bold)
        }
        Text("Optional paid add-on · Not private. Keyline-to-Keyline calls never need a number.", color = KeylineColors.Dim, fontSize = 12.sp)
    }
}

@Composable
fun CheckoutSummaryCard(tp: TierPrice, pay: NumberPayMethod) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(18.dp)).padding(16.dp).testTag("kl-checkout-summary")) {
        Text("Checkout summary", color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text("${tp.tier.name}  ${NumberPricing.monthlyLabel(tp.monthlyCents)}", color = KeylineColors.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        Text(NumberPricing.summaryLine(tp), color = KeylineColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp).testTag("kl-checkout-perks"))
        tp.tier.extras.forEach { Text("· $it", color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp)) }
        val payLine = if (pay == NumberPayMethod.CRYPTO) "Crypto · ${NumberPayMethod.RECOMMENDED_BADGE}" else pay.label
        Text(payLine, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp).testTag("kl-checkout-pay"))
    }
}

@Composable
fun PayMethodPicker(selected: NumberPayMethod, onSelect: (NumberPayMethod) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("How you'll pay", color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        PayMethodCard(NumberPayMethod.CRYPTO, NumberPayMethod.CRYPTO_LINE, recommended = true, selected = selected == NumberPayMethod.CRYPTO, tag = "kl-pay-crypto") { onSelect(NumberPayMethod.CRYPTO) }
        PayMethodCard(NumberPayMethod.CARD, NumberPayMethod.CARD_LINE, recommended = false, selected = selected == NumberPayMethod.CARD, tag = "kl-pay-card") { onSelect(NumberPayMethod.CARD) }
    }
}

@Composable
private fun PayMethodCard(method: NumberPayMethod, line: String, recommended: Boolean, selected: Boolean, tag: String, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(KeylineColors.Surface)
        .border(if (selected) 2.dp else 1.dp, if (selected) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f), shape)
        .selectable(selected, onClick = onSelect, role = androidx.compose.ui.semantics.Role.RadioButton)
        .padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, null, colors = RadioButtonDefaults.colors(selectedColor = KeylineColors.Accent, unselectedColor = KeylineColors.Muted))
            Spacer(Modifier.width(8.dp))
            Text(method.label, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (recommended) Text(NumberPayMethod.RECOMMENDED_BADGE, color = KeylineColors.AccentInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).background(KeylineColors.Accent).padding(horizontal = 8.dp, vertical = 4.dp).testTag("kl-pay-recommended"))
        }
        Text(line, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 40.dp, top = 1.dp))
    }
}

@Composable
private fun TierCard(tp: TierPrice, selected: Boolean, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(KeylineColors.Surface)
        .border(if (selected) 2.dp else 1.dp, if (selected) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f), shape)
        .selectable(selected, onClick = onSelect, role = androidx.compose.ui.semantics.Role.RadioButton)
        .padding(16.dp).testTag("kl-tier-${tp.tier.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, null, colors = RadioButtonDefaults.colors(selectedColor = KeylineColors.Accent, unselectedColor = KeylineColors.Muted))
            Spacer(Modifier.width(8.dp))
            Text(tp.tier.name, color = KeylineColors.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(NumberPricing.monthlyLabel(tp.monthlyCents), color = if (selected) KeylineColors.Accent else KeylineColors.Text, fontSize = 17.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-tier-price-${tp.tier.id}"))
        }
        Text(tp.tier.usagePerk, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 40.dp, top = 4.dp).testTag("kl-tier-perks-${tp.tier.id}"))
        tp.tier.extras.forEach { Text("· $it", color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 40.dp, top = 2.dp)) }
    }
}

/** Shown right after an order is placed. Never claims the number is active. */
@Composable
fun NumberOrderPlacedScreen(order: NumberOrder, onDone: () -> Unit, onAddAnother: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-order-placed"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Default.CheckCircle, null, tint = KeylineColors.Accent, modifier = Modifier.size(48.dp))
        Text(order.status.title, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-order-status"))
        Text("Order", color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(order.id, color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("kl-order-id"))
        Text("${order.countryName} · ${order.displayArea} · ${order.tierName} ${NumberPricing.monthlyLabel(order.monthlyCents)}", color = KeylineColors.Muted, fontSize = 14.sp)
        Text(order.perkSummary, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-placed-perks"))
        val payLine = if (order.pay == NumberPayMethod.CRYPTO) "Crypto · ${NumberPayMethod.RECOMMENDED_BADGE}" else order.pay.label
        Text(payLine, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-placed-pay"))
        Text(ORDER_PENDING_EXPLAINER, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-order-explainer"))
        Button(onDone, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-order-done"), shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) { Text("Done", fontWeight = FontWeight.Bold) }
        onAddAnother?.let {
            OutlinedButton(it, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-order-add-another"), shape = CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text)) { Text("+ Add number", fontWeight = FontWeight.SemiBold) }
        }
    }
}

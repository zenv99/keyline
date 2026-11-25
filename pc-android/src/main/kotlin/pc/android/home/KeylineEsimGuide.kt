package pc.android.home

import android.content.Context
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.net.AffiliateLinks
import pc.android.net.AffiliatePartner

/**
 * Shown after the user says they bought from a partner (and from "Need help installing?"
 * on a saved partner number). GrapheneOS eSIM support is step 1 (off by default).
 * Path: https://grapheneos.org/usage#esim-support
 *
 * Default delivery method is researched per partner (Maya: emailed QR; Airalo and Saily:
 * in-app install button first). QR codes must be scanned from another device's screen.
 */
enum class EsimDelivery { INSTALL_BUTTON, QR_CODE, ACTIVATION_CODE }

object EsimInstallGuide {
    const val TITLE = "Install your eSIM"
    const val GRAPHENE_PATH = "Settings > Network & internet > eSIM support"
    const val GRAPHENE_SOURCE = "https://grapheneos.org/usage#esim-support"
    const val QR_STEP =
        "Open the QR code on another device — a computer or a second phone — and scan it from this phone's eSIM settings. You can't scan a code shown on this same screen. Or choose Activation code and paste it instead."
    /** [android.telephony.euicc.EuiccManager.ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS] */
    const val ACTION_MANAGE_EMBEDDED = "android.telephony.euicc.action.MANAGE_EMBEDDED_SUBSCRIPTIONS"

    /** Only Saily sells a phone number for calls and SMS. Maya and Airalo are data-only eSIMs. */
    fun sellsPhoneNumber(partnerId: String?): Boolean = partnerId.equals("saily", ignoreCase = true)

    fun defaultMethod(partnerId: String?): EsimDelivery = when (partnerId?.lowercase()) {
        "maya" -> EsimDelivery.QR_CODE
        else -> EsimDelivery.INSTALL_BUTTON // Airalo, Saily, unknown
    }

    fun helpUrl(partnerId: String?): String = when (partnerId?.lowercase()) {
        "maya" -> "https://help.maya.net/hc/en-us"
        "airalo" -> "https://www.airalo.com/help/"
        "saily" -> "https://support.saily.com/hc/en-us"
        else -> "https://saily.com/"
    }

    fun openEsimSettings(ctx: Context) {
        val first = Intent(ACTION_MANAGE_EMBEDDED).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tryFirst = first.resolveActivity(ctx.packageManager) != null
        runCatching { ctx.startActivity(if (tryFirst) first else fallback) }
            .recoverCatching { ctx.startActivity(fallback) }
    }

    fun openNetworkSettings(ctx: Context) {
        val i = Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }
    }

    fun openGrapheneGuide(ctx: Context) {
        AffiliateLinks.openInCustomTab(ctx, GRAPHENE_SOURCE)
    }

    fun openPartnerSupport(ctx: Context, partnerId: String?) {
        AffiliateLinks.openInCustomTab(ctx, helpUrl(partnerId))
    }
}

@Composable
fun DidYouBuyScreen(partner: AffiliatePartner?, onYes: () -> Unit, onNotYet: () -> Unit, onBack: () -> Unit) {
    val name = partner?.name ?: "the partner"
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState())
            .padding(16.dp).testTag("kl-did-you-buy"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-did-you-buy-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Did you buy?", color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text("Did you buy from $name?", color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-did-you-buy-question"))
        Button(
            onYes,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-did-you-buy-yes"),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
        ) { Text("Yes, set it up", fontWeight = FontWeight.Bold) }
        OutlinedButton(
            onNotYet,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-did-you-buy-no"),
            shape = CircleShape,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text),
        ) { Text("Not yet") }
    }
}

@Composable
fun InstallEsimGuideScreen(
    partner: AffiliatePartner?,
    onContinue: () -> Unit,
    onBack: () -> Unit,
    initialMethod: EsimDelivery? = null,
) {
    val ctx = LocalContext.current
    val partnerId = partner?.id
    val partnerName = partner?.name ?: "the partner"
    var method by rememberSaveable { mutableStateOf((initialMethod ?: EsimInstallGuide.defaultMethod(partnerId)).name) }
    val delivery = runCatching { EsimDelivery.valueOf(method) }.getOrDefault(EsimInstallGuide.defaultMethod(partnerId))
    val continueLabel = if (EsimInstallGuide.sellsPhoneNumber(partnerId)) "Continue" else "Done"

    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState())
            .padding(16.dp).testTag("kl-esim-guide"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-esim-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(EsimInstallGuide.TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }

        Text("Step 1", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("On GrapheneOS, turn on eSIM support first: ${EsimInstallGuide.GRAPHENE_PATH}. GrapheneOS leaves this off until you turn it on.", color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-esim-step1"))
        OpenSettingsButton("Open GrapheneOS eSIM settings", "kl-esim-open-network") { EsimInstallGuide.openNetworkSettings(ctx) }
        TextButton(
            { EsimInstallGuide.openGrapheneGuide(ctx) },
            modifier = Modifier.testTag("kl-esim-graphene-source"),
        ) { Text("GrapheneOS guide", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }

        Text("Step 2", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("How did $partnerName give you your eSIM?", color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-esim-method-heading"))
        MethodChoice("Install button", "In the partner's app or email", "kl-esim-method-install", delivery == EsimDelivery.INSTALL_BUTTON) { method = EsimDelivery.INSTALL_BUTTON.name }
        MethodChoice("QR code", "A code they emailed or showed on their site", "kl-esim-method-qr", delivery == EsimDelivery.QR_CODE) { method = EsimDelivery.QR_CODE.name }
        MethodChoice("Activation code", "A text code to paste", "kl-esim-method-code", delivery == EsimDelivery.ACTIVATION_CODE) { method = EsimDelivery.ACTIVATION_CODE.name }

        Text("Step 3", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        when (delivery) {
            EsimDelivery.INSTALL_BUTTON -> {
                Text("Open the partner's app or the email they sent you. Tap the install or set up eSIM button and follow their steps.", color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-esim-step2"))
            }
            EsimDelivery.QR_CODE -> {
                Text(EsimInstallGuide.QR_STEP, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-esim-step2"))
                OpenSettingsButton("Open eSIM settings", "kl-esim-open-settings") { EsimInstallGuide.openEsimSettings(ctx) }
            }
            EsimDelivery.ACTIVATION_CODE -> {
                Text("On this phone, open the eSIM settings. Choose Use a code instead and paste your code. Don't try to scan a QR code from this same screen.", color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-esim-step2"))
                OpenSettingsButton("Open eSIM settings", "kl-esim-open-settings") { EsimInstallGuide.openEsimSettings(ctx) }
            }
        }

        Text("Step 4", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("Turn the new line on. For travel eSIMs, turn on data roaming for that line only.", color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-esim-step3"))

        Button(
            onContinue,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-esim-continue"),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
        ) { Text(continueLabel, fontWeight = FontWeight.Bold) }

        Text("If it doesn't work", color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-esim-if-not"))
        Text("You may need Wi-Fi to install an eSIM.", color = KeylineColors.Muted, fontSize = 14.sp)
        Text("Each code works once, so don't delete an installed eSIM.", color = KeylineColors.Muted, fontSize = 14.sp)
        Text("Check that this phone supports eSIM and is unlocked.", color = KeylineColors.Muted, fontSize = 14.sp)
        TextButton(
            { EsimInstallGuide.openPartnerSupport(ctx, partnerId) },
            modifier = Modifier.fillMaxWidth().testTag("kl-esim-support"),
        ) { Text("Contact $partnerName support", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun MethodChoice(title: String, hint: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
            .border(1.dp, if (selected) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = KeylineColors.Accent, unselectedColor = KeylineColors.Muted))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(hint, color = KeylineColors.Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun OpenSettingsButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick,
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag(tag),
        shape = CircleShape,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text),
    ) { Text(label, fontWeight = FontWeight.SemiBold) }
}

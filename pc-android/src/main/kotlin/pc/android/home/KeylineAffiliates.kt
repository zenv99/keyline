package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import pc.android.net.AffiliateCatalog
import pc.android.net.AffiliateLinks
import pc.android.net.AffiliatePartner

/** Legal-approved line for optional partner numbers and eSIMs (launch-plan-v2). */
const val PARTNER_NUMBERS_LINE =
    "Optional phone numbers and travel eSIMs are sold by partner providers, not by KeyLine. They are not anonymous or \"burnable.\" In many countries a SIM or eSIM is registered to your identity."

const val ADD_NUMBER_TITLE = "Add your new number"
const val ADD_NUMBER_BODY = "If you bought a number from this partner, enter or paste it here so it shows on your KeyLine list. KeyLine did not sell or provide the number."

/**
 * Partner cards that open the provider's site in a Keyline-colored Custom Tab.
 * After the user returns from the tab, [onReturnedFromPartner] is called so they can add the number to their list.
 * [initialAddPartnerId] shows the add-number step immediately (screenshots and tests).
 */
@Composable
fun GetANumberScreen(
    onBack: () -> Unit,
    onReturnedFromPartner: (AffiliatePartner) -> Unit,
    catalog: AffiliateCatalog? = null,
    openPartner: ((AffiliatePartner) -> Boolean)? = null,
    initialAddPartnerId: String? = null,
    enabled: Boolean = pc.android.KeylineFeatures.getANumber(),
) {
    // Keyline 2.0 (Legal): hidden while KeylineFeatures.GET_A_NUMBER is off; leaves at once if reached.
    if (!enabled) { LaunchedEffect(Unit) { onBack() }; return }
    val ctx = LocalContext.current
    val catalog = catalog ?: AffiliateLinks.catalog(ctx)
    val openPartner = openPartner ?: { p: AffiliatePartner -> AffiliateLinks.openInCustomTab(ctx, p.url) }
    var awaitingId by rememberSaveable { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, awaitingId) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val id = awaitingId
                if (id != null) {
                    awaitingId = null
                    catalog.partner(id)?.let(onReturnedFromPartner)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(initialAddPartnerId) {
        if (initialAddPartnerId != null) catalog.partner(initialAddPartnerId)?.let(onReturnedFromPartner)
    }
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState())
            .padding(16.dp).testTag("kl-get-number"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-get-number-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Get a number", color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text(PARTNER_NUMBERS_LINE, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-get-number-intro"))
        Text("You buy on the partner's site. The price is shown there.", color = KeylineColors.Text, fontSize = 14.sp)
        catalog.partners.forEach { p ->
            PartnerCard(p, catalog.priceLine, p.disclosure) {
                awaitingId = p.id
                if (!openPartner(p)) awaitingId = null
            }
        }
    }
}

@Composable
fun PartnerCard(partner: AffiliatePartner, priceLine: String, disclosure: String, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .padding(16.dp).testTag("kl-partner-${partner.id}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(partner.name, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-partner-name-${partner.id}"))
        Text(partner.company, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-partner-company-${partner.id}"))
        Text(partner.poweredBy, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-partner-powered-${partner.id}"))
        if (partner.id.equals("saily", ignoreCase = true)) {
            Text("Needs ID + selfie (done by Saily)", color = KeylineColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-partner-kyc-saily"))
        }
        Text(partner.description, color = KeylineColors.Text, fontSize = 14.sp)
        Text(priceLine, color = KeylineColors.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-partner-price-${partner.id}"))
        Button(
            onOpen,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(48.dp).testTag("kl-partner-open-${partner.id}"),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
        ) { Text("Open ${partner.name}", fontWeight = FontWeight.Bold) }
        if (disclosure.isNotBlank()) {
            Text(disclosure, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.testTag("kl-partner-disclosure-${partner.id}"))
        }
    }
}

/**
 * Shown after the user returns from a partner Custom Tab. They can enter or paste the number they bought
 * and give it a label. Nothing is charged here; Keyline only stores the number on this list.
 */
@Composable
fun AddYourNewNumberScreen(
    partner: AffiliatePartner,
    disclosure: String = AffiliateLinks.DISCLOSURE,
    onSave: (number: String, label: String) -> Unit,
    onSkip: () -> Unit,
    initialNumber: String = "",
    initialLabel: String = "",
) {
    var number by rememberSaveable { mutableStateOf(initialNumber) }
    var label by rememberSaveable { mutableStateOf(initialLabel) }
    val clipboard = LocalClipboardManager.current
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState())
            .padding(16.dp).testTag("kl-add-number"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onSkip, Modifier.testTag("kl-add-number-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(ADD_NUMBER_TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text(partner.poweredBy, color = KeylineColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-add-powered"))
        Text(ADD_NUMBER_BODY, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-add-number-body"))
        OutlinedTextField(
            value = number,
            onValueChange = { number = it },
            label = { Text("Number") },
            placeholder = { Text("Enter or paste the number") },
            leadingIcon = { Icon(Icons.Default.Phone, null, tint = KeylineColors.Muted) },
            trailingIcon = {
                TextButton(onClick = {
                    val pasted = clipboard.getText()?.text?.trim()
                    if (!pasted.isNullOrEmpty()) number = pasted
                }, modifier = Modifier.testTag("kl-add-number-paste")) { Text("Paste", color = KeylineColors.Accent) }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth().testTag("kl-add-number-input"),
            colors = keylineFieldColors(),
        )
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text("Label (optional)") },
            placeholder = { Text("Work, travel, …") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("kl-add-number-label"),
            colors = keylineFieldColors(),
        )
        Text(disclosure, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.testTag("kl-add-number-disclosure"))
        Button(
            { onSave(number.trim(), label.trim()) },
            enabled = number.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-add-number-save"),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
        ) { Text("Add to my list", fontWeight = FontWeight.Bold) }
        TextButton(onSkip, modifier = Modifier.fillMaxWidth().testTag("kl-add-number-skip")) {
            Text("Not now", color = KeylineColors.Muted)
        }
    }
}

@Composable
internal fun keylineFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = KeylineColors.Text,
    unfocusedTextColor = KeylineColors.Text,
    focusedBorderColor = KeylineColors.Accent,
    unfocusedBorderColor = KeylineColors.Outline,
    focusedLabelColor = KeylineColors.Accent,
    unfocusedLabelColor = KeylineColors.Muted,
    cursorColor = KeylineColors.Accent,
    focusedPlaceholderColor = KeylineColors.Dim,
    unfocusedPlaceholderColor = KeylineColors.Dim,
)

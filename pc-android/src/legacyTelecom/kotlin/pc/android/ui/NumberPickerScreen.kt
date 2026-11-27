package pc.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pc.pstn.*

private val NotPrivateRed = Color(0xFFE5484D)


/**
 * "Get a US number". Search by area code, browse example numbers with an honest NOT PRIVATE badge, tap one to order a
 * number in that area code ([onPick]). No wholesale costs or "Admin:" labels; prices are customer retail only.
 */
@Composable
fun NumberPickerScreen(provider: NumberDirectoryProvider, onBack: () -> Unit, initialAreaCode: String = "", pageSize: Int = 25, country: String? = null,
                       onPick: ((AvailableNumber) -> Unit)? = null) {
    var ac by remember { mutableStateOf(initialAreaCode) }
    val numbers = remember { mutableStateListOf<AvailableNumber>() }
    var next by remember { mutableStateOf<String?>(null) }; var total by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }; var source by remember { mutableStateOf<NumberPage?>(null) }
    var loadMore by remember { mutableIntStateOf(0) }
    val cc = country ?: AreaCodes.countryOf(ac)
    val valid = AreaCodes.valid(ac) && (country == null || AreaCodes.countryOf(ac) == country)
    val priceLabel = GlobalCoverage.byIso(cc)?.let { NumberPricing.monthlyCents(it) }?.let { NumberPricing.monthlyLabel(it) }

    LaunchedEffect(ac) {
        numbers.clear(); next = null; total = null; error = null; source = null
        if (!valid) return@LaunchedEffect
        loading = true
        runCatching { withContext(Dispatchers.IO) { provider.search(NumberQuery(ac, cc), null, pageSize) } }
            .onSuccess { numbers += it.numbers; next = it.nextCursor; total = it.totalEstimate; source = it }.onFailure { error = it.message }
        loading = false
    }
    LaunchedEffect(loadMore) {
        val c = next ?: return@LaunchedEffect
        if (loadMore == 0) return@LaunchedEffect
        loading = true
        runCatching { withContext(Dispatchers.IO) { provider.search(NumberQuery(ac, cc), c, pageSize) } }
            .onSuccess { numbers += it.numbers; next = it.nextCursor }.onFailure { error = it.message }
        loading = false
    }

    LazyColumn(Modifier.fillMaxSize().testTag("pc-numbers-list"), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when (country) { "CA" -> "Get a Canada number"; null, "US" -> "Get a US number"; else -> "Get a number" }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
        }
        item {
            Column(Modifier.fillMaxWidth().background(NotPrivateRed.copy(alpha = 0.12f), RoundedCornerShape(14.dp)).border(1.dp, NotPrivateRed.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(14.dp).testTag("pc-numbers-banner")) {
                Row(verticalAlignment = Alignment.CenterVertically) { Pill("NOT PRIVATE", NotPrivateRed); Spacer(Modifier.width(8.dp)); Text("Phone numbers use the phone network", fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.height(6.dp))
                Text("Calls and texts to a regular number go through carriers and can be seen by them. Keyline-to-Keyline calls stay private. Numbers are activated once our phone-network partner is connected.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            OutlinedTextField(ac, { v -> ac = v.filter { it.isDigit() }.take(3) }, label = { Text("Area code") }, placeholder = { Text("212") }, singleLine = true,
                prefix = { Text("+1 ") },
                isError = ac.length == 3 && !valid, supportingText = { if (ac.length == 3 && !valid) Text(if (country == "CA") "Not a Canadian area code" else "Not a US area code") else Text(if (country == "CA") "Try 416, 604, 514, 403, 613" else "Try 212, 310, 415, 512, 808") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("pc-areacode-input"))
        }
        priceLabel?.let { pl -> item {
            Column(modifier = Modifier.testTag("pc-numbers-price")) {
                Text(pl, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("\$0 setup · taxes and fees itemized before you pay", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } }
        if (source != null) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${numbers.size}${total?.let { " of $it" } ?: ""} available", style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("pc-numbers-count"))
                Spacer(Modifier.weight(1f))
                if (source!!.exampleData) Pill("EXAMPLE NUMBERS", Color(0xFFB0B8C8), Modifier.testTag("pc-numbers-example"))
            }
        }
        if (source != null && numbers.isNotEmpty()) item {
            Text("Tap a number to order one in this area code. The exact number is assigned at activation.", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("pc-numbers-howto"))
        }
        items(numbers, key = { it.e164 }) { n -> NumberRow(n, priceLabel, onPick?.let { p -> { p(n) } }) }
        if (loading) item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) } }
        error?.let { e -> item { Text(e, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pc-numbers-error")) } }
        if (next != null && !loading) item {
            OutlinedButton(onClick = { loadMore++ }, modifier = Modifier.fillMaxWidth().testTag("pc-numbers-more")) { Text("Load more · ${numbers.size}${total?.let { " of $it" } ?: ""} shown") }
        }
        item {
            Text("Optional paid add-on · Not private.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onBack) { Text("Back") }
        }
    }
}

@Composable
private fun NumberRow(n: AvailableNumber, priceLabel: String?, onClick: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp)).let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(horizontal = 14.dp, vertical = 12.dp).testTag("pc-number-row"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(n.national, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill("NOT PRIVATE", NotPrivateRed)
            }
            Spacer(Modifier.height(4.dp))
            Row {
                Text(listOfNotNull(n.locality, n.region).joinToString(", ") + " · " + n.features.joinToString("/") { it.name.lowercase().replaceFirstChar(Char::uppercase) }.replace("Sms", "SMS").replace("Mms", "MMS"),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            priceLabel?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("pc-number-status")) }
            if (onClick != null) Text("Order", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("pc-number-order"))
        }
    }
}

@Composable
private fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(text, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        modifier = modifier.border(1.dp, color.copy(alpha = 0.7f), RoundedCornerShape(50)).background(color.copy(alpha = 0.10f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp))
}

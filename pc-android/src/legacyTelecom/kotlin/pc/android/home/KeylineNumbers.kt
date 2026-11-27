package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.pstn.Availability
import pc.pstn.CityCode
import pc.pstn.CountryCoverage
import pc.pstn.GlobalCoverage
import pc.pstn.CountryPicker
import pc.pstn.NumberPricing
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch

const val COUNTRY_SEARCH_PLACEHOLDER = "Search country, ISO or +code (India, IN, +91)"

fun Availability.color(): Color = when (this) {
    Availability.AVAILABLE -> KeylineColors.Accent
    Availability.AVAILABLE_KYC -> KeylineColors.Blue
    Availability.LOCAL_ADDRESS -> KeylineColors.Amber
    Availability.RESTRICTED, Availability.LIMITED -> KeylineColors.Red
}

/**
 * Global "Get a number" picker: search a country (name, ISO or dialing code), see its honest regulatory badge, customer
 * status and retail price, then its city/area codes. US/Canada area codes open the example inventory; other sold
 * countries are ordered by city code. No wholesale costs or "Admin:" labels.
 *
 * Browsing (empty search): United States, Canada and a short Popular group pinned on top, then every country A-Z with
 * letter headers and an A-Z fast-scroll index on the right edge.
 */
@Composable
fun GlobalNumberPicker(countries: List<CountryCoverage> = GlobalCoverage.countries, initialCountry: String? = null, initialQuery: String = "",
                       onBack: () -> Unit, onOrder: (CountryCoverage, CityCode) -> Unit = { _, _ -> }, onBrowseArea: (CountryCoverage, CityCode) -> Unit) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var selectedIso by rememberSaveable { mutableStateOf(initialCountry) }
    val selected = selectedIso?.let { iso -> countries.firstOrNull { it.iso == iso } }
    val results = remember(query, countries) { if (countries === GlobalCoverage.countries) GlobalCoverage.search(query) else countries }
    val browsing = selected == null && query.isBlank()
    val pinned = remember(countries) { CountryPicker.pinned(countries) }
    val letters = remember(countries) { CountryPicker.byLetter(countries) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val fromCents = remember(countries) { NumberPricing.fromCents(countries) }

    // Lazy-list index of each letter header. Must match the item order emitted below:
    // title, banner, price, search, count, "Popular" header, pinned rows, then per letter: header + rows.
    val headerIndex = remember(countries) {
        val m = HashMap<Char, Int>()
        var i = 6 + pinned.size
        letters.forEach { (ch, list) -> m[ch] = i; i += 1 + list.size }
        m
    }

    Box(Modifier.fillMaxSize().background(KeylineColors.Obsidian)) {
        LazyColumn(Modifier.fillMaxSize().testTag("kl-global-numbers"), state = listState,
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, bottom = 16.dp, end = if (browsing) 36.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "title") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ if (selected != null) selectedIso = null else onBack() }, Modifier.testTag("kl-numbers-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
                    Text("Get a number", color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                }
            }
            item(key = "banner") { NotPrivateBanner() }
            item(key = "price") {
                if (fromCents != null) Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.testTag("kl-numbers-from")) {
                    Text("From ", color = KeylineColors.Muted, fontSize = 15.sp, modifier = Modifier.padding(bottom = 6.dp))
                    Text(NumberPricing.monthlyLabel(fromCents), color = KeylineColors.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text("  · \$0 setup", color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            if (selected == null) {
                item(key = "search") { CountrySearchField(query) { query = it } }
                item(key = "count") { Text(if (browsing) "${countries.size} countries" else "${results.size} of ${countries.size} countries", color = KeylineColors.Dim, fontSize = 12.sp,
                    modifier = Modifier.testTag("kl-country-count")) }
                if (browsing) {
                    item(key = "hdr-popular") { SectionHeader("Popular") }
                    items(pinned, key = { "pin-" + it.iso }) { co -> CountryRow(co, tag = "kl-country-pin-${co.iso}") { selectedIso = co.iso; query = "" } }
                    letters.forEach { (ch, list) ->
                        item(key = "letter-$ch") { Box(Modifier.testTag("kl-letter-header-$ch")) { SectionHeader(ch.toString()) } }
                        items(list, key = { it.iso }) { co -> CountryRow(co) { selectedIso = co.iso; query = "" } }
                    }
                } else {
                    items(results, key = { it.iso }) { co -> CountryRow(co) { selectedIso = co.iso; query = "" } }
                    if (results.isEmpty()) item(key = "empty") { Text("No country matches \"$query\".", color = KeylineColors.Muted, modifier = Modifier.testTag("kl-country-empty")) }
                }
            } else {
                item(key = "hdr-country") { CountryHeader(selected) }
                item(key = "hdr-cities") { SectionHeader(if (selected.cities.size == 1 && selected.cities[0].code.isEmpty()) "Numbering" else "City / area codes") }
                items(selected.cities, key = { "${selected.iso}-${it.code}-${it.city}" }) { city ->
                    CityRow(selected, city, onBrowse = { onBrowseArea(selected, city) }, onOrder = { onOrder(selected, city) }) }
            }
            item(key = "foot") {
                Text("Optional paid add-on · Not private. Numbers are activated once our phone-network partner is connected.", color = KeylineColors.Dim, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (browsing) AlphabetIndex(available = letters.keys, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { ch ->
            CountryPicker.resolveLetter(ch, letters.keys)?.let { target -> headerIndex[target]?.let { idx -> scope.launch { listState.scrollToItem(idx) } } }
        }
    }
}

/** A-Z fast-scroll index: tap or drag on a letter to jump. Letters with no country are dimmed and jump to the next one. */
@Composable
fun AlphabetIndex(available: Set<Char>, modifier: Modifier = Modifier, onLetter: (Char) -> Unit) {
    val alphabet = remember { ('A'..'Z').toList() }
    var heightPx by remember { mutableIntStateOf(1) }
    var last by remember { mutableStateOf<Char?>(null) }
    fun pick(y: Float) {
        val i = ((y / heightPx) * alphabet.size).toInt().coerceIn(0, alphabet.lastIndex)
        val ch = alphabet[i]; if (ch != last) { last = ch; onLetter(ch) }
    }
    Column(modifier.width(24.dp).clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface.copy(alpha = 0.85f)).padding(vertical = 6.dp)
        .onSizeChanged { heightPx = it.height.coerceAtLeast(1) }
        .pointerInput(Unit) { detectTapGestures { o -> last = null; pick(o.y) } }
        .pointerInput(Unit) { detectVerticalDragGestures(onDragStart = { o -> last = null; pick(o.y) }, onDragEnd = { last = null }) { change, _ -> pick(change.position.y) } }
        .semantics { contentDescription = "Alphabet index. Jump to countries by first letter." }
        .testTag("kl-az-index"), horizontalAlignment = Alignment.CenterHorizontally) {
        alphabet.forEach { ch ->
            val has = ch in available
            Text(ch.toString(), color = if (has) KeylineColors.Accent else KeylineColors.Dim.copy(alpha = 0.5f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 1.dp).testTag("kl-az-$ch").semantics {
                    contentDescription = if (has) "Jump to countries starting with $ch" else "No countries start with $ch; jumps to the next letter"
                    onClick(label = "Jump to $ch") { onLetter(ch); true }
                })
        }
    }
}

@Composable
private fun CountrySearchField(query: String, onQuery: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh).padding(horizontal = 14.dp).testTag("kl-country-search"),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Search, null, tint = KeylineColors.Muted, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(COUNTRY_SEARCH_PLACEHOLDER, color = KeylineColors.Dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(query, onQuery, singleLine = true, textStyle = LocalTextStyle.current.copy(color = KeylineColors.Text, fontSize = 15.sp),
                cursorBrush = SolidColor(KeylineColors.Accent), modifier = Modifier.fillMaxWidth().testTag("kl-country-search-input"))
        }
        if (query.isNotEmpty()) IconButton({ onQuery("") }, Modifier.size(32.dp)) { Icon(Icons.Default.Clear, "Clear", tint = KeylineColors.Muted) }
    }
}

@Composable
private fun IsoChip(iso: String) = Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
    Text(iso, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
}

@Composable
fun AvailabilityBadge(a: Availability, iso: String) = Text(a.label, color = a.color(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
    modifier = Modifier.clip(CircleShape).background(a.color().copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp).testTag("kl-country-badge-$iso"))

@Composable
private fun CustomerStatus(co: CountryCoverage) = Text(co.customerLabel, color = if (co.availability.quoteOnly) KeylineColors.Red else KeylineColors.Accent,
    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, softWrap = false, modifier = Modifier.testTag("kl-country-status-${co.iso}"))

@Composable
private fun CountryRow(co: CountryCoverage, tag: String = "kl-country-${co.iso}", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        IsoChip(co.iso); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(co.name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp)); Text(co.dial, color = KeylineColors.Muted, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(4.dp)); AvailabilityBadge(co.availability, co.iso)
            Spacer(Modifier.height(4.dp)); CustomerStatus(co)
        }
        NumberPricing.monthlyCents(co)?.let { Text(NumberPricing.monthlyLabel(it), color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 8.dp).testTag("kl-country-price-${co.iso}")) }
    }
}

@Composable
private fun CountryHeader(co: CountryCoverage) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).border(1.dp, co.availability.color().copy(alpha = 0.5f), RoundedCornerShape(20.dp))
        .padding(16.dp).testTag("kl-country-header-${co.iso}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IsoChip(co.iso); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(co.name, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("${co.dial} · ${co.region} · Tier ${co.tier}", color = KeylineColors.Muted, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(10.dp)); AvailabilityBadge(co.availability, co.iso)
        Spacer(Modifier.height(8.dp)); Text(co.note, color = KeylineColors.Text, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        CustomerStatus(co)
        NumberPricing.monthlyCents(co)?.let { Text(NumberPricing.monthlyLabel(it), color = KeylineColors.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp).testTag("kl-country-header-price")) }
        Text(NumberPricing.activationRequirement(co), color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        Text("Optional paid add-on · Not private", color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun CityRow(co: CountryCoverage, city: CityCode, onBrowse: () -> Unit, onOrder: () -> Unit) {
    val browsable = co.exampleInventory && city.code.isNotEmpty()
    val orderable = !co.availability.quoteOnly
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
        .let { when { browsable -> it.clickable(onClick = onBrowse); orderable -> it.clickable(onClick = onOrder); else -> it } }
        .padding(horizontal = 14.dp, vertical = 12.dp).testTag("kl-city-${co.iso}-${city.code}"), verticalAlignment = Alignment.CenterVertically) {
        Text((co.dial + " " + city.code).trim(), color = KeylineColors.Accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            modifier = Modifier.widthIn(min = 76.dp))
        Spacer(Modifier.width(10.dp))
        Text(city.city, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        when {
            browsable -> { Text("Browse", color = KeylineColors.Accent, fontSize = 13.sp); Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Accent) }
            orderable -> { Text("Order", color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold); Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Accent) }
            else -> Text("Not sold", color = KeylineColors.Red, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

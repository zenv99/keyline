package pc.android.phonelink

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pc.android.home.KeylineColors
import pc.android.net.AffiliateLinks
import pc.android.phonelink.jmp.CmdAction
import pc.android.phonelink.jmp.CmdStatus
import pc.android.phonelink.jmp.CommandStep
import pc.android.phonelink.jmp.FieldType
import pc.android.phonelink.jmp.FormField
import pc.android.phonelink.jmp.JmpCountry
import pc.android.phonelink.jmp.JmpFavorite
import pc.android.phonelink.jmp.JmpFavorites
import pc.android.phonelink.jmp.JmpNodes
import pc.android.phonelink.jmp.JmpMoreNumbers
import pc.android.phonelink.jmp.JmpNumberFilter
import pc.android.phonelink.jmp.JmpPrefill
import pc.android.phonelink.jmp.JmpRegions
import pc.android.phonelink.jmp.JmpTel
import pc.android.phonelink.jmp.JmpTels

/*
 * "Get a number" screens (owner, Dec 17, 2026). Existing KeyLine theme and helpers only. One main button per screen.
 * Every JMP screen shows "By JMP". Payments open on the payee's own page (Stripe for KeyLine, JMP for JMP) in a Custom
 * Tab: the real address stays visible and KeyLine never sees card details. No Archon server touches JMP traffic.
 */

/** Custom Tab for a payment page: KeyLine toolbar colours, title and address shown, bottom sheet when the browser can. */
object PayTab {
    private const val REQUEST = 0x4B4C   // "KL"

    fun intent(url: String, heightPx: Int?): Intent {
        val colors = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(KeylineColors.Obsidian.toArgb()).setNavigationBarColor(KeylineColors.Obsidian.toArgb()).build()
        val b = CustomTabsIntent.Builder()
            .setDefaultColorSchemeParams(colors).setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
            .setShowTitle(true).setUrlBarHidingEnabled(false).setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        if (heightPx != null) b.setInitialActivityHeightPx(heightPx, CustomTabsIntent.ACTIVITY_HEIGHT_ADJUSTABLE)
        return b.build().intent.apply { data = Uri.parse(url) }
    }

    /** Opens [url]. https only. Falls back to the system browser if no browser supports Custom Tabs. */
    fun open(ctx: Context, url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val act = ctx as? Activity
        val h = (ctx.resources.displayMetrics.heightPixels * 0.88f).toInt()
        // A bottom-sheet Custom Tab needs startActivityForResult (or a session); without an Activity it opens full height.
        val ok = runCatching {
            if (act != null) act.startActivityForResult(intent(url, h), REQUEST)
            else ctx.startActivity(intent(url, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        // 2.2.33 HOSS P0-3: no system-browser fallback; show the page in KeyLine's in-app sheet.
        if (!ok) InAppPages.show(url)
        return true
    }
}

@Composable
fun rememberPayTab(): LinkOpener { val ctx = LocalContext.current; return LinkOpener { PayTab.open(ctx, it) } }

/** Title, then the "Numbers by JMP" / "By JMP" tag. */
@Composable
private fun GnTop(title: String, tag: String, onBack: () -> Unit, by: String = PhoneLinkCopy.JMP_BY) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Header(title, tag, onBack)
    Text(by, color = KeylineColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 12.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh).padding(horizontal = 10.dp, vertical = 3.dp).testTag("kl-jmp-by"))
}

@Composable
private fun GnScreen(tag: String, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag(tag),
    verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

@Composable
private fun RowItem(
    title: String, sub: String?, tag: String,
    subColor: androidx.compose.ui.graphics.Color = KeylineColors.Muted,
    big: Boolean = false,
    starred: Boolean? = null,
    starTag: String? = null,
    onToggleStar: (() -> Unit)? = null,
    /** 2.2.27: price shown right-aligned on number rows ("$4.99/mo" or "$4.99/mo +$50"). */
    price: String? = null,
    onClick: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = if (big) 16.dp else 13.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(title, color = KeylineColors.Text, fontSize = if (big) 18.sp else 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    Spacer(Modifier.width(8.dp))
    Text(sub ?: "", color = subColor, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    if (price != null) {
        if (sub.isNullOrBlank()) Spacer(Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(price, color = KeylineColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
            textAlign = TextAlign.End, modifier = Modifier.testTag("$tag-price"))
    }
    if (starred != null && onToggleStar != null) {
        IconButton(onClick = onToggleStar, modifier = Modifier.size(36.dp).testTag(starTag ?: "$tag-star")) {
            Icon(
                Icons.Default.Star,
                contentDescription = if (starred) PhoneLinkCopy.GN_STAR_REMOVE else PhoneLinkCopy.GN_STAR_ADD,
                tint = if (starred) KeylineColors.Accent else KeylineColors.Muted,  // 2.2.21: bright outline star (Outline was nearly invisible on dark)
                modifier = Modifier.size(20.dp),
            )
        }
    }
    Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Accent)
}

/** Plain error with "Try again", optional short error code and optional "Share log" button. */
@Composable
fun GnError(
    message: String,
    tag: String,
    onRetry: () -> Unit,
    retryLabel: String = PhoneLinkCopy.GN_TRY_AGAIN,
    errorCode: String? = null,
    onShareLog: (() -> Unit)? = null,
    /** 2.2.33: optional second action under Try again. */
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) =
    PlCard(tag, KeylineColors.Amber.copy(alpha = 0.7f)) {
        Text(message, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("$tag-text"))
        if (errorCode != null) {
            Text("Code: $errorCode", color = KeylineColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("$tag-code"))
        }
        Primary(retryLabel, "$tag-retry", onClick = onRetry)
        if (onShareLog != null) {
            Secondary(PhoneLinkCopy.ONB_SHARE_LOG, "$tag-share-log", onClick = onShareLog)
        }
        if (secondaryLabel != null && onSecondary != null) {
            Secondary(secondaryLabel, "$tag-secondary", onClick = onSecondary)
        }
    }

@Composable
private fun Chip(text: String, on: Boolean, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Text(text,
    color = if (on) KeylineColors.Accent else KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
    modifier = modifier.clip(CircleShape).background(KeylineColors.SurfaceHigh)
        .border(1.dp, if (on) KeylineColors.Accent else KeylineColors.Outline, CircleShape)
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag))


@Composable
fun GnPickScreen(
    search: suspend (String) -> List<JmpTel>,
    country: String, region: String, areaCode: String,
    onPlace: (country: String, region: String, areaCode: String) -> Unit,
    onPick: (JmpTel) -> Unit,
    onBring: () -> Unit,
    onHaveCode: (() -> Unit)?,
    onBack: () -> Unit,
    opener: LinkOpener = rememberJmpBrowser(),
    initialQuery: String = "",
    favorites: List<JmpFavorite> = emptyList(),
    onToggleFavorite: ((JmpTel) -> Unit)? = null,
    /** 2.2.22: kept by the parent flow, so Back from the picked number returns to the same spot. */
    browse: GnBrowseState? = null,
    /** 2.2.22 vc458: single-screen registration. Extra content above the list (mode toggle) and below it (form). */
    extraTop: (@Composable () -> Unit)? = null,
    extraBottom: (@Composable () -> Unit)? = null,
    /** 2.2.22 vc458: move mode hides the number list; the toggle replaces the old "Bring my number" link. */
    hideBrowse: Boolean = false,
    hideBring: Boolean = false,
    payOpener: LinkOpener = rememberPayTab(),
    /** 2.2.30: optional hook to re-check saved numbers for availability when Saved view opens. */
    onCheckSaved: (() -> Unit)? = null,
    extraLine: Boolean = LocalExtraLinePrice.current,
) {
    val extraPrice = extraLine
    val localBrowse = remember { GnBrowseState(initialQuery) }
    val browse = browse ?: localBrowse
    val c: JmpCountry = JmpRegions.country(country) ?: JmpRegions.COUNTRIES.first()
    val r = c.region(region)
    val ac = areaCode.takeIf { r != null && it in r.areaCodes }
    BackHandler(enabled = r != null) { if (ac != null) onPlace(c.iso, r!!.code, "") else onPlace(c.iso, "", "") }
    var query by browse.queryState
    // Numbers for the chosen area code, for the whole state (2.2.21), or for the search.
    val q = ac ?: (if (r != null) r.code else query.trim().takeIf { JmpTels.searchable(it) })
    // 2.2.22: a new search / place starts clean; coming back to the same list keeps refine, prefix, shown count and scroll.
    LaunchedEffect(q) { browse.onQuery(q) }
    var refine by browse.refineState
    var prefix by browse.prefixState
    var standardOnly by browse.standardOnlyState
    var shownCount by browse.shownCountState
    var failed by remember(q) { mutableStateOf(false) }
    var tries by remember(q) { mutableStateOf(0) }
    val results = if (q != null && browse.resultsQ == q) browse.results else null
    LaunchedEffect(q, tries) {
        failed = false
        if (q == null) return@LaunchedEffect
        if (browse.resultsQ == q && browse.results != null && tries == 0) return@LaunchedEffect
        browse.results = null; browse.resultsQ = null
        if (q != ac && r == null && !(q.length == 3 && q.all { it.isDigit() }) && !JmpTels.stateCode(q)) delay(600L)
        runCatching { search(q) }.onSuccess { browse.startResults(q, it) }.onFailure { e -> pc.android.phonelink.jmp.JmpConnect.log("jmp_tels err=" + pc.android.phonelink.jmp.JmpConnect.tag(e)); failed = true }
    }
    val listState = browse.listState
    val scope = rememberCoroutineScope()
    val list = results
    // 2.2.34: follow-up searches still to try for this list (state: area codes; capped area code: exchanges).
    val moreQueries = remember(q, list, browse.base, browse.triedSubQueries, browse.cappedSubQueries) {
        if (q == null || list == null) emptyList() else browse.remaining(q)
    }
    val hasPremium = remember(list) { list != null && JmpNumberFilter.hasPremium(list) }
    val filtered = remember(list, refine, prefix, standardOnly, favorites) {
        if (list == null) emptyList() else JmpNumberFilter.refine(JmpNumberFilter.standardOnly(JmpNumberFilter.byPrefix(list, prefix), standardOnly), refine)
    }
    val prefixes = remember(list) { if (list == null) emptyList() else JmpNumberFilter.prefixes(list) }
    val showList = q != null
    // 2.2.33 HOSS P1-4: unstarring a saved number offers Undo.
    var removedSaved by remember { mutableStateOf<JmpTel?>(null) }
    val toggleSaved: ((JmpTel) -> Unit)? = onToggleFavorite?.let { toggle ->
        { t: JmpTel ->
            removedSaved = if (favorites.any { it.tel.e164 == t.e164 }) t else null
            toggle(t)
        }
    }
    Box(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding().testTag("kl-gn-pick")) {
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("kl-gn-pick-list"),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
        ) {
            item("top") {
                GnTop(if (extraPrice) NUMBER_CHOICE_ADD else PhoneLinkCopy.GN_TITLE, "kl-gn-pick", onBack = { when { ac != null -> onPlace(c.iso, r!!.code, ""); r != null -> onPlace(c.iso, "", ""); else -> onBack() } },
                    by = PhoneLinkCopy.GN_NUMBERS_BY)
                if (extraPrice) Small(PhoneLinkCopy.EXTRA_LINE_NOTE, "kl-gn-extra-line-note")
            }
            if (extraTop != null) item("extra-top") { extraTop() }
            removedSaved?.let { gone ->
                item("undo-removed") {
                    Row(Modifier.fillMaxWidth().testTag("kl-gn-undo-removed"), verticalAlignment = Alignment.CenterVertically) {
                        Text(PhoneLinkCopy.REMOVED_UNDO + " " + gone.pretty, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton({ toggleSaved?.invoke(gone); removedSaved = null }, Modifier.heightIn(min = 48.dp).testTag("kl-gn-undo-removed-btn")) {
                            Text(PhoneLinkCopy.UNDO, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            if (!hideBrowse) {
            item("crumbs") {
                // Breadcrumb: Country > State > Area code. Each part goes back to that list.
                Row(Modifier.fillMaxWidth().testTag("kl-gn-crumbs"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(c.flag + " " + c.name, color = if (r == null) KeylineColors.Text else KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onPlace(c.iso, "", "") }.testTag("kl-gn-crumb-country"))
                    if (r != null) {
                        Text("›", color = KeylineColors.Muted, fontSize = 14.sp)
                        Text(r.name, color = if (ac == null) KeylineColors.Text else KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).clickable { onPlace(c.iso, r.code, "") }.testTag("kl-gn-crumb-region"))
                    }
                    if (ac != null) { Text("›", color = KeylineColors.Muted, fontSize = 14.sp); Text(ac, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-gn-crumb-ac")) }
                }
            }
            // 2.2.22: on the state screen (area codes, no number list yet) show Saved too, so starred numbers are never hidden.
            if (r != null && ac == null && favorites.isNotEmpty() && !(showList && list != null && list.isNotEmpty() && !failed)) {
                item("saved-state") { SavedChip(favorites.size, browse.savedOnlyState.value) { val next = !browse.savedOnlyState.value; browse.savedOnlyState.value = next; if (next) onCheckSaved?.invoke() } }
                if (browse.savedOnlyState.value) savedItems(favorites, toggleSaved, onPick, extraPrice)
            }
            if (r == null) {
                if (favorites.isNotEmpty() && q == null) {
                    item("saved-title") {
                        Column(Modifier.fillMaxWidth().testTag("kl-gn-saved-section")) { Small(PhoneLinkCopy.GN_SAVED_NUMBERS, "kl-gn-saved-title") }
                    }
                    items(favorites, key = { "saved-" + it.tel.e164 }) { f ->
                        val t = f.tel
                        RowItem(
                            t.pretty,
                            t.place,
                            "kl-gn-saved-" + t.e164,
                            subColor = KeylineColors.Muted, price = JmpPrefill.priceLabel(t.extra, extraPrice),
                            big = true, starred = true, starTag = "kl-gn-saved-star-" + t.e164,
                            onToggleStar = { toggleSaved?.invoke(t) },
                        ) { onPick(t) }
                    }
                }
                item("country") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Small(PhoneLinkCopy.GN_COUNTRY)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            JmpRegions.COUNTRIES.forEach { k -> Chip(k.flag + " " + k.name, k.iso == c.iso, "kl-gn-country-" + k.iso) { onPlace(k.iso, "", "") } }
                        }
                        OutlinedTextField(
                            value = query, onValueChange = { query = it.take(40) }, label = { Text(PhoneLinkCopy.GN_SEARCH_HINT) }, singleLine = true,
                            trailingIcon = if (query.isNotEmpty()) {
                                {
                                    IconButton(onClick = { query = "" }, modifier = Modifier.testTag("kl-gn-search-clear")) {
                                        Text("×", color = KeylineColors.Muted, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            } else null,
                            modifier = Modifier.fillMaxWidth().testTag("kl-gn-search"), shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
                                focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted, focusedTextColor = KeylineColors.Text,
                                unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent),
                        )
                        // Keep "Bring my number" and "Have a code?" above the 51-state list so users reach them without scrolling.
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            if (!hideBring) TextButton(onBring, Modifier.testTag("kl-gn-bring")) {
                                Text(PhoneLinkCopy.ONB_BRING, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                            }
                            if (onHaveCode != null) TextButton(onHaveCode, Modifier.testTag("kl-gn-have-code")) {
                                Text(PhoneLinkCopy.GN_HAVE_CODE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (q == null) {
                    item("region-label") { Small(c.regionLabel) }
                    items(c.regions.sortedBy { it.name }, key = { "region-" + it.code }) { g ->
                        RowItem(g.name, g.code, "kl-gn-region-" + g.code) { onPlace(c.iso, g.code, "") }
                    }
                }
            } else if (ac == null) {
                item("area-codes") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Small(PhoneLinkCopy.GN_AREA_CODE)
                        r.areaCodes.chunked(4).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { code -> Chip(code, false, "kl-gn-ac-" + code, Modifier.weight(1f)) { onPlace(c.iso, r.code, code) } }
                                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
            if (showList) {
                when {
                    failed -> item("error") { GnError(PhoneLinkCopy.GN_ERR_OFFLINE, "kl-gn-pick-error", onRetry = { tries++ }) }
                    list == null -> item("loading") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = KeylineColors.Accent, strokeWidth = 2.dp); Small(PhoneLinkCopy.PICK_SEARCHING, "kl-gn-searching") }
                    }
                    list.isEmpty() -> item("none") { Small(PhoneLinkCopy.GN_NONE_HERE, "kl-gn-none") }
                    else -> {
                        val savedOnly = browse.savedOnlyState.value && favorites.isNotEmpty()
                        item("refine") { RefineField(refine) { refine = it; shownCount = PAGE } }
                        if (prefixes.size > 1 || favorites.isNotEmpty() || hasPremium) item("prefixes") {
                            // 2.2.21 / 2.2.22 / 2.2.30: Saved, Standard-only, All, and middle 3-digit prefixes (NXX).
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("kl-gn-prefixes"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (favorites.isNotEmpty()) SavedChip(favorites.size, savedOnly) { val next = !savedOnly; browse.savedOnlyState.value = next; if (next) onCheckSaved?.invoke() }
                                if (hasPremium) Chip(PhoneLinkCopy.gnStandardOnly(extraPrice), standardOnly && !savedOnly, "kl-gn-standard-only") { standardOnly = !standardOnly; shownCount = PAGE; browse.savedOnlyState.value = false }
                                if (prefixes.size > 1 || favorites.isNotEmpty() || hasPremium) Chip(PhoneLinkCopy.GN_PREFIX_ALL, prefix.isEmpty() && !standardOnly && !savedOnly, "kl-gn-prefix-all") { prefix = ""; standardOnly = false; shownCount = PAGE; browse.savedOnlyState.value = false }
                                if (prefixes.size > 1) prefixes.forEach { (p, n) -> Chip("$p ($n)", prefix == p && !savedOnly, "kl-gn-prefix-" + p) { prefix = if (prefix == p) "" else p; shownCount = PAGE; browse.savedOnlyState.value = false } }
                            }
                        }
                        if (savedOnly) {
                            savedItems(favorites, toggleSaved, onPick, extraPrice)
                        } else {
                        item("count") { Small(JmpNumberFilter.showingLabel(minOf(shownCount, filtered.size), filtered.size), "kl-gn-count") }
                        if (filtered.isEmpty()) item("refine-none") { Small(PhoneLinkCopy.GN_NONE_HERE, "kl-gn-refine-none") }
                        items(filtered.take(shownCount), key = { "tel-" + it.e164 }) { t ->
                            val isFav = JmpFavorites.isFavorite(favorites, t.e164)
                            RowItem(
                                t.pretty,
                                t.place,
                                "kl-gn-tel-" + t.e164,
                                subColor = KeylineColors.Muted, price = JmpPrefill.priceLabel(t.extra, extraPrice),
                                big = true,
                                starred = isFav,
                                starTag = "kl-gn-star-" + t.e164,
                                onToggleStar = { toggleSaved?.invoke(t) },
                            ) { onPick(t) }
                        }
                        if (filtered.size > shownCount) item("more") {
                            val next = minOf(PAGE, filtered.size - shownCount)
                            Secondary(PhoneLinkCopy.GN_SHOW_MORE + " (" + next + ")", "kl-gn-show-more") { shownCount += PAGE }
                        } else if (!browse.moreExhausted && moreQueries.isNotEmpty() && q != null) item("load-more") {
                            // 2.2.34: everything loaded is shown, JMP's list was cut: look further.
                            if (browse.moreLoading) SpinnerLine(PhoneLinkCopy.GN_LOADING_MORE, "kl-gn-loading-more")
                            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (browse.moreError) Small(PhoneLinkCopy.GN_MORE_ERR, "kl-gn-more-error")
                                Secondary(if (browse.moreError) PhoneLinkCopy.GN_TRY_AGAIN else PhoneLinkCopy.GN_LOAD_MORE, "kl-gn-load-more") {
                                    scope.launch { browse.loadMore(q, search) }
                                }
                            }
                        } else item("end") { Small(PhoneLinkCopy.GN_NO_MORE, "kl-gn-end") }
                        }
                        item("from") { Small(PhoneLinkCopy.PICK_FROM, "kl-gn-from") }
                    }
                }
            }
            if (r != null && !hideBring) item("bring") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton(onBring, Modifier.testTag("kl-gn-bring")) {
                        Text(PhoneLinkCopy.ONB_BRING, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                    }
                    if (onHaveCode != null) TextButton(onHaveCode, Modifier.testTag("kl-gn-have-code")) {
                        Text(PhoneLinkCopy.GN_HAVE_CODE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            }
            if (extraBottom != null) item("extra-bottom") { extraBottom() }
        }
        // 2.2.21 / 2.2.30: compact floating ↑ (top) and ↓ (bottom) buttons in the bottom-end corner.
        val showTop by remember { derivedStateOf { listState.firstVisibleItemIndex >= 8 } }
        val showBottom by remember {
            derivedStateOf {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                info.totalItemsCount > 10 && last < info.totalItemsCount - 2
            }
        }
        if (showTop || showBottom) {
            Column(
                Modifier.align(Alignment.BottomEnd).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (showTop) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(KeylineColors.Accent)
                            .clickable { scope.launch { listState.animateScrollToItem(0) } }.testTag("kl-gn-top"),
                        contentAlignment = Alignment.Center,
                    ) { Text("↑", color = KeylineColors.AccentInk, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                }
                if (showBottom) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh)
                            .border(1.5.dp, KeylineColors.Accent, CircleShape)
                            .clickable {
                                val target = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                scope.launch { listState.animateScrollToItem(target) }
                            }.testTag("kl-gn-bottom"),
                        contentAlignment = Alignment.Center,
                    ) { Text("↓", color = KeylineColors.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

private const val PAGE = 50

/** 2.2.21 / 2.2.30: live refine box over the loaded list (digits, ending digits, keypad words, city or state). */
@Composable
private fun RefineField(value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = { onChange(it.take(40)) }, placeholder = { Text(PhoneLinkCopy.GN_REFINE_HINT) }, singleLine = true,
    leadingIcon = { Icon(Icons.Default.Search, null, tint = KeylineColors.Muted) },
    trailingIcon = if (value.isNotEmpty()) {
        {
            IconButton(onClick = { onChange("") }, modifier = Modifier.testTag("kl-gn-refine-clear")) {
                Text("×", color = KeylineColors.Muted, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
    } else null,
    modifier = Modifier.fillMaxWidth().testTag("kl-gn-refine"), shape = RoundedCornerShape(16.dp),
    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
        focusedTextColor = KeylineColors.Text, unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent,
        focusedPlaceholderColor = KeylineColors.Muted, unfocusedPlaceholderColor = KeylineColors.Muted),
)

/** 2.2.29: what JMP's $4.99/mo includes, short lines, plus the separate KeyLine price. */
@Composable
private fun JmpDealCard(tag: String, unlocked: Boolean) {
    // JMP does not publish included minutes or texts for additional lines.
    if (LocalExtraLinePrice.current) return
    JmpFirstLineDealCard(tag, unlocked)
}

@Composable
private fun JmpFirstLineDealCard(tag: String, unlocked: Boolean) = PlCard(tag, KeylineColors.Accent.copy(alpha = 0.6f)) {
    Text(PhoneLinkCopy.gnDealTitle(LocalExtraLinePrice.current), color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("$tag-title"))
    PhoneLinkCopy.GN_DEAL_LINES.forEachIndexed { i, line -> Small(line, "$tag-$i") }
    if (!unlocked) Small(PhoneLinkCopy.GN_DEAL_KEYLINE, "$tag-keyline")
}

/** A saved pick by an existing user: continue choosing Add or Replace without the first-time form. */
@Composable
fun GnSavedExtraChoice(number: String, onContinue: () -> Unit, onChange: () -> Unit, error: String? = null, showNote: Boolean = false) =
    Column(Modifier.fillMaxWidth().testTag("kl-extra-saved-choice"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Selected: " + number, color = KeylineColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (showNote) Small(PhoneLinkCopy.EXTRA_LINE_NOTE, "kl-extra-saved-note")
        if (error != null) Text(error, color = KeylineColors.Red, fontSize = 13.sp)
        Primary(PhoneLinkCopy.GN_CONTINUE, "kl-extra-saved-continue", onClick = onContinue)
        TextButton(onChange, Modifier.testTag("kl-extra-saved-change")) { Text(PhoneLinkCopy.CONFIRM_CHANGE, color = KeylineColors.Accent) }
    }

@Composable
fun GnSavedExtraChoiceScreen(number: String, onContinue: () -> Unit, onBack: () -> Unit) =
    GnScreen("kl-extra-saved-screen") {
        GnTop(NUMBER_CHOICE_ADD, "kl-extra-saved-screen", onBack)
        GnSavedExtraChoice(number, onContinue, onBack, showNote = true)
        LaunchedEffect(number) { onContinue() }
    }

/** Confirmation for an additional line. The user already picked [tel]; nothing is created until Continue. */
@Composable
fun GnExtraLineConfirmScreen(
    tel: JmpTel,
    unlocked: Boolean,
    loadCode: suspend () -> String?,
    working: Boolean,
    error: String?,
    onContinue: () -> Unit,
    onChange: () -> Unit,
    onBack: () -> Unit,
    onUnlockNeeded: () -> Unit = {},
    opener: LinkOpener = rememberJmpBrowser(),
) = GnScreen("kl-extra-line-confirm") {
    var attempt by remember { mutableStateOf(0) }
    var code by remember(tel.e164) { mutableStateOf<String?>(null) }
    var tried by remember(tel.e164) { mutableStateOf(false) }
    LaunchedEffect(tel.e164, attempt) {
        tried = false
        code = null
        code = try { loadCode().takeIf { JmpGuide.isExtraLineCode(it) } }
               catch (e: kotlinx.coroutines.CancellationException) { throw e }
               catch (_: Exception) { null }
        tried = true
    }
    GnTop(NUMBER_CHOICE_ADD, "kl-extra-line-confirm", { if (!working) onBack() })
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tel.pretty, color = KeylineColors.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-extra-line-number"))
        if (tel.place.isNotBlank()) Text(tel.place, color = KeylineColors.Muted, fontSize = 15.sp)
    }
    PlCard("kl-extra-line-card", KeylineColors.Accent.copy(alpha = 0.6f)) {
        CostLine(PhoneLinkCopy.GN_COST_JMP, GetNumberCosts.jmpMonthly(true), "kl-extra-line-price")
        Small("Extra number on your JMP account. No extra KeyLine fee.", "kl-extra-line-note")
        if (tel.extra.isNotBlank()) CostLine("Premium number", tel.extra, "kl-extra-line-premium")
        val c = code
        // 2.2.58: the extra-line code is sent silently. It is never shown, so there is no locked field to puzzle over.
        if (c != null) {
            Small("Paid from your JMP balance", "kl-extra-line-paid")
        } else if (!tried) {
            Small(PhoneLinkCopy.CONNECTING_JMP, "kl-extra-line-code-loading")
        } else {
            Small("Couldn't get your JMP code. Try again.", "kl-extra-line-code-error")
            Secondary(PhoneLinkCopy.GN_TRY_AGAIN, "kl-extra-line-code-retry") { attempt++ }
        }
    }
    if (!unlocked) Small("Your KeyLine unlock has ended.", "kl-extra-line-locked")
    if (error != null) Text(error, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-extra-line-error"))
    if (working) Small(PhoneLinkCopy.SETTING_UP, "kl-extra-line-working")
    No911Notice()
    ConsentLine(opener)
    if (unlocked) Primary(PhoneLinkCopy.GN_CONTINUE, "kl-extra-line-confirm-go",
        enabled = !working && code != null, onClick = onContinue)
    else Secondary(PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA, "kl-extra-line-unlock", onClick = onUnlockNeeded)
    TextButton({ if (!working) onChange() }, Modifier.align(Alignment.CenterHorizontally).testTag("kl-extra-line-change")) {
        Text(PhoneLinkCopy.CONFIRM_CHANGE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
    }
}

/** Step 2: the number and every cost together, the no-911 notice, then Continue. */
@Composable
fun GnCostsScreen(tel: JmpTel, unlocked: Boolean, onContinue: () -> Unit, onChange: () -> Unit, onBack: () -> Unit, opener: LinkOpener = rememberJmpBrowser(),
    /** 2.2.29: JMP's live deposit amount if JMP already said it for this number (e.g. after Back from JMP). */
    liveDeposit: String = "") =
    GnScreen("kl-gn-costs") {
        GnTop(PhoneLinkCopy.GN_COSTS_TITLE, "kl-gn-costs", onBack)
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tel.pretty, color = KeylineColors.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-gn-costs-number"))
            if (tel.place.isNotBlank()) Text(tel.place, color = KeylineColors.Muted, fontSize = 15.sp)
        }
        PlCard("kl-gn-costs-card", KeylineColors.Accent.copy(alpha = 0.6f)) {
            CostLine(PhoneLinkCopy.GN_COST_KEYLINE, if (unlocked) PhoneLinkCopy.GN_UNLOCKED else GetNumberCosts.KEYLINE_MONTHLY + " or " + GetNumberCosts.KEYLINE_YEARLY, "kl-gn-cost-keyline")
            if (!unlocked) Small(PhoneLinkCopy.GN_COST_KEYLINE_NOTE, "kl-gn-cost-keyline-note")
            CostLine(PhoneLinkCopy.GN_COST_JMP, GetNumberCosts.jmpMonthly(LocalExtraLinePrice.current), "kl-gn-cost-jmp")
            Small(PhoneLinkCopy.gnCostJmpNote(LocalExtraLinePrice.current), "kl-gn-cost-jmp-note")
            // 2.2.29: exact JMP deposit ($20.00, or JMP's live figure), and what it is for.
            val jmpAmount = GetNumberCosts.shown(liveDeposit, tel.extra)
            CostLine(PhoneLinkCopy.GN_COST_DEPOSIT, jmpAmount, "kl-gn-cost-deposit")
            GetNumberCosts.depositLines(jmpAmount, tel.extra, LocalExtraLinePrice.current).forEachIndexed { i, line -> Small(line, "kl-gn-cost-deposit-note" + if (i == 0) "" else "-$i") }
        }
        JmpDealCard("kl-gn-costs-deal", unlocked)
        No911Notice()
        Small(PhoneLinkCopy.GN_FROM_JMP_NOTE, "kl-gn-jmp-note")
        ConsentLine(opener)
        Primary(PhoneLinkCopy.GN_CONTINUE, "kl-gn-costs-go", onClick = onContinue)
        TextButton(onChange, Modifier.align(Alignment.CenterHorizontally).testTag("kl-gn-costs-change")) {
            Text(PhoneLinkCopy.CONFIRM_CHANGE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
        }
    }

@Composable
private fun CostLine(label: String, value: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
    Text(label, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
    Text(value, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
}

/**
 * Step 3: pay KeyLine on Stripe's page (Custom Tab). The unlock page sends the user back with "Open KeyLine", which
 * unlocks with no typing (PhoneLinkUnlockLink). Pasting the code stays as a backup.
 */
@Composable
fun GnPayKeylineScreen(
    tel: JmpTel, plan: PhoneLinkLicense.Plan, onPlan: (PhoneLinkLicense.Plan) -> Unit,
    onPay: (PhoneLinkLicense.Plan) -> Unit, onCode: (String) -> PhoneLinkLicense.Result, onBack: () -> Unit,
    linkError: Boolean = false, startOpened: Boolean = false, startCodeOpen: Boolean = false,
) = GnScreen("kl-gn-pay-keyline") {
    var opened by rememberSaveable { mutableStateOf(startOpened) }
    var codeOpen by rememberSaveable { mutableStateOf(startCodeOpen || linkError) }
    var code by rememberSaveable { mutableStateOf("") }
    var codeError by rememberSaveable { mutableStateOf<String?>(null) }
    Header(PhoneLinkCopy.GN_PAY_KEYLINE_TITLE, "kl-gn-pay-keyline", onBack)
    Small(tel.pretty + (if (tel.place.isNotBlank()) " · " + tel.place else ""), "kl-gn-pay-keyline-number")
    PhoneLinkPreviewStrip()
    PlanOption(PhoneLinkLicense.Plan.ONE_YEAR, plan, PhoneLinkCopy.SOFTWARE_TITLE, PhoneLinkCopy.PLAN_1Y, PhoneLinkCopy.SAVE_YEARLY, "kl-gn-plan-1y", onPlan)
    PlanOption(PhoneLinkLicense.Plan.MONTHLY, plan, PhoneLinkCopy.MONTHLY_TITLE, PhoneLinkCopy.PLAN_1M, null, "kl-gn-plan-1m", onPlan)
    PhoneLinkPitchCard()
    if (linkError) Text(PhoneLinkCopy.GN_ERR_CODE, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-gn-link-error"))
    if (opened) Text(PhoneLinkCopy.GN_PAY_KEYLINE_WAIT, color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-gn-pay-keyline-wait"))
    val cta = when {
        opened -> PhoneLinkCopy.GN_PAY_KEYLINE_AGAIN
        tel.pretty.isNotBlank() -> PhoneLinkCopy.unlockClaimCta(tel.pretty, LocalExtraLinePrice.current)
        plan == PhoneLinkLicense.Plan.MONTHLY -> PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA
        else -> PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA_1Y
    }
    Primary(cta, "kl-gn-pay-keyline-go") { opened = true; onPay(plan) }
    if (!codeOpen) TextButton({ codeOpen = true }, Modifier.align(Alignment.CenterHorizontally).testTag("kl-gn-have-code")) {
        Text(PhoneLinkCopy.GN_HAVE_CODE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
    } else {
        OutlinedTextField(
            value = code, onValueChange = { code = it; codeError = null }, label = { Text(PhoneLinkCopy.CODE_LABEL) }, singleLine = false, maxLines = 6,
            isError = codeError != null, supportingText = codeError?.let { e -> { Text(e, modifier = Modifier.testTag("kl-gn-code-error")) } },
            modifier = Modifier.fillMaxWidth().testTag("kl-gn-code"), shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
                focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted, focusedTextColor = KeylineColors.Text,
                unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent, errorSupportingTextColor = KeylineColors.Red),
        )
        Secondary(PhoneLinkCopy.CODE_UNLOCK, "kl-gn-code-unlock") {
            if (code.isNotBlank()) codeError = PhoneLinkCopy.codeError(onCode(code))
        }
    }
    Small(PhoneLinkCopy.GN_SOFTWARE_ONLY, "kl-gn-pay-keyline-terms")
    Small(PhoneLinkCopy.JMP_ONE_LINE, "kl-gn-pay-keyline-jmp")
}

/**
 * Steps 4 and 5: JMP's own sign-up, asked one question at a time, then "Pay JMP" on JMP's page. Nothing is answered for
 * the user except the number they picked. If JMP sends a field KeyLine doesn't know, that step shows JMP's plain form.
 */
@Composable
fun GnJmpSignupScreen(
    tel: JmpTel,
    ready: Boolean,
    preparing: Boolean,
    prepareError: String?,
    onRetryPrepare: () -> Unit,
    run: suspend (prev: CommandStep?, action: CmdAction?, values: Map<String, List<String>>) -> CommandStep,
    savedPayUrl: String,
    payOpened: Boolean,
    onPayUrl: (String) -> Unit,
    onPayOpened: () -> Unit,
    onDone: () -> Unit,
    onPickAnother: () -> Unit,
    onBack: () -> Unit,
    opener: LinkOpener = rememberJmpBrowser(),
    payOpener: LinkOpener = rememberPayTab(),
    /** Tests: start on this step instead of asking JMP. */
    previewStep: CommandStep? = null,
    onRemoveFavorite: (() -> Unit)? = null,
    prepareErrorCode: String? = null,
    onShareLog: (() -> Unit)? = null,
    /** 2.2.25: reconnect XMPP on open and on Try again when not ONLINE yet. */
    onConnect: (() -> Unit)? = null,
    waitTimeoutMs: Long = 60_000L,
    /** 2.2.33: gentle reconnect repeated while waiting (does not interrupt a reconnect in progress). */
    onReconnect: (() -> Unit)? = null,
    /** 2.2.28 B1: user chose to continue with the number JMP is already holding ("+1" + 10 digits). */
    onUseHeld: ((String) -> Unit)? = null,
    /** 2.2.29: JMP's live deposit amount saved for this number (survives a restart on "Pay JMP"). */
    savedDeposit: String = "",
    onDeposit: (String) -> Unit = {},
    /** 2.2.33 HOSS P0-2: "Back to numbers" on the timeout card; keeps the picked number. */
    onBackToNumbers: (() -> Unit)? = null,
    /** 2.2.35: "Other ways to pay" on Pay JMP went back to JMP's payment-method choice: forget the saved pay page. */
    onPayReset: () -> Unit = {},
    /** 2.2.38: asks JMP for this account's reusable referral code; null or an invalid answer hides "Invite friends first". */
    loadInviteCode: (suspend () -> String?)? = null,
    /** 2.2.38: opens the share sheet with the invite text. The order stays saved. */
    onInvite: (String) -> Unit = {},
    /**
     * 2.2.52: second line. Asks the existing line's JMP account for its extra-line code. Returns the code, or null when the
     * line is offline or JMP gives no code. Null lambda = not a second line.
     */
    loadExtraLineCode: (suspend () -> String?)? = null,
    onAddFromHeld: (() -> Unit)? = null,
    onReplaceFromHeld: (() -> Unit)? = null,
    currentNumber: String? = null,
    extraLineOrder: Boolean? = null,
    /** 2.2.58: reads the shared JMP balance (existing "info" parser) for the not-enough-balance screen. */
    loadBalance: (suspend () -> pc.android.phonelink.jmp.JmpBalanceState)? = null,
    /** 2.2.58: opens the existing JMP "top up" (Add Credit) flow. */
    onAddCredit: (() -> Unit)? = null,
    /** 2.2.58: returns to the extra-number confirm screen. Used when a recheck shows the balance is no longer low. */
    onReturnToConfirm: (() -> Unit)? = null,
) {
    val addingExtra = extraLineOrder ?: (loadExtraLineCode != null)
    val phoneOnline = rememberPhoneOnline()
    // 2.2.52: extra-line code fetched from the existing line (second line only).
    var extraLineCode by remember(tel.e164) { mutableStateOf<String?>(null) }
    // 2.2.55: written before the code goes into [values], so a step change on another thread that clears [values]
    // either sees the code here or is followed by the load applying it. Stops the code field staying empty.
    val extraLineLoaded = remember(tel.e164) { java.util.concurrent.atomic.AtomicReference<String?>(null) }
    var extraLineTried by remember(tel.e164) { mutableStateOf(loadExtraLineCode == null) }
    val extraLineNow by rememberUpdatedState(extraLineCode)
    val phoneOnlineNow by rememberUpdatedState(phoneOnline)
    var step by remember(tel.e164) { mutableStateOf(previewStep) }
    // 2.2.39: a friend's code saved from an invite link (if any) replaces KeyLine's own code until sign-up.
    val inviteCtx = LocalContext.current.applicationContext
    val inviteStore = remember { InviteCodeStore(java.io.File(inviteCtx.noBackupFilesDir, "phonelink")) }
    val friendCode = remember(tel.e164) { inviteStore.code() }
    var codeRemoved by remember(tel.e164) { mutableStateOf(false) }
    val values = remember(tel.e164) { mutableStateMapOf<String, List<String>>().apply {
        previewStep?.form?.initialValues()?.let { putAll(it) }
        JmpGuide.applyOwnerCode(previewStep?.form, this, false, friendCode)
        if (addingExtra && JmpGuide.isExtraActivation(previewStep?.form)) put("activation_method", listOf("code"))
    } }
    var extraLineRetry by remember(tel.e164) { mutableStateOf(0) }
    LaunchedEffect(tel.e164, loadExtraLineCode != null, extraLineRetry) {
        val load = loadExtraLineCode ?: return@LaunchedEffect
        if (!addingExtra) return@LaunchedEffect
        val c = runCatching { load() }.getOrNull()?.trim()?.takeIf { JmpGuide.isExtraLineCode(it) }
        extraLineLoaded.set(c)
        extraLineCode = c
        extraLineTried = true
        if (c != null) JmpGuide.applyExtraLineCode(step?.form, values, c, codeRemoved)
    }
    var busy by remember(tel.e164) { mutableStateOf(false) }
    var waiting by remember(tel.e164) { mutableStateOf(!ready && previewStep == null && savedPayUrl.isBlank()) }
    var connectTries by remember(tel.e164) { mutableStateOf(0) }
    val currentReady by rememberUpdatedState(ready)
    var error by remember(tel.e164) { mutableStateOf<String?>(null) }
    var taken by remember(tel.e164) { mutableStateOf(false) }
    var held by remember(tel.e164) { mutableStateOf<pc.android.phonelink.jmp.JmpChosenRegister.Result.Mismatch?>(null) }
    var notPaid by remember(tel.e164) { mutableStateOf(false) }
    var qi by remember(tel.e164) { mutableStateOf(0) }
    var started by remember(tel.e164) { mutableStateOf(previewStep != null) }
    // 2.2.38: a request is out; the error is only a lost connection; a send may already be at JMP; JMP answered an error and the session was closed.
    var inflight by remember(tel.e164) { mutableStateOf(false) }
    var connOnly by remember(tel.e164) { mutableStateOf(false) }
    var mayHaveSent by remember(tel.e164) { mutableStateOf(false) }
    var sessionCancelled by remember(tel.e164) { mutableStateOf(false) }
    // 2.2.29: JMP's exact live deposit, captured from JMP's activate step and kept for the payment screen.
    var liveDeposit by remember(tel.e164) { mutableStateOf(savedDeposit.ifBlank { JmpGuide.depositIn(previewStep).orEmpty() }) }
    val onDepositNow by rememberUpdatedState(onDeposit)
    LaunchedEffect(step) {
        JmpGuide.depositIn(step)?.let { d -> if (d != liveDeposit) { liveDeposit = d; onDepositNow(d) } }
    }
    val scope = rememberCoroutineScope()
    fun settle(s: CommandStep) { values.clear(); s.form?.initialValues()?.let { values.putAll(it) }; JmpPrefill.apply(s.form, tel.e164, values); JmpGuide.applyOwnerCode(s.form, values, codeRemoved, inviteStore.code()); if (addingExtra) JmpGuide.applyExtraLineCode(s.form, values, extraLineLoaded.get() ?: extraLineNow, codeRemoved && !addingExtra)
        if (addingExtra && JmpGuide.isExtraCodeForm(s.form)) {
            val c = extraLineLoaded.get() ?: extraLineNow
            if (JmpGuide.isExtraLineCode(c)) values.putAll(JmpGuide.extraLineSubmission(s.form, values.toMap(), c!!))
            else {
                if (JmpGuide.isExtraActivation(s.form)) values["activation_method"] = listOf("code")
                values.remove("code")
            }
        }
    }
    fun go(action: CmdAction?) {
        if (inflight) return
        val prev = step
        // 2.2.38: with a form loaded and no connection, a tap only reconnects; it never sends.
        if (prev != null && previewStep == null && !currentReady && onConnect != null) { error = null; connOnly = false; waiting = true; onConnect.invoke(); connectTries++; return }
        val sending = prev != null && action != CmdAction.PREV && action != CmdAction.CANCEL
        val extraCodeSend = addingExtra && prev != null && sending && JmpGuide.isExtraCodeForm(prev.form)
        if (extraCodeSend && !JmpGuide.isExtraLineCode(extraLineLoaded.get() ?: extraLineNow)) return
        inflight = true; busy = true; error = null; connOnly = false
        val wasPay = JmpGuide.payLink(prev) != null
        scope.launch {
          try {
            runCatching {
                val raw = if (extraCodeSend) JmpGuide.extraLineSubmission(prev?.form, values.toMap(), (extraLineLoaded.get() ?: extraLineNow)!!) else values.toMap()
                val outgoing = if (sending && raw["code"] != null) raw + ("code" to raw.getValue("code").map { it.trim() }) else raw
                var s = run(prev, action, outgoing); settle(s)
                // 2.2.28: carry the picked number through Cheogram's provider choice, JMP's search ("Action") and JMP's
                // number list without showing any of them. Unavailable -> clean "pick another" screen.
                when (val r = pc.android.phonelink.jmp.JmpChosenRegister.drive(s, tel.e164) { p, a, v -> run(p, a, v) }) {
                    is pc.android.phonelink.jmp.JmpChosenRegister.Result.Taken -> {
                        // N1: show the message at once; cancel the open JMP session in the background.
                        taken = true; step = r.step; qi = 0; busy = false
                        r.step?.takeIf { !it.done }?.let { open -> scope.launch { runCatching { run(open, CmdAction.CANCEL, emptyMap()) } } }
                        return@launch
                    }
                    is pc.android.phonelink.jmp.JmpChosenRegister.Result.Mismatch -> {
                        // B1: JMP is on another number: stop before payment and close the session in the background.
                        held = r; step = r.step; qi = 0; busy = false
                        if (!r.step.done) scope.launch { runCatching { run(r.step, CmdAction.CANCEL, emptyMap()) } }
                        return@launch
                    }
                    is pc.android.phonelink.jmp.JmpChosenRegister.Result.Show -> { s = r.step; settle(s) }
                }
                taken = false; mayHaveSent = false; sessionCancelled = false
                notPaid = wasPay && JmpGuide.payLink(s) != null
                JmpGuide.payLink(s)?.let(onPayUrl)
                step = s; qi = 0
                if (s.status == CmdStatus.COMPLETED && s.notes.none { it.type == "error" }) onDone()
            }.onFailure { e ->
                pc.android.phonelink.jmp.JmpConnect.log("gn_register err=" + pc.android.phonelink.jmp.JmpConnect.tag(e))
                error = jmpCommandError(e)
                val maybe = sending && jmpMayHaveReceived(e)
                if (maybe) mayHaveSent = true
                // N2: drop the half-finished JMP session in the background. Not after a send JMP may have received: it stays open for a deliberate second send.
                step?.takeIf { !it.done && previewStep == null && !maybe }?.let { open -> sessionCancelled = true; scope.launch { runCatching { run(open, CmdAction.CANCEL, emptyMap()) } } }
            }
            busy = false
          } finally { inflight = false }
        }
    }
    // 2.2.35: "Other ways to pay" -> back to JMP's payment-method choice, keeping the picked number. JMP's Previous action returns to
    // the choice in the same session; with no live session (restored Pay JMP page) the command restarts, as "I've paid" does.
    fun payOther() {
        val s0 = step
        notPaid = false; error = null
        onPayReset()
        if (s0 != null && !s0.done && CmdAction.PREV in s0.actions) go(CmdAction.PREV)
        else {
            s0?.takeIf { !it.done && previewStep == null }?.let { open -> scope.launch { runCatching { run(open, CmdAction.CANCEL, emptyMap()) } } }
            step = null; qi = 0; started = true; go(null)
        }
    }
    // After a restart on "Pay JMP" the saved page stays up; "I've paid" asks JMP again (JMP finishes if it has the payment).
    LaunchedEffect(ready, connectTries) {
        if (ready) {
            waiting = false
            if (!started && savedPayUrl.isBlank()) { started = true; go(null) }
            else if (connOnly && step != null) { error = null; connOnly = false }   // 2.2.38: a reconnect never sends a loaded form
        } else if (!preparing && prepareError == null && savedPayUrl.isBlank() && previewStep == null && onConnect != null) {
            waiting = true; error = null; connOnly = false
            onConnect.invoke()
            // 2.2.33: keep asking for a reconnect while waiting (e.g. after a stream error), instead of one try only.
            var waited = 0L
            while (waited < waitTimeoutMs && !currentReady) {
                delay(minOf(GN_RECONNECT_EVERY_MS, waitTimeoutMs - waited))
                waited += GN_RECONNECT_EVERY_MS
                if (!currentReady && waited < waitTimeoutMs) (onReconnect ?: onConnect)?.invoke()
            }
            if (!currentReady) {
                waiting = false
                pc.android.phonelink.jmp.JmpConnect.log("gn_jmp err=not_online")
                error = if (!phoneOnlineNow) PhoneLinkCopy.OFFLINE_PHONE else PhoneLinkCopy.FORM_OFFLINE
                connOnly = true
            }
        }
    }
    val s = step
    val cancel = { if (s != null && !s.done && previewStep == null) scope.launch { runCatching { run(s, CmdAction.CANCEL, emptyMap()) } }; onBack() }
    val questions = if (addingExtra) JmpGuide.extraLineQuestions(s?.form, values, tel.e164) else JmpGuide.questions(s?.form, values, tel.e164)
    BackHandler(enabled = qi > 0) { qi-- }
    val payUrl = JmpGuide.payLink(s) ?: savedPayUrl.takeIf { s == null && it.isNotBlank() }
    // 2.2.38: only a reusable code that JMP itself returned for this account turns on "Invite friends first".
    var inviteCode by remember(tel.e164) { mutableStateOf<String?>(null) }
    LaunchedEffect(payUrl != null, loadInviteCode != null) {
        if (payUrl != null && loadInviteCode != null && inviteCode == null) inviteCode = runCatching { loadInviteCode() }.getOrNull()?.takeIf { JmpGuide.isReusableCode(it) }
    }
    GnScreen("kl-gn-jmp") {
        val currentQuestion = questions.getOrNull(qi)
        val title = when {
            addingExtra && (payUrl != null || (JmpGuide.isExtraCodeForm(s?.form) && currentQuestion?.name == "code")) -> NUMBER_CHOICE_ADD
            addingExtra && currentQuestion?.name == "plan_name" -> "Currency"
            payUrl != null -> PhoneLinkCopy.GN_PAY_JMP_TITLE
            else -> currentQuestion?.let { JmpGuide.question(it) } ?: PhoneLinkCopy.GN_TITLE
        }
        GnTop(title, "kl-gn-jmp", { cancel() })
        Small(tel.pretty, "kl-gn-jmp-number")
        if (loadExtraLineCode != null && addingExtra) Small(PhoneLinkCopy.EXTRA_LINE_NOTE, "kl-gn-jmp-extra-line-note")
        if (mayHaveSent) Small(PhoneLinkCopy.SEND_MAYBE_SENT, "kl-gn-may-have-sent")
        val err = error
        when {
            prepareError != null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GnError(prepareError, "kl-gn-prepare-error", onRetryPrepare, errorCode = prepareErrorCode.takeIf { debugBuild() }, onShareLog = onShareLog.takeIf { debugBuild() })
            }
            held != null && onAddFromHeld != null && onReplaceFromHeld != null -> NumberChoiceDialog(
                    current = currentNumber,
                    onAdd = onAddFromHeld,
                    onReplace = onReplaceFromHeld,
                    onDismiss = onBackToNumbers ?: onPickAnother,
                )
            held != null -> held!!.let { h ->
                val heldPretty = pc.android.phonelink.jmp.JmpChosenRegister.pretty10(h.held)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (h.registered) "This account already has " + heldPretty + ". You picked " + tel.pretty + "."
                        else "JMP is holding " + heldPretty + " from an earlier sign-up. You picked " + tel.pretty + ".",
                        color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-gn-held-text"),
                    )
                    if (!h.registered) Small(PhoneLinkCopy.GN_HELD_NOTE, "kl-gn-held-note")
                    if (onUseHeld != null) Primary("Use " + heldPretty, "kl-gn-held-use") { onUseHeld("+1" + h.held) }
                    Secondary(PhoneLinkCopy.CONFIRM_CHANGE, "kl-gn-held-change", onClick = onPickAnother)
                }
            }
            taken -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GnError(PhoneLinkCopy.GN_ERR_TAKEN, "kl-gn-taken", onPickAnother, PhoneLinkCopy.CONFIRM_CHANGE)
                if (onRemoveFavorite != null) {
                    TextButton({ onRemoveFavorite(); onPickAnother() }, Modifier.align(Alignment.CenterHorizontally).testTag("kl-gn-taken-unstar")) {
                        Text(PhoneLinkCopy.GN_STAR_REMOVE, color = KeylineColors.Muted, fontSize = 13.sp)
                    }
                }
            }
            err != null -> GnError(err, "kl-gn-jmp-error", onRetry = {
                if (!currentReady && onConnect != null) { error = null; connOnly = false; waiting = true; onConnect.invoke(); connectTries++ }
                else if (s == null) go(null)
                // JMP answered an error and the session was closed: reopen it (sends no answers).
                else if (sessionCancelled) { step = null; qi = 0; sessionCancelled = false; go(null) }
                // Otherwise go back to the form. Sending again takes a tap on its button.
                else { error = null; connOnly = false }
            }, onShareLog = onShareLog.takeIf { debugBuild() },
                secondaryLabel = PhoneLinkCopy.BACK_TO_NUMBERS.takeIf { err == PhoneLinkCopy.FORM_OFFLINE || err == PhoneLinkCopy.OFFLINE_PHONE },
                onSecondary = { (onBackToNumbers ?: onPickAnother)() })
            (s == null && payUrl == null) || busy || preparing || waiting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = KeylineColors.Accent, strokeWidth = 2.dp)
                Text(if (waiting || !currentReady) PhoneLinkCopy.CONNECTING_JMP else PhoneLinkCopy.SETTING_UP, color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-gn-jmp-working"))
            }
            addingExtra && extraLineBalanceShort(s, payUrl) -> ExtraLineBalanceShort(
                loadBalance = loadBalance,
                statedAmount = extraLineStatedAmount(s),
                onAddCredit = onAddCredit,
                // Try again only rechecks the balance. It never sends anything to JMP's activation.
                onBalanceEnough = onReturnToConfirm,
            )
            payUrl != null -> PayJmp(s, payUrl, GetNumberCosts.shown(liveDeposit, tel.extra), tel.extra, payOpened || notPaid, notPaid, onOpen = { payOpener.open(payUrl); onPayOpened() },
                onPaid = { if (s != null) go(s.primary ?: CmdAction.NEXT) else { started = true; go(null) } }, opener = opener, onOther = { payOther() },
                inviteCode = inviteCode, onInvite = onInvite)
            s != null && s.done -> GnError(s.notes.firstOrNull { it.type == "error" }?.text ?: PhoneLinkCopy.GN_ERR_SETUP, "kl-gn-jmp-failed",
                onRetry = { step = null; go(null) }, onShareLog = onShareLog.takeIf { debugBuild() })
            // 2.2.28: never show JMP's search / number list / provider forms raw after a number was picked.
            s != null && pc.android.phonelink.jmp.JmpChosenRegister.isIntermediate(s) ->
            GnError(PhoneLinkCopy.GN_ERR_TAKEN, "kl-gn-taken", onPickAnother, PhoneLinkCopy.CONFIRM_CHANGE)
            s != null && !JmpGuide.guided(s.form, values, tel.e164) -> {
                val form = s.form
                val shown = if (addingExtra && form != null && JmpGuide.isExtraActivation(form)) s.copy(
                    notes = s.notes.filter { JmpGuide.depositIn(it.text) == null },
                    form = form.copy(
                        instructions = form.instructions.filter { JmpGuide.depositIn(it) == null },
                        fields = form.fields.filterNot { it.name == "activation_method" || it.name == "code" }
                    )
                ) else s
                PlainForm(shown, values, busy) { go(it) }
            }
            s != null && questions.isEmpty() -> {
                // JMP's own text (e.g. Bitcoin address or mail-in steps), shown as JMP sent it.
                s.notes.forEach { n -> Body(n.text, "kl-gn-jmp-note") }
                s.form?.instructions?.forEach { Body(it, "kl-gn-jmp-instructions") }
                s.form?.fields?.filter { it.type == FieldType.FIXED }?.forEach { fx -> (listOfNotNull(fx.label) + fx.values).forEach { Body(it, "kl-gn-jmp-fixed") } }
                s.primary?.let { a -> Primary(PhoneLinkCopy.GN_CONTINUE, "kl-gn-jmp-next") { go(a) } }
            }
            s != null -> {
                val f = questions[qi.coerceIn(0, questions.lastIndex)]
                if (s.form?.fields?.any { it.name == "activation_method" } == true) Small(PhoneLinkCopy.GN_FUP_NOTE, "kl-gn-jmp-fup")
                // 2.2.29: JMP's live amount if this step (or an earlier one) said it, else $20.00 (+ premium).
                val deposit = JmpGuide.depositIn(s) ?: GetNumberCosts.shown(liveDeposit, tel.extra)
                if (!addingExtra && f.name == "activation_method") PlCard("kl-gn-jmp-deposit", KeylineColors.Accent.copy(alpha = 0.6f)) {
                    CostLine(PhoneLinkCopy.GN_COST_DEPOSIT, deposit, "kl-gn-jmp-deposit-line")
                    GetNumberCosts.depositLines(deposit, tel.extra, LocalExtraLinePrice.current).forEach { Small(it) }
                }
                if (!addingExtra && f.name == "activation_method") JmpDealCard("kl-gn-jmp-deal", unlocked = true)
                // 2.2.52: second line. Say whether the extra-line code was filled in, or that it couldn't be.
                if (loadExtraLineCode != null && addingExtra && extraLineTried) {
                    if (extraLineCode != null) { if (f.name != "code") Small(EXTRA_LINE_PAID_FROM_BALANCE, "kl-gn-extra-line-paid") }
                    else if (addingExtra) {
                        Small(PhoneLinkCopy.EXTRA_LINE_CODE_MISSING, "kl-gn-extra-line-none")
                        Secondary(PhoneLinkCopy.GN_TRY_AGAIN, "kl-gn-extra-line-retry") { extraLineTried = false; extraLineRetry++ }
                    } else Small(PhoneLinkCopy.EXTRA_LINE_CODE_NONE, "kl-gn-extra-line-none")
                }
                if (addingExtra && f.name == "code") {
                    if (!JmpGuide.isExtraActivation(s.form)) {
                        s.notes.forEach { Body(it.text, "kl-gn-jmp-note") }
                        s.form?.instructions?.forEach { Body(it, "kl-gn-jmp-instructions") }
                    }
                    // 2.2.58: no code field. The extra-line code is submitted silently.
                    Small(EXTRA_LINE_PAID_FROM_BALANCE, "kl-gn-extra-line-paid")
                    Primary("Add number · " + GetNumberCosts.JMP_EXTRA_MONTHLY, "kl-gn-q-next",
                        enabled = extraLineCode != null && !busy,
                        onClick = {
                            if (qi < questions.lastIndex) qi++ else s.primary?.let { a ->
                                val c = extraLineLoaded.get() ?: extraLineNow
                                if (JmpGuide.isExtraLineCode(c)) {
                                    values.putAll(JmpGuide.extraLineSubmission(s.form, values.toMap(), c!!))
                                    if (s.form?.missing(values)?.isEmpty() != false) go(a)
                                }
                            }
                        })
                } else Question(f, values, onCodeRemoved = { codeRemoved = true; inviteStore.markRemoved() }) {
                    if (qi < questions.lastIndex) qi++ else s.primary?.let { a -> if (s.form?.missing(values)?.isEmpty() != false) go(a) }
                }
                Small("${qi + 1} / ${questions.size}", "kl-gn-jmp-count")
            }
        }
        Small(PhoneLinkCopy.GN_FROM_JMP_NOTE, "kl-gn-jmp-note-legal")
    }
}

/** One JMP question: big buttons for choices, a box for text, Yes / No for a switch. */
@Composable
private fun Question(f: FormField, values: MutableMap<String, List<String>>, onCodeRemoved: () -> Unit = {}, onAnswered: () -> Unit) {
    val name = f.name ?: return
    f.desc?.let { Small(it) }
    when (f.type) {
        FieldType.LIST_SINGLE -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            f.options.forEach { o ->
                val on = values[name]?.firstOrNull() == o.value
                OutlinedButton({ values[name] = listOf(o.value); onAnswered() }, Modifier.fillMaxWidth().height(56.dp).testTag("kl-gn-q-$name-${o.value}"), shape = CircleShape,
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (on) KeylineColors.Accent else KeylineColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text)) { Text(o.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                // 2.2.38: right under the card choice only.
                if (name == "activation_method" && JmpGuide.isCardOption(o.value)) Small(PhoneLinkCopy.CARD_CHARGES_NOTE, "kl-gn-card-note")
            }
        }
        FieldType.BOOLEAN -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("true" to PhoneLinkCopy.GN_YES, "false" to PhoneLinkCopy.GN_NO).forEach { (v, l) ->
                OutlinedButton({ values[name] = listOf(v); onAnswered() }, Modifier.weight(1f).height(56.dp).testTag("kl-gn-q-$name-$v"), shape = CircleShape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text)) { Text(l, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // 2.2.55: the extra-line code can arrive after this field first shows; follow the stored value
            // unless the person typed their own text here.
            val storedText = values[name]?.firstOrNull().orEmpty()
            var text by remember(name) { mutableStateOf(storedText) }
            var lastStored by remember(name) { mutableStateOf(storedText) }
            if (storedText != lastStored) {
                if (text == lastStored) text = storedText
                lastStored = storedText
            }
            // 2.2.55: also follow the stored value after composition, so a code stored while this field is
            // first showing is never missed.
            LaunchedEffect(storedText) {
                if (storedText != lastStored) {
                    if (text == lastStored) text = storedText
                    lastStored = storedText
                }
            }
            OutlinedTextField(text, { text = it; values[name] = listOf(it) }, label = { Text(f.title) }, singleLine = true,
                keyboardOptions = if (name == "code") JmpCodeKeyboardOptions else androidx.compose.foundation.text.KeyboardOptions.Default,
                visualTransformation = if (f.type == FieldType.TEXT_PRIVATE) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                modifier = Modifier.fillMaxWidth().testTag("kl-gn-q-$name"), shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
                    focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted, focusedTextColor = KeylineColors.Text,
                    unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent))
            // 2.2.38: KeyLine's own code is visible here with a plain note, and can be changed or removed.
            if (name == "code" && text == JmpGuide.OWNER_CODE) Small(PhoneLinkCopy.GN_CODE_OWNER_NOTE, "kl-gn-q-code-note")
            if (name == "code" && text.isNotBlank() && !f.required) TextButton({ text = ""; values[name] = emptyList(); onCodeRemoved() }, Modifier.align(Alignment.CenterHorizontally).testTag("kl-gn-q-code-remove")) {
                Text(PhoneLinkCopy.GN_CODE_REMOVE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
            }
            Primary(PhoneLinkCopy.GN_CONTINUE, "kl-gn-q-next", enabled = !f.required || text.isNotBlank(), onClick = onAnswered)
            if (!f.required) TextButton({ values[name] = emptyList(); if (name == "code") onCodeRemoved(); onAnswered() }, Modifier.align(Alignment.CenterHorizontally).testTag("kl-gn-q-skip")) {
                Text(PhoneLinkCopy.GN_SKIP, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Step 5: JMP's own payment page in a Custom Tab, then "I've paid" (JMP checks the payment itself). */
@Composable
private fun ColumnScope.PayJmp(s: CommandStep?, url: String, fallbackDeposit: String, extra: String, opened: Boolean, notPaid: Boolean, onOpen: () -> Unit, onPaid: () -> Unit, opener: LinkOpener, onOther: () -> Unit = {}, inviteCode: String? = null, onInvite: (String) -> Unit = {}) {
    // JMP's live amount on this step wins; else the live amount captured earlier; else $20.00 (+ premium).
    val deposit = JmpGuide.depositIn(s) ?: fallbackDeposit
    PlCard("kl-gn-payjmp-amount", KeylineColors.Accent.copy(alpha = 0.6f)) {
        CostLine(PhoneLinkCopy.GN_COST_DEPOSIT, deposit, "kl-gn-payjmp-amount-line")
        GetNumberCosts.depositLines(deposit, extra, LocalExtraLinePrice.current).forEach { Small(it) }
    }
    JmpDealCard("kl-gn-payjmp-deal", unlocked = true)
    Small(JmpGuide.hostOf(url), "kl-gn-payjmp-host")
    if (notPaid) Text(PhoneLinkCopy.GN_ERR_NOT_PAID, color = KeylineColors.Amber, fontSize = 14.sp, modifier = Modifier.testTag("kl-gn-payjmp-notpaid"))
    // 2.2.38: card only. Not for Bitcoin, Interac or mail (those have no card page).
    if (JmpGuide.isCardPayUrl(url)) Small(PhoneLinkCopy.CARD_CHARGES_NOTE, "kl-gn-payjmp-card-note")
    if (!opened) Primary(PhoneLinkCopy.GN_PAY_JMP_GO + " " + deposit, "kl-gn-payjmp-go", onClick = onOpen)
    else {
        Primary(PhoneLinkCopy.GN_PAY_JMP_PAID, "kl-gn-payjmp-paid", onClick = onPaid)
        TextButton(onOpen, Modifier.align(Alignment.CenterHorizontally).testTag("kl-gn-payjmp-again")) {
            Text(PhoneLinkCopy.GN_PAY_JMP_AGAIN, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
        }
    }
    // 2.2.38: shown only when JMP returned a valid reusable code for this account. Never promises a free line.
    if (inviteCode != null) {
        Secondary(PhoneLinkCopy.GN_INVITE_FIRST, "kl-gn-payjmp-invite") { onInvite(inviteCode) }
        Small(PhoneLinkCopy.GN_INVITE_FIRST_NOTE, "kl-gn-payjmp-invite-note")
    }
    Small(PhoneLinkCopy.GN_PAY_JMP_OTHER_NOTE, "kl-gn-payjmp-other-note")
    TextButton(onOther, Modifier.align(Alignment.CenterHorizontally).testTag("kl-gn-payjmp-other")) {
        Text(PhoneLinkCopy.GN_PAY_JMP_OTHER_BTN, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
    }
    Small(PhoneLinkCopy.GN_FUP_NOTE, "kl-gn-payjmp-fup")
    Small(PhoneLinkCopy.GN_PAY_JMP_NOTE, "kl-gn-payjmp-note")
    ConsentLine(opener)
}

/** JMP's plain form, when JMP adds a field KeyLine doesn't know. */
@Composable
private fun PlainForm(s: CommandStep, values: MutableMap<String, List<String>>, busy: Boolean, go: (CmdAction) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    var missing by remember(s) { mutableStateOf(false) }
    s.notes.forEach { n -> Body(n.text, "kl-gn-plain-note") }
    s.form?.let { f -> f.instructions.forEach { Body(it, "kl-gn-plain-instructions") }; f.fields.forEach { fld -> FormFieldView(fld, values, missing) } }
    if (missing) Text(PhoneLinkCopy.FORM_REQUIRED, color = KeylineColors.Red, fontSize = 13.sp)
    s.primary?.let { a -> Primary(PhoneLinkCopy.GN_CONTINUE, "kl-gn-plain-next", enabled = !busy) {
        if (s.form?.missing(values)?.isNotEmpty() == true) missing = true else go(a) } }
}

/** Step 6: "Ready to use", then Send a text / Call. */
@Composable
fun GnDoneScreen(number: String, onText: () -> Unit, onCall: () -> Unit, onClose: () -> Unit) = GnScreen("kl-gn-done") {
    GnTop(PhoneLinkCopy.MY_NUMBER, "kl-gn-done", onClose)
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(KeylineColors.Accent.copy(alpha = 0.16f)).border(2.dp, KeylineColors.Accent, CircleShape),
            contentAlignment = Alignment.Center) { Icon(Icons.Default.Check, null, tint = KeylineColors.Accent, modifier = Modifier.size(40.dp)) }
        Text(number, color = KeylineColors.Accent, fontSize = 32.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.testTag("kl-gn-done-number"))
        Text(PhoneLinkCopy.DONE_READY, color = KeylineColors.Text, fontSize = 18.sp, modifier = Modifier.testTag("kl-gn-done-ready"))
    }
    Spacer(Modifier.height(8.dp))
    Primary(PhoneLinkCopy.GN_TEXT, "kl-gn-done-text", onClick = onText)
    Secondary(PhoneLinkCopy.GN_CALL, "kl-gn-done-call", onClick = onCall)
    Small(PhoneLinkCopy.GN_OUT_LIMIT, "kl-gn-done-limit")
}

/**
 * 2.2.22: browse state of the Get a number list (search text, refine, prefix, how many are shown, scroll position and the
 * loaded numbers). Hoisted into the parent flow so tapping a number and pressing Back returns to the same place.
 */
class GnBrowseState(initialQuery: String = "") {
    val queryState = mutableStateOf(initialQuery)
    val refineState = mutableStateOf("")
    val prefixState = mutableStateOf("")
    /** 2.2.30: hide premium +$XX surcharge numbers. */
    val standardOnlyState = mutableStateOf(false)
    val shownCountState = mutableStateOf(PAGE)
    /** 2.2.22: "★ Saved (N)" filter is on. */
    val savedOnlyState = mutableStateOf(false)
    val listState = LazyListState()
    var resultsQ by mutableStateOf<String?>(null)
    var results by mutableStateOf<List<JmpTel>?>(null)
    /** 2.2.34: the first page JMP returned for [resultsQ] (its size and last exchange decide what to look for next). */
    var base by mutableStateOf<List<JmpTel>>(emptyList())
    /** 2.2.34: follow-up searches already done, those JMP cut at its cap, and the Load more numbers state. */
    var triedSubQueries by mutableStateOf<Set<String>>(emptySet())
    var cappedSubQueries by mutableStateOf<Set<String>>(emptySet())
    var moreLoading by mutableStateOf(false)
    var moreError by mutableStateOf(false)
    var moreExhausted by mutableStateOf(false)
    private var lastQ: String? = null
    private var seen = false

    /** 2.2.34: a fresh list for [q] from JMP; clears the follow-up search state. */
    fun startResults(q: String, list: List<JmpTel>) {
        results = list; resultsQ = q; base = list; resetMore()
    }

    fun resetMore() {
        triedSubQueries = emptySet(); cappedSubQueries = emptySet()
        moreLoading = false; moreError = false; moreExhausted = false
    }

    /** 2.2.34: follow-up searches still to try for [q]. */
    fun remaining(q: String): List<String> = JmpMoreNumbers.plan(q, base, triedSubQueries, cappedSubQueries)

    /**
     * 2.2.34: Load more numbers. Sends follow-up searches (a few at a time) until one adds numbers or none are left, adds
     * the new numbers (no duplicates) after the loaded ones and reveals the next page. Numbers already loaded are never lost.
     */
    suspend fun loadMore(q: String, search: suspend (String) -> List<JmpTel>) {
        if (moreLoading || resultsQ != q || results == null) return
        moreLoading = true; moreError = false
        try {
            var added = 0
            var used = 0
            while (added == 0 && used < JmpMoreNumbers.MAX_PER_TAP) {
                val batch = remaining(q).take(minOf(JmpMoreNumbers.WINDOW, JmpMoreNumbers.MAX_PER_TAP - used))
                if (batch.isEmpty()) break
                val got = kotlinx.coroutines.coroutineScope {
                    batch.map { s -> async { s to runCatching { search(s) } } }.awaitAll()
                }
                if (resultsQ != q) return
                used += batch.size
                var failed = false
                for ((s, res) in got) {
                    (res.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
                    val list = res.getOrNull()
                    if (list == null) { failed = true; continue }
                    triedSubQueries = triedSubQueries + s
                    if (s.length == 6 && list.size >= JmpMoreNumbers.EXPAND_MIN) cappedSubQueries = cappedSubQueries + s
                    val cur = results.orEmpty()
                    val merged = JmpMoreNumbers.merge(cur, list)
                    added += merged.size - cur.size
                    results = merged
                }
                if (failed) { if (added == 0) moreError = true; break }
            }
            if (added > 0) shownCountState.value += PAGE
            if (!moreError && remaining(q).isEmpty()) moreExhausted = true
        } finally {
            if (resultsQ == q) moreLoading = false
        }
    }

    /** Called with the current list key. Resets the filters and scroll only when the user moves to a different list. */
    fun onQuery(q: String?) {
        if (seen && q != lastQ) {
            refineState.value = ""; prefixState.value = ""; standardOnlyState.value = false; shownCountState.value = PAGE; savedOnlyState.value = false
            listState.requestScrollToItem(0)
            results = null; resultsQ = null; base = emptyList(); resetMore()
        }
        seen = true
        lastQ = q
    }
}

/** 2.2.22: "★ Saved (N)" chip. */
@Composable
private fun SavedChip(n: Int, on: Boolean, onClick: () -> Unit) =
    Chip("★ " + PhoneLinkCopy.GN_SAVED_NUMBERS + " (" + n + ")", on, "kl-gn-saved-chip", onClick = onClick)

/** 2.2.22: every saved number, from any search, with its star (to unstar) and tap to pick. */
private fun androidx.compose.foundation.lazy.LazyListScope.savedItems(
    favorites: List<JmpFavorite>, onToggleFavorite: ((JmpTel) -> Unit)?, onPick: (JmpTel) -> Unit, extraPrice: Boolean = false,
) {
    val toggleSaved = onToggleFavorite
    items(favorites, key = { "savedlist-" + it.tel.e164 }) { f ->
        val t = f.tel
        RowItem(
            t.pretty,
            t.place,
            "kl-gn-savedlist-" + t.e164,
            subColor = KeylineColors.Muted, price = JmpPrefill.priceLabel(t.extra, extraPrice),
            big = true, starred = true, starTag = "kl-gn-savedlist-star-" + t.e164,
            onToggleStar = { toggleSaved?.invoke(t) },
        ) { onPick(t) }
    }
}

/** 2.2.33: while Get a number waits for JMP to come online, ask for a reconnect this often. */
internal const val GN_RECONNECT_EVERY_MS = 5_000L

/** 2.2.58: extra line is paid from the shared JMP balance. */
internal const val EXTRA_LINE_PAID_FROM_BALANCE = "Paid from your JMP balance · " + GetNumberCosts.JMP_EXTRA_MONTHLY

internal const val EXTRA_LINE_NOT_ENOUGH = "Not enough balance to add this number."

/** JMP's reply text for this step (notes and form instructions). */
private fun extraLineReplyText(s: CommandStep?): String =
    (s?.notes.orEmpty().map { it.text } + s?.form?.instructions.orEmpty()).joinToString("\n")

/**
 * 2.2.58: an extra line could not be paid from the balance: JMP said the balance is not enough, JMP sent a payment page,
 * or JMP offered only payment methods (no activation by code).
 */
internal fun extraLineBalanceShort(s: CommandStep?, payUrl: String?): Boolean {
    if (payUrl != null) return true
    if (s == null) return false
    val t = extraLineReplyText(s).lowercase()
    if ("balance not enough" in t || "not enough balance" in t || ("not enough" in t && "balance" in t)) return true
    val fields = s.form?.fields.orEmpty()
    return !s.done && fields.any { it.name == "activation_method" } && !JmpGuide.isExtraActivation(s.form)
}

/** A dollar amount only if JMP's own reply states one. Never a guessed threshold. */
internal fun extraLineStatedAmount(s: CommandStep?): String? =
    Regex("""\$[0-9]+(?:\.[0-9]{2})?""").find(extraLineReplyText(s))?.value

@Composable
private fun ExtraLineBalanceShort(
    loadBalance: (suspend () -> pc.android.phonelink.jmp.JmpBalanceState)?,
    statedAmount: String?,
    onAddCredit: (() -> Unit)?,
    /** Called after a recheck when the balance is known and not low. */
    onBalanceEnough: (() -> Unit)? = null,
) {
    var balance by remember { mutableStateOf<pc.android.phonelink.jmp.JmpBalanceState?>(null) }
    var loading by remember { mutableStateOf(loadBalance != null) }
    var tick by remember { mutableStateOf(0) }
    var rechecked by remember { mutableStateOf(false) }
    LaunchedEffect(tick) {
        val load = loadBalance ?: return@LaunchedEffect
        loading = true
        val st = runCatching { load() }.getOrNull()
        balance = st
        loading = false
        // Only a user recheck can leave this screen, and only back to the confirm screen.
        if (rechecked && st?.info?.balance != null && !st.low) onBalanceEnough?.invoke()
    }
    PlCard("kl-gn-extra-balance", KeylineColors.Amber) {
        Text(EXTRA_LINE_NOT_ENOUGH, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("kl-gn-extra-balance-title"))
        if (statedAmount != null) Small("JMP asks for " + statedAmount + ".", "kl-gn-extra-balance-stated")
        else Small("More credit is needed.", "kl-gn-extra-balance-more")
        val bal = balance?.info?.balance
        Text(JmpBalanceCopy.TITLE, color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("kl-gn-extra-balance-label"))
        when {
            bal != null -> Text(pc.android.phonelink.jmp.JmpBalance.format(bal), color = KeylineColors.Text, fontSize = 28.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-gn-extra-balance-amount"))
            loading -> Text(JmpBalanceCopy.LOADING, color = KeylineColors.Muted, fontSize = 15.sp,
                modifier = Modifier.testTag("kl-gn-extra-balance-amount"))
            else -> Text(JmpBalanceCopy.UNKNOWN, color = KeylineColors.Muted, fontSize = 15.sp,
                modifier = Modifier.testTag("kl-gn-extra-balance-amount"))
        }
    }
    if (onAddCredit != null) Primary(JmpBalanceCopy.ADD_CREDIT, "kl-gn-extra-balance-add", onClick = onAddCredit)
    Secondary(PhoneLinkCopy.GN_TRY_AGAIN, "kl-gn-extra-balance-retry") { if (!loading) { rechecked = true; tick++ } }
}

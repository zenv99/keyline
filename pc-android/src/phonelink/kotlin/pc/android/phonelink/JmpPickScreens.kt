package pc.android.phonelink

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.JmpTel
import pc.android.phonelink.jmp.JmpTels

/*
 * 2.2.18 My Number setup, design v2 (owner OK, Dec 17, 2026): pick a number in the app, confirm, done.
 * Existing KeyLine theme and helpers only. "By JMP" on every screen. The number list comes from JMP's own public page
 * (JmpTels), read from the phone. No phone permission, no SIM or locale prefill.
 */

/** Step 1: search JMP's list by area code, city or digits, with suggested area-code chips. One tap per number. */
@Composable
fun JmpPickNumberScreen(
    search: suspend (String) -> List<JmpTel>,
    onPick: (JmpTel) -> Unit,
    onBring: () -> Unit,
    onBack: () -> Unit,
    opener: LinkOpener = rememberJmpBrowser(),
    initialQuery: String = "",
    favorites: List<pc.android.phonelink.jmp.JmpFavorite> = emptyList(),
    onToggleFavorite: ((JmpTel) -> Unit)? = null,
    /** 2.2.22: kept by the parent flow, so Back from the confirm screen returns to the same spot. */
    browse: JmpPickBrowseState? = null,
    /** 2.2.31: re-checks saved numbers for live availability when Saved view opens. */
    onCheckSaved: (() -> Unit)? = null,
    extraLine: Boolean = LocalExtraLinePrice.current,
) {
    val localBrowse = remember { JmpPickBrowseState(initialQuery) }
    val browse = browse ?: localBrowse
    var query by browse.queryState
    var results by browse.resultsState
    var resultsQ by browse.resultsQState
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        failed = false
        if (!JmpTels.searchable(query)) { results = null; resultsQ = null; loading = false; return@LaunchedEffect }
        if (resultsQ == query && results != null) { loading = false; return@LaunchedEffect }
        results = null; resultsQ = null
        delay(if (query.length == 3 && query.all { it.isDigit() }) 0L else 600L)
        loading = true
        runCatching { search(query) }.onSuccess { results = it; resultsQ = query }.onFailure { failed = true }
        loading = false
    }
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding().verticalScroll(browse.scrollState).padding(16.dp).testTag("kl-pick"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        JmpTop(PhoneLinkCopy.PICK_TITLE, "kl-pick", onBack)
        if (extraLine) Small(PhoneLinkCopy.EXTRA_LINE_NOTE, "kl-pick-extra-line-note")
        OutlinedTextField(
            value = query, onValueChange = { query = it.take(40) }, label = { Text(PhoneLinkCopy.PICK_HINT) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("kl-pick-search"), shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
                focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted, focusedTextColor = KeylineColors.Text,
                unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("kl-pick-chips"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JmpTels.SUGGESTED_AREA_CODES.forEach { ac ->
                val on = query.trim() == ac
                Text(ac, color = if (on) KeylineColors.Accent else KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(CircleShape).background(KeylineColors.SurfaceHigh)
                        .border(1.dp, if (on) KeylineColors.Accent else KeylineColors.Outline, CircleShape)
                        .clickable { query = ac }.padding(horizontal = 16.dp, vertical = 9.dp).testTag("kl-pick-chip-$ac"))
            }
        }
        if (loading) Small(PhoneLinkCopy.PICK_SEARCHING, "kl-pick-searching")
        if (failed) Text(PhoneLinkCopy.PICK_ERROR, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-pick-error"))
        // 2.2.22: "★ Saved (N)" while searching, so starred numbers stay reachable.
        if (favorites.isNotEmpty() && JmpTels.searchable(query)) {
            SavedPickChip(favorites.size, browse.savedOnlyState.value) { val next = !browse.savedOnlyState.value; browse.savedOnlyState.value = next; if (next) onCheckSaved?.invoke() }
        }
        if (browse.savedOnlyState.value && favorites.isNotEmpty() && JmpTels.searchable(query)) {
            favorites.forEach { f ->
                val t = f.tel
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
                        .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .clickable { onPick(t) }.padding(horizontal = 14.dp, vertical = 14.dp).testTag("kl-pick-saved-${t.e164}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t.pretty, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(8.dp))
                    Text(t.place, color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(pc.android.phonelink.jmp.JmpPrefill.priceLabel(t.extra, extraLine), color = KeylineColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, softWrap = false, modifier = Modifier.testTag("kl-pick-saved-price-${t.e164}"))
                    if (onToggleFavorite != null) {
                        IconButton(onClick = { onToggleFavorite(t) }, modifier = Modifier.size(36.dp).testTag("kl-pick-saved-star-${t.e164}")) {
                            Icon(Icons.Default.Star, contentDescription = PhoneLinkCopy.GN_STAR_REMOVE, tint = KeylineColors.Accent, modifier = Modifier.size(20.dp))
                        }
                    }
                    Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Accent)
                }
            }
        } else results?.let { list ->
            if (list.isEmpty()) Small(PhoneLinkCopy.PICK_NONE, "kl-pick-none")
            list.forEach { t ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
                        .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .clickable { onPick(t) }.padding(horizontal = 14.dp, vertical = 14.dp).testTag("kl-pick-tel-${t.e164}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t.pretty, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(8.dp))
                    Text(t.place, color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                    // 2.2.27: price on every number row.
                    Spacer(Modifier.width(8.dp))
                    Text(pc.android.phonelink.jmp.JmpPrefill.priceLabel(t.extra, extraLine), color = KeylineColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, softWrap = false, modifier = Modifier.testTag("kl-pick-price-${t.e164}"))
                    // 2.2.21: star to save, on every number list.
                    if (onToggleFavorite != null) {
                        val starred = pc.android.phonelink.jmp.JmpFavorites.isFavorite(favorites, t.e164)
                        IconButton(onClick = { onToggleFavorite(t) }, modifier = Modifier.size(36.dp).testTag("kl-pick-star-${t.e164}")) {
                            Icon(Icons.Default.Star, contentDescription = if (starred) PhoneLinkCopy.GN_STAR_REMOVE else PhoneLinkCopy.GN_STAR_ADD,
                                tint = if (starred) KeylineColors.Accent else KeylineColors.Muted, modifier = Modifier.size(20.dp))
                        }
                    }
                    Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Accent)
                }
            }
            if (list.isNotEmpty()) Small(PhoneLinkCopy.PICK_FROM, "kl-pick-from")
        }
        TextButton(onBring, Modifier.align(Alignment.CenterHorizontally).testTag("kl-pick-bring")) {
            Text(PhoneLinkCopy.ONB_BRING, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
        }
        JmpLegalDetails(opener)
    }
}

/** Step 2: the picked number and JMP's sign-up notice, then Continue (one sign-up per tap). */
@Composable
fun JmpConfirmNumberScreen(
    tel: JmpTel, working: Boolean, error: String?, onContinue: () -> Unit, onBack: () -> Unit, opener: LinkOpener = rememberJmpBrowser(),
) = Column(
    Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-confirm"),
    verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    JmpTop(PhoneLinkCopy.CONFIRM_TITLE, "kl-confirm", onBack)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tel.pretty, color = KeylineColors.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-confirm-number"))
        if (tel.place.isNotBlank()) Text(tel.place, color = KeylineColors.Muted, fontSize = 15.sp)
    }
    ConsentLine(opener)
    if (working) Text(PhoneLinkCopy.ONB_WORKING, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-confirm-working"))
    error?.let { Text(it, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-confirm-error")) }
    Primary(PhoneLinkCopy.CONFIRM_GO, "kl-confirm-go", enabled = !working, onClick = onContinue)
    JmpLegalDetails(opener)
}

/** Step 3 (owner, Dec 17, 2026): only the number, "Ready to use" and one Done button. */
@Composable
fun JmpDoneScreen(number: String, onDone: () -> Unit) = Column(
    Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-done"),
    verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    JmpTop(PhoneLinkCopy.MY_NUMBER, "kl-done", onDone)
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(KeylineColors.Accent.copy(alpha = 0.16f)).border(2.dp, KeylineColors.Accent, CircleShape),
            contentAlignment = Alignment.Center) { Icon(Icons.Default.Check, null, tint = KeylineColors.Accent, modifier = Modifier.size(40.dp)) }
        Text(number, color = KeylineColors.Accent, fontSize = 32.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.testTag("kl-done-number"))
        Text(PhoneLinkCopy.DONE_READY, color = KeylineColors.Text, fontSize = 18.sp, modifier = Modifier.testTag("kl-done-ready"))
    }
    Spacer(Modifier.height(8.dp))
    Primary(PhoneLinkCopy.DONE, "kl-done-button", onClick = onDone)
}

/** 2.2.22: search text, loaded numbers and scroll position of the older number search, kept by the parent flow. */
class JmpPickBrowseState(initialQuery: String = "") {
    val queryState = mutableStateOf(initialQuery)
    val resultsState = mutableStateOf<List<JmpTel>?>(null)
    val resultsQState = mutableStateOf<String?>(null)
    val scrollState = ScrollState(0)
    /** 2.2.22: "★ Saved (N)" filter is on. */
    val savedOnlyState = mutableStateOf(false)
}

@Composable
private fun SavedPickChip(n: Int, on: Boolean, onClick: () -> Unit) = Text(
    "★ " + PhoneLinkCopy.GN_SAVED_NUMBERS + " (" + n + ")",
    color = if (on) KeylineColors.Accent else KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.clip(CircleShape).background(KeylineColors.SurfaceHigh)
        .border(1.dp, if (on) KeylineColors.Accent else KeylineColors.Outline, CircleShape)
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp).testTag("kl-pick-saved-chip"))

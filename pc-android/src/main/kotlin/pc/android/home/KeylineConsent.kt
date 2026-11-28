package pc.android.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * KeyLine 2.0 consent (27 Nov 2026: "one tap agree to enter"). Copy: 14.1 Legal, build-1.1.0/legal-2.0/consent.txt,
 * copied exactly (A first launch, B one-time sheet for 1.x users, C updated terms). Shown before any server contact:
 * on a fresh install no profile exists yet, so the chat engine has not started; on an upgrade the engine is not started
 * until Agree (Core.kt). Nothing preselected, no sign-up. The documents are bundled plain text (assets/legal).
 *
 * FINAL: owner approved terms.txt and privacy-2.0.txt on 28 Nov 2026 (effective 28 November 2026). [LEGAL_DRAFT] is false; the
 * release gate (scripts/check-keyline-legal-approved.py) fails while it is true or the bundled texts still say DRAFT.
 */
object KeylineConsent {
    const val LEGAL_DRAFT = false
    /** Doc versions stored in the on-device record. Bump one to show variant C (with an [UpdateNote]) once more. */
    const val TERMS_VERSION = "2.0"
    const val PRIVACY_VERSION = "2.0"
    /** The one place the Terms/Privacy effective date is set. The bundled texts keep "[EFFECTIVE DATE]" and the app fills it in
     *  from here. Set at release. The release gate fails while it is still the placeholder. */
    const val EFFECTIVE_DATE = "28 November 2026"
    const val EFFECTIVE_DATE_TOKEN = "[EFFECTIVE DATE]"
    fun fillEffectiveDate(text: String) = text.replace(EFFECTIVE_DATE_TOKEN, EFFECTIVE_DATE)

    private val LABEL = Regex("""^[A-Z][A-Za-z]*(?: [A-Za-z]+){0,4}\. [A-Z]""")
    private val LIST_ITEM = Regex("""^\s*(?:[-*\u2022]|\d+[.)])\s""")
    private fun isHeading(lines: List<String>, i: Int): Boolean {
        val l = lines[i].trim()
        return l.isNotEmpty() && l.any { it.isLetter() } && l.none { it.isLowerCase() } && (i == 0 || lines[i - 1].isBlank())
    }

    /**
     * Display-only reflow of Legal's hard-wrapped plain text (14.1: hard breaks made the viewer ragged). Words are never
     * changed. A line is joined to the next one when it was a wrap: the next word would not have fit within the
     * text's wrap width (98th percentile of line lengths, -2 slack), or the line stops mid-sentence and the next starts
     * lowercase, or the next line is an indented continuation of a list item. Blank lines (paragraphs), headings (an
     * all-caps line after a blank line), list items ("- ", "1. ") and labelled paragraphs ("Retention. We ...") keep
     * their own lines.
     */
    fun reflow(text: String): String {
        val lines = text.replace("\r\n", "\n").split("\n")
        val lens = lines.filter { it.isNotBlank() }.map { it.trimEnd().length }.sorted()
        val width = if (lens.isEmpty()) 0 else lens[minOf(lens.size - 1, (lens.size * 0.98).toInt())]
        val out = StringBuilder()
        var join = false
        for (i in lines.indices) {
            val cur = lines[i].trimEnd()
            out.append(if (join) cur.trimStart() else cur)
            val next = lines.getOrNull(i + 1) ?: break
            val firstWord = next.trim().substringBefore(' ')
            join = cur.isNotBlank() && next.isNotBlank() && !isHeading(lines, i) && !isHeading(lines, i + 1) && !LIST_ITEM.containsMatchIn(next) &&
                !(cur.endsWith(".") && LABEL.containsMatchIn(next)) && (
                cur.length + 1 + firstWord.length > width - 2 ||
                (cur.last() !in ".:;!?" && next.trim().first().isLowerCase()) ||
                (next.startsWith("  ") && (LIST_ITEM.containsMatchIn(cur) || cur.startsWith("  "))))
            out.append(if (join) " " else "\n")
        }
        return out.toString()
    }
    const val NOTICE = "KeyLine is an app for using the SimpleX network."
    const val AGREE = "Agree and continue"

    // A. FIRST LAUNCH
    const val A_TITLE = "Welcome to KeyLine"
    val A_BODY = listOf(
        NOTICE,
        "KeyLine has no accounts. Your chats, private groups and calls are end-to-end encrypted and stay on your phone. Public groups are not end-to-end encrypted. To deliver messages, the app connects to relay servers run by third parties (SimpleX Chat Ltd and Flux), not by KeyLine.",
        "KeyLine is not a phone service. It cannot call 911, 112 or any other emergency number.",
        "By tapping \"Agree and continue\", you confirm that you are 13 or older (and, if the law where you live requires it, a parent or guardian agrees to these terms for you), and you agree to:",
    )
    const val A_DECLINE = "Close app"
    const val A_SMALL_PRINT = "You can read all of these now, before the app connects to any relay. KeyLine source code (AGPLv3): Settings > Legal > Source code."

    // B. ONE-TIME SHEET FOR EXISTING 1.x USERS
    const val B_TITLE = "Updated terms for KeyLine"
    val B_BODY = listOf(
        NOTICE,
        "This update adds KeyLine Terms of Use and an updated Privacy Policy, and asks you to accept the relay operators' Conditions of Use. Your chats and contacts are not changed.",
        "KeyLine is not a phone service and cannot call emergency numbers.",
        "By tapping \"Agree and continue\", you confirm that you are 13 or older (and, if the law where you live requires it, a parent or guardian agrees to these terms for you), and you agree to:",
    )
    const val B_DECLINE = "Not now (close app)"

    // C. UPDATED-TERMS PROMPT
    const val C_TITLE = "Terms updated"
    const val C_DECLINE = "Close app"
    data class UpdateNote(val documentName: String, val date: String, val summary: String) {
        fun body() = "$documentName changed on $date. What changed: $summary."
    }
    /** Filled in when Legal makes a material change to a KeyLine document (none in 2.0). */
    val UPDATE_NOTES: List<UpdateNote> = emptyList()
    const val C_READ = "read the new version"

    enum class Doc(val consentLabel: String, val shortLabel: String, val asset: String, val tag: String) {
        CONDITIONS("The Conditions of Use of the preset relay operators", "Relay operators' Conditions of Use", "legal/relay-conditions.txt", "kl-consent-conditions"),
        TERMS("KeyLine Terms of Use", "KeyLine Terms of Use", "legal/terms.txt", "kl-consent-terms"),
        PRIVACY("KeyLine Privacy Policy", "KeyLine Privacy Policy", "legal/privacy-2.0.txt", "kl-consent-privacy"),
    }

    enum class Variant { FIRST_LAUNCH, EXISTING_1X, UPDATED }

    /** On-device record only (nothing is sent anywhere): conditions id, doc versions, timestamp. */
    data class Record(val conditionsId: Long, val termsVersion: String, val privacyVersion: String, val acceptedAtMs: Long) {
        fun encode() = "$conditionsId;$termsVersion;$privacyVersion;$acceptedAtMs"
        companion object {
            fun decode(s: String?): Record? = s?.split(';')?.takeIf { it.size == 4 }?.let {
                val id = it[0].toLongOrNull(); val at = it[3].toLongOrNull()
                if (id == null || at == null) null else Record(id, it[1], it[2], at)
            }
        }
    }

    fun current(conditionsId: Long, now: Long) = Record(conditionsId, TERMS_VERSION, PRIVACY_VERSION, now)

    /** Which screen, or null when nothing is needed. [hasProfile] = an existing (1.x) install. */
    fun variant(record: Record?, hasProfile: Boolean, operatorsUpdatedConditions: Boolean): Variant? = when {
        record == null -> if (hasProfile) Variant.EXISTING_1X else Variant.FIRST_LAUNCH
        record.termsVersion != TERMS_VERSION || record.privacyVersion != PRIVACY_VERSION -> Variant.UPDATED
        operatorsUpdatedConditions -> Variant.UPDATED
        else -> null
    }

    /** The chat engine (and so every relay, Tor and TURN contact) waits for this: only a missing record blocks start. */
    fun blocksChatStart(record: Record?): Boolean = record == null
}

@Composable
fun KeylineConsentScreen(
    variant: KeylineConsent.Variant,
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    onOpen: (KeylineConsent.Doc) -> Unit,
    busy: Boolean = false,
    updateNotes: List<KeylineConsent.UpdateNote> = KeylineConsent.UPDATE_NOTES,
    /** Relay operators' conditions changed: upstream's own wording (MR.strings.view_updated_conditions), per Legal C. */
    upstreamConditionsLink: String = "View updated conditions",
) {
    val title: String; val body: List<String>; val decline: String
    when (variant) {
        KeylineConsent.Variant.FIRST_LAUNCH -> { title = KeylineConsent.A_TITLE; body = KeylineConsent.A_BODY; decline = KeylineConsent.A_DECLINE }
        KeylineConsent.Variant.EXISTING_1X -> { title = KeylineConsent.B_TITLE; body = KeylineConsent.B_BODY; decline = KeylineConsent.B_DECLINE }
        KeylineConsent.Variant.UPDATED -> { title = KeylineConsent.C_TITLE; body = updateNotes.map { it.body() }; decline = KeylineConsent.C_DECLINE }
    }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp).testTag("kl-consent")) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.height(16.dp))
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text, modifier = Modifier.testTag("kl-consent-title"))
            body.forEachIndexed { i, p ->
                Text(p, fontSize = 15.sp, color = if (i == 0) KeylineColors.Text else KeylineColors.Muted,
                    modifier = if (p == KeylineConsent.NOTICE) Modifier.testTag("kl-consent-notice") else Modifier)
            }
            if (variant == KeylineConsent.Variant.UPDATED) {
                // KeyLine document notes link to the new version; operator conditions use upstream's wording
                TextButton({ onOpen(KeylineConsent.Doc.CONDITIONS) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.testTag("kl-consent-updated-link")) {
                    Text(if (updateNotes.isEmpty()) upstreamConditionsLink else KeylineConsent.C_READ, color = KeylineColors.Blue, fontSize = 15.sp)
                }
            } else KeylineConsent.Doc.values().forEachIndexed { i, d ->
                // Same look as a TextButton (blue 15 sp, 36 dp min height), but a plain clickable Text: in a TextButton a label that
                // wraps to two lines was clipped at the left edge (render 2.0-18).
                Text("${i + 1}. ${if (variant == KeylineConsent.Variant.FIRST_LAUNCH) d.consentLabel else d.shortLabel}", color = KeylineColors.Blue, fontSize = 15.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp).clickable(role = androidx.compose.ui.semantics.Role.Button) { onOpen(d) }
                        .wrapContentHeight(Alignment.CenterVertically).testTag(d.tag))
            }
        }
        // Same button as the welcome screen's "Create my account" (no new styling)
        Button(onAgree, Modifier.fillMaxWidth().height(56.dp).testTag("kl-consent-agree"), enabled = !busy, shape = CircleShape,
            colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
            Text(KeylineConsent.AGREE, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onDecline, Modifier.fillMaxWidth().testTag("kl-consent-decline")) { Text(decline, color = KeylineColors.Muted, fontSize = 15.sp) }
        if (variant == KeylineConsent.Variant.FIRST_LAUNCH)
            Text(KeylineConsent.A_SMALL_PRINT, fontSize = 12.sp, color = KeylineColors.Dim, modifier = Modifier.testTag("kl-consent-small-print"))
    }
}

/** One bundled legal document, plain text from assets (never from the network). */
@Composable
fun KeylineLegalDocScreen(doc: KeylineConsent.Doc, onBack: () -> Unit, text: String? = null) {
    val ctx = LocalContext.current
    val body = remember(doc, text) { KeylineConsent.reflow(KeylineConsent.fillEffectiveDate(text ?: runCatching { ctx.assets.open(doc.asset).bufferedReader().use { it.readText() } }.getOrDefault(""))) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().padding(16.dp).testTag("kl-legal-doc"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(doc.shortLabel, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text) }
        val paras = remember(body) { body.split("\n\n") }
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().testTag("kl-legal-doc-text"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(paras.size) { i -> Text(paras[i], color = KeylineColors.Muted, fontSize = 13.sp) }
        }
    }
}

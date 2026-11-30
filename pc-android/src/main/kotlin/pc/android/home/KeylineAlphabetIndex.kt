package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A–Z (or custom) fast-scroll index: tap or drag on a letter to jump.
 * Letters with no rows are dimmed; the caller decides the jump target
 * (typically the letter itself, or the next one that has rows).
 *
 * Visuals match the Get-a-number country picker: 24.dp strip, existing
 * KeylineColors / typography, no overlay over the list's reserved end gutter.
 */
@Composable
fun AlphabetIndex(
    available: Set<Char>,
    modifier: Modifier = Modifier,
    letters: List<Char> = ('A'..'Z').toList(),
    fillHeight: Boolean = false,
    hapticOnChange: Boolean = false,
    stripDescription: String = "Alphabet index. Jump to countries by first letter.",
    letterDescription: (Char, Boolean) -> String = { ch, has ->
        if (has) "Jump to countries starting with $ch"
        else "No countries start with $ch; jumps to the next letter"
    },
    onLetter: (Char) -> Unit,
) {
    var heightPx by remember { mutableIntStateOf(1) }
    var last by remember { mutableStateOf<Char?>(null) }
    val haptic = LocalHapticFeedback.current
    fun pick(y: Float) {
        if (letters.isEmpty()) return
        val i = ((y / heightPx) * letters.size).toInt().coerceIn(0, letters.lastIndex)
        val ch = letters[i]
        if (ch != last) {
            last = ch
            if (hapticOnChange) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onLetter(ch)
        }
    }
    val sizeMod = if (fillHeight) Modifier.fillMaxHeight() else Modifier
    Column(
        modifier.then(sizeMod).width(24.dp).clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface.copy(alpha = 0.85f))
            .padding(vertical = 6.dp)
            .onSizeChanged { heightPx = it.height.coerceAtLeast(1) }
            .pointerInput(letters) { detectTapGestures { o -> last = null; pick(o.y) } }
            .pointerInput(letters) {
                detectVerticalDragGestures(onDragStart = { o -> last = null; pick(o.y) }, onDragEnd = { last = null }) { change, _ ->
                    pick(change.position.y)
                }
            }
            .semantics { contentDescription = stripDescription }
            .testTag("kl-az-index"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (fillHeight) Arrangement.SpaceEvenly else Arrangement.Top,
    ) {
        letters.forEach { ch ->
            val has = ch in available
            val letter = @Composable {
                Text(
                    ch.toString(),
                    color = if (has) KeylineColors.Accent else KeylineColors.Dim.copy(alpha = 0.5f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.testTag("kl-az-$ch").semantics {
                        contentDescription = letterDescription(ch, has)
                        onClick(label = "Jump to $ch") { onLetter(ch); true }
                    },
                )
            }
            if (fillHeight) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { letter() }
            } else {
                Box(Modifier.padding(vertical = 1.dp), contentAlignment = Alignment.Center) { letter() }
            }
        }
    }
}

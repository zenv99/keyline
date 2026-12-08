package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * KeyLine 2.2.12: "Keep KeyLine running". Some phone makers stop background apps on top of Android's own battery
 * setting (dontkillmyapp.com), so calls and messages arrive late. One short checklist: Android battery Unrestricted
 * (checked for real) and the maker's own switch (can't be read, so no tick). Nothing changes without a tap.
 */
enum class PhoneMaker { OPPO, XIAOMI, SAMSUNG, OTHER }

/** Build.MANUFACTURER / Build.BRAND to the maker's battery family. Realme and OnePlus run Oppo's ColorOS. */
fun phoneMakerOf(manufacturer: String?, brand: String?): PhoneMaker {
    val s = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase()
    return when {
        listOf("oppo", "realme", "oneplus", "oplus").any { it in s } -> PhoneMaker.OPPO
        listOf("xiaomi", "redmi", "poco").any { it in s } -> PhoneMaker.XIAOMI
        "samsung" in s -> PhoneMaker.SAMSUNG
        else -> PhoneMaker.OTHER
    }
}

/** A screen to try. [Maker] is an explicit activity in the maker's settings app (names vary by version). */
sealed class KeepRunningTarget {
    data class Maker(val pkg: String, val cls: String) : KeepRunningTarget()
    object BatteryRequest : KeepRunningTarget()
    object AppDetails : KeepRunningTarget()
    object TextOnly : KeepRunningTarget()
}

/** Known maker screens, newest first (dontkillmyapp.com and AutoStarter lists). Unconfirmed per OS version: each is checked before use. */
fun makerTargets(maker: PhoneMaker): List<KeepRunningTarget.Maker> = when (maker) {
    PhoneMaker.OPPO -> listOf(
        KeepRunningTarget.Maker("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        KeepRunningTarget.Maker("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        KeepRunningTarget.Maker("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
    )
    PhoneMaker.XIAOMI -> listOf(
        KeepRunningTarget.Maker("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    )
    PhoneMaker.SAMSUNG -> listOf(
        KeepRunningTarget.Maker("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        KeepRunningTarget.Maker("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity"),
    )
    PhoneMaker.OTHER -> emptyList()
}

/** Maker switch: the maker screen, then Android's battery request (only while not Unrestricted), then the app's page. */
fun makerStepTargets(maker: PhoneMaker, batteryUnrestricted: Boolean): List<KeepRunningTarget> =
    makerTargets(maker) + (if (batteryUnrestricted) emptyList() else listOf(KeepRunningTarget.BatteryRequest)) + KeepRunningTarget.AppDetails

/** Battery step: Android's request, then the app's page. */
val batteryStepTargets: List<KeepRunningTarget> = listOf(KeepRunningTarget.BatteryRequest, KeepRunningTarget.AppDetails)

/**
 * Tries each target once, in order: skipped if it can't be found, next one if it fails to open.
 * Returns what opened, or [KeepRunningTarget.TextOnly] (show the written steps). Never retries, never loops.
 */
fun openFirstKeepRunning(targets: List<KeepRunningTarget>, canOpen: (KeepRunningTarget) -> Boolean, open: (KeepRunningTarget) -> Boolean): KeepRunningTarget =
    targets.firstOrNull { canOpen(it) && open(it) } ?: KeepRunningTarget.TextOnly

/** Shown by itself once on the chat list, on a known maker's phone, with notifications on and no other fix showing. */
fun showKeepRunningOnHome(alreadyShown: Boolean, notificationsOff: Boolean, maker: PhoneMaker, otherFixShowing: Boolean): Boolean =
    !alreadyShown && !notificationsOff && maker != PhoneMaker.OTHER && !otherFixShowing

const val KEEP_RUNNING_TITLE = "Keep KeyLine running"
const val KEEP_RUNNING_BATTERY = "Battery: Unrestricted"
fun keepRunningMakerLine(maker: PhoneMaker): String? = when (maker) {
    PhoneMaker.OPPO -> "Allow auto-launch"
    PhoneMaker.XIAOMI -> "Turn on Autostart"
    PhoneMaker.SAMSUNG -> "Add to Never sleeping apps"
    PhoneMaker.OTHER -> null
}
/** Written steps when no screen opens. */
fun keepRunningMakerHint(maker: PhoneMaker): String = when (maker) {
    PhoneMaker.OPPO -> "Settings > Apps > KeyLine > Battery"
    PhoneMaker.XIAOMI -> "Settings > Apps > KeyLine > Autostart"
    PhoneMaker.SAMSUNG -> "Settings > Battery > Background limits"
    PhoneMaker.OTHER -> "Settings > Apps > KeyLine > Battery"
}

/** The checklist, in the same status-row style as the delivery fixes. */
@Composable
fun KeepRunningChecklist(maker: PhoneMaker, batteryUnrestricted: Boolean, onBattery: () -> KeepRunningTarget, onMaker: () -> KeepRunningTarget,
                         onDone: (() -> Unit)? = null, tag: String = "kl-keep-running") {
    var batteryHint by remember { mutableStateOf(false) }
    var makerHint by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp)).padding(12.dp).testTag(tag)) {
        Text(KEEP_RUNNING_TITLE, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        KeepRunningRow(KEEP_RUNNING_BATTERY, done = batteryUnrestricted, "$tag-battery") { batteryHint = onBattery() == KeepRunningTarget.TextOnly }
        if (batteryHint && !batteryUnrestricted) Hint(keepRunningMakerHint(PhoneMaker.OTHER))
        keepRunningMakerLine(maker)?.let { line ->
            KeepRunningRow(line, done = false, "$tag-maker") { makerHint = onMaker() == KeepRunningTarget.TextOnly }
            if (makerHint) Hint(keepRunningMakerHint(maker))
        }
        if (onDone != null) TextButton(onDone, Modifier.align(Alignment.End).testTag("$tag-done")) { Text("Done", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun KeepRunningRow(line: String, done: Boolean, tag: String, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(line, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        // Green tick only from a real check (isIgnoringBatteryOptimizations); the maker switch can't be read.
        if (done) Icon(Icons.Default.CheckCircle, "Done", tint = KeylineColors.Accent, modifier = Modifier.size(20.dp).testTag("$tag-ok"))
        else TextButton(onOpen, Modifier.testTag("$tag-open")) { Text("Open", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun Hint(text: String) = Text(text, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp))

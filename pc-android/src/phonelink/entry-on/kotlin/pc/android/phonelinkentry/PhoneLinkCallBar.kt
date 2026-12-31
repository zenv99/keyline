package pc.android.phonelinkentry

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.call.JmpCall

/** Wraps KeyLine's screens: a small "Tap to return" bar at the top while a My Number call is live and minimized. */
@Composable
fun PhoneLinkCallBarLayout(content: @Composable () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val shown by PhoneLinkCallKeeper.screenShown.collectAsState()
    var live by remember { mutableStateOf<Pair<String, JmpCall>?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            live = PhoneLinkCallKeeper.liveCall(ctx)
            delay(500)
        }
    }
    val l = live
    Column(Modifier.fillMaxSize()) {
        if (l != null && !shown) {
            Box(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top)))
                    .background(KeylineColors.Accent)
                    .clickable {
                        runCatching {
                            ctx.startActivity(Intent().setClassName(ctx.packageName, PhoneLinkEntry.CALL_ACTIVITY)
                                .setAction(PhoneLinkCallActivity.ACTION_SHOW).putExtra(PhoneLinkCallActivity.EXTRA_LINE_ID, l.first)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                    .heightIn(min = 48.dp).padding(vertical = 6.dp).testTag("kl-jmp-return-bar"),
                contentAlignment = Alignment.Center,
            ) {
                Text("Tap to return", color = KeylineColors.AccentInk, fontSize = 13.sp)
            }
        }
        val below = if (l != null && !shown) Modifier.consumeWindowInsets(
            WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
        ) else Modifier
        Box(Modifier.weight(1f).then(below)) { content() }
    }
}

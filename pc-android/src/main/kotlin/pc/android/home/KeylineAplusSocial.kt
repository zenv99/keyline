package pc.android.home

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.R

/**
 * More > A+ Social. Logo, short description and a Download button.
 *
 * The logo is the official A+ Social mark (aplussocial.tech/logo-mark.png, also
 * assets/logo-mark.png in the A+ Social repo), bundled as a local drawable. This
 * screen does not fetch anything. Download opens the system browser with
 * [Intent.ACTION_VIEW]; no new permissions.
 */
object AplusSocialCopy {
    const val TITLE = "A+ Social"
    const val FROM_OUR_TEAM = "From our team"
    /** Official on-page lead from aplussocial.tech (retrieved 28 Nov 2026). */
    const val DESCRIPTION = "One free app to meet the people around you: new friends, dates, things to do and a local marketplace. No swiping, no paywall, and every message is translated into your language."
    /** Same disclosure shape as the KeyLine keyboard page: "Secure Keyboard is our own keyboard app." */
    const val DISCLOSURE = "A+ Social is our own app."
    const val AGE = "18+."
    const val DOWNLOAD = "Download"
    const val OPENS_IN_BROWSER = "Opens in your browser."
    /** Official download path. Self-updating: the site can point this URL at the newest package. */
    const val DOWNLOAD_URL = "https://aplussocial.tech/android-beta"
}

fun aplusDownloadIntent(url: String = AplusSocialCopy.DOWNLOAD_URL): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse(url))

/** Opens [AplusSocialCopy.DOWNLOAD_URL] in the system browser. No new permission is required. */
fun openAplusDownload(ctx: Context, url: String = AplusSocialCopy.DOWNLOAD_URL): Boolean = try {
    val intent = aplusDownloadIntent(url)
    if (ctx !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    ctx.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
}

@Composable
fun AplusSocialScreen(openUrl: (String) -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("kl-aplus"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface)
                .border(1.dp, KeylineColors.Outline, RoundedCornerShape(18.dp)).padding(20.dp).testTag("kl-aplus-card"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Image(
                painterResource(R.drawable.ic_aplus_social_logo),
                AplusSocialCopy.TITLE,
                Modifier.size(96.dp).testTag("kl-aplus-logo"),
            )
            Text(AplusSocialCopy.TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("kl-aplus-title"))
            Text(AplusSocialCopy.FROM_OUR_TEAM, color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("kl-aplus-from-team"))
            Text(AplusSocialCopy.DESCRIPTION, color = KeylineColors.Text, fontSize = 15.sp,
                modifier = Modifier.testTag("kl-aplus-description"))
            Text(AplusSocialCopy.DISCLOSURE, color = KeylineColors.Muted, fontSize = 13.sp,
                modifier = Modifier.testTag("kl-aplus-disclosure"))
            Text(AplusSocialCopy.AGE, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.testTag("kl-aplus-age"))
            Box(
                Modifier.fillMaxWidth().height(46.dp).clip(CircleShape).background(KeylineColors.Accent)
                    .clickable { openUrl(AplusSocialCopy.DOWNLOAD_URL) }.testTag("kl-aplus-download"),
                contentAlignment = Alignment.Center,
            ) {
                Text(AplusSocialCopy.DOWNLOAD, color = KeylineColors.AccentInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(AplusSocialCopy.OPENS_IN_BROWSER, color = KeylineColors.Dim, fontSize = 12.sp,
                modifier = Modifier.testTag("kl-aplus-opens"))
        }
    }
}

@Composable
fun AplusSocialScreenForApp() {
    val ctx = LocalContext.current
    AplusSocialScreen(openUrl = { openAplusDownload(ctx, it) })
}

package pc.android.home

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.R

/**
 * 2.2.4 Social tab landing (More, immediately right of Gear).
 * Benefit lines are from archonaerospace.com/software (29 Nov 2026), not invented.
 * Download opens [SOFTWARE_URL] in the system browser — no webview.
 * [SOFTWARE_URL] is the single A+ Social download constant (KeylineTeamApps.APLUS_SOFTWARE_URL).
 * The credit line opens [ARCHON_SOFTWARE_URL] the same way.
 */
object KeylineSocial {
    const val SOFTWARE_URL = KeylineTeamApps.APLUS_SOFTWARE_URL
    const val ARCHON_SOFTWARE_URL = KeylineTeamApps.ARCHON_SOFTWARE_URL
    const val CREDIT = "A project of Archon Aerospace Inc"
    val BENEFITS = listOf(
        "See who's nearby on a map and chat right away — no swiping, no matching",
        "Messages can be translated into your language",
        "Messages are erased after 7 days",
    )

    fun openUrl(ctx: android.content.Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }

    fun openDownload(ctx: android.content.Context) = openUrl(ctx, SOFTWARE_URL)

    fun openCredit(ctx: android.content.Context) = openUrl(ctx, ARCHON_SOFTWARE_URL)

    /** Host + path of the download URL, for the caption under the button. */
    fun downloadCaption(url: String = SOFTWARE_URL): String =
        url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
}

@Composable
fun SocialLanding() {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp).testTag("kl-social-landing"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(0.8f))
        Image(
            painterResource(R.drawable.ic_aplus_social),
            contentDescription = KeylineTeamApps.APLUS_TITLE,
            modifier = Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)),
        )
        Spacer(Modifier.height(20.dp))
        Text(
            KeylineTeamApps.APLUS_TITLE,
            color = KeylineColors.Text,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("kl-social-headline"),
        )
        Spacer(Modifier.height(16.dp))
        KeylineSocial.BENEFITS.forEach { line ->
            Text(
                line,
                color = KeylineColors.Muted,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 8.dp).fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(28.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(KeylineColors.Accent)
                .clickable { KeylineSocial.openDownload(ctx) }
                .testTag("kl-social-download"),
            contentAlignment = Alignment.Center,
        ) {
            Text("Download", color = KeylineColors.AccentInk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(KeylineSocial.downloadCaption(), color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.testTag("kl-social-download-caption"))
        Spacer(Modifier.weight(1f))
        Text(
            KeylineSocial.CREDIT,
            color = KeylineColors.Blue,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(bottom = 20.dp)
                .clickable { KeylineSocial.openCredit(ctx) }
                .testTag("kl-social-credit"),
        )
    }
}

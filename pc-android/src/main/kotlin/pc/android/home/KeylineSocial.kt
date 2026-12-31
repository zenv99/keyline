package pc.android.home

import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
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
 * Download and other A+ Social links open [SOFTWARE_URL] (the homepage, not /app/) in a
 * Custom Tab of the user's default browser. No WebView. If no Custom Tabs provider is
 * available, falls back to a plain ACTION_VIEW, as before. The site itself sends a
 * logged-in user onward. The credit line still opens [ARCHON_SOFTWARE_URL] with ACTION_VIEW.
 * [SOFTWARE_URL] is the single A+ Social constant (KeylineTeamApps.APLUS_SOFTWARE_URL).
 */
object KeylineSocial {
    const val SOFTWARE_URL = KeylineTeamApps.APLUS_SOFTWARE_URL
    const val ARCHON_SOFTWARE_URL = KeylineTeamApps.ARCHON_SOFTWARE_URL
    const val CREDIT = "A project of Archon Aerospace Inc"
    val BENEFITS = listOf(
        "See who's nearby on a map and chat right away — no swiping, no matching",
        "Find local events and meet people there",
        "Make friends, date, and buy and sell nearby, all free",
    )

    /**
     * Preference list passed to [CustomTabsClient.getPackageName]. Empty, so the default
     * VIEW handler wins when it supports Custom Tabs (Vanadium on GrapheneOS). Never a
     * Chrome-only list.
     */
    val CUSTOM_TAB_PREFERRED_PACKAGES: List<String> = emptyList()

    fun interface CustomTabProvider {
        /** Package that supports Custom Tabs, or null to use a plain ACTION_VIEW. */
        fun find(ctx: android.content.Context): String?
    }

    val DefaultCustomTabProvider = CustomTabProvider { ctx ->
        CustomTabsClient.getPackageName(ctx, CUSTOM_TAB_PREFERRED_PACKAGES)
    }

    /** Plain ACTION_VIEW (Archon credit line). */
    fun openUrl(ctx: android.content.Context, url: String) {
        ctx.startActivity(viewIntent(url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Social-tab Download and any other A+ Social button. */
    fun openDownload(ctx: android.content.Context, provider: CustomTabProvider = DefaultCustomTabProvider) =
        openAplus(ctx, SOFTWARE_URL, provider)

    fun openAplus(ctx: android.content.Context, url: String = SOFTWARE_URL, provider: CustomTabProvider = DefaultCustomTabProvider) {
        val pkg = provider.find(ctx)
        val intent = aplusViewIntent(url, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
        if (!ok && pkg != null) {
            ctx.startActivity(viewIntent(url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun openCredit(ctx: android.content.Context) = openUrl(ctx, ARCHON_SOFTWARE_URL)

    fun viewIntent(url: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))

    /**
     * Intent for an A+ Social URL. When [customTabPackage] is set, it is a Custom Tab
     * bound to that package (the default browser). When null, it is the existing ACTION_VIEW.
     */
    fun aplusViewIntent(url: String = SOFTWARE_URL, customTabPackage: String?): Intent {
        val uri = Uri.parse(url)
        if (customTabPackage.isNullOrEmpty()) return viewIntent(url)
        return CustomTabsIntent.Builder().build().intent.apply {
            data = uri
            setPackage(customTabPackage)
        }
    }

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
            color = KeylineColors.Dim,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(bottom = 20.dp)
                .clickable { KeylineSocial.openCredit(ctx) }
                .testTag("kl-social-credit"),
        )
    }
}

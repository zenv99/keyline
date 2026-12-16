package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Left side menu (owner, Dec 16, 2026 11:44 AM: "Add a new left side menu with My Number"). Only in builds with
 * Phone Link (-Pkeyline.phonelink=true). Existing KeyLine colours only.
 */
@Composable
fun KeylineSideMenu(label: String, onMyNumber: () -> Unit) {
    ModalDrawerSheet(
        drawerContainerColor = KeylineColors.Surface,
        drawerContentColor = KeylineColors.Text,
        modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth(0.78f).testTag("kl-side-menu"),
    ) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 16.dp)) {
            // One row: icon above, "My" over "Number" (deliberate line break), both lines centered. The row grows with the font.
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.SurfaceHigh)
                    .clickable(onClick = onMyNumber).padding(horizontal = 8.dp, vertical = 14.dp)
                    .testTag("kl-side-menu-my-number")
                    .semantics { contentDescription = label.replace('\n', ' ') },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(KeylineColors.Surface), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Phone, null, tint = KeylineColors.Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(label, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    softWrap = true, modifier = Modifier.fillMaxWidth().testTag("kl-side-menu-my-number-label"))
            }
        }
    }
}

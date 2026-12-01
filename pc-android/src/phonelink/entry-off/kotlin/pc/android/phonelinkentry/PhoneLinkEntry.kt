package pc.android.phonelinkentry

import androidx.compose.runtime.Composable

/** Default build: Phone Link is not in the APK, so Settings shows no row (see entry-on for -Pkeyline.phonelink=true). */
object PhoneLinkEntry {
    const val AVAILABLE = false
    const val ROW_TITLE = ""
    const val ROW_SUB = ""
    @Composable fun Host(onBack: () -> Unit) {}
}

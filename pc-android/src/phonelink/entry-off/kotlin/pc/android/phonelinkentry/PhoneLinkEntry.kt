package pc.android.phonelinkentry

import androidx.compose.runtime.Composable

/** Default build: Phone Link is not in the APK, so Settings shows no row (see entry-on for -Pkeyline.phonelink=true). */
object PhoneLinkEntry {
    /** Return-to-app unlock link: Phone Link is not in this build, so it is not handled here. */
    fun handleLink(raw: String): Boolean = false
    val pendingUnlock = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val openRequest = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Built-in JMP hooks, called by SimplexService / SimplexApp. No-ops in this build. */
    fun onServiceStart(ctx: android.content.Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (String, String) -> Unit, ring: (String?) -> Unit = {}) {}
    fun onRadioWake() {}
    const val CALL_ACTIVITY = "pc.android.phonelinkentry.PhoneLinkCallActivity"
    fun onServiceStop(ctx: android.content.Context) {}
    fun onForeground(fg: Boolean) {}
    fun wireDiagnostics(log: (String) -> Unit, shareLog: () -> Unit) {}
    const val AVAILABLE = false
    /** Left side menu row (owner, Dec 16, 2026 11:44 AM: "Add a new left side menu with My Number"). Deliberate line break: "My" over "Number". */
    const val DRAWER_LABEL = ""
    /** My Number bottom-bar tab: not in this build. */
    const val TAB_LABEL = ""
    @Composable fun unreadTexts(): Int = 0
    fun licenseStatus(ctx: android.content.Context): String = pc.android.home.AboutLicenseStatus.formatPhoneLink(null)
    const val ROW_TITLE = ""
    const val ROW_SUB = ""
    @Composable fun Host(onBack: () -> Unit) {}
}

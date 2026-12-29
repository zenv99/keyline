package pc.android.phonelinkentry

import androidx.compose.runtime.Composable

/** Default build: Phone Link is not in the APK, so Settings shows no row (see entry-on for -Pkeyline.phonelink=true). */
object PhoneLinkEntry {
    /** Return-to-app unlock link: Phone Link is not in this build, so it is not handled here. */
    fun handleLink(raw: String, ctx: android.content.Context? = null): Boolean =
        // 2.2.39: Phone Link is not in this build, so an invite link is ignored (never treated as a chat link).
        raw.trim().let { it.length <= 4096 && (it.startsWith("https://keyline.tech/invite", ignoreCase = true) || it.startsWith("keyline://invite", ignoreCase = true)) }
    val pendingUnlock = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val openRequest = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Built-in JMP hooks, called by SimplexService / SimplexApp. No-ops in this build. */
    fun onServiceStart(ctx: android.content.Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (PhoneLineNote) -> Unit, ring: (String?, String) -> Unit = { _, _ -> }, read: (String, String) -> Unit = { _, _ -> }) {}
    /** 2.2.38: a text or missed-call notification was tapped: open that thread (or the Calls tab) on that line. No-op in this build. */
    fun openFromNotification(lineId: String, thread: String?, calls: Boolean) {}
    fun onRadioWake() {}
    const val CALL_ACTIVITY = "pc.android.phonelinkentry.PhoneLinkCallActivity"
    fun isAnyCallRinging(): Boolean = false
    fun endRingingCalls() {}

    fun onServiceStop(ctx: android.content.Context) {}
    fun onForeground(fg: Boolean) {}
    fun wireDiagnostics(log: (String) -> Unit, shareLog: () -> Unit) {}
    const val AVAILABLE = false
    /** Left side menu row (owner, Dec 16, 2026 11:44 AM: "Add a new left side menu with My Number"). Deliberate line break: "My" over "Number". */
    const val DRAWER_LABEL = ""
    /** My Number bottom-bar tab: not in this build. */
    const val TAB_LABEL = ""
    @Composable fun unreadTexts(): Int = 0
    /** 2.2.38: home badge = unread texts + unseen missed calls on every saved line. */
    @Composable fun phoneBadge(): Int = 0
    fun licenseStatus(ctx: android.content.Context): String = pc.android.home.AboutLicenseStatus.formatPhoneLink(null)
    const val ROW_TITLE = ""
    const val ROW_SUB = ""
    @Composable fun Host(onBack: () -> Unit, onTabsPage: (Boolean) -> Unit = {}, openSeq: Int = 0) {}

    // 2.2.41 Add contact: same calls as entry-on.
    fun hasNumber(ctx: android.content.Context): Boolean = false
    fun openThread(ctx: android.content.Context, thread: String) { openRequest.value = true }
}

package pc.android.phonelinkentry

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.JmpCommandScreen
import pc.android.phonelink.JmpConfirmNumberScreen
import pc.android.phonelink.JmpDoneScreen
import pc.android.phonelink.JmpPickNumberScreen
import pc.android.phonelink.JmpActivateScreen
import pc.android.phonelink.JmpMenuScreen
import pc.android.phonelink.JmpOnboardUi
import pc.android.phonelink.JmpStepUi
import pc.android.phonelink.JmpLineUi
import pc.android.phonelink.JmpTextsScreen
import pc.android.phonelink.JmpThreadScreen
import pc.android.phonelink.MoveNumberScreen
import pc.android.phonelink.PhoneLinkCheckoutScreen
import pc.android.phonelink.PhoneLinkLicense
import pc.android.phonelink.PhoneLinkStore
import pc.android.phonelink.jmp.JmpAccount
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpNodes
import pc.android.phonelink.jmp.JmpRuntime
import pc.android.phonelink.jmp.CmdStatus
import pc.android.phonelink.jmp.JmpSignupState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import pc.android.phonelink.GetNumberProgress
import pc.android.phonelink.GetNumberProgressStore
import pc.android.phonelink.GetNumberResume
import pc.android.phonelink.GetNumberStep
import pc.android.phonelink.GnCostsScreen
import pc.android.phonelink.GnDoneScreen
import pc.android.phonelink.GnJmpSignupScreen
import pc.android.phonelink.GnPayKeylineScreen
import pc.android.phonelink.GnPickScreen
import pc.android.phonelink.PhoneLinkPayment
import pc.android.phonelink.PhoneLinkUnlockLink
import pc.android.phonelink.PayTab
import pc.android.phonelink.PhoneLineChip
import pc.android.phonelink.PhoneLinkLanding
import pc.android.phonelink.PhoneLinkTabsScreen
import pc.android.phonelink.PhoneTab

/**
 * Settings entry for Phone Link. Compiled into the APK only with -Pkeyline.phonelink=true; otherwise the
 * entry-off stub (AVAILABLE = false) is used and Settings shows no row. Unlock is by signed unlock code, checked offline.
 * Built-in JMP (phase 1): sign-in, Texts and JMP's own forms, all behind the unlock. 2.2.16: in-app sign-up (one Jabber
 * account per tap on jabber.fr, then JMP's own register / port forms). The connection lives in KeyLine's
 * background service (SimplexService calls [onServiceStart] / [onServiceStop]).
 */
object PhoneLinkEntry {
    const val AVAILABLE = true
    /** Left side menu row (owner, Dec 16, 2026 11:44 AM: "Add a new left side menu with My Number"). Deliberate line break: "My" over "Number". */
    const val DRAWER_LABEL = "My\nNumber"
    /** Bottom-bar tab, left of Calls (owner, Dec 17, 2026: "moving my number- left of calls on bottom left home screen"). */
    const val TAB_LABEL = pc.android.phonelink.PhoneLinkCopy.MY_NUMBER

    /** Live unread texts and unseen missed calls for every saved line (shared lines too). One source for the home badge and the tab badges. */
    @Composable
    private fun lineCounts(): Map<String, pc.android.phonelink.jmp.LineCounts> {
        val ctx = LocalContext.current.applicationContext
        val ready by JmpRuntime.readyFlow.collectAsState()
        if (!ready && !JmpRuntime.isWarmedUp()) {
            LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { JmpRuntime.warmUp(ctx) } } }
            return emptyMap()
        }
        val v by JmpRuntime.linesVersion.collectAsState()
        val tick by JmpRuntime.phoneStateVersion.collectAsState()
        val flow = remember(v, tick, ready) { runCatching { JmpRuntime.lineCounts(ctx) }.getOrNull() } ?: return emptyMap()
        val counts by flow.collectAsState(emptyMap())
        return counts
    }

    /** Unread JMP texts across all saved lines. */
    @Composable
    fun unreadTexts(): Int = lineCounts().values.sumOf { it.texts }

    /** 2.2.38: My Number tab badge on home = unread texts + unseen missed calls, all lines. Equals the Texts + Calls tab badges. */
    @Composable
    fun phoneBadge(): Int = lineCounts().values.sumOf { it.total }

    fun licenseStatus(ctx: android.content.Context): String {
        val st = pc.android.phonelink.jmp.PhoneLinkStores.of(ctx).license
        return when (val r = runCatching { st.current() }.getOrNull()) {
            is PhoneLinkLicense.Result.Valid -> pc.android.home.AboutLicenseStatus.formatPhoneLink(r.license.endDate)
            is PhoneLinkLicense.Result.Expired -> pc.android.home.AboutLicenseStatus.formatPhoneLink(null, r.license.endDate)
            else -> pc.android.home.AboutLicenseStatus.formatPhoneLink(null)
        }
    }

    const val ROW_TITLE = "Phone Link"                                   // new for 14.1
    const val ROW_SUB = "Call and text regular phones with JMP"

    fun onServiceStart(ctx: Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (PhoneLineNote) -> Unit, ring: (String?, String) -> Unit = { _, _ -> }, read: (String, String) -> Unit = { _, _ -> }) =
        JmpRuntime.onServiceStart(ctx, socks, smpKeepIdleSec, notify, ring, read)
    /** SMP traffic woke the radio: JMP keepalive rides along (see JmpRuntime). */
    fun onRadioWake() = JmpRuntime.onRadioWake()
    /** Class name of the JMP call screen, for the incoming-call notification. */
    const val CALL_ACTIVITY = "pc.android.phonelinkentry.PhoneLinkCallActivity"

    fun isAnyCallRinging(): Boolean = pc.android.phonelink.jmp.JmpRuntime.isAnyCallRinging()
    /** The background service stopped: end any My Number call that is still ringing. */
    fun endRingingCalls() = pc.android.phonelink.jmp.JmpRuntime.endRingingCalls()

    fun onServiceStop(ctx: Context) = JmpRuntime.onServiceStop(ctx)
    fun onForeground(fg: Boolean) = JmpRuntime.onForeground(fg)

    @Volatile private var shareLogHook: (() -> Unit)? = null

    /** Wires sanitized step logs into KeyLine's in-app delivery log and connects the Share log button. */
    fun wireDiagnostics(log: (String) -> Unit, shareLog: () -> Unit) {
        pc.android.phonelink.jmp.JmpConnect.log = { s ->
            runCatching { android.util.Log.w("KeyLineJmp", s) }
            runCatching { log(s) }
        }
        shareLogHook = shareLog
    }

    /**
     * Return-to-app unlock link (https://unlock.keyline.tech/open#c=..., keyline://unlock#c=...), from MainActivity.
     * Only hands the code to the My Number screen, which checks it offline (PhoneLinkStore). "" = a damaged link.
     * Never logged.
     */
    fun handleLink(raw: String, ctx: android.content.Context? = null): Boolean {
        // 2.2.39: invite link with a friend's referral code. Only saves the code for the sign-up screen (prefill only) and opens
        // My Number, unless this phone already has a number: then nothing changes. The code is never logged.
        if (pc.android.phonelink.InviteLink.isInviteLink(raw)) {
            val code = pc.android.phonelink.InviteLink.code(raw)
            // Saved for the sign-up screen only; if this phone already has a number, nothing is saved or opened.
            if (code != null && ctx != null && !hasNumberOrUnknown(ctx)) {
                runCatching { pc.android.phonelink.InviteCodeStore(java.io.File(ctx.applicationContext.noBackupFilesDir, "phonelink")).save(code) }
                inviteOpen.value = true
                openRequest.value = true
            }
            return true
        }
        if (pc.android.phonelink.jmp.JmpSharedLine.isShareLineLink(raw)) {
            pendingShareLine.value = raw.trim()
            openRequest.value = true
            return true
        }
        if (!PhoneLinkUnlockLink.isUnlockLink(raw)) return false
        pendingUnlock.value = PhoneLinkUnlockLink.code(raw) ?: ""
        openRequest.value = true
        return true
    }
    /** A code from [handleLink] waiting for the My Number screen. */
    val pendingUnlock = MutableStateFlow<String?>(null)
    /** A shared-line invite link from [handleLink] waiting for the Phone Link screen. */
    val pendingShareLine = MutableStateFlow<String?>(null)
    /**
     * 2.2.39: true if a line with a phone number is saved. If there are no saved lines at all, false (a fresh phone; reading
     * the saved lines needs the Android key store). If lines exist but can't be read, true, so an invite never touches them.
     */
    private fun hasNumberOrUnknown(ctx: android.content.Context): Boolean =
        runCatching { pc.android.phonelink.jmp.JmpRuntime.anyPhoneNumber(ctx.applicationContext) }.getOrElse {
            runCatching { java.io.File(ctx.applicationContext.noBackupFilesDir, "jmp").listFiles()?.isNotEmpty() ?: false }.getOrDefault(true)
        }

    /** 2.2.39: an invite link asked for the phone number sign-up (only set when this phone has no number). */
    val inviteOpen = MutableStateFlow(false)
    /** Home opens My Number when this turns true (and sets it back to false). */
    val openRequest = MutableStateFlow(false)

    /** Where a tapped text or missed-call notification should land: a line, then a thread or the Calls tab. */
    class OpenTarget(val lineId: String, val thread: String?, val calls: Boolean)
    val pendingOpen = MutableStateFlow<OpenTarget?>(null)

    /**
     * 2.2.38: a text or missed-call notification was tapped. Only ids travel here. The request waits until the home screen is
     * shown (so after any app lock) and opens Phone Link on that thread or the Calls tab.
     */
    fun openFromNotification(lineId: String, thread: String?, calls: Boolean) {
        pendingOpen.value = OpenTarget(lineId, thread, calls)
        openRequest.value = true
    }

    @Composable
    fun Host(onBack: () -> Unit, onTabsPage: (Boolean) -> Unit = {}, openSeq: Int = 0) {
        val ctx = LocalContext.current.applicationContext
        val actCtx = LocalContext.current
        var storesReady by remember { mutableStateOf(JmpRuntime.isWarmedUp() && pc.android.phonelink.jmp.PhoneLinkStores.isWarmedUp(ctx)) }
        if (!storesReady) {
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    runCatching { JmpRuntime.warmUp(ctx) }
                    runCatching { pc.android.phonelink.jmp.PhoneLinkStores.warmUp(ctx) }
                }
                storesReady = true
            }
            BackHandler(onBack = onBack)
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.fillMaxSize().background(pc.android.home.KeylineColors.Obsidian)
            )
            return
        }
        val stores = remember { pc.android.phonelink.jmp.PhoneLinkStores.of(ctx) }
        val store = stores.license
        val favStore = stores.favorites
        var favorites by remember { mutableStateOf(runCatching { favStore.load() }.getOrDefault(emptyList())) }
        val checkedFavs = remember { mutableSetOf<String>() }
        var favCheckTick by remember { mutableStateOf(0) }
        val lockStore = stores.numberLock
        var lockVersion by remember { mutableStateOf(0) }
        var license by remember { mutableStateOf(runCatching { store.current() }.getOrNull()) }
        val valid = license is PhoneLinkLicense.Result.Valid
        var linesVersion by remember { mutableStateOf(0) }
        var activeLineId by rememberSaveable { mutableStateOf(runCatching { JmpRuntime.activeLineId(ctx) }.getOrDefault(pc.android.phonelink.jmp.JmpMultiVault.PRIMARY_ID)) }
        val phoneTick by JmpRuntime.phoneStateVersion.collectAsState()
        val savedLines = remember(linesVersion, phoneTick) { runCatching { JmpRuntime.linesWithNumbers(ctx) }.getOrDefault(emptyList()) }
        val activeLine = savedLines.firstOrNull { it.id == activeLineId } ?: savedLines.firstOrNull()
        val jmp = remember(activeLineId) { JmpRuntime.selectLine(ctx, activeLineId) }
        val status by jmp.status.collectAsState()
        // 2.2.32: ask JMP which signed-in lines have a phone number (fills legacy lines, hides bare accounts).
        LaunchedEffect(linesVersion, status, valid) {
            if (valid && status == JmpClient.Status.ONLINE) runCatching { JmpRuntime.refreshPhoneNumbers(ctx) }
        }
        val texts by jmp.texts.collectAsState()
        val failReasons by jmp.failReasons.collectAsState()
        val downloadingMedia by jmp.downloadingMedia.collectAsState()
        var account by remember { mutableStateOf(jmp.account?.bareJid) }
        // Screens: 0 setup, 1 unlock, 2 move, 3 texts, 4 thread, 5 JMP account, 6 command, 7 pick a number, 8 confirm, 9 done,
        // 10 get a number (easy flow, GetNumberFlow.kt). Locked users may use 1 and 10 (browsing numbers is free); JMP's
        // sign-up steps inside 10 still need a valid code (GetNumberResume).
        val gnStore = stores.progress
        var gn by remember { mutableStateOf(runCatching { gnStore.load() }.getOrNull() ?: GetNumberProgress()) }
        fun saveGn(p: GetNumberProgress) { gn = p; runCatching { gnStore.save(p) } }
        fun clearGn() { gn = GetNumberProgress(); runCatching { gnStore.clear() } }
        // 2.2.22: number-list browse state lives above the screen switch, so Back from a picked number returns to the same spot.
        val gnBrowse = remember { pc.android.phonelink.GnBrowseState() }
        // 2.2.22 vc458: one-screen registration state. Email only in memory.
        val profileStore = stores.profile
        val savedProfile = remember { runCatching { profileStore.load() }.getOrDefault(pc.android.phonelink.PhoneLinkProfile()) }
        LaunchedEffect(savedProfile) {
            if (pc.android.phonelink.GnRegMemory.name.isBlank() && savedProfile.name.isNotBlank()) pc.android.phonelink.GnRegMemory.name = savedProfile.name
            if (pc.android.phonelink.GnRegMemory.email.isBlank() && savedProfile.email.isNotBlank()) pc.android.phonelink.GnRegMemory.email = savedProfile.email
        }
        var regEmail by remember { mutableStateOf(savedProfile.email.ifBlank { pc.android.phonelink.GnRegMemory.email }) }
        var regSubmitted by remember { mutableStateOf(false) }
        var regBusy by remember { mutableStateOf(false) }
        var regError by remember { mutableStateOf<String?>(null) }
        val pickBrowse = remember { pc.android.phonelink.JmpPickBrowseState() }
        // 2.2.38: a working line opens the tabs even with an unfinished (or finished-but-not-closed) number order; that order stays on Setup.
        var screen by rememberSaveable { mutableStateOf(PhoneLinkLanding.startScreen(valid, runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false), PhoneLinkLanding.hasPendingOrder(gn))) }
        var linkError by remember { mutableStateOf(false) }
        var thread by rememberSaveable { mutableStateOf("") }
        var cmdNode by rememberSaveable { mutableStateOf("") }
        var cmdTitle by rememberSaveable { mutableStateOf("") }
        var cmdBack by rememberSaveable { mutableStateOf(5) }
        // 2.2.18: the number picked in the app (E.164, pretty, place), kept across the sign-up steps.
        var pickedE164 by rememberSaveable { mutableStateOf("") }
        var pickedPretty by rememberSaveable { mutableStateOf("") }
        var pickedPlace by rememberSaveable { mutableStateOf("") }
        // 2.2.38: tabs across the top (Calls, Texts, Setup). Opens on Setup until a working number is saved, then on Texts (KeyLine's
        // own home opens on Chats). Decided from saved line / number state only, never from the JMP connection.
        var phoneTabIx by rememberSaveable { mutableStateOf(PhoneLinkLanding.initialTab(runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false)).ordinal) }
        // 2.2.39: a fresh open of My Number starts on Texts when a number is saved (Setup when not), even if Setup was the last tab viewed.
        // Rotation and coming back from a sub-screen keep the saved tab. A notification open keeps its own target.
        var seenOpenSeq by rememberSaveable { mutableStateOf(openSeq) }
        if (seenOpenSeq != openSeq) {
            seenOpenSeq = openSeq
            if (pendingOpen.value == null) {
                phoneTabIx = PhoneLinkLanding.initialTab(runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false)).ordinal
                if (screen != 0 && valid && runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false)) screen = 0
            }
        }
        val phoneTab = PhoneTab.entries[phoneTabIx.coerceIn(0, PhoneTab.entries.size - 1)]
        // 2.2.39: an invite link opens the phone number sign-up (after the app lock, since Host only shows then). Never when a number is saved.
        val inviteReq by inviteOpen.collectAsState()
        LaunchedEffect(inviteReq) {
            if (!inviteReq) return@LaunchedEffect
            inviteOpen.value = false
            if (pendingOpen.value == null && !runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(true)) screen = 10
        }
        fun goTexts() { phoneTabIx = PhoneTab.TEXTS.ordinal; screen = 0 }
        // A tapped text / missed-call notification: that line, then that thread or the Calls tab (after the app lock, since Host only shows then).
        val openTarget by pendingOpen.collectAsState()
        LaunchedEffect(openTarget, valid) {
            val t = openTarget ?: return@LaunchedEffect
            if (!valid) return@LaunchedEffect
            pendingOpen.value = null
            val line = JmpRuntime.lines(ctx).firstOrNull { it.id == t.lineId } ?: return@LaunchedEffect
            activeLineId = line.id; JmpRuntime.selectLine(ctx, line.id); account = line.account.bareJid
            if (t.calls) { phoneTabIx = PhoneTab.CALLS.ordinal; screen = 0 }
            else if (!t.thread.isNullOrEmpty()) { phoneTabIx = PhoneTab.TEXTS.ordinal; thread = t.thread; screen = 4 }
            else goTexts()
        }
        if (!valid && screen != 1 && screen != 10) screen = 10
        // 2.2.39: tell home when the Calls / Texts / Setup page is showing, so the bottom tabs can stay under it.
        val tabsPage = screen == 0
        SideEffect { onTabsPage(tabsPage) }
        DisposableEffect(Unit) { onDispose { onTabsPage(false) } }
        if (valid) DisposableEffect(Unit) { jmp.start(); onDispose { } }
        // HOSS B1: leaving Phone Link drops any pending shared-line invite link so it never re-fills the join box later.
        DisposableEffect(Unit) { onDispose { pendingShareLine.value = null } }
        var extraBusy by remember { mutableStateOf(false) }
        var extraError by remember { mutableStateOf<String?>(null) }
        var chosenAddBeforePick by rememberSaveable { mutableStateOf(false) }
        var pickedChoiceOpen by rememberSaveable { mutableStateOf(false) }
        var replacementPicked by rememberSaveable { mutableStateOf(false) }
        BackHandler { when {
            screen == 0 || screen == 1 && !valid -> onBack()
            screen == 10 && gn.extraLine && extraBusy -> Unit
            screen == 10 && gn.extraLine && gn.step in setOf(GetNumberStep.COSTS, GetNumberStep.JMP_SETUP) ->
                if (gn.step == GetNumberStep.JMP_SETUP) saveGn(gn.copy(step = GetNumberStep.COSTS, jmpPayUrl = "", jmpPayOpened = false))
                else saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "",
                    extraLine = false, extraParentId = "", extraLineId = ""))
            screen == 10 -> when (GetNumberResume.step(gn, valid)) {
                GetNumberStep.PICK, GetNumberStep.DONE -> if (valid) screen = 0 else onBack()
                GetNumberStep.COSTS -> saveGn(gn.copy(step = GetNumberStep.PICK))
                else -> saveGn(gn.copy(step = GetNumberStep.COSTS))
            }
            screen == 4 -> screen = 0
            screen == 6 -> screen = cmdBack
            screen == 8 -> screen = 7
            else -> screen = 0
        } }
        fun runCmd(node: String, title: String, back: Int) { cmdNode = node; cmdTitle = title; cmdBack = back; screen = 6 }
        // 2.2.16 in-app sign-up: one tap = signup.run() once (at most one new account), then JMP's own register form;
        // "Bring my number" opens JMP's port form (lnp) after the temporary number. flow: 0 none, 1 get, 2 bring.
        val signup = remember { JmpRuntime.signup(ctx) }
        val onb by signup.state.collectAsState()
        var flow by rememberSaveable { mutableStateOf(0) }
        var bringAfter by rememberSaveable { mutableStateOf(false) }
        fun regContinue() {
            // 2.2.28 B2: "Move my number" also goes through the picked temporary number + GnJmpSignupScreen (which drives
            // JmpChosenRegister), never the raw JMP register form. The port-in form opens after the temporary number is set up.
            if (pc.android.phonelink.GnRegMemory.move) bringAfter = true
            if (gn.hasNumber) saveGn(gn.copy(step = GetNumberStep.JMP_SETUP)) else saveGn(gn.copy(step = GetNumberStep.PICK))
        }
        val scope = rememberCoroutineScope()
        fun startFlow(f: Int) {
            if (onb.phase == JmpSignupState.Phase.WORKING) return
            if (f == 1 && pickedE164.isNotEmpty() && account != null && status != JmpClient.Status.SIGNED_OUT && status != JmpClient.Status.BAD_LOGIN) {
                flow = f; return   // already signed in: straight to JMP's register form (LaunchedEffect below)
            }
            if (f == 2) {
                // 2.2.28 B2: bring a number = pick a temporary number in KeyLine's picker, then the automated JMP setup.
                bringAfter = true; pc.android.phonelink.GnRegMemory.move = true
                saveGn(gn.copy(step = GetNumberStep.PICK)); screen = 10
            }
            flow = f
            scope.launch {
                val a = withContext(Dispatchers.IO) { signup.run() }
                if (a != null) account = a.bareJid else if (signup.state.value.phase == JmpSignupState.Phase.FAILED) flow = 0
            }
        }
        LaunchedEffect(status, flow, valid) {
            if (flow != 0 && valid && status == JmpClient.Status.ONLINE) {
                val f = flow; flow = 0
                jmp.addGatewayContact()
                // 2.2.28 B2: never open the raw JMP register form; use the picked number + automated setup.
                if (f == 2) bringAfter = true
                if (f == 1 && pickedE164.isNotEmpty() && !gn.hasNumber) saveGn(gn.copy(e164 = pickedE164, pretty = pickedPretty, place = pickedPlace, step = GetNumberStep.JMP_SETUP))
                screen = 10
                if (gn.hasNumber || (f == 1 && pickedE164.isNotEmpty())) regContinue()
            } else if (flow != 0 && status == JmpClient.Status.BAD_LOGIN) flow = 0
        }
        // Return-to-app unlock (no code to type): checked offline, then the flow moves on by itself.
        val pending by pendingUnlock.collectAsState()
        LaunchedEffect(pending) {
            val code = pending ?: return@LaunchedEffect
            pendingUnlock.value = null
            val r = if (code.isBlank()) null else withContext(Dispatchers.IO) { runCatching { store.unlock(code) }.getOrNull() }
            if (r is PhoneLinkLicense.Result.Valid) {
                license = runCatching { store.current() }.getOrNull(); linkError = false; jmp.start()
                // 2.2.22 vc458: the one-screen registration stays on PICK until paid.
                if (pc.android.phonelink.GnRegMemory.move && regSubmitted) { screen = 10; regContinue() }
                else if (gn.hasNumber && gn.step in setOf(GetNumberStep.PICK, GetNumberStep.COSTS, GetNumberStep.PAY_KEYLINE)) { saveGn(gn.copy(step = if (gn.extraLine) GetNumberStep.COSTS else GetNumberStep.JMP_SETUP)); screen = 10 }
                else if (!gn.hasNumber) screen = 0
            } else { linkError = true; if (gn.hasNumber) saveGn(gn.copy(step = GetNumberStep.PAY_KEYLINE)); screen = if (gn.hasNumber) 10 else 1 }
        }
        // Easy flow, step 4: make sure there is a JMP sign-in (one account per tap, as before) and JMP is online.
        val gnStep = GetNumberResume.step(gn, valid)
        LaunchedEffect(gnStep, screen) { if (screen == 10 && gnStep != gn.step) saveGn(gn.copy(step = gnStep)) }
        fun gnPrepare() {
            if (onb.phase == JmpSignupState.Phase.WORKING) return
            if (account != null && status != JmpClient.Status.SIGNED_OUT && status != JmpClient.Status.BAD_LOGIN) return
            signup.reset()
            scope.launch { val a = withContext(Dispatchers.IO) { signup.run() }; if (a != null) account = a.bareJid }
        }
        LaunchedEffect(screen, gnStep, valid) { if (screen == 10 && valid && !gn.extraLine && (gnStep == GetNumberStep.JMP_SETUP || gnStep == GetNumberStep.PAY_JMP)) gnPrepare() }
        LaunchedEffect(status, screen) { if (screen == 10 && status == JmpClient.Status.ONLINE) runCatching { jmp.addGatewayContact() } }

        // 2.2.18 contacts: names only with READ_CONTACTS, read on the phone, never sent anywhere.
        var namesVersion by remember { mutableStateOf(0) }
        val contactNames = pc.android.phonelink.rememberContactNames(namesVersion)
        var numberChoiceOpen by rememberSaveable { mutableStateOf(false) }
        val previousOrdersDir = remember { java.io.File(stores.dir, "previous-number-order") }
        fun previousOrderStore(dir: java.io.File) =
            GetNumberProgressStore(dir, pc.android.phonelink.jmp.PhoneLinkStores.orderWrapper(ctx))
        val hasExistingNumber = savedLines.any { JmpRuntime.hasPhoneNumber(ctx, it.id) }
        fun extraParent(): String =
            activeLine?.takeIf { JmpRuntime.hasPhoneNumber(ctx, it.id) }?.id
                ?: savedLines.firstOrNull { JmpRuntime.hasPhoneNumber(ctx, it.id) }?.id
                ?: activeLineId

        fun addPickedNumber() {
            if (!gn.hasNumber) return
            numberChoiceOpen = false
            pickedChoiceOpen = false
            replacementPicked = false
            pc.android.phonelink.GnRegMemory.clear()
            bringAfter = false
            regError = null
            extraError = null
            license = runCatching { store.current() }.getOrNull() ?: license
            val parent = gn.extraParentId.takeIf { id -> savedLines.any { it.id == id } } ?: extraParent()
            saveGn(GetNumberResume.addPicked(gn, parent))
            screen = 10
        }

        fun addNewNumber() {
            numberChoiceOpen = false
            if (pickedChoiceOpen || (screen == 10 && gn.hasNumber)) { addPickedNumber(); return }
            chosenAddBeforePick = true
            replacementPicked = false
            pc.android.phonelink.GnRegMemory.clear()
            bringAfter = false
            regError = null
            regSubmitted = false
            pickedE164 = ""; pickedPretty = ""; pickedPlace = ""
            if (PhoneLinkLanding.hasPendingOrder(gn) && gn.step != GetNumberStep.DONE) previousOrderStore(java.io.File(previousOrdersDir, java.util.UUID.randomUUID().toString())).save(gn)
            saveGn(GetNumberProgress(country = gn.country))
            gnBrowse.queryState.value = ""
            gnBrowse.refineState.value = ""
            gnBrowse.prefixState.value = ""
            gnBrowse.savedOnlyState.value = false
            gnBrowse.standardOnlyState.value = false
            screen = 10
        }
        fun replaceCurrentNumber() {
            numberChoiceOpen = false
            pickedChoiceOpen = false
            replacementPicked = screen == 10 && gn.hasNumber
            if (replacementPicked) {
                pickedE164 = gn.e164; pickedPretty = gn.pretty; pickedPlace = gn.place
            }
            // Existing replacement path: JMP's port-in, which replaces the number on this account. Nothing is sent by this tap.
            screen = 2
        }
        LaunchedEffect(screen, gn) {
            if (screen != 10 && !PhoneLinkLanding.hasPendingOrder(gn) && !gn.hasNumber) {
                val dirs = previousOrdersDir.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() }.orEmpty()
                for (dir in dirs) {
                    val saved = previousOrderStore(dir)
                    val previous = runCatching { saved.load() }.getOrNull()
                    if (previous != null) {
                        saveGn(previous)
                        saved.clear()
                        break
                    }
                }
            }
        }
        fun openAddNumber(firstLine: () -> Unit) {
            if (savedLines.isNotEmpty()) numberChoiceOpen = true else firstLine()
        }
        androidx.compose.runtime.CompositionLocalProvider(pc.android.phonelink.LocalContactNames provides contactNames,
            pc.android.phonelink.LocalExtraLinePrice provides pc.android.phonelink.GetNumberCosts.isExtraLine(savedLines.isNotEmpty(), pc.android.phonelink.GnRegMemory.move)) {
        pc.android.phonelink.InAppWebHost()   // 2.2.33 HOSS P0-3: pages open inside KeyLine
            if (numberChoiceOpen) pc.android.phonelink.NumberChoiceDialog(
                current = activeLine?.number?.takeIf { it.isNotBlank() }?.let { pc.android.phonelink.jmp.JmpAddress.pretty(it) },
                onAdd = { addNewNumber() },
                onReplace = { replaceCurrentNumber() },
                onDismiss = { numberChoiceOpen = false },
            )
            if (pickedChoiceOpen && gn.hasNumber) pc.android.phonelink.NumberChoiceDialog(
                current = activeLine?.number?.takeIf { it.isNotBlank() }?.let { pc.android.phonelink.jmp.JmpAddress.pretty(it) },
                onAdd = { addPickedNumber() },
                onReplace = { replaceCurrentNumber() },
                onDismiss = {
                    pickedChoiceOpen = false
                    saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "", jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = ""))
                },
            )
        when (screen) {
            1 -> {
                val claim = gn.pretty.takeIf { it.isNotBlank() }
                    ?: pickedPretty.takeIf { it.isNotBlank() }
                    ?: favorites.firstOrNull()?.tel?.pretty
                PhoneLinkCheckoutScreen(license, onUnlock = { code -> store.unlock(code).also { if (it is PhoneLinkLicense.Result.Valid) { license = runCatching { store.current() }.getOrNull(); screen = 0; jmp.start() } } },
                    onBack = { if (valid) screen = 0 else onBack() },
                    claimNumber = claim)
            }
            2 -> MoveNumberScreen(onBack = { screen = 0 }, pickedNumber = gn.pretty.takeIf { replacementPicked && gn.hasNumber }, onStartMove = {
                        // 2.2.33 HOSS P1-5: one move path. With a JMP number, JMP's move form; otherwise the one-screen move form.
                        if (savedLines.any { JmpRuntime.hasPhoneNumber(ctx, it.id) }) runCmd(JmpNodes.PORT_IN, pc.android.phonelink.PhoneLinkCopy.PORT_IN, 2)
                        else startFlow(2)
                    },
                    canStartMove = status == JmpClient.Status.ONLINE, onGetNumber = { openAddNumber { screen = 10 } },
                    moveConnecting = status != JmpClient.Status.SIGNED_OUT && status != JmpClient.Status.BAD_LOGIN,
                    onRetryConnect = { jmp.ensureConnecting() })
            4 -> {
                DisposableEffect(thread, activeLineId) { jmp.openThread = thread; onDispose { jmp.openThread = null } }
                JmpThreadScreen(thread, texts, status, onSend = { jmp.send(thread, it) }, onRetry = { jmp.retry(it) }, onBack = { screen = 0 },
                    onCall = { ctx.startActivity(PhoneLinkCallActivity.dialIntent(ctx, thread, activeLine?.id)) },
                    onDeleteText = { jmp.deleteText(it.id, it.thread, it.out) },
                    failReasons = failReasons,
                    onSendImage = { uri, caption ->
                        pc.android.phonelink.JmpPhotoSend.sendInBackground(ctx, uri, jmp, thread, caption)
                    },
                    onSendCapturedPhoto = { file, caption ->
                        try {
                            val uri = pc.android.phonelink.JmpCameraFiles.uri(ctx, file)
                            pc.android.phonelink.JmpPhotoSend.sendInBackground(ctx, uri, jmp, thread, caption, temporary = file)
                        } catch (_: Exception) {
                            pc.android.phonelink.JmpCameraFiles.discard(ctx, file)
                            pc.android.phonelink.JmpPhotoSend.toast(ctx, pc.android.phonelink.JmpPhotoSend.PHOTO_FAILED)
                        }
                    },
                    onSendFile = { uri, caption, done ->
                        val targetThread = thread
                        val targetClient = jmp
                        scope.launch {
                            val error = try {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    pc.android.phonelink.JmpFileSend.send(ctx, uri, targetClient, targetThread, caption)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                pc.android.phonelink.jmp.JmpFiles.READ_FAILED
                            }
                            done(error)
                        }
                    },
                    onSendVoice = { file, dur ->
                        val queued = try {
                            jmp.sendMedia(thread, file, "audio/mp4", pc.android.phonelink.jmp.JmpMedia.Kind.AUDIO, durationMs = dur)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) { null }
                        if (queued == null) pc.android.phonelink.JmpPhotoSend.toast(ctx, pc.android.phonelink.JmpPhotoSend.VOICE_FAILED)
                    },
                    onLoadMedia = { id -> jmp.downloadMedia(id, allowUntrusted = true) },
                    onSaveMedia = { item -> scope.launch { pc.android.phonelink.JmpMediaActions.saveToDeviceOffMain(ctx, item) } },
                    onShareMedia = { item -> pc.android.phonelink.JmpMediaActions.shareFile(ctx, item) },
                    onOpenLink = { url -> pc.android.phonelink.JmpMediaActions.openWebLink(ctx, url) },
                    downloadingMedia = downloadingMedia,
                    ownDomain = account?.substringAfter('@')?.substringBefore('/'),
                    uploadHost = jmp.uploadHost,
                    mediaDir = jmp.mediaDir,
                    noNumber = activeLine?.let { !JmpRuntime.hasPhoneNumber(ctx, it.id) } == true,
                    onPickNumber = { saveGn(if (gn.hasNumber) gn else gn.copy(step = GetNumberStep.PICK)); screen = 10 },
                    lineLabel = activeLine?.let { l -> if (l.number.isNotBlank()) pc.android.phonelink.jmp.JmpAddress.pretty(l.number) else l.label.ifBlank { null } },
                    // 2.2.33: share sheet with the KeyLine invite link. Never sends a text.
                    onInviteKeyline = {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, pc.android.phonelink.PhoneLinkCopy.INVITE_KEYLINE_TEXT)
                        }
                        // 2.2.52: open the share sheet from the screen's own context. The app context needs FLAG_ACTIVITY_NEW_TASK,
                        // and without it Android refused to open the sheet (silently, because the error was caught).
                        runCatching { actCtx.startActivity(pc.android.phonelink.inviteChooser(send, actCtx is android.app.Activity)) }
                    })
            }
            5 -> {
                val activeJid = account
                val lockUi = activeJid?.let { jid ->
                    val currentLock = remember(jid, lockVersion) { runCatching { lockStore.get(jid) }.getOrNull() }
                    pc.android.phonelink.NumberLockUi(
                        state = currentLock,
                        onEnableOrRotate = {
                            val res = pc.android.phonelink.jmp.JmpNumberLock.enableOrRotate(
                                jid = jid,
                                store = lockStore,
                                runCommand = { prev, action, values -> jmp.command(JmpNodes.PORT_OUT_PIN, prev, action, values) },
                            )
                            // Reload only when saved; otherwise a reload would drop the unsaved PIN from the card.
                            if (res is pc.android.phonelink.jmp.NumberLockResult.Locked && res.saveNote == null) lockVersion++
                            res
                        },
                    )
                }
                JmpMenuScreen(onRun = { n, t -> runCmd(n, t, 5) }, loadList = { jmp.commandList() }, onBack = { screen = 0 },
                    onGetNumber = { openAddNumber { saveGn(if (gn.hasNumber) gn else gn.copy(step = GetNumberStep.PICK)); screen = 10 } },
                    numberLock = lockUi,
                    shareLineCode = activeLine?.let { JmpRuntime.shareCode(ctx, it) },
                    onStopSharing = activeLine?.takeIf { !JmpRuntime.isJoined(ctx, it.id) }?.let { l -> suspend { JmpRuntime.stopSharing(ctx, l.id).also { linesVersion++ } } },
                    stopSharingOriginUnknown = activeLine?.let { JmpRuntime.stopSharingNeedsOriginWarning(ctx, it.id) } == true,
                    stopSharingPending = activeLine?.let { JmpRuntime.stopSharingPending(ctx, it.id) } == true,
                    lineJid = activeLine?.account?.bareJid,
                    onMoveNumber = { screen = 2 },
                    // 2.2.58: Balance card. Reads JMP's "info" for the active line and the other lines on this phone.
                    loadBalance = {
                        // This line's own balance and renewal only. Other lines are not added together.
                        pc.android.phonelink.jmp.JmpBalanceCheck.refresh({ jmp.command(pc.android.phonelink.jmp.JmpBalance.INFO) },
                            activeLine?.account?.bareJid ?: activeLine?.id)
                    },
                    onBalance = { st -> pc.android.phonelink.JmpBalanceNotifier.onRefreshed(ctx, st) },
                    onRemoveLine = activeLine?.let { l -> {
                        scope.launch {
                            val (nextActive, nextAccount) = withContext(Dispatchers.IO) {
                                JmpRuntime.removeLine(ctx, l.id)
                                JmpRuntime.activeLineId(ctx) to JmpRuntime.lines(ctx).firstOrNull()?.account?.bareJid
                            }
                            linesVersion++
                            activeLineId = nextActive
                            account = nextAccount
                            screen = 0
                        }
                    } })
            }
            6 -> if (cmdNode == JmpNodes.REGISTER) {
                // 2.2.28 B2-a: a restored raw register screen goes to KeyLine's picker + automated setup instead.
                LaunchedEffect(Unit) { saveGn(if (gn.hasNumber) gn else gn.copy(step = GetNumberStep.PICK)); screen = 10 }
            } else key(cmdNode) { JmpCommandScreen(cmdTitle, cmdNode, run = { prev, action, values -> jmp.command(cmdNode, prev, action, values) }, onBack = { if (cmdNode == JmpNodes.REGISTER) bringAfter = false; screen = cmdBack },
                prefillTel = pickedE164.takeIf { it.isNotEmpty() },
                portPrefill = cmdNode == JmpNodes.PORT_IN,
                lineNew = !pc.android.phonelink.jmp.JmpLinePhone.receivedFromPhone(texts),
                ready = status == JmpClient.Status.ONLINE,
                onConnect = { jmp.start(); jmp.onNetworkAvailable() },
                onReconnect = { jmp.ensureConnecting() },
                onNeedsRegister = { bringAfter = true; pickedE164 = ""; pc.android.phonelink.GnRegMemory.move = true; saveGn(gn.copy(step = GetNumberStep.PICK)); screen = 10 },
                onFinished = { st ->
                    val ok = cmdNode == JmpNodes.REGISTER && st.status == CmdStatus.COMPLETED && st.notes.none { it.type == "error" }
                    if (bringAfter && ok) {
                        bringAfter = false; runCmd(JmpNodes.PORT_IN, pc.android.phonelink.PhoneLinkCopy.PORT_IN, 0)
                    } else if (ok && pickedE164.isNotEmpty()) screen = 9   // 2.2.18 Done screen
                }) }
            7 -> {
                LaunchedEffect(favorites.map { it.tel.e164 }, favCheckTick) {
                    val current = favorites
                    if (current.isEmpty()) return@LaunchedEffect
                    val gone = withContext(Dispatchers.IO) {
                        pc.android.phonelink.jmp.JmpFavorites.findUnavailable(current, checkedFavs) { e164 ->
                            pc.android.phonelink.jmp.JmpTels.stillListed(e164, jmp.net)
                        }
                    }
                    if (gone.isNotEmpty()) {
                        var updated = favorites
                        gone.forEach { e164 ->
                            updated = runCatching { favStore.remove(e164) }.getOrElse { pc.android.phonelink.jmp.JmpFavorites.remove(updated, e164) }
                        }
                        favorites = updated
                    }
                }
                JmpPickNumberScreen(
                    search = { q -> withContext(Dispatchers.IO) { pc.android.phonelink.jmp.JmpTels.fetch(q, jmp.net) } },
                    onPick = { t -> pickedE164 = t.e164; pickedPretty = t.pretty; pickedPlace = t.place; signup.reset(); screen = 8 },
                    onBring = { pickedE164 = ""; if (account != null && status != JmpClient.Status.SIGNED_OUT && status != JmpClient.Status.BAD_LOGIN) screen = 2 else { screen = 0; startFlow(2) } },
                    onBack = { screen = 0 },
                    favorites = favorites,
                    onToggleFavorite = { t -> favorites = runCatching { favStore.toggle(t) }.getOrDefault(favorites) },
                    onCheckSaved = { checkedFavs.clear(); favCheckTick++ },
                    browse = pickBrowse)
            }
            8 -> JmpConfirmNumberScreen(pc.android.phonelink.jmp.JmpTel(pickedE164, pickedPretty, pickedPlace),
                working = onb.phase == JmpSignupState.Phase.WORKING || flow != 0,
                error = onb.reason?.takeIf { onb.phase == JmpSignupState.Phase.FAILED }?.let { pc.android.phonelink.PhoneLinkCopy.onboardError(it) },
                onContinue = { startFlow(1) }, onBack = { screen = 7 })
            9 -> JmpDoneScreen(pickedPretty, onDone = { pickedE164 = ""; screen = 0 })
            10 -> {
                val tel = pc.android.phonelink.jmp.JmpTel(gn.e164, gn.pretty, gn.place, gn.extra)
                when (gnStep) {
                    GetNumberStep.PICK -> {
                    // 2.2.31: hoisted out of LazyColumn extraBottom so Saved re-check runs immediately even before scrolling.
                    LaunchedEffect(favorites.map { it.tel.e164 }, favCheckTick) {
                        val current = favorites
                        if (current.isEmpty()) return@LaunchedEffect
                        val gone = withContext(Dispatchers.IO) {
                            pc.android.phonelink.jmp.JmpFavorites.findUnavailable(current, checkedFavs) { e164 ->
                                pc.android.phonelink.jmp.JmpTels.stillListed(e164, jmp.net)
                            }
                        }
                        if (gone.isNotEmpty()) {
                            var updated = favorites
                            gone.forEach { e164 ->
                                updated = runCatching { favStore.remove(e164) }.getOrElse { pc.android.phonelink.jmp.JmpFavorites.remove(updated, e164) }
                            }
                            favorites = updated
                        }
                    }
                    GnPickScreen(
                        search = { q -> withContext(Dispatchers.IO) { pc.android.phonelink.jmp.JmpTels.fetch(q, jmp.net) } },
                        country = gn.country, region = gn.region, areaCode = gn.areaCode,
                        onPlace = { c, r, a -> saveGn(gn.copy(country = c, region = r, areaCode = a)) },
                        // 2.2.22 vc458: one-screen registration. Picking a number stays on this screen.
                        onPick = { t ->
                            regError = null
                            replacementPicked = false
                            val picked = gn.copy(step = GetNumberStep.PICK, e164 = t.e164, pretty = t.pretty, place = t.place, extra = t.extra,
                                jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = "", extraLine = false, extraParentId = "", extraLineId = "")
                            if (hasExistingNumber && !pc.android.phonelink.GnRegMemory.move) {
                                if (chosenAddBeforePick) {
                                    extraError = null
                                    license = runCatching { store.current() }.getOrNull() ?: license
                                    saveGn(GetNumberResume.addPicked(picked, extraParent()))
                                } else {
                                    saveGn(picked)
                                    pickedChoiceOpen = true
                                }
                            } else saveGn(picked)
                        },
                        onBring = { pickedE164 = ""; when {
                            !valid -> screen = 1
                            account != null && status != JmpClient.Status.SIGNED_OUT && status != JmpClient.Status.BAD_LOGIN -> screen = 2
                            else -> { screen = 0; startFlow(2) } } },
                        onHaveCode = if (valid) null else ({ screen = 1 }),
                        onBack = { bringAfter = false; if (valid) screen = 0 else onBack() },
                        favorites = favorites,
                        onToggleFavorite = { t -> favorites = runCatching { favStore.toggle(t) }.getOrDefault(favorites) },
                        browse = gnBrowse,
                        hideBring = true,
                        hideBrowse = gn.hasNumber,
                        onCheckSaved = { checkedFavs.clear(); favCheckTick++ },
                        extraTop = if (savedLines.isNotEmpty() && !pc.android.phonelink.GnRegMemory.move) null
                            else ({ pc.android.phonelink.GnRegModeToggle(pc.android.phonelink.GnRegMemory.move) { pc.android.phonelink.GnRegMemory.move = it } }),
                        extraBottom = {
                            LaunchedEffect(gn.hasNumber) { if (gn.hasNumber) runCatching { gnBrowse.listState.scrollToItem(0) } }
                            var checkedSavedE164 by rememberSaveable { mutableStateOf("") }
                            LaunchedEffect(gn.e164, pc.android.phonelink.GnRegMemory.move) {
                                if (!pc.android.phonelink.GnRegMemory.move && gn.hasNumber && checkedSavedE164 != gn.e164) {
                                    val target = gn.e164
                                    val avail = withContext(Dispatchers.IO) { pc.android.phonelink.jmp.JmpTels.stillListed(target, jmp.net) }
                                    checkedSavedE164 = target
                                    if (avail == false && gn.e164 == target) {
                                        saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "", jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = ""))
                                        regError = pc.android.phonelink.PhoneLinkCopy.REG_PICK_GONE
                                    }
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            // 2.2.33 HOSS P1-3: results first; the name / email form shows once a number is picked (or when moving).
                            if (gn.hasNumber && !pc.android.phonelink.GnRegMemory.move && hasExistingNumber) {
                                pc.android.phonelink.GnSavedExtraChoice(
                                    number = gn.pretty,
                                    onContinue = { pickedChoiceOpen = true },
                                    onChange = { saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "")) },
                                    error = regError,
                                )
                            } else if (gn.hasNumber || pc.android.phonelink.GnRegMemory.move) pc.android.phonelink.GnRegForm(
                                move = pc.android.phonelink.GnRegMemory.move,
                                picked = if (gn.hasNumber) tel else null,
                                unlocked = valid,
                                working = onb.phase == JmpSignupState.Phase.WORKING || regBusy,
                                error = regError ?: onb.reason?.takeIf { onb.phase == JmpSignupState.Phase.FAILED }?.let { pc.android.phonelink.PhoneLinkCopy.onboardError(it) },
                                errorCode = onb.takeIf { it.phase == JmpSignupState.Phase.FAILED }?.errorCode,
                                submitted = regSubmitted,
                                email = regEmail,
                                onEmail = {
                                    regEmail = it
                                    pc.android.phonelink.GnRegMemory.email = it
                                    runCatching { profileStore.save(pc.android.phonelink.PhoneLinkProfile(pc.android.phonelink.GnRegMemory.name, it)) }
                                },
                                onName = {
                                    runCatching { profileStore.save(pc.android.phonelink.PhoneLinkProfile(it, regEmail)) }
                                },
                                onClearSaved = {
                                    pc.android.phonelink.GnRegMemory.name = ""
                                    pc.android.phonelink.GnRegMemory.email = ""
                                    regEmail = ""
                                    runCatching { profileStore.clear() }
                                },
                                onSubmit = {
                                    regError = null
                                    regBusy = true
                                    scope.launch {
                                        if (!pc.android.phonelink.GnRegMemory.move && gn.hasNumber) {
                                            val avail = withContext(Dispatchers.IO) { pc.android.phonelink.jmp.JmpTels.stillListed(gn.e164, jmp.net) }
                                            if (avail == false) {
                                                regBusy = false
                                                saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "", jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = ""))
                                                regError = pc.android.phonelink.PhoneLinkCopy.REG_PICK_GONE
                                                return@launch
                                            }
                                        }
                                        val signedIn = account != null && status != JmpClient.Status.SIGNED_OUT && status != JmpClient.Status.BAD_LOGIN
                                        val a = if (signedIn) account else withContext(Dispatchers.IO) { signup.run() }?.bareJid
                                        regBusy = false
                                        if (a == null) return@launch
                                        account = a
                                        regSubmitted = true
                                        if (!valid) {
                                            val url = PhoneLinkPayment.payUrlFor(PhoneLinkLicense.Plan.MONTHLY).takeIf { !PhoneLinkPayment.isTestLink(it) }
                                            if (url != null) PayTab.open(actCtx, pc.android.phonelink.regPayUrl(url, regEmail))
                                        } else regContinue()
                                    }
                                },
                                onCode = { code -> store.unlock(code).also { r -> if (r is PhoneLinkLicense.Result.Valid) {
                                    license = runCatching { store.current() }.getOrNull(); linkError = false; jmp.start(); regContinue() } } },
                                onShareLog = shareLogHook,
                                onChangeNumber = { saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "", jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = "")) },
                                // 2.2.52: a phone that already has a JMP line is adding an extra line ($2.45/mo on JMP).
                                extraLine = savedLines.isNotEmpty(),
                            )
                            }
                        })
                    }
                    GetNumberStep.COSTS -> if (gn.extraLine || (hasExistingNumber && !pc.android.phonelink.GnRegMemory.move)) {
                        val parent = gn.extraParentId.ifBlank { extraParent() }
                        val clearExtra = {
                            chosenAddBeforePick = false
                            extraError = null
                            saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "",
                                extraLine = false, extraParentId = "", extraLineId = ""))
                        }
                        pc.android.phonelink.GnExtraLineConfirmScreen(
                            tel = tel,
                            unlocked = valid,
                            loadCode = {
                                val parentLine = JmpRuntime.lines(ctx).filter { it.id == parent } +
                                    JmpRuntime.lines(ctx).filter { it.id != parent && it.id != gn.extraLineId && JmpRuntime.hasPhoneNumber(ctx, it.id) }
                                parentLine.firstOrNull()?.let { JmpRuntime.clientFor(ctx, it.id).start() }
                                var found = extraLineCodeFrom(ctx, parentLine, parent)
                                // The existing line may still be connecting when the screen opens.
                                var waits = 0
                                while (found == null && waits++ < 10 && parentLine.none { JmpRuntime.clientFor(ctx, it.id).status.value == JmpClient.Status.ONLINE }) {
                                    kotlinx.coroutines.delay(1_000)
                                    found = extraLineCodeFrom(ctx, parentLine, parent)
                                }
                                found
                            },
                            working = extraBusy,
                            error = extraError,
                            onContinue = {
                                if (!extraBusy) {
                                    val currentLicense = runCatching { store.current() }.getOrNull()
                                    if (currentLicense != null) license = currentLicense
                                    if (currentLicense !is PhoneLinkLicense.Result.Valid) {
                                        extraError = null
                                        saveGn(gn.copy(step = GetNumberStep.COSTS))
                                    } else {
                                        extraBusy = true
                                        extraError = null
                                        val order = if (gn.extraLine) gn else GetNumberResume.addPicked(gn, parent)
                                        scope.launch {
                                            try {
                                                val parentLines = listOfNotNull(JmpRuntime.lineFor(ctx, parent))
                                                val code = extraLineCodeFrom(ctx, parentLines, parent)
                                                    ?: extraLineCodeFrom(ctx, JmpRuntime.lines(ctx).filter { JmpRuntime.hasPhoneNumber(ctx, it.id) }, parent)
                                                if (code == null) {
                                                    extraError = "Couldn't get your JMP code. Try again."
                                                } else {
                                                    val line = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { JmpRuntime.prepareExtraLine(ctx, parent) }
                                                    if (line == null) extraError = "Couldn't add the number. Try again."
                                                    else {
                                                        linesVersion++
                                                        if (gn.e164 == order.e164) saveGn(order.copy(step = GetNumberStep.JMP_SETUP, extraLineId = line.id))
                                                    }
                                                }
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                extraError = "Couldn't add the number. Try again."
                                            } finally {
                                                extraBusy = false
                                            }
                                        }
                                    }
                                }
                            },
                            onChange = clearExtra,
                            onBack = clearExtra,
                            onUnlockNeeded = {
                                val currentLicense = runCatching { store.current() }.getOrNull()
                                if (currentLicense is PhoneLinkLicense.Result.Valid) license = currentLicense
                                else saveGn((if (gn.extraLine) gn else GetNumberResume.addPicked(gn, parent)).copy(step = GetNumberStep.PAY_KEYLINE))
                            },
                        )
                    } else GnCostsScreen(tel, valid, liveDeposit = gn.jmpDeposit,
                        onContinue = { saveGn(gn.copy(step = GetNumberResume.afterCosts(valid))) },
                        onChange = { saveGn(gn.copy(step = GetNumberStep.PICK)) },
                        onBack = { saveGn(gn.copy(step = GetNumberStep.PICK)) })
                    GetNumberStep.PAY_KEYLINE -> GnPayKeylineScreen(tel, runCatching { PhoneLinkLicense.Plan.valueOf(gn.plan) }.getOrDefault(PhoneLinkLicense.Plan.MONTHLY),
                        onPlan = { p -> saveGn(gn.copy(plan = p.name)) },
                        onPay = { p ->
                             val currentLicense = if (gn.extraLine || (hasExistingNumber && !pc.android.phonelink.GnRegMemory.move))
                                 runCatching { store.current() }.getOrNull() else null
                             if (currentLicense is PhoneLinkLicense.Result.Valid) {
                                 license = currentLicense
                                 saveGn(gn.copy(step = if (gn.extraLine && gn.extraLineId.isEmpty()) GetNumberStep.COSTS
                                     else if (gn.extraLine) GetNumberStep.JMP_SETUP else GetNumberStep.COSTS))
                             } else PhoneLinkPayment.payUrlFor(p).takeIf { !PhoneLinkPayment.isTestLink(it) }?.let { PayTab.open(actCtx, it) }
                         },
                        onCode = { code -> store.unlock(code).also { r -> if (r is PhoneLinkLicense.Result.Valid) {
                            license = runCatching { store.current() }.getOrNull(); linkError = false; jmp.start(); saveGn(gn.copy(step = if (gn.extraLine && gn.extraLineId.isEmpty()) GetNumberStep.COSTS else GetNumberStep.JMP_SETUP)) } } },
                        onBack = { saveGn(gn.copy(step = GetNumberStep.COSTS)) }, linkError = linkError)
                    GetNumberStep.JMP_SETUP, GetNumberStep.PAY_JMP -> if (!gn.extraLine && hasExistingNumber && !pc.android.phonelink.GnRegMemory.move &&
                        gn.e164 != activeLine?.number) {
                        // Orders saved by 2.2.54: ask before touching JMP, and keep the picked number.
                        pc.android.phonelink.GnSavedExtraChoiceScreen(gn.pretty,
                            onContinue = { pickedChoiceOpen = true },
                            onBack = { saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", pretty = "", place = "", extra = "")) })
                    } else key(gn.extraLineId) {
                        val orderLine = if (gn.extraLine && gn.extraLineId.isNotEmpty()) remember(gn.extraLineId) { JmpRuntime.clientFor(ctx, gn.extraLineId) } else jmp
                        val orderStatus by orderLine.status.collectAsState()
                        LaunchedEffect(orderLine) {
                            if (gn.extraLine) {
                                runCatching { orderLine.start() }
                            }
                        }
                        LaunchedEffect(orderLine, orderStatus) {
                            if (gn.extraLine && orderStatus == JmpClient.Status.ONLINE) runCatching { orderLine.addGatewayContact() }
                        }
                        GnJmpSignupScreen(tel,
                        ready = orderStatus == JmpClient.Status.ONLINE,
                        preparing = onb.phase == JmpSignupState.Phase.WORKING,
                        prepareError = if (gn.extraLine) pc.android.phonelink.PhoneLinkCopy.GN_ERR_SETUP.takeIf { orderStatus == JmpClient.Status.BAD_LOGIN }
                            else onb.reason?.takeIf { onb.phase == JmpSignupState.Phase.FAILED }?.let { pc.android.phonelink.PhoneLinkCopy.onboardError(it) }
                            ?: pc.android.phonelink.PhoneLinkCopy.GN_ERR_SETUP.takeIf { status == JmpClient.Status.BAD_LOGIN },
                        onRetryPrepare = { if (gn.extraLine) orderLine.start() else { signup.reset(); gnPrepare() } },
                        run = { prev, action, values ->
                            if (gn.extraLine && (gn.extraLineId.isEmpty() || gn.extraLineId == gn.extraParentId))
                                throw IllegalStateException("Extra line not ready")
                            val sent = if (gn.extraLine && prev != null && action != pc.android.phonelink.jmp.CmdAction.CANCEL &&
                                prev.form?.fields?.any { it.name == "code" } == true &&
                                !pc.android.phonelink.JmpGuide.isExtraLineCode(values["code"]?.firstOrNull()?.trim()))
                                throw IllegalStateException("Extra line code required")
                            else values
                            orderLine.command(JmpNodes.REGISTER, prev, action, sent)
                        },
                        // 2.2.38: "Invite friends first" only if JMP returns a reusable code for this account; sharing leaves the saved order untouched.
                        loadInviteCode = { pc.android.phonelink.JmpCodeExtract.reusableCode(orderLine.command(JmpNodes.REFERRAL_CODES)) },
                        onInvite = { code ->
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, pc.android.phonelink.PhoneLinkCopy.referShareText(code)) }
                            runCatching { ctx.startActivity(android.content.Intent.createChooser(send, pc.android.phonelink.PhoneLinkCopy.REFER_TITLE)) }
                        },
                        // 2.2.52: second line. Ask the existing line for its extra-line code and fill it into JMP's code step.
                        loadExtraLineCode = if (gn.extraLine && savedLines.isNotEmpty() && !pc.android.phonelink.GnRegMemory.move) ({ if (gn.extraLine) extraLineCodeFrom(ctx, JmpRuntime.lines(ctx).filter { it.id != gn.extraLineId && JmpRuntime.hasPhoneNumber(ctx, it.id) }, gn.extraParentId) else extraLineCodeFrom(ctx, savedLines, activeLineId) }) else null,
                        extraLineOrder = gn.extraLine,
                        // 2.2.58: not-enough-balance screen. The shared balance is read from the existing line (the parent), not the new line.
                        loadBalance = if (gn.extraLine) ({
                            val parentId = gn.extraParentId.ifBlank { activeLineId }
                            val parentClient = if (parentId.isNotBlank()) JmpRuntime.clientFor(ctx, parentId) else jmp
                            pc.android.phonelink.jmp.JmpBalanceCheck.refresh({ parentClient.command(pc.android.phonelink.jmp.JmpBalance.INFO) })
                        }) else null,
                        onAddCredit = if (gn.extraLine) ({ runCmd(pc.android.phonelink.jmp.JmpBalance.TOP_UP, "Add Credit", 10) }) else null,
                        // Back to the extra-number confirm screen. Adding the number still needs the user's Continue tap there.
                        onReturnToConfirm = if (gn.extraLine) ({ saveGn(gn.copy(step = GetNumberStep.COSTS, jmpPayUrl = "", jmpPayOpened = false)) }) else null,
                        savedPayUrl = gn.jmpPayUrl, payOpened = gn.jmpPayOpened,
                        onPayUrl = { u -> if (u != gn.jmpPayUrl) saveGn(gn.copy(step = GetNumberStep.PAY_JMP, jmpPayUrl = u)) },
                        savedDeposit = gn.jmpDeposit,
                        onPayReset = { saveGn(gn.copy(step = GetNumberStep.JMP_SETUP, jmpPayUrl = "", jmpPayOpened = false)) },
                        onDeposit = { d -> if (d != gn.jmpDeposit) saveGn(gn.copy(jmpDeposit = d)) },
                        onPayOpened = { saveGn(gn.copy(step = GetNumberStep.PAY_JMP, jmpPayOpened = true)) },
                        onDone = {
                            val e164 = gn.e164
                            val extra = gn.extraLine
                            val targetLineId = if (extra) gn.extraLineId else activeLineId
                            if (e164.isNotBlank() && (!extra || (targetLineId.isNotEmpty() && targetLineId != gn.extraParentId))) {
                                scope.launch {
                                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                                        JmpRuntime.updateLineNumber(ctx, targetLineId, e164)
                                        if (extra) JmpRuntime.finishExtraLine(ctx, targetLineId)
                                    }
                                    linesVersion++
                                }
                            }
                            saveGn(gn.copy(step = GetNumberStep.DONE, jmpPayUrl = ""))
                            if (bringAfter || pc.android.phonelink.GnRegMemory.move) {
                                bringAfter = false; runCmd(JmpNodes.PORT_IN, pc.android.phonelink.PhoneLinkCopy.PORT_IN, 0)
                            }
                        },
                        onUseHeld = { heldE164 ->
                            val d = heldE164.filter { it.isDigit() }.takeLast(10)
                            val prettyHeld = if (d.length == 10) "(" + d.take(3) + ") " + d.substring(3, 6) + "-" + d.substring(6) else heldE164
                            saveGn(gn.copy(e164 = heldE164, pretty = prettyHeld, place = "", extra = "",
                                step = GetNumberStep.JMP_SETUP, jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = ""))
                        },
                        onPickAnother = { saveGn(gn.copy(step = GetNumberStep.PICK, e164 = "", jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = "")) },
                        onAddFromHeld = if (savedLines.isNotEmpty() && !pc.android.phonelink.GnRegMemory.move) ({ addPickedNumber() }) else null,
                        onReplaceFromHeld = if (savedLines.isNotEmpty() && !pc.android.phonelink.GnRegMemory.move) ({ replaceCurrentNumber() }) else null,
                        currentNumber = activeLine?.number?.takeIf { it.isNotBlank() }?.let { pc.android.phonelink.jmp.JmpAddress.pretty(it) },
                        onBack = { saveGn(gn.copy(step = GetNumberStep.COSTS)) },
                        onBackToNumbers = { saveGn(gn.copy(step = GetNumberStep.PICK)) },
                        payOpener = pc.android.phonelink.LinkOpener { PayTab.open(actCtx, it) },
                        onRemoveFavorite = if (pc.android.phonelink.jmp.JmpFavorites.isFavorite(favorites, tel.e164)) {
                            { favorites = runCatching { favStore.remove(tel.e164) }.getOrDefault(favorites) }
                        } else null,
                        prepareErrorCode = onb.takeIf { it.phase == JmpSignupState.Phase.FAILED }?.errorCode,
                        onShareLog = shareLogHook,
                        onConnect = { orderLine.start(); orderLine.onNetworkAvailable() }, onReconnect = { orderLine.ensureConnecting() })
                    }
                    GetNumberStep.DONE -> GnDoneScreen(gn.pretty,
                        onText = {
                            if (gn.extraLine && gn.extraLineId.isNotEmpty()) JmpRuntime.lineFor(ctx, gn.extraLineId)?.let { l ->
                                activeLineId = l.id; JmpRuntime.selectLine(ctx, l.id); account = l.account.bareJid
                            }
                            clearGn(); goTexts()
                        },
                        onCall = { val n = gn.e164; val callLine = if (gn.extraLine && gn.extraLineId.isNotEmpty()) gn.extraLineId else activeLine?.id
                            clearGn(); goTexts(); ctx.startActivity(PhoneLinkCallActivity.dialIntent(ctx, n, callLine)) },
                        onClose = { clearGn(); goTexts() })
                }
            }
            else -> {
                val lineUis = savedLines.map { l ->
                    val c = JmpRuntime.clientFor(ctx, l.id)
                    val hasNum = runCatching { JmpRuntime.hasPhoneNumber(ctx, l.id) }.getOrDefault(false)
                    JmpLineUi(
                        id = l.id,
                        title = if (l.number.isNotBlank()) pc.android.phonelink.jmp.JmpAddress.pretty(l.number)
                            else l.label.ifBlank { pc.android.phonelink.PhoneLinkCopy.PHONE_LINE },
                        subtitle = l.label.takeIf { l.number.isNotBlank() && it.isNotBlank() } ?: "",
                        hasPhoneNumber = hasNum,
                        onSettings = { activeLineId = l.id; JmpRuntime.selectLine(ctx, l.id); account = l.account.bareJid; screen = 5 },
                        status = c.status.value,
                        unread = c.unreadCount,
                        onOpen = { activeLineId = l.id; JmpRuntime.selectLine(ctx, l.id); account = l.account.bareJid; goTexts() },
                        onMenu = { activeLineId = l.id; JmpRuntime.selectLine(ctx, l.id); account = l.account.bareJid; screen = 5 },
                        onSignOut = {
                            scope.launch {
                                val (nextActive, nextAccount) = withContext(Dispatchers.IO) {
                                    JmpRuntime.removeLine(ctx, l.id)
                                    JmpRuntime.activeLineId(ctx) to JmpRuntime.lines(ctx).firstOrNull()?.account?.bareJid
                                }
                                linesVersion++
                                activeLineId = nextActive
                                account = nextAccount
                            }
                        },
                    )
                }
                val setupContent: @Composable () -> Unit = { JmpActivateScreen(license, embedded = true,
                    pendingOrder = if (PhoneLinkLanding.hasPendingOrder(gn)) pc.android.phonelink.PendingOrderUi(gn.pretty, gn.step == GetNumberStep.DONE) { screen = 10 } else null,
                    onGetPhoneLink = { screen = 1 }, onMoveNumber = { screen = 2 }, onBack = onBack, onGetNumber = { openAddNumber { screen = 10 } },
                    jmp = JmpStepUi(status, account,
                        onSignIn = { j, p ->
                            scope.launch {
                                val added = withContext(Dispatchers.IO) { JmpRuntime.addLine(ctx, JmpAccount(j, p)) }
                                activeLineId = added.id
                                account = added.account.bareJid
                                linesVersion++
                            }
                        },
                        onTexts = { goTexts() }, onMenu = { screen = 5 },
                        onSignOut = {
                            // 2.2.32 HOSS B2: only after the confirmation dialog; removes only confirmed-numberless ("P") lines.
                            scope.launch {
                                val (nextActive, nextAccount) = withContext(Dispatchers.IO) {
                                    JmpRuntime.signOutPendingLines(ctx, confirmed = true)
                                    JmpRuntime.activeLineId(ctx) to JmpRuntime.lines(ctx).firstOrNull()?.account?.bareJid
                                }
                                activeLineId = nextActive
                                account = nextAccount
                                signup.reset(); linesVersion++
                            }
                        },
                        onboard = JmpOnboardUi(onb, onGet = { openAddNumber { screen = 10 } },
                            onBring = { if (account != null && status != JmpClient.Status.SIGNED_OUT && status != JmpClient.Status.BAD_LOGIN) screen = 2 else startFlow(2) },
                            onShareLog = shareLogHook)),
                    lines = lineUis,
                    onAddNumber = { openAddNumber { if (!PhoneLinkLanding.hasPendingOrder(gn)) clearGn(); screen = 10 } },   // a pending order is resumed, never cleared
                    onJoinSharedLine = { invite, replaceExisting ->
                        // HOSS B1: only reached from the explicit confirmation step. A saved line with the same JID is
                        // replaced only when the user confirmed "Replace the saved sign-in for <jid>?".
                        val exists = JmpRuntime.lines(ctx).any { it.account.bareJid.equals(invite.bareJid, ignoreCase = true) }
                        pendingShareLine.value = null
                        if (exists && !replaceExisting) {
                            false
                        } else {
                            if (exists) {
                                // Replace: the saved sign-in stays until the code's sign-in worked. Refused: the saved sign-in stays.
                                // Not checked (offline, timed out): the saved sign-in stays and the new one is kept and tried again later.
                                val r = JmpRuntime.replaceFromCode(ctx, invite)
                                JmpRuntime.lastReplaceResult = r
                                val ok = r == JmpRuntime.ReplaceResult.REPLACED
                                activeLineId = JmpRuntime.activeLineId(ctx)
                                linesVersion++
                                ok
                            } else {
                                val added = JmpRuntime.addLine(ctx, invite.toAccount(), invite.number, invite.label, replaceExisting = replaceExisting, joined = true)
                                activeLineId = added.id
                                account = added.account.bareJid
                                linesVersion++
                                true
                            }
                        }
                    },
                    initialShareCode = pendingShareLine.collectAsState().value.orEmpty(),
                    savedLineJids = savedLines.map { it.account.bareJid },
                    onShareLineDismissed = { if (pendingShareLine.value != null) pendingShareLine.value = null },
                    // 2.2.33: Refer a friend from the active Phone Link screen; Back returns here.
                    onRefer = {
                        val numbered = savedLines.filter { runCatching { JmpRuntime.hasPhoneNumber(ctx, it.id) }.getOrDefault(false) }
                        val target = numbered.firstOrNull { it.id == activeLineId } ?: numbered.firstOrNull()
                        if (target != null) {
                            activeLineId = target.id
                            JmpRuntime.selectLine(ctx, target.id)
                            account = target.account.bareJid
                        }
                        runCmd(JmpNodes.REFERRAL_CODES, pc.android.phonelink.PhoneLinkCopy.REFER_TITLE, 0)
                    })
                }
                // 2.2.38: Calls and Texts read the selected line; the badges count every saved line (same source as the home badge).
                val counts = lineCounts()
                val numbered = savedLines.filter { JmpRuntime.hasPhoneNumber(ctx, it.id) }
                fun labelOf(l: pc.android.phonelink.jmp.JmpLine) = if (l.number.isNotBlank()) pc.android.phonelink.jmp.JmpAddress.pretty(l.number) else l.label.ifBlank { pc.android.phonelink.PhoneLinkCopy.PHONE_LINE }
                val chips = numbered.map { l -> PhoneLineChip(l.id, labelOf(l), l.id == activeLine?.id, counts[l.id]?.total ?: 0) }
                val marks by jmp.readMarks.collectAsState()
                val callLog by jmp.callLog.collectAsState()
                PhoneLinkTabsScreen(
                    tab = phoneTab, onTab = { phoneTabIx = it.ordinal }, onBack = onBack, status = status,
                    lines = chips,
                    onSelectLine = { id -> numbered.firstOrNull { it.id == id }?.let { l -> activeLineId = l.id; JmpRuntime.selectLine(ctx, l.id); account = l.account.bareJid } },
                    lineLabel = activeLine?.let { labelOf(it) }.takeIf { numbered.isNotEmpty() },
                    noNumber = numbered.isEmpty(),   // 2.2.39: also when no line is saved at all
                    onPickNumber = { saveGn(if (gn.hasNumber) gn else gn.copy(step = GetNumberStep.PICK)); screen = 10 },
                    texts = texts, readMarks = marks, calls = callLog,
                    badgeCalls = counts.values.sumOf { it.missed }, badgeTexts = counts.values.sumOf { it.texts },
                    onOpenThread = { thread = it; screen = 4 },
                    onDeleteThread = { jmp.deleteThread(it) },
                    onDeleteCall = { jmp.deleteCall(it) },
                    onCall = { n -> ctx.startActivity(PhoneLinkCallActivity.dialIntent(ctx, n, activeLine?.id)) },
                    onCallsViewed = { shown -> (shown ?: activeLine?.id)?.let { id -> if ((actCtx as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) != false) JmpRuntime.markCallsViewed(ctx, id) } },
                    chooseContact = { fill -> pc.android.phonelink.ChooseContactRow(onNumber = fill, onNamesChanged = { namesVersion++ }) },
                    setup = setupContent,
                )
            }
        }
        }
    }

    // 2.2.41 Add contact: true if a line with a phone number is saved (read off the main thread).
    fun hasNumber(ctx: Context): Boolean = runCatching { JmpRuntime.anyPhoneNumber(ctx.applicationContext) }.getOrDefault(false)

    /** 2.2.41 Add contact: open My Number on [thread]'s text thread (the active line with a number). No number: My Number shows its setup. */
    fun openThread(ctx: Context, thread: String) {
        val app = ctx.applicationContext
        val line = runCatching {
            val withNumber = JmpRuntime.linesWithNumbers(app)
            val active = JmpRuntime.activeLineId(app)
            withNumber.firstOrNull { it.id == active } ?: withNumber.firstOrNull()
        }.getOrNull()
        if (line != null) pendingOpen.value = OpenTarget(line.id, thread, false)
        openRequest.value = true
    }
}

/**
 * 2.2.52: second line. Asks an existing line that is connected for its extra-line code (JMP "subaccount"), trying the active
 * line first. Returns the code, or null when no existing line is connected or JMP gives no code. The code is never logged.
 */
internal suspend fun extraLineCodeFrom(ctx: android.content.Context, lines: List<pc.android.phonelink.jmp.JmpLine>, activeId: String): String? {
    val order = lines.sortedByDescending { it.id == activeId }
    for (l in order) {
        val c = runCatching { JmpRuntime.clientFor(ctx, l.id) }.getOrNull() ?: continue
        if (c.status.value != JmpClient.Status.ONLINE) continue
        val code = runCatching { pc.android.phonelink.JmpCodeExtract.lineCode(c.command(JmpNodes.SUBACCOUNT)) }.getOrNull()
        if (code != null) return code
    }
    return null
}

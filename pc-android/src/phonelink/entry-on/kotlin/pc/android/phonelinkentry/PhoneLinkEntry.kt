package pc.android.phonelinkentry

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.JmpCommandScreen
import pc.android.phonelink.JmpActivateScreen
import pc.android.phonelink.JmpMenuScreen
import pc.android.phonelink.JmpStepUi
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
import java.io.File

/**
 * Settings entry for Phone Link. Compiled into the APK only with -Pkeyline.phonelink=true; otherwise the
 * entry-off stub (AVAILABLE = false) is used and Settings shows no row. Unlock is by signed unlock code, checked offline.
 * Built-in JMP (phase 1): sign-in, Texts and JMP's own forms, all behind the unlock. The connection lives in KeyLine's
 * background service (SimplexService calls [onServiceStart] / [onServiceStop]).
 */
object PhoneLinkEntry {
    const val AVAILABLE = true
    /** Left side menu row (owner, Dec 16, 2026 11:44 AM: "Add a new left side menu with My Number"). Deliberate line break: "My" over "Number". */
    const val DRAWER_LABEL = "My\nNumber"
    const val ROW_TITLE = "Phone Link"                                   // new for 14.1
    const val ROW_SUB = "Call and text regular phones with JMP"

    fun onServiceStart(ctx: Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (String, String) -> Unit, ring: (String?) -> Unit = {}) =
        JmpRuntime.onServiceStart(ctx, socks, smpKeepIdleSec, notify, ring)
    /** SMP traffic woke the radio: JMP keepalive rides along (see JmpRuntime). */
    fun onRadioWake() = JmpRuntime.onRadioWake()
    /** Class name of the JMP call screen, for the incoming-call notification. */
    const val CALL_ACTIVITY = "pc.android.phonelinkentry.PhoneLinkCallActivity"

    fun onServiceStop(ctx: Context) = JmpRuntime.onServiceStop(ctx)
    fun onForeground(fg: Boolean) = JmpRuntime.onForeground(fg)

    @Composable
    fun Host(onBack: () -> Unit) {
        val ctx = LocalContext.current.applicationContext
        val store = remember { PhoneLinkStore(File(ctx.noBackupFilesDir, "phonelink"), KeystoreSeedWrapper(ctx, alias = "pc-phonelink-wrap-v1")) }
        var license by remember { mutableStateOf(runCatching { store.current() }.getOrNull()) }
        val valid = license is PhoneLinkLicense.Result.Valid
        val jmp = remember { JmpRuntime.get(ctx) }
        val status by jmp.status.collectAsState()
        val texts by jmp.texts.collectAsState()
        var account by remember { mutableStateOf(jmp.account?.bareJid) }
        // Screens: 0 setup, 1 unlock, 2 move, 3 texts, 4 thread, 5 JMP account, 6 command. Everything but unlock needs a valid code.
        var screen by rememberSaveable { mutableStateOf(if (valid) 0 else 1) }
        var thread by rememberSaveable { mutableStateOf("") }
        var cmdNode by rememberSaveable { mutableStateOf("") }
        var cmdTitle by rememberSaveable { mutableStateOf("") }
        var cmdBack by rememberSaveable { mutableStateOf(5) }
        if (!valid && screen != 1) screen = 1
        if (valid) DisposableEffect(Unit) { jmp.start(); onDispose { } }
        BackHandler { when {
            screen == 0 || screen == 1 && !valid -> onBack()
            screen == 4 -> screen = 3
            screen == 6 -> screen = cmdBack
            else -> screen = 0
        } }
        fun runCmd(node: String, title: String, back: Int) { cmdNode = node; cmdTitle = title; cmdBack = back; screen = 6 }
        when (screen) {
            1 -> PhoneLinkCheckoutScreen(license, onUnlock = { code -> store.unlock(code).also { if (it is PhoneLinkLicense.Result.Valid) { license = runCatching { store.current() }.getOrNull(); screen = 0; jmp.start() } } },
                    onBack = { if (valid) screen = 0 else onBack() })
            2 -> MoveNumberScreen(onBack = { screen = 0 }, onStartMove = { runCmd(JmpNodes.PORT_IN, pc.android.phonelink.PhoneLinkCopy.PORT_IN, 2) },
                    canStartMove = status == JmpClient.Status.ONLINE)
            3 -> JmpTextsScreen(texts, status, onOpen = { thread = it; screen = 4 }, onBack = { screen = 0 },
                onCall = { n -> ctx.startActivity(PhoneLinkCallActivity.dialIntent(ctx, n)) })
            4 -> {
                DisposableEffect(thread) { jmp.openThread = thread; onDispose { jmp.openThread = null } }
                JmpThreadScreen(thread, texts, status, onSend = { jmp.send(thread, it) }, onRetry = { jmp.retry(it) }, onBack = { screen = 3 },
                    onCall = { ctx.startActivity(PhoneLinkCallActivity.dialIntent(ctx, thread)) })
            }
            5 -> JmpMenuScreen(onRun = { n, t -> runCmd(n, t, 5) }, loadList = { jmp.commandList() }, onBack = { screen = 0 })
            6 -> JmpCommandScreen(cmdTitle, cmdNode, run = { prev, action, values -> jmp.command(cmdNode, prev, action, values) }, onBack = { screen = cmdBack })
            else -> JmpActivateScreen(license, onGetPhoneLink = { screen = 1 }, onMoveNumber = { screen = 2 }, onBack = onBack,
                jmp = JmpStepUi(status, account,
                    onSignIn = { j, p -> jmp.signIn(JmpAccount(j, p)); account = j.substringBefore('/') },
                    onTexts = { screen = 3 }, onMenu = { screen = 5 },
                    onSignOut = { jmp.signOut(); account = null }))
        }
    }
}

package pc.android

import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pc.android.ui.*
import pc.identity.SeedWrapper
import java.io.File

enum class Screen { ONBOARD, CARD, ADD, INBOX, SETTINGS, USERNAME, VERIFY, BACKUP, RESTORE, ROTATE, PLUS, NUMBERS }

class PrivateNumberActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // GrapheneOS hardening (M6): keys, invite QR, backups and Plus keys are on these screens. Always FLAG_SECURE:
        // no screenshots, no screen recording/casting, blank recents thumbnail.
        if (secureWindow) window.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val repo = IdentityRepository(File(noBackupFilesDir, "pc-identity"), wrapperFactory(this))
        val plus = PlusLicenseStore(File(noBackupFilesDir, "pc-plus"), plusWrapperFactory(this))
        setContent { PcTheme { Surface(color = MaterialTheme.colorScheme.background) { PrivateNumberApp(repo, plus) } } }
    }
    companion object {
        /** Tests (Robolectric has no AndroidKeyStore) replace this. */
        @JvmStatic var wrapperFactory: (android.content.Context) -> SeedWrapper = { KeystoreSeedWrapper(it) }
        /** Separate Keystore key for the Plus entitlement. */
        @JvmStatic var plusWrapperFactory: (android.content.Context) -> SeedWrapper = { KeystoreSeedWrapper(it, alias = "pc-plus-wrap-v1") }
        /** Screenshot tests (ScreenshotRenders) turn this off; it is on in every build. */
        @JvmStatic var secureWindow: Boolean = true
    }
}

/** Tests replace this to count alerts. */
var alertFactory: (android.content.Context) -> AlertSignal = { DeviceAlertSignal(it) }

fun keyStorageText(repo: IdentityRepository) = when {
    repo.strongBox -> "Secure element (StrongBox)"
    repo.hardwareBacked -> "Hardware-backed keystore (TEE); this phone has no StrongBox"
    else -> "Software keystore only. This phone can't protect the key in hardware"
}

@Composable
fun PrivateNumberApp(repo: IdentityRepository, plus: PlusLicenseStore? = null, numbers: pc.pstn.NumberDirectoryProvider = pc.pstn.MockNumberDirectoryProvider()) {
    val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    var state by remember { mutableStateOf(repo.load()) }
    var screen by rememberSaveable { mutableStateOf(if (state == null) Screen.ONBOARD else Screen.CARD) }
    var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<ByteArray?>(null) }; var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var settings by remember { mutableStateOf(repo.settings()) }
    val voicePrefs = remember { ctx.getSharedPreferences("pc-voice", android.content.Context.MODE_PRIVATE) }
    var privateCalls by remember { mutableStateOf(voicePrefs.getBoolean("onion_default", true)) }
    var plusStatus by remember { mutableStateOf(plus?.status()) }; var plusMsg by remember { mutableStateOf<String?>(null) }; var plusOk by remember { mutableStateOf(false) }
    var inbox by remember { mutableStateOf(state?.let { repo.inbox(it) }) }; var tick by remember { mutableIntStateOf(0) }
    var lookup by remember { mutableStateOf<pc.identity.UsernameResolver.Result?>(null) }; var lookupNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state) { state?.let { inbox = repo.inbox(it); runCatching { HeartbeatWorker.schedule(ctx) } } }
    fun go(s: Screen) { error = null; screen = s }
    fun work(block: suspend () -> Unit) { busy = true; scope.launch { try { block() } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName } finally { busy = false } } }
    fun inboxChanged() { inbox?.let { repo.saveInbox(it) }; tick++ }
    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val b = pendingBackup; pendingBackup = null
        if (uri != null && b != null) { ctx.contentResolver.openOutputStream(uri)?.use { it.write(b) }
            settings = settings.copy(backupDoneAt = System.currentTimeMillis() / 1000); repo.saveSettings(settings); toast("Backup saved"); go(Screen.CARD) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { restoreBytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }; go(Screen.RESTORE) }
    }
    BackHandler(enabled = screen != Screen.ONBOARD && screen != Screen.CARD) { go(if (state == null) Screen.ONBOARD else Screen.CARD) }

    when (screen) {
        Screen.ONBOARD -> OnboardingScreen(busy, error, onStart = { name -> work {
                val s = withContext(Dispatchers.Default) { repo.create().also { s -> name?.let { repo.claimUsername(s, it) } } }
                settings = repo.settings(); state = s; go(Screen.CARD)
                if (name != null) scope.launch(Dispatchers.IO) { runCatching { repo.publishCurrentUsername(s, UsernameSync.directory(repo)); if (repo.outbox().isNotEmpty()) UsernameSync.scheduleRetry(ctx) } } } },
            onRestore = { open.launch(arrayOf("*/*")) })
        Screen.CARD -> state?.let { s -> key(tick) { NumberCardScreen(s, settings.username?.username, repo.currentInvite(s).toText(settings.username?.username), inbox?.pending()?.size ?: 0,
            repo.showBackupPrompt(s),
            onShare = { ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, repo.currentInvite(s).toText(settings.username?.username)), "Share invite")) },
            onAdd = { lookup = null; lookupNote = null; go(Screen.ADD) }, onRequests = { go(Screen.INBOX) }, onSettings = { go(Screen.SETTINGS) },
            onBackup = { go(Screen.BACKUP) }, onDismissBackup = { settings = settings.copy(backupPromptDismissedAt = System.currentTimeMillis() / 1000); repo.saveSettings(settings); tick++ }) } }
        Screen.ADD -> AddContactScreen(
            onScanned = { t -> val p = pc.inbox.Invite.parse(t)
                if (p == null) toast("That QR code isn't a contact invite") else { val name = p.third?.let { "@$it" } ?: "Contact"; repo.observeKey(name, p.first); toast("Added $name"); go(Screen.CARD) } },
            onLookup = { n -> if (settings.relays.isEmpty()) { lookup = null; lookupNote = "No directory is set up in this test build, so usernames can't be looked up yet. Scan their QR code instead." }
                else work { lookupNote = null; lookup = withContext(Dispatchers.IO) { pc.discovery.RelayClient(settings.relays.first(), settings.socksPort).use { r ->
                    pc.discovery.Directory(listOf(r)).lookupUsername(n, System.currentTimeMillis() / 1000, repo.contacts().firstOrNull { it.name == "@" + pc.identity.Username.normalize(n) }?.trust?.key) } } } },
            lookup = lookup, lookupNote = lookupNote,
            onPick = { k -> lookup?.let { repo.observeKey("@" + it.username, k) }; toast("Added"); go(Screen.CARD) }, onBack = { go(Screen.CARD) })
        Screen.INBOX -> inbox?.let { ib -> key(tick) { RequestInboxScreen(ib.all(), ib.params,
            onAccept = { ib.accept(it)?.let { r -> repo.observeKey(r.displayName, r.sender) }; inboxChanged() },
            onBlock = { ib.block(it); inboxChanged() }, onReport = { ib.report(it, "reported from inbox"); inboxChanged() }, onBack = { go(Screen.CARD) }) } }
        Screen.SETTINGS -> SettingsScreen(settings.username?.username, settings.powBits,
            onPowBits = { b -> settings = settings.copy(powBits = b); repo.saveSettings(settings); inbox?.params = settings.powParams },
            onUsername = { go(Screen.USERNAME) }, onBackup = { go(Screen.BACKUP) }, onVerifyInPerson = { go(Screen.VERIFY) }, onRotate = { go(Screen.ROTATE) }, onBack = { go(Screen.CARD) },
            privateCalls = privateCalls, onPrivateCalls = { v -> privateCalls = v; voicePrefs.edit().putBoolean("onion_default", v).apply() },
            plusStatus = plusStatus, onPlus = plus?.takeIf { pc.android.KeylineFeatures.PLUS_ENABLED }?.let { { plusMsg = null; go(Screen.PLUS) } }, onNumbers = { go(Screen.NUMBERS) })
        Screen.NUMBERS -> pc.android.home.KeylineTheme { Surface(color = pc.android.home.KeylineColors.Obsidian) {
            pc.android.home.NumbersTab(numbers, initialPage = "partners", initialCountry = "US") } }
        Screen.PLUS -> {
            // Unlock UI is kept in src/plus; not compiled into the customer APK.
            go(Screen.SETTINGS)
        }
        Screen.USERNAME -> state?.let { s -> UsernameScreen(settings.username, onClaim = { n -> work {
                val r = withContext(Dispatchers.IO) { repo.changeUsername(s, n, UsernameSync.directory(repo)) }
                if (r is IdentityRepository.UsernameChange.Failed) toast(r.why) else { if (repo.outbox().isNotEmpty()) UsernameSync.scheduleRetry(ctx); settings = repo.settings(); go(Screen.SETTINGS) } } },
            onBack = { go(Screen.SETTINGS) }) }
        Screen.VERIFY -> state?.let { s -> VerifyInPersonScreen(s.publicKey, repo.contacts(), onVerified = { n, k -> repo.markVerified(n, k, pc.identity.VerifyMethod.QR_IN_PERSON); toast("Checked"); go(Screen.SETTINGS) }, onBack = { go(Screen.SETTINGS) }) }
        Screen.BACKUP -> state?.let { s -> PassphraseScreen("Back up", "Your account is saved in a file locked with this passphrase. Without it nobody, including us, can open the file. Write it down somewhere safe.",
            confirm = true, action = "Create backup file", busy = busy, error = error,
            onSubmit = { p -> work { pendingBackup = withContext(Dispatchers.Default) { repo.exportBackup(s, p).also { p.fill(' ') } }; save.launch("keyline-backup.pcbak") } },
            onBack = { go(Screen.CARD) }) }
        Screen.RESTORE -> PassphraseScreen("Restore backup", "Enter the passphrase you chose when you made the backup.", confirm = false, action = "Restore", busy = busy, error = error,
            onSubmit = { p -> val b = restoreBytes; if (b == null) error = "No file" else work { state = withContext(Dispatchers.Default) { repo.restore(b, p).also { p.fill(' ') } }; settings = repo.settings(); go(Screen.CARD) } },
            onBack = { go(if (state == null) Screen.ONBOARD else Screen.CARD) })
        Screen.ROTATE -> state?.let { s -> RotateScreen(busy, onRotate = { r -> work { state = withContext(Dispatchers.Default) { repo.rotate(s, r).first }; go(Screen.CARD) } }, onBack = { go(Screen.SETTINGS) }) }
    }
}

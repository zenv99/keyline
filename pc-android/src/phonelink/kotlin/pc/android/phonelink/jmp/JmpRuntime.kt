package pc.android.phonelink.jmp

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.PhoneLinkStore
import pc.android.phonelink.jmp.call.JmpCall
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide JMP connections (multi-number capable as of 2.2.23), owned by KeyLine's background service.
 * Everything stays on the phone: sign-ins and texts are Keystore-encrypted in noBackupFilesDir, streams go straight
 * to each line's Jabber server (through Tor when KeyLine's SOCKS proxy is on).
 */
object JmpRuntime {
    private val clients = ConcurrentHashMap<String, JmpClient>()
    @Volatile private var multiVault: JmpMultiVault? = null
    @Volatile private var activeId: String = JmpMultiVault.PRIMARY_ID
    @Volatile private var signup: JmpSignup? = null
    @Volatile internal var transportFactoryForTest: ((String) -> JmpTransport)? = null
    @Volatile internal var extraLineRegistrarForTest: JmpRegistrar? = null
    private var extraVault: JmpVault? = null
    @Volatile private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var alarmReceiver: BroadcastReceiver? = null
    @Volatile private var lastRadioWakeMs = 0L
    @Volatile private var lastNet: JmpNet = JmpNet()
    @Volatile private var lastNotify: ((pc.android.phonelinkentry.PhoneLineNote) -> Unit)? = null
    @Volatile private var lastRing: ((String?, String) -> Unit)? = null
    @Volatile private var lastRead: ((String, String) -> Unit)? = null
    /** 2.2.38: the line whose call is ringing now (in memory only). Never changes the line the user selected for sending. */
    @Volatile var ringingLineId: String? = null; private set
    private val ringLock = Any()
    internal enum class RingEvent { START, END, NONE }
    /** What a call change means for the ring marker: a new incoming call starts it; the call leaving INCOMING (any way) ends it. */
    internal fun ringEvent(call: JmpCall?, prev: JmpCall?): RingEvent = when {
        call != null && call.state == JmpCall.State.INCOMING && prev?.sid != call.sid -> RingEvent.START
        prev?.state == JmpCall.State.INCOMING && call?.state != JmpCall.State.INCOMING -> RingEvent.END
        else -> RingEvent.NONE
    }
    /** A call on [lineId] started ringing. */
    internal fun noteRingStart(lineId: String) { synchronized(ringLock) { ringingLineId = lineId } }
    /** [lineId] stopped ringing (answered, declined, answered elsewhere, caller hung up, timed out, signed out). A newer ring on another line stays. */
    internal fun noteRingEnd(lineId: String) { synchronized(ringLock) { if (ringingLineId == lineId) ringingLineId = null } }
    /** 2.2.38: app in front with the screen on. New clients start from it. */
    @Volatile private var inForeground = true
    @Volatile private var appCtx: Context? = null
    /**
     * Mic fix: set by PhoneLinkCallKeeper. Called from [removeLine] before the line's client is discarded, with the
     * line id, so a live background call on that line releases its WebView, service and audio routing.
     */
    @Volatile var onLineRemoved: ((Context, String) -> Unit)? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val ACTION_PING = "pc.android.phonelink.jmp.KEEPALIVE"
    private const val ALARM_REQ = 0x4A4D50

    /** Test hook for injecting a modelled/fake SeedWrapper; defaults to real Android Keystore. */
    @Volatile internal var jmpWrapperFactory: (Context) -> pc.identity.SeedWrapper = { app ->
        KeystoreSeedWrapper(app, alias = "pc-jmp-wrap-v1")
    }
    @Volatile private var warmedUp = false
    val readyFlow = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun isWarmedUp(): Boolean = warmedUp

    /** Pre-decrypts vault + Phone Link stores and builds clients off the main thread. */
    fun warmUp(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        val v = vault(app)
        v.warmUp()
        PhoneLinkStores.warmUp(app)
        val ls = v.lines()
        if (ls.isEmpty()) {
            clientFor(app, activeLineId(app))
        } else {
            ls.forEach { clientFor(app, it.id) }
        }
        warmedUp = true
        readyFlow.value = true
    }

    /**
     * Next release: a backup restore replaced the My Number files. Every loaded line re-reads its texts, calls and
     * deletion marks, and screens recount. Lines restored without a loaded client read the files when first opened.
     */
    fun reloadAfterRestore() {
        clients.values.forEach { c -> runCatching { c.reloadAfterRestore() } }
        linesVersion.value = linesVersion.value + 1
        phoneStateVersion.value = phoneStateVersion.value + 1
    }

    /** Waits for all queued async vault and store writes to finish on disk. */
    fun flushPendingWrites(ctx: Context? = appCtx, timeoutMs: Long = 10_000L) {
        multiVault?.flush(timeoutMs)
        ctx?.let { PhoneLinkStores.flush(it, timeoutMs) }
    }

    internal fun resetForTest() {
        extraVault = null
        clients.clear()
        multiVault = null
        activeId = JmpMultiVault.PRIMARY_ID
        warmedUp = false
        readyFlow.value = false
        jmpWrapperFactory = { app -> KeystoreSeedWrapper(app, alias = "pc-jmp-wrap-v1") }
    }

    private fun vault(ctx: Context): JmpMultiVault = multiVault ?: synchronized(this) {
        multiVault ?: run {
            val app = ctx.applicationContext
            JmpMultiVault(File(app.noBackupFilesDir, "jmp"), jmpWrapperFactory(app), asyncWrites = true)
                .also { v ->
                    multiVault = v
                    v.activeLineId()?.let { activeId = it }
                }
        }
    }

    /** 2.2.38: bumped when the set of saved lines changes, so badges and tabs recount. */
    val linesVersion = kotlinx.coroutines.flow.MutableStateFlow(0)

    private fun buildClient(ctx: Context, lineId: String): JmpClient {
        val app = ctx.applicationContext
        val license = PhoneLinkStores.of(app).license
        val v = vault(app).vaultFor(lineId)
        return JmpClient(transportFactoryForTest?.invoke(lineId) ?: SmackJmpTransport(app), v, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, licensed = { license.isActive }).also { c ->
            // 2.2.32: refuse SMS from a line with no phone number (never a fake "sent").
            c.phoneNumberOk = { hasPhoneNumber(app, lineId) }
            // Stop sharing: after a sign-in with the new password worked, the line list gets it too (list first, then the line's vault).
            c.onPasswordCommit = { acc -> vault(app).setPassword(lineId, acc.password); linesVersion.value = linesVersion.value + 1 }
            runCatching { vault(app).syncListPassword(lineId) }   // a list copy that missed a committed password is repaired from the line's vault
            c.onScreen = inForeground
            // 2.2.32 HOSS B2: probe JMP in the background whenever this line comes online (not only on the Phone Link screen).
            if (license.isActive) scope.launch { c.status.collect { st -> if (st == JmpClient.Status.ONLINE) runCatching { probeLineOnConnect(app, lineId) } } }
        }
    }

    /** Active line's [JmpClient] (backward-compatible default entry point). */
    fun get(ctx: Context): JmpClient = clientFor(ctx, activeLineId(ctx))

    /** Dedicated [JmpClient] for a specific [lineId]. */
    fun clientFor(ctx: Context, lineId: String): JmpClient =
        clients.computeIfAbsent(lineId) { id -> buildClient(ctx, id).also { it.notificationLineId = id } }

    fun lines(ctx: Context): List<JmpLine> = vault(ctx).lines()

    /** A live call on an already loaded line. Does not open the vault or create clients (the call bar polls this). */
    fun loadedLiveCall(): Pair<String, pc.android.phonelink.jmp.call.JmpCall>? {
        for ((id, client) in clients) {
            val c = client.calls.call.value
            if (c != null && c.live) return id to c
        }
        return null
    }

    fun lineFor(ctx: Context, lineId: String): JmpLine? = vault(ctx).lines().firstOrNull { it.id == lineId }

    fun activeLineId(ctx: Context): String {
        val v = vault(ctx)
        val saved = v.activeLineId()
        if (saved != null) { activeId = saved; return saved }
        val first = v.lines().firstOrNull()?.id
        if (first != null) { activeId = first; v.setActiveLine(first); return first }
        return activeId
    }

    fun selectLine(ctx: Context, lineId: String): JmpClient {
        activeId = lineId
        val v = vault(ctx)
        if (v.activeLineId() != lineId) v.setActiveLine(lineId)
        val c = clientFor(ctx, lineId)
        wireClient(c, lineId)
        return c
    }

    fun addLine(ctx: Context, account: JmpAccount, number: String = "", label: String = "", replaceExisting: Boolean = true, pendingSignup: Boolean = false, joined: Boolean = false): JmpLine {
        if (!replaceExisting) {
            // 2.2.31 HOSS B1: refuse to replace a saved line's sign-in; keep its stored credentials and do not re-login it.
            val existing = vault(ctx).lines().firstOrNull { it.account.bareJid.equals(account.bareJid, ignoreCase = true) }
            if (existing != null) return existing
        }
        val existed = vault(ctx).lines().any { it.account.bareJid.equals(account.bareJid, ignoreCase = true) }
        // A saved line keeps its stored sign-in: the new one is only tried, and saved once it worked (JmpClient.signIn).
        val line = vault(ctx).addLine(account, number, label, replaceExisting, keepSaved = true)
        // An existing owner line never becomes joined. Only a line new to this phone records where it came from.
        if (!existed && joined) vault(ctx).setJoined(line.id, true)   // joined from a share code: only the owner's phone can stop sharing
        if (!existed) vault(ctx).setOriginIfUnknown(line.id, if (joined) JmpMultiVault.ORIGIN_JOINED else JmpMultiVault.ORIGIN_CREATED)
        linesVersion.value = linesVersion.value + 1
        // 2.2.32: a brand-new account from in-app sign-up has no phone number until one is claimed: mark it pending ("P").
        if (pendingSignup && JmpLinePhone.validNumber(line.number) == null && vault(ctx).phoneMarks()[line.id] != JmpMultiVault.MARK_ACTIVE) {
            vault(ctx).setPhoneMark(line.id, JmpMultiVault.MARK_PENDING)
            phoneStateVersion.value = phoneStateVersion.value + 1
        }
        val c = selectLine(ctx, line.id)
        c.signIn(account)
        c.start(lastNet)
        return line
    }

    /** True if Stop sharing on [lineId] needs the extra warning: the line was joined from a code, or its origin is unknown (added before 2.2.40). */
    fun stopSharingNeedsOriginWarning(ctx: Context, lineId: String): Boolean = vault(ctx).originNotCreated(lineId)

    enum class ReplaceResult { REPLACED, SAME, REFUSED, NOT_CHECKED }

    /**
     * Replace the saved sign-in of a line already on this phone with the sign-in from a share code. The saved sign-in stays until the
     * code's sign-in worked. If the server refuses it, or it cannot be checked (offline, timeout), the saved one stays.
     * The line keeps its origin: an owner line never becomes joined. Blocking: call off the main thread.
     */
    fun replaceFromCode(ctx: Context, invite: SharedLineInvite, waitMs: Long = 30_000L): ReplaceResult {
        val line = vault(ctx).lines().firstOrNull { it.account.bareJid.equals(invite.bareJid, ignoreCase = true) } ?: return ReplaceResult.REFUSED
        val c = selectLine(ctx, line.id)
        val want = invite.toAccount()
        val saved = vault(ctx).vaultFor(line.id).account()
        // Same password as the saved sign-in. A candidate left from an earlier code is NOT cleared here: the saved sign-in is not
        // known to work at this point, and that candidate may be the only live password (the owner may have changed it since).
        if (saved != null && saved.password == want.password) { c.start(lastNet); return ReplaceResult.SAME }
        c.signIn(want)
        val end = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < end) {
            val st = c.status.value
            val cand = vault(ctx).vaultFor(line.id).candidate()
            if (st == JmpClient.Status.ONLINE && cand == null) {
                linesVersion.value = linesVersion.value + 1
                return if (vault(ctx).vaultFor(line.id).account()?.password == want.password) ReplaceResult.REPLACED else ReplaceResult.REFUSED
            }
            if (st == JmpClient.Status.BAD_LOGIN || st == JmpClient.Status.SIGNED_OUT || st == JmpClient.Status.LOCKED) {
                linesVersion.value = linesVersion.value + 1
                return ReplaceResult.REFUSED
            }
            Thread.sleep(100)
        }
        // Offline or no answer in time: nothing was refused, so the candidate stays and the next connect tries it again
        // (also after an app restart: it is saved on disk), until it works or the server refuses it.
        linesVersion.value = linesVersion.value + 1
        return ReplaceResult.NOT_CHECKED
    }

    /**
     * The last answer of [replaceFromCode], for the screen: the join callback answers yes or no only. Written and read on the
     * same IO thread, one replace at a time.
     */
    @Volatile var lastReplaceResult: ReplaceResult = ReplaceResult.REFUSED

    /** True if this phone joined [lineId] from a share code (it is not the owner's phone for that line). */
    fun isJoined(ctx: Context, lineId: String): Boolean = lineId in vault(ctx).joinedLines()

    /** True while a stop-sharing password change on [lineId] is not settled yet. */
    fun stopSharingPending(ctx: Context, lineId: String): Boolean = vault(ctx).vaultFor(lineId).passwordChange()?.unsettled == true

    /** The share code for [line]: built from the line's own vault, so it never carries a password older than the one that signs in. */
    fun shareCode(ctx: Context, line: JmpLine): String =
        JmpSharedLine.encode(line.copy(account = vault(ctx).currentAccount(line.id) ?: line.account))

    /**
     * Stop sharing [lineId]: changes the line's sign-in password on its server (XEP-0077), proves the new one by signing in, and
     * only then forgets the old one. Only on the phone that owns the line. Off the main thread. Never throws.
     */
    suspend fun stopSharing(ctx: Context, lineId: String): JmpClient.PasswordChangeResult {
        if (isJoined(ctx, lineId)) return JmpClient.PasswordChangeResult.UNCHANGED
        val r = runCatching { clientFor(ctx, lineId).changePassword(JmpCreds.password(java.security.SecureRandom())) }.getOrDefault(JmpClient.PasswordChangeResult.PENDING)
        linesVersion.value = linesVersion.value + 1
        return r
    }

    fun updateLineNumber(ctx: Context, lineId: String, number: String) {
        vault(ctx).updateNumber(lineId, number)
        linesVersion.value = linesVersion.value + 1
    }

    // ---- 2.2.32: does a line have a real phone number? ----

    /** Bumped whenever a line's phone-number state changes, so screens reload. */
    val phoneStateVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val discovering = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The line with its discovered number filled in (stored number wins). */
    fun lineWithNumber(ctx: Context, line: JmpLine): JmpLine {
        if (JmpLinePhone.validNumber(line.number) != null) return line
        val d = vault(ctx).discoveredNumbers()[line.id] ?: return line
        return line.copy(number = d)
    }

    fun linesWithNumbers(ctx: Context): List<JmpLine> = lines(ctx).map { lineWithNumber(ctx, it) }

    /** See [JmpLinePhone.hasPhoneNumber]. */
    fun hasPhoneNumber(ctx: Context, lineId: String): Boolean {
        val v = vault(ctx)
        val line = v.lines().firstOrNull { it.id == lineId } ?: return false
        val l = lineWithNumber(ctx, line)
        val mark = v.phoneMarks()[lineId]
        // Short-circuit when the stored number or JMP's "A" mark already proves a number, and prefer in-memory texts.
        if (JmpLinePhone.validNumber(l.number) != null || mark == JmpMultiVault.MARK_ACTIVE) return true
        val texts = clients[lineId]?.texts?.value ?: v.vaultFor(lineId).texts()
        return JmpLinePhone.hasPhoneNumber(l, mark, texts)
    }

    /** True if any saved line has a real phone number. */
    fun anyPhoneNumber(ctx: Context): Boolean = lines(ctx).any { hasPhoneNumber(ctx, it.id) }

    /** Saved lines that have a real phone number (the active lines shown on Phone Link). */
    fun activePhoneLines(ctx: Context): List<JmpLine> = linesWithNumbers(ctx).filter { hasPhoneNumber(ctx, it.id) }

    /** Signed-in lines confirmed to have no phone number (mark "P": new in-app sign-up, or JMP said so). */
    fun pendingLines(ctx: Context): List<JmpLine> = lines(ctx).filter { confirmedNoNumber(ctx, it.id) }

    /** See [JmpLinePhone.confirmedNoNumber]. */
    fun confirmedNoNumber(ctx: Context, lineId: String): Boolean {
        val v = vault(ctx)
        val line = v.lines().firstOrNull { it.id == lineId } ?: return false
        val l = lineWithNumber(ctx, line)
        val mark = v.phoneMarks()[lineId]
        if (mark != JmpMultiVault.MARK_PENDING || JmpLinePhone.validNumber(l.number) != null) return false
        val texts = clients[lineId]?.texts?.value ?: v.vaultFor(lineId).texts()
        return JmpLinePhone.confirmedNoNumber(l, mark, texts)
    }

    /**
     * 2.2.32 HOSS B2: setup "Sign out" removes only confirmed-numberless ("P") lines, and only after the user confirmed.
     * Unprobed or unknown lines (possibly paid legacy lines) are never removed here. Returns how many lines were removed.
     */
    fun signOutPendingLines(ctx: Context, confirmed: Boolean): Int {
        val v = vault(ctx)
        val pend = JmpLinePhone.linesRemovableBySetupSignOut(linesWithNumbers(ctx), v.phoneMarks(), confirmed) { v.vaultFor(it).texts() }
        pend.forEach { removeLine(ctx, it.id) }
        return pend.size
    }

    /** Background probe of one line after it connects, if its number isn't stored yet. */
    private suspend fun probeLineOnConnect(ctx: Context, lineId: String) {
        val line = vault(ctx).lines().firstOrNull { it.id == lineId } ?: return
        if (JmpLinePhone.validNumber(lineWithNumber(ctx, line).number) != null) return
        probeLine(ctx, lineId)
    }

    /** Asks JMP about one line and saves the answer. Returns true if the saved state changed. */
    private suspend fun probeLine(ctx: Context, lineId: String): Boolean {
        if (!discovering.add(lineId)) return false
        try {
            val c = clientFor(ctx, lineId)
            val before = vault(ctx).phoneMarks()[lineId]
            return when (val f = JmpLinePhone.discover(c)) {
                is JmpLinePhone.Found.Number -> { vault(ctx).saveDiscoveredNumber(lineId, f.e164); vault(ctx).setPhoneMark(lineId, JmpMultiVault.MARK_ACTIVE); true }
                JmpLinePhone.Found.HasNumber -> { if (before != JmpMultiVault.MARK_ACTIVE) { vault(ctx).setPhoneMark(lineId, JmpMultiVault.MARK_ACTIVE); true } else false }
                // A line already confirmed to have a number is never downgraded by a later "register" answer.
                JmpLinePhone.Found.NoNumber -> { if (before != JmpMultiVault.MARK_PENDING && before != JmpMultiVault.MARK_ACTIVE) { vault(ctx).setPhoneMark(lineId, JmpMultiVault.MARK_PENDING); true } else false }
                JmpLinePhone.Found.Unknown -> false
            }
        } finally { discovering.remove(lineId) }
    }

    /**
     * Asks JMP about every saved line whose number isn't stored yet and saves the answer (encrypted).
     * Lines already confirmed by JMP as having a number are skipped. Runs off the main thread; never throws.
     */
    suspend fun refreshPhoneNumbers(ctx: Context) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        var changed = false
        for (line in lines(ctx)) {
            if (JmpLinePhone.validNumber(lineWithNumber(ctx, line).number) != null) continue
            if (probeLine(ctx, line.id)) changed = true
        }
        if (changed) phoneStateVersion.value = phoneStateVersion.value + 1
    }

    fun removeLine(ctx: Context, lineId: String) {
        val stagingDir = File(File(ctx.applicationContext.noBackupFilesDir, "jmp"), "extra-line-signup")
        if (stagingDir.exists()) {
            val staging = extraSignupVault(ctx)
            val removed = vault(ctx).lines().firstOrNull { it.id == lineId }
            val staged = staging.account()
            if (removed != null && staged != null && removed.account.bareJid.equals(staged.bareJid, ignoreCase = true)) staging.clear()
        }
        // Mic fix: end this line's live call first. A connected call ignores the stream loss that signOut() causes, so
        // without this its WebView and microphone could stay on with no way to end it (the client is gone).
        clients[lineId]?.let { c ->
            if (c.calls.call.value?.live == true) runCatching { c.calls.hangUp() }
            runCatching { onLineRemoved?.invoke(ctx.applicationContext, lineId) }
        }
        clients.remove(lineId)?.signOut()
        pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.PhoneLine(lineId))
        noteRingEnd(lineId)
        if (!isAnyCallRinging()) lastRing?.invoke(null, lineId)
        vault(ctx).removeLine(lineId)
        linesVersion.value = linesVersion.value + 1
        val next = vault(ctx).lines().firstOrNull()?.id ?: JmpMultiVault.PRIMARY_ID
        activeId = next
    }

    fun totalUnreadCount(ctx: Context): Int {
        val ls = lines(ctx)
        if (ls.isEmpty()) return clients[activeId]?.unreadCount ?: 0
        return ls.sumOf { clientFor(ctx, it.id).unreadCount }
    }

    /**
     * 2.2.38: live unread texts and unseen missed calls for every saved line (shared lines count like any other).
     * The home badge and the Calls / Texts tab badges all read this one flow, so they always agree.
     */
    fun lineCounts(ctx: Context): kotlinx.coroutines.flow.Flow<Map<String, LineCounts>> {
        val ids = lines(ctx).map { it.id }
        if (ids.isEmpty()) return kotlinx.coroutines.flow.flowOf(emptyMap())
        val perLine = ids.map { id ->
            val c = clientFor(ctx, id)
            kotlinx.coroutines.flow.combine(c.texts, c.readMarks, c.callLog) { t, m, cl ->
                id to LineCounts(JmpUnread.count(t, m), JmpCallLog.missedUnread(cl, m))
            }
        }
        return kotlinx.coroutines.flow.combine(perLine) { arr -> arr.toMap() }
    }

    /** The background service stopped: a call still ringing can no longer be signalled, so end it (as missed). */
    fun endRingingCalls() {
        clients.values.forEach { c -> runCatching { if (c.calls.call.value?.state == pc.android.phonelink.jmp.call.JmpCall.State.INCOMING) c.calls.abandonIncoming() } }
    }

    /**
     * Set by the app: told when the My Number call screen starts (true) or stops (false) showing.
     * Arguments: showing, a call is ringing, the ringing number, the ringing line.
     */
    @Volatile var callScreenHook: ((Boolean, Boolean, String?, String) -> Unit)? = null

    fun noteCallScreen(ctx: Context, lineId: String, shown: Boolean) {
        val hook = callScreenHook ?: return
        runCatching {
            val ringingLine = ringingLineId
            val line = ringingLine ?: lineId
            val call = clients[line]?.calls?.call?.value
            val ringing = isAnyCallRinging()
            hook(shown, ringing, call?.number, line)
        }
    }

    fun isAnyCallRinging(): Boolean =
        ringingLineId != null || clients.values.any { it.calls.call.value?.state == pc.android.phonelink.jmp.call.JmpCall.State.INCOMING }

    /** 2.2.38: the Calls tab was viewed for ONE line: only that line's missed calls are seen. */
    fun markCallsViewed(ctx: Context, lineId: String) { if (lines(ctx).any { it.id == lineId }) clientFor(ctx, lineId).markCallsViewed() }

    private fun extraSignupVault(ctx: Context): JmpVault {
        val app = ctx.applicationContext
        return extraVault ?: JmpVault(File(File(app.noBackupFilesDir, "jmp"), "extra-line-signup"), jmpWrapperFactory(app)).also { extraVault = it }
    }

    /**
     * JMP requires a separate Jabber connection for an additional line; the parent's extra-line code links it to the same balance.
     * Created automatically and saved encrypted. The existing lines, their sign-ins and the selected line stay unchanged.
     * An unfinished extra line is reused on retry. Blocking: call off the main thread.
     */
    private val extraLineLock = Any()

    fun prepareExtraLine(ctx: Context, parentId: String): JmpLine? = synchronized(extraLineLock) {
        val app = ctx.applicationContext
        val v = vault(app)
        val parent = v.lines().firstOrNull { it.id == parentId } ?: return null
        val staging = extraSignupVault(app)
        fun attach(a: JmpAccount): JmpLine {
            val existing = v.lines().firstOrNull { it.account.bareJid.equals(a.bareJid, ignoreCase = true) }
            if (existing != null) {
                check(existing.id != parent.id && !hasPhoneNumber(app, existing.id)) { "Extra line must be separate" }
                return existing
            }
            check(v.lines().isNotEmpty()) { "Existing line missing" }
            val line = v.addLine(a, replaceExisting = false, keepSaved = true)
            v.setOriginIfUnknown(line.id, JmpMultiVault.ORIGIN_CREATED)
            v.setPhoneMark(line.id, JmpMultiVault.MARK_PENDING)
            linesVersion.value = linesVersion.value + 1
            phoneStateVersion.value = phoneStateVersion.value + 1
            return line
        }
        staging.account()?.let { a ->
            val existing = v.lines().firstOrNull { it.account.bareJid.equals(a.bareJid, ignoreCase = true) }
            if (existing != null && hasPhoneNumber(app, existing.id)) {
                staging.clear()
            } else {
                val line = attach(a)
                connectExtra(app, line.id, parentId)
                return line
            }
        }
        var created: JmpLine? = null
        val parentClient = clientFor(app, parentId)
        val creator = JmpSignup(
            extraLineRegistrarForTest ?: SmackJmpRegistrar(app), staging,
            signIn = { a ->
                staging.saveAccount(a)
                created = attach(a)
            },
            net = { parentClient.net },
        )
        creator.run()
        val line = created ?: return null
        connectExtra(app, line.id, parentId)
        return line
    }

    private fun connectExtra(ctx: Context, lineId: String, parentId: String) {
        val c = clientFor(ctx, lineId)
        wireClient(c, lineId)
        c.start(clientFor(ctx, parentId).net)
    }

    /** The additional line finished or was removed: the next additional line needs its own connection. */
    fun finishExtraLine(ctx: Context, lineId: String): Unit = synchronized(extraLineLock) {
        val staging = extraSignupVault(ctx.applicationContext)
        val a = staging.account()
        val line = vault(ctx).lines().firstOrNull { it.id == lineId }
        if (a != null && (line == null || line.account.bareJid.equals(a.bareJid, ignoreCase = true))) staging.clear()
    }

    /** In-app sign-up: makes one Jabber account on a user tap, saves it in the active or new line vault and signs in. */
    fun signup(ctx: Context): JmpSignup = signup ?: synchronized(this) {
        signup ?: run {
            val app = ctx.applicationContext
            val c = get(app)
            val v = vault(app).vaultFor(activeLineId(app))
            JmpSignup(SmackJmpRegistrar(app), v, signIn = { a -> addLine(app, a, pendingSignup = true) }, net = { c.net }).also { signup = it }
        }
    }

    private fun wireClient(c: JmpClient, lineId: String) {
        val notify = lastNotify
        val ring = lastRing
        fun note(thread: String, body: String, missed: Boolean): pc.android.phonelinkentry.PhoneLineNote? {
            val ctx = appCtx ?: return null
            val all = runCatching { linesWithNumbers(ctx) }.getOrDefault(emptyList())
            val line = all.firstOrNull { it.id == lineId }
            val label = line?.let { if (it.number.isNotBlank()) JmpAddress.pretty(it.number) else it.label } ?: ""
            return pc.android.phonelinkentry.PhoneLineNote(lineId, label, all.size > 1, thread,
                if (thread == JmpAddress.SERVICE_THREAD) "JMP" else JmpAddress.pretty(thread), body, missed)
        }
        if (notify != null) {
            c.notifier = JmpNotifier { thread, body -> note(thread, body, false)?.let(notify) }
        }
        lastRead?.let { read -> c.onThreadRead = { thread -> read(lineId, thread) } }
        if (ring != null) {
            c.calls.listener = pc.android.phonelink.jmp.call.JmpCallListener { call, prev ->
                if (call != null && ringEvent(call, prev) == RingEvent.START) {
                    noteRingStart(lineId)   // 2.2.38: remembered for the call screen; the selected sending line is not touched
                    // 2.2.31 (PC-181): brief partial wake lock so Doze cannot suspend CPU before ring/full-screen alert starts.
                    runCatching {
                        appCtx?.getSystemService(PowerManager::class.java)
                            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "keyline:jmp-ring")
                            ?.acquire(pc.android.phonelink.PhoneLinkRingPolicy.WAKE_LOCK_RING_MS)
                    }
                    ring(call.number, lineId)
                } else if (ringEvent(call, prev) == RingEvent.END) {
                    noteRingEnd(lineId)
                    ring(null, lineId)
                    if (call?.state == JmpCall.State.ENDED && call.error == JmpCallLog.MISSED_ERROR) notify?.let { n -> note(call.number, "Missed call", true)?.let(n) }
                }
            }
        }
        c.externalKeepAlive = true
    }

    /**
     * Service started: connect all saved lines (if unlocked) with KeyLine's proxy and SMP keepalive, watch the network.
     */
    fun onServiceStart(ctx: Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (pc.android.phonelinkentry.PhoneLineNote) -> Unit, ring: (String?, String) -> Unit = { _, _ -> },
                       read: (String, String) -> Unit = { _, _ -> }) {
        appCtx = ctx.applicationContext
        lastNotify = notify
        lastRing = ring
        lastRead = read
        lastNet = JmpNet(socks?.first, socks?.second ?: 0, smpKeepIdleSec)
        val app = ctx.applicationContext
        scope.launch {
            runCatching { warmUp(app) }
            val ls = runCatching { lines(app) }.getOrDefault(emptyList())
            if (ls.isEmpty()) {
                runCatching {
                    val c = get(app)
                    wireClient(c, activeLineId(app))
                    c.start(lastNet)
                }
            } else {
                ls.forEach { line ->
                    runCatching {
                        val c = clientFor(app, line.id)
                        wireClient(c, line.id)
                        c.start(lastNet)
                    }
                }
            }
            startAlarm(app)
        }
        if (netCallback == null) runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { clients.values.forEach { it.onNetworkAvailable(network.networkHandle) } }
                override fun onLost(network: Network) { clients.values.forEach { it.onNetworkLost(network.networkHandle) } }
            }
            cm.registerDefaultNetworkCallback(cb); netCallback = cb
        }
    }

    fun onServiceStop(ctx: Context) {
        clients.values.forEach { it.stop() }
        // SimplexService.onDestroy runs on the main thread. Waiting here for the encrypted-write queue (up to 10 s per store)
        // froze the screen for seconds. The writes stay queued and finish on their own thread; only the wait moves off main.
        val app = ctx.applicationContext
        scope.launch { runCatching { flushPendingWrites(app) } }
        netCallback?.let { cb -> runCatching { ctx.applicationContext.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        netCallback = null
        stopAlarm(ctx.applicationContext)
    }

    fun onForeground(fg: Boolean) {
        inForeground = fg
        clients.values.forEach { it.setForeground(fg) }
        if (!fg) scope.launch { flushPendingWrites() }
    }

    /** SMP traffic arrived (radio already up): ping active JMP lines early if half the interval has passed. */
    fun onRadioWake() {
        if (clients.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRadioWakeMs < 60_000L) return
        lastRadioWakeMs = now
        scope.launch { clients.values.forEach { c -> runCatching { c.keepAliveTick(early = true) } } }
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, ALARM_REQ, Intent(ACTION_PING).setPackage(ctx.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule(ctx: Context) {
        if (clients.isEmpty()) return
        val every = JmpKeepAlive.pingSec(lastNet.smpKeepIdleSec)
        runCatching {
            ctx.getSystemService(AlarmManager::class.java)
                .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + every * 1000L, pending(ctx))
        }
    }

    private fun startAlarm(app: Context) {
        if (alarmReceiver == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val done = goAsync()
                    val wl = runCatching { app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "keyline:jmp-keepalive").apply { acquire(30_000L) } }.getOrNull()
                    scope.launch {
                        try { clients.values.forEach { c -> runCatching { c.keepAliveTick() } } }
                        finally { schedule(app); runCatching { if (wl?.isHeld == true) wl.release() }; done.finish() }
                    }
                }
            }
            val f = IntentFilter(ACTION_PING)
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(r, f)
                alarmReceiver = r
            }
        }
        schedule(app)
    }

    private fun stopAlarm(app: Context) {
        runCatching { app.getSystemService(AlarmManager::class.java).cancel(pending(app)) }
        alarmReceiver?.let { r -> runCatching { app.unregisterReceiver(r) } }
        alarmReceiver = null
    }
}

/** 2.2.38: unread texts and unseen missed calls on one line. */
data class LineCounts(val texts: Int, val missed: Int) { val total get() = texts + missed }

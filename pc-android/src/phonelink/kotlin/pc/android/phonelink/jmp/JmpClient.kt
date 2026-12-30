package pc.android.phonelink.jmp

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pc.android.phonelink.jmp.call.JmpCall
import pc.identity.SeedWrapper
import java.io.File
import java.util.Base64

/** The XMPP stream (Smack in the app, a fake in tests). Blocking calls; the client runs them off the main thread. */
interface JmpTransport {
    interface Listener {
        /** Signed in. [resumed] = XEP-0198 resumed the old session (the server kept unacked stanzas, nothing to resend). */
        fun onConnected(resumed: Boolean)
        fun onDisconnected(error: Throwable?)
        fun onMessage(fromJid: String, body: String, stanzaId: String?)
        /** The server acked a stanza we sent (XEP-0198), or the stream has no SM and it was written. */
        fun onAcked(stanzaId: String)
        /** A message we sent came back as an error. */
        fun onSendError(stanzaId: String, condition: String?)
        /** 2.2.32: same, with the sender, so an error without a matching id can still be tied to its text. */
        fun onSendErrorFrom(stanzaId: String?, condition: String?, fromJid: String?, text: String? = null) { if (!stanzaId.isNullOrEmpty()) onSendError(stanzaId, condition) }
        /** A Jingle Message Initiation element (XEP-0353) in a message from [fromJid] (calls). */
        fun onJmi(fromJid: String, childXml: String) {}
        /** A Jingle IQ set (XEP-0166). False: unknown session, answered item-not-found. */
        fun onJingle(fromJid: String, childXml: String): Boolean = false
        /** 2.2.38: a carbons element (XEP-0280) with the outer stanza's sender; the client checks it is really from us. */
        fun onCarbon(outerFrom: String?, carbonXml: String, outerDelayed: Boolean = false) {}
        /** 2.2.41: incoming message that may carry OOB/SIMS media, voicemail subject, or group addressing. */
        fun onMediaMessage(
            fromJid: String, body: String?, oobUrl: String?, oobDesc: String?, subject: String?, stanzaId: String?,
            mimeHint: String? = null, sizeHint: Long = 0L, nameHint: String? = null,
            isGroup: Boolean = false, groupAddresses: List<String> = emptyList(),
        ) { if (body != null && !isGroup) onMessage(fromJid, body, stanzaId) }
        /** 2.2.41: XEP-0184 delivery receipt (<received xmlns='urn:xmpp:receipts' id='...'/>). */
        fun onDeliveryReceipt(fromJid: String, receiptId: String) {}
    }
    var listener: Listener?
    /** Connects and signs in (resuming if possible). Throws [JmpAuthException] for a wrong JID or password. */
    fun connect(account: JmpAccount, net: JmpNet)
    fun disconnect()
    /** Close a dead stream, keeping it when the session can be resumed. */
    fun dropDeadKeepingResume() { disconnect() }
    val connected: Boolean
    /** Sends a chat message with stanza id [id] (acks and errors come back with it). */
    fun send(toJid: String, body: String, id: String)
    /** 2.2.41: sends a chat message carrying XEP-0066 OOB media + XEP-0184 receipt request. */
    fun sendMedia(toJid: String, body: String, oobUrl: String, id: String) = send(toJid, body, id)
    /** One IQ round trip; [childXml] is the IQ child, the result is the response child ("" for an empty result). */
    fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long = 30_000): String
    /** XEP-0352: active while KeyLine is on screen, inactive in the background (if the server supports it). */
    fun setActive(active: Boolean)
    /** XEP-0199 ping to the server; false if it failed. */
    fun ping(): Boolean
    /** Our full JID while signed in. */
    val ownJid: String? get() = null
    /** Sends a message whose only payload is [childXml] (a JMI element), with a store hint. */
    fun sendElement(toJid: String, childXml: String, id: String): Unit = throw UnsupportedOperationException("raw stanzas")
}

class JmpAuthException(msg: String) : Exception(msg)
class JmpIqException(val condition: String, msg: String) : Exception(msg)

/** A text or media message in a thread. [thread] is the other side's E.164 number, [JmpAddress.SERVICE_THREAD], or a group key. */
data class JmpText(
    val id: String, val thread: String, val out: Boolean, val body: String, val atMs: Long, val state: State,
    val media: JmpMedia? = null, val groupSender: String? = null,
) {
    enum class State { SENDING, SENT, DELIVERED, FAILED, RECEIVED }
}

/** One text, identified the same way the app stores it: id, thread and direction. */
data class TextDeleteKey(val id: String, val thread: String, val out: Boolean)

/** Conversation contents at the moment delete was requested. */
data class ThreadDeleteSnapshot(val thread: String, val keys: List<TextDeleteKey>, val cutoffMs: Long)

/** Encrypted local files in noBackupFilesDir: one for the sign-in, one for texts. Wrapped with the Keystore key like the unlock code. */
class JmpVault(
    private val dir: File,
    private val wrapper: SeedWrapper,
    asyncWrites: Boolean = false,
    executor: java.util.concurrent.ExecutorService? = null,
) {
    internal val mediaDir: File get() = File(dir, "jmp-media")
    private val store = VaultFileStore(dir, wrapper, asyncWrites, executor)
    private fun write(name: String, data: ByteArray) = store.writeSync(name, data)
    private fun writeAsync(name: String, data: ByteArray) { store.writeAsync(name, data, guardUnreadable = true) }
    private fun read(name: String): ByteArray? = store.read(name)
    fun flush(timeoutMs: Long = 10_000L) = store.flush(timeoutMs)
    fun warmUp() { account(); texts(); readMarks(); calls(); failReasons() }
    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

    fun saveAccount(a: JmpAccount) = write(ACCOUNT, ("JA1|" + b64(a.jid) + "|" + b64(a.password)).toByteArray(Charsets.US_ASCII))
    fun account(): JmpAccount? {
        val p = read(ACCOUNT)?.toString(Charsets.US_ASCII)?.split('|') ?: return null
        if (p.size != 3 || p[0] != "JA1") return null
        return runCatching { JmpAccount(un64(p[1]), un64(p[2])) }.getOrNull()
    }
    fun saveTexts(list: List<JmpText>) = writeAsync(TEXTS, list.joinToString("\n") { t ->
        if (t.media == null && t.groupSender == null) {
            listOf("T1", b64(t.id), b64(t.thread), if (t.out) "o" else "i", b64(t.body), t.atMs.toString(), t.state.name).joinToString("|")
        } else {
            val mStr = t.media?.let { JmpMediaCodec.encode(it) } ?: ""
            val gStr = t.groupSender ?: ""
            listOf("T2", b64(t.id), b64(t.thread), if (t.out) "o" else "i", b64(t.body), t.atMs.toString(), t.state.name, b64(mStr), b64(gStr)).joinToString("|")
        }
    }.toByteArray(Charsets.US_ASCII))
    /** 2.2.47: local delete marks. Ids and times only. Does not touch the number, contacts or keys. */
    fun saveHidden(marks: List<String>) = writeAsync("jmp-hidden.v1", marks.joinToString("\n").toByteArray(Charsets.US_ASCII))
    fun hidden(): List<String> = read("jmp-hidden.v1")?.toString(Charsets.US_ASCII)?.lineSequence()?.filter { it.isNotBlank() }?.toList() ?: emptyList()

    fun texts(): List<JmpText> = read(TEXTS)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
        val p = l.split('|')
        when {
            p.size == 7 && p[0] == "T1" -> runCatching {
                JmpText(un64(p[1]), un64(p[2]), p[3] == "o", un64(p[4]), p[5].toLong(), JmpText.State.valueOf(p[6]))
            }.getOrNull()
            p.size == 9 && p[0] == "T2" -> runCatching {
                val mRaw = un64(p[7]); val gRaw = un64(p[8]).takeIf { it.isNotEmpty() }
                JmpText(un64(p[1]), un64(p[2]), p[3] == "o", un64(p[4]), p[5].toLong(), JmpText.State.valueOf(p[6]), JmpMediaCodec.decode(mRaw), gRaw)
            }.getOrNull()
            else -> null
        }
    }?.toList() ?: emptyList()
    /** A sign-in KeyLine just made (in-app sign-up) whose registration answer hasn't come back yet. Same encryption. */
    fun savePending(a: JmpAccount) = write(PENDING, ("JA1|" + b64(a.jid) + "|" + b64(a.password)).toByteArray(Charsets.US_ASCII))
    fun pending(): JmpAccount? {
        val p = read(PENDING)?.toString(Charsets.US_ASCII)?.split('|') ?: return null
        if (p.size != 3 || p[0] != "JA1") return null
        return runCatching { JmpAccount(un64(p[1]), un64(p[2])) }.getOrNull()
    }
    fun clearPending() { store.deleteSync(PENDING) }
    /**
     * Stop sharing: the line's sign-in password is being changed. The passwords the server may hold are kept here, encrypted, until a
     * later sign-in proves which one is live, and then a while longer (a server can apply a change late):
     * [new] is the latest requested password, [earlier] older requests (newest first) that may still apply, [old] the one that worked
     * when the change was asked for. [unsettled] = no sign-in has worked since the change was sent. Saved BEFORE the change is sent,
     * so a lost answer, a closed app or an error reply can never lock the owner out. A password in here is only ever tried after the
     * saved sign-in is refused.
     */
    class PasswordChange(
        val old: String, val new: String,
        val unsettled: Boolean = true,
        val atMs: Long = System.currentTimeMillis(),
        val earlier: List<String> = emptyList(),
    ) {
        /** Requested passwords that may be live, newest first. */
        val pending: List<String> get() = (listOf(new) + earlier).filter { it != old }.distinct()
        /** Everything the server may hold, newest first, [old] last. */
        val candidates: List<String> get() = pending + old
    }
    fun savePasswordChange(c: PasswordChange) = write(PWCHANGE, (listOf("PC2", if (c.unsettled) "1" else "0", c.atMs.toString(), b64(c.old), b64(c.new)) + c.earlier.map { b64(it) }).joinToString("|").toByteArray(Charsets.US_ASCII))
    fun passwordChange(): PasswordChange? {
        val p = read(PWCHANGE)?.toString(Charsets.US_ASCII)?.split('|') ?: return null
        return runCatching {
            when {
                p.size >= 5 && p[0] == "PC2" -> PasswordChange(un64(p[3]), un64(p[4]), p[1] == "1", p[2].toLong(), p.drop(5).map { un64(it) })
                p.size == 3 && p[0] == "PC1" -> PasswordChange(un64(p[1]), un64(p[2]))   // the first 2.2.40 test builds
                else -> null
            }
        }.getOrNull()
    }
    fun clearPasswordChange() { store.deleteSync(PWCHANGE) }
    /**
     * A sign-in typed or taken from a code for a line that already has a saved sign-in. It waits here, encrypted, until a sign-in
     * proves it. The saved sign-in is replaced only by a password that worked, so a wrong, dead or unchecked one never destroys it.
     */
    fun saveCandidate(a: JmpAccount) = write(CANDIDATE, ("JA1|" + b64(a.jid) + "|" + b64(a.password)).toByteArray(Charsets.US_ASCII))
    fun candidate(): JmpAccount? {
        val p = read(CANDIDATE)?.toString(Charsets.US_ASCII)?.split('|') ?: return null
        if (p.size != 3 || p[0] != "JA1") return null
        return runCatching { JmpAccount(un64(p[1]), un64(p[2])) }.getOrNull()
    }
    fun clearCandidate() { store.deleteSync(CANDIDATE) }
    /** 2.2.18: when each thread was last read (for the My Number tab badge). Same encryption. null = never saved. */
    fun saveReadMarks(marks: Map<String, Long>) = writeAsync(READ, marks.entries.joinToString("\n") { (k, v) -> "R1|" + b64(k) + "|" + v }.toByteArray(Charsets.US_ASCII))
    fun readMarks(): Map<String, Long>? = read(READ)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
        val p = l.split('|'); if (p.size != 3 || p[0] != "R1") return@mapNotNull null
        runCatching { un64(p[1]) to p[2].toLong() }.getOrNull()
    }?.toMap()
    /** 2.2.38: this line's call history (answered, placed, missed). Same encryption; one file, added alongside the old ones. */
    fun saveCalls(list: List<JmpCallEntry>) = writeAsync(CALLS, list.joinToString("\n") { c ->
        listOf("C1", b64(c.id), b64(c.thread), c.dir.name, c.atMs.toString(), c.durationSec.toString()).joinToString("|")
    }.toByteArray(Charsets.US_ASCII))
    fun calls(): List<JmpCallEntry> = read(CALLS)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
        val p = l.split('|'); if (p.size != 6 || p[0] != "C1") return@mapNotNull null
        runCatching { JmpCallEntry(un64(p[1]), un64(p[2]), JmpCallEntry.Dir.valueOf(p[3]), p[4].toLong(), p[5].toInt()) }.getOrNull()
    }?.toList() ?: emptyList()
    /** 2.2.38: why JMP refused a text (text id, kind, JMP's words). A separate file, so the saved texts keep their old format. */
    fun saveFailReasons(m: Map<String, JmpSendFail.Reason>) = writeAsync(FAIL, m.entries.joinToString("\n") { (k, v) -> "X1|" + b64(k) + "|" + v.kind.name + "|" + b64(v.jmpText ?: "") }.toByteArray(Charsets.US_ASCII))
    fun failReasons(): Map<String, JmpSendFail.Reason> = read(FAIL)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
        val p = l.split('|'); if (p.size != 4 || p[0] != "X1") return@mapNotNull null
        runCatching { un64(p[1]) to JmpSendFail.Reason(JmpSendFail.Kind.valueOf(p[2]), un64(p[3]).ifEmpty { null }) }.getOrNull()
    }?.toMap() ?: emptyMap()
    /** Sign out: removes the sign-in and the texts from this phone. */
    fun clear() { listOf(ACCOUNT, TEXTS, PENDING, READ, CALLS, FAIL, PWCHANGE, CANDIDATE).forEach { store.deleteSync(it) } }
    companion object { const val CANDIDATE = "jmp-candidate.v1"; const val PWCHANGE = "jmp-pwchange.v1"; const val ACCOUNT = "jmp-account.v1"; const val TEXTS = "jmp-texts.v1"; const val PENDING = "jmp-pending.v1"; const val READ = "jmp-read.v1"; const val CALLS = "jmp-calls.v1"; const val FAIL = "jmp-fail.v1" }
}

fun interface JmpNotifier { fun onText(thread: String, body: String) }

/**
 * 2.2.18 unread count for the My Number tab badge. A received text is unread until its thread is opened.
 * [ALL] is a baseline: texts older than it count as read (set on first run so an update shows no old texts as new).
 */
object JmpUnread {
    const val ALL = "*"
    fun count(texts: List<JmpText>, marks: Map<String, Long>): Int {
        val base = marks[ALL] ?: 0L
        return texts.count { t -> !t.out && t.state == JmpText.State.RECEIVED && t.atMs > maxOf(base, marks[t.thread] ?: 0L) }
    }
}

/**
 * The JMP connection inside KeyLine's background service. One per process. Only runs while Phone Link is unlocked
 * ([licensed]) and an account is saved. Reconnects with [JmpBackoff]; a wrong password stops it ([Status.BAD_LOGIN]).
 * Texts not yet acked stay SENDING and go again after a fresh (not resumed) sign-in.
 */
class JmpClient(
    private val transport: JmpTransport,
    private val vault: JmpVault,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val licensed: () -> Boolean,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    /** The longest a new sign-in waits for the old stream's close (the real close can take about 5 s against a silent server). */
    private val disconnectWaitMs: Long = 3_000L,
) : JmpTransport.Listener {
    enum class Status { SIGNED_OUT, LOCKED, CONNECTING, ONLINE, OFFLINE, BAD_LOGIN }

    private val _status = MutableStateFlow(Status.SIGNED_OUT)
    val status: StateFlow<Status> = _status
    /** Restore counter seen when texts, calls and deletion marks were last read from the vault. */
    @Volatile private var loadedEpoch: Long = VaultFileStore.restoreEpochNow()
    private var hiddenMarks: List<String> = vault.hidden()
    private val _texts = MutableStateFlow(vault.texts().filterNot { hiddenText(it) })
    val texts: StateFlow<List<JmpText>> = _texts
    @Volatile var notifier: JmpNotifier? = null
    /** 2.2.41: HTTPS media uploader/downloader (uses Tor SOCKS5 when net.viaTor is true). Overridable in tests. */
    @Volatile var mediaHttp: JmpMediaHttp = JmpMediaHttp()
    val mediaDir: File get() = vault.mediaDir
    @Volatile private var cachedUpload: Pair<String, JmpHttpUpload.UploadService?>? = null
    val uploadHost: String? get() = cachedUpload?.second?.jid?.lowercase()
    private val _downloadingMedia = MutableStateFlow<Set<String>>(emptySet())
    val downloadingMedia: StateFlow<Set<String>> = _downloadingMedia
    /**
     * 2.2.32: false when this line has no phone number yet. Then SMS is refused (send/retry/outbox return nothing or
     * mark the text FAILED) instead of leaving a text that looks sent. Set by JmpRuntime.
     */
    @Volatile var phoneNumberOk: () -> Boolean = { true }
    /** Thread on screen: no notification for it, and its texts count as read (My Number badge). */
    @Volatile var openThread: String? = null
        set(v) { field = v; if (v != null) markRead(v) }
    /**
     * 2.2.38: false while KeyLine is in the background or the screen is off / locked (set by [setForeground]). A thread
     * counts as on screen only while this is true, so a text that arrives behind the lock screen still alerts and stays unread.
     */
    @Volatile var onScreen: Boolean = true
    /** 2.2.38: called when [thread] is marked read, so its notification can be cleared. */
    @Volatile var onThreadRead: ((String) -> Unit)? = null
    @Volatile internal var notificationLineId: String? = null

    private fun clearPhoneNotification(event: (String) -> pc.android.KeylineNotificationClearing.Event): Boolean {
        val line = notificationLineId ?: return false
        return pc.android.KeylineNotificationClearing.clear(event(line))
    }

    private fun clearThreadNotification(thread: String) {
        val callback = onThreadRead
        if (callback != null) runCatching { callback(thread) }
        else clearPhoneNotification { pc.android.KeylineNotificationClearing.Event.PhoneThread(it, thread) }
    }

    private val _readMarks = MutableStateFlow(vault.readMarks() ?: mapOf(JmpUnread.ALL to clock()).also { m -> runCatching { vault.saveReadMarks(m) } })
    val readMarks: StateFlow<Map<String, Long>> = _readMarks
    /** Received texts not read yet (all threads). */
    val unreadCount: Int get() = JmpUnread.count(_texts.value, _readMarks.value)
    /** Marks [thread] read up to now. */
    fun markRead(thread: String) {
        // 2.2.38: one lock for every read-mark change, so a thread read and a Calls view can never overwrite each other's saved marks.
        synchronized(lock) {
            reloadIfRestoredLocked()
            val m = _readMarks.value + (thread to clock()); _readMarks.value = m
            runCatching { vault.saveReadMarks(m) }
        }
        clearThreadNotification(thread)
    }
    /**
     * Next release: a backup restore replaced the vault files while this client kept the texts and calls it read before.
     * Re-read them, so My Number shows the restored history and a later save never writes the old list over it.
     * Call under [lock].
     */
    private fun reloadIfRestoredLocked() {
        val e = VaultFileStore.restoreEpochNow()
        if (e == loadedEpoch) return
        hiddenMarks = vault.hidden()
        _texts.value = vault.texts().filterNot { hiddenText(it) }
        _callLog.value = vault.calls().filterNot { hiddenCall(it.id) }
        vault.readMarks()?.let { _readMarks.value = it }
        _failReasons.value = vault.failReasons()
        loadedEpoch = e
    }

    /** Next release: called after a backup restore (or its rollback) replaced the vault files. */
    fun reloadAfterRestore() = synchronized(lock) { reloadIfRestoredLocked() }

    /** 2.2.38: call history (newest last) and the missed calls not yet seen on the Calls tab. */
    private val _callLog = MutableStateFlow(vault.calls().filterNot { hiddenCall(it.id) })
    val callLog: StateFlow<List<JmpCallEntry>> = _callLog
    val missedUnread: Int get() = JmpCallLog.missedUnread(_callLog.value, _readMarks.value)
    /** The Calls tab was viewed: missed calls up to now are seen. Kept across restarts. */
    fun markCallsViewed() {
        synchronized(lock) {
            reloadIfRestoredLocked()
            val m = _readMarks.value + (JmpCallLog.CALLS_MARK to clock()); _readMarks.value = m
            runCatching { vault.saveReadMarks(m) }
        }
        clearPhoneNotification { pc.android.KeylineNotificationClearing.Event.PhoneCalls(it) }
    }
    private fun recordCall(call: JmpCall?, prev: JmpCall?) {
        val e = call?.let { JmpCallLog.entryFor(it, prev, clock()) } ?: return
        synchronized(lock) {
            reloadIfRestoredLocked()
            if (hiddenCall(e.id)) return
            val l = JmpCallLog.add(_callLog.value, e)
            if (l !== _callLog.value) { _callLog.value = l; runCatching { vault.saveCalls(l) } }
        }
    }
    @Volatile var net: JmpNet = JmpNet()
    @Volatile private var wanted = false
    @Volatile private var lastTrafficMs = 0L
    /** On the phone an AlarmManager alarm drives the keepalive ([keepAliveTick]); the coroutine pinger is for tests/desktop. */
    @Volatile var externalKeepAlive = false
    @Volatile private var iceCache: Triple<String, Long, List<pc.android.phonelink.jmp.call.IceServer>>? = null

    private val signaling = object : pc.android.phonelink.jmp.call.JmpCallSignaling {
        override val ownJid: String? get() = transport.ownJid
        override fun sendJmi(toJid: String, childXml: String) = transport.sendElement(toJid, childXml, newId())
        override fun sendJmi(toJid: String, childXml: String, id: String) = transport.sendElement(toJid, childXml, id)
        override fun jingle(toJid: String, childXml: String) { transport.iq(toJid, "set", childXml, 20_000) }
    }

    /** JMP calls (Jingle over this same stream). */
    val calls = pc.android.phonelink.jmp.call.JmpCallManager(signaling, scope, io,
        iceServers = { iceServers() },
        relayOnly = { net.viaTor && iceCache?.third?.any { s -> s.urls.any { it.startsWith("turn") } } == true },
        clock = clock, newId = newId, sleep = sleep)

    /** STUN/TURN from the user's own XMPP server (XEP-0215), cached up to 30 min per account; empty/failed lookups are not cached so TURN stays fresh. */
    private fun iceServers(): List<pc.android.phonelink.jmp.call.IceServer> {
        val acc = vault.account() ?: return emptyList()
        val now = clock()
        iceCache?.let { if (it.first == acc.domain && it.third.isNotEmpty() && now - it.second < ICE_CACHE_TTL_MS) return it.third }
        val list = runCatching { pc.android.phonelink.jmp.call.ExtDisco.parse(transport.iq(acc.domain, "get", pc.android.phonelink.jmp.call.ExtDisco.REQUEST, 10_000)) }.getOrDefault(emptyList())
        iceCache = if (list.isNotEmpty()) Triple(acc.domain, now, list) else null
        return list
    }
    private var loop: Job? = null
    private var pinger: Job? = null
    private val lock = Any()
    /** Serializes credential/sign-in vault writes without holding [lock] during encrypted disk I/O. Lock order: authWriteLock -> lock. */
    private val authWriteLock = Any()
    var attempts = 0; private set

    init { transport.listener = this; calls.recorder = pc.android.phonelink.jmp.call.JmpCallListener { c, p -> recordCall(c, p) }; if (vault.account() == null) _status.value = Status.SIGNED_OUT }

    val account: JmpAccount? get() = vault.account()

    /** Starts (or keeps) the connection if unlocked and signed in. Called by the service and when the screen opens. */
    fun start(net: JmpNet = this.net) {
        this.net = net
        if (!licensed()) { synchronized(lock) { _status.value = Status.LOCKED }; return }
        if (vault.account() == null) { synchronized(lock) { _status.value = Status.SIGNED_OUT }; return }
        // A stream that a pending stop() is still closing is not a live one: connect again (after that close).
        synchronized(lock) {
            wanted = true
            if (transport.connected && pendingDisconnect?.isActive != true) { _status.value = Status.ONLINE; return }
            if (loop?.isActive == true) return
            connectLoop()
        }
    }

    fun stop() {
        synchronized(lock) {
            loopGen++
            wanted = false; loop?.cancel(); loop = null; pinger?.cancel(); pinger = null; scheduleDisconnect()
            if (_status.value == Status.ONLINE || _status.value == Status.CONNECTING) _status.value = Status.OFFLINE
        }
    }
    /** The close of the stream a stop left behind. Read and written only under [lock]. */
    private var pendingDisconnect: kotlinx.coroutines.Job? = null
    /** Counts connects. A close that has not started yet when a newer connect begins is skipped, so a late close can never end the new stream. */
    private var connectGen = 0L
    /** Counts connect loops. A superseded loop that was blocked in transport.connect must never write status, wanted, attempts or vault. Read/written under [lock]. */
    private var loopGen = 0L
    /** Call under [lock]. Closes run in order, each waits a bounded time for the one before. */
    private fun scheduleDisconnect() {
        val before = pendingDisconnect
        val gen = connectGen
        pendingDisconnect = scope.launch(io) {
            if (before != null) withTimeoutOrNull(disconnectWaitMs) { before.join() }
            if (synchronized(lock) { connectGen == gen }) runCatching { transport.disconnect() }
        }
    }

    /**
     * Saves the sign-in (Keystore-encrypted) and connects. A line with no saved sign-in yet takes it at once. A line that already has
     * one keeps it: the new password waits as a candidate and becomes the saved sign-in only once a sign-in with it worked.
     */
    fun signIn(account: JmpAccount) {
        require(JmpAccount.isValidJid(account.jid) && account.password.isNotEmpty())
        val next = JmpAccount(account.jid.trim(), account.password)
        synchronized(authWriteLock) {
            stop()
            val saved = vault.account()
            if (saved == null || (saved.password == next.password && saved.bareJid.equals(next.bareJid, ignoreCase = true))) {
                vault.saveAccount(next); vault.clearCandidate()
            } else vault.saveCandidate(next)
            // stop() leaves BAD_LOGIN, SIGNED_OUT or LOCKED as they were. Clear that stale status now, so whoever waits for this
            // sign-in never mistakes the old result for the new one before the connect loop (on IO) sets CONNECTING.
            synchronized(lock) { _status.value = if (!licensed()) Status.LOCKED else Status.OFFLINE; attempts = 0 }
            start()
        }
    }

    fun signOut() { stop(); vault.clear(); _texts.value = emptyList(); _callLog.value = emptyList(); _readMarks.value = mapOf(JmpUnread.ALL to clock()); _status.value = Status.SIGNED_OUT
        clearPhoneNotification { pc.android.KeylineNotificationClearing.Event.PhoneLine(it) }
    }

    /** Phone network came back: try now instead of waiting out the backoff. */
    fun onNetworkAvailable() { onNetworkAvailable(null) }

    @Volatile private var lastNetworkHandle: Long? = null
    @Volatile private var networkCheckRunning = false
    /** Set when the current network was lost, so the same handle coming back is checked again. */
    @Volatile private var networkWasLost = false
    /** A network change arrived while a liveness check was running. Run one more check after it. */
    @Volatile private var networkCheckAgain = false

    /**
     * A default network became available. The same network reported again does not restart an attempt already running.
     * A different network checks a stream that still says connected, because that stream can be dead after the switch.
     */
    fun onNetworkAvailable(handle: Long?) {
        val returned = networkWasLost
        networkWasLost = false
        val same = handle != null && handle == lastNetworkHandle && !returned
        if (handle != null) lastNetworkHandle = handle
        if (transport.connected) {
            if (same) return
            checkLiveAfterNetworkChange()
            return
        }
        synchronized(lock) {
            if (!wanted) return
            if (same && loop?.isActive == true) return
            loop?.cancel(); attempts = 0; connectLoop()
        }
    }

    fun onNetworkLost(handle: Long?) {
        if (handle != null && lastNetworkHandle != null && handle != lastNetworkHandle) return
        networkWasLost = true
        if (transport.connected) checkLiveAfterNetworkChange()
    }

    private fun checkLiveAfterNetworkChange() {
        synchronized(lock) {
            if (!wanted) return
            if (networkCheckRunning) { networkCheckAgain = true; return }
            networkCheckRunning = true
        }
        scope.launch(io) {
            try {
                do {
                    networkCheckAgain = false
                    if (!wanted || !transport.connected) break
                    val alive = runCatching { transport.ping() }.getOrDefault(false)
                    if (!alive && wanted) {
                        JmpConnect.log("stream dead after network change")
                        runCatching { transport.dropDeadKeepingResume() }
                        onDisconnected(null)
                        break
                    }
                } while (networkCheckAgain)
            } finally {
                val again = networkCheckAgain
                networkCheckRunning = false
                if (again && wanted) checkLiveAfterNetworkChange()
            }
        }
    }

    /**
     * 2.2.33: make sure a reconnect is running, without interrupting one already in progress (unlike [onNetworkAvailable]).
     * A stale ONLINE (status ONLINE but the stream is gone) is cleared first. Used while Get a number waits for JMP.
     */
    fun ensureConnecting() {
        if (!licensed()) return
        if (_status.value == Status.ONLINE && !transport.connected) _status.value = Status.OFFLINE
        if (transport.connected) return
        start()
        synchronized(lock) { if (wanted && !transport.connected && loop?.isActive != true) { attempts = 0; connectLoop() } }
    }

    fun setForeground(fg: Boolean) {
        onScreen = fg
        // 2.2.38: back on screen with a thread open: it is read now (clears its notification too).
        if (fg) openThread?.let { markRead(it) }
        if (transport.connected) scope.launch(io) { runCatching { transport.setActive(fg) } }
    }

    private fun connectLoop() {
        val myGen = ++loopGen
        loop = scope.launch(io) {
            // Sign-in on a phone that was connected: the old stream is closed first, never after this one is up (that left ONLINE on a dead stream).
            val closing = synchronized(lock) { if (loopGen != myGen) return@launch; pendingDisconnect }
            if (closing != null) withTimeoutOrNull(disconnectWaitMs) { closing.join() }   // bounded: a hung close must never block the reconnect
            synchronized(lock) { if (loopGen != myGen || !wanted) return@launch; connectGen++ }
            while (isActive) {
                val acc = synchronized(lock) {
                    if (loopGen != myGen || !wanted) return@launch
                    val a = vault.account() ?: run { _status.value = Status.SIGNED_OUT; return@launch }
                    if (!licensed()) { _status.value = Status.LOCKED; return@launch }
                    _status.value = Status.CONNECTING
                    a
                }
                // The saved (or just typed) sign-in goes first. Only if the server refuses it, the passwords of a Stop sharing that is not
                // settled are tried: newest first, then the old one (a lost answer, a late change or a closed app can leave any of them).
                val pc = vault.passwordChange()
                val cand = vault.candidate()?.takeIf { it.bareJid.equals(acc.bareJid, ignoreCase = true) && it.password != acc.password }
                val tries = ((if (cand != null) listOf(cand) else emptyList()) + triesFor(acc, pc, pendingFirst)).distinctBy { it.password }
                try {
                    var refused = 0
                    var done = false
                    for (candTry in tries) {
                        if (synchronized(lock) { loopGen != myGen || !wanted }) return@launch
                        try {
                            transport.connect(candTry, net)
                            // Guard every post-connect write under [authWriteLock], never holding [lock] during encrypted disk I/O.
                            val finish = synchronized(authWriteLock) {
                                val connectedNow = synchronized(lock) {
                                    if (loopGen != myGen || !wanted) return@launch
                                    if (transport.connected) { pendingFirst = false; true } else false
                                }
                                if (!connectedNow) false
                                else {
                                    signedIn(acc, pc, cand, candTry)
                                    synchronized(lock) {
                                        if (loopGen != myGen || !wanted) return@launch
                                        // 2.2.39: the stream may have been signed in by an earlier attempt that finished while this loop was
                                        // starting, so no new "connected" callback comes. Say Connected only while the stream is really up.
                                        _status.value = Status.ONLINE
                                    }
                                    true
                                }
                            }
                            if (finish) return@launch
                            done = true   // 2.2.33: connect returned without a stream error but the stream is not signed in: retry, never sit idle.
                            break
                        } catch (e: JmpAuthException) {
                            if (synchronized(lock) { loopGen != myGen || !wanted }) return@launch
                            refused++
                        }
                    }
                    val exitLoop = synchronized(authWriteLock) {
                        val badLogin = synchronized(lock) {
                            if (loopGen != myGen || !wanted) return@launch
                            if (!done && refused == tries.size) true
                            else { _status.value = Status.OFFLINE; false }
                        }
                        if (!badLogin) false
                        else {
                            // Every password was refused, the candidate too: it is dropped, the saved sign-in stays as it was.
                            if (cand != null) vault.clearCandidate()
                            synchronized(lock) {
                                if (loopGen != myGen || !wanted) return@launch
                                _status.value = Status.BAD_LOGIN; wanted = false
                            }
                            true
                        }
                    }
                    if (exitLoop) return@launch
                }
                catch (e: Exception) {
                    val stale = synchronized(lock) {
                        if (loopGen != myGen || !wanted) true
                        else { _status.value = Status.OFFLINE; false }
                    }
                    if (stale) return@launch
                    JmpConnect.streamErrorCondition(e)?.let { JmpConnect.log("stream connect error condition=$it retry=1") }   // 2.2.33
                }
                val waitMs = synchronized(lock) {
                    if (loopGen != myGen || !wanted) return@launch
                    JmpBackoff.delayMs(attempts++)
                }
                sleep(waitMs)
            }
        }
    }

    // ------------------------------------------------------------------ stop sharing (change the line's password)

    enum class PasswordChangeResult {
        /** The new password works and is saved here; the old one is gone (old share codes and joined phones stop signing in). */
        DONE,
        /** The server did not change it (we signed in with the old one). Nothing is different. */
        UNCHANGED,
        /** This server refused the change. Nothing is different. */
        UNSUPPORTED,
        /** Not connected, so nothing was sent. */
        OFFLINE,
        /** Not settled yet. Both passwords stay saved and the next sign-in finishes it. */
        PENDING,
    }
    private val _pwResult = MutableStateFlow<PasswordChangeResult?>(null)
    /** Called with the new account (before it is saved here) once a sign-in with the new password worked: the list copy follows. */
    @Volatile var onPasswordCommit: ((JmpAccount) -> Unit)? = null
    /** True while a password change is not settled yet. */
    val passwordChangePending: Boolean get() = vault.passwordChange()?.unsettled == true

    /** Sign-in order. After an answer that said the change was applied, the new password goes first (no refused sign-in). */
    private fun triesFor(acc: JmpAccount, pc: JmpVault.PasswordChange?, newFirst: Boolean): List<JmpAccount> {
        if (pc == null) return listOf(acc)
        val pend = pc.pending.map { JmpAccount(acc.jid, it) }
        val order = if (newFirst) pend + acc + JmpAccount(acc.jid, pc.old) else listOf(acc) + pend + JmpAccount(acc.jid, pc.old)
        return order.distinctBy { it.password }
    }
    @Volatile private var pendingFirst = false

    /** A requested password is kept as a fallback this long after it was asked for, even once the old one works again. */
    private val fallbackKeepMs = 24L * 60 * 60 * 1000

    /**
     * A sign-in worked with [used]. Saves what is now known, never dropping a password that may still be live:
     * - a requested password is live: it is saved here first (the line's own vault is what the sign-in and the share code read), then in the
     *   line list (retried); older passwords are dropped, newer requests stay as fallbacks;
     * - the old one is live: nothing changed, the requests stay as fallbacks (a server can apply one late);
     * - a password typed by hand is live: it becomes the old one, the requests stay.
     * Fallbacks are dropped only 24 hours after the request, and only after a sign-in worked.
     */
    /**
     * A sign-in worked with [used] ([saved] was the saved sign-in, [cand] a waiting candidate). Only a password that worked is saved:
     * - [used] is the candidate: it becomes the saved sign-in, and the line list follows;
     * - the candidate was tried first and refused: it is dropped;
     * - [used] is not the saved sign-in (a fallback of a Stop sharing, or a password typed earlier): it is saved back, and the list follows.
     * Offline, a timeout or a killed app never gets here, so nothing unproven is ever written.
     */
    private fun signedIn(saved: JmpAccount, pc: JmpVault.PasswordChange?, cand: JmpAccount?, used: JmpAccount) {
        if (cand != null && used.password == cand.password) {
            vault.saveAccount(used); mirrorCommit(used); vault.clearCandidate()
        } else {
            if (cand != null) vault.clearCandidate()
            // With a Stop sharing record, settlePasswordChange below saves the password that worked.
            if (pc == null && (saved.password != used.password || !saved.bareJid.equals(used.bareJid, ignoreCase = true))) { vault.saveAccount(used); mirrorCommit(used) }
        }
        if (pc != null) settlePasswordChange(pc, used)
    }

    private fun settlePasswordChange(pc: JmpVault.PasswordChange, used: JmpAccount) {
        val cands = pc.candidates
        val i = cands.indexOf(used.password)
        val oldIdx = cands.size - 1
        val requestedIsLive = i in 0 until oldIdx
        if (requestedIsLive || vault.account()?.password != used.password) {
            // The password that worked is saved, also when it is a fallback and the saved sign-in is something else.
            vault.saveAccount(used)
            mirrorCommit(used)
        }
        val newer = if (requestedIsLive) cands.subList(0, i) else pc.pending
        val aged = clock() - pc.atMs >= fallbackKeepMs
        if (newer.isEmpty() || aged) vault.clearPasswordChange()
        else vault.savePasswordChange(JmpVault.PasswordChange(old = used.password, new = newer[0], unsettled = false, atMs = pc.atMs, earlier = newer.drop(1)))
        _pwResult.value = if (requestedIsLive) PasswordChangeResult.DONE else PasswordChangeResult.UNCHANGED
    }

    /** The line list copy of a committed password: up to three tries. A failure never blocks the sign-in; the runtime repairs the list from the vault. */
    private fun mirrorCommit(acc: JmpAccount) {
        val cb = onPasswordCommit ?: return
        repeat(3) { if (runCatching { cb(acc) }.isSuccess) return }
        JmpConnect.log("line list not updated after a password change; it is repaired from the line's vault")
    }

    private val changeLock = kotlinx.coroutines.sync.Mutex()
    private enum class Sent { APPLIED, REFUSED, UNKNOWN }

    /** XEP-0077 password change. To the account's own address first (Prosody and ejabberd both answer it), then to the server if the server says it is not a service there. */
    private fun sendChange(acc: JmpAccount, newPassword: String): Sent {
        val child = JmpIbr.submit(acc.jid.substringBefore('@'), newPassword)
        fun one(to: String): Pair<Sent, String?> = try { transport.iq(to, "set", child, 20_000); Sent.APPLIED to null }
            catch (e: JmpIqException) { (if (JmpIbr.refusedForSure(e.condition)) Sent.REFUSED else Sent.UNKNOWN) to e.condition }   // an error that is not a plain refusal can still have been applied
            catch (e: Exception) { Sent.UNKNOWN to null }                                                                          // answer lost: it may or may not have changed
        val own = JmpCarbons.bare(transport.ownJid ?: acc.bareJid)
        val first = one(own)
        if (first.first == Sent.REFUSED && JmpIbr.tryServerAddress(first.second.orEmpty())) return one(acc.domain).first
        return first.first
    }

    /**
     * Stop sharing: asks the server (XEP-0077) to change this line's password to [newPassword], then proves it by signing in again.
     * Order: (1) the old and new passwords are saved, (2) the change is sent, (3) a fresh sign-in tries the saved sign-in, then the new
     * password, then the old one, (4) once one works it is saved; a password that may still be live is kept as a fallback for 24 hours.
     * A second call while a change is unsettled only repeats the sign-in. One change at a time.
     */
    /** True from the moment a password change starts until that call finishes, including the sign-in that settles it. */
    private val passwordChangeBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    suspend fun changePassword(newPassword: String, waitMs: Long = 45_000L): PasswordChangeResult = withContext(io) {
        if (!licensed()) return@withContext PasswordChangeResult.OFFLINE
        val acc = vault.account() ?: return@withContext PasswordChangeResult.OFFLINE
        if (newPassword.isEmpty() || newPassword == acc.password || newPassword.length > 256) return@withContext PasswordChangeResult.UNCHANGED
        // A call that arrives while another change is still running must not send a second IQ,
        // even if the first change settles before this call gets the lock.
        val joined = !passwordChangeBusy.compareAndSet(false, true)
        try {
        val early: PasswordChangeResult? = changeLock.withLock {
            if (joined) {
                val cur = vault.passwordChange()
                if (cur == null || !cur.unsettled) {
                    return@withLock _pwResult.value ?: PasswordChangeResult.DONE
                }
                null
            } else {
            val cur = vault.passwordChange()
            if (cur == null || !cur.unsettled) {
                if (_status.value != Status.ONLINE || !transport.connected) return@withLock PasswordChangeResult.OFFLINE
                // 1: before anything is sent. Fallbacks of earlier requests stay.
                vault.savePasswordChange(JmpVault.PasswordChange(old = acc.password, new = newPassword, unsettled = true, atMs = clock(), earlier = cur?.pending.orEmpty()))
                _pwResult.value = null
                when (sendChange(acc, newPassword)) {
                    Sent.REFUSED -> {   // the server said no: nothing changed. The request stays as a quiet fallback, never deleted at once.
                        vault.passwordChange()?.let { vault.savePasswordChange(JmpVault.PasswordChange(it.old, it.new, false, it.atMs, it.earlier)) }
                        return@withLock PasswordChangeResult.UNSUPPORTED
                    }
                    Sent.APPLIED -> pendingFirst = true
                    Sent.UNKNOWN -> {}
                }
            } else _pwResult.value = null
            }
            null
        }
        if (early != null) return@withContext early
        // 3: drop the stream and sign in again.
        synchronized(lock) { loop?.cancel(); loop = null; pinger?.cancel(); pinger = null; scheduleDisconnect() }
        _status.value = Status.CONNECTING
        synchronized(lock) { wanted = true; attempts = 0; connectLoop() }
        withTimeoutOrNull(waitMs) { _pwResult.first { it != null } }
        _pwResult.value ?: PasswordChangeResult.PENDING
        } finally {
            if (!joined) passwordChangeBusy.set(false)
        }
    }

    override fun onConnected(resumed: Boolean) {
        synchronized(lock) { if (!wanted) return; attempts = 0; lastTrafficMs = clock(); _status.value = Status.ONLINE }
        if (!resumed) { carbonsOn = false; scope.launch(io) { runCatching { enableCarbons() } } }
        if (!resumed) flushOutbox()
        startPinger()
    }

    override fun onDisconnected(error: Throwable?) {
        // 2.2.33: record why the stream dropped (condition only, no account data).
        if (error != null) JmpConnect.streamErrorCondition(error)?.let { JmpConnect.log("stream closed condition=$it") }
        pinger?.cancel()
        calls.onStreamLost()
        synchronized(lock) {
            if (!wanted) return
            _status.value = Status.OFFLINE
            if (loop?.isActive != true) {
                val gen = ++loopGen
                val waitMs = JmpBackoff.delayMs(attempts++)
                loop = scope.launch(io) {
                    sleep(waitMs)
                    synchronized(lock) { if (loopGen == gen && wanted && !transport.connected) connectLoop() }
                }
            }
        }
    }

    private fun startPinger() {
        pinger?.cancel()
        if (externalKeepAlive) return
        val every = JmpKeepAlive.pingSec(net.smpKeepIdleSec)
        pinger = scope.launch(io) {
            while (isActive && transport.connected) {
                sleep(every * 1000L)
                if (JmpKeepAlive.due(lastTrafficMs, clock(), every) && transport.connected) {
                    if (transport.ping()) lastTrafficMs = clock() else { runCatching { transport.disconnect() }; onDisconnected(null); return@launch }
                }
            }
        }
    }

    override fun onMessage(fromJid: String, body: String, stanzaId: String?) {
        onMediaMessage(fromJid, body, null, null, null, stanzaId)
    }

    override fun onMediaMessage(
        fromJid: String, body: String?, oobUrl: String?, oobDesc: String?, subject: String?, stanzaId: String?,
        mimeHint: String?, sizeHint: Long, nameHint: String?, isGroup: Boolean, groupAddresses: List<String>,
    ) {
        val bareFrom = fromJid.substringBefore('/').lowercase()
        val domainFrom = bareFrom.substringAfter('@', "")
        val isGatewaySubdomain = domainFrom == JmpAddress.GATEWAY || domainFrom.endsWith("." + JmpAddress.GATEWAY)
        val groupThread: String? = when {
            isGroup && groupAddresses.size >= 2 && isGatewaySubdomain -> JmpGroupThread.forParticipants(groupAddresses)
            isGroup && isGatewaySubdomain -> JmpGroupThread.forRoom(fromJid)
            else -> null
        }
        val thread = groupThread ?: JmpAddress.threadFor(fromJid) ?: return   // KeyLine is not a general XMPP client: only JMP
        val groupSender: String? = if (groupThread != null) {
            val res = fromJid.substringAfter('/', "").takeIf { it.isNotEmpty() }
            val senderNum = JmpAddress.threadFor(fromJid)?.takeIf { it != JmpAddress.SERVICE_THREAD }
            senderNum?.let { JmpAddress.pretty(it) } ?: res ?: bareFrom.substringBefore('@')
        } else null

        val parsed = JmpOob.parseIncoming(body, oobUrl, oobDesc, subject, mimeHint, sizeHint, nameHint) ?: return
        lastTrafficMs = clock()
        val at = clock()
        if (parsed.isTranscriptOnly) {
            attachVoicemailTranscript(thread, parsed.body, stanzaId, at, groupSender)
            return
        }
        receive(thread, parsed.body, stanzaId, at, parsed.media, groupSender)
    }

    private fun attachVoicemailTranscript(thread: String, transcript: String, id: String?, atMs: Long, groupSender: String?) {
        val attached = synchronized(lock) {
            reloadIfRestoredLocked()
            val cur = _texts.value
            val idx = cur.indexOfLast {
                it.thread == thread && !it.out && it.media?.kind == JmpMedia.Kind.VOICEMAIL &&
                    it.media.transcript.isNullOrBlank() && kotlin.math.abs(atMs - it.atMs) <= 600_000L
            }
            if (idx >= 0) {
                val orig = cur[idx]
                val updated = orig.copy(media = orig.media!!.copy(transcript = transcript))
                val next = cur.toMutableList().also { it[idx] = updated }
                _texts.value = next; runCatching { vault.saveTexts(next) }
                true
            } else false
        }
        if (!attached) {
            val media = JmpMedia(kind = JmpMedia.Kind.VOICEMAIL, transcript = transcript)
            receive(thread, "", id, atMs, media, groupSender)
        }
    }

    /** One received text or media item, from the direct copy or a carbon. A duplicate gives no second row, alert or unread. */
    private fun receive(thread: String, body: String, id: String?, atMs: Long, media: JmpMedia? = null, groupSender: String? = null) {
        val itemId = id ?: newId()
        val item = JmpText(itemId, thread, false, body, atMs, JmpText.State.RECEIVED, media, groupSender)
        val fresh = add(item, dupWindowMs = if (id == null) DUP_WINDOW_MS else 0L)
        if (!fresh) return
        val preview = body.ifBlank {
            when (media?.kind) {
                JmpMedia.Kind.IMAGE -> "Photo"
                JmpMedia.Kind.AUDIO -> "Voice message"
                JmpMedia.Kind.VOICEMAIL -> "Voicemail"
                JmpMedia.Kind.FILE -> "File"
                null -> ""
            }
        }
        // On screen = this thread is open AND the app is in front with the screen on (2.2.38).
        if (openThread == thread && onScreen) markRead(thread) else if (preview.isNotEmpty()) notifier?.onText(thread, preview)
        val url = media?.url
        if (url != null && JmpMediaPolicy.isTrustedHost(url, vault.account()?.domain, uploadHost)) {
            downloadMedia(itemId, allowUntrusted = false)
        }
    }

    override fun onDeliveryReceipt(fromJid: String, receiptId: String) {
        JmpAddress.threadFor(fromJid) ?: return
        lastTrafficMs = clock()
        update(receiptId) {
            if (it.out && (it.state == JmpText.State.SENDING || it.state == JmpText.State.SENT) &&
                (it.media?.kind != JmpMedia.Kind.FILE || JmpMediaPolicy.isHttpsUrl(it.media.url))) it.copy(state = JmpText.State.DELIVERED) else it
        }
    }

    /** 2.2.38: whether Message Carbons are on for this stream (set after the server confirmed). */
    @Volatile var carbonsOn = false; private set

    /** Asks our server for carbons support and turns it on if it has it. Never throws; nothing about texts is logged. */
    fun enableCarbons() {
        val domain = vault.account()?.domain ?: return
        val info = transport.iq(domain, "get", JmpCarbons.DISCO_REQUEST, 15_000)
        if (!JmpCarbons.advertises(info)) return
        // 2.2.38 fix: carbons are switched on for the ACCOUNT (XEP-0280), so the request goes to our own bare JID, not the server domain.
        val own = JmpCarbons.bare(transport.ownJid ?: vault.account()?.bareJid).takeIf { it.isNotEmpty() } ?: return
        transport.iq(own, "set", JmpCarbons.ENABLE, 15_000)
        carbonsOn = true
    }

    override fun onCarbon(outerFrom: String?, carbonXml: String, outerDelayed: Boolean) {
        val c = JmpCarbons.parse(outerFrom, transport.ownJid ?: vault.account()?.bareJid, carbonXml) ?: return   // forged or malformed: dropped
        lastTrafficMs = clock()
        val at = c.stampMs ?: clock()
        val late = c.delayed || outerDelayed   // a stored copy: the delay stamp may sit on the inner message, the forward or the outer message
        if (c.sent) {
            val thread = JmpAddress.threadFor(c.to) ?: return
            val parsed = JmpOob.parseIncoming(c.body, c.oobUrl, c.oobDesc, c.subject)
            if (parsed != null && !parsed.isTranscriptOnly) {
                add(JmpText(c.id ?: newId(), thread, true, parsed.body, at, JmpText.State.SENT, parsed.media), dupWindowMs = if (c.id == null) DUP_WINDOW_MS else 0L)   // no alert, no unread
            }
            if (!late) c.jmi.forEach { calls.onJmiSent(c.to, it) }
        } else {
            val thread = JmpAddress.threadFor(c.from) ?: return
            c.receiptId?.let { rid -> onDeliveryReceipt(c.from, rid) }
            val parsed = JmpOob.parseIncoming(c.body, c.oobUrl, c.oobDesc, c.subject)
            if (parsed != null) {
                if (parsed.isTranscriptOnly) attachVoicemailTranscript(thread, parsed.body, c.id, at, null)
                else receive(thread, parsed.body, c.id, at, parsed.media)
            }
            // A stored (delayed) copy never starts a ring. A live one is the same call as the direct copy: the call manager ignores a repeated sid.
            if (!late) c.jmi.forEach { calls.onJmi(c.from, it) }
        }
    }

    override fun onJmi(fromJid: String, childXml: String) { lastTrafficMs = clock(); calls.onJmi(fromJid, childXml) }
    override fun onJingle(fromJid: String, childXml: String): Boolean { lastTrafficMs = clock(); return calls.onJingle(fromJid, childXml) }

    /**
     * Doze-safe keepalive, run from the alarm (every [JmpKeepAlive.pingSec]) or when SMP traffic has the radio up anyway
     * ([early] = true pings once half the interval has passed, so the JMP ping rides the same radio wake). Blocking; IO thread.
     * Returns false if the stream turned out dead (it then reconnects).
     */
    fun keepAliveTick(early: Boolean = false): Boolean {
        if (!transport.connected) return false
        val every = JmpKeepAlive.pingSec(net.smpKeepIdleSec)
        if (!JmpKeepAlive.due(lastTrafficMs, clock(), if (early) every / 2 else every)) return true
        if (transport.ping()) { lastTrafficMs = clock(); return true }
        runCatching { transport.disconnect() }; onDisconnected(null); return false
    }

    override fun onAcked(stanzaId: String) {
        update(stanzaId) {
            if (it.state == JmpText.State.SENDING &&
                (it.media?.kind != JmpMedia.Kind.FILE || (JmpMediaPolicy.isHttpsUrl(it.media.url) && !_failReasons.value.containsKey(it.id))))
                it.copy(state = JmpText.State.SENT) else it
        }
        if (_texts.value.firstOrNull { it.id == stanzaId }?.media != null) mlog(stanzaId, "stage=server_ack")
    }
    override fun onSendError(stanzaId: String, condition: String?) = markFailed(stanzaId, condition, null)

    /** 2.2.38: marks a text FAILED and keeps JMP's reason (see [JmpSendFail]) so the thread can show it in plain words. */
    private fun markFailed(id: String, condition: String?, text: String?) {
        update(id) { it.copy(state = JmpText.State.FAILED) }
        val t = _texts.value.firstOrNull { it.id == id && it.out } ?: return
        if (t.thread == JmpAddress.SERVICE_THREAD) return   // JMP support is never "blocked"
        JmpSendFail.classify(condition, text, JmpLinePhone.receivedFromPhone(_texts.value))?.let { r -> setReason(id, r) }
    }
    private val _failReasons = MutableStateFlow(vault.failReasons())
    /** Why each failed text was refused (text id to reason). Kept across restarts. */
    val failReasons: StateFlow<Map<String, JmpSendFail.Reason>> = _failReasons
    private fun setReason(id: String, r: JmpSendFail.Reason?) = synchronized(lock) {
        reloadIfRestoredLocked()
        val live = _texts.value.map { it.id }.toSet()
        val m = (_failReasons.value.filterKeys { it in live && it != id } + (if (r != null) mapOf(id to r) else emptyMap()))
        if (m != _failReasons.value) { _failReasons.value = m; runCatching { vault.saveFailReasons(m) } }
    }

    /**
     * 2.2.32 (HOSS B1): XMPP error bounce. Only JMP's gateway (cheogram.com or +NUMBER@cheogram.com) may mark a text
     * FAILED; error stanzas from any other sender are ignored. With a matching id, that text is marked FAILED.
     * Without a usable id, only a recent outgoing text (still SENDING, or sent within [ERROR_FALLBACK_WINDOW_MS]) in the
     * sender's matching phone thread is marked FAILED. A bounce from the gateway itself (no thread) is used only when exactly
     * one thread has such a recent text, so a delivered text on another thread is never flipped.
     */
    override fun onSendErrorFrom(stanzaId: String?, condition: String?, fromJid: String?, text: String?) {
        // An error reply to our own call propose ends that call; it is never a failed text.
        if (calls.onMessageError(stanzaId, fromJid)) return
        val thread = fromJid?.let { JmpAddress.threadFor(it) } ?: return   // not the gateway: ignore
        val known = !stanzaId.isNullOrEmpty() && _texts.value.any { it.out && it.id == stanzaId }
        if (known) { markFailed(stanzaId!!, condition, text); return }
        val now = clock()
        val recent = _texts.value.filter {
            it.out && it.state != JmpText.State.FAILED && it.thread != JmpAddress.SERVICE_THREAD &&
                (it.state == JmpText.State.SENDING || now - it.atMs <= ERROR_FALLBACK_WINDOW_MS)
        }
        val cand = if (thread != JmpAddress.SERVICE_THREAD) recent.filter { it.thread == thread }.maxByOrNull { it.atMs }
        else if (recent.map { it.thread }.distinct().size == 1) recent.maxByOrNull { it.atMs }
        else null
        cand ?: return
        markFailed(cand.id, condition, text)
    }

    /** Queues a text to [number] (E.164). Sent now if online, else when the stream is back. */
    fun send(number: String, body: String): JmpText? {
        if (!phoneNumberOk()) return null   // 2.2.32: no phone number on this line, never queue a text
        val n = JmpAddress.normalize(number) ?: return null
        val b = body.trim(); if (b.isEmpty()) return null
        val t = JmpText(newId(), n, true, b, clock(), JmpText.State.SENDING)
        add(t)
        if (transport.connected) scope.launch(io) { sendNow(t) }
        return t
    }

    /** Tries a FAILED text again. */
    fun retry(id: String) {
        if (!phoneNumberOk()) { update(id) { it.copy(state = JmpText.State.FAILED) }; return }
        val t = _texts.value.firstOrNull { it.id == id && (it.state == JmpText.State.FAILED ||
            (it.media != null && it.state == JmpText.State.SENDING && _failReasons.value.containsKey(id))) } ?: return
        if (t.media != null && t.state == JmpText.State.SENDING && sendingMedia.contains(id)) return
        setReason(id, null)
        update(id) { it.copy(state = JmpText.State.SENDING) }; if (transport.connected) scope.launch(io) { sendNow(t) } }

    /** 2.2.41: queues a photo or voice message for [number] (E.164). Persisted before upload so restart mid-send resumes. */
    fun sendMedia(number: String, localFile: File, mime: String, kind: JmpMedia.Kind, caption: String = "", durationMs: Long = 0L): JmpText? {
        if (!phoneNumberOk()) return null
        val n = JmpAddress.normalize(number) ?: return null
        if (!localFile.exists() || localFile.length() <= 0L) return null
        val cap = caption.trim()
        var sendMime = mime
        if (kind == JmpMedia.Kind.AUDIO) {
            sendMime = when (mime.lowercase().substringBefore(';').trim()) {
                "audio/mpeg" -> "audio/mpeg"
                "audio/amr" -> "audio/amr"
                "audio/ogg" -> "audio/ogg"
                "audio/wav" -> "audio/wav"
                "audio/aac" -> "audio/aac"
                else -> "audio/mp4"
            }
        }
        val media = JmpMedia(kind = kind, mime = sendMime, localPath = localFile.absolutePath, sizeBytes = localFile.length(), durationMs = durationMs, name = localFile.name)
        val t = JmpText(newId(), n, true, cap, clock(), JmpText.State.SENDING, media)
        add(t)
        if (transport.connected) scope.launch(io) { sendNow(t) }
        return t
    }

    internal fun knownFileLimit(): Long {
        val domain = vault.account()?.domain
        val cached = cachedUpload
        val server = if (cached != null && cached.first == domain) cached.second?.maxFileSize else null
        return if (server != null && server > 0L) minOf(JmpFiles.MAX_BYTES, server) else JmpFiles.MAX_BYTES
    }

    fun sendFile(number: String, localFile: File, name: String, mime: String, caption: String = ""): JmpText? {
        if (!phoneNumberOk()) return null
        val n = JmpAddress.normalize(number) ?: return null
        if (!localFile.isFile || localFile.length() <= 0L) return null
        val limit = knownFileLimit()
        if (localFile.length() > limit) throw JmpFiles.FileProblem(JmpFiles.tooLarge(limit))
        val info = JmpFiles.identify(name, mime, localFile)
        val media = JmpMedia(kind = JmpMedia.Kind.FILE, mime = info.mime, localPath = localFile.absolutePath,
            sizeBytes = localFile.length(), name = info.name)
        val t = JmpText(newId(), n, true, caption.trim(), clock(), JmpText.State.SENDING, media)
        if (!add(t)) return null
        if (transport.connected) scope.launch(io) { sendNow(t) }
        else markMediaFailed(t.id, JmpSendFail.Kind.UPLOAD_FAILED, JmpFiles.SEND_FAILED)
        return t
    }

    /** 2.2.41: downloads an incoming media attachment over HTTPS + Tor/proxy. Untrusted hosts require allowUntrusted=true. */
    fun downloadMedia(textId: String, allowUntrusted: Boolean = false) { scope.launch(io) { downloadMediaSync(textId, allowUntrusted) } }

    internal fun downloadMediaSync(textId: String, allowUntrusted: Boolean = false): Boolean {
        val item = _texts.value.firstOrNull { it.id == textId } ?: return false
        val media = item.media ?: return false
        val url = media.url ?: return false
        if (media.hasLocalFile) return true
        if (!JmpMediaPolicy.isHttpsUrl(url)) return false
        val trusted = JmpMediaPolicy.isTrustedHost(url, vault.account()?.domain, uploadHost)
        if (!trusted && !allowUntrusted) return false
        synchronized(lock) {
            if (textId in _downloadingMedia.value) return false
            _downloadingMedia.value = _downloadingMedia.value + textId
        }
        return try {
            val ext = when (media.kind) { JmpMedia.Kind.IMAGE -> "img"; JmpMedia.Kind.AUDIO, JmpMedia.Kind.VOICEMAIL -> "aud"; JmpMedia.Kind.FILE -> "bin" }
            val dest = File(mediaDir, "dl_" + textId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(36) + "." + ext)
            if (media.kind == JmpMedia.Kind.FILE) {
                mediaDir.mkdirs()
                val fileDest = File(mediaDir, "dl_file_" + java.util.UUID.randomUUID().toString() + ".tmp")
                try {
                    val dl = mediaHttp.downloadFile(url, fileDest, JmpMediaPolicy.MAX_DOWNLOAD_BYTES, net)
                    // Keep existing photo and voice-note previews when the URL does not reveal the media type.
                    val head = JmpFiles.head(dl.file)
                    val sniffed = JmpMediaPolicy.sniffMime(head)
                    val brand = if (head.size >= 12 && String(head, 4, 4, Charsets.US_ASCII) == "ftyp")
                        String(head, 8, 4, Charsets.US_ASCII) else ""
                    val heif = brand in setOf("heic", "heix", "hevc", "heim", "heis", "mif1", "msf1", "avif")
                    val extName = JmpFiles.extension(JmpFiles.display(media).name)
                    val mediaKind = when {
                        sniffed == null -> null
                        sniffed == "audio/mp4" ->
                            if (!heif && (extName.isEmpty() || extName in setOf("mp4", "3gp")) && JmpAudioFormat.isAudioOnlyMp4(dl.file))
                                JmpMedia.Kind.AUDIO else null
                        extName.isNotEmpty() -> null
                        sniffed.startsWith("image/") -> JmpMedia.Kind.IMAGE
                        sniffed.startsWith("audio/") -> JmpMedia.Kind.AUDIO
                        else -> null
                    }
                    val resolved = if (mediaKind != null && dl.file.renameTo(dest)) {
                        media.copy(kind = mediaKind, localPath = dest.absolutePath, mime = sniffed, sizeBytes = dl.sizeBytes)
                    } else JmpFiles.downloaded(media, dl, mediaDir, textId)
                    try {
                        synchronized(lock) { updateAny(textId) { cur -> if (cur == item) cur.copy(media = resolved) else cur } }
                    } catch (e: Exception) {
                        resolved.localPath?.let { JmpFiles.discard(File(it)) }
                        throw e
                    }
                    if (_texts.value.none { it.media?.localPath == resolved.localPath }) {
                        resolved.localPath?.let { JmpFiles.discard(File(it)) }
                        return false
                    }
                    return true
                } finally {
                    if (fileDest.exists()) fileDest.delete()
                }
            }
            val dl = mediaHttp.download(url, dest, JmpMediaPolicy.MAX_DOWNLOAD_BYTES, net)
            val audioOnly = dl.mime == "audio/mp4" && JmpAudioFormat.isAudioOnlyMp4(dl.file)
            val resolvedKind = when {
                media.kind == JmpMedia.Kind.VOICEMAIL -> JmpMedia.Kind.VOICEMAIL
                audioOnly || media.kind == JmpMedia.Kind.AUDIO -> JmpMedia.Kind.AUDIO
                else -> JmpOob.classifyKind(dl.mime, url, media.name)
            }
            updateAny(textId) { cur ->
                val m = cur.media ?: return@updateAny cur
                cur.copy(media = m.copy(kind = resolvedKind, localPath = dl.file.absolutePath, mime = dl.mime, sizeBytes = dl.sizeBytes))
            }
            true
        } catch (_: Exception) { false } finally {
            synchronized(lock) { _downloadingMedia.value = _downloadingMedia.value - textId }
        }
    }

    private fun discoverUploadService(): JmpHttpUpload.UploadService? {
        val domain = vault.account()?.domain ?: return null
        val cached = cachedUpload
        if (cached != null && cached.first == domain) return cached.second
        val found = runCatching {
            val itemsXml = transport.iq(domain, "get", JmpHttpUpload.DISCO_ITEMS_REQUEST, 15_000)
            for (jid in JmpHttpUpload.parseDiscoItems(itemsXml)) {
                val infoXml = runCatching { transport.iq(jid, "get", JmpHttpUpload.DISCO_INFO_REQUEST, 15_000) }.getOrNull() ?: continue
                JmpHttpUpload.parseUploadInfo(jid, infoXml)?.let { return@runCatching it }
            }
            runCatching { transport.iq(domain, "get", JmpHttpUpload.DISCO_INFO_REQUEST, 15_000) }.getOrNull()?.let { JmpHttpUpload.parseUploadInfo(domain, it) }
        }.getOrNull()
        // Only remember a successful discovery, so a temporary failure doesn't block every later attempt.
        if (found != null) cachedUpload = domain to found
        return found
    }

    private fun markMediaFailed(id: String, kind: JmpSendFail.Kind, detail: String? = null) {
        update(id) { it.copy(state = JmpText.State.FAILED) }
        val media = _texts.value.firstOrNull { it.id == id }?.media
        val words = detail ?: if (media?.kind == JmpMedia.Kind.AUDIO && kind == JmpSendFail.Kind.UPLOAD_FAILED) VOICE_NOT_SENT else null
        setReason(id, JmpSendFail.Reason(kind, words))
        if (media != null) mlog(id, "failed " + kind.name.lowercase())
    }

    /** Stage log for picture and voice sends. Only the stage and media kind; never a number, link or file name. */
    private fun mlog(id: String, stage: String) {
        val k = _texts.value.firstOrNull { it.id == id }?.media?.kind?.name?.lowercase() ?: "media"
        runCatching { JmpConnect.log("jmp_media " + k + " " + stage) }
    }

    /** Returns true if the stanza (text or media) was handed to the transport. */
    private val sendingMedia: MutableSet<String> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private fun sendNow(t: JmpText): Boolean {
        if (t.media == null) return sendNowInner(t)
        if (!sendingMedia.add(t.id)) return false
        return try {
            val ok = sendNowInner(t)
            if (ok && _failReasons.value.containsKey(t.id) && _texts.value.firstOrNull { it.id == t.id }?.state != JmpText.State.FAILED) setReason(t.id, null)
            ok
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            markMediaFailed(t.id, JmpSendFail.Kind.UPLOAD_FAILED)
            false
        } finally {
            sendingMedia.remove(t.id)
        }
    }

    /**
     * A send step failed without a server answer (offline, timeout). The item stays SENDING so the outbox tries again
     * on the next sign-in, but the reason is stored, so the bubble shows the failure line (never "Sent") and a tap retries.
     */
    private fun mediaProblem(id: String, kind: JmpMedia.Kind) {
        if (kind == JmpMedia.Kind.FILE) {
            markMediaFailed(id, JmpSendFail.Kind.UPLOAD_FAILED, JmpFiles.SEND_FAILED)
            return
        }
        val detail = if (kind == JmpMedia.Kind.IMAGE) "Photo not sent. Tap to try again." else VOICE_NOT_SENT
        setReason(id, JmpSendFail.Reason(JmpSendFail.Kind.UPLOAD_FAILED, detail))
        mlog(id, "failed no_answer")
    }

    private fun sendNowInner(t: JmpText): Boolean {
        if (!phoneNumberOk()) { update(t.id) { it.copy(state = JmpText.State.FAILED) }; return false }
        if (JmpGroupThread.isGroup(t.thread)) { update(t.id) { it.copy(state = JmpText.State.FAILED) }; return false }
        val cur = _texts.value.firstOrNull { it.id == t.id } ?: t
        val media = cur.media
        if (media == null) {
            try {
                transport.send(JmpAddress.jidFor(cur.thread), cur.body, cur.id)
                lastTrafficMs = clock()
            } catch (_: Exception) { /* stays SENDING; goes again on the next sign-in */ return false }
            return true
        }
        var url = media.url
        if (media.kind == JmpMedia.Kind.IMAGE && url != null) {
            val local = media.localPath?.let { File(it) }
            if (local != null && local.exists() && JmpImagePrep.isReencodableImage(local)) url = null
        }
        var audioMime = media.mime
        if (media.kind == JmpMedia.Kind.AUDIO) {
            val localAudio = media.localPath?.let { File(it) }
            if (localAudio != null && localAudio.exists()) {
                try {
                    // Also fixes voice notes saved by earlier versions, including failed ones the user retries.
                    if (JmpAudioFormat.markAsAudio(localAudio)) {
                        url = null
                        update(cur.id) { item -> item.copy(media = item.media?.copy(url = null, mime = "audio/mp4")) }
                    }
                } catch (_: Exception) {
                    markMediaFailed(cur.id, JmpSendFail.Kind.UPLOAD_FAILED, VOICE_NOT_SENT)
                    return false
                }
            }
            if (audioMime == null || !audioMime.startsWith("audio/")) audioMime = "audio/mp4"
        }
        if (url == null) {
            var file = media.localPath?.let { File(it) }
            if (file == null || !file.exists() || file.length() <= 0L) { mlog(cur.id, "stage=file missing"); markMediaFailed(cur.id, JmpSendFail.Kind.UPLOAD_FAILED); return false }
            mlog(cur.id, "stage=file ok bytes=" + file.length())
            if (media.kind == JmpMedia.Kind.IMAGE && JmpImagePrep.isReencodableImage(file)) {
                val fixed = JmpImagePrep.reencodeJpeg(file, mediaDir)
                if (fixed == null) { markMediaFailed(cur.id, JmpSendFail.Kind.UPLOAD_FAILED); return false }
                file = fixed.file
                update(cur.id) { item -> item.copy(media = item.media?.copy(localPath = fixed.file.absolutePath, mime = "image/jpeg", sizeBytes = fixed.sizeBytes, url = null)) }
            }
            val size = file.length()
            val maxMms = when (media.kind) {
                JmpMedia.Kind.IMAGE -> JmpMediaPolicy.MAX_MMS_IMAGE_BYTES.toLong()
                JmpMedia.Kind.FILE -> JmpFiles.MAX_BYTES
                else -> JmpMediaPolicy.MAX_MMS_AUDIO_BYTES.toLong()
            }
            if (size > maxMms) {
                markMediaFailed(cur.id, JmpSendFail.Kind.MEDIA_TOO_LARGE,
                    if (media.kind == JmpMedia.Kind.FILE) JmpFiles.tooLarge(maxMms) else null)
                return false
            }
            val svc = discoverUploadService()
            mlog(cur.id, if (svc == null) "stage=upload_service none" else "stage=upload_service ok")
            if (svc == null) {
                if (!transport.connected) { mediaProblem(cur.id, media.kind); return false }
                markMediaFailed(cur.id, JmpSendFail.Kind.UPLOAD_UNSUPPORTED)
                return false
            }
            if (svc.maxFileSize != null && size > svc.maxFileSize) {
                markMediaFailed(cur.id, JmpSendFail.Kind.MEDIA_TOO_LARGE,
                    if (media.kind == JmpMedia.Kind.FILE) JmpFiles.tooLarge(svc.maxFileSize) else null)
                return false
            }
            val mime = if (media.kind == JmpMedia.Kind.FILE) JmpFiles.identify(media.name ?: file.name, media.mime, file).mime
                else if (media.kind == JmpMedia.Kind.IMAGE) "image/jpeg"
                else (if (media.kind == JmpMedia.Kind.AUDIO) audioMime else media.mime) ?: "audio/mp4"
            val ext = when (mime) { "image/jpeg" -> "jpg"; "image/png" -> "png"; "audio/mp4", "audio/x-m4a" -> "m4a"; "audio/mpeg" -> "mp3"; "audio/amr" -> "amr"; "audio/ogg" -> "ogg"; "audio/wav" -> "wav"; "audio/aac" -> "aac"; else -> "bin" }
            val uploadName = if (media.kind == JmpMedia.Kind.FILE) JmpFiles.uploadName(media.copy(mime = mime), file) else "media." + ext
            val slot = try {
                val xml = transport.iq(svc.jid, "get", JmpHttpUpload.buildSlotRequest(uploadName, size, mime), 20_000)
                (JmpHttpUpload.parseSlot(xml) ?: run { mlog(cur.id, "stage=slot bad_reply"); markMediaFailed(cur.id, JmpSendFail.Kind.UPLOAD_FAILED); return false }).also { mlog(cur.id, "stage=slot ok") }
            } catch (e: JmpIqException) {
                val kind = if (e.condition == "not-acceptable" || e.condition == "resource-constraint") JmpSendFail.Kind.MEDIA_TOO_LARGE else JmpSendFail.Kind.UPLOAD_FAILED
                markMediaFailed(cur.id, kind, JmpSendFail.clean(e.message))
                return false
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (_: Exception) { mediaProblem(cur.id, media.kind); return false }
            try {
                mediaHttp.upload(slot, file, mime, net)
                mlog(cur.id, "stage=upload ok type=" + mime)
            } catch (e: JmpMediaHttp.HttpStatusException) {
                markMediaFailed(cur.id, if (e.code == 413) JmpSendFail.Kind.MEDIA_TOO_LARGE else JmpSendFail.Kind.UPLOAD_FAILED)
                return false
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: JmpMediaHttp.UnsafeMediaException) { markMediaFailed(cur.id, JmpSendFail.Kind.UPLOAD_FAILED); return false
            } catch (_: Exception) { mediaProblem(cur.id, media.kind); return false }
            url = slot.getUrl
            update(cur.id) { item -> item.copy(media = item.media?.copy(url = url)) }
        }
        try {
            transport.sendMedia(JmpAddress.jidFor(cur.thread), url, url, cur.id)
            lastTrafficMs = clock()
            mlog(cur.id, "stage=message handed_to_server")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (_: Exception) {
            mediaProblem(cur.id, media.kind)
            return false
        }
        sendCaption(cur.id)
        return true
    }

    /**
     * 2.2.41: the caption of a picture or voice message goes out as a separate text with id "<media id>:cap".
     * Whether it was already queued is decided by that id (saved with the texts, so it survives a restart), never by
     * matching words: the same caption twice, or a typed text with the same words, must both arrive.
     * The caption is saved BEFORE the captionSent marker, so a restart in between still finds the saved caption.
     */
    private fun sendCaption(mediaId: String) {
        val cur = _texts.value.firstOrNull { it.id == mediaId && it.out } ?: return
        val media = cur.media ?: return
        if (cur.body.isBlank() || cur.body == media.url) return
        val capId = mediaId + CAPTION_SUFFIX
        val cap = _texts.value.firstOrNull { it.id == capId && it.out }
        if (cap == null) {
            if (media.captionSent) return   // queued earlier and no longer saved: never send it again
            val newCap = JmpText(capId, cur.thread, true, cur.body, clock(), JmpText.State.SENDING)
            add(newCap)
        }
        if (!media.captionSent) update(mediaId) { item -> item.copy(media = item.media?.copy(captionSent = true)) }
        val now = _texts.value.firstOrNull { it.id == capId && it.out } ?: return
        if (now.state == JmpText.State.SENDING && transport.connected) sendNow(now)
    }

    private fun flushOutbox() {
        val pending = _texts.value.filter { it.out && it.state == JmpText.State.SENDING }
        val handled = HashSet<String>()   // captions already handled by their media message in this flush
        for (t in pending) {
            if (t.id in handled) continue
            val ok = sendNow(t)
            if (ok && t.media != null) handled += t.id + CAPTION_SUFFIX
        }
        // Media already sent (SENT/DELIVERED) whose caption was never queued, e.g. the app stopped right after the media went out.
        _texts.value.filter { t ->
            t.out && t.media != null && !t.media.url.isNullOrEmpty() && !t.media.captionSent &&
                (t.state == JmpText.State.SENT || t.state == JmpText.State.DELIVERED) &&
                t.body.isNotBlank() && t.body != t.media.url
        }.forEach { sendCaption(it.id) }
    }

    /** 2.2.24: ensures XMPP is connecting and waits up to [timeoutMs] for ONLINE (stops early on auth/locked/signed-out). */
    suspend fun awaitOnline(timeoutMs: Long = 35_000L): Boolean {
        // 2.2.33: a stale ONLINE (stream dropped without notice) is treated as offline, so a reconnect really runs.
        if (_status.value == Status.ONLINE && transport.connected) return true
        if (_status.value == Status.ONLINE) { _status.value = Status.OFFLINE; runCatching { transport.disconnect() } }
        start()
        onNetworkAvailable()
        withTimeoutOrNull(timeoutMs) {
            status.first { it == Status.ONLINE || it == Status.BAD_LOGIN || it == Status.LOCKED || it == Status.SIGNED_OUT }
        }
        return _status.value == Status.ONLINE
    }

    private fun isTimeout(e: Exception): Boolean {
        val hay = (e.javaClass.simpleName + " " + (e.message ?: "")).lowercase()
        return "timeout" in hay || "timed out" in hay || "noresponse" in hay
    }

    /** Ad-hoc command on the gateway: start ([prev] null) or continue it. */
    suspend fun command(node: String, prev: CommandStep? = null, action: CmdAction? = null, values: Map<String, List<String>> = emptyMap(), to: String = JmpAddress.GATEWAY): CommandStep =
        withContext(io) {
            if (!licensed()) throw IllegalStateException("locked")
            val req = if (prev == null) JmpXml.commandRequest(node, action = CmdAction.EXECUTE)
                      else JmpXml.commandRequest(node, prev.sessionId, action, prev.form, values)
            try {
                JmpXml.parseCommand(transport.iq(to, "set", req, COMMAND_IQ_TIMEOUT_MS)).also { lastTrafficMs = clock() }
            } catch (e: Exception) {
                // 2.2.27: only re-send the idempotent first request (prev == null). Re-sending a form submission could
                // repeat a step that JMP already processed.
                // 2.2.33: the stream dropped (stream error / not connected) while a command ran: reconnect and retry once.
                val dropped = !transport.connected || JmpConnect.streamErrorCondition(e) != null ||
                    generateSequence<Throwable>(e) { it.cause }.take(6).any { it is org.jivesoftware.smack.SmackException.NotConnectedException }
                if (prev == null && dropped && licensed()) {
                    JmpConnect.log("jmp_cmd node=$node stream_dropped reconnect=1" + (JmpConnect.streamErrorCondition(e)?.let { " condition=$it" } ?: ""))
                    runCatching { transport.disconnect() }
                    _status.value = Status.CONNECTING
                    if (awaitOnline(RECONNECT_ONLINE_MS)) {
                        try {
                            return@withContext JmpXml.parseCommand(transport.iq(to, "set", req, COMMAND_IQ_TIMEOUT_MS)).also { lastTrafficMs = clock() }
                        } catch (retryErr: Exception) {
                            JmpConnect.log("jmp_cmd node=$node retry_err=" + JmpConnect.tagWithStream(retryErr))
                            throw retryErr
                        }
                    }
                } else if (prev == null && isTimeout(e) && !runCatching { transport.ping() }.getOrDefault(false)) {
                    JmpConnect.log("jmp_cmd node=$node stale_socket reconnect=1")
                    runCatching { transport.disconnect() }
                    _status.value = Status.CONNECTING
                    if (awaitOnline(RECONNECT_ONLINE_MS)) {
                        try {
                            return@withContext JmpXml.parseCommand(transport.iq(to, "set", req, COMMAND_IQ_TIMEOUT_MS)).also { lastTrafficMs = clock() }
                        } catch (retryErr: Exception) {
                            JmpConnect.log("jmp_cmd node=$node retry_err=" + JmpConnect.tag(retryErr))
                            throw retryErr
                        }
                    }
                }
                JmpConnect.log("jmp_cmd node=$node status=" + _status.value + " err=" + JmpConnect.tagWithStream(e))   // 2.2.33
                throw e
            }
        }

    /** Adds JMP's gateway (cheogram.com) to the user's contact list, as JMP's FAQ asks. Best effort. */
    suspend fun addGatewayContact(): Boolean = withContext(io) {
        val me = vault.account()?.bareJid ?: return@withContext false
        runCatching { transport.iq(me, "set", "<query xmlns='jabber:iq:roster'><item jid='" + JmpAddress.GATEWAY + "'/></query>", 15_000); true }.getOrDefault(false)
    }

    suspend fun commandList(to: String = JmpAddress.GATEWAY): List<Pair<String, String>> = withContext(io) {
        if (!licensed()) throw IllegalStateException("locked")
        JmpXml.parseCommandList(transport.iq(to, "get", JmpXml.commandListRequest()))
    }

    /** Threads, newest first: (thread, last text). */
    fun threads(list: List<JmpText> = _texts.value): List<Pair<String, JmpText>> =
        list.groupBy { it.thread }.map { (k, v) -> k to v.maxBy { it.atMs } }.sortedByDescending { it.second.atMs }


    private fun b64Mark(s: String): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

    private fun textMark(kind: String, id: String, thread: String, out: Boolean): String =
        kind + "|" + (if (out) "o" else "i") + "|" + b64Mark(thread) + "|" + b64Mark(id)

    private fun sameText(a: JmpText, id: String, thread: String, out: Boolean): Boolean =
        a.id == id && a.thread == thread && a.out == out

    private fun hiddenText(t: JmpText): Boolean {
        if (hiddenMarks.any { it == textMark("D", t.id, t.thread, t.out) }) return true
        if (hiddenMarks.any { it == textMark("K", t.id, t.thread, t.out) }) return false
        val cut = hiddenMarks.mapNotNull { m ->
            if (!m.startsWith("H|")) return@mapNotNull null
            val last = m.lastIndexOf('|')
            if (last <= 2) return@mapNotNull null
            val thread = m.substring(2, last)
            if (thread == t.thread) m.substring(last + 1).toLongOrNull() else null
        }.maxOrNull() ?: return false
        return t.atMs <= cut
    }

    private fun hiddenCall(id: String): Boolean = hiddenMarks.any { it == "C|" + id }

    private fun rememberHidden(mark: String) {
        if (mark in hiddenMarks) return
        hiddenMarks = hiddenMarks + mark
        runCatching { vault.saveHidden(hiddenMarks) }
    }

    /** Texts present when the delete confirmation opened. Later texts are not part of this snapshot. */
    fun snapshotThread(thread: String): ThreadDeleteSnapshot = synchronized(lock) {
        val mine = _texts.value.filter { it.thread == thread }
        ThreadDeleteSnapshot(
            thread,
            mine.map { TextDeleteKey(it.id, it.thread, it.out) },
            mine.maxOfOrNull { it.atMs } ?: clock(),
        )
    }

    /** Delete the conversation snapshot from this phone only. Texts that arrived after the snapshot stay. */
    fun deleteThread(snapshot: ThreadDeleteSnapshot) = synchronized(lock) {
        reloadIfRestoredLocked()
        val snap = snapshot.keys.map { Triple(it.id, it.thread, it.out) }.toSet()
        rememberHidden("H|" + snapshot.thread + "|" + snapshot.cutoffMs)
        snapshot.keys.forEach { rememberHidden(textMark("D", it.id, it.thread, it.out)) }
        val later = _texts.value.filter { it.thread == snapshot.thread && Triple(it.id, it.thread, it.out) !in snap }
        later.forEach { rememberHidden(textMark("K", it.id, it.thread, it.out)) }
        val next = _texts.value.filterNot { it.thread == snapshot.thread && Triple(it.id, it.thread, it.out) in snap }
        if (next != _texts.value) { _texts.value = next; vault.saveTexts(next) }
        if (JmpUnread.count(next.filter { it.thread == snapshot.thread }, _readMarks.value) == 0) clearThreadNotification(snapshot.thread)
    }

    /** Delete one text from this phone only, matched by id, thread and direction. */
    fun deleteText(id: String, thread: String, out: Boolean) = synchronized(lock) {
        reloadIfRestoredLocked()
        rememberHidden(textMark("D", id, thread, out))
        val next = _texts.value.filterNot { sameText(it, id, thread, out) }
        if (next != _texts.value) { _texts.value = next; vault.saveTexts(next) }
    }

    /** Delete one call history row from this phone only. */
    fun deleteCall(id: String) = synchronized(lock) {
        reloadIfRestoredLocked()
        rememberHidden("C|" + id)
        val next = _callLog.value.filterNot { it.id == id }
        if (next != _callLog.value) { _callLog.value = next; vault.saveCalls(next) }
    }

    /** Adds a text; false if it is already there (same id, or with [dupWindowMs] the same body in the same thread just now). */
    private fun add(t: JmpText, dupWindowMs: Long = 0L): Boolean = synchronized(lock) {
        reloadIfRestoredLocked()
        if (hiddenText(t)) return@synchronized false
        if (_texts.value.any { it.id == t.id && it.thread == t.thread && it.out == t.out }) return@synchronized false
        if (dupWindowMs > 0 && _texts.value.any { it.thread == t.thread && it.out == t.out && it.body == t.body && kotlin.math.abs(it.atMs - t.atMs) <= dupWindowMs }) return@synchronized false
        val l = (_texts.value + t).takeLast(MAX_TEXTS); _texts.value = l; vault.saveTexts(l)
        true
    }
    private fun update(id: String, f: (JmpText) -> JmpText) = synchronized(lock) {
        reloadIfRestoredLocked()
        val l = _texts.value.map { if (it.id == id && it.out) f(it) else it }; if (l != _texts.value) { _texts.value = l; vault.saveTexts(l) }
    }
    private fun updateAny(id: String, f: (JmpText) -> JmpText) = synchronized(lock) {
        reloadIfRestoredLocked()
        val l = _texts.value.map { if (it.id == id) f(it) else it }; if (l != _texts.value) { _texts.value = l; vault.saveTexts(l) }
    }


    companion object { const val ICE_CACHE_TTL_MS = 30 * 60_000L
        const val COMMAND_IQ_TIMEOUT_MS = 45_000L
        const val VOICE_NOT_SENT = "Voice note didn't send. Tap to retry."
        const val RECONNECT_ONLINE_MS = 20_000L
        const val MAX_TEXTS = 5000
        /** 2.2.38: a text without a stanza id is the same text as one already saved if it has the same body from the same thread within this long. With an id, only the id counts. */
        const val DUP_WINDOW_MS = 10_000L
        /** 2.2.32 HOSS B1: no-id error bounces only affect outgoing texts this recent. */
        const val ERROR_FALLBACK_WINDOW_MS = 60_000L
        /** 2.2.41: id suffix of the separate text that carries a media message's caption. */
        const val CAPTION_SUFFIX = ":cap" }
}

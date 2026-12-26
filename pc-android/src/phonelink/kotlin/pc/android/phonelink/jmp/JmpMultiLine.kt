package pc.android.phonelink.jmp

import pc.identity.SeedWrapper
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService

/**
 * KeyLine 2.2.23: one active JMP phone number / account line in Phone Link.
 * Each line has its own isolated encrypted [JmpVault] and [JmpClient] (own texts, calls, and XMPP stream).
 */
data class JmpLine(
    val id: String,
    val account: JmpAccount,
    val number: String = "",
    val label: String = "",
) {
    /** Primary title shown on the line card and inside its texting/calling window. */
    val displayTitle: String
        get() = when {
            number.isNotBlank() -> JmpAddress.pretty(number)
            label.isNotBlank() -> label
            else -> account.bareJid
        }

    /** Secondary subtitle shown under the number (the Jabber ID when a phone number is set). */
    val subtitle: String
        get() = if (number.isNotBlank()) account.bareJid else label
}

/**
 * Encrypted multi-number manifest in noBackupFilesDir (same Keystore [SeedWrapper] as [JmpVault]).
 *
 * In-place upgrade guarantee: if a legacy single-number [JmpVault] exists in [dir] and no multi-line
 * manifest exists yet, it is migrated as [PRIMARY_ID] pointing directly at [dir] so existing credentials,
 * texts, and read marks are preserved intact with zero data loss.
 */
class JmpMultiVault(
    private val dir: File,
    private val wrapper: SeedWrapper,
    private val asyncWrites: Boolean = false,
) {
    /** Dedicated serial writer for small saved-lines/manifest files so they never queue behind jmp-texts.v1 writes. */
    private val manifestWriter: ExecutorService? = if (asyncWrites) VaultFileStore.newWriterExecutor("kl-jmp-manifest-io") else null
    /** Separate serial writer for per-line vaults (jmp-texts.v1, read marks, calls). */
    private val vaultWriter: ExecutorService? = if (asyncWrites) VaultFileStore.newWriterExecutor("kl-jmp-io") else null
    private val store = VaultFileStore(dir, wrapper, asyncWrites, manifestWriter)
    private val vaults = ConcurrentHashMap<String, JmpVault>()

    private fun write(name: String, data: ByteArray, guardUnreadable: Boolean = false) {
        store.writeAsync(name, data, guardUnreadable)
    }

    private fun read(name: String): ByteArray? = store.read(name)

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

    /** Vault directory for [lineId]. [PRIMARY_ID] stays in [dir] so legacy single-number files never move or wipe. */
    fun vaultDirFor(lineId: String): File = if (lineId == PRIMARY_ID) dir else File(dir, "line-$lineId")

    fun vaultFor(lineId: String): JmpVault = vaults.computeIfAbsent(lineId) { id ->
        JmpVault(vaultDirFor(id), wrapper, asyncWrites, vaultWriter)
    }

    /** Pre-decrypts manifest files into memory. Call off the main thread. */
    fun warmUp() {
        lines()
        phoneMarks()
        discoveredNumbers()
        joinedLines()
        origins()
        activeLineId()
    }

    /** Waits for all queued async writes (manifest and every line vault) to land on disk. */
    fun flush(timeoutMs: Long = 10_000L) {
        store.flush(timeoutMs)
        vaults.values.forEach { it.flush(timeoutMs) }
    }

    @Synchronized
    fun lines(): List<JmpLine> {
        when (val res = store.readChecked(LINES)) {
            is VaultFileStore.ReadResult.Ok -> {
                val raw = res.bytes.toString(Charsets.US_ASCII)
                return raw.lineSequence().mapNotNull { l ->
                    val p = l.split('|')
                    if (p.size != 6 || p[0] != "L1") return@mapNotNull null
                    runCatching {
                        JmpLine(
                            id = un64(p[1]),
                            account = JmpAccount(un64(p[2]), un64(p[3])),
                            number = un64(p[4]),
                            label = un64(p[5]),
                        )
                    }.getOrNull()
                }.toList()
            }
            // Data safety: existing manifest failed to decrypt. Do NOT cache as empty or run legacy migration/overwrite.
            is VaultFileStore.ReadResult.Failed -> return emptyList()
            is VaultFileStore.ReadResult.Missing -> {}
        }
        // Zero-wipe in-place migration from single-number JmpVault
        val legacy = vaultFor(PRIMARY_ID).account() ?: return emptyList()
        val migrated = listOf(JmpLine(id = PRIMARY_ID, account = legacy))
        saveLines(migrated)
        if (activeLineId() == null) setActiveLine(PRIMARY_ID)
        return migrated
    }

    @Synchronized
    fun saveLines(list: List<JmpLine>) {
        if (store.isUnreadable(LINES)) return
        val body = list.joinToString("\n") { l ->
            listOf("L1", b64(l.id), b64(l.account.jid), b64(l.account.password), b64(l.number), b64(l.label)).joinToString("|")
        }
        write(LINES, body.toByteArray(Charsets.US_ASCII), guardUnreadable = true)
    }

    @Synchronized
    fun addLine(account: JmpAccount, number: String = "", label: String = "", replaceExisting: Boolean = true): JmpLine =
        addLine(account, number, label, replaceExisting, keepSaved = true)

    /**
     * [keepSaved]: a saved line with the same JID keeps its stored sign-in, number and label. The new sign-in is only a candidate
     * (JmpClient.signIn) until it has worked. Used for every replace, so a dead or wrong code never overwrites a working sign-in.
     */
    fun addLine(account: JmpAccount, number: String = "", label: String = "", replaceExisting: Boolean = true, keepSaved: Boolean = true): JmpLine {
        var saveVaultId: String? = null
        val result = synchronized(this) {
            val cur = lines().toMutableList()
            if (store.isUnreadable(LINES)) {
                throw IllegalStateException("Refusing to overwrite unreadable lines manifest")
            }
            val existingIdx = cur.indexOfFirst { it.account.bareJid.equals(account.bareJid, ignoreCase = true) }
            // 2.2.31 HOSS B1: shared-line invites pass replaceExisting = false, so a saved line's stored sign-in
            // (password, number, label) is never overwritten unless the user explicitly confirmed the replacement.
            if (existingIdx >= 0 && !replaceExisting) return@synchronized cur[existingIdx]
            if (existingIdx >= 0 && keepSaved) return@synchronized cur[existingIdx]
            if (existingIdx >= 0) {
                val prev = cur[existingIdx]
                val updated = prev.copy(
                    account = account,
                    number = number.ifBlank { prev.number },
                    label = label.ifBlank { prev.label },
                )
                cur[existingIdx] = updated
                saveLines(cur)
                saveVaultId = updated.id
                return@synchronized updated
            }
            val id = if (cur.isEmpty()) PRIMARY_ID else UUID.randomUUID().toString().replace("-", "").take(12)
            val created = JmpLine(id = id, account = account, number = number, label = label)
            cur.add(created)
            saveLines(cur)
            if (activeLineId() == null) setActiveLine(id)
            saveVaultId = id
            created
        }
        saveVaultId?.let { vaultFor(it).saveAccount(account) }
        return result
    }

    @Synchronized
    fun updateNumber(lineId: String, number: String) {
        if (number.isBlank()) return
        val cur = lines()
        if (store.isUnreadable(LINES)) return
        val next = cur.map { if (it.id == lineId) it.copy(number = number) else it }
        if (next != cur) saveLines(next)
    }

    fun removeLine(lineId: String) {
        val removedVault = synchronized(this) {
            val cur = lines()
            if (store.isUnreadable(LINES)) return
            val next = cur.filterNot { it.id == lineId }
            saveLines(next)
            val v = vaults.remove(lineId) ?: JmpVault(vaultDirFor(lineId), wrapper, asyncWrites, vaultWriter)
            // 2.2.32: a removed line's phone-number state never carries over to a later line with the same id.
            setPhoneMark(lineId, null)
            setJoined(lineId, false)
            val og = origins()
            if (!store.isUnreadable(ORIGIN) && lineId in og) {
                write(ORIGIN, (og - lineId).entries.joinToString("\n") { (k, v) -> "O1|" + b64(k) + "|" + v }.toByteArray(Charsets.US_ASCII), guardUnreadable = true)
            }
            val dn = discoveredNumbers()
            if (!store.isUnreadable(NUMS) && lineId in dn) {
                write(NUMS, (dn - lineId).entries.joinToString("\n") { (k, v) -> "N1|" + b64(k) + "|" + b64(v) }.toByteArray(Charsets.US_ASCII), guardUnreadable = true)
            }
            if (activeLineId() == lineId) {
                setActiveLine(next.firstOrNull()?.id)
            }
            v
        }
        removedVault.clear()
    }

    /**
     * 2.2.32: what JMP last said about a line whose number isn't stored: "A" = JMP reports a phone number,
     * "P" = JMP reports none (bare account). Same encryption as the manifest. Missing = not asked yet.
     */
    @Synchronized
    fun phoneMarks(): Map<String, String> =
        read(MARKS)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
            val p = l.split('|'); if (p.size != 3 || p[0] != "M1") return@mapNotNull null
            runCatching { un64(p[1]) to p[2] }.getOrNull()
        }?.toMap() ?: emptyMap()

    @Synchronized
    fun setPhoneMark(lineId: String, mark: String?) {
        val m = phoneMarks().toMutableMap()
        if (store.isUnreadable(MARKS)) return
        if (mark == null) m.remove(lineId) else m[lineId] = mark
        write(MARKS, m.entries.joinToString("\n") { (k, v) -> "M1|" + b64(k) + "|" + v }.toByteArray(Charsets.US_ASCII), guardUnreadable = true)
    }

    /**
     * Lines this phone JOINED from someone else's share code (not made or bought here). Only the owner's phone may stop sharing.
     * Same encryption; a separate file, so the line list format is unchanged. A missing line id = made here.
     */
    @Synchronized
    fun joinedLines(): Set<String> =
        read(JOINED)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
            val p = l.split('|'); if (p.size != 2 || p[0] != "J1") return@mapNotNull null
            runCatching { un64(p[1]) }.getOrNull()
        }?.toSet() ?: emptySet()

    /**
     * Where each line came from, as recorded from 2.2.40 on: "C" = made, bought or signed in on this phone, "J" = joined from a
     * share code. A line with no record (added by 2.2.39 or older) is of unknown origin. Separate file, same encryption.
     */
    @Synchronized
    fun origins(): Map<String, String> =
        read(ORIGIN)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
            val p = l.split('|'); if (p.size != 3 || p[0] != "O1" || p[2] !in setOf(ORIGIN_CREATED, ORIGIN_JOINED)) return@mapNotNull null
            runCatching { un64(p[1]) to p[2] }.getOrNull()
        }?.toMap() ?: emptyMap()

    /** Records the origin once. An origin already recorded is never changed. */
    @Synchronized
    fun setOriginIfUnknown(lineId: String, origin: String) {
        val cur = origins()
        if (store.isUnreadable(ORIGIN)) return
        if (lineId in cur || origin !in setOf(ORIGIN_CREATED, ORIGIN_JOINED)) return
        write(ORIGIN, (cur + (lineId to origin)).entries.joinToString("\n") { (k, v) -> "O1|" + b64(k) + "|" + v }.toByteArray(Charsets.US_ASCII), guardUnreadable = true)
    }

    /** True if [lineId] was not recorded as made on this phone: joined from a code, or of unknown origin (added before 2.2.40). */
    @Synchronized
    fun originNotCreated(lineId: String): Boolean = lineId in joinedLines() || origins()[lineId] != ORIGIN_CREATED

    @Synchronized
    fun setJoined(lineId: String, joined: Boolean) {
        val cur = joinedLines()
        if (store.isUnreadable(JOINED)) return
        val next = if (joined) cur + lineId else cur - lineId
        if (next != cur) write(JOINED, next.joinToString("\n") { "J1|" + b64(it) }.toByteArray(Charsets.US_ASCII), guardUnreadable = true)
    }

    /**
     * Stop sharing, last step: the line's new password in BOTH places that hold it (the list and the line's own vault), list first.
     * If the app dies between the two, the pending password change still in the line's vault repeats this on the next start.
     */
    fun setPassword(lineId: String, password: String) {
        val acc = synchronized(this) {
            val cur = lines()
            if (store.isUnreadable(LINES)) return
            val line = cur.firstOrNull { it.id == lineId } ?: return
            JmpAccount(line.account.jid, password)
        }
        vaultFor(lineId).saveAccount(acc)   // the line's own vault is what signs in and what the share code reads: first (outside manifest lock)
        synchronized(this) {
            val cur = lines()
            if (store.isUnreadable(LINES)) return
            if (cur.none { it.id == lineId }) return
            saveLines(cur.map { if (it.id == lineId) it.copy(account = acc) else it })
        }
    }

    /** The line's current sign-in as the line's own vault holds it (the list copy can be older after a failed save). */
    @Synchronized
    fun currentAccount(lineId: String): JmpAccount? = vaultFor(lineId).account() ?: lines().firstOrNull { it.id == lineId }?.account

    /** Share code input for [lineId]: always the vault's password, never an older list copy. */
    @Synchronized
    fun shareInvite(lineId: String): SharedLineInvite? {
        val line = lines().firstOrNull { it.id == lineId } ?: return null
        val acc = vaultFor(lineId).account() ?: line.account
        return SharedLineInvite(acc.bareJid, acc.password, line.number, line.label)
    }

    /** Repairs the list copy from the line's vault if they differ (a save that failed earlier). True if it changed. */
    @Synchronized
    fun syncListPassword(lineId: String): Boolean {
        val cur = lines()
        if (store.isUnreadable(LINES)) return false
        val line = cur.firstOrNull { it.id == lineId } ?: return false
        val acc = vaultFor(lineId).account() ?: return false
        if (!acc.bareJid.equals(line.account.bareJid, ignoreCase = true) || acc.password == line.account.password) return false
        saveLines(cur.map { if (it.id == lineId) it.copy(account = JmpAccount(line.account.jid, acc.password)) else it })
        return true
    }

    /** 2.2.32: discovered phone number for a line (only fills, never clears). */
    @Synchronized
    fun discoveredNumbers(): Map<String, String> =
        read(NUMS)?.toString(Charsets.US_ASCII)?.lineSequence()?.mapNotNull { l ->
            val p = l.split('|'); if (p.size != 3 || p[0] != "N1") return@mapNotNull null
            runCatching { un64(p[1]) to un64(p[2]) }.getOrNull()
        }?.toMap() ?: emptyMap()

    @Synchronized
    fun saveDiscoveredNumber(lineId: String, number: String) {
        if (number.isBlank()) return
        val cur = discoveredNumbers()
        if (store.isUnreadable(NUMS)) return
        val m = cur + (lineId to number)
        write(NUMS, m.entries.joinToString("\n") { (k, v) -> "N1|" + b64(k) + "|" + b64(v) }.toByteArray(Charsets.US_ASCII), guardUnreadable = true)
    }

    fun activeLineId(): String? = read(ACTIVE)?.toString(Charsets.US_ASCII)?.takeIf { it.isNotBlank() }

    fun setActiveLine(lineId: String?) {
        if (lineId.isNullOrBlank()) store.deleteAsync(ACTIVE)
        else store.writeAsync(ACTIVE, lineId.toByteArray(Charsets.US_ASCII), guardUnreadable = false)
    }

    companion object {
        const val PRIMARY_ID = "primary"
        const val LINES = "jmp-lines.v1"
        const val ACTIVE = "jmp-active-line.v1"
        const val MARKS = "jmp-phone-marks.v1"
        const val NUMS = "jmp-phone-numbers.v1"
        const val JOINED = "jmp-joined-lines.v1"
        const val ORIGIN = "jmp-line-origin.v1"
        const val ORIGIN_CREATED = "C"
        const val ORIGIN_JOINED = "J"
        const val MARK_ACTIVE = "A"
        const val MARK_PENDING = "P"
    }
}

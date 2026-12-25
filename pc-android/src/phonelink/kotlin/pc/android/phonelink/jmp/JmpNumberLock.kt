package pc.android.phonelink.jmp

import pc.identity.SeedWrapper
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * 2.2.30: Number Lock (JMP port-out PIN) logic and local Keystore-wrapped persistence.
 *
 * Matches JMP's server implementation (sgx-jmp/sgx_jmp.rb & forms/set_port_out_pin.rb):
 * - Ad-hoc command node: "set-port-out-pin" ([JmpNodes.PORT_OUT_PIN])
 * - Form fields: "pin" and "confirm_pin" (required, regex /\A[\w\d]{4,10}\Z/, 4–10 alphanumeric chars)
 * - JMP does NOT support clearing/removing a port-out PIN once set (empty or <4 chars fails server validation
 *   and there is no clear/remove command). Only setting or rotating the PIN is supported on JMP.
 * - PIN is NEVER logged anywhere.
 */
data class JmpNumberLockState(
    val jid: String,
    val locked: Boolean,
    val pin: String,
    val updatedAtMs: Long,
)

sealed class NumberLockResult {
    /** [saveNote] is set when JMP accepted the PIN but saving it on this phone failed (show the PIN so the user can copy it). */
    data class Locked(val state: JmpNumberLockState, val saveNote: String? = null) : NumberLockResult()
    data class Failed(val message: String) : NumberLockResult()
}

object JmpNumberLock {
    /** Unambiguous uppercase alphanumeric alphabet (32 chars); satisfies JMP's /\A[\w\d]{4,10}\Z/. */
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val PIN_LENGTH = 8
    private val VALID_PIN = Regex("""^[A-Za-z0-9_]{4,10}$""")
    private val rng = SecureRandom()

    /** Generates a random alphanumeric PIN using SecureRandom (never kotlin.random.Random). */
    fun generatePin(length: Int = PIN_LENGTH, random: SecureRandom = rng): String {
        require(length in 4..10) { "PIN length must be 4..10" }
        val chars = CharArray(length) { ALPHABET[random.nextInt(ALPHABET.length)] }
        return String(chars)
    }

    fun isValidPin(pin: String): Boolean = VALID_PIN.matches(pin)

    /**
     * Submits JMP's two-step XEP-0050 "set-port-out-pin" command with [pin].
     * Returns null on confirmed server success (COMPLETED with no error notes), or a short plain-English error.
     * Never includes [pin] in any returned error or log.
     */
    suspend fun submitPin(
        pin: String,
        runCommand: suspend (prev: CommandStep?, action: CmdAction?, values: Map<String, List<String>>) -> CommandStep,
    ): String? {
        if (!isValidPin(pin)) return "Invalid PIN format."
        return try {
            val step1 = runCommand(null, null, emptyMap())
            if (step1.status == CmdStatus.CANCELED) {
                return step1.notes.firstOrNull { it.text.isNotBlank() }?.text ?: "JMP canceled Number Lock."
            }
            if (step1.done) {
                val err = step1.notes.firstOrNull { it.type == "error" && it.text.isNotBlank() }?.text
                return err ?: "JMP did not show the PIN form."
            }
            val action = step1.primary ?: CmdAction.COMPLETE
            val step2 = runCommand(step1, action, mapOf("pin" to listOf(pin), "confirm_pin" to listOf(pin)))
            val errNote = step2.notes.firstOrNull { it.type == "error" && it.text.isNotBlank() }?.text
            when {
                errNote != null -> errNote
                step2.status == CmdStatus.COMPLETED -> null
                step2.status == CmdStatus.CANCELED -> step2.notes.firstOrNull { it.text.isNotBlank() }?.text ?: "JMP canceled Number Lock."
                else -> "JMP did not confirm Number Lock."
            }
        } catch (e: Exception) {
            pc.android.phonelink.jmpCommandError(e, JmpNodes.PORT_OUT_PIN)
        }
    }

    /**
     * Generates a fresh SecureRandom PIN, submits it to JMP, and persists it to [store] ONLY after JMP confirms success.
     */
    suspend fun enableOrRotate(
        jid: String,
        store: JmpNumberLockStore,
        runCommand: suspend (prev: CommandStep?, action: CmdAction?, values: Map<String, List<String>>) -> CommandStep,
        random: SecureRandom = rng,
        clock: () -> Long = { System.currentTimeMillis() },
    ): NumberLockResult {
        val pin = generatePin(PIN_LENGTH, random)
        val err = submitPin(pin, runCommand)
        if (err != null) return NumberLockResult.Failed(err)
        val state = JmpNumberLockState(jid = jid.lowercase(), locked = true, pin = pin, updatedAtMs = clock())
        // 2.2.30 HOSS N-L2: JMP already accepted the PIN; a local write failure must not throw and lose it.
        val saved = try {
            store.put(state)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        return NumberLockResult.Locked(state, if (saved) null else pc.android.phonelink.PhoneLinkCopy.NUMLOCK_SAVE_FAILED)
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

    fun encode(items: List<JmpNumberLockState>): String = items.joinToString("\n") { s ->
        listOf("NL1", b64(s.jid.lowercase()), if (s.locked) "1" else "0", b64(s.pin), s.updatedAtMs.toString()).joinToString("|")
    }

    fun decode(raw: String?): List<JmpNumberLockState> = raw.orEmpty().lineSequence().mapNotNull { line ->
        val p = line.split('|')
        if (p.size != 5 || p[0] != "NL1") return@mapNotNull null
        runCatching {
            val jid = un64(p[1]).lowercase()
            val locked = p[2] == "1"
            val pin = un64(p[3])
            val ts = p[4].toLong()
            if (jid.isBlank() || (locked && !isValidPin(pin))) null else JmpNumberLockState(jid, locked, pin, ts)
        }.getOrNull()
    }.distinctBy { it.jid }.toList()
}

/** Local Keystore-wrapped file in noBackupFilesDir (never in backups, device transfer, or logs). */
class JmpNumberLockStore(private val dir: File, private val wrapper: SeedWrapper) {
    private val store = VaultFileStore(dir, wrapper, asyncWrites = false)

    fun loadAll(): List<JmpNumberLockState> = store.read(FILE)?.let { JmpNumberLock.decode(String(it, Charsets.UTF_8)) } ?: emptyList()

    fun get(jid: String?): JmpNumberLockState? {
        if (jid.isNullOrBlank()) return null
        val key = jid.lowercase()
        return loadAll().firstOrNull { it.jid == key }
    }

    fun put(state: JmpNumberLockState) {
        val cur = store.readChecked(FILE)
        if (cur is VaultFileStore.ReadResult.Failed) throw IllegalStateException("Refusing to overwrite unreadable number lock file")
        val list = (cur as? VaultFileStore.ReadResult.Ok)?.bytes?.let { JmpNumberLock.decode(String(it, Charsets.UTF_8)) } ?: emptyList()
        val next = list.filterNot { it.jid == state.jid.lowercase() } + state.copy(jid = state.jid.lowercase())
        store.writeSync(FILE, JmpNumberLock.encode(next).toByteArray(Charsets.UTF_8), guardUnreadable = true)
    }

    companion object { const val FILE = "jmp-number-lock.v1" }
}

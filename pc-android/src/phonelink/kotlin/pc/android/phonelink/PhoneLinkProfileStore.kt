package pc.android.phonelink

import pc.android.phonelink.jmp.VaultFileStore
import pc.identity.SeedWrapper
import java.io.File
import java.util.Base64

/**
 * KeyLine 2.2.31: Encrypted persistent profile for Phone Link name & email.
 * Stored Keystore-wrapped in noBackupFilesDir so the user only ever types their name and email once,
 * and they always preload across browsing, back navigation, flow resets, and app restarts.
 * Never logged, never included in backups.
 */
data class PhoneLinkProfile(
    val name: String = "",
    val email: String = "",
)

class PhoneLinkProfileStore(
    private val dir: File,
    private val wrapper: SeedWrapper,
    asyncWrites: Boolean = false,
    executor: java.util.concurrent.ExecutorService? = null,
) {
    private val store = VaultFileStore(dir, wrapper, asyncWrites, executor)

    fun load(): PhoneLinkProfile {
        val bytes = store.read(FILE) ?: return PhoneLinkProfile()
        return runCatching { decode(String(bytes, Charsets.UTF_8)) }.getOrDefault(PhoneLinkProfile())
    }

    fun save(profile: PhoneLinkProfile) {
        val clean = PhoneLinkProfile(
            name = profile.name.replace("\n", " ").replace("\r", "").take(60),
            email = profile.email.replace("\n", "").replace("\r", "").take(120),
        )
        store.writeAsync(FILE, encode(clean).toByteArray(Charsets.UTF_8), guardUnreadable = true)
    }

    /** 2.2.31 HOSS note: "Clear saved details" forgets the saved name and email (deletes the encrypted file). */
    fun clear() {
        store.deleteSync(FILE)
    }

    fun flush(timeoutMs: Long = 10_000L) = store.flush(timeoutMs)

    companion object {
        private const val FILE = "profile.enc"
        private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
        private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

        internal fun encode(p: PhoneLinkProfile): String = "PLP1|" + b64(p.name) + "|" + b64(p.email)

        internal fun decode(raw: String): PhoneLinkProfile {
            val parts = raw.split("|")
            if (parts.size != 3 || parts[0] != "PLP1") return PhoneLinkProfile()
            return PhoneLinkProfile(
                name = runCatching { un64(parts[1]) }.getOrDefault("").take(60),
                email = runCatching { un64(parts[2]) }.getOrDefault("").take(120),
            )
        }
    }
}

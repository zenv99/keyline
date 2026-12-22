package pc.android.phonelink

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

class PhoneLinkProfileStore(private val dir: File, private val wrapper: SeedWrapper) {
    private val file get() = File(dir, FILE)

    fun load(): PhoneLinkProfile {
        val f = file.takeIf { it.exists() } ?: return PhoneLinkProfile()
        return runCatching {
            val raw = String(wrapper.unwrap(f.readBytes()), Charsets.UTF_8)
            decode(raw)
        }.getOrDefault(PhoneLinkProfile())
    }

    fun save(profile: PhoneLinkProfile) {
        val clean = PhoneLinkProfile(
            name = profile.name.replace("\n", " ").replace("\r", "").take(60),
            email = profile.email.replace("\n", "").replace("\r", "").take(120),
        )
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeBytes(wrapper.wrap(encode(clean).toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file)) {
            file.writeBytes(tmp.readBytes())
            tmp.delete()
        }
    }

    /** 2.2.31 HOSS note: "Clear saved details" forgets the saved name and email (deletes the encrypted file). */
    fun clear() {
        runCatching { file.delete() }
        runCatching { File(dir, "$FILE.tmp").delete() }
    }

    companion object {
        private const val FILE = "profile.enc"
        private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
        private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

        internal fun encode(p: PhoneLinkProfile): String = "PLP1|${b64(p.name)}|${b64(p.email)}"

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

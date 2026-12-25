package pc.android.phonelink.jmp

import pc.identity.SeedWrapper
import java.io.File
import java.util.Base64

/** One phone number saved (starred) by the user in the My Number picker, stored only on this phone. */
data class JmpFavorite(val tel: JmpTel, val savedAtMs: Long)

/**
 * Favorite / saved phone numbers in My Number search and picker results:
 * - Toggling adds or removes by E.164.
 * - Ordered most recently favorited first.
 * - Pinned to the top of any matching search or area-code list.
 */
object JmpFavorites {
    fun isFavorite(list: List<JmpFavorite>, e164: String): Boolean = list.any { it.tel.e164 == e164 }

    fun toggle(list: List<JmpFavorite>, tel: JmpTel, nowMs: Long): List<JmpFavorite> =
        if (isFavorite(list, tel.e164)) list.filterNot { it.tel.e164 == tel.e164 }
        else (list + JmpFavorite(tel, nowMs)).sortedByDescending { it.savedAtMs }

    fun remove(list: List<JmpFavorite>, e164: String): List<JmpFavorite> = list.filterNot { it.tel.e164 == e164 }

    /**
     * 2.2.26: checks each unchecked favorite via [checkAvailability] (true=listed, false=confirmed gone, null=offline/indeterminate).
     * Returns E.164s confirmed unavailable (false) so callers prune only confirmed-gone numbers and keep offline/indeterminate ones.
     */
    fun findUnavailable(
        list: List<JmpFavorite>,
        alreadyChecked: MutableSet<String>,
        checkAvailability: (String) -> Boolean?,
    ): List<String> {
        val gone = mutableListOf<String>()
        for (f in list) {
            val e164 = f.tel.e164
            if (!alreadyChecked.add(e164)) continue
            if (checkAvailability(e164) == false) gone.add(e164)
        }
        return gone
    }

    /** Pins favorited numbers that appear in [results] to the top (most recently favorited first). */
    fun pinToTop(results: List<JmpTel>, favorites: List<JmpFavorite>): List<JmpTel> {
        if (favorites.isEmpty() || results.isEmpty()) return results
        val byE164 = results.associateBy { it.e164 }
        val pinned = favorites.sortedByDescending { it.savedAtMs }.mapNotNull { byE164[it.tel.e164] }
        if (pinned.isEmpty()) return results
        val pinnedSet = pinned.mapTo(HashSet()) { it.e164 }
        return pinned + results.filterNot { it.e164 in pinnedSet }
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

    fun encode(list: List<JmpFavorite>): String = list.sortedByDescending { it.savedAtMs }.joinToString("\n") { f ->
        listOf("JF1", b64(f.tel.e164), b64(f.tel.pretty), b64(f.tel.place), b64(f.tel.extra), f.savedAtMs.toString()).joinToString("|")
    }

    fun decode(s: String?): List<JmpFavorite> = s.orEmpty().lineSequence().mapNotNull { line ->
        val p = line.split('|'); if (p.size != 6 || p[0] != "JF1") return@mapNotNull null
        runCatching { JmpFavorite(JmpTel(un64(p[1]), un64(p[2]), un64(p[3]), un64(p[4])), p[5].toLong()) }.getOrNull()
    }.distinctBy { it.tel.e164 }.sortedByDescending { it.savedAtMs }.toList()
}

/** Local Keystore-wrapped file in noBackupFilesDir (separate from phonelink.v1 and chat DB). */
class JmpFavoritesStore(
    private val dir: File,
    private val wrapper: SeedWrapper,
    asyncWrites: Boolean = false,
    executor: java.util.concurrent.ExecutorService? = null,
) {
    private val store = VaultFileStore(dir, wrapper, asyncWrites, executor)

    fun load(): List<JmpFavorite> = store.read(FILE)?.let { JmpFavorites.decode(String(it, Charsets.UTF_8)) } ?: emptyList()

    fun save(list: List<JmpFavorite>) {
        store.writeAsync(FILE, JmpFavorites.encode(list).toByteArray(Charsets.UTF_8), guardUnreadable = true)
    }

    fun toggle(tel: JmpTel, nowMs: Long = System.currentTimeMillis()): List<JmpFavorite> {
        val cur = store.readChecked(FILE)
        if (cur is VaultFileStore.ReadResult.Failed) return emptyList()
        val list = (cur as? VaultFileStore.ReadResult.Ok)?.bytes?.let { JmpFavorites.decode(String(it, Charsets.UTF_8)) } ?: emptyList()
        return JmpFavorites.toggle(list, tel, nowMs).also { save(it) }
    }

    fun remove(e164: String): List<JmpFavorite> {
        val cur = store.readChecked(FILE)
        if (cur is VaultFileStore.ReadResult.Failed) return emptyList()
        val list = (cur as? VaultFileStore.ReadResult.Ok)?.bytes?.let { JmpFavorites.decode(String(it, Charsets.UTF_8)) } ?: emptyList()
        return JmpFavorites.remove(list, e164).also { save(it) }
    }

    fun flush(timeoutMs: Long = 10_000L) = store.flush(timeoutMs)

    companion object { const val FILE = "jmp-favorites.v1" }
}

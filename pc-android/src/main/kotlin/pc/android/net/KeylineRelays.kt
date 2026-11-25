package pc.android.net

import kotlinx.serialization.json.*
import pc.android.UsernameDirectory
import pc.discovery.Directory
import pc.discovery.RelayClient
import pc.discovery.RelayException
import pc.identity.NostrEvent
import pc.identity.Username
import pc.identity.UsernameResolver
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Public directory relays for @usernames (Zen's OK, 24 Nov 2026 22:02 WITA). Relays are untrusted storage: every record is verified on the phone. */
object KeylineRelays {
    /**
     * Checked from the build box on 24 Nov 2026 ~22:05 WITA with NIP-11 plus a read-only REQ -> EOSE (nothing published):
     * nos.lol, relay.primal.net, offchain.pub answered. relay.damus.io answered NIP-11 but refused the websocket (HTTP 503)
     * at that moment: UNCONFIRMED, kept as a fourth because a publish only needs one ack.
     */
    val DEFAULT = listOf("wss://nos.lol", "wss://relay.primal.net", "wss://offchain.pub", "wss://relay.damus.io")
    fun effective(configured: List<String>): List<String> = configured.ifEmpty { DEFAULT }
}

/** One relay session. Seam for tests; the real one is [RelayClient]. */
interface RelaySession : AutoCloseable {
    fun publish(ev: NostrEvent): Boolean
    fun query(filter: JsonObject): List<NostrEvent>
}

/**
 * Username directory over several Nostr relays, in parallel. [socksPort] set = every connection goes through that local Tor
 * SOCKS port and there is NO direct fallback (that would expose the IP the user asked to hide).
 * Each relay gets [attempts] tries with exponential backoff; the whole call is capped by [deadlineMs] so the caller never hangs.
 * publish = number of relays that acked OK true (>= 1 is success). lookup = all relays merged, newest valid signed claim per key wins.
 */
class RelayUsernameDirectory(
    private val urls: List<String>, private val socksPort: Int?,
    private val attempts: Int = 2, private val backoffMs: Long = 1_000,
    private val deadlineMs: Long = if (socksPort != null) 90_000 else 40_000,
    private val connect: (url: String, socks: Int?) -> RelaySession = { u, s -> RealSession(RelayClient(u, s, timeoutMs = if (s != null) 45_000 else 15_000)) },
) : UsernameDirectory {
    override val relayCount get() = urls.size

    private class RealSession(private val c: RelayClient) : RelaySession {
        override fun publish(ev: NostrEvent): Boolean = c.publish(ev).let { it.accepted || it.message.startsWith("duplicate:") }
        override fun query(filter: JsonObject): List<NostrEvent> = c.query(filter)
        override fun close() = c.close()
    }

    private fun <T : Any> eachRelay(block: (RelaySession) -> T): List<T> {
        if (urls.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(urls.size.coerceAtMost(6))
        try {
            val tasks = urls.map { url -> Callable<T?> {
                var wait = backoffMs
                repeat(attempts) { i ->
                    if (Thread.currentThread().isInterrupted) return@Callable null
                    val r = runCatching { connect(url, socksPort).use(block) }.getOrNull()
                    if (r != null) return@Callable r
                    if (i < attempts - 1) runCatching { Thread.sleep(wait) }.onFailure { return@Callable null }; wait *= 2
                }
                null
            } }
            return pool.invokeAll(tasks, deadlineMs, TimeUnit.MILLISECONDS).mapNotNull { f -> runCatching { f.get() }.getOrNull() }
        } finally { pool.shutdownNow() }
    }

    override fun publish(ev: NostrEvent): Int = eachRelay { s -> s.publish(ev) }.count { it }

    override fun lookup(name: String, now: Long): UsernameResolver.Result {
        val u = Username.normalize(name)
        val exact = filter("#d", "pc-user:$u"); val look = filter("#t", "pc-uskel:" + Username.skeleton(u))
        val got = eachRelay { s -> s.query(exact) to s.query(look) }
        if (got.isEmpty()) throw RelayException("no directory relay answered")
        return Directory.resolveUsernameEvents(u, got.flatMap { it.first }, got.flatMap { it.second }, now)
    }

    override fun query(filters: List<JsonObject>): List<NostrEvent>? {
        val got = eachRelay { s -> filters.flatMap { s.query(it) } }
        if (got.isEmpty()) return null
        return got.flatten().distinctBy { it.id }
    }

    private fun filter(tag: String, v: String) = buildJsonObject {
        putJsonArray("kinds") { add(NostrEvent.KIND_APP_DATA) }; putJsonArray(tag) { add(v) }; put("limit", 50)
    }
}

package pc.android

import android.content.Context
import androidx.work.*
import pc.discovery.RelayClient
import pc.identity.NostrEvent
import pc.identity.Time
import java.io.File

/**
 * One-shot reachability publish, only when explicitly invoked (app open / user action).
 * Periodic polling was removed: there is no WorkManager schedule and no periodic wake.
 * No relays configured (the default) → nothing is sent anywhere.
 */
class HeartbeatWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val repo = repoFactory(applicationContext); val s = repo.load() ?: return Result.success(workDataOf("status" to "no-identity"))
        val st = repo.settings(); val now = System.currentTimeMillis() / 1000
        if (st.relays.isEmpty()) return done(repo, now, "skipped: no relays configured")
        if (st.contactAddress == null) return done(repo, now, "skipped: no contact address yet")
        val last = st.lastHeartbeatAt
        if (last != null && st.lastHeartbeatResult?.startsWith("ok") == true && now - last < Time.HEARTBEAT_INTERVAL - 7 * Time.DAY) return Result.success(workDataOf("status" to "not-due"))
        val events = repo.recordsToPublish(s, now) ?: return done(repo, now, "skipped: nothing to publish")
        var ok = 0
        for (url in st.relays) runCatching { publisher(url, st.socksPort, events) }.onSuccess { if (it) ok++ }
        return if (ok > 0) done(repo, now, "ok: $ok/${st.relays.size} relays") else { repo.saveSettings(repo.settings().copy(lastHeartbeatResult = "failed: 0/${st.relays.size} relays")); Result.retry() }
    }
    private fun done(repo: IdentityRepository, now: Long, status: String): Result {
        repo.saveSettings(repo.settings().copy(lastHeartbeatAt = if (status.startsWith("ok")) now else repo.settings().lastHeartbeatAt, lastHeartbeatResult = status))
        return Result.success(workDataOf("status" to status))
    }

    companion object {
        const val NAME = "pc-heartbeat"
        @JvmStatic var repoFactory: (Context) -> IdentityRepository = { IdentityRepository(File(it.noBackupFilesDir, "pc-identity"), PrivateNumberActivity.wrapperFactory(it)) }
        /** Returns true if every event was accepted by that relay. */
        @JvmStatic var publisher: (url: String, socks: Int?, events: List<NostrEvent>) -> Boolean = { url, socks, events ->
            RelayClient(url, socks, timeoutMs = 60_000).use { r -> events.all { r.publish(it).accepted } }
        }
        /** Cancels any leftover periodic work from older builds. Does not schedule a replacement. */
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
        }
    }
}

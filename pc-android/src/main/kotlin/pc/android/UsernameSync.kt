package pc.android

import android.content.Context
import androidx.work.*
import pc.android.net.KeylineRelays
import pc.android.net.RelayUsernameDirectory
import pc.identity.Time
import java.util.concurrent.TimeUnit

/**
 * Glue between the app and the username directory. Publishing happens only while the profile is Public (Anonymous promises
 * "People reach you only with your QR code or invite link"). All calls block on the network: run them on Dispatchers.IO.
 */
object UsernameSync {
    /** Renew the claim when it is older than this (claims live 35 days). */
    const val RENEW_AFTER = 20 * Time.DAY

    /** Search-to-connect over the same relays and route (Tor when on) as the username directory. */
    fun search(repo: IdentityRepository): pc.discovery.KeylineSearch { val d = directory(repo); return pc.discovery.KeylineSearch({ f -> d.query(f) }) }

    fun directory(repo: IdentityRepository): UsernameDirectory {
        // Unit tests (Robolectric) must never reach the public relays: a test run once published throwaway claims for
        // "@zen.357" on every run (25 Nov 2026 bug). Tests inject a fake directory instead.
        if (underUnitTest) return RelayUsernameDirectory(emptyList(), null)
        val st = repo.settings()
        return RelayUsernameDirectory(KeylineRelays.effective(st.relays), st.socksPort)
    }
    private val underUnitTest: Boolean by lazy { runCatching { android.os.Build.FINGERPRINT == "robolectric" }.getOrDefault(false) }

    /** What the user sees about being findable. Updated by every sync / change. */
    sealed class Status {
        object Unknown : Status()
        object Anonymous : Status()
        object Working : Status()
        /** Claim confirmed on [relays] relays and this key owns the name. */
        data class Discoverable(val name: String, val relays: Int) : Status()
        /** Another key claimed [name] earlier: people who search for it find them, not you. */
        data class Taken(val name: String) : Status()
        /** No username chosen yet (or the shown handle isn't a valid username). */
        object NoName : Status()
        /** Couldn't publish (offline, Tor not running, relays refused). Retried automatically and with [retry]. */
        data class Failed(val name: String?, val why: String) : Status()
    }
    val status = kotlinx.coroutines.flow.MutableStateFlow<Status>(Status.Unknown)
    @Volatile private var lastArgs: (() -> Unit)? = null
    /** Runs the last sync again (Retry button). Blocking network: call off the UI thread. */
    fun retry() { lastArgs?.invoke() }

    /** Stores the messaging Tor SOCKS port (null = Tor off) so background retries use the same route as the app. */
    fun setSocksPort(repo: IdentityRepository, port: Int?) { if (repo.settings().socksPort != port) repo.saveSettings(repo.settings().copy(socksPort = port)) }

    /**
     * App open / profile switched to Public: flush the outbox, claim [handle] if no name was ever claimed (onboarding), and
     * renew a claim that is getting old. Anything that fails stays queued and a one-shot retry is scheduled.
     */
    fun onAppOpen(ctx: Context?, repo: IdentityRepository, publicProfile: Boolean, handle: String?, now: Long = System.currentTimeMillis() / 1000,
                  contactLink: String? = null, dirFactory: (IdentityRepository) -> UsernameDirectory = ::directory) {
        lastArgs = { onAppOpen(ctx, repo, publicProfile, handle, System.currentTimeMillis() / 1000, contactLink, dirFactory) }
        val s = repo.load() ?: return
        if (!publicProfile) {
            status.value = Status.Anonymous
            // Switched to Anonymous after being listed: publish a newer record with no link so search stops offering it.
            val last = repo.listing()
            if (last != null && last.link.isNotEmpty()) repo.publishListing(s, dirFactory(repo), "", now)
            return
        }
        status.value = Status.Working
        val dir = dirFactory(repo)
        repo.flushOutbox(dir)
        if (!contactLink.isNullOrBlank()) {
            val last = repo.listing()
            if (last == null || last.link != contactLink || now - last.publishedAt >= RENEW_AFTER) repo.publishListing(s, dir, contactLink, now)
        }
        if (repo.settings().username == null && handle != null) repo.ensureUsername(s, handle, dir)
        val cur = repo.settings().username
        status.value = when {
            cur == null -> handle?.let { h -> (pc.identity.Username.check(h) as? pc.identity.Username.Check.Ok)?.name }
                ?.let { n -> runCatching { dir.lookup(n, now) }.getOrNull()?.takeIf { it.claimants.isNotEmpty() || it.reservedUntil != null }?.let { Status.Taken(n) } }
                ?: Status.NoName
            else -> confirmPublished(repo, s, dir, cur.username, now)
        }
        if (ctx != null && repo.outbox().isNotEmpty()) scheduleRetry(ctx)
    }

    /**
     * Every app open while Public: re-publish (renew) the current claim so it is on the relays even if it was set while
     * Anonymous, a relay dropped it, or an earlier publish failed; then check who owns the name.
     */
    private fun confirmPublished(repo: IdentityRepository, s: IdentityRepository.State, dir: UsernameDirectory, name: String, now: Long): Status {
        val before = runCatching { dir.lookup(name, now) }.getOrNull()
        if (before != null && before.winner != null && !before.ownedBy(s.publicKey)) return Status.Taken(name)
        val acks = repo.publishCurrentUsernameAcks(s, dir, now) ?: return Status.NoName
        return when {
            acks >= repo.requiredAcks(dir) -> Status.Discoverable(name, acks)
            acks > 0 -> Status.Failed(name, "Only $acks directory server confirmed @$name. Keyline keeps retrying.")
            else -> Status.Failed(name, "Couldn't reach the directory servers. Check your connection (and Tor, if it's on). Keyline keeps retrying.")
        }
    }

    /** One-shot retry when the network is up, exponential backoff. Not periodic: nothing runs once the queue is empty. */
    fun scheduleRetry(ctx: Context) = runCatching {
        val req = OneTimeWorkRequestBuilder<UsernameOutboxWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(UsernameOutboxWorker.NAME, ExistingWorkPolicy.KEEP, req)
    }
}

/** Retries queued username claims / releases. Gives up after a few tries; the next app open tries again. */
class UsernameOutboxWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val repo = HeartbeatWorker.repoFactory(applicationContext)
        if (repo.outbox().isEmpty()) return Result.success()
        val left = runCatching { repo.flushOutbox(UsernameSync.directory(repo)) }.getOrDefault(-1)
        return when { left == 0 -> Result.success(); runAttemptCount >= 6 -> Result.success(); else -> Result.retry() }
    }
    companion object { const val NAME = "kl-username-outbox" }
}

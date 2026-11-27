package pc.android.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import org.torproject.jni.TorService
import pc.voice.OnionControl

/**
 * Embedded Tor for private calls: Guardian Project's tor-android (C tor 0.4.8 LTS, F-Droid friendly, no Google services),
 * run in-process as TorService. Gives us a SOCKS port for dialing and a control connection for ephemeral onions.
 * Calls use this instance so they can HOST an onion, which a plain SOCKS proxy can't do. Keyline 1.0.5: with Tor ON (the
 * default) SimpleX messaging also uses this instance's SOCKS port (KeylineTor), instead of needing Orbot.
 */
class EmbeddedTor(private val ctx: Context) {
    @Volatile private var service: TorService? = null
    @Volatile private var bound = false
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) { service = (b as? TorService.LocalBinder)?.service }
        override fun onServiceDisconnected(name: ComponentName?) { service = null }
    }

    @Synchronized fun start() {
        if (bound) return
        writeTorrc()
        bound = ctx.bindService(Intent(ctx, TorService::class.java), conn, Context.BIND_AUTO_CREATE)
    }

    /** True while bound (Tor running or starting). */
    val running: Boolean get() = bound

    /**
     * Keyline 1.1.0: mobile battery options (TorRunPolicy.TORRC: ReducedConnectionPadding, DormantClientTimeout), written to
     * TorService's user torrc before each start. TorService passes it with -f after its own torrc-defaults.
     */
    private fun writeTorrc() = runCatching {
        val f = TorService.getTorrc(ctx)
        if (!f.exists() || f.readText() != pc.security.TorRunPolicy.TORRC) f.writeText(pc.security.TorRunPolicy.TORRC)
    }

    /** Keyline 1.1.0: leave dormant mode now (a call is starting). Harmless if Tor is already active or not running. */
    fun wakeUp() { runCatching { service?.torControlConnection?.signal("ACTIVE") } }
    /** Keyline 2.0: Tor's documented DORMANT signal: no circuit building or directory fetches until ACTIVE or new client activity. */
    fun sleep() { runCatching { service?.torControlConnection?.signal("DORMANT") } }

    fun isReady(): Boolean = runCatching {
        val s = service ?: return false
        s.socksPort > 0 && s.torControlConnection?.getInfo("status/bootstrap-phase")?.contains("PROGRESS=100") == true
    }.getOrDefault(false)

    /** Blocks up to [timeoutMs] for a bootstrapped Tor. */
    fun awaitReady(timeoutMs: Long): Boolean {
        start(); val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) { if (isReady()) return true; Thread.sleep(200) }
        return isReady()
    }

    val socksPort: Int get() = service?.socksPort ?: -1

    // Keyline 1.3.8: publish-before-invite. Tor reports each descriptor upload as an HS_DESC UPLOADED event; we listen on
    // TorService's own control connection (adding HS_DESC to the STATUS_CLIENT events TorService already asks for), so the
    // callee can wait until its per-call onion is actually on the HSDirs before the offer goes out.
    private val addedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()     // onion id -> nanoTime of ADD_ONION
    private val uploadedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()  // onion id -> nanoTime of first UPLOADED
    private val uploadCount = java.util.concurrent.ConcurrentHashMap<String, Int>()  // Keyline 1.0.5: onion id -> UPLOADED events
    private val uploadLock = Object()
    @Volatile private var hsEventsOn: net.freehaven.tor.control.TorControlConnection? = null

    private fun ensureHsEvents(c: net.freehaven.tor.control.TorControlConnection) {
        if (hsEventsOn === c) return
        synchronized(this) {
            if (hsEventsOn === c) return
            c.addRawEventListener { keyword, data -> onTorEvent(keyword, data) }
            c.setEvents(listOf("STATUS_CLIENT", "HS_DESC"))
            hsEventsOn = c
        }
    }

    /** "HS_DESC UPLOADED <id> <auth> <hsdir> ..." (keyword may or may not be repeated at the start of [data]). */
    internal fun onTorEvent(keyword: String?, data: String?) {
        val parts = (data ?: "").trim().split(' ').filter { it.isNotEmpty() }.let { if (it.firstOrNull() == "HS_DESC") it.drop(1) else it }
        if (keyword != "HS_DESC" && (data ?: "").trim().startsWith("HS_DESC").not()) return
        if (parts.size >= 2 && parts[0] == "UPLOADED") {
            uploadedAt.putIfAbsent(parts[1].removeSuffix(".onion"), System.nanoTime())
            uploadCount.merge(parts[1].removeSuffix(".onion"), 1, Int::plus)
            synchronized(uploadLock) { uploadLock.notifyAll() }
        }
    }

    /** ms from ADD_ONION until the first HSDir upload of [onion], waiting up to [timeoutMs]; null on timeout or if events are off. */
    internal fun awaitUpload(onion: String, timeoutMs: Long): Long? {
        val id = onion.removeSuffix(".onion"); val deadline = System.nanoTime() + timeoutMs * 1_000_000
        synchronized(uploadLock) {
            while (true) {
                uploadedAt[id]?.let { up -> return ((up - (addedAt[id] ?: up)) / 1_000_000).coerceAtLeast(0) }
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0 || hsEventsOn == null) return null
                uploadLock.wait(left.coerceAtMost(250))
            }
        }
    }

    fun control(): OnionControl {
        val c = service?.torControlConnection ?: throw java.io.IOException("tor not running")
        runCatching { ensureHsEvents(c) }   // if this fails, awaitPublished returns null and the caller's dial retries cover the gap
        return object : OnionControl {
            override fun addOnion(virtualPort: Int, localPort: Int): String {
                val r = c.addOnion("NEW:ED25519-V3", mapOf(virtualPort to "127.0.0.1:$localPort"), listOf("DiscardPK"))
                val id = r["onionAddress"] ?: r["ServiceID"] ?: r.values.firstOrNull { it.matches(Regex("[a-z2-7]{56}(\\.onion)?")) }
                    ?: throw java.io.IOException("ADD_ONION: no service id")
                addedAt[id.removeSuffix(".onion")] = System.nanoTime()
                return if (id.endsWith(".onion")) id else "$id.onion"
            }
            /** Keyline 1.3.8: real wait for the first HS_DESC UPLOADED of this onion (was: always null). */
            override fun awaitPublished(onion: String, timeoutMs: Long): Long? = awaitUpload(onion, timeoutMs)
            /** Keyline 1.0.5: HSDir uploads so far (TorOnlyCallPolicy waits for several, not just the first). */
            override fun uploadCount(onion: String): Int = if (hsEventsOn == null) -1 else uploadCount[onion.removeSuffix(".onion")] ?: 0
            /** Keyline 1.0.5: SIGNAL NEWNYM; tor's hs_client_purge_state() forgets HSDirs already asked, so a Tor-only redial can ask them again. */
            override fun purgeHsClientState() { runCatching { c.signal("NEWNYM") } }
            override fun delOnion(onion: String) {
                val id = onion.removeSuffix(".onion"); addedAt.remove(id); uploadedAt.remove(id); uploadCount.remove(id)
                runCatching { c.delOnion(id) }
            }
        }
    }

    @Synchronized fun stop() { if (bound) { runCatching { ctx.unbindService(conn) }; bound = false; service = null } }
}

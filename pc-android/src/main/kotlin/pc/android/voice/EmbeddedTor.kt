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
 * SimpleX's own Tor support (SOCKS via Orbot) is for messaging and is left unchanged; calls use this instance so they
 * can HOST an onion, which a plain SOCKS proxy can't do.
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
        bound = ctx.bindService(Intent(ctx, TorService::class.java), conn, Context.BIND_AUTO_CREATE)
    }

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

    fun control(): OnionControl {
        val c = service?.torControlConnection ?: throw java.io.IOException("tor not running")
        return object : OnionControl {
            override fun addOnion(virtualPort: Int, localPort: Int): String {
                val r = c.addOnion("NEW:ED25519-V3", mapOf(virtualPort to "127.0.0.1:$localPort"), listOf("DiscardPK"))
                val id = r["onionAddress"] ?: r["ServiceID"] ?: r.values.firstOrNull { it.matches(Regex("[a-z2-7]{56}(\\.onion)?")) }
                    ?: throw java.io.IOException("ADD_ONION: no service id")
                return if (id.endsWith(".onion")) id else "$id.onion"
            }
            /** Not tracked on Android (TorService owns the event subscription); the caller's dial retries cover the gap. */
            override fun awaitPublished(onion: String, timeoutMs: Long): Long? = null
            override fun delOnion(onion: String) { runCatching { c.delOnion(onion.removeSuffix(".onion")) } }
        }
    }

    @Synchronized fun stop() { if (bound) { runCatching { ctx.unbindService(conn) }; bound = false; service = null } }
}

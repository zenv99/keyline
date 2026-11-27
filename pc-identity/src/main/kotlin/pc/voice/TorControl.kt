package pc.voice

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Minimal Tor control-port client (control-spec): AUTHENTICATE (cookie or none), ADD_ONION, DEL_ONION, GETINFO,
 * HS_DESC events. Same code talks to the embedded tor on Android (tor-android TorService exposes a control port)
 * and to chutney tor on the box. Ephemeral onions only, private key discarded (Flags=DiscardPK): one fresh .onion per call.
 */
/** What a private call needs from a Tor instance (embedded tor-android on phones, chutney tor on the box). */
interface OnionControl {
    /** Fresh ephemeral v3 onion: virtual port -> 127.0.0.1:[localPort]. Returns "xxxx.onion". */
    fun addOnion(virtualPort: Int, localPort: Int): String
    /** ms until the descriptor was uploaded, or null if unknown/timeout (callers then rely on dial retries). */
    fun awaitPublished(onion: String, timeoutMs: Long): Long?
    fun delOnion(onion: String)
    /** Keyline 1.0.5: HSDir uploads seen so far for [onion] (HS_DESC UPLOADED events), or -1 if not tracked. */
    fun uploadCount(onion: String): Int = -1
    /** Keyline 1.0.5: forget HS client state (SIGNAL NEWNYM -> hs_client_purge_state) so a Tor-only dial can re-ask all HSDirs. */
    fun purgeHsClientState() {}
}

class TorControl(host: String, port: Int, private val cookieFile: File? = null, timeoutMs: Int = 10_000) : OnionControl, AutoCloseable {
    private val sock = Socket().apply { connect(InetSocketAddress(host, port), timeoutMs); soTimeout = 0 }
    private val w = OutputStreamWriter(sock.getOutputStream(), Charsets.US_ASCII)
    private val replies = LinkedBlockingQueue<List<String>>()
    private val uploads = java.util.concurrent.ConcurrentHashMap<String, Int>()   // onion id -> HS_DESC UPLOADED count
    private val uploadLock = Object()
    private val reader = thread(isDaemon = true, name = "tor-control") {
        val r = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII)); var cur = mutableListOf<String>()
        try { while (true) { val l = r.readLine() ?: break
            if (l.startsWith("650")) { onEvent(l); continue }
            cur.add(l); if (l.length >= 4 && l[3] == ' ') { replies.put(cur); cur = mutableListOf() } } } catch (_: Exception) {}
    }

    init {
        val auth = cookieFile?.readBytes()?.joinToString("") { "%02X".format(it) }
        cmd(if (auth != null) "AUTHENTICATE $auth" else "AUTHENTICATE")
    }

    @Synchronized fun cmd(c: String, timeoutMs: Long = 15_000): List<String> {
        w.write(c + "\r\n"); w.flush()
        val r = replies.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: throw java.io.IOException("tor control timeout: ${c.substringBefore(' ')}")
        if (!r.last().startsWith("250")) throw java.io.IOException("tor control: ${r.last()}")
        return r
    }

    fun getInfo(key: String): String = cmd("GETINFO $key").first().substringAfter("=")
    fun bootstrapped(): Boolean = getInfo("status/bootstrap-phase").contains("PROGRESS=100")

    /** "650 HS_DESC UPLOADED <id> <auth> <hsdir> ..." */
    private fun onEvent(l: String) {
        val p = l.split(' ')
        if (p.size >= 4 && p[1] == "HS_DESC" && p[2] == "UPLOADED") {
            uploads.merge(p[3].removeSuffix(".onion"), 1, Int::plus)
            synchronized(uploadLock) { uploadLock.notifyAll() }
        }
    }

    override fun addOnion(virtualPort: Int, localPort: Int): String {
        cmd("SETEVENTS HS_DESC")
        val r = cmd("ADD_ONION NEW:ED25519-V3 Flags=DiscardPK Port=$virtualPort,127.0.0.1:$localPort")
        val id = r.first { it.contains("ServiceID=") }.substringAfter("ServiceID=").trim()
        uploads.putIfAbsent(id, 0)
        return "$id.onion"
    }

    override fun uploadCount(onion: String): Int = uploads[onion.removeSuffix(".onion")] ?: 0

    /** ms (from this call) until the first HS_DESC UPLOADED of [onion], or null on timeout. */
    override fun awaitPublished(onion: String, timeoutMs: Long): Long? {
        val id = onion.removeSuffix(".onion"); val t0 = System.nanoTime(); val deadline = t0 + timeoutMs * 1_000_000
        synchronized(uploadLock) {
            while (true) {
                if ((uploads[id] ?: 0) > 0) return (System.nanoTime() - t0) / 1_000_000
                val left = (deadline - System.nanoTime()) / 1_000_000; if (left <= 0) return null
                uploadLock.wait(left.coerceAtMost(250))
            }
        }
    }

    override fun purgeHsClientState() { runCatching { cmd("SIGNAL NEWNYM") } }

    override fun delOnion(onion: String) { uploads.remove(onion.removeSuffix(".onion")); runCatching { cmd("DEL_ONION ${onion.removeSuffix(".onion")}") } }
    override fun close() { runCatching { sock.close() } }
}

package pc.android.bridges.meshcore

import java.io.Closeable
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** Listener for decoded MeshCore companion frames arriving from the radio. */
fun interface MeshCoreFrameListener {
    fun onFrame(payload: ByteArray)
}

/** Transport abstraction for a local MeshCore companion radio (TCP bridge, USB serial, or BLE GATT). */
interface MeshCoreTransport : Closeable {
    fun open(endpoint: String, listener: MeshCoreFrameListener)
    fun sendFrame(payload: ByteArray)
}

fun interface MeshCoreTransportFactory {
    fun create(): MeshCoreTransport
}

/**
 * Local TCP transport for MeshCore companion radio bridges (e.g. 127.0.0.1:4403 or LAN radio host:port).
 * Uses MeshCore's standard '<' / '>' + LE16 length serial framing.
 */
class TcpMeshCoreTransport : MeshCoreTransport {
    @Volatile private var socket: Socket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var readerThread: Thread? = null
    @Volatile private var closed = false

    override fun open(endpoint: String, listener: MeshCoreFrameListener) {
        val parts = endpoint.trim().split(":")
        require(parts.size == 2) { "Use host:port for MeshCore TCP radio." }
        val host = parts[0].trim()
        val port = parts[1].trim().toIntOrNull() ?: error("Invalid MeshCore port.")
        require(port in 1..65535) { "Invalid MeshCore port." }

        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), 5_000)
        socket = sock
        out = sock.getOutputStream()
        closed = false

        val input = DataInputStream(sock.getInputStream())
        readerThread = Thread({
            try {
                while (!closed && !sock.isClosed) {
                    val marker = input.read()
                    if (marker < 0) break
                    if (marker.toByte() != MeshCoreProtocol.FRAME_RADIO_TO_APP) continue
                    val lo = input.read()
                    val hi = input.read()
                    if (lo < 0 || hi < 0) break
                    val len = (lo and 0xFF) or ((hi and 0xFF) shl 8)
                    val buf = ByteArray(len)
                    input.readFully(buf)
                    listener.onFrame(buf)
                }
            } catch (_: Exception) {
                // Socket closed cleanly on disconnect
            }
        }, "kl-meshcore-rx").apply {
            isDaemon = true
            start()
        }
    }

    override fun sendFrame(payload: ByteArray) {
        val stream = out ?: error("MeshCore radio is not connected.")
        val framed = MeshCoreProtocol.encodeStreamFrame(payload)
        synchronized(stream) {
            stream.write(framed)
            stream.flush()
        }
    }

    override fun close() {
        closed = true
        runCatching { socket?.close() }
        socket = null
        out = null
        readerThread = null
    }
}

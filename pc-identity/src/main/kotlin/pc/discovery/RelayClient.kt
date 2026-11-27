package pc.discovery

import kotlinx.serialization.json.*
import okhttp3.*
import pc.identity.NostrEvent
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.*

/** Minimal NIP-01 relay client over OkHttp WebSockets. Optional SOCKS proxy = Tor (hostnames resolved by Tor). */
class RelayClient(val url: String, socksPort: Int? = null, private val timeoutMs: Long = 20_000) : AutoCloseable {
    private val client = OkHttpClient.Builder().apply {
        if (socksPort != null) proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", socksPort)))
        connectTimeout(timeoutMs, TimeUnit.MILLISECONDS); readTimeout(0, TimeUnit.MILLISECONDS)
    }.build()
    private val inbox = LinkedBlockingQueue<JsonArray>()
    private val opened = CountDownLatch(1)
    @Volatile private var failure: Throwable? = null
    private val ws: WebSocket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { opened.countDown() }
        override fun onMessage(webSocket: WebSocket, text: String) { runCatching { inbox.put(Json.parseToJsonElement(text).jsonArray) } }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { failure = t; opened.countDown() }
    })
    init { if (!opened.await(timeoutMs, TimeUnit.MILLISECONDS) || failure != null) throw RelayException("connect failed: $url ${failure?.message ?: "timeout"}") }

    data class PublishResult(val accepted: Boolean, val message: String)

    fun publish(ev: NostrEvent): PublishResult {
        ws.send("[\"EVENT\",${ev.toJson()}]")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val m = inbox.poll(deadline - System.currentTimeMillis(), TimeUnit.MILLISECONDS) ?: throw RelayException("no OK from relay")
            if (m[0].jsonPrimitive.content == "OK" && m[1].jsonPrimitive.content == ev.id)
                return PublishResult(m[2].jsonPrimitive.boolean, m.getOrNull(3)?.jsonPrimitive?.content ?: "")
        }
    }

    fun query(filter: JsonObject): List<NostrEvent> {
        val sub = "q" + System.nanoTime()
        ws.send(buildJsonArray { add("REQ"); add(sub); add(filter) }.toString())
        val out = ArrayList<NostrEvent>(); val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val m = inbox.poll(deadline - System.currentTimeMillis(), TimeUnit.MILLISECONDS) ?: throw RelayException("no EOSE from relay")
            val t = m[0].jsonPrimitive.content
            if (t == "EVENT" && m[1].jsonPrimitive.content == sub) runCatching { out += NostrEvent.parse(m[2].toString()) }
            if ((t == "EOSE" || t == "CLOSED") && m[1].jsonPrimitive.content == sub) break
        }
        ws.send("[\"CLOSE\",\"$sub\"]")
        return out
    }

    override fun close() { ws.close(1000, null); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
}
class RelayException(msg: String) : Exception(msg)

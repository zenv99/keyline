package pc.android.bridges

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.bluebubbles.BlueBubblesHttpClient
import pc.android.bridges.bluebubbles.BlueBubblesHttpResponse
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeResult
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class BlueBubblesConnectorTest {

    private class FakeHttp : BlueBubblesHttpClient {
        var lastProxy: Pair<String, Int>? = null
        var lastPostBody: String? = null
        var getHandler: (String, String, Map<String, String>) -> BlueBubblesHttpResponse = { _, _, _ ->
            BlueBubblesHttpResponse(200, """{"status":200,"data":"pong"}""")
        }
        var postHandler: (String, String) -> BlueBubblesHttpResponse = { _, _ ->
            BlueBubblesHttpResponse(200, """{"status":200,"data":[]}""")
        }

        override suspend fun get(
            baseUrl: String,
            path: String,
            password: String,
            query: Map<String, String>,
            socksProxy: Pair<String, Int>?,
        ): BlueBubblesHttpResponse {
            lastProxy = socksProxy
            return getHandler(path, password, query)
        }

        override suspend fun post(
            baseUrl: String,
            path: String,
            password: String,
            jsonBody: String,
            socksProxy: Pair<String, Int>?,
        ): BlueBubblesHttpResponse {
            lastProxy = socksProxy
            lastPostBody = jsonBody
            return postHandler(path, jsonBody)
        }
    }

    @Test
    fun normalizeServerUrlHandlesValidAndInvalidInputs() {
        assertEquals("https://mac.example.com", BlueBubblesConnector.normalizeServerUrl("mac.example.com/"))
        // 2.2.27: plain http is rejected (https required), except a Tor onion address.
        assertNull(BlueBubblesConnector.normalizeServerUrl("  http://192.168.1.50:1234/  "))
        assertNull(BlueBubblesConnector.normalizeServerUrl("http://mac.example.com"))
        assertEquals("http://abcdefghij234567.onion", BlueBubblesConnector.normalizeServerUrl("http://abcdefghij234567.onion/"))
        assertEquals("https://192.168.1.50:1234", BlueBubblesConnector.normalizeServerUrl("  https://192.168.1.50:1234/  "))
        assertNull(BlueBubblesConnector.normalizeServerUrl(""))
        assertNull(BlueBubblesConnector.normalizeServerUrl("ftp://mac.example.com"))
    }

    @Test
    fun testConnectionSuccessAndErrorMapping() = runTest {
        val http = FakeHttp()
        http.getHandler = { path, pw, _ ->
            when {
                pw != "good-pass" -> BlueBubblesHttpResponse(401, """{"status":401,"message":"Unauthorized"}""")
                path == "/api/v1/ping" -> BlueBubblesHttpResponse(200, """{"status":200,"data":"pong"}""")
                path == "/api/v1/server/info" -> BlueBubblesHttpResponse(200, """{"status":200,"data":{"os_version":"15.2"}}""")
                else -> BlueBubblesHttpResponse(404, "")
            }
        }
        val connector = BlueBubblesConnector(http = http, pollIntervalMs = 0L)

        val ok = connector.testConnection("https://mac.example.com", "good-pass")
        assertTrue(ok is BridgeResult.Ok)
        assertEquals("macOS 15.2", ok.getOrNull())

        val authErr = connector.testConnection("https://mac.example.com", "wrong")
        assertTrue(authErr is BridgeResult.Err)
        assertTrue(authErr.errorOrNull() is BridgeError.AuthFailed)
        assertEquals("Wrong password.", authErr.errorOrNull()?.userMessage)

        http.getHandler = { _, _, _ -> throw IOException("timeout") }
        val netErr = connector.testConnection("https://mac.example.com", "good-pass")
        assertTrue(netErr.errorOrNull() is BridgeError.NetworkUnavailable)
    }

    @Test
    fun connectRequiresTorProxyWhenUseTorProxyIsEnabled() = runTest {
        val http = FakeHttp()
        val connector = BlueBubblesConnector(http = http, pollIntervalMs = 0L)
        val torAccount = BridgeAccount("bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Mac", "https://mac.onion", useTorProxy = true)

        val noProxy = connector.connect(torAccount, "pw", socksProxy = null)
        assertTrue(noProxy.errorOrNull() is BridgeError.ProxyUnavailable)

        val withProxy = connector.connect(torAccount, "pw", socksProxy = "127.0.0.1" to 9050)
        assertTrue(withProxy is BridgeResult.Ok)
        assertEquals("127.0.0.1" to 9050, http.lastProxy)
        assertTrue(connector.state.value is BridgeConnectionState.Connected)
    }

    @Test
    fun listChatsMessagesSendAndPollEvents() = runTest {
        val http = FakeHttp()
        http.postHandler = { path, _ ->
            when (path) {
                "/api/v1/chat/query" -> BlueBubblesHttpResponse(
                    200,
                    """{
                      "status": 200,
                      "data": [
                        {
                          "guid": "iMessage;-;+15551234567",
                          "displayName": "Alex",
                          "chatIdentifier": "+15551234567",
                          "participants": [{"address": "+15551234567"}],
                          "lastMessage": {"text": "See you at 5", "dateCreated": 2000}
                        },
                        {
                          "guid": "iMessage;+;chat999",
                          "displayName": "",
                          "chatIdentifier": "chat999",
                          "participants": [{"address": "+15550001"}, {"address": "+15550002"}],
                          "lastMessage": {"text": "Group ping", "dateCreated": 1000}
                        }
                      ]
                    }""".trimIndent(),
                )
                "/api/v1/message/text" -> BlueBubblesHttpResponse(
                    200,
                    """{"status":200,"data":{"guid":"msg-sent-1","dateCreated":3000}}""",
                )
                else -> BlueBubblesHttpResponse(404, "")
            }
        }
        http.getHandler = { path, _, _ ->
            when {
                path == "/api/v1/ping" -> BlueBubblesHttpResponse(200, """{"status":200,"data":"pong"}""")
                path == "/api/v1/server/info" -> BlueBubblesHttpResponse(200, """{"status":200,"data":{}}""")
                path.endsWith("/message") -> BlueBubblesHttpResponse(
                    200,
                    """{
                      "status": 200,
                      "data": [
                        {"guid": "m-2", "text": "On my way", "dateCreated": 2000, "isFromMe": false, "handle": {"address": "+15551234567"}},
                        {"guid": "m-1", "text": "Hey", "dateCreated": 1000, "isFromMe": true}
                      ]
                    }""".trimIndent(),
                )
                else -> BlueBubblesHttpResponse(404, "")
            }
        }

        val connector = BlueBubblesConnector(http = http, pollIntervalMs = 0L)
        val acc = BridgeAccount("bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Mac", "https://mac.example.com")
        assertTrue(connector.connect(acc, "secret") is BridgeResult.Ok)

        val chats = connector.listChats().getOrNull()
        assertNotNull(chats)
        assertEquals(2, chats!!.size)
        assertEquals("Alex", chats[0].title)
        assertEquals("See you at 5", chats[0].lastMessagePreview)
        assertTrue(chats[1].isGroup)

        val messages = connector.listMessages("iMessage;-;+15551234567").getOrNull()!!
        assertEquals(listOf("m-1", "m-2"), messages.map { it.id })
        assertEquals("Hey", messages[0].body)
        assertTrue(messages[0].isFromMe)
        assertEquals("+15551234567", messages[1].senderLabel)

        val sent = connector.sendMessage("iMessage;-;+15551234567", "Sounds good").getOrNull()!!
        assertEquals("msg-sent-1", sent.id)
        assertEquals("Sounds good", sent.body)
        assertTrue(http.lastPostBody!!.contains("Sounds good"))

        // Verify pollOnce emits ChatUpdated events cleanly
        val collected = mutableListOf<BridgeEvent>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { connector.events.take(2).toList(collected) }
        connector.pollOnce()
        job.join()
        assertTrue(collected.any { it is BridgeEvent.ChatUpdated })
    }
}

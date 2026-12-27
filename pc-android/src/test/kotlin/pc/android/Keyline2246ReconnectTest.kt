package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.JmpConnect
import pc.android.phonelink.jmp.JmpNet
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * My Number recovery after a network change.
 * Zen's 2.2.44 log: each Smack connect failed after about 120 s, then the fallback repeated that Smack connect
 * for another about 120 s before system DNS. The fallback must go straight to system DNS.
 */
class Keyline2246ReconnectTest {
    @Test fun direct_fallback_does_not_repeat_smack_lookup() {
        val logs = mutableListOf<String>()
        val prevLog = JmpConnect.log
        val prevResolve = JmpConnect.systemResolve
        JmpConnect.log = { logs += it }
        JmpConnect.systemResolve = { throw UnknownHostException("no dns") }
        try {
            val started = System.nanoTime()
            try {
                JmpConnect.connectDirect("stream", "jabber.fr", JmpNet(), java.io.IOException("first smack failed"))
                fail("expected failure")
            } catch (e: Exception) {
                assertTrue(e is UnknownHostException || e is java.io.IOException)
            }
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("direct fallback should fail fast when system DNS fails, took ${ms}ms", ms < 5_000)
            assertTrue(logs.any { it.startsWith("stream system-dns failed:") })
            assertFalse("must not start another Smack SRV connect", logs.any { it.contains("srv-connect") })
        } finally {
            JmpConnect.log = prevLog
            JmpConnect.systemResolve = prevResolve
        }
    }

    @Test fun direct_fallback_tries_ipv4_before_ipv6() {
        val seen = mutableListOf<String>()
        val prevLog = JmpConnect.log
        val prevResolve = JmpConnect.systemResolve
        JmpConnect.log = { seen += it }
        JmpConnect.systemResolve = { emptyList() }
        try {
            try {
                JmpConnect.connectDirect("stream", "example.test", JmpNet(), java.io.IOException("first"))
            } catch (_: Exception) {}
        } finally {
            JmpConnect.log = prevLog
            JmpConnect.systemResolve = prevResolve
        }
        val src = java.io.File("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpConnect.kt").readText()
        assertTrue(src.contains("addrs.sortedBy { if (it.address.size == 4) 0 else 1 }"))
    }

    @Test fun transport_uses_direct_fallback_and_does_not_wait_to_close_old_stream() {
        val src = java.io.File("src/phonelink/kotlin/pc/android/phonelink/jmp/SmackJmpTransport.kt").readText()
        assertTrue(src.contains("JmpConnect.connectDirect("))
        assertFalse(src.contains("JmpConnect.connect(\"stream\""))
        assertFalse("resumption must not skip the direct fallback", src.contains("net.viaTor || c.isDisconnectedButSmResumptionPossible"))
        assertTrue(src.contains("jmp-close-old"))
        assertTrue("a new attempt must not reuse the previous connection", src.contains("if (cur != null)"))
    }

    @Test fun tor_direct_fallback_does_not_resolve_on_the_phone() {
        val prev = JmpConnect.systemResolve
        var resolved = false
        JmpConnect.systemResolve = { resolved = true; listOf(InetAddress.getByName("127.0.0.1")) }
        try {
            val previous = java.io.IOException("tor failed")
            try {
                JmpConnect.connectDirect("stream", "jabber.fr", JmpNet("127.0.0.1", 9050), previous)
                fail("tor must not fall back to system DNS")
            } catch (e: Exception) {
                assertSame(previous, e)
            }
            assertFalse(resolved)
        } finally {
            JmpConnect.systemResolve = prev
        }
    }
}

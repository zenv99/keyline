package pc.android

import androidx.test.core.app.ApplicationProvider
import org.jivesoftware.smack.XMPPException
import org.jivesoftware.smack.packet.StreamError
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.*

/** KeyLine 2.2.33 Pass 2 (HOSS B1): a conflict stream error at login leaves conn == null; the next connect must rotate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline233ConflictRotationTest {
    private fun conflict() = XMPPException.StreamErrorException(
        StreamError(StreamError.Condition.conflict, null, emptyMap(), emptyList()))

    private fun field(t: SmackJmpTransport, name: String) =
        SmackJmpTransport::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Test fun conflict_at_login_with_no_connection_rotates_resource_on_next_connect() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        JmpDeviceResource.resetCacheForTest()
        val before = JmpDeviceResource.forContext(ctx)
        val t = SmackJmpTransport(ctx)
        // Login failed with a conflict stream error: the transport notes it and drops the failed connection.
        val note = SmackJmpTransport::class.java.getDeclaredMethod("noteStreamError", Throwable::class.java, String::class.java)
            .apply { isAccessible = true }
        assertEquals("conflict", note.invoke(t, conflict(), "stream login"))
        assertEquals(true, field(t, "rotateResource").get(t))
        assertNull("login failure leaves no connection", field(t, "conn").get(t))

        // Next connect attempt: point at a closed local SOCKS port so it fails fast without network.
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        runCatching { t.connect(JmpAccount("probe@example.invalid", "x"), JmpNet("127.0.0.1", closedPort)) }

        val after = JmpDeviceResource.forContext(ctx)
        assertNotEquals("resource must change after a login conflict", before, after)
        assertTrue(after.matches(Regex("^keyline-[0-9a-f]{8}$")))
        assertEquals(false, field(t, "rotateResource").get(t))
        runCatching { t.disconnect() }
        JmpDeviceResource.resetCacheForTest()
    }

    @Test fun no_conflict_keeps_the_same_resource() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        JmpDeviceResource.resetCacheForTest()
        val before = JmpDeviceResource.forContext(ctx)
        val t = SmackJmpTransport(ctx)
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        runCatching { t.connect(JmpAccount("probe@example.invalid", "x"), JmpNet("127.0.0.1", closedPort)) }
        assertEquals(before, JmpDeviceResource.forContext(ctx))
        runCatching { t.disconnect() }
        JmpDeviceResource.resetCacheForTest()
    }
}

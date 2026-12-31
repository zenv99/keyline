package pc.android.bridges

import android.webkit.CookieManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.bridges.ui.*
import pc.bridge.api.BridgeKind
import java.io.File

/** Sign-in cleanup removes only the cookies of the site being signed in to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeylineSignInCookieScopeTest {
    private data class Cookie(val name: String, val value: String, val host: String, val domainCookie: Boolean, val path: String)

    // Robolectric's CookieManager ignores expired cookies written to it, so model the browser's cookie rules here.
    private class Jar {
        val cookies = mutableListOf<Cookie>()
        fun set(url: String, header: String) {
            val uri = java.net.URI(url)
            val attrs = header.split(';').map { it.trim() }
            val first = attrs.first()
            fun attr(k: String) = attrs.drop(1).firstOrNull { it.substringBefore('=').equals(k, true) }?.substringAfter('=')
            val domain = attr("Domain")?.removePrefix(".")
            val c = Cookie(first.substringBefore('='), first.substringAfter('='), domain ?: uri.host, domain != null, attr("Path") ?: "/")
            cookies.removeAll { it.name == c.name && it.host == c.host && it.domainCookie == c.domainCookie && it.path == c.path }
            if (attr("Max-Age") != "0") cookies += c
        }
        fun get(url: String): String? {
            val uri = java.net.URI(url)
            val path = uri.path.ifEmpty { "/" }
            val found = cookies.filter { c ->
                val hostOk = uri.host == c.host || (c.domainCookie && uri.host.endsWith("." + c.host))
                hostOk && path.startsWith(c.path)
            }
            return if (found.isEmpty()) null else found.joinToString("; ") { it.name + "=" + it.value }
        }
    }

    @Test fun clearing_x_sign_in_keeps_cookies_of_other_sites() {
        val jar = Jar()
        jar.set("https://x.com", "auth_token=x1; Path=/; Domain=x.com; Secure")
        jar.set("https://x.com", "__Host-local=x2; Path=/; Secure")
        jar.set("https://twitter.com", "auth_token=x3; Path=/; Domain=twitter.com; Secure")
        jar.set("https://mobile.x.com/login", "local=x4; Path=/login; Secure")
        jar.set("https://www.instagram.com", "sessionid=i1; Path=/; Domain=instagram.com; Secure")
        jar.set("https://app.slack.com", "d=s1; Path=/; Domain=slack.com; Secure")
        jar.set("https://other.example.com", "keep=o1; Path=/; Secure")

        clearSignInCookies(BridgeKind.X, listOf("https://mobile.x.com/login", "https://other.example.com/page"), jar::get, jar::set)

        assertEquals(listOf("sessionid", "d", "keep"), jar.cookies.map { it.name })
    }

    @Test fun closing_sign_in_keeps_other_sites_in_the_android_cookie_manager() {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.setCookie("https://www.instagram.com", "sessionid=i1; Path=/; Domain=instagram.com; Secure")
        cm.setCookie("https://app.slack.com", "d=s1; Path=/; Domain=slack.com; Secure")
        cm.setCookie("https://other.example.com", "keep=o1; Path=/; Secure")
        cm.setCookie("https://x.com", "auth_token=x1; Path=/; Secure")

        clearSignInData(BridgeKind.X, null, listOf("https://other.example.com/page"))
        clearSignInData(BridgeKind.MESSENGER, null)
        clearSignInData(BridgeKind.SLACK, null)

        assertTrue(cm.getCookie("https://www.instagram.com").orEmpty().contains("sessionid=i1"))
        assertTrue(cm.getCookie("https://other.example.com").orEmpty().contains("keep=o1"))
        assertTrue(cm.getCookie("https://app.slack.com").orEmpty().contains("d=s1"))
        val rel = "src/bridges/kotlin/pc/android/bridges/ui/BridgeSignIn.kt"
        val src = (File(rel).takeIf { it.exists() } ?: File("../pc-android/$rel")).readText()
        val body = src.substringAfter("internal fun clearSignInData(").substringBefore("internal fun BridgeSignInDialog")
        assertTrue(body.contains("clearSignInCookies(kind, pages"))
        assertTrue(body.contains("WebStorage.getInstance().deleteOrigin(origin)"))
        assertFalse(src.contains("removeAllCookies"))
        assertFalse(src.contains("removeSessionCookies"))
        assertFalse(src.contains("deleteAllData"))
    }

    @Test fun each_bridge_only_touches_its_own_sites() {
        val kinds = listOf(BridgeKind.X, BridgeKind.MESSENGER, BridgeKind.INSTAGRAM, BridgeKind.SLACK, BridgeKind.DISCORD, BridgeKind.LINKEDIN)
        for (kind in kinds) {
            val reads = mutableListOf<String>()
            val writes = mutableListOf<Pair<String, String>>()
            clearSignInCookies(kind, listOf("https://x.com.example.com/a", "https://other.example.com/"),
                { u -> reads += u; "auth_token=1; empty=" },
                { u, c -> writes += u to c })
            assertTrue(kind.name, reads.isNotEmpty())
            (reads + writes.map { it.first }).forEach { u -> assertNotNull("$kind touched $u", signInDomainOf(kind, u)) }
            assertTrue(writes.any { it.second.startsWith("empty=;") })
            assertTrue(writes.all { it.second.contains("Max-Age=0") })
        }
        assertNull(signInDomainOf(BridgeKind.X, "https://x.com.example.com/"))
        val rel = "src/bridges/kotlin/pc/android/bridges/ui/BridgeSignIn.kt"
        val src = (File(rel).takeIf { it.exists() } ?: File("../pc-android/$rel")).readText()
        assertFalse(src.contains("removeAllCookies"))
        assertFalse(src.contains("deleteAllData"))
    }
}

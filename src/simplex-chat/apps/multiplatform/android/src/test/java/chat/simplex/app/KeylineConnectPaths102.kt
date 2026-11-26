package chat.simplex.app

import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.KeylineLinks
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.IdentityRepository
import pc.android.UsernameSync
import pc.android.net.RelaySession
import pc.android.net.RelayUsernameDirectory
import pc.android.ui.Qr
import pc.android.ui.QrDecoder
import pc.discovery.KeylineSearch
import pc.identity.NostrEvent
import pc.identity.SeedWrapper
import pc.links.KeylineLink
import java.io.File

/**
 * 1.0.2 connect paths, the app side of the two-client test (connect-exp/paths.sh). The real core links of client A come
 * from the CLI; this runs exactly what the app does with them on the way to client B, and writes the link B's core gets:
 *  (a) invite link: share text (toShare) -> pasted / tapped -> normalize + toCore (searchAction / ConnectPlan)
 *  (b) QR: the profile sheet's QR (Qr.matrix of the share link) -> camera decoder (QrDecoder) -> scanner callback -> toCore
 *  (c) @username: A's address published by UsernameSync -> B's KeylineSearch -> Person.contactLink -> connectFromSearch
 * Runs only when CONNECT_EXP_DIR is set. The directory is an in-memory relay: nothing is published anywhere.
 */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], application = android.app.Application::class)
class KeylineConnectPaths102 {
  private val dir = System.getenv("CONNECT_EXP_DIR")?.let { File(it) }
  private fun read(n: String) = File(dir, n).readText().trim()
  private fun write(n: String, s: String) = File(dir, n).writeText(s + "\n")

  private object Plain : SeedWrapper { override fun wrap(plain: ByteArray) = plain; override fun unwrap(wrapped: ByteArray) = wrapped
    override val hardwareBacked = false; override val strongBox = false }
  private class MemRelay { val events = mutableListOf<NostrEvent>()
    fun session() = object : RelaySession {
      override fun publish(ev: NostrEvent): Boolean { events.removeAll { it.pubkey == ev.pubkey && it.kind == ev.kind && it.tag("d") == ev.tag("d") }; events += ev; return true }
      override fun query(filter: JsonObject): List<NostrEvent> {
        val d = filter["#d"]?.jsonArray?.map { it.jsonPrimitive.content }; val t = filter["#t"]?.jsonArray?.map { it.jsonPrimitive.content }
        val a = filter["authors"]?.jsonArray?.map { it.jsonPrimitive.content }
        return events.filter { e -> (d == null || e.tag("d") in d) && (t == null || e.tags.any { it[0] == "t" && it[1] in t }) && (a == null || e.pubkey in a) }
      }
      override fun close() {}
    } }

  @Test fun a_inviteLink_pasted_and_tapped() {
    Assume.assumeTrue(dir != null)
    val core = read("a-core.txt")
    val share = KeylineLinks.toShare(core)
    assertTrue("share link is Keyline-branded: $share", share.startsWith(KeylineLinks.WEB_PREFIX))
    // What a messenger typically delivers when pasted: surrounding text, angle brackets, a trailing newline.
    val pasted = "Join me on Keyline: <$share>\n".substringAfter("<").substringBefore(">")
    assertTrue(KeylineLinks.isKeylineConnLink(pasted))
    val toB = KeylineLinks.toCore(pasted)
    assertEquals(core, toB)
    // Tapped instead of pasted: the keyline:// app link and a %23-escaped web link resolve to the same core link.
    assertEquals(core, KeylineLinks.toCore(KeylineLinks.toAppScheme(core)))
    assertEquals(core, KeylineLinks.toCore(share.replace("#", "%23")))
    write("a-share.txt", share); write("a-toB.txt", toB)
  }

  @Test fun b_qrScan() {
    Assume.assumeTrue(dir != null)
    val core = read("b-core.txt")
    val share = KeylineLinks.toShare(core)
    val qr = Qr.bitmap(share) // the exact image the profile sheet draws (black on white, 1 px per module)
    // Camera frame: 6 px per module, luminance plane, as CameraX hands it to the scanner.
    val s = 6; val w = qr.width * s; val h = qr.height * s
    val y = ByteArray(w * h) { i -> if (qr.getPixel((i % w) / s, (i / w) / s) == 0xFF000000.toInt()) 0 else 255.toByte() }
    val code = QrDecoder.decode(y, w, h) ?: error("QR not decoded")
    assertEquals(share, code)
    assertFalse(KeylineLink.isKeylineLink(code)) // scanner callback: not a keyline://connect link -> planAndConnect(code)
    val toB = KeylineLinks.toCore(code)
    assertEquals(core, toB)
    write("b-share.txt", share); write("b-toB.txt", toB)
  }

  @Test fun c_usernameSearch() {
    Assume.assumeTrue(dir != null)
    val address = read("c-address.txt") // client A's own contact address = myCoreLink() in the app
    val relay = MemRelay()
    val d = RelayUsernameDirectory(listOf("wss://mem0"), null, attempts = 1, backoffMs = 1, deadlineMs = 5_000, connect = { _, _ -> relay.session() })
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    val repoA = IdentityRepository(File(ctx.noBackupFilesDir, "a" + System.nanoTime()), Plain); repoA.create()
    UsernameSync.onAppOpen(null, repoA, publicProfile = true, handle = "maya.demo", contactLink = address, dirFactory = { d })
    val found = KeylineSearch({ f -> d.query(f) }).search("@maya.demo", System.currentTimeMillis() / 1000)
    val p = (found as KeylineSearch.Result.Found).people.single()
    assertTrue(p.canConnect)
    val toB = KeylineLinks.toCore(p.contactLink!!)
    assertEquals(address, toB)
    write("c-found.txt", "@" + p.username + " -> " + p.contactLink!!.take(32) + "…"); write("c-toB.txt", toB)
  }
}

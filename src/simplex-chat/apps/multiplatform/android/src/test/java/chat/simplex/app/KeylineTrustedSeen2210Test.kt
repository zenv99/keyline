package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.views.chat.KeylineSeen
import chat.simplex.common.views.chat.KeylineTrusted
import chat.simplex.common.views.chat.KeylineTrustedCopy
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.10: per-contact Trusted (seen ticks + direct-first calls). */
class KeylineTrustedSeen2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, "common/src/$path").readText()
  private fun tmp(name: String) = File.createTempFile(name, ".v1").also { it.delete(); it.deleteOnExit() }

  // ---- call path ----
  @Test fun trustedSkipsAlwaysRelay() = assertFalse(KeylineTrusted.relayFor(trusted = true, relayPref = true, torForcesRelay = false))
  @Test fun untrustedKeepsRelaySetting() {
    assertTrue(KeylineTrusted.relayFor(trusted = false, relayPref = true, torForcesRelay = false))
    assertFalse(KeylineTrusted.relayFor(trusted = false, relayPref = false, torForcesRelay = false))
  }
  @Test fun torAlwaysForcesRelayEvenWhenTrusted() = assertTrue(KeylineTrusted.relayFor(trusted = true, relayPref = false, torForcesRelay = true))

  @Test fun bothCallSidesUseTrustedRule() {
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt").contains("KeylineTrusted.startCallRelay(invitation.contact.contactId)"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").contains("KeylineTrusted.startCallRelay(r.contact.contactId)"))
  }
  @Test fun webrtcFallsBackToRelayWhenNotForced() {
    // relay=false means iceTransportPolicy "all": direct first, TURN relay as automatic fallback (e.g. VPN blocks P2P).
    val js = File(mp, "common/src/commonMain/resources/assets/www/call.js").takeIf { it.exists() }?.readText()
      ?: File(mp, "../../packages/simplex-chat-webrtc/src/call.ts").readText()
    assertTrue(js.contains("relay") && js.contains("iceTransportPolicy"))
  }

  // ---- trusted store ----
  @Test fun trustedPersistsAcrossReload() {
    val f = tmp("trusted")
    KeylineTrusted.resetForTest(f)
    assertFalse(KeylineTrusted.isTrusted("@7"))
    KeylineTrusted.setTrusted("@7", true)
    KeylineTrusted.resetForTest(f)
    assertTrue(KeylineTrusted.isTrusted("@7"))
    assertTrue(KeylineTrusted.isTrustedContact(7))
    assertTrue(KeylineTrusted.anyTrusted())
    KeylineTrusted.setTrusted("@7", false)
    KeylineTrusted.resetForTest(f)
    assertFalse(KeylineTrusted.isTrusted("@7"))
    assertFalse(KeylineTrusted.anyTrusted())
  }
  @Test fun missingStoreMeansNobodyTrusted() {
    KeylineTrusted.resetForTest(tmp("none"))
    assertFalse(KeylineTrusted.anyTrusted())
  }

  // ---- seen signal wire format ----
  @Test fun encodeDecodeRoundTrip() {
    val mc = KeylineSeen.content(listOf("AbC1", "xYz2"))
    assertEquals(KeylineSeen.TYPE, mc.type)
    assertEquals("", mc.text)
    val obj = mc.json.jsonObject
    assertEquals("keyline.seen", obj["type"]!!.jsonPrimitive.content)
    assertEquals(1, obj["v"]!!.jsonPrimitive.int)
    assertEquals(listOf("AbC1", "xYz2"), KeylineSeen.decode(mc))
  }
  @Test fun decodeViaCoreJson() {
    // The same JSON the core hands back for an unknown content type.
    val json = """{"type":"keyline.seen","text":"","v":1,"ids":["a1","b2"]}"""
    val mc = json(json)
    assertTrue(KeylineSeen.isSignalContent(mc))
    assertEquals(listOf("a1", "b2"), KeylineSeen.decode(mc))
  }
  @Test fun ignoresOtherAndMalformed() {
    assertTrue(KeylineSeen.decode(MsgContent.MCText("hi")).isEmpty())
    assertFalse(KeylineSeen.isSignalContent(MsgContent.MCText("keyline.seen")))
    assertTrue(KeylineSeen.decode(json("""{"type":"keyline.seen","text":"","ids":"nope"}""")).isEmpty())
    assertEquals(listOf("ok"), KeylineSeen.decode(json("""{"type":"keyline.seen","text":"","ids":["ok",5,"","${"x".repeat(65)}"]}""")))
    assertFalse(KeylineSeen.isSignalContent(json("""{"type":"other.thing","text":""}""")))
  }
  private fun json(s: String): MsgContent = Json { ignoreUnknownKeys = true }.decodeFromString(MsgContent.serializer(), s)

  // ---- capability mark / interop ----
  @Test fun markIsInvisibleAndIdempotent() {
    assertTrue(KeylineSeen.MARK.none { it.isLetterOrDigit() || it.isWhitespace() })
    val bio = KeylineSeen.withMark("pilot")
    assertTrue(KeylineSeen.hasMark(bio))
    assertEquals(bio, KeylineSeen.withMark(bio))
    assertEquals("pilot", KeylineSeen.stripMark(bio))
    assertTrue(KeylineSeen.hasMark(KeylineSeen.withMark(null)))
    assertFalse(KeylineSeen.hasMark(null))
    assertFalse(KeylineSeen.hasMark("pilot"))
  }
  @Test fun neverSendToStockOrOlderApps() {
    // Not known as KeyLine (no hello, no 2.2.10 mark) = stock SimpleX or older KeyLine: never sent, even if Trusted or everyone is on.
    assertFalse(KeylineSeen.shouldSend(trusted = true, everyone = true, peerCapable = false))
    assertTrue(KeylineSeen.shouldSend(trusted = true, everyone = false, peerCapable = true))
    assertTrue(KeylineSeen.shouldSend(trusted = false, everyone = true, peerCapable = true))
    // Default (global off) + not trusted: nothing sent.
    assertFalse(KeylineSeen.shouldSend(trusted = false, everyone = false, peerCapable = true))
  }
  @Test fun capableByHandshakeOrOldMark() {
    assertTrue(KeylineSeen.peerCapable(knownPeer = true, peerHasOldMark = false))
    assertTrue(KeylineSeen.peerCapable(knownPeer = false, peerHasOldMark = true))
    assertFalse(KeylineSeen.peerCapable(knownPeer = false, peerHasOldMark = false))
  }

  // ---- ticks ----
  @Test fun seenTicksGreenOnlyForSeenSentItems() {
    KeylineSeen.resetForTest(tmp("seen"))
    val delivered = CIStatus.SndRcvd(MsgReceiptStatus.Ok, SndCIStatusProgress.Complete)
    assertFalse(KeylineSeen.seenTick(delivered, "id1"))
    KeylineSeen.markSeen(listOf("id1"))
    assertTrue(KeylineSeen.seenTick(delivered, "id1"))
    assertTrue(KeylineSeen.seenTick(CIStatus.SndSent(SndCIStatusProgress.Complete), "id1"))
    assertFalse(KeylineSeen.seenTick(CIStatus.SndRcvd(MsgReceiptStatus.BadMsgHash, SndCIStatusProgress.Complete), "id1"))
    assertFalse(KeylineSeen.seenTick(CIStatus.RcvRead(), "id1"))
    assertFalse(KeylineSeen.seenTick(delivered, null))
    assertFalse(KeylineSeen.seenTick(delivered, "other"))
  }
  @Test fun seenIdsPersist() {
    val f = tmp("seenp")
    KeylineSeen.resetForTest(f)
    KeylineSeen.markSeen(listOf("p1", "p2"))
    KeylineSeen.resetForTest(f)
    assertTrue(KeylineSeen.isSeen("p1") && KeylineSeen.isSeen("p2"))
  }

  // ---- wiring ----
  @Test fun signalsHiddenAndNotNotified() {
    val api = src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue(api.contains("KeylineSeen.onSignalItem(rhId, cInfo, cItem)\n            return@forEach"))
    assertTrue(api.contains("if (chat.simplex.common.views.chat.KeylineSeen.isSignal(cItem)) return // KeyLine 2.2.10"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/chat/item/ChatItemView.kt").contains("KeylineSeen.isSignal(cItem)) return"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineSeen.kt").contains("CIDeleteMode.cidmInternal"))
  }
  @Test fun seenSentFromMarkRead() =
    assertTrue(src("commonMain/kotlin/chat/simplex/common/model/ChatModel.kt").contains("KeylineSeen.onRead(remoteHostId, id, shared)"))
  @Test fun globalSeenOffByDefault() =
    assertTrue(src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").contains("mkBoolPreference(\"KeylineSeenReceiptsAll\", false)"))
  @Test fun togglesInProfileAndCallScreen() {
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineContactProfile.kt").contains("KeylineTrustedRow(chat)"))
    assertTrue(src("androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt").contains("KeylineCallTrustedChip(call)"))
    assertEquals("Trusted", KeylineTrustedCopy.LABEL)
    assertEquals("Faster calls. They see your IP.", KeylineTrustedCopy.SUBTITLE)
  }
  @Test fun callIpBadgeUsesRelayTheCallStartedWith() =
    assertTrue(src("androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt").contains("KeylineTrusted.currentCallRelay(call.contact.contactId)"))
}

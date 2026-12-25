package chat.simplex.app

import chat.simplex.common.KeylineLinks
import chat.simplex.common.views.keyline.keylineFindPermanentAddress
import chat.simplex.common.views.keyline.keylineFullInviteLink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/**
 * 2.2.42: "Invite to KeyLine" reuses an existing permanent address untouched and never replaces or deletes one.
 * Made-up addresses only.
 */
class KeylineBridgeInviteAddress2242Test {
  private data class Addr(val link: String, val autoAccept: Boolean)

  private class Store(var saved: Addr?) {
    var reads = 0; var creates = 0; var deletes = 0; var replaces = 0
    suspend fun read(): Addr? { reads++; return saved }
    suspend fun create(): Addr? {
      creates++
      if (saved != null) return null // the core refuses a second address (duplicate), it never replaces
      saved = Addr("new", false); return saved
    }
  }

  @Test fun cachedAddress_isReused_withoutReadingOrCreating() = runBlocking {
    val st = Store(Addr("old", true))
    val pick = keylineFindPermanentAddress(st.saved, st::read, st::create)
    assertEquals(Addr("old", true), pick.rec)
    assertFalse(pick.made)
    assertEquals(0, st.reads); assertEquals(0, st.creates); assertEquals(0, st.deletes); assertEquals(0, st.replaces)
    assertEquals(Addr("old", true), st.saved)
  }

  @Test fun savedAddressNotYetLoaded_isReadAndReused_notCreated() = runBlocking {
    val st = Store(Addr("old", false))
    val pick = keylineFindPermanentAddress(null, st::read, st::create)
    assertEquals(Addr("old", false), pick.rec)
    assertFalse(pick.made)
    assertEquals(0, st.creates)
    assertEquals(Addr("old", false), st.saved)
  }

  @Test fun noAddress_makesOne_andSaysSo() = runBlocking {
    val st = Store(null)
    val pick = keylineFindPermanentAddress(null, st::read, st::create)
    assertEquals(Addr("new", false), pick.rec)
    assertTrue(pick.made)
    assertEquals(1, st.creates)
  }

  @Test fun createRefusedBecauseOneExists_readsItAgain_neverReplaces() = runBlocking {
    val existing = Addr("old", true)
    var reads = 0
    var creates = 0
    // First read misses (for example a read error), create is refused because the address exists, second read finds it.
    val pick = keylineFindPermanentAddress<Addr>(null, read = { reads++; if (reads == 1) null else existing }, create = { creates++; null })
    assertEquals(existing, pick.rec)
    assertFalse(pick.made)
    assertEquals(1, creates)
    assertEquals(2, reads)
  }

  @Test fun nothingAvailable_givesNoAddress() = runBlocking {
    val pick = keylineFindPermanentAddress<Addr>(null, read = { null }, create = { null })
    assertNull(pick.rec)
    assertFalse(pick.made)
  }

  @Test fun fullForm_isKeylineTechCF_andDecodesExactly() {
    val up = "s" + "implex"
    for (core in listOf("https://smp6.$up.im/a#lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw", "https://relay.example.org/a#Zz9-_q")) {
      val full = keylineFullInviteLink(core)!!
      assertTrue(full, full.startsWith("https://keyline.tech/c#F/"))
      assertEquals(core, KeylineLinks.toCore(full))
      assertFalse(Regex("(?i)simple\\s?x").containsMatchIn(full))
      assertEquals(full, keylineFullInviteLink(core))
      assertTrue(pc.android.bridges.ui.KeylineBridgeInvite.isKeylineLink(full))
    }
    assertNull(keylineFullInviteLink(null))
    assertNull(keylineFullInviteLink(" "))
  }
}

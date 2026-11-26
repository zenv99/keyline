package chat.simplex.app

import chat.simplex.common.KeylineLinks
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Shared links never carry the upstream brand, and always turn back into the exact link the chat core made.
 * roundtrip-*.core are real links made by the chat core (scripts/keyline-core-fixtures.sh, local relay); the test writes
 * their Keyline form and the decoded form to build/keyline-links/, which the harness then uses to connect two fresh profiles.
 */
class KeylineLinksTest {
  private val brand = Regex("(?i)simple\\s?x")
  private fun res(n: String) = javaClass.classLoader!!.getResource("keyline-core-fixtures/$n")!!.readText().trim()

  private val up = "s" + "implex"
  private val samples = listOf(
    "https://smp6.$up.im/a#lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw",                       // contact address, preset relay
    "https://smp12.$up.im/i#YiHEcnG23-aFlP138GenfnhglCluvCMH/jMJwJ8Gv0WNh-PlfGK11jnKJ4nAWKWEe",  // 1-time invitation, preset relay
    "https://smp1.${up}onflux.com/g#abcDEF_123-xyz",                                           // group, Flux preset relay
    "https://smp6.$up.im/a#KEY123?h=smp8.$up.im,smp9.$up.im",                                  // extra hosts -> opaque form
    "$up:/contact#/?v=2-7&smp=smp%3A%2F%2Fu2dS9sG8nMNURyZwqASV4yROM28Er0luVTx5X1CsMrU%3D%40smp4.$up.im%2FabcQ%23%2F%3Fv%3D1-3%26dh%3DMCowBQ",
    "https://$up.chat/invitation#/?v=2-7&smp=smp%3A%2F%2Fabc%40smp8.$up.im",
    "https://relay.example.org/a#Zz9-_q",                                                      // custom relay
  )

  @Test fun shareLinks_neverShowBrand_andDecodeToTheExactCoreLink() {
    for (core in samples + listOf(res("roundtrip-address.core"), res("roundtrip-invitation.core"))) {
      val share = KeylineLinks.toShare(core)
      assertFalse("brand in shared link: $share", brand.containsMatchIn(share))
      assertTrue(share, share.startsWith("https://keyline.tech/c#"))
      assertEquals(core, KeylineLinks.toCore(share))
      val app = KeylineLinks.toAppScheme(core)
      assertTrue(app, app.startsWith("keyline://c#"))
      assertFalse(brand.containsMatchIn(app))
      assertEquals(core, KeylineLinks.toCore(app))
    }
  }

  @Test fun presetShortLinks_stayShort() {
    assertEquals("https://keyline.tech/c#a/s6/lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw", KeylineLinks.toShare(samples[0]))
    assertEquals("https://keyline.tech/c#g/f1/abcDEF_123-xyz", KeylineLinks.toShare(samples[2]))
  }

  @Test fun oldLinks_stillAccepted_unchanged() {
    for (core in samples) assertEquals(core, KeylineLinks.toCore(core))
    assertFalse(KeylineLinks.isKeylineConnLink(samples[0]))
    assertTrue(KeylineLinks.isKeylineConnLink(KeylineLinks.toShare(samples[0])))
  }

  @Test fun shareText_rewritesEveryLink() {
    val t = KeylineLinks.shareText("Connect with me: ${samples[0]} or ${samples[4]}\nsee https://keyline.tech")
    assertFalse(t, brand.containsMatchIn(t))
    assertTrue(t.contains("https://keyline.tech\n") || t.endsWith("https://keyline.tech"))
  }

  @Test fun brokenKeylineLinks_areNotSentToTheCoreAsSomethingElse() {
    assertEquals("https://keyline.tech/c#", KeylineLinks.toCore("https://keyline.tech/c#"))
    assertEquals("https://keyline.tech/c#F/%%%", KeylineLinks.toCore("https://keyline.tech/c#F/%%%"))
  }

  /** Writes the Keyline-shared links and what the app hands the core, for the two-profile connect harness. */
  @Test fun roundTrip_writeHarnessInputs() {
    val out = File("build/keyline-links").apply { mkdirs() }
    for (n in listOf("address", "invitation")) {
      val core = res("roundtrip-$n.core")
      val share = KeylineLinks.toShare(core)
      File(out, "shared-$n.txt").writeText(share)
      File(out, "decoded-$n.txt").writeText(KeylineLinks.toCore(share))
    }
  }

  @Test fun usedInviteMessage_isPlainEnglish_andHasNoBrand() {
    val msg = chat.simplex.common.KeylineInvites.USED_MESSAGE
    assertEquals("This invite was already used. Ask for a new one or search their @username.", msg)
    assertFalse(brand.containsMatchIn(msg))
    assertFalse(brand.containsMatchIn(chat.simplex.common.KeylineInvites.USED_TITLE))
    assertFalse(brand.containsMatchIn(chat.simplex.common.KeylineInvites.USED_BODY))
  }

  @Test fun invitationShareLink_isKeylineAndOneTimeType() {
    val up = "s" + "implex"
    val core = "https://smp12.$up.im/i#YiHEcnG23-aFlP138GenfnhglCluvCMH/jMJwJ8Gv0WNh-PlfGK11jnKJ4nAWKWEe"
    val share = KeylineLinks.toShare(core)
    assertTrue(share, share.startsWith("https://keyline.tech/c#i/"))
    assertFalse(brand.containsMatchIn(share))
    assertEquals(core, KeylineLinks.toCore(share))
  }
}

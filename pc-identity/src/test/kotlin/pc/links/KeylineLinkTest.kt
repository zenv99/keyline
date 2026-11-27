package pc.links

import kotlin.test.*
import org.junit.jupiter.api.Test

class KeylineLinkTest {
    @Test fun connectScheme() {
        val l = KeylineLink.parse("keyline://connect?handle=@alice&pubkey=ab12&link=simplex%3A%2Fcontact%23abc&source=aplussocial") as KeylineLink.Connect
        assertEquals("@alice", l.handle); assertEquals("ab12", l.pubkey); assertEquals("simplex:/contact#abc", l.link)
        assertEquals("aplussocial", l.source); assertTrue(l.connectable)
    }
    @Test fun groupSchemeAndWeb() {
        val g = KeylineLink.parse("keyline://group?id=g42&name=Night%20Owls&source=aplussocial") as KeylineLink.Group
        assertEquals("g42", g.id); assertEquals("Night Owls", g.name); assertFalse(g.connectable)
        // 1.1.0: the /u/<name> username web link is gone (usernames removed 27 Nov 2026).
        assertNull(KeylineLink.parse("https://keyline.tech/u/bob?link=https%3A%2F%2Fsimplex.chat%2Fcontact%23x"))
        assertFalse(KeylineLink.isKeylineLink("https://keyline.tech/u/bob"))
        assertTrue(KeylineLink.parse("https://keyline.tech/g/abc") is KeylineLink.Group)
        assertTrue(KeylineLink.isKeylineLink("keyline://connect?handle=x1"))
        assertFalse(KeylineLink.isKeylineLink("https://example.com/u/bob"))
    }
    @Test fun rejectsUnsafe() {
        assertNull(KeylineLink.parse("keyline://connect?handle=%3Cscript%3E"))         // bad handle, no link
        val l = KeylineLink.parse("keyline://connect?handle=al&link=javascript%3Aalert(1)") as KeylineLink.Connect
        assertNull(l.link); assertFalse(l.connectable)
        assertNull(KeylineLink.parse("https://keyline.tech/x/1"))
        assertNull(KeylineLink.parse("keyline://pay?amount=1"))
        assertNull(KeylineLink.parse("not a uri at all %%"))
    }
    @Test fun plusSchemePrefillsKeyAndRedactsToString() {
        val key = "KL-PLUS-abcDEF_-123"
        val uri = "keyline://plus?key=$key&source=checkout"
        assertTrue(KeylineLink.isKeylineLink(uri))
        val p = KeylineLink.parse(uri) as KeylineLink.Plus
        assertEquals(key, p.key)
        assertEquals("checkout", p.source)
        assertFalse(p.connectable)
        assertEquals("Plus(key=redacted, source=checkout)", p.toString())
        assertFalse(p.toString().contains(key))
        assertNull((KeylineLink.parse("keyline://plus") as KeylineLink.Plus).key)
        assertNull((KeylineLink.parse("keyline://plus?key=not-a-plus-key") as KeylineLink.Plus).key)
        assertNull(KeylineLink.plusKey("javascript:alert(1)"))
        assertNull(KeylineLink.plusKey("KL-PLUS-has space"))
        assertTrue(KeylineLink.isKeylineLink("keyline://plus"))
    }
}

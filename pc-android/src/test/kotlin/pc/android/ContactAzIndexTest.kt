package pc.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.home.CONTACT_INDEX_LETTERS
import pc.android.home.ContactUi
import pc.android.home.contactIndexLetter
import pc.android.home.contactLetterToIndex
import pc.android.home.groupContactsByLetter
import pc.android.home.resolveContactLetter

/** Pure unit tests for the More > Contacts A–Z letter-to-index mapping. */
class ContactAzIndexTest {

    @Test fun letter_of_maps_accents_lowercase_digits_and_emoji() {
        assertEquals('A', contactIndexLetter("Ava"))
        assertEquals('A', contactIndexLetter("ava"))
        assertEquals('A', contactIndexLetter("  ava  "))
        assertEquals('E', contactIndexLetter("Émile"))
        assertEquals('E', contactIndexLetter("émile"))
        assertEquals('I', contactIndexLetter("Île"))
        assertEquals('N', contactIndexLetter("Ñoño"))
        assertEquals('O', contactIndexLetter("Ömer"))
        assertEquals('A', contactIndexLetter("Åsa"))
        assertEquals('#', contactIndexLetter("007 Bond"))
        assertEquals('#', contactIndexLetter("123 Help"))
        assertEquals('#', contactIndexLetter("@maya"))
        assertEquals('#', contactIndexLetter(".hidden"))
        assertEquals('#', contactIndexLetter("+Ava"))
        assertEquals('#', contactIndexLetter("😀 Sam"))
        assertEquals('#', contactIndexLetter("🚀"))
        assertEquals('#', contactIndexLetter(""))
        assertEquals('#', contactIndexLetter("   "))
        assertEquals('Z', contactIndexLetter("Zoe 🎉"))
        assertEquals(CONTACT_INDEX_LETTERS, ('A'..'Z').toList() + '#')
        assertEquals('#', CONTACT_INDEX_LETTERS.last())
    }

    @Test fun groups_sort_alphabetically_and_hash_is_last() {
        val contacts = listOf(
            ContactUi(1, "Sam"),
            ContactUi(2, "Ava"),
            ContactUi(3, "007 Bond"),
            ContactUi(4, "Émile"),
            ContactUi(5, "😀 Sam"),
            ContactUi(6, "ava lane"),
            ContactUi(7, "@maya"),
            ContactUi(8, "Zoe"),
        )
        val groups = groupContactsByLetter(contacts)
        assertEquals(listOf('A', 'E', 'S', 'Z', '#'), groups.map { it.letter })
        assertEquals(listOf("Ava", "ava lane"), groups[0].contacts.map { it.name })
        assertEquals(listOf("Émile"), groups[1].contacts.map { it.name })
        assertEquals(listOf("Sam"), groups[2].contacts.map { it.name })
        assertEquals(listOf("Zoe"), groups[3].contacts.map { it.name })
        assertEquals(listOf("007 Bond", "@maya", "😀 Sam"), groups[4].contacts.map { it.name })
        assertEquals('#', groups.last().letter)
    }

    @Test fun letter_to_index_counts_headers_and_prefix() {
        val groups = groupContactsByLetter(
            listOf(
                ContactUi(1, "Ava"),
                ContactUi(2, "Ben"),
                ContactUi(3, "Cara"),
                ContactUi(4, "007"),
            ),
        )
        // prefixItems = 1 (Scan QR chip). Items: chip, A hdr, Ava, B hdr, Ben, C hdr, Cara, # hdr, 007
        val map = contactLetterToIndex(groups, prefixItems = 1)
        assertEquals(1, map['A'])
        assertEquals(3, map['B'])
        assertEquals(5, map['C'])
        assertEquals(7, map['#'])
        assertFalse('D' in map)
        assertEquals(setOf('A', 'B', 'C', '#'), map.keys)
    }

    @Test fun resolve_skips_empty_letters_and_lands_on_hash() {
        val available = setOf('A', 'C', '#')
        assertEquals('A', resolveContactLetter('A', available))
        assertEquals('C', resolveContactLetter('B', available))
        assertEquals('C', resolveContactLetter('C', available))
        assertEquals('#', resolveContactLetter('D', available))
        assertEquals('#', resolveContactLetter('Z', available))
        assertEquals('#', resolveContactLetter('#', available))
        assertNull(resolveContactLetter('A', emptySet()))
        // Before A with no earlier letter still starts at A.
        assertEquals('A', resolveContactLetter('0', available))
    }
}

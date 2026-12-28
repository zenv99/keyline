package pc.android

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import pc.license.PremiumLicense
import java.io.File

/** 2.2.50: the embedded Plus unlock key is the new Dec 27 2026 key. Codes are read from local files and never printed. */
class Keyline2250NewUnlockKeyTest {
    private fun code(path: String): String? = File(path).takeIf { it.isFile }?.readLines()
        ?.map { it.trim() }?.firstOrNull { it.startsWith("KL-P") }

    @Test fun embedded_master_key_is_the_new_key() {
        assertEquals("e7ffb17d502dff717943218d002b96aafda4ca58dc18c1d691fc2f14e63c4dbc", PremiumLicense.MASTER_PUBLIC_KEY_HEX)
    }

    @Test fun new_unlock_code_works_and_old_unlock_code_fails() {
        val newCode = code("/home/box/Archon-Founder-Codes-2026-12-27-new/keyline-zen-01.txt")
        val oldCode = code("/workspace/private-calling/keys-local/zen-01.txt")
        assumeTrue("local code files present", newCode != null && oldCode != null)
        val now = System.currentTimeMillis() / 1000
        val n = PremiumLicense.verify(newCode!!, now)
        assertTrue("new code should unlock, got " + n.javaClass.simpleName, n is PremiumLicense.Result.Valid)
        val o = PremiumLicense.verify(oldCode!!, now)
        assertFalse("old code must not unlock", o is PremiumLicense.Result.Valid)
        assertTrue("old code is reported as retired, got " + o.javaClass.simpleName + " " + ((o as? PremiumLicense.Result.Invalid)?.reason ?: ""),
            o is PremiumLicense.Result.Invalid && o.reason == PremiumLicense.REASON_RETIRED_KEY)
    }
}

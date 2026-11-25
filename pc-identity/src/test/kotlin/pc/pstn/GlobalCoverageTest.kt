package pc.pstn

import org.junit.jupiter.api.Test
import kotlin.test.*

class GlobalCoverageTest {
    @Test fun covers_requested_countries_with_dial_codes() {
        val want = mapOf("US" to "+1", "CA" to "+1", "IN" to "+91", "GB" to "+44", "DE" to "+49", "FR" to "+33", "NL" to "+31", "CH" to "+41",
            "SG" to "+65", "AU" to "+61", "JP" to "+81", "ID" to "+62", "MX" to "+52", "BR" to "+55", "AE" to "+971")
        want.forEach { (iso, dial) -> assertEquals(dial, GlobalCoverage.byIso(iso)?.dial, iso) }
        assertTrue(GlobalCoverage.countries.all { it.cities.isNotEmpty() })
    }

    @Test fun search_by_name_iso_and_dial_code() {
        assertEquals("IN", GlobalCoverage.search("+91").single().iso)
        assertEquals("IN", GlobalCoverage.search("91").single().iso)
        assertEquals("IN", GlobalCoverage.search("India").first().iso)
        assertEquals("IN", GlobalCoverage.search("in").first().iso)
        assertEquals("AE", GlobalCoverage.search("+971").single().iso)
        assertEquals(setOf("US", "CA", "PR"), GlobalCoverage.search("+1").map { it.iso }.toSet())
        assertEquals("GB", GlobalCoverage.search("+44").single().iso)
        assertEquals("IN", GlobalCoverage.search("Bengaluru").single().iso)
        assertEquals(GlobalCoverage.countries.size, GlobalCoverage.search("").size)
        assertTrue(GlobalCoverage.search("Atlantis").isEmpty())
    }

    @Test fun india_is_restricted_and_never_priced() {
        val inCo = GlobalCoverage.byIso("IN")!!
        assertEquals(Availability.RESTRICTED, inCo.availability); assertEquals(3, inCo.tier)
        assertEquals("Restricted · Local entity required", inCo.customerLabel)
        assertEquals(listOf("22", "11", "80", "40", "44", "33"), inCo.cities.map { it.code })
        assertEquals("Restricted — Local Entity Required", inCo.availability.label)
        assertEquals("Restricted · Local entity required", GlobalCoverage.byIso("ID")!!.customerLabel)
        assertEquals("Restricted · Local entity required", GlobalCoverage.byIso("AE")!!.customerLabel)
    }

    @Test fun customer_labels_are_clean_and_never_admin() {
        assertEquals("Available to order", GlobalCoverage.byIso("US")!!.customerLabel)
        assertEquals("Available to order", GlobalCoverage.byIso("GB")!!.customerLabel)
        assertEquals("Available to order", GlobalCoverage.byIso("ES")!!.customerLabel)
        assertTrue(GlobalCoverage.countries.size >= 60)
        assertEquals(setOf("North America", "Europe", "Asia-Pacific", "South Asia", "Latin America", "Middle East", "Africa"), GlobalCoverage.regions.toSet())
        GlobalCoverage.countries.forEach { co ->
            assertFalse(co.customerLabel.contains("Admin:"), co.iso)
            assertFalse(co.customerLabel.contains("$"), co.iso)
            assertTrue(co.customerLabel == "Available to order" || co.customerLabel == "Restricted · Local entity required", co.iso)
        }
    }

    @Test fun customer_catalog_compiles_no_wholesale_price_fields() {
        val forbidden = setOf("adminFromCents", "wholesaleMonthlyCents", "wholesaleSetupCents", "priceSource", "cheapestCarrier")
        val names = CountryCoverage::class.java.declaredFields.map { it.name }.toSet() +
            AvailableNumber::class.java.declaredFields.map { it.name }.toSet()
        assertTrue(forbidden.none { it in names }, "customer catalog still has wholesale fields: ${forbidden.intersect(names)}")
        GlobalCoverage.countries.forEach { co ->
            assertFalse(co.customerLabel.contains("Admin:"), co.iso)
            assertFalse(co.customerLabel.contains("$"), co.iso)
            assertFalse(co.note.contains("/mo", ignoreCase = true), co.iso)
            assertFalse(co.note.contains("USD", ignoreCase = true), co.iso)
        }
        assertTrue(GlobalCoverage.byIso("US")!!.providerCount > 0)
        assertTrue(GlobalCoverage.byIso("GB")!!.providerCount > 0)
    }

    @Test fun offline_inventory_only_for_nanp_and_country_aware() {
        val p = MockNumberDirectoryProvider()
        assertTrue(p.search(NumberQuery("212", "US")).numbers.isNotEmpty())
        val ca = p.search(NumberQuery("416", "CA"))
        assertTrue(ca.numbers.isNotEmpty()); assertTrue(ca.numbers.all { it.e164.startsWith("+1416555") && it.locality == "Toronto" })
        assertTrue(p.search(NumberQuery("416", "US")).numbers.isEmpty())
        assertTrue(p.search(NumberQuery("22", "IN")).numbers.isEmpty())
        assertTrue(p.search(NumberQuery("20", "GB")).numbers.isEmpty())
        assertEquals(GlobalCoverage.countries, p.coverage())
        assertFailsWith<OrderingDisabledException> { p.order(ca.numbers[0]) }
    }
}

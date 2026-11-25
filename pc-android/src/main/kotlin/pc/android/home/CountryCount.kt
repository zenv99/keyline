package pc.android.home

import pc.pstn.GlobalCoverage

/** Plain coverage label used on the Numbers tab. Never prefix a plus or a calling code. */
object CountryCount {
    const val LABEL = "68 countries"
    fun label(count: Int = GlobalCoverage.countries.size): String = "$count countries"
}

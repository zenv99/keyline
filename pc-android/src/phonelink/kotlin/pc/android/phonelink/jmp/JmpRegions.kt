package pc.android.phonelink.jmp

/**
 * Number picker data: Country, then State / Province, then Area code (owner, Dec 17, 2026). Then JMP's own list for
 * that area code (JmpTels, read from the phone).
 *
 * Countries: only where JMP sells numbers today. Checked Dec 17, 2026: https://jmp.chat/faq says "JMP currently only
 * provides numbers in the USA and Canada", and https://jmp.chat/tels?q= returned numbers for US states (TX, VT, WA) and
 * Canadian provinces (ON, PE, NT), none for Puerto Rico (787), London or +44. To add a country later, add one
 * [JmpCountry] to [JmpRegions.COUNTRIES]; the picker reads only this list.
 *
 * Area codes in service by state / province: Wikipedia "List of North American Numbering Plan area codes", by-state
 * tables, read Dec 17, 2026 (planned codes left out). An area code with no free JMP numbers just shows "None right now".
 */
data class JmpRegion(val code: String, val name: String, val areaCodes: List<String>)

data class JmpCountry(val iso: String, val name: String, val flag: String, val regionLabel: String, val regions: List<JmpRegion>) {
    fun region(code: String): JmpRegion? = regions.firstOrNull { it.code == code }
}

object JmpRegions {
    val US = JmpCountry("US", "United States", "\uD83C\uDDFA\uD83C\uDDF8", "State", listOf(
        JmpRegion("AL", "Alabama", listOf("205", "251", "256", "334", "483", "659", "938")),
        JmpRegion("AK", "Alaska", listOf("907")),
        JmpRegion("AZ", "Arizona", listOf("480", "520", "602", "623", "928")),
        JmpRegion("AR", "Arkansas", listOf("327", "479", "501", "870")),
        JmpRegion("CA", "California", listOf("209", "213", "279", "310", "323", "341", "350", "357", "369", "408", "415", "424", "442", "510", "530", "559", "562", "619", "626", "628", "650", "657", "661", "669", "707", "714", "738", "747", "760", "805", "818", "820", "831", "837", "840", "858", "909", "916", "925", "949", "951")),
        JmpRegion("CO", "Colorado", listOf("303", "719", "720", "748", "970", "983")),
        JmpRegion("CT", "Connecticut", listOf("203", "475", "860", "959")),
        JmpRegion("DE", "Delaware", listOf("302")),
        JmpRegion("DC", "Washington, D.C.", listOf("202", "771")),
        JmpRegion("FL", "Florida", listOf("239", "305", "321", "324", "352", "386", "407", "448", "561", "645", "656", "689", "727", "728", "754", "772", "786", "813", "850", "863", "904", "941", "954")),
        JmpRegion("GA", "Georgia", listOf("229", "404", "470", "478", "678", "706", "762", "770", "912", "943")),
        JmpRegion("HI", "Hawaii", listOf("808")),
        JmpRegion("ID", "Idaho", listOf("208", "986")),
        JmpRegion("IL", "Illinois", listOf("217", "224", "309", "312", "331", "447", "464", "618", "630", "708", "730", "773", "779", "815", "847", "861", "872")),
        JmpRegion("IN", "Indiana", listOf("219", "260", "317", "463", "574", "765", "812", "930")),
        JmpRegion("IA", "Iowa", listOf("319", "515", "563", "641", "712")),
        JmpRegion("KS", "Kansas", listOf("316", "620", "785", "913")),
        JmpRegion("KY", "Kentucky", listOf("270", "364", "502", "606", "859")),
        JmpRegion("LA", "Louisiana", listOf("225", "318", "337", "504", "985")),
        JmpRegion("ME", "Maine", listOf("207")),
        JmpRegion("MD", "Maryland", listOf("227", "240", "301", "410", "443", "667")),
        JmpRegion("MA", "Massachusetts", listOf("339", "351", "413", "508", "617", "774", "781", "857", "978")),
        JmpRegion("MI", "Michigan", listOf("231", "248", "269", "313", "517", "586", "616", "679", "734", "810", "906", "947", "989")),
        JmpRegion("MN", "Minnesota", listOf("218", "320", "507", "612", "651", "763", "924", "952")),
        JmpRegion("MS", "Mississippi", listOf("228", "471", "601", "662", "769")),
        JmpRegion("MO", "Missouri", listOf("235", "314", "417", "557", "573", "636", "660", "816", "975")),
        JmpRegion("MT", "Montana", listOf("406")),
        JmpRegion("NE", "Nebraska", listOf("308", "402", "531")),
        JmpRegion("NV", "Nevada", listOf("702", "725", "775")),
        JmpRegion("NH", "New Hampshire", listOf("603")),
        JmpRegion("NJ", "New Jersey", listOf("201", "551", "609", "640", "732", "848", "856", "862", "908", "973")),
        JmpRegion("NM", "New Mexico", listOf("505", "575")),
        JmpRegion("NY", "New York", listOf("212", "315", "329", "332", "347", "363", "465", "516", "518", "585", "607", "624", "631", "646", "680", "716", "718", "838", "845", "914", "917", "929", "934")),
        JmpRegion("NC", "North Carolina", listOf("252", "336", "472", "704", "743", "828", "910", "919", "980", "984")),
        JmpRegion("ND", "North Dakota", listOf("701")),
        JmpRegion("OH", "Ohio", listOf("216", "220", "234", "283", "326", "330", "380", "419", "436", "440", "513", "567", "614", "740", "937")),
        JmpRegion("OK", "Oklahoma", listOf("405", "539", "572", "580", "918")),
        JmpRegion("OR", "Oregon", listOf("458", "503", "541", "971")),
        JmpRegion("PA", "Pennsylvania", listOf("215", "223", "267", "272", "412", "445", "484", "570", "582", "610", "717", "724", "814", "835", "878")),
        JmpRegion("RI", "Rhode Island", listOf("401")),
        JmpRegion("SC", "South Carolina", listOf("803", "821", "839", "843", "854", "864")),
        JmpRegion("SD", "South Dakota", listOf("605")),
        JmpRegion("TN", "Tennessee", listOf("423", "615", "629", "729", "731", "865", "901", "931")),
        JmpRegion("TX", "Texas", listOf("210", "214", "254", "281", "325", "346", "361", "409", "430", "432", "469", "512", "621", "682", "713", "726", "737", "806", "817", "830", "832", "903", "915", "936", "940", "945", "956", "972", "979")),
        JmpRegion("UT", "Utah", listOf("385", "435", "801")),
        JmpRegion("VT", "Vermont", listOf("802")),
        JmpRegion("VA", "Virginia", listOf("276", "434", "540", "571", "686", "703", "757", "804", "826", "948")),
        JmpRegion("WA", "Washington", listOf("206", "253", "360", "425", "509", "564")),
        JmpRegion("WV", "West Virginia", listOf("304", "681")),
        JmpRegion("WI", "Wisconsin", listOf("262", "274", "353", "414", "534", "608", "715", "920")),
        JmpRegion("WY", "Wyoming", listOf("307")),
    ))
    val CA = JmpCountry("CA", "Canada", "\uD83C\uDDE8\uD83C\uDDE6", "Province", listOf(
        JmpRegion("AB", "Alberta", listOf("368", "403", "587", "780", "825")),
        JmpRegion("BC", "British Columbia", listOf("236", "250", "257", "604", "672", "778")),
        JmpRegion("MB", "Manitoba", listOf("204", "431", "584")),
        JmpRegion("NB", "New Brunswick", listOf("428", "506")),
        JmpRegion("NL", "Newfoundland and Labrador", listOf("709", "879")),
        JmpRegion("NT", "Northwest Territories", listOf("867")),
        JmpRegion("NS", "Nova Scotia", listOf("782", "902")),
        JmpRegion("NU", "Nunavut", listOf("867")),
        JmpRegion("ON", "Ontario", listOf("226", "249", "289", "343", "365", "382", "416", "437", "519", "548", "613", "647", "683", "705", "742", "753", "807", "905", "942")),
        JmpRegion("PE", "Prince Edward Island", listOf("782", "902")),
        JmpRegion("QC", "Quebec", listOf("263", "354", "367", "418", "438", "450", "468", "514", "579", "581", "819", "873")),
        JmpRegion("SK", "Saskatchewan", listOf("306", "474", "639")),
        JmpRegion("YT", "Yukon", listOf("867")),
    ))
    /** Only countries JMP really offers (see the note above). Order = order on screen. */
    val COUNTRIES: List<JmpCountry> = listOf(US, CA)

    fun country(iso: String): JmpCountry? = COUNTRIES.firstOrNull { it.iso == iso }

    /** The region an area code belongs to (867 is shared by three territories: the first one wins). */
    fun regionOf(areaCode: String): Pair<JmpCountry, JmpRegion>? {
        for (c in COUNTRIES) for (r in c.regions) if (areaCode in r.areaCodes) return c to r
        return null
    }
}

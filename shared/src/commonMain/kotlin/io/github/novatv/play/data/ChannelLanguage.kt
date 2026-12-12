package io.github.novatv.play.data

import io.github.novatv.play.App

/**
 * A channel's language, worked out from its name and group (providers send none): a language named outright ("Star
 * Sports 1 Hindi", "beIN Sports (Arabic)", "Sony Ten 3 TAMIL") first, then a country prefix or group of a country with
 * one main language ("UK:", "AR |", "FR -", "Arabic Sports"). Null when neither tells, rather than a guess: an "IN:"
 * channel can be Hindi, English or Tamil.
 */
object ChannelLanguage {
    /** Words naming a language, and the label shown. */
    private val named: List<Pair<Regex, String>> = listOf(
        "hindi" to "Hindi", "tamil" to "Tamil", "telugu" to "Telugu", "kannada" to "Kannada", "malayalam" to "Malayalam",
        "bangla|bengali" to "Bengali", "marathi" to "Marathi", "punjabi" to "Punjabi", "gujarati" to "Gujarati", "urdu" to "Urdu",
        "arabic|arabia|عربي" to "Arabic", "english|eng" to "English", "french|français|francais" to "French",
        "spanish|español|espanol|castellano" to "Spanish", "portuguese|português|portugues" to "Portuguese",
        "german|deutsch" to "German", "italian|italiano" to "Italian", "dutch|nederlands" to "Dutch", "turkish|türk" to "Turkish",
        "polish|polski" to "Polish", "russian" to "Russian", "greek" to "Greek", "persian|farsi" to "Persian",
        "pashto" to "Pashto", "sinhala" to "Sinhala", "nepali" to "Nepali", "swedish|svenska" to "Swedish",
        "danish|dansk" to "Danish", "norwegian|norsk" to "Norwegian", "finnish|suomi" to "Finnish", "romanian" to "Romanian",
        "albanian|shqip" to "Albanian", "serbian|srpski" to "Serbian", "croatian|hrvatski" to "Croatian",
        "hungarian|magyar" to "Hungarian", "czech" to "Czech", "chinese|mandarin|cantonese" to "Chinese",
        "japanese" to "Japanese", "korean" to "Korean", "thai" to "Thai", "malay" to "Malay", "indonesian|bahasa" to "Indonesian",
        "filipino|tagalog" to "Filipino", "vietnamese" to "Vietnamese", "hebrew" to "Hebrew", "kurdish" to "Kurdish",
    ).map { (w, l) -> Regex("""(?<![\p{L}])(?:$w)(?![\p{L}])""", RegexOption.IGNORE_CASE) to l }

    /** Country codes and names whose channels are almost all in one language. */
    private val countries: Map<String, String> = buildMap {
        fun add(lang: String, vararg keys: String) { for (k in keys) this[k.uppercase()] = lang }
        add("English", "UK", "GB", "USA", "US", "AU", "AUS", "NZ", "IE", "IRL", "United Kingdom", "Australia", "New Zealand", "Ireland")
        add("Arabic", "AR", "ARAB", "KSA", "SA", "UAE", "AE", "EG", "QA", "KW", "JO", "LB", "IQ", "MA", "DZ", "TN", "OM", "BH", "SY",
            "Egypt", "Saudi", "Qatar", "Kuwait", "Jordan", "Lebanon", "Iraq", "Morocco", "Algeria", "Tunisia", "Oman", "Bahrain", "Syria", "Arab")
        add("French", "FR", "FRA", "France")
        add("Spanish", "ES", "ESP", "MX", "MEX", "Spain", "Mexico", "Argentina", "Colombia", "Chile", "Peru")
        add("Portuguese", "PT", "BR", "Portugal", "Brazil", "Brasil")
        add("German", "DE", "GER", "AT", "Germany", "Austria")
        add("Italian", "IT", "ITA", "Italy")
        add("Dutch", "NL", "Netherlands", "Holland")
        add("Turkish", "TR", "TUR", "Turkey", "Türkiye")
        add("Polish", "PL", "Poland")
        add("Greek", "GR", "Greece")
        add("Persian", "IR", "Iran")
        add("Swedish", "SE", "Sweden")
        add("Danish", "DK", "Denmark")
        add("Norwegian", "NO", "Norway")
        add("Finnish", "FI", "Finland")
        add("Romanian", "RO", "Romania")
        add("Albanian", "AL", "Albania")
        add("Hungarian", "HU", "Hungary")
        add("Czech", "CZ", "Czech")
        add("Russian", "RU", "Russia")
        add("Japanese", "JP", "Japan")
        add("Korean", "KR", "Korea")
        add("Thai", "TH", "Thailand")
        add("Hebrew", "IL", "Israel")
        add("Urdu", "PK", "Pakistan")
        add("Bengali", "BD", "Bangladesh")
        add("Sinhala", "LK", "Sri Lanka")
        add("Nepali", "NP", "Nepal")
    }

    /** "UK:", "AR |", "FR -", "[DE]", "|IT|" at the start of a name or group. */
    private val prefix = Regex("""^\s*[\[|(]?\s*([A-Za-z]{2,4})\s*[\]|):\-]""")

    fun of(name: String, group: String?): String? {
        for (text in listOfNotNull(name, group)) named.firstOrNull { it.first.containsMatchIn(text) }?.let { return it.second }
        for (text in listOfNotNull(name, group)) {
            prefix.find(text)?.let { m -> countries[m.groupValues[1].uppercase()]?.let { return it } }
        }
        // A group named for a country ("United Kingdom", "Saudi Sports").
        group?.let { g -> countries.entries.firstOrNull { (k, _) -> k.length > 3 && Regex("""\b${Regex.escape(k)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(g) }?.let { return it.value } }
        return null
    }

    private var groupsFor: Any? = null
    private var groups: Map<String, String> = emptyMap()

    /** [c]'s language, using its group's name from the library. */
    fun of(c: Channel): String? {
        val lib = runCatching { App.repo.state.value.lib }.getOrNull()
        if (lib != null && groupsFor !== lib) { groups = lib.liveCategories.associate { it.id to it.name }; groupsFor = lib }
        return of(c.name, groups[c.categoryId])
    }
}

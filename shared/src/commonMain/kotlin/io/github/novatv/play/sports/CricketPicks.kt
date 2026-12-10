package io.github.novatv.play.sports

/**
 * Cricket's follow choices, as the Sports setup lists them (TV, Windows and phones alike):
 *
 *  - International: all of it, or by format (Test, ODI, T20, Others); then each format's tournaments; then the
 *    national sides, main teams apart from the others (A / high performance, women, U19, other sides).
 *  - Domestic: all of it, or by format; then each format's leagues and competitions, by country.
 */
object CricketPicks {
    const val TEST = "Test"
    const val ODI = "ODI"
    const val T20 = "T20"
    const val OTHER = "Other"
    val FORMATS = listOf(TEST, ODI, T20, OTHER)
    fun label(f: String) = if (f == OTHER) "Others (T10, The Hundred…)" else f

    /** One choice: its stored key and its button. */
    data class Pick(val key: String, val label: String)
    /** A line of choices under an optional heading. */
    data class Line(val title: String?, val picks: List<Pick>)
    /** International or Domestic. */
    data class Part(val title: String, val note: String, val lines: List<Line>)

    // ---------- formats ----------

    private fun re(s: String) = Regex(s, RegexOption.IGNORE_CASE)
    private val other = re("""\bT10\b|\bT5\b|\bT12\b|sixes|\bhundred\b|100[- ]ball|6ixty|European (Cricket )?Championship|Zim Afro|Abu Dhabi T10|\bECS\b""")
    private val oneDay = re("""\bODI\b|one[- ]day|\bList A\b|50[- ]over|Vijay Hazare|Marsh Cup|Ford Trophy|Super ?50|Pro ?50|Metro Bank|Royal London|""" +
        """Dhaka Premier|World Cup League|Challenge League|Hallyburton|Rachael Heyhoe|Women'?s Championship""")
    private val multiDay = re("""\bTest\b|first[- ]class|\b[345][- ]day\b|\bDay [1-5]\b|Sheffield Shield|Ranji|County Championship|Plunket|Quaid|Logan Cup|""" +
        """Duleep|Irani|National Cricket League|Inter-?Provincial Championship|CSA 4""")
    private val twenty = re("""\bT20I?\b|Twenty ?20|\bIPL\b|Premier League|\bBBL\b|Big Bash|\bPSL\b|Super League|\bCPL\b|\bSA20\b|\bBPL\b|\bLPL\b|ILT20|""" +
        """\bMLC\b|Major League|Blast|Super Smash|Syed Mushtaq|\bWPL\b|GT20|Charlotte Edwards|Shpageeza|National T20|Asian Games|Olympic|Commonwealth Games""")
    private val fiftyOver = re("""world cup|champions trophy""")

    /** The format a competition or match name says: Others (T10, The Hundred) first, then ODI, Test, T20; else null. */
    fun formatOf(text: String): String? = when {
        other.containsMatchIn(text) -> OTHER
        oneDay.containsMatchIn(text) -> ODI
        multiDay.containsMatchIn(text) -> TEST
        twenty.containsMatchIn(text) -> T20
        fiftyOver.containsMatchIn(text) -> ODI
        else -> null
    }

    /** [e]'s format: from the match ("2nd Test · Day 1", "3rd ODI"), else its competition; Others when neither says. */
    fun format(e: SportEvent): String =
        formatOf(listOfNotNull(e.detail, e.title).joinToString(" ")) ?: formatOf(e.subtitle.orEmpty()) ?: OTHER

    /** The formats an international tournament is played in. */
    fun formats(t: Cricket.Tournament): List<String> = when {
        t.name == "Bilateral series and tours" -> listOf(TEST, ODI, T20, OTHER)
        t.name.startsWith("Tri-series") -> listOf(ODI, T20, OTHER)
        t.name == "The Ashes" -> listOf(TEST, ODI, T20)
        t.name == "Rose Bowl" -> listOf(ODI, T20)
        t.name == "Chappell-Hadlee Trophy" -> listOf(ODI)
        t.group == "Bilateral trophies" -> listOf(TEST)
        t.name.contains("Asia Cup") || t.name == "ACC Premier Cup" -> listOf(ODI, T20)
        else -> listOfNotNull(formatOf(t.name)).ifEmpty { listOf(ODI, T20) }
    }

    // ---------- keys ----------

    /** Every international match of format [f]. */
    fun intlFormatKey(f: String) = "CRICKET|intl-format:$f"
    /** Tournament [name]'s matches of format [f] (the old key without a format meant every format). */
    fun tournamentKey(name: String, f: String) = Cricket.tournamentKey(name) + "|" + f
    const val ALL_DOMESTIC = "CRICKET|domestic:*"
    /** Every domestic match of format [f]. */
    fun domesticFormatKey(f: String) = "CRICKET|domestic-format:$f"
    /** A domestic competition (as stored before, by its name). */
    fun compKey(name: String) = "CRICKET|$name"

    /**
     * [comps] as followed now: an old tournament key (every format) becomes one key per format, and an old "National
     * team" every side of that country (see [Cricket.withSplitNations]).
     */
    fun effective(comps: Set<String>): Set<String> {
        var c = Cricket.withSplitNations(comps)
        val old = c.filter { it.startsWith("CRICKET|intl:") && it != Cricket.ALL_INTERNATIONAL && it.count { ch -> ch == '|' } == 1 }
        if (old.isNotEmpty()) c = c - old.toSet() + old.flatMap { k -> FORMATS.map { "$k|$it" } }
        return c
    }

    /** [comps] with [key] picked or not, saved in the current form. */
    fun toggled(comps: Set<String>, key: String): Set<String> {
        val now = effective(comps)
        return (if (key in now) now - key else now + key) + Cricket.SIDES_SPLIT
    }

    /** All of [keys] picked, or none of them. */
    fun toggledAll(comps: Set<String>, keys: List<String>): Set<String> {
        val now = effective(comps)
        return (if (keys.all { it in now }) now - keys.toSet() else now + keys) + Cricket.SIDES_SPLIT
    }

    /** Whether [e] is in a followed international or domestic format or tournament (sides are checked apart). */
    fun follows(e: SportEvent, comps: Set<String>, narrowed: (Cricket.Tournament) -> Boolean): Boolean {
        val f = format(e)
        val sides = e.teams.map { it.name }
        val tn = Cricket.tournament(e.subtitle, sides)
        if (tn != null) {
            // Tournaments and tours are the main (men's) teams' matches; A, women's, U19 and other sides come in by
            // their own buttons, or by a tournament that is theirs (Women's World Cup, U19 World Cup, Emerging Asia Cup).
            val theirs = Regex("women|u19|under.?19|emerging", RegexOption.IGNORE_CASE).containsMatchIn(tn.name)
            if (!theirs && !mainSides(sides)) return false
            return narrowed(tn) && (Cricket.ALL_INTERNATIONAL in comps || intlFormatKey(f) in comps || tournamentKey(tn.name, f) in comps)
        }
        if (e.subtitle?.let { Cricket.leagueHome(it, sides) } == null) return false
        return ALL_DOMESTIC in comps || domesticFormatKey(f) in comps
    }

    /** A men's national team (not A, women's, U19 or an XI) is playing. */
    fun mainSides(sides: List<String>) = sides.any { Cricket.nation(it) != null && Cricket.sideKind(it) == Cricket.MEN }

    // ---------- the choices ----------

    fun parts(events: List<SportEvent>): List<Part> {
        val c = Cricket
        // International: everything, by format, each format's tournaments, then the sides.
        val intl = buildList {
            add(Line(null, listOf(Pick(c.ALL_INTERNATIONAL, "All international")) + FORMATS.map { Pick(intlFormatKey(it), label(it)) }))
            for (f in FORMATS) {
                val ts = c.tournaments.distinctBy { it.name }.filter { f in formats(it) }
                    .map { Pick(tournamentKey(it.name, f), if (it.name == "Bilateral series and tours") c.INTERNATIONAL_FIXTURES else it.name) }
                if (ts.isNotEmpty()) add(Line("$f tournaments", ts))
            }
            // Main teams: the full members, then the other nations that play in the next weeks.
            val seen = events.flatMap { it.teams }.mapNotNull { c.nation(it.name) }.toSet()
            val countries = c.major + seen.filter { it !in c.major }.sorted()
            add(Line("Main teams", countries.map { Pick(c.nationKey(it), it) }))
            for ((kind, title) in c.SIDES.drop(1)) add(Line(title, c.major.map { Pick(c.nationKey(it, kind), sideName(it, kind)) }))
        }
        // Domestic: everything, by format, then each format's competitions by country.
        val dom = buildList {
            add(Line(null, listOf(Pick(ALL_DOMESTIC, "All domestic")) + FORMATS.map { Pick(domesticFormatKey(it), label(it)) }))
            val byComp = events.mapNotNull { e ->
                val comp = e.subtitle ?: return@mapNotNull null
                val sides = e.teams.map { it.name }
                if (c.tournament(comp, sides) != null) return@mapNotNull null
                val home = c.leagueHome(comp, sides) ?: return@mapNotNull null
                Triple(comp, home, format(e))
            }.groupBy { it.first }
            // A competition under its most common format.
            val comps = byComp.map { (comp, l) -> Triple(comp, l.first().second, l.groupingBy { it.third }.eachCount().maxByOrNull { it.value }!!.key) }
            for (f in FORMATS) {
                val inF = comps.filter { it.third == f }
                if (inF.isEmpty()) continue
                val order = c.major + inF.map { it.second }.filter { it !in c.major && it != "Other" }.distinct().sorted() + "Other"
                for (country in order) {
                    val list = inF.filter { it.second == country }.map { it.first }.sorted()
                    if (list.isNotEmpty()) add(Line("${label(f)} · $country", list.map { Pick(compKey(it), it) }))
                }
            }
            // A country's every league, those starting later too.
            add(Line("Every league of a country", c.major.map { Pick(c.leaguesKey(it), it) }))
        }
        return listOf(
            Part("International", "Tests, ODIs, T20Is and tournaments between national sides", intl),
            Part("Domestic", "Each country's own leagues and competitions", dom),
        )
    }

    /** International tournaments played in [f] (every format when null), each with the keys that follow it. */
    fun intlTournaments(f: String?): List<Pair<String, List<String>>> =
        Cricket.tournaments.distinctBy { it.name }.filter { f == null || f in formats(it) }.map { t ->
            val label = if (t.name == "Bilateral series and tours") Cricket.INTERNATIONAL_FIXTURES else t.name
            label to (if (f == null) formats(t) else listOf(f)).map { tournamentKey(t.name, it) }
        }

    /** Domestic competitions in the next weeks' [events], under their most common format, by country. */
    fun domesticComps(events: List<SportEvent>, f: String?): List<Pair<String, List<String>>> {
        val c = Cricket
        val rows = events.mapNotNull { e ->
            val comp = e.subtitle ?: return@mapNotNull null
            val sides = e.teams.map { it.name }
            if (c.tournament(comp, sides) != null) return@mapNotNull null
            val home = c.leagueHome(comp, sides) ?: return@mapNotNull null
            Triple(comp, home, format(e))
        }.groupBy { it.first }.map { (comp, l) -> Triple(comp, l.first().second, l.groupingBy { it.third }.eachCount().maxByOrNull { it.value }!!.key) }
            .filter { f == null || it.third == f }
        val order = c.major + rows.map { it.second }.filter { it !in c.major && it != "Other" }.distinct().sorted() + "Other"
        return order.mapNotNull { country -> rows.filter { it.second == country }.map { it.first }.sorted().takeIf { it.isNotEmpty() }?.let { country to it } }
    }

    /** International sides to follow: main teams (full members, then nations seen in [events]), then the other kinds. */
    fun sideGroups(events: List<SportEvent>): List<Pair<String, List<Pick>>> {
        val c = Cricket
        val seen = events.flatMap { it.teams }.mapNotNull { c.nation(it.name) }.toSet()
        val main = c.major + seen.filter { it !in c.major }.sorted()
        return listOf("Main teams" to main.map { Pick(c.nationKey(it), it) }) +
            c.SIDES.drop(1).map { (kind, title) -> title to c.major.map { Pick(c.nationKey(it, kind), sideName(it, kind)) } }
    }

    /** "Pakistan Shaheens", "India A", "England Women", "Pakistan U19", "Pakistan (XI, Legends)". */
    private fun sideName(country: String, kind: String) = when (kind) {
        "A" -> mapOf("England" to "England Lions", "Ireland" to "Ireland Wolves", "Pakistan" to "Pakistan Shaheens")[country] ?: "$country A"
        "Women" -> "$country Women"
        "U19" -> "$country U19"
        else -> "$country XI / Legends"
    }
}

package io.github.novatv.play.sports

import io.github.novatv.play.data.Channel
import io.github.novatv.play.data.Epg
import io.github.novatv.play.data.Programme
import io.github.novatv.play.platform.SafeMap

/** A channel in the user's playlist that shows [SportEvent], and why we think so. */
data class Airing(val channel: Channel, val programme: Programme?, val why: String)

/**
 * Finds where a match airs in the user's own playlist: first in the TV guide (a programme around kick-off whose
 * title names both sides, or the competition), then by the broadcasters ESPN lists against channel names.
 */
class Matcher(private val epg: Epg, all: List<Channel>) {
    /** How many channels the index was built over (the playlist changing means a new one). */
    val channelCount = all.size

    /** Section headings playlists list as channels ("####### SKY SPORT AUSTRIA #######") play nothing: left out. */
    private val channels = all.filterNot { it.name.trimStart().startsWith("##") }
    /** Channels by guide key and by normalised name, built once per playlist. */
    private val byKey: Map<String, List<Channel>> = channels.flatMap { c -> epg.keys(c).map { it to c } }.groupBy({ it.first }, { it.second })
    private val named: List<Pair<String, Channel>> = channels.map { Epg.norm(it.name) to it }
    /** Match feeds: channels named after one match ("Next | Auxerre vs. Le Mans | ... | FR: SOCCER PPV 78"). */
    private val feeds: List<Pair<String, Channel>> = channels.filter { c ->
        val n = c.name
        n.contains(" vs", true) || n.contains(" v ") || (n.contains('|') && n.contains(" - "))
    }.map { fold(it.name) to it }.filterNot { (n, _) -> n.startsWith("end") }

    /**
     * Channels in the playlist showing [ev]: from the TV guide, then from [broadcasts] (TheSportsDB, SportMonks, ESPN;
     * the user's country first) matched to channel names.
     */
    private val cache = SafeMap<String, List<Airing>>()

    fun airings(ev: SportEvent, broadcasts: List<Broadcast> = ev.broadcasts.map { Broadcast(it, null, "ESPN") }, limit: Int = 16): List<Airing> =
        cache.getOrPut("${ev.id}|$limit|" + broadcasts.joinToString(",") { it.channel }) { find(ev, broadcasts, limit) }


    private fun find(ev: SportEvent, broadcasts: List<Broadcast>, limit: Int): List<Airing> {
        val out = LinkedHashMap<String, Airing>()
        // Channels you picked yourself (Fix Match): for this game, then for either team's games.
        val fixes = io.github.novatv.play.App.store.matchFixes
        val byId = channels.associateBy { it.id }
        for (k in listOf("game:${ev.id}") + ev.teams.map { "team:${ev.league.sport.name}|${it.name}" }) {
            val ids = fixes.optJSONArray(k) ?: continue
            for (i in 0 until ids.length()) byId[ids.optString(i)]?.let { c -> out.putNew(c.id, Airing(c, null, PICKED)) }
        }
        // Feeds named after this very match come first: their times are often wrong, their team names are not.
        if (ev.home != null && ev.away != null) {
            val h = keyword(ev.home)?.let(::fold); val a = keyword(ev.away)?.let(::fold)
            // A youth game between the same clubs ("UEFA YOUTH LEAGUE ATLÉTICO MADRID - BAYERN") is not this one.
            val youth = Regex("""youth|u1[789]|u2[013]|juvenil|primavera""")
            val ownYouth = youth.containsMatchIn(fold(ev.league.name + " " + ev.title))
            if (h != null && a != null && h.length >= 3 && a.length >= 3)
                for ((n, c) in feeds) if (n.contains(h) && n.contains(a) && (ownYouth || !youth.containsMatchIn(n)))
                    out.putNew(c.id, Airing(c, null, "Match feed"))
        }
        val from = ev.start - 45 * 60_000L
        val to = ev.start + 4 * 3600_000L
        if (epg.hasData) {
            val words = if (ev.home != null && ev.away != null) listOfNotNull(keyword(ev.home), keyword(ev.away))
                else leagueWords(ev)
            if (words.isNotEmpty()) for (p in epg.find(words, from, to).filter { liveListing(it, ev) }) {
                for (c in byKey[p.channelKey].orEmpty()) out.putNew(c.id, Airing(c, p, "In your TV guide"))
            }
            // One side's name plus the competition catches "Arsenal: Premier League Live" style titles.
            if (out.isEmpty() && ev.home != null && ev.away != null) {
                for (side in ev.teams) keyword(side)?.let { w ->
                    for (p in epg.find(listOf(w), from, to).filter { prog -> liveListing(prog, ev) && leagueWords(ev).any { prog.title.contains(it, true) || prog.desc?.contains(it, true) == true } })
                        for (c in byKey[p.channelKey].orEmpty()) out.putNew(c.id, Airing(c, p, "In your TV guide"))
                }
            }
            // Guides that name only the competition ("UEFA Champions League Football" on TNT Sports 2): on at kick-off,
            // after the channels that name the match, since the same competition may show another of its games.
            competition(ev)?.let { comp ->
                val own = ev.league.name.split(' ').filter { it in bodies }
                val codes = countryCodes[io.github.novatv.play.App.store.sportsCountry].orEmpty()
                val found = epg.find(listOf(comp), ev.start + 10 * 60_000L, ev.start + 20 * 60_000L, limit = 300)
                    // Starting around kick-off (40 minutes before to 15 after): a "Premier League" block that began
                    // hours earlier (10:50 for a 12:30 game) spans several games and says little about this one.
                    .filter { it.start <= ev.start + 15 * 60_000L && it.start >= ev.start - 40 * 60_000L && unnamed(it.title, own) }
                // "Live: Premier League Soccer" beside "Premier League 1-11" (a show): when some say live, only those.
                val live = found.filter { liveWord.containsMatchIn(it.title) }
                val kept = live.ifEmpty { found }
                // The only game of its competition kicking off then: a live one can't be another game, so it is this one.
                val alone = live.isNotEmpty() && onlyGameThen(ev)
                val why = if (alone) "In your TV guide" else "$comp at kick-off"
                kept.flatMap { p -> byKey[p.channelKey].orEmpty().map { it to p } }
                    // The user's country first: "UK: TNT SPORTS 2" or a guide key ending ".uk".
                    .sortedBy { (c, p) -> if (codes.any { c.name.startsWith("$it:", true) || p.channelKey.endsWith(".$it", true) }) 0 else 1 }
                    .forEach { (c, p) -> out.putNew(c.id, Airing(c, p, why)) }
            }
        }
        // Broadcasters ESPN lists ("Sky Sports Main Event", "ESPN", "beIN SPORTS 1"), matched against channel names.
        val guideFound = out.values.any { it.programme != null || it.why == "Match feed" }
        val mine = preferredRegions()
        for (b in broadcasts) {
            // A streaming service ("Paramount+") is only its own feeds ("US: PARAMOUNT+ 04"), not the TV channels it shares a name with.
            // "Paramount+" must be followed by its + or "plus" in the channel's name: "PLAY+: PARAMOUNT NETWORK" is not it.
            val streaming = b.channel.trim().endsWith("+")
            val ownFeed = Regex(Regex.escape(b.channel.trim().dropLast(1).trim()) + """\s*(\+|plus)""", RegexOption.IGNORE_CASE)
            // Exact first: the broadcaster's own guide id in its country ("TNT Sports 2", United Kingdom -> tntsports2.uk),
            // so "TNT SPORTS 2 HEVC 4K" or "TNT 2" in another country aren't mistaken for it.
            val codes = b.country?.let { countryCodes[it] ?: listOf(it.lowercase().take(2)) }
            if (codes != null) for (id in epg.idsFor(broadcasterCore(b.channel), codes))
                for (c in byKey[id].orEmpty()) {
                    // "Paramount+" read as paramount.us, Paramount Network's guide: its channels ("US: PARAMOUNT HD") aren't the service.
                    if (streaming && !ownFeed.containsMatchIn(c.name)) continue
                    if (showsSomethingElse(c, ev)) continue
                    out.putNew(c.id, Airing(c, null, "Broadcaster: ${b.channel} (${b.country})"))
                }
            // By name only, a broadcaster from another country (ESPN's "Paramount+" is for US viewers) is a guess among
            // dozens of like-named channels ("Paramount+ 04", "05"…): left out once the guide has found the game.
            if (guideFound) {
                val theirs = b.country?.let { c -> (countryCodes[c] ?: listOf(c.lowercase().take(2))).map { it.uppercase() } } ?: listOf("US")
                if (mine.isEmpty() || theirs.none { it in mine }) continue
            }
            val n = broadcasterCore(b.channel)
            if (n.length < 4) continue
            val why = "Broadcaster: ${b.channel}" + (b.country?.let { " ($it)" } ?: "")
            for ((name, c) in named) if (name == n || name.startsWith(n) || (n.length >= 6 && name.contains(n))) {
                val words = c.name.lowercase()
                if (streaming && !ownFeed.containsMatchIn(c.name)) continue
                if (name != n && notSport.any { Regex("""\b$it\b""").containsMatchIn(words) }) continue
                if (showsSomethingElse(c, ev)) continue
                out.putNew(c.id, Airing(c, null, why))
            }
        }
        // The user's own region first ("UK: TNT SPORTS 2" for a UK viewer): of 100+ channels worldwide, those are the
        // ones they can follow. Then match feeds (often only a holding picture until kick-off), then the rest.
        val ordered = out.values.sortedBy { a ->
            val own = mine.isNotEmpty() && regionOf(a.channel.name) in mine
            when { a.why == PICKED -> -1; own && a.why != "Match feed" -> 0; own -> 1; a.why == "Match feed" -> 2; else -> 3 }
        }
        return ordered.take(maxOf(limit, ordered.count { it.why == "Match feed" }))
    }

    /**
     * Whether [c]'s own TV guide lists something else at [ev]'s kick-off (a film, another show): then a broadcaster
     * named after it isn't showing this game there, whatever the sports listings say. No guide there: not known, kept.
     */
    private fun showsSomethingElse(c: Channel, ev: SportEvent): Boolean {
        val progs = epg.keys(c).flatMap { epg.programmes(it, ev.start + 5 * 60_000L, ev.start + 20 * 60_000L) }
        if (progs.isEmpty()) return false
        return progs.none { gameWords(ev).any { w -> Epg.norm(it.title).contains(w) } }
    }

    /**
     * Games of [league] the guide lists by the competition's name alone ("UEFA Champions League", "Champions League"),
     * between [from] and [to]: one per kick-off, with the channels showing it. Kick-offs where a match [known] for this
     * competition starts (within 20 minutes) are left out: that programme is most likely that match.
     */
    fun unidentified(league: League, known: List<SportEvent>, from: Long, to: Long): List<UnidentifiedGame> {
        if (!epg.hasData) return emptyList()
        // The competition's own body, from its name or its id ("uefa.champions" is UEFA's), so "UEFA Champions League"
        // counts while "AFC Champions League" doesn't.
        val own = (league.name.split(' ') + league.id.substringBefore('.').uppercase()).filter { it in bodies }
        val names = listOfNotNull(league.name, league.name.split(' ').dropWhile { it in bodies }.joinToString(" ").takeIf { it.length >= 6 && it != league.name })
        val starts = known.filter { it.league.id == league.id }.map { it.start }
        val progs = names.flatMap { n -> epg.find(listOf(n), from, to, limit = 300) }
            .filter { p -> p.start >= from - 3 * 3600_000L && unnamed(p.title, own) }
            // A match's length: a short show or highlights isn't a game.
            .filter { p -> p.stop - p.start >= 75 * 60_000L }
            .filter { p -> starts.none { kotlin.math.abs(it - p.start) <= 20 * 60_000L } }
        // Kick-offs within a quarter of an hour of each other are one game on several channels.
        return progs.groupBy { it.start / (15 * 60_000L) }.values.mapNotNull { same ->
            val p = same.minBy { it.start }
            val chans = same.flatMap { byKey[it.channelKey].orEmpty() }.distinctBy { it.id }
            if (chans.isEmpty()) null else UnidentifiedGame(league, p.start, same.maxOf { it.stop }, p.title, chans)
        }.sortedBy { it.start }
    }

    /**
     * [unidentified] for many competitions at once: one search of the guide for all their names (each competition used to
     * search it twice, about 12 s a time on a Fire TV, so 30 competitions took minutes), then each takes its own.
     */
    fun unidentifiedAll(leagues: List<League>, known: List<SportEvent>, from: Long, to: Long): List<UnidentifiedGame> {
        if (!epg.hasData || leagues.isEmpty()) return emptyList()
        val namesOf = leagues.associateWith { league ->
            listOfNotNull(league.name, league.name.split(' ').dropWhile { it in bodies }.joinToString(" ").takeIf { it.length >= 6 && it != league.name })
        }
        val all = epg.findAnyLong(namesOf.values.flatten().distinct(), from, to, 75 * 60_000L)
        return leagues.flatMap { league ->
            val own = (league.name.split(' ') + league.id.substringBefore('.').uppercase()).filter { it in bodies }
            val names = namesOf.getValue(league)
            val starts = known.filter { it.league.id == league.id }.map { it.start }
            val progs = all.filter { p -> names.any { p.title.contains(it, ignoreCase = true) } }
                .filter { p -> p.start >= from - 3 * 3600_000L && unnamed(p.title, own) }
                .filter { p -> starts.none { kotlin.math.abs(it - p.start) <= 20 * 60_000L } }
            progs.groupBy { it.start / (15 * 60_000L) }.values.mapNotNull { same ->
                val p = same.minBy { it.start }
                val chans = same.flatMap { byKey[it.channelKey].orEmpty() }.distinctBy { it.id }
                if (chans.isEmpty()) null else UnidentifiedGame(league, p.start, same.maxOf { it.stop }, p.title, chans)
            }
        }.sortedBy { it.start }
    }

    private val byId: Map<String, Channel> by lazy { named.associate { it.second.id to it.second } }

    /**
     * Regions the user watches: Settings' Sports country, else the region most of their recent channels carry
     * ("UK" when most begin "UK:").
     */
    private fun preferredRegions(): Set<String> {
        countryCodes[io.github.novatv.play.App.store.sportsCountry]?.let { return it.map { c -> c.uppercase() }.toSet() }
        val recent = io.github.novatv.play.App.store.recentChannels.mapNotNull { k -> byId[k.substringAfterLast(':')]?.let { regionOf(it.name) } }
        val top = recent.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return emptySet()
        return if (top.value >= 2) setOf(top.key) else emptySet()
    }

    /** "UK: TNT SPORTS 2" -> "UK"; null when the name starts with no region. */
    private fun regionOf(name: String): String? = regionPrefix.find(name)?.groupValues?.get(1)?.uppercase()

    /** Sports on the user's channels between [from] and [to], from the guide alone (any sport, any country). */
    fun guideSports(from: Long, to: Long): List<Airing> = epg.sportsNow(from, to).flatMap { p ->
        byKey[p.channelKey].orEmpty().take(1).map { Airing(it, p, p.category ?: "Sport") }
    }.distinctBy { it.channel.id + it.programme?.start }

    /** The most telling word of a team's name: "Manchester United" -> "manchester", "Real Madrid" -> "madrid". */
    private fun keyword(s: Side): String? {
        val words = (s.short.split(' ', '-', '.') + s.name.split(' ', '-', '.')).map { it.trim() }.filter { it.length >= 3 && it.lowercase() !in generic }
        return words.maxByOrNull { it.length }?.takeIf { it.length >= 3 } ?: s.abbr.ifBlank { null }
    }

    private fun leagueWords(ev: SportEvent): List<String> = when (ev.league.id) {
        "f1" -> listOf("Formula 1").let { if (ev.title.contains("Grand Prix", true)) it else it }
        "indycar" -> listOf("IndyCar")
        "nascar" -> listOf("NASCAR")
        "ufc" -> listOf("UFC")
        "pga" -> listOf("PGA")
        "lpga" -> listOf("LPGA")
        else -> ev.league.name.split(' ').filter { it.length >= 4 }.take(1)
    }

    /** A competition's name as guides write it, without its body: "UEFA Champions League" -> "Champions League". */
    private fun competition(ev: SportEvent): String? =
        ev.league.name.split(' ').dropWhile { it in bodies }.joinToString(" ").takeIf { it.length >= 8 && ' ' in it }

    /**
     * Whether [title] is a live programme of the competition that names no game: not another body's competition ("AFC
     * Champions League"), not a show about it, and no two sides ("Galatasaray - Stuttgart", "Shakhtar vs Sporting").
     */
    private fun unnamed(title: String, own: List<String>): Boolean {
        val t = title.lowercase()
        return notLive.none { it in t } && bodies.none { it !in own && Regex("""\b${it.lowercase()}\b""").containsMatchIn(t) } &&
            !Regex("""\S\s+(vs?\.?|x|-|–)\s+\S""").containsMatchIn(title.substringAfter(':', title).replace(Regex("""\s[-–]\s*(live|direto|en vivo)\b""", RegexOption.IGNORE_CASE), ""))
    }

    /**
     * A broadcaster's name as playlists write it: "Arena Sport 1 SI" -> "arenasport1", "Sky Sports Main Event UK" ->
     * "skysportsmainevent". Listings end names with a country code that playlists put in front ("SI: ...") instead.
     */
    private fun broadcasterCore(name: String): String {
        val words = name.trim().split(' ').filter { it.isNotBlank() }.toMutableList()
        if (words.size > 1 && words.last().length in 2..3 && words.last().all { it.isUpperCase() } && words.last().lowercase() !in keepTails) words.removeAt(words.lastIndex)
        return Epg.norm(words.joinToString(" "))
    }

    companion object {
        /** Why an airing is listed when you picked the channel yourself. */
        const val PICKED = "Your pick"

        /** Words that name [ev] in a listing: each side's name (its longer words), the short names, and the competition. */
        fun gameWords(ev: SportEvent): List<String> =
            (listOfNotNull(ev.home?.name, ev.home?.short, ev.away?.name, ev.away?.short, ev.league.name) + ev.title.split(" v ", " vs ", " - ", " @ "))
                .flatMap { it.split(' ', '-', '.') }.map { Epg.norm(it) }.filter { it.length >= 4 && it !in genericWords }.distinct()

        private val genericWords = setOf("united", "city", "club", "real", "sporting", "athletic", "league", "football", "calcio", "town", "county", "rovers")

        /**
         * "Watch on your channels" in the order you asked for: 24/7 channels first ("UK: DAZN HD"), then club and
         * league channels (named after a side or the competition: "UK: SERIE A - ATALANTA 4K"), then event feeds (one
         * game each: "GB: DAZN PPV 23"). Your own picks stay on top; the order within each group (your country's
         * channels first) is kept. Event feeds are told apart by name: their names carry the game itself.
         */
        fun channelOrder(list: List<Airing>, ev: SportEvent): List<Airing> {
            val words = gameWords(ev)
            val league = Epg.norm(ev.league.name)
            fun rank(a: Airing): Int {
                if (a.why == PICKED) return -1
                if (a.why == "Match feed") return 2
                val n = Epg.norm(a.channel.name)
                return if ((league.length >= 4 && n.contains(league)) || words.any { n.contains(it) }) 1 else 0
            }
            return list.sortedBy(::rank)
        }
        /** Lower case without accents: "Çorum" and "corum", "Göztepe" and "goztepe" match. */
        fun fold(s: String): String = io.github.novatv.play.platform.foldAccents(s)

        /** A region in front of a channel's name: "UK:", "US|". */
        private val regionPrefix = Regex("""^\s*([A-Za-z]{2,3})\s*[:|]""")
        /** Settings' Sports countries as playlists and guides abbreviate them. */
        private val countryCodes = mapOf("United Kingdom" to listOf("uk", "gb"), "Ireland" to listOf("ie", "irl"),
            "United States" to listOf("us", "usa"), "Canada" to listOf("ca"), "Pakistan" to listOf("pk"), "India" to listOf("in"),
            "Bangladesh" to listOf("bd"), "United Arab Emirates" to listOf("ae", "uae"), "Saudi Arabia" to listOf("sa", "ksa"),
            "Qatar" to listOf("qa"), "Australia" to listOf("au"), "New Zealand" to listOf("nz"), "South Africa" to listOf("za"),
            "Germany" to listOf("de"), "France" to listOf("fr"), "Spain" to listOf("es"), "Italy" to listOf("it"),
            "Netherlands" to listOf("nl"), "Portugal" to listOf("pt"), "Turkey" to listOf("tr"), "Brazil" to listOf("br"), "Mexico" to listOf("mx"))
        private val bodies =setOf("UEFA", "FIFA", "CONCACAF", "CONMEBOL", "CAF", "AFC", "English", "Spanish", "German", "Italian", "French")
        /** Channels that share a broadcaster's name but show no sport ("PARAMOUNT CINEMA 1", "SKY CINEMA ACTION"). */
        private val notSport = listOf("cinema", "classic", "movies?", "films?", "kids", "comedy", "drama", "series", "news",
            "crime", "family", "docs?", "documentary", "novelas", "music", "junior", "nick")
        /** Programmes about a competition rather than one of its games. */
        /** A listing that says it's live ("Live: Premier League Soccer", "En vivo", "En direct", "Ao vivo", "In diretta"). */
        private val liveWord = Regex("""\b(live|en vivo|en directo|en direct|direct|ao vivo|in diretta|diretta|live:)\b""", RegexOption.IGNORE_CASE)

        /** Whether [ev] is the only game of its competition kicking off within 45 minutes of it (from Sports' list). */
        internal fun onlyGameThen(ev: SportEvent, all: List<SportEvent> = runCatching { io.github.novatv.play.App.repo.sports.value.events }.getOrDefault(emptyList())): Boolean {
            if (all.isEmpty()) return false
            return all.none { o -> o.id != ev.id && o.league.id == ev.league.id && kotlin.math.abs(o.start - ev.start) <= 45 * 60_000L }
        }

        /**
         * A guide listing that is the game itself, live: not a "coming up" or "finished" card, highlights or a replay
         * (Canal+ Live 8: "A venir : Leeds / Coventry" at kick-off, then the match an hour in), and starting no later
         * than 30 minutes after kick-off (later is a delayed showing, or a guide that's off).
         */
        internal fun liveListing(p: io.github.novatv.play.data.Programme, ev: SportEvent): Boolean =
            p.start <= ev.start + 30 * 60_000L && !notTheGame.containsMatchIn(p.title)

        /** "A venir :", "Terminé :", "Next:", highlights and replays: they name the game, but aren't it. */
        private val notTheGame = Regex(
            """^\s*(à venir|a venir|prochainement|terminé|termine|coming up|up next|next\b|later\b|preview|highlights|replay|rewind|""" +
            """re-?run|rediffusion|résumé|resumen|resumo|melhores momentos|zusammenfassung|wiederholung|vorschau|""" +
            """sintesi|differita|en différé|diferido|repetición|repeticion)|\b(highlights|en différé|replay)\b|\(r\)""",
            RegexOption.IGNORE_CASE)

        private val notLive = listOf("youth", "goals", "highlights", "review", "magazine", "stories", "show", "classic", "rewind", "preview")
        /** Short upper-case words that are part of a channel's name, not a country code. */
        private val keepTails = setOf("tv", "hd", "uhd", "one", "max", "ppv", "plus")
        private val generic = setOf("fc", "afc", "cf", "sc", "club", "united", "city", "town", "real", "athletic", "sporting",
            "the", "and", "de", "del", "la", "le", "los", "las", "women", "men", "u19", "u21", "u23", "team", "county", "rovers", "wanderers")
    }
}

/** Adds [v] unless [k] is already there (putIfAbsent is JVM-only). */
private fun <K, V> MutableMap<K, V>.putNew(k: K, v: V) { if (k !in this) put(k, v) }

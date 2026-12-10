package io.github.novatv.play.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Cricket's International / Domestic choices by format. */
class CricketPicksTest {
    private val P = CricketPicks

    @Test fun formatsFromNames() {
        val want = mapOf(
            "2nd Test · Day 3" to P.TEST, "3rd ODI" to P.ODI, "1st T20I" to P.T20, "One-Day Cup" to P.ODI,
            "Ranji Trophy" to P.TEST, "Sheffield Shield" to P.TEST, "County Championship Division One" to P.TEST,
            "Vijay Hazare Trophy" to P.ODI, "Marsh Cup" to P.ODI, "Dhaka Premier League" to P.ODI,
            "Indian Premier League" to P.T20, "Big Bash League" to P.T20, "Vitality Blast" to P.T20, "SA20" to P.T20,
            "Abu Dhabi T10" to P.OTHER, "The Hundred Men's Competition" to P.OTHER, "Hong Kong Sixes" to P.OTHER,
            "ICC Men's T20 World Cup" to P.T20, "ICC Cricket World Cup" to P.ODI, "ICC World Test Championship" to P.TEST,
            "Hallyburton Johnstone Shield" to P.ODI,
        )
        for ((name, f) in want) assertEquals(f, P.formatOf(name), name)
        assertEquals(null, P.formatOf("Match 12"))
    }

    @Test fun tournamentsInTheirFormats() {
        fun of(n: String) = P.formats(Cricket.tournaments.first { it.name == n })
        assertEquals(listOf(P.T20), of("T20 World Cup"))
        assertEquals(listOf(P.ODI), of("Cricket World Cup"))
        assertEquals(listOf(P.TEST), of("World Test Championship"))
        assertEquals(listOf(P.TEST), of("Border-Gavaskar Trophy"))
        assertEquals(P.FORMATS, of("Bilateral series and tours"))
        assertEquals(listOf(P.ODI, P.T20), of("Asia Cup"))
    }

    @Test fun oldTournamentFollowCoversEveryFormatUntilChanged() {
        val old = setOf(Cricket.tournamentKey("Asia Cup"), Cricket.ALL_INTERNATIONAL)
        val now = P.effective(old)
        assertTrue(P.FORMATS.all { P.tournamentKey("Asia Cup", it) in now })
        assertFalse(Cricket.tournamentKey("Asia Cup") in now)
        assertTrue(Cricket.ALL_INTERNATIONAL in now)
        // Unticking one format keeps the others.
        val after = P.toggled(old, P.tournamentKey("Asia Cup", P.T20))
        assertFalse(P.tournamentKey("Asia Cup", P.T20) in P.effective(after))
        assertTrue(P.tournamentKey("Asia Cup", P.ODI) in P.effective(after))
    }

    @Test fun bothPartsListed() {
        val parts = P.parts(emptyList())
        assertEquals(listOf("International", "Domestic"), parts.map { it.title })
        val intl = parts[0].lines
        assertTrue(intl.any { it.title == "Main teams" })
        assertTrue(intl.any { it.title == "A / High Performance" && it.picks.any { p -> p.label == "Pakistan Shaheens" } })
        assertTrue(parts[1].lines.first().picks.map { it.label }.containsAll(listOf("All domestic", "Test", "ODI", "T20")))
    }

    @Test fun mainTeamsOnlyInToursAndSeries() {
        assertTrue(P.mainSides(listOf("Cricket South Africa Invitation XI", "England")))
        assertFalse(P.mainSides(listOf("South Africa Women", "India Women")))
        assertFalse(P.mainSides(listOf("South Africa A", "England Lions")))
    }
}
